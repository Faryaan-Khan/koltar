import io
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

from mu_search import photon_export

EXPORT = Path(__file__).parent / "fixtures" / "export"
BASE = "https://download1.graphhopper.com/public"
COUNTRY_URL = f"{BASE}/africa/mauritius/index.html"
CONTINENT_URL = f"{BASE}/africa/index.html"


def page(name: str, url: str) -> list[str]:
    return photon_export.links((EXPORT / name).read_text(encoding="utf-8"), url)


class LinksTest(unittest.TestCase):
    def test_relative_links_are_resolved_against_the_page(self):
        found = page("africa.html", CONTINENT_URL)
        self.assertIn(f"{BASE}/africa/photon-dump-africa-1.0-latest.jsonl.zst", found)
        self.assertIn(f"{BASE}/africa/mauritius/", found)
        self.assertIn(f"{BASE}/", found)  # the "../" link
        self.assertIn(f"{BASE}/africa/photon-dump-africa-1.1-latest.jsonl.zst", found)  # root-relative

    def test_only_https_links_on_the_export_host_count(self):
        self.assertTrue(photon_export.on_export_host(f"{BASE}/africa/x.jsonl.zst", BASE))
        self.assertFalse(photon_export.on_export_host("http://download1.graphhopper.com/public/x", BASE))
        self.assertFalse(photon_export.on_export_host("https://mirror.example.org/public/x", BASE))
        self.assertFalse(photon_export.on_export_host("https://download1.graphhopper.com.example.org/public/x", BASE))
        self.assertFalse(photon_export.on_export_host("https://user@download1.graphhopper.com/public/x", BASE))
        self.assertFalse(photon_export.on_export_host("https://download1.graphhopper.com/other/x", BASE))
        self.assertFalse(photon_export.on_export_host(f"{BASE}/../private/x", BASE))
        self.assertFalse(photon_export.on_export_host(f"{BASE}/africa/x y.jsonl.zst", BASE))
        self.assertFalse(photon_export.on_export_host(f"{BASE}/africa/x\n.jsonl.zst", BASE))

    def test_dump_names_are_parsed(self):
        found = photon_export.dumps(page("africa.html", CONTINENT_URL), BASE, ("africa",))
        self.assertEqual(sorted((d.major, d.minor) for d in found), [(0, 7), (1, 0), (1, 1)])
        self.assertTrue(all(d.url.endswith(".jsonl.zst") for d in found))  # no .md5, no photon-db


