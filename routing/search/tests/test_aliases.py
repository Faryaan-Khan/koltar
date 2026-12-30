import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

from mu_search import aliases, resolve
from mu_search.photon import PhotonClient
from tests.fake_photon import FakePhoton

FIXTURES = Path(__file__).parent / "fixtures"
CONTRACT_KEYS = ["id", "names", "aliases", "lat", "lng", "kind"]


class AliasesTest(unittest.TestCase):
    """local-names.csv -> resolve (stand-in Photon) -> aliases.json, against a committed expected file."""

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.photon = PhotonClient("http://photon.test", fetch=FakePhoton())

    def run_quiet(self, fn, *args, **kwargs):
        with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            return fn(*args, **kwargs)

    def build(self, csv_path, *extra):
        resolved = self.tmp / "resolved.json"
        self.run_quiet(resolve.main, [str(csv_path), str(resolved)], photon=self.photon)
        out = self.tmp / "data" / "aliases.json"
        code = self.run_quiet(aliases.main, [str(resolved), str(out), *extra])
        return code, out

    def test_matches_expected_fixture(self):
        code, out = self.build(FIXTURES / "alias_names.csv")
        self.assertEqual(code, 0)
        got = json.loads(out.read_text(encoding="utf-8"))
        expected = json.loads((FIXTURES / "aliases_expected.json").read_text(encoding="utf-8"))
        self.assertEqual(got, expected)
        for entry in got:
            self.assertEqual(list(entry), CONTRACT_KEYS)
            self.assertEqual(set(entry["names"]), {"en", "fr"})

    def test_positions_come_from_the_index(self):
        _, out = self.build(FIXTURES / "alias_names.csv")
        features = json.loads((FIXTURES / "photon_features.json").read_text(encoding="utf-8"))["features"]
        index = {tuple(f["geometry"]["coordinates"]) for f in features}
        for entry in json.loads(out.read_text(encoding="utf-8")):
            self.assertIn((entry["lng"], entry["lat"]), index, entry["id"])

    def test_unresolved_rows_are_reported_and_left_out(self):
        _, out = self.build(FIXTURES / "alias_names.csv")
        ids = [e["id"] for e in json.loads(out.read_text(encoding="utf-8"))]
        self.assertNotIn("jumbo-phoenix", ids)
        report = (out.parent / "aliases.unresolved.txt").read_text(encoding="utf-8")
        self.assertIn("low\tJumbo Phoenix\tJumbo\tno matching OSM object", report)

    def test_unresolved_high_row_fails(self):
        csv_path = self.tmp / "names.csv"
        lines = (FIXTURES / "alias_names.csv").read_text(encoding="utf-8").splitlines()
        lines.append("Nowhere,,Nowhere At All,,,,place,mu,high,")
        csv_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        code, out = self.build(csv_path)
        self.assertEqual(code, 2)
        self.assertTrue(out.exists(), "aliases.json is still written for review")

    def test_strict_fails_on_any_unresolved_row(self):
        self.assertEqual(self.build(FIXTURES / "alias_names.csv", "--strict")[0], 2)

    def test_ids_stay_unique(self):
        resolved = json.loads((FIXTURES / "local_resolved.json").read_text(encoding="utf-8"))
        from mu_search.local_names import LocalPlace

        places = [LocalPlace.from_json(p) for p in resolved["places"]]
        twin = LocalPlace.from_json({**resolved["places"][0], "osm_id": 999999})
        entries = aliases.build_aliases(places + [twin])
        ids = [e["id"] for e in entries]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertIn("caudan-2", ids)


if __name__ == "__main__":
    unittest.main()
