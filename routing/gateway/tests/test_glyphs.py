"""GET /fonts/{fontstack}/{range}.pbf: lookup, stack fallback, caching and path checks."""

import http.client
import os
import tempfile
import unittest

from mu_gateway import glyphs

from tests.test_app import GatewayCase

REGULAR = "Atkinson Hyperlegible Next Regular"
BOLD = "Atkinson Hyperlegible Next Bold"


class ParseTest(unittest.TestCase):
    def test_maplibre_paths(self):
        self.assertEqual(glyphs.parse("/fonts/Atkinson%20Hyperlegible%20Next%20Regular/0-255.pbf"), ([REGULAR], "0-255.pbf"))
        names, rng = glyphs.parse("/fonts/Atkinson%20Hyperlegible%20Next%20Bold%2CAtkinson%20Hyperlegible%20Next%20Regular/8192-8447.pbf")
        self.assertEqual((names, rng), ([BOLD, REGULAR], "8192-8447.pbf"))
        # Some clients send the stack without percent-encoding
        self.assertEqual(glyphs.parse("/fonts/A Regular,B Regular/256-511.pbf")[0], ["A Regular", "B Regular"])

    def test_rejected(self):
        bad = [
            "/fonts/../etc/0-255.pbf",
            "/fonts/%2E%2E/0-255.pbf",
            "/fonts/%2E%2E%2Fsecret/0-255.pbf",
            "/fonts/a%2Fb/0-255.pbf",
            "/fonts//etc/passwd",
            "/fonts/%2Fetc%2Fpasswd/0-255.pbf",
            "/fonts/A/0-255.pbf/x",
            "/fonts/A/0-256.pbf",
            "/fonts/A/1-256.pbf",
            "/fonts/A/65536-65791.pbf",
            "/fonts/A/0-255.json",
            "/fonts/A/..",
            "/fonts/A.Regular/0-255.pbf",
            "/fonts/A%00/0-255.pbf",
            "/fonts/%FF/0-255.pbf",
            "/fonts/,/0-255.pbf",
            "/fonts/" + ",".join(["A"] * 9) + "/0-255.pbf",
            "/fonts/A",
        ]
        for path in bad:
            with self.subTest(path=path), self.assertRaises(glyphs.BadGlyphRequest):
                glyphs.parse(path)


class GlyphHttpTest(GatewayCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = os.path.join(self.tmp.name, "glyphs")
        self.root = root
        for name, ranges in ((REGULAR, ("0-255", "256-511", "8192-8447")), (BOLD, ("0-255",))):
            os.makedirs(os.path.join(root, name))
            for rng in ranges:
                with open(os.path.join(root, name, f"{rng}.pbf"), "wb") as f:
                    f.write(f"{name}|{rng}".encode())
        # A file next to the glyph folder that must never be served, and a link pointing at it.
        with open(os.path.join(self.tmp.name, "secret.pbf"), "wb") as f:
            f.write(b"secret")
        os.makedirs(os.path.join(root, "Leak Regular"))
        os.symlink(os.path.join(self.tmp.name, "secret.pbf"), os.path.join(root, "Leak Regular", "0-255.pbf"))
        self.settings_extra = {"glyphs_dir": root}
        super().setUp()
        self.addCleanup(self.tmp.cleanup)

    def get(self, path, headers=None, method="GET"):
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_address[1], timeout=10)
        try:
            conn.request(method, path, headers=headers or {})
            resp = conn.getresponse()
            return resp.status, {k.lower(): v for k, v in resp.getheaders()}, resp.read()
        finally:
            conn.close()

    def test_served_with_long_cache(self):
        status, headers, body = self.get("/fonts/Atkinson%20Hyperlegible%20Next%20Regular/0-255.pbf")
        self.assertEqual(status, 200)
        self.assertEqual(body, f"{REGULAR}|0-255".encode())
        self.assertEqual(headers["content-type"], "application/x-protobuf")
        self.assertIn("max-age=2592000", headers["cache-control"])
        self.assertEqual(headers["access-control-allow-origin"], "*")
        self.assertTrue(headers["etag"].startswith('"'))

    def test_stack_fallback_in_order(self):
        stack = "Atkinson%20Hyperlegible%20Next%20Bold%2CAtkinson%20Hyperlegible%20Next%20Regular"
        self.assertEqual(self.get(f"/fonts/{stack}/0-255.pbf")[2], f"{BOLD}|0-255".encode())
        # Bold has no 8192-8447, so Regular answers
        self.assertEqual(self.get(f"/fonts/{stack}/8192-8447.pbf")[2], f"{REGULAR}|8192-8447".encode())
        self.assertEqual(self.get(f"/fonts/Missing%20Font,{REGULAR.replace(' ', '%20')}/256-511.pbf")[0], 200)

    def test_missing_range_and_stack_404(self):
        self.assertEqual(self.get("/fonts/Atkinson%20Hyperlegible%20Next%20Regular/512-767.pbf")[0], 404)
        self.assertEqual(self.get("/fonts/Nope%20Regular/0-255.pbf")[0], 404)
        _, headers, _ = self.get("/fonts/Nope%20Regular/0-255.pbf")
        self.assertEqual(headers["cache-control"], "no-store")

    def test_paths_outside_the_folder_rejected(self):
        for path in ("/fonts/..%2Fsecret/0-255.pbf", "/fonts/%2E%2E/secret.pbf", "/fonts/../secret.pbf",
                     "/fonts/Atkinson%20Hyperlegible%20Next%20Regular/..%2F..%2Fsecret.pbf",
                     "/fonts/Atkinson%20Hyperlegible%20Next%20Regular/0-255.pbf%00"):
            with self.subTest(path=path):
                status, _, body = self.get(path)
                self.assertIn(status, (400, 404))
                self.assertNotIn(b"secret", body)
        status, _, body = self.get("/fonts/Leak%20Regular/0-255.pbf")
        self.assertEqual(status, 404)
        self.assertNotEqual(body, b"secret")

    def test_etag_revalidation(self):
        path = "/fonts/Atkinson%20Hyperlegible%20Next%20Regular/256-511.pbf"
        etag = self.get(path)[1]["etag"]
        status, headers, body = self.get(path, {"If-None-Match": etag})
        self.assertEqual((status, body), (304, b""))
        self.assertEqual(headers["etag"], etag)
        self.assertEqual(self.get(path, {"If-None-Match": '"other"'})[0], 200)

    def test_head(self):
        status, headers, body = self.get("/fonts/Atkinson%20Hyperlegible%20Next%20Regular/0-255.pbf", method="HEAD")
        self.assertEqual((status, body), (200, b""))
        self.assertEqual(headers["content-length"], str(len(f"{REGULAR}|0-255")))


class NoGlyphDirTest(GatewayCase):
    def test_404_when_not_configured(self):
        status, _, payload = self.request("GET", "/fonts/Atkinson%20Hyperlegible%20Next%20Regular/0-255.pbf")
        self.assertEqual(status, 404)
        self.assertIn("error", payload)


if __name__ == "__main__":
    unittest.main()
