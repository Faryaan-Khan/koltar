"""The gateway in front of a real Valhalla, on a small road network built for the test.

Needs ``valhalla_build_config``, ``valhalla_build_tiles``, ``valhalla_build_extract`` and
``valhalla_service`` on PATH plus the ``osmium`` Python module (``pip install pyvalhalla osmium``
gives all of them). Skipped otherwise.

The network, just west of Port Louis: West (1) to East (3) by North Road (1-2-6-7-3) or the
longer South Road (1-4-3), then East Road (3-5).
"""

import json
import shutil
import socket
import subprocess
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from contextlib import ExitStack
from pathlib import Path

from mu_gateway import Gateway, Settings, make_server
from mu_gateway.closures import ClosurePoller
from tests.fakes import FakeBackend, FakePhotonServer

try:
    import osmium
    from osmium.osm.mutable import Node, Way
except ImportError:  # pragma: no cover - depends on the machine
    osmium = None

TOOLS = ("valhalla_build_config", "valhalla_build_tiles", "valhalla_build_extract", "valhalla_service")
MISSING = [t for t in TOOLS if shutil.which(t) is None]

NODES = {1: (57.490, -20.200), 2: (57.492, -20.196), 3: (57.500, -20.200), 4: (57.495, -20.212), 5: (57.505, -20.200),
         6: (57.495, -20.195), 7: (57.498, -20.196), 8: (57.492, -20.190), 9: (57.498, -20.190)}
WAYS = {10: ([1, 2, 6, 7, 3], "primary", "North Road"), 11: ([1, 4, 3], "secondary", "South Road"),
        12: ([3, 5], "primary", "East Road"), 13: ([2, 8], "residential", "Spur A"), 14: ([7, 9], "residential", "Spur B")}

NORTH = [[57.4945, -20.194], [57.4955, -20.194], [57.4955, -20.196], [57.4945, -20.196], [57.4945, -20.194]]
SOUTH = [[57.494, -20.211], [57.496, -20.211], [57.496, -20.213], [57.494, -20.213], [57.494, -20.211]]
WEST = {"lat": -20.1995, "lon": 57.4903}
EAST = {"lat": -20.200, "lon": 57.504}


def write_network(path: Path) -> None:
    meta = dict(version=1, timestamp="2026-12-01T00:00:00Z", changeset=1, uid=1, user="test")
    writer = osmium.SimpleWriter(str(path))
    for node_id, (lon, lat) in sorted(NODES.items()):
        writer.add_node(Node(id=node_id, location=(lon, lat), **meta))
    for way_id, (refs, highway, name) in sorted(WAYS.items()):
        writer.add_way(Way(id=way_id, nodes=refs, tags={"highway": highway, "name": name}, **meta))
    writer.close()


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def closure(ring, fid):
    return {"type": "Feature", "geometry": {"type": "Polygon", "coordinates": [ring]}, "properties": {"id": fid, "kind": "closure"}}


