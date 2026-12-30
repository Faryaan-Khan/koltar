"""The gateway end to end over HTTP, against local fake Valhalla, Photon and backend servers."""

import json
import threading
import unittest
import urllib.error
import urllib.request
from contextlib import ExitStack

from mu_gateway import Gateway, Settings, make_server
from mu_gateway.closures import ClosurePoller
from mu_gateway.traffic import TrafficStatus
from tests.test_traffic import LOADED, FakeJob
from tests.fakes import LOCAL_NAMES, FakeBackend, FakePhotonServer, FakeValhalla

PORT_LOUIS = {"lat": -20.1609, "lon": 57.4989}
EBENE = {"lat": -20.2441, "lon": 57.4893}
PORT_MATHURIN = {"lat": -19.6833, "lon": 63.4200}
AGALEGA = {"lat": -10.4, "lon": 56.65}
# Straight route between the two, crossing a flooded square on the way.
SHAPE = [(57.4989, -20.1609), (57.4940, -20.2000), (57.4893, -20.2441)]
FLOOD = [[57.490, -20.195], [57.498, -20.195], [57.498, -20.205], [57.490, -20.205], [57.490, -20.195]]
ELSEWHERE = [[57.70, -20.40], [57.701, -20.40], [57.701, -20.401], [57.70, -20.401], [57.70, -20.40]]


def feed(*features):
    return {"type": "FeatureCollection", "generatedAt": "2026-12-30T08:00:00+04:00", "features": list(features)}


def polygon_feature(ring, fid, kind="flood"):
    return {"type": "Feature", "geometry": {"type": "Polygon", "coordinates": [ring]}, "properties": {"id": fid, "type": kind, "until": "2099-01-01T00:00:00+04:00"}}


class GatewayCase(unittest.TestCase):
    valhalla_kwargs: dict = {}
    closures_feed = feed()
    settings_extra: dict = {}

    def setUp(self):
        self.stack = ExitStack()
        self.valhalla = self.stack.enter_context(FakeValhalla(shape=SHAPE, **self.valhalla_kwargs))
        self.photon = self.stack.enter_context(FakePhotonServer())
        self.backend = self.stack.enter_context(FakeBackend(self.closures_feed))
        settings = Settings(
            host="127.0.0.1",
            port=0,
            valhalla_url=self.valhalla.url,
            photon_url=self.photon.url,
            backend_url=self.backend.url,
            local_names=str(LOCAL_NAMES),
            cors_origin="*",
            **self.settings_extra,
        )
        self.job = FakeJob()
        self.gateway = Gateway(settings, traffic=TrafficStatus(self.job))
        # Read the feed once, as the background poller does at start.
        ClosurePoller(settings.backend_url, self.gateway.closures).poll_once()
        self.server = make_server(self.gateway)
        self.thread = threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        self.thread.start()
        self.base = f"http://127.0.0.1:{self.server.server_address[1]}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.stack.close()

    def request(self, method, path, body=None, headers=None, raw=None):
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        req = urllib.request.Request(self.base + path, data=data, method=method, headers=headers or {})
        if data is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                return resp.status, dict(resp.headers), json.loads(resp.read() or b"null")
        except urllib.error.HTTPError as exc:
            return exc.code, dict(exc.headers), json.loads(exc.read() or b"null")


