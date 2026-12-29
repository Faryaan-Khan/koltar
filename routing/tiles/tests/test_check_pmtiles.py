"""Tests for scripts/check_pmtiles.py against small PMTiles files written here.

The files are written with the reference `pmtiles` and `mapbox-vector-tile`
packages, so the checker's own reader is tested against an independent writer.

    python3 -m pip install pmtiles mapbox-vector-tile
    python3 -m unittest discover -s tiles/tests
"""
import gzip
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "scripts"))

import check_pmtiles  # noqa: E402

try:
    import mapbox_vector_tile
    from pmtiles.tile import Compression, TileType, zxy_to_tileid
    from pmtiles.writer import Writer
except ImportError:  # pragma: no cover
    mapbox_vector_tile = None

MU_BOX = [57.20, -20.62, 57.90, -19.75]
ATTRIBUTION = '<a href="https://www.openstreetmap.org/copyright">&copy; OpenStreetMap contributors</a>'


def write_pmtiles(path, layers, bounds=(57.30, -20.53, 57.81, -19.97), attribution=ATTRIBUTION, extra_tiles=0):
    tile = mapbox_vector_tile.encode(layers)
    with open(path, "wb") as f:
        writer = Writer(f)
        # z14 tile over Port Louis and its parent at z10
        writer.write_tile(zxy_to_tileid(10, 675, 571), gzip.compress(tile))
        writer.write_tile(zxy_to_tileid(14, 10805, 9145), gzip.compress(tile))
        # Distinct z14 tiles to the east, enough to push the directory into leaves
        for i in range(extra_tiles):
            extra = mapbox_vector_tile.encode([{"name": "roads", "features": [
                {"geometry": "POINT(1 1)", "properties": {"kind": "minor", "n": i}}]}])
            writer.write_tile(zxy_to_tileid(14, 10900 + i % 250, 9000 + i // 250), gzip.compress(extra))
        writer.finalize(
            {
                "tile_type": TileType.MVT,
                "tile_compression": Compression.GZIP,
                "min_zoom": 0,
                "max_zoom": 14,
                "min_lon_e7": int(bounds[0] * 1e7),
                "min_lat_e7": int(bounds[1] * 1e7),
                "max_lon_e7": int(bounds[2] * 1e7),
                "max_lat_e7": int(bounds[3] * 1e7),
                "center_zoom": 10,
                "center_lon_e7": int(57.5 * 1e7),
                "center_lat_e7": int(-20.2 * 1e7),
            },
            {
                "attribution": attribution,
                "vector_layers": [{"id": layer["name"], "fields": {}} for layer in layers],
            },
        )


SAMPLE_LAYERS = [
    {"name": "earth", "features": [{"geometry": "POLYGON((0 0,4096 0,4096 4096,0 4096,0 0))",
                                    "properties": {"kind": "earth"}}]},
    {"name": "roads", "features": [
        {"geometry": "LINESTRING(10 10,2000 2000)",
         "properties": {"kind": "motorway", "ref": "M1", "oneway": 1}},
        {"geometry": "LINESTRING(100 10,200 3000)",
         "properties": {"kind": "secondary", "ref": "B28", "roundabout": True}},
    ]},
    {"name": "places", "features": [
        {"geometry": "POINT(2048 2048)",
         "properties": {"kind": "city", "name": "Port-Louis", "name:en": "Port Louis", "name:fr": "Port-Louis"}},
    ]},
]


@unittest.skipIf(mapbox_vector_tile is None, "pmtiles and mapbox-vector-tile are not installed")
class CheckPmtilesTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.dir.name, "mauritius.pmtiles")

    def tearDown(self):
        self.dir.cleanup()

    def test_good_file_passes(self):
        write_pmtiles(self.path, SAMPLE_LAYERS)
        summary, problems = check_pmtiles.check(
            self.path, MU_BOX, ["earth", "roads", "places"], ["roads.ref=M1", "places.name:fr", "roads.roundabout"])
        self.assertEqual(problems, [])
        self.assertEqual(summary["tiles"], 2)
        self.assertEqual(summary["tiles_per_zoom"], {"10": 1, "14": 1})
        self.assertEqual(summary["layers"]["roads"]["features"], 4)
        self.assertIn("M1", summary["road_refs_sample"])

    def test_leaf_directories_are_read(self):
        write_pmtiles(self.path, SAMPLE_LAYERS, extra_tiles=40000)
        with open(self.path, "rb") as f:
            header = check_pmtiles.read_header(f.read(check_pmtiles.HEADER_LEN))
        self.assertGreater(header["leaf_length"], 0, "test file should have leaf directories")
        summary, problems = check_pmtiles.check(self.path, MU_BOX, ["roads"], ["roads.ref=M1"])
        self.assertEqual(problems, [])
        self.assertEqual(summary["tiles"], 40002)
        self.assertEqual(summary["layers"]["roads"]["features"], 40004)

    def test_missing_layer_and_value_fail(self):
        write_pmtiles(self.path, SAMPLE_LAYERS)
        _, problems = check_pmtiles.check(self.path, MU_BOX, ["pois"], ["roads.ref=M3", "roads.tunnel"])
        self.assertEqual(len(problems), 4, problems)

    def test_layer_outside_protomaps_set_fails(self):
        layers = SAMPLE_LAYERS + [{"name": "waterways", "features": [
            {"geometry": "LINESTRING(0 0,100 100)", "properties": {"kind": "river"}}]}]
        write_pmtiles(self.path, layers)
        _, problems = check_pmtiles.check(self.path, MU_BOX, only_protomaps=True)
        self.assertEqual(problems, ["layer 'waterways' is not a Protomaps basemap v4 layer"])
        write_pmtiles(self.path, SAMPLE_LAYERS)
        _, problems = check_pmtiles.check(self.path, MU_BOX, only_protomaps=True)
        self.assertEqual(problems, [])

    def test_bounds_outside_box_fail(self):
        # Rodrigues bounds checked against the main island box
        write_pmtiles(self.path, SAMPLE_LAYERS, bounds=(63.20, -19.90, 63.60, -19.55))
        _, problems = check_pmtiles.check(self.path, MU_BOX)
        self.assertTrue(any("outside the expected box" in p for p in problems), problems)

    def test_missing_attribution_fails(self):
        write_pmtiles(self.path, SAMPLE_LAYERS, attribution="")
        _, problems = check_pmtiles.check(self.path, MU_BOX)
        self.assertTrue(any("OpenStreetMap" in p for p in problems), problems)

    def test_cli_exit_codes(self):
        write_pmtiles(self.path, SAMPLE_LAYERS)
        self.assertEqual(check_pmtiles.main([self.path, "--layers", "roads", "--expect", "roads.ref=M1"]), 0)
        self.assertEqual(check_pmtiles.main([self.path, "--layers", "transit"]), 1)

    def test_not_pmtiles_fails(self):
        with open(self.path, "wb") as f:
            f.write(b"\x1f\x8b" + b"\0" * 200)
        self.assertEqual(check_pmtiles.main([self.path]), 1)
        open(self.path, "wb").close()
        self.assertEqual(check_pmtiles.main([self.path]), 1)


if __name__ == "__main__":
    unittest.main()
