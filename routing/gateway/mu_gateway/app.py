"""HTTP front of the routing server (docs/api.md).

POST /route, GET /search (also at Photon's path, GET /api), GET /reverse, GET /health,
GET /status, GET /fonts/{fontstack}/{range}.pbf (map label glyphs).
Standard library only: ``ThreadingHTTPServer`` with one handler class.
"""

from __future__ import annotations

import json
import logging
import os
import time
import urllib.parse
from datetime import UTC, datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

from mu_search import BadRequest, LocalIndex, PhotonClient, PhotonUnavailable, SearchService, parse_search_params
from mu_search.service import pick_lang

from . import glyphs, routing, upstream
from .closures import ClosurePoller, ClosureStore
from .config import Settings
from .traffic import TrafficStatus, load_job

log = logging.getLogger("mu_gateway")

MAX_ROUTE_BODY = 256 * 1024


class Gateway:
    """Everything a request needs; built once at start."""

    def __init__(
        self,
        settings: Settings,
        closures: ClosureStore | None = None,
        search: SearchService | None = None,
        photon: PhotonClient | None = None,
        traffic: TrafficStatus | None = None,
    ):
        self.settings = settings
        self.valhalla = upstream.Valhalla(settings.valhalla_url)
        self.photon = photon or PhotonClient(settings.photon_url, timeout=2.0)
        self.search = search or SearchService(self.photon, LocalIndex.load(settings.local_names))
        self.closures = closures or ClosureStore(max_stale_s=settings.closures_max_stale_s)
        if traffic is None:
            traffic = TrafficStatus(load_job(settings.traffic_job, settings.valhalla_url), settings.traffic_status)
        self.traffic = traffic
        self.glyphs = glyphs.GlyphStore(settings.glyphs_dir)
        if settings.glyphs_dir and not os.path.isdir(settings.glyphs_dir):
            log.warning("GLYPHS_DIR %s is not a folder; /fonts answers 404", settings.glyphs_dir)
        self.limits = routing.ExcludeLimits(settings.max_exclude_length_m, settings.max_exclude_vertices)
        self.poller: ClosurePoller | None = None
        if settings.backend_url:
            self.poller = ClosurePoller(settings.backend_url, self.closures, interval_s=settings.closures_interval_s)
        else:
            log.warning("API_URL not set; routes are made without closures")

    def start(self) -> None:
        if self.poller:
            self.poller.start()
        self.traffic.start()

    def stop(self) -> None:
        if self.poller:
            self.poller.stop()
        self.traffic.close()