class RouteTest(GatewayCase):
    closures_feed = feed(polygon_feature(ELSEWHERE, "rpt_far", "closure"))

    def route_body(self, **extra):
        body = {"locations": [PORT_LOUIS, EBENE], "costing": "auto", "units": "kilometers", "language": "en-GB",
                "format": "osrm", "banner_instructions": True, "voice_instructions": True, "alternates": 2}
        body.update(extra)
        return body

    def test_pass_through_with_closures_added(self):
        status, headers, payload = self.request("POST", "/route", self.route_body(language="es-ES"))
        self.assertEqual(status, 200)
        self.assertEqual(payload["code"], "Ok")
        self.assertEqual(headers["X-Closures-Applied"], "1")
        sent = self.valhalla.route_requests()[-1]
        self.assertEqual(sent["language"], "en-GB")
        self.assertEqual(sent["date_time"], {"type": 0})
        self.assertEqual(sent["exclude_polygons"], [ELSEWHERE])
        self.assertEqual(sent["format"], "osrm")
        self.assertTrue(sent["voice_instructions"])
        self.assertEqual(sent["alternates"], 2)

    def test_french_and_own_date_time(self):
        when = {"type": 1, "value": "2026-12-30T17:30"}
        self.request("POST", "/route", self.route_body(language="fr", date_time=when))
        sent = self.valhalla.route_requests()[-1]
        self.assertEqual(sent["language"], "fr-FR")
        self.assertEqual(sent["date_time"], when)

    def test_app_language_in_directions_options(self):
        self.valhalla.route_extra = {"legs": [{"steps": [{"maneuver": {"instruction": "Prenez la 2ème sortie"}}]}]}
        status, _, payload = self.request("POST", "/route", self.route_body(language=None, directions_options={"language": "fr-FR", "units": "kilometers"}))
        self.assertEqual(status, 200)
        sent = self.valhalla.route_requests()[-1]
        self.assertEqual((sent["language"], sent["directions_options"]["language"]), ("fr-FR", "fr-FR"))
        self.assertEqual(payload["routes"][0]["legs"][0]["steps"][0]["maneuver"]["instruction"], "Prenez la 2e sortie")
        self.request("POST", "/route", self.route_body(language=None, directions_options={"language": "en-US"}))
        self.assertEqual(self.valhalla.route_requests()[-1]["language"], "en-US")

    def test_english_answer_passed_through_unchanged(self):
        self.valhalla.route_extra = {"legs": [{"steps": [{"maneuver": {"instruction": "Take the 2ème sortie"}}]}]}
        _, _, payload = self.request("POST", "/route", self.route_body())
        self.assertEqual(payload["routes"][0]["legs"][0]["steps"][0]["maneuver"]["instruction"], "Take the 2ème sortie")

    def test_caller_polygons_kept(self):
        mine = [[57.3, -20.3], [57.31, -20.3], [57.31, -20.31], [57.3, -20.3]]
        self.request("POST", "/route", self.route_body(exclude_polygons=[mine]))
        self.assertEqual(self.valhalla.route_requests()[-1]["exclude_polygons"], [mine, ELSEWHERE])

    def test_feed_closure_sent_by_the_app_is_not_doubled(self):
        status, headers, _ = self.request("POST", "/route", self.route_body(exclude_polygons=[ELSEWHERE]))
        self.assertEqual((status, headers["X-Closures-Applied"]), (200, "1"))
        self.assertEqual(self.valhalla.route_requests()[-1]["exclude_polygons"], [ELSEWHERE])

    def test_different_islands_answered_without_valhalla(self):
        status, headers, payload = self.request("POST", "/route", self.route_body(locations=[PORT_LOUIS, PORT_MATHURIN]))
        self.assertEqual(status, 400)
        self.assertEqual(payload["error_code"], 442)
        self.assertEqual(payload["reason"], "different_islands")
        self.assertEqual(headers["X-Closures-Applied"], "0")
        self.assertEqual(self.valhalla.route_requests(), [])

    def test_outside_coverage(self):
        status, _, payload = self.request("POST", "/route", self.route_body(locations=[PORT_LOUIS, AGALEGA]))
        self.assertEqual((status, payload["error_code"], payload["reason"]), (400, 442, "outside_coverage"))

    def test_bad_json(self):
        status, _, payload = self.request("POST", "/route", raw=b"{nope")
        self.assertEqual(status, 400)
        self.assertIn("error", payload)
        status, _, _ = self.request("POST", "/route", [1, 2])
        self.assertEqual(status, 400)

    def test_body_too_large(self):
        status, _, _ = self.request("POST", "/route", raw=b" " * (256 * 1024 + 1))
        self.assertEqual(status, 413)

    def test_cors(self):
        _, headers, _ = self.request("POST", "/route", self.route_body())
        self.assertEqual(headers["Access-Control-Allow-Origin"], "*")
        self.assertIn("X-Closures-Applied", headers["Access-Control-Expose-Headers"])
        req = urllib.request.Request(self.base + "/route", method="OPTIONS")
        with urllib.request.urlopen(req, timeout=5) as resp:
            self.assertEqual(resp.status, 204)
            self.assertIn("POST", resp.headers["Access-Control-Allow-Methods"])

    def test_unknown_path(self):
        self.assertEqual(self.request("GET", "/nope")[0], 404)
        self.assertEqual(self.request("POST", "/nope", {})[0], 404)
        self.assertEqual(self.request("POST", "/internal/speeds", {"traces": []})[0], 404)  # left the contract