@unittest.skipIf(osmium is None or MISSING, f"needs osmium and {', '.join(MISSING) or 'Valhalla tools'}")
class LiveValhallaTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = Path(tempfile.mkdtemp(prefix="mu-gateway-live-"))
        pbf = cls.tmp / "net.osm.pbf"
        write_network(pbf)
        port = free_port()
        config = subprocess.run(
            ["valhalla_build_config", "--mjolnir-tile-dir", str(cls.tmp / "tiles"),
             "--mjolnir-tile-extract", str(cls.tmp / "valhalla_tiles.tar"),
             "--mjolnir-traffic-extract", str(cls.tmp / "traffic.tar"),
             "--mjolnir-admin", str(cls.tmp / "admin.sqlite"), "--mjolnir-timezone", str(cls.tmp / "tz.sqlite"),
             "--httpd-service-listen", f"tcp://127.0.0.1:{port}",
             "--loki-service-defaults-minimum-reachability", "1",
             "--service-limits-max-exclude-polygons-length", "200000",
             "--service-limits-max-exclude-polygons-vertices", "5000"],
            check=True, capture_output=True, text=True,
        ).stdout
        (cls.tmp / "valhalla.json").write_text(config)
        conf = str(cls.tmp / "valhalla.json")
        subprocess.run(["valhalla_build_tiles", "-c", conf, str(pbf)], check=True, capture_output=True, cwd=cls.tmp)
        subprocess.run(["valhalla_build_extract", "-c", conf], check=True, capture_output=True, cwd=cls.tmp)
        cls.log = open(cls.tmp / "service.log", "w")
        cls.service = subprocess.Popen(["valhalla_service", conf, "1"], stdout=cls.log, stderr=subprocess.STDOUT)
        cls.valhalla_url = f"http://127.0.0.1:{port}"
        for _ in range(100):
            try:
                urllib.request.urlopen(cls.valhalla_url + "/status", timeout=1).read()
                break
            except OSError:
                time.sleep(0.1)
        else:
            cls.tearDownClass()
            raise RuntimeError("valhalla_service did not start")

    @classmethod
    def tearDownClass(cls):
        cls.service.kill()
        cls.service.wait()
        cls.log.close()
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def start_gateway(self, *closures):
        stack = ExitStack()
        self.addCleanup(stack.close)
        backend = stack.enter_context(FakeBackend({"type": "FeatureCollection", "features": list(closures)}))
        photon = stack.enter_context(FakePhotonServer())
        settings = Settings(host="127.0.0.1", port=0, valhalla_url=self.valhalla_url, photon_url=photon.url,
                            backend_url=backend.url, local_names="/nonexistent", max_exclude_length_m=200000,
                            max_exclude_vertices=5000)
        gateway = Gateway(settings)
        ClosurePoller(backend.url, gateway.closures).poll_once()
        server = make_server(gateway)
        threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return f"http://127.0.0.1:{server.server_address[1]}"

    def post(self, base, body):
        req = urllib.request.Request(base + "/route", data=json.dumps(body).encode(), method="POST",
                                     headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                return resp.status, resp.headers, json.load(resp)
        except urllib.error.HTTPError as exc:
            return exc.code, exc.headers, json.load(exc)

    @staticmethod
    def streets(payload):
        return [n for m in payload["trip"]["legs"][0]["maneuvers"] for n in m.get("street_names") or []]

    def test_open_road_in_english(self):
        base = self.start_gateway()
        status, headers, payload = self.post(base, {"locations": [WEST, EAST], "costing": "auto", "language": "de-DE"})
        self.assertEqual(status, 200)
        self.assertEqual(headers["X-Closures-Applied"], "0")
        self.assertEqual(payload["trip"]["language"], "en-GB")
        self.assertIn("North Road", self.streets(payload))
        self.assertNotIn("South Road", self.streets(payload))

    def test_closure_sends_the_route_south_in_french(self):
        base = self.start_gateway(closure(NORTH, "rpt_north"))
        status, headers, payload = self.post(base, {"locations": [WEST, EAST], "costing": "auto", "language": "fr"})
        self.assertEqual(status, 200)
        self.assertEqual(headers["X-Closures-Applied"], "1")
        self.assertEqual(payload["trip"]["language"], "fr-FR")
        self.assertIn("South Road", self.streets(payload))
        self.assertTrue(any("Conduisez" in m["instruction"] for m in payload["trip"]["legs"][0]["maneuvers"]))

    def test_osrm_format_for_turn_by_turn(self):
        base = self.start_gateway(closure(NORTH, "rpt_north"))
        body = {"locations": [WEST, EAST], "costing": "auto", "language": "fr-FR", "format": "osrm",
                "banner_instructions": True, "voice_instructions": True, "alternates": 2}
        status, _, payload = self.post(base, body)
        self.assertEqual(status, 200)
        self.assertEqual(payload["code"], "Ok")
        self.assertEqual(payload["routes"][0]["voiceLocale"], "fr-FR")
        steps = payload["routes"][0]["legs"][0]["steps"]
        self.assertTrue(all(s["driving_side"] == "left" for s in steps))

    def test_language_from_directions_options(self):
        base = self.start_gateway()
        for language in ("en-US", "en-GB", "fr-FR"):
            body = {"locations": [WEST, EAST], "costing": "auto", "format": "osrm", "voice_instructions": True,
                    "banner_instructions": True, "directions_options": {"language": language, "units": "kilometers"}}
            status, _, payload = self.post(base, body)
            self.assertEqual(status, 200, payload)
            self.assertEqual(payload["routes"][0]["voiceLocale"], language)

    def test_both_roads_closed(self):
        base = self.start_gateway(closure(NORTH, "rpt_north"), closure(SOUTH, "rpt_south"))
        status, headers, payload = self.post(base, {"locations": [WEST, EAST], "costing": "auto"})
        self.assertEqual(status, 400)
        self.assertEqual(headers["X-Closures-Applied"], "2")
        self.assertEqual((payload["error_code"], payload["reason"]), (442, "blocked_by_closure"))
        self.assertEqual(sorted(payload["closure_ids"]), ["rpt_north", "rpt_south"])

        status, _, payload = self.post(base, {"locations": [WEST, EAST], "costing": "auto", "format": "osrm"})
        self.assertEqual((status, payload["code"], payload["reason"]), (400, "NoRoute", "blocked_by_closure"))

    def test_caller_polygon_alone_gives_plain_442(self):
        base = self.start_gateway()
        status, _, payload = self.post(base, {"locations": [WEST, EAST], "costing": "auto", "exclude_polygons": [NORTH, SOUTH]})
        self.assertEqual(status, 400)
        self.assertEqual(payload["error_code"], 442)
        self.assertNotIn("reason", payload)

    def test_health_against_real_valhalla(self):
        base = self.start_gateway()
        with urllib.request.urlopen(base + "/health", timeout=5) as resp:
            payload = json.load(resp)
        self.assertEqual(payload["valhalla"], "ok")
        self.assertRegex(payload["data_date"], r"^\d{4}-\d{2}-\d{2}$")


if __name__ == "__main__":
    unittest.main()
