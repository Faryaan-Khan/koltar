import io
import json
import re
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

from mu_search import photon_dump

FIXTURES = Path(__file__).parent / "fixtures"
CATEGORY = re.compile(r"^[a-zA-Z0-9_-]+(\.[a-zA-Z0-9_-]+){1,4}$")


class PhotonDumpTest(unittest.TestCase):
    def setUp(self):
        self.entries = json.loads((FIXTURES / "aliases_expected.json").read_text(encoding="utf-8"))

    def test_place_records_follow_the_dump_spec(self):
        records = photon_dump.records(self.entries)
        self.assertEqual(len(records), len(self.entries))
        ids = set()
        for record, entry in zip(records, self.entries):
            self.assertEqual(record["type"], "Place")
            self.assertIsInstance(record["content"], list)
            [place] = record["content"]
            self.assertEqual(place["centroid"], [entry["lng"], entry["lat"]])
            self.assertEqual(place["country_code"], "mu")
            self.assertEqual(len(place["object_type"]), 1)
            self.assertTrue(0.0 <= place["importance"] <= 1.0)
            self.assertNotIn(place["place_id"], ids)
            ids.add(place["place_id"])
            for category in place["categories"]:
                self.assertRegex(category, CATEGORY)
                self.assertLessEqual(len(category), 200)
            self.assertEqual(place["name"]["name:en"], entry["names"]["en"])
            self.assertEqual(place["name"]["name:fr"], entry["names"]["fr"])

    def test_aliases_become_alternative_names(self):
        [airport] = photon_dump.records(self.entries[:1])
        name = airport["content"][0]["name"]
        self.assertEqual(name["name"], "SSR International Airport")
        self.assertEqual(name["alt_name"], "Plaisance Airport;Aéroport de Plaisance")
        [grand_bay] = photon_dump.records([e for e in self.entries if e["id"] == "grand-bay"])
        self.assertNotIn("alt_name", grand_bay["content"][0]["name"])

    def test_position_outside_coverage_is_refused(self):
        bad = dict(self.entries[0], lat=-20.88, lng=55.45)  # Réunion
        with self.assertRaises(ValueError):
            photon_dump.place_record(bad, 1)

    def test_cli_writes_json_lines(self):
        out = Path(tempfile.mkdtemp()) / "aliases.jsonl"
        with redirect_stdout(io.StringIO()):
            code = photon_dump.main([str(FIXTURES / "aliases_expected.json"), str(out), "--header"])
        self.assertEqual(code, 0)
        lines = [json.loads(line) for line in out.read_text(encoding="utf-8").splitlines()]
        self.assertEqual(lines[0]["type"], "NominatimDumpFile")
        self.assertEqual(lines[0]["content"]["version"], "0.1.0")
        self.assertEqual([line["type"] for line in lines[1:]], ["Place"] * len(self.entries))

    def test_cli_fails_on_a_bad_entry(self):
        tmp = Path(tempfile.mkdtemp())
        src = tmp / "aliases.json"
        src.write_text(json.dumps([{"id": "x", "names": {"en": "X"}, "lat": -20.2, "lng": 57.5}]), encoding="utf-8")
        with redirect_stderr(io.StringIO()):
            self.assertEqual(photon_dump.main([str(src), str(tmp / "out.jsonl")]), 1)


if __name__ == "__main__":
    unittest.main()
