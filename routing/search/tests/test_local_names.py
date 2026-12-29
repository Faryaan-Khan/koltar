import csv
import tempfile
import unittest
from pathlib import Path

from mu_search.islands import island_for
from mu_search.local_names import CSV_COLUMNS, LocalIndex, read_csv
from mu_search.normalize import normalize

ROOT = Path(__file__).resolve().parents[1]
FIXTURES = Path(__file__).parent / "fixtures"


class LocalNamesCsvTest(unittest.TestCase):
    def setUp(self):
        self.rows = read_csv(ROOT / "local-names.csv")

    def test_size(self):
        self.assertGreaterEqual(len(self.rows), 30)
        self.assertLessEqual(len(self.rows), 60)

    def test_no_coordinates_in_csv(self):
        for column in CSV_COLUMNS:
            self.assertNotIn(column, {"lat", "lon", "latitude", "longitude", "coordinates"})

    def test_aliases_unique_after_folding(self):
        seen = {}
        for row in self.rows:
            key = normalize(row.alias)
            self.assertNotIn(key, seen, f"{row.alias!r} repeats {seen.get(key)!r}")
            seen[key] = row.alias

    def test_both_islands_and_requested_names_present(self):
        self.assertEqual({row.island for row in self.rows}, {"mu", "rod"})
        aliases = {normalize(row.alias) for row in self.rows}
        for wanted in ["Jumbo Phoenix", "Caudan", "Pont Fer", "Bagatelle", "Ebène", "Phoenix roundabout",
                       "Victoria Square", "SSR International Airport", "Plaisance Airport"]:
            self.assertIn(normalize(wanted), aliases)

    def test_french_form_differs_when_given(self):
        for row in self.rows:
            if row.alias_fr:
                self.assertNotEqual(normalize(row.alias_fr), normalize(row.alias), row.alias)

    def _write(self, rows):
        handle = tempfile.NamedTemporaryFile("w", suffix=".csv", delete=False, encoding="utf-8", newline="")
        writer = csv.writer(handle)
        writer.writerows(rows)
        handle.close()
        self.addCleanup(Path(handle.name).unlink)
        return handle.name

    def test_rejects_bad_rows(self):
        good = ["Caudan", "", "Caudan Waterfront", "", "", "", "shopping", "mu", "medium", ""]
        cases = {
            "island": good[:7] + ["agalega"] + good[8:],
            "category": good[:6] + ["cafe"] + good[7:],
            "osm_id": good[:3] + ["123"] + good[4:],
            "confidence": good[:8] + ["sure"] + good[9:],
        }
        for name, bad in cases.items():
            with self.subTest(name), self.assertRaises(ValueError):
                read_csv(self._write([CSV_COLUMNS, good, bad]))

    def test_rejects_wrong_header(self):
        with self.assertRaises(ValueError):
            read_csv(self._write([["alias", "lat", "lon"], ["Caudan", "-20", "57"]]))


class LocalIndexTest(unittest.TestCase):
    def setUp(self):
        self.index = LocalIndex.load(FIXTURES / "local_resolved.json")

    def test_missing_file_gives_empty_index(self):
        self.assertEqual(len(LocalIndex.load(FIXTURES / "does-not-exist.json")), 0)

    def test_one_hit_per_osm_object(self):
        hits = self.index.find("caudan")
        self.assertEqual(len(hits), 1)
        self.assertEqual(hits[0].place.alias, "Caudan")

    def test_french_alias_matches(self):
        hits = self.index.find("aeroport de plai")
        self.assertEqual(hits[0].place.alias, "Plaisance Airport")

    def test_island_from_coordinates(self):
        for place in self.index.places:
            self.assertEqual(place.island, island_for(place.lat, place.lon))

    def test_island_filter(self):
        hits = self.index.find("airport", island="rod")
        self.assertEqual([h.place.alias for h in hits], ["Rodrigues Airport"])


if __name__ == "__main__":
    unittest.main()