class BlockedRouteTest(GatewayCase):
    valhalla_kwargs = {"blocked_by": [FLOOD]}
    closures_feed = feed(polygon_feature(FLOOD, "rpt_flood"), polygon_feature(ELSEWHERE, "rpt_far", "closure"))

    def test_blocked_by_closure_names_the_closure(self):
        body = {"locations": [PORT_LOUIS, EBENE], "costing": "auto"}
        status, headers, payload = self.request("POST", "/route", body)
        self.assertEqual(status, 400)
        self.assertEqual((payload["error_code"], payload["status_code"]), (442, 400))
        self.assertEqual(payload["reason"], "blocked_by_closure")
        self.assertEqual(payload["closure_ids"], ["rpt_flood"])
        self.assertEqual(headers["X-Closures-Applied"], "2")
        first, open_probe, flood_probe = self.valhalla.route_requests()
        self.assertEqual(len(first["exclude_polygons"]), 2)
        self.assertNotIn("exclude_polygons", open_probe)  # every closure open: route crosses the flood
        self.assertEqual(flood_probe["exclude_polygons"], [FLOOD])  # flood closed: no way through

    def test_blocked_when_the_app_sent_the_closures_itself(self):
        body = {"locations": [PORT_LOUIS, EBENE], "costing": "auto", "exclude_polygons": [FLOOD, ELSEWHERE]}
        status, headers, payload = self.request("POST", "/route", body)
        self.assertEqual((status, payload["reason"], payload["closure_ids"]), (400, "blocked_by_closure", ["rpt_flood"]))
        self.assertEqual(headers["X-Closures-Applied"], "2")
        self.assertEqual(len(self.valhalla.route_requests()[0]["exclude_polygons"]), 2)

    def test_osrm_caller_gets_osrm_shaped_error(self):
        body = {"locations": [PORT_LOUIS, EBENE], "costing": "auto", "format": "osrm", "voice_instructions": True}
        status, _, payload = self.request("POST", "/route", body)
        self.assertEqual(status, 400)
        self.assertEqual((payload["code"], payload["error_code"], payload["reason"]), ("NoRoute", 442, "blocked_by_closure"))
        self.assertEqual(payload["closure_ids"], ["rpt_flood"])
        self.assertNotIn("format", self.valhalla.route_requests()[-1])


class NoRouteAtAllTest(GatewayCase):
    valhalla_kwargs = {"always_fail": True}
    closures_feed = feed(polygon_feature(FLOOD, "rpt_flood"))

    def test_plain_442_passed_through(self):
        status, _, payload = self.request("POST", "/route", {"locations": [PORT_LOUIS, EBENE], "costing": "auto"})
        self.assertEqual(status, 400)
        self.assertEqual(payload, {"error_code": 442, "error": "No path could be found for input", "status_code": 400})


class ValhallaDownTest(GatewayCase):
    def setUp(self):
        super().setUp()
        self.gateway.valhalla.base_url = "http://127.0.0.1:9"  # nothing listens on the discard port

    def test_route_503(self):
        status, _, payload = self.request("POST", "/route", {"locations": [PORT_LOUIS, EBENE], "costing": "auto"})
        self.assertEqual(status, 503)
        self.assertIn("error", payload)

    def test_health_503(self):
        status, _, payload = self.request("GET", "/health")
        self.assertEqual(status, 503)
        self.assertEqual(payload["valhalla"], "down")
        self.assertEqual(payload["photon"], "ok")


