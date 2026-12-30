import csv
import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

from mu_search.local_names import CSV_COLUMNS, LocalIndex, read_csv
from mu_search.photon import PhotonClient
from mu_search.resolve import main, resolve_all
from tests.fake_photon import FakePhoton

AIRPORT = "Sir Seewoosagur Ramgoolam International Airport"


class ResolveTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.photon = PhotonClient("http://photon.test", fetch=FakePhoton())

    def write_csv(self, rows):
        path = self.tmp / "names.csv"
        with open(path, "w", newline="", encoding="utf-8") as handle:
            writer = csv.writer(handle)
            writer.writerow(CSV_COLUMNS)
            writer.writerows(rows)
        return path

    def test_resolves_by_name_tag_and_locality(self):
        path = self.write_csv([
            ["Plaisance Airport", "Aéroport de Plaisance", AIRPORT, "", "aeroway:aerodrome", "", "airport", "mu", "high", ""],
            ["Caudan", "Le Caudan", "Caudan Waterfront", "", "", "Port Louis", "shopping", "mu", "medium", ""],
            ["Rodrigues Airport", "", "Sir Gaëtan Duval Airport", "", "aeroway:aerodrome", "", "airport", "rod", "medium", ""],
            ["Grand Bay", "", "Grand Baie", "", "place", "", "place", "mu", "high", ""],
        ])
        outcomes = resolve_all(read_csv(path), self.photon)
        got = {o.row.alias: (o.place.osm_type, o.place.osm_id) for o in outcomes}
        self.assertEqual(got, {
            "Plaisance Airport": ("W", 1030),
            "Caudan": ("W", 1001),
            "Rodrigues Airport": ("W", 1071),
            "Grand Bay": ("N", 1040),
        })
        caudan = outcomes[1].place
        self.assertEqual(caudan.osm_name, "Le Caudan Waterfront")
        self.assertEqual((caudan.lat, caudan.lon), (-20.161, 57.497))

    def test_pinned_osm_id_wins(self):
        path = self.write_csv([["Caudan village", "", "Caudan", "N1002", "", "", "place", "mu", "medium", ""]])
        [outcome] = resolve_all(read_csv(path), self.photon)
        self.assertEqual(outcome.place.key, ("N", 1002))

    def test_wrong_island_or_locality_not_resolved(self):
        path = self.write_csv([
            ["Airport", "", AIRPORT, "", "", "", "airport", "rod", "medium", ""],
            ["Caudan", "", "Caudan Waterfront", "", "", "Curepipe", "shopping", "mu", "medium", ""],
            ["Jumbo Phoenix", "", "Jumbo", "", "", "Phoenix", "shopping", "mu", "low", ""],
        ])
        outcomes = resolve_all(read_csv(path), self.photon)
        self.assertTrue(all(o.place is None for o in outcomes))

    def run_main(self, rows, *extra):
        path = self.write_csv(rows)
        out = self.tmp / "out" / "resolved.json"
        with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            code = main([str(path), str(out), *extra], photon=self.photon)
        return code, out

    def test_main_writes_loadable_file(self):
        code, out = self.run_main([
            ["Plaisance Airport", "Aéroport de Plaisance", AIRPORT, "", "aeroway:aerodrome", "", "airport", "mu", "high", ""],
            ["Jumbo Phoenix", "", "Jumbo", "", "", "Phoenix", "shopping", "mu", "low", ""],
        ])
        self.assertEqual(code, 0)
        data = json.loads(out.read_text(encoding="utf-8"))
        self.assertEqual(len(data["places"]), 1)
        self.assertEqual(data["unresolved"][0]["alias"], "Jumbo Phoenix")
        index = LocalIndex.load(out)
        self.assertEqual(index.find("plaisance")[0].place.osm_id, 1030)

    def test_main_fails_on_unresolved_high_row(self):
        code, _ = self.run_main([["Nowhere", "", "Nowhere At All", "", "", "", "place", "mu", "high", ""]])
        self.assertEqual(code, 2)

    def test_strict_fails_on_any_unresolved_row(self):
        row = ["Jumbo Phoenix", "", "Jumbo", "", "", "Phoenix", "shopping", "mu", "low", ""]
        self.assertEqual(self.run_main([row])[0], 0)
        self.assertEqual(self.run_main([row], "--strict")[0], 2)

    def test_photon_down_reported_per_row(self):
        photon = PhotonClient("http://photon.test", fetch=FakePhoton(fail=True))
        path = self.write_csv([["Grand Bay", "", "Grand Baie", "", "place", "", "place", "mu", "high", ""]])
        [outcome] = resolve_all(read_csv(path), photon)
        self.assertIsNone(outcome.place)
        self.assertIn("photon error", outcome.reason)


if __name__ == "__main__":
    unittest.main()
