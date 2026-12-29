"""Local stand-ins for Valhalla, Photon and the backend. They listen on 127.0.0.1 only."""

from __future__ import annotations

import importlib.util
import json
import threading
import urllib.parse
from collections.abc import Callable
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

SEARCH_DIR = Path(__file__).resolve().parents[2] / "search"
LOCAL_NAMES = SEARCH_DIR / "tests" / "fixtures" / "local_resolved.json"

Reply = tuple[int, Any]
HandlerFn = Callable[[str, str, dict, Any], Reply]


def _load_fake_photon():
    spec = importlib.util.spec_from_file_location("search_fake_photon", SEARCH_DIR / "tests" / "fake_photon.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.FakePhoton


class FakeServer:
    """HTTP server answering with ``handler(method, path, query, json_body) -> (status, payload)``."""

    def __init__(self, handler: HandlerFn):
        self.handler = handler
        self.requests: list[tuple[str, str, dict, Any]] = []
        outer = self

        class _H(BaseHTTPRequestHandler):
            def log_message(self, *args: Any) -> None:
                pass

            def _serve(self) -> None:
                parts = urllib.parse.urlsplit(self.path)
                query = dict(urllib.parse.parse_qsl(parts.query))
                length = int(self.headers.get("Content-Length") or 0)
                raw = self.rfile.read(length) if length else b""
                body = json.loads(raw) if raw else None
                outer.requests.append((self.command, parts.path, query, body))
                status, payload = outer.handler(self.command, parts.path, query, body)
                data = payload if isinstance(payload, bytes) else json.dumps(payload).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            do_GET = _serve
            do_POST = _serve

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), _H)
        self.server.daemon_threads = True
        self.thread = threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)

    @property
    def url(self) -> str:
        return f"http://127.0.0.1:{self.server.server_address[1]}"

    def __enter__(self) -> FakeServer:
        self.thread.start()
        return self

    def __exit__(self, *exc: Any) -> None:
        self.server.shutdown()
        self.server.server_close()


def encode_polyline(points: list[tuple[float, float]], precision: int = 6) -> str:
    """(lon, lat) points to an encoded polyline, as Valhalla writes it."""
    factor = 10**precision
    out = []
    prev_lat = prev_lon = 0
    for lon, lat in points:
        ilat, ilon = round(lat * factor), round(lon * factor)
        for delta in (ilat - prev_lat, ilon - prev_lon):
            value = ~(delta << 1) if delta < 0 else delta << 1
            while value >= 0x20:
                out.append(chr((0x20 | (value & 0x1F)) + 63))
                value >>= 5
            out.append(chr(value + 63))
        prev_lat, prev_lon = ilat, ilon
    return "".join(out)


NO_PATH = {"error_code": 442, "error": "No path could be found for input", "status_code": 400}


class FakeValhalla(FakeServer):
    """Answers /route and /status.

    ``blocked_by`` lists polygons (rings); a request whose exclude_polygons include any of them
    gets 442, as if that closure cut the only road. ``shape`` is the route returned otherwise.
    """

    def __init__(self, shape: list[tuple[float, float]] | None = None, blocked_by: list | None = None, always_fail: bool = False):
        self.shape = shape or [(57.4791, -20.2632), (57.4989, -20.1609)]
        self.blocked_by = blocked_by or []
        self.always_fail = always_fail
        self.status_payload: dict = {"version": "3.9.3", "tileset_last_modified": 1798416000}
        self.route_extra: dict = {}  # merged into the first OSRM route
        super().__init__(self._handle)

    def route_requests(self) -> list[dict]:
        return [body for method, path, _, body in self.requests if path == "/route"]

    def _handle(self, method: str, path: str, query: dict, body: Any) -> Reply:
        if path == "/status":
            return 200, self.status_payload
        if path != "/route":
            return 404, {"error": "not found"}
        excluded = body.get("exclude_polygons") or []
        if self.always_fail or any(ring in excluded for ring in self.blocked_by):
            return 400, NO_PATH
        if body.get("format") == "osrm":
            route = {"geometry": encode_polyline(self.shape), "distance": 12000.0, **self.route_extra}
            return 200, {"code": "Ok", "routes": [route], "waypoints": []}
        return 200, {"trip": {"status": 0, "language": body.get("language"), "legs": [{"shape": encode_polyline(self.shape)}]}}


class FakePhotonServer(FakeServer):
    def __init__(self, fail: bool = False, has_status: bool = True):
        self.fake = _load_fake_photon()()
        self.fail = fail
        self.has_status = has_status
        super().__init__(self._handle)

    def _handle(self, method: str, path: str, query: dict, body: Any) -> Reply:
        if self.fail:
            return 500, b"down"
        if path == "/status":
            return (200, {"status": "Ok"}) if self.has_status else (404, {"message": "not found"})
        url = path + "?" + urllib.parse.urlencode(query)
        return 200, self.fake(url, 2.0)


class FakeBackend(FakeServer):
    def __init__(self, feed: Any):
        self.feed = feed
        self.fail = False
        super().__init__(self._handle)

    def _handle(self, method: str, path: str, query: dict, body: Any) -> Reply:
        if self.fail:
            return 500, {"error": "down"}
        if path == "/v1/closures.geojson":
            return 200, self.feed
        return 404, {"error": "not found"}