class SearchTest(GatewayCase):
    def test_search_local_first(self):
        status, _, payload = self.request("GET", "/search?q=caudan&lang=fr&lat=-20.16&lon=57.50&limit=8&island=mu")
        self.assertEqual(status, 200)
        self.assertEqual(payload["type"], "FeatureCollection")
        first = payload["features"][0]["properties"]
        self.assertEqual((first["name"], first["source"], first["island"]), ("Le Caudan", "local", "mu"))
        for f in payload["features"]:
            for key in ("name", "osm_type", "osm_id", "osm_key", "osm_value", "city", "district", "island", "source"):
                self.assertIn(key, f["properties"])

    def test_search_at_photon_path_with_bbox(self):
        status, _, payload = self.request("GET", "/api?q=caudan&lang=fr&limit=8&bbox=56.5,-20.6,63.6,-19.6&lat=-20.16&lon=57.50")
        self.assertEqual(status, 200)
        self.assertEqual(payload["features"][0]["properties"]["source"], "local")
        self.assertEqual(self.request("GET", "/api?q=caudan&bbox=63.6,-20.6,56.5,-19.6")[0], 400)

    def test_search_bad_params(self):
        self.assertEqual(self.request("GET", "/search?q=a")[0], 400)
        self.assertEqual(self.request("GET", "/search?q=caudan&island=reunion")[0], 400)

    def test_search_photon_down_with_no_local_match(self):
        self.photon.fail = True
        self.assertEqual(self.request("GET", "/search?q=zzzz")[0], 503)
        status, _, payload = self.request("GET", "/search?q=caudan")
        self.assertEqual(status, 200)
        self.assertTrue(payload["features"])

    def test_reverse(self):
        status, _, payload = self.request("GET", "/reverse?lat=-20.16&lon=57.50&lang=fr")
        self.assertEqual(status, 200)
        self.assertEqual(len(payload["features"]), 1)
        self.assertEqual(payload["features"][0]["properties"]["island"], "mu")

    def test_reverse_outside_and_bad(self):
        status, _, payload = self.request("GET", "/reverse?lat=-10.4&lon=56.65")
        self.assertEqual((status, payload["features"]), (200, []))
        self.assertEqual(self.request("GET", "/reverse?lat=abc&lon=57")[0], 400)
        self.assertEqual(self.request("GET", "/reverse?lat=-20.1")[0], 400)
        self.assertEqual(self.request("GET", "/reverse?lat=-95&lon=57")[0], 400)


class HealthTest(GatewayCase):
    closures_feed = feed(polygon_feature(FLOOD, "rpt_flood"))

    def test_health(self):
        status, _, payload = self.request("GET", "/health")
        self.assertEqual(status, 200)
        self.assertEqual(payload["valhalla"], "ok")
        self.assertEqual(payload["photon"], "ok")
        self.assertEqual(payload["closures_age_s"], 0)
        self.assertIsInstance(payload["traffic_age_s"], int)
        self.assertEqual(payload["data_date"], "2026-12-28")

    def test_status_reports_traffic_load(self):
        status, _, payload = self.request("GET", "/status")
        self.assertEqual(status, 200)
        traffic = payload["traffic"]
        self.assertEqual((traffic["last_load_at"], traffic["runs_in"], traffic["edges"]), (LOADED, "gateway", 4))
        self.assertEqual(payload["closures"], {"age_s": 0, "active": 1, "generated_at": "2026-12-30T08:00:00+04:00"})

    def test_status_without_traffic_job(self):
        self.gateway.traffic = TrafficStatus()
        status, _, payload = self.request("GET", "/status")
        self.assertEqual((status, payload["traffic"]["state"]), (200, "off"))
        self.assertIsNone(self.request("GET", "/health")[2]["traffic_age_s"])

    def test_photon_without_status_endpoint(self):
        self.photon.has_status = False
        status, _, payload = self.request("GET", "/health")
        self.assertEqual((status, payload["photon"]), (200, "ok"))

    def test_photon_down(self):
        self.photon.fail = True
        status, _, payload = self.request("GET", "/health")
        self.assertEqual((status, payload["photon"]), (503, "down"))

    def test_keep_alive_connection_serves_several_requests(self):
        import http.client
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_address[1], timeout=5)
        for _ in range(3):
            conn.request("GET", "/health")
            resp = conn.getresponse()
            resp.read()
            self.assertEqual(resp.status, 200)
        conn.request("POST", "/route", body=b"{bad", headers={"Content-Type": "application/json"})
        resp = conn.getresponse()
        resp.read()
        self.assertEqual(resp.status, 400)
        conn.request("POST", "/route", body=json.dumps({"locations": [PORT_LOUIS, EBENE]}), headers={"Content-Type": "application/json"})
        resp = conn.getresponse()
        resp.read()
        self.assertEqual(resp.status, 200)
        conn.close()


if __name__ == "__main__":
    unittest.main()
