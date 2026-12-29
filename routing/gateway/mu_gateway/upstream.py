"""HTTP calls to Valhalla and Photon on the private network."""

from __future__ import annotations

import json
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Any

MAX_RESPONSE_BYTES = 20 * 1024 * 1024


class UpstreamDown(RuntimeError):
    """The service could not be reached or did not answer in time."""


@dataclass
class Response:
    status: int
    body: bytes
    content_type: str

    def json(self) -> Any:
        try:
            return json.loads(self.body)
        except ValueError:
            return None


def call(method: str, url: str, body: bytes | None = None, timeout: float = 30.0) -> Response:
    headers = {"Accept": "application/json"}
    if body is not None:
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(url, data=body, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return Response(response.status, response.read(MAX_RESPONSE_BYTES), response.headers.get("Content-Type", "application/json"))
    except urllib.error.HTTPError as exc:
        payload = exc.read(MAX_RESPONSE_BYTES)
        return Response(exc.code, payload, exc.headers.get("Content-Type", "application/json") if exc.headers else "application/json")
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise UpstreamDown(str(exc)) from exc


class Valhalla:
    def __init__(self, base_url: str, timeout: float = 30.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def route(self, body: dict) -> Response:
        return call("POST", self.base_url + "/route", json.dumps(body).encode(), self.timeout)

    def status(self) -> Response:
        return call("GET", self.base_url + "/status", None, 3.0)