class Handler(BaseHTTPRequestHandler):
    server_version = "mu-gateway"
    sys_version = ""
    protocol_version = "HTTP/1.1"
    gateway: Gateway  # set on the subclass made by make_server

    # ---- plumbing -------------------------------------------------------

    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002 - name from the base class
        pass  # replaced by _access_log, which leaves out query strings (positions, search text)

    def _access_log(self, status: int) -> None:
        path = urllib.parse.urlsplit(self.path).path
        log.info("%s %s %d %.0fms", self.command, path, status, (time.monotonic() - self._started) * 1000)

    def _send(self, status: int, body: bytes, content_type: str = "application/json", headers: dict[str, str] | None = None,
              cache_control: str = "no-store") -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache_control)
        if self.gateway.settings.cors_origin:
            self.send_header("Access-Control-Allow-Origin", self.gateway.settings.cors_origin)
            self.send_header("Access-Control-Expose-Headers", "X-Closures-Applied")
        for key, value in (headers or {}).items():
            self.send_header(key, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)
        self._access_log(status)

    def _json(self, status: int, payload: Any, headers: dict[str, str] | None = None) -> None:
        self._send(status, json.dumps(payload, ensure_ascii=False).encode("utf-8"), "application/json; charset=utf-8", headers)

    def _error(self, status: int, message: str, headers: dict[str, str] | None = None) -> None:
        self._json(status, {"error": message, "status_code": status}, headers)

    def _read_json(self, limit: int) -> Any:
        """Parsed body, or None after an error answer has been sent."""
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            length = -1
        if length < 0:
            self._error(400, "bad Content-Length")
            return None
        if length > limit:
            self.close_connection = True
            self._error(413, f"body larger than {limit} bytes")
            return None
        raw = self.rfile.read(length)
        try:
            return json.loads(raw or b"null")
        except ValueError:
            self._error(400, "body is not valid JSON")
            return None

    def _query(self) -> dict[str, str]:
        query = urllib.parse.urlsplit(self.path).query
        return {k: v for k, v in urllib.parse.parse_qsl(query, keep_blank_values=True)}

    # ---- dispatch -------------------------------------------------------

    def do_GET(self) -> None:
        self._begin()
        path = urllib.parse.urlsplit(self.path).path
        if path in ("/search", "/api"):
            self._search()
        elif path == "/reverse":
            self._reverse()
        elif path == "/health":
            self._health()
        elif path == "/status":
            self._status()
        elif path.startswith(glyphs.PREFIX):
            self._glyphs(path)
        else:
            self._error(404, "not found")

    do_HEAD = do_GET

    def do_POST(self) -> None:
        self._begin()
        path = urllib.parse.urlsplit(self.path).path
        if path == "/route":
            self._route()
        else:
            self._error(404, "not found")

    def do_OPTIONS(self) -> None:
        self._begin()
        self.send_response(204)
        if self.gateway.settings.cors_origin:
            self.send_header("Access-Control-Allow-Origin", self.gateway.settings.cors_origin)
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.send_header("Access-Control-Max-Age", "86400")
        self.send_header("Content-Length", "0")
        self.end_headers()
        self._access_log(204)

    # ---- endpoints ------------------------------------------------------

    def _route(self) -> None:
        body = self._read_json(MAX_ROUTE_BODY)
        if self._responded():
            return
        if not isinstance(body, dict):
            self._json(400, {"error_code": 100, "error": "Failed to parse json request", "status_code": 400})
            return
        try:
            routing.check_islands(body)
        except routing.RouteRejected as exc:
            self._json(400, routing.no_route_body(exc.reason, routing.wants_osrm(body)), {"X-Closures-Applied": "0"})
            return

        gw = self.gateway
        prepared = routing.prepare(body, gw.closures.active(), gw.limits)
        if prepared.skipped:
            log.warning("%d closures left out of a route: exclude_polygons limits reached", len(prepared.skipped))
        headers = {"X-Closures-Applied": str(len(prepared.applied))}
        try:
            answer = gw.valhalla.route(prepared.body)
        except upstream.UpstreamDown:
            self._error(503, "routing engine unavailable", headers)
            return

        if prepared.applied and routing.is_no_route(answer.status, answer.json()):
            blocked = self._blocked_by(prepared)
            if blocked is not None:
                payload = routing.no_route_body("blocked_by_closure", routing.wants_osrm(body), closure_ids=blocked)
                self._json(400, payload, headers)
                return
        if answer.status == 200 and prepared.body["language"] == "fr-FR":
            payload = answer.json()
            if isinstance(payload, (dict, list)):
                self._json(200, routing.localize(payload), headers)
                return
        self._send(answer.status, answer.body, answer.content_type, headers)

    def _glyphs(self, path: str) -> None:
        try:
            names, range_file = glyphs.parse(path)
        except glyphs.BadGlyphRequest as exc:
            self._error(400, str(exc))
            return
        found = self.gateway.glyphs.find(names, range_file)
        if found is None:
            self._error(404, "no glyphs for this font stack and range")
            return
        headers = {"ETag": found.etag}
        if found.etag in [tag.strip() for tag in (self.headers.get("If-None-Match") or "").split(",")]:
            self.send_response(304)
            self.send_header("ETag", found.etag)
            self.send_header("Cache-Control", glyphs.CACHE_CONTROL)
            if self.gateway.settings.cors_origin:
                self.send_header("Access-Control-Allow-Origin", self.gateway.settings.cors_origin)
            self.end_headers()
            self._access_log(304)
            return
        self._send(200, found.body, "application/x-protobuf", headers, cache_control=glyphs.CACHE_CONTROL)

    def _blocked_by(self, prepared: routing.PreparedRoute) -> list[str] | None:
        """Closure ids blocking the trip, or None when the trip fails even without closures."""

        def probe(body: dict) -> dict | None:
            try:
                answer = self.gateway.valhalla.route(body)
            except upstream.UpstreamDown:
                return None
            payload = answer.json()
            return payload if answer.status == 200 and isinstance(payload, dict) else None

        return routing.find_blocking(prepared, probe)

    def _begin(self) -> None:
        # One handler serves every request on a kept-alive connection; reset per request.
        self._started = time.monotonic()
        self._status_sent = False

    def _responded(self) -> bool:
        return getattr(self, "_status_sent", False)

    def send_response(self, code: int, message: str | None = None) -> None:
        self._status_sent = True
        super().send_response(code, message)

    def _search(self) -> None:
        try:
            params = parse_search_params(self._query())
        except BadRequest as exc:
            self._error(400, str(exc))
            return
        try:
            result = self.gateway.search.search(params)
        except PhotonUnavailable:
            self._error(503, "search unavailable")
            return
        self._json(200, result)

    def _reverse(self) -> None:
        query = self._query()
        try:
            lat = float(query["lat"])
            lon = float(query["lon"])
        except (KeyError, ValueError):
            self._error(400, "lat and lon are required numbers")
            return
        if not (-90 <= lat <= 90 and -180 <= lon <= 180):
            self._error(400, "lat or lon out of range")
            return
        limit = 1
        if query.get("limit"):
            try:
                limit = int(query["limit"])
            except ValueError:
                self._error(400, "limit must be a whole number")
                return
        try:
            result = self.gateway.search.reverse(lat, lon, lang=pick_lang(query.get("lang")), limit=limit)
        except PhotonUnavailable:
            self._error(503, "search unavailable")
            return
        self._json(200, result)

    def _photon_answers(self) -> bool:
        return _photon_ok(self.gateway.settings.photon_url)

    def _health(self) -> None:
        gw = self.gateway
        valhalla_state, data_date = "down", gw.settings.data_date
        try:
            status = gw.valhalla.status()
            if status.status == 200:
                valhalla_state = "ok"
                payload = status.json() or {}
                modified = payload.get("tileset_last_modified") if isinstance(payload, dict) else None
                if not data_date and isinstance(modified, (int, float)) and modified > 0:
                    data_date = datetime.fromtimestamp(modified, UTC).date().isoformat()
        except upstream.UpstreamDown:
            pass
        photon_state = "ok" if self._photon_answers() else "down"
        closures_age = gw.closures.age_s()
        traffic_age = gw.traffic.age_s()
        body = {
            "valhalla": valhalla_state,
            "photon": photon_state,
            "closures_age_s": None if closures_age is None else int(closures_age),
            "traffic_age_s": None if traffic_age is None else int(traffic_age),
            "data_date": data_date,
        }
        ok = valhalla_state == "ok" and photon_state == "ok"
        self._json(200 if ok else 503, body)


    def _status(self) -> None:
        """What the background work last did: live traffic loads and the closures feed."""
        gw = self.gateway
        closures_age = gw.closures.age_s()
        self._json(200, {
            "traffic": gw.traffic.report(),
            "closures": {
                "age_s": None if closures_age is None else int(closures_age),
                "active": len(gw.closures.active()),
                "generated_at": gw.closures.generated_at,
            },
        })


def _photon_ok(base_url: str) -> bool:
    """Photon's /status, or a one-result search for builds without it."""
    for path in ("/status", "/api?q=port+louis&limit=1"):
        try:
            if upstream.call("GET", base_url.rstrip("/") + path, None, 3.0).status == 200:
                return True
        except upstream.UpstreamDown:
            return False
    return False


def make_server(gateway: Gateway, host: str | None = None, port: int | None = None) -> ThreadingHTTPServer:
    handler = type("GatewayHandler", (Handler,), {"gateway": gateway})
    server = ThreadingHTTPServer((host or gateway.settings.host, gateway.settings.port if port is None else port), handler)
    server.daemon_threads = True
    return server
