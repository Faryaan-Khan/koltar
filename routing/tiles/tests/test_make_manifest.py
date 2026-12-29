"""Tests for scripts/make_manifest.py.

Packs are written with the reference `pmtiles` writer (see test_check_pmtiles);
the .osm.pbf header is encoded here by hand, so the date reader is tested
without osmium.

    python3 -m unittest discover -s tiles/tests
"""
import contextlib
import datetime as dt
import hashlib
import io
import json
import os
import struct
import sys
import tempfile
import unittest
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "scripts"))
sys.path.insert(0, HERE)

import make_manifest  # noqa: E402
from test_check_pmtiles import SAMPLE_LAYERS, mapbox_vector_tile, write_pmtiles  # noqa: E402

MU_BOUNDS = (57.30, -20.53, 57.81, -19.97)
ROD_BOUNDS = (63.33, -19.76, 63.50, -19.66)
CONTRACT_KEYS = ["id", "name_en", "name_fr", "version", "url", "sha256", "bytes", "bbox"]


def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def field(number, wire, payload):
    key = varint((number << 3) | wire)
    if wire == 0:
        return key + varint(payload)
    return key + varint(len(payload)) + payload


def write_pbf_header(path, timestamp=None, compress=True):
    block = field(4, 2, b"OsmSchema-V0.6") + field(4, 2, b"DenseNodes")
    if timestamp is not None:
        block += field(32, 0, timestamp)
    blob = field(2, 0, len(block)) + field(3, 2, zlib.compress(block)) if compress else field(1, 2, block)
    blob_header = field(1, 2, b"OSMHeader") + field(3, 0, len(blob))
    with open(path, "wb") as f:
        f.write(struct.pack(">I", len(blob_header)) + blob_header + blob)


class OsmDateTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.dir.name, "x.osm.pbf")

    def tearDown(self):
        self.dir.cleanup()

    def test_replication_timestamp_is_the_version(self):
        ts = int(dt.datetime(2026, 12, 29, 20, 21, 2, tzinfo=dt.timezone.utc).timestamp())
        for compress in (True, False):
            write_pbf_header(self.path, ts, compress)
            self.assertEqual(make_manifest.osm_data_date(self.path), "2026-12-29")

    def test_missing_timestamp_or_bad_file_fails(self):
        write_pbf_header(self.path, None)
        with self.assertRaises(make_manifest.ManifestError):
            make_manifest.osm_data_date(self.path)
        with open(self.path, "wb") as f:
            f.write(b"PMTiles\x03")
        with self.assertRaises(make_manifest.ManifestError):
            make_manifest.osm_data_date(self.path)


@unittest.skipIf(mapbox_vector_tile is None, "pmtiles and mapbox-vector-tile are not installed")
class ManifestTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.packs = self.dir.name
        write_pmtiles(os.path.join(self.packs, "mauritius.pmtiles"), SAMPLE_LAYERS, bounds=MU_BOUNDS)
        write_pmtiles(os.path.join(self.packs, "rodrigues.pmtiles"), SAMPLE_LAYERS, bounds=ROD_BOUNDS)
        self.out = os.path.join(self.packs, "out", "manifest.json")

    def tearDown(self):
        self.dir.cleanup()

    def test_manifest_has_the_contract_shape(self):
        code = make_manifest.main(["build", "--packs", self.packs, "--version", "2026-12-30", "--out", self.out])
        self.assertEqual(code, 0)
        with open(self.out, encoding="utf-8") as f:
            manifest = json.load(f)
        self.assertEqual(list(manifest), ["regions"])
        mu, rod = manifest["regions"]
        for region in (mu, rod):
            self.assertEqual(list(region), CONTRACT_KEYS)
            self.assertEqual(region["version"], "2026-12-30")
        self.assertEqual((mu["id"], mu["name_en"], mu["name_fr"]), ("mu", "Mauritius", "Maurice"))
        self.assertEqual((rod["id"], rod["name_en"], rod["name_fr"]), ("rod", "Rodrigues", "Rodrigues"))
        self.assertEqual(mu["url"], "@RELEASE_URL@/mauritius.pmtiles")

        path = os.path.join(self.packs, "mauritius.pmtiles")
        with open(path, "rb") as f:
            data = f.read()
        self.assertEqual(mu["sha256"], hashlib.sha256(data).hexdigest())
        self.assertEqual(mu["bytes"], len(data))
        self.assertEqual(mu["bbox"], [57.3, -20.53, 57.81, -19.97])
        self.assertEqual(rod["bbox"], [63.33, -19.76, 63.5, -19.66])

    def test_bbox_rounds_outwards(self):
        write_pmtiles(os.path.join(self.packs, "mauritius.pmtiles"), SAMPLE_LAYERS,
                      bounds=(57.300049, -20.530051, 57.810011, -19.969999))
        manifest = make_manifest.build_manifest(self.packs, "2026-12-30")
        self.assertEqual(manifest["regions"][0]["bbox"], [57.3, -20.5301, 57.8101, -19.9699])

    def test_fill_url_replaces_the_placeholder(self):
        make_manifest.main(["build", "--packs", self.packs, "--version", "2026-12-30", "--out", self.out])
        base = "https://github.com/example/koltar/releases/download/tiles-2026-12-30/"
        self.assertEqual(make_manifest.main(["fill-url", self.out, "--base-url", base]), 0)
        with open(self.out, encoding="utf-8") as f:
            urls = [r["url"] for r in json.load(f)["regions"]]
        self.assertEqual(urls, [base + "mauritius.pmtiles", base + "rodrigues.pmtiles"])
        # A second fill finds no placeholder, and plain http is refused.
        self.assertEqual(make_manifest.main(["fill-url", self.out, "--base-url", base]), 1)
        make_manifest.main(["build", "--packs", self.packs, "--version", "2026-12-30", "--out", self.out])
        self.assertEqual(make_manifest.main(["fill-url", self.out, "--base-url", "http://example.org"]), 1)

    def test_version_from_the_extract(self):
        pbf = os.path.join(self.packs, "src.osm.pbf")
        write_pbf_header(pbf, int(dt.datetime(2026, 12, 28, tzinfo=dt.timezone.utc).timestamp()))
        self.assertEqual(make_manifest.main(["build", "--packs", self.packs, "--osm-pbf", pbf, "--out", self.out]), 0)
        with open(self.out, encoding="utf-8") as f:
            self.assertEqual({r["version"] for r in json.load(f)["regions"]}, {"2026-12-28"})

    def test_missing_pack_fails_unless_allowed(self):
        os.remove(os.path.join(self.packs, "rodrigues.pmtiles"))
        args = ["build", "--packs", self.packs, "--version", "2026-12-30", "--out", self.out]
        self.assertEqual(make_manifest.main(args), 1)
        self.assertEqual(make_manifest.main(args + ["--allow-missing"]), 0)
        with open(self.out, encoding="utf-8") as f:
            self.assertEqual([r["id"] for r in json.load(f)["regions"]], ["mu"])

    def test_bad_version_is_refused(self):
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            make_manifest.main(["build", "--packs", self.packs, "--version", "30/12/2026"])


if __name__ == "__main__":
    unittest.main()
