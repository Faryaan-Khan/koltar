"""Small HTTP client for valhalla_service (standard library only)."""
from __future__ import annotations

import json
import urllib.error
import urllib.request
from typing import Any


class ValhallaError(Exception):
    def __init__(self, status: int, body: dict):
        self.status = status
        self.body = body
        self.error_code = body.get("error_code")
        super().__init__(f"{status} {self.error_code}: {body.get('error')}")


class ValhallaHttp:
    def __init__(self, base_url: str = "http://127.0.0.1:8002", timeout: float = 10.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def call(self, action: str, request: dict) -> Any:
        req = urllib.request.Request(
            f"{self.base_url}/{action}",
            data=json.dumps(request).encode(),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                return json.loads(resp.read())
        except urllib.error.HTTPError as err:
            try:
                body = json.loads(err.read())
            except ValueError:
                body = {"error": err.reason}
            raise ValhallaError(err.code, body) from None

    def route(self, request: dict) -> dict:
        return self.call("route", request)

    def trace_attributes(self, request: dict) -> dict:
        return self.call("trace_attributes", request)

    def locate(self, request: dict) -> list:
        return self.call("locate", request)

    def status(self) -> dict:
        req = urllib.request.Request(f"{self.base_url}/status")
        with urllib.request.urlopen(req, timeout=self.timeout) as resp:
            return json.loads(resp.read())


def decode_polyline(encoded: str, precision: int = 6) -> list[tuple[float, float]]:
    """Decode a Valhalla/OSRM polyline (precision 6) into (lat, lon) pairs."""
    coords, index, lat, lon = [], 0, 0, 0
    factor = 10 ** precision
    while index < len(encoded):
        for which in (0, 1):
            shift = result = 0
            while True:
                b = ord(encoded[index]) - 63
                index += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20:
                    break
            delta = ~(result >> 1) if result & 1 else result >> 1
            if which == 0:
                lat += delta
            else:
                lon += delta
        coords.append((lat / factor, lon / factor))
    return coords