class ChooseTest(unittest.TestCase):
    def setUp(self):
        self.country = page("mauritius.html", COUNTRY_URL)
        self.continent = page("africa.html", CONTINENT_URL)

    def test_country_dump_with_the_same_major_minor_wins(self):
        chosen = photon_export.choose(self.country, self.continent, BASE, (1, 3))
        self.assertEqual(chosen.url, f"{BASE}/africa/mauritius/photon-dump-mauritius-1.3-latest.jsonl.zst")

    def test_newest_same_major_when_minor_differs(self):
        chosen = photon_export.choose(self.country, self.continent, BASE, (1, 2))
        self.assertEqual(chosen.url, f"{BASE}/africa/mauritius/photon-dump-mauritius-1.3-latest.jsonl.zst")
        chosen = photon_export.choose([], self.continent, BASE, (1, 3))
        self.assertEqual(chosen.url, f"{BASE}/africa/photon-dump-africa-1.1-latest.jsonl.zst")

    def test_continent_dump_when_the_country_has_none_for_this_major(self):
        old = page("mauritius-old.html", COUNTRY_URL)
        chosen = photon_export.choose(old, self.continent, BASE, (1, 3))
        self.assertEqual(chosen.area, "africa")
        self.assertEqual((chosen.major, chosen.minor), (1, 1))

    def test_continent_dump_when_the_country_page_is_missing(self):
        chosen = photon_export.choose([], self.continent, BASE, (1, 0))
        self.assertEqual(chosen.url, f"{BASE}/africa/photon-dump-africa-1.0-latest.jsonl.zst")

    def test_other_major_is_never_picked(self):
        self.assertIsNone(photon_export.choose(self.country, self.continent, BASE, (2, 0)))
        chosen = photon_export.choose(self.country, self.continent, BASE, (0, 7))
        self.assertEqual(chosen.url, f"{BASE}/africa/mauritius/photon-dump-mauritius-0.7-latest.jsonl.zst")

    def test_newest_dated_release_dump_wins_for_photon_1(self):
        listing = page("africa-release.html", CONTINENT_URL)
        chosen = photon_export.choose([], listing, BASE, (1, 3))
        self.assertEqual(chosen.url, f"{BASE}/africa/photon-dump-africa-release-261227.jsonl.zst")
        self.assertEqual(chosen.stamp, 261227)

    def test_versioned_dump_when_asked_or_for_photon_0(self):
        listing = page("africa-release.html", CONTINENT_URL)
        chosen = photon_export.choose([], listing, BASE, (1, 3), prefer="versioned")
        self.assertEqual(chosen.url, f"{BASE}/africa/photon-dump-africa-1.0-latest.jsonl.zst")
        self.assertIsNone(photon_export.choose([], listing, BASE, (0, 7)))  # 0.7 has only an .md5 here

    def test_master_dumps_are_never_picked(self):
        listing = page("africa-release.html", CONTINENT_URL)
        urls = [d.url for d in photon_export.dumps(listing, BASE, ("africa",))]
        self.assertFalse([u for u in urls if "master" in u])

    def test_version_must_be_major_minor(self):
        self.assertEqual(photon_export.parse_version("1.3.0"), (1, 3))
        self.assertEqual(photon_export.parse_version("1.3"), (1, 3))
        with self.assertRaises(ValueError):
            photon_export.parse_version("latest")


class CliTest(unittest.TestCase):
    def run_cli(self, country: str | None, continent: str | None, version: str = "1.3.0"):
        tmp = Path(tempfile.mkdtemp())
        out = tmp / "dump-url"

        def spec(name, url):
            return f"{EXPORT / name if name else tmp / 'missing.html'}={url}"

        stdout, stderr = io.StringIO(), io.StringIO()
        with redirect_stdout(stdout), redirect_stderr(stderr):
            code = photon_export.main([
                "--photon-version", version, "--export-base", BASE,
                "--country", spec(country, COUNTRY_URL),
                "--continent", spec(continent, CONTINENT_URL),
                "--out", str(out),
            ])
        return code, out, stdout.getvalue(), stderr.getvalue()

    def test_writes_the_chosen_url_and_prints_the_links(self):
        code, out, stdout, _ = self.run_cli("mauritius.html", "africa.html")
        self.assertEqual(code, 0)
        self.assertEqual(out.read_text().strip(), f"{BASE}/africa/mauritius/photon-dump-mauritius-1.3-latest.jsonl.zst")
        self.assertIn(f"-- {COUNTRY_URL}: 5 links", stdout)
        self.assertIn("photon-db-africa-1.0-latest.tar.bz2", stdout)
        self.assertIn("chosen (country dump, version 1.3)", stdout)

    def test_missing_country_page_falls_back_to_africa(self):
        code, out, stdout, _ = self.run_cli(None, "africa.html")
        self.assertEqual(code, 0)
        self.assertIn("photon-dump-africa-1.1-latest", out.read_text())
        self.assertIn(f"-- {COUNTRY_URL}: 0 links", stdout)

    def test_fails_with_the_listing_when_nothing_fits(self):
        code, out, stdout, stderr = self.run_cli("mauritius-old.html", None)
        self.assertEqual(code, 1)
        self.assertFalse(out.exists())
        self.assertIn("photon-dump-mauritius-0.7-latest.jsonl.zst", stdout)
        self.assertIn("no Photon 1.x JSON dump", stderr)
        self.assertIn("PHOTON_DUMP_URL", stderr)


if __name__ == "__main__":
    unittest.main()
