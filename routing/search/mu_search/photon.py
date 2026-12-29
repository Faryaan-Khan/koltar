"""Minimal Photon HTTP client (standard library only)."""

from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request
from typing import Callable

Fetch = Callable[[str, float], dict]


class PhotonUnavailable(RuntimeError):
    """Photon could not be reached or answered with something that is not GeoJSON."""


def _http_fetch(url: str, timeout: float) -> dict:
    request = urllib.request.Request(url, headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return json.load(response)
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        raise PhotonUnavailable(str(exc)) from exc


class PhotonClient:
    """Talks to Photon's ``/api`` and ``/reverse`` endpoints.

    ``fetch`` can be replaced (tests pass a fake that never touches the network).
    """

    def __init__(self, base_url: str = "http://localhost:2322", timeout: float = 2.0, fetch: Fetch | None = None):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self._fetch = fetch or _http_fetch

    def search(
        self,
        q: str,
        lang: str = "en",
        lat: float | None = None,
        lon: float | None = None,
        limit: int = 10,
        bbox: str | None = None,
        osm_tag: str | None = None,
    ) -> list[dict]:
        params: dict[str, str] = {"q": q, "lang": lang, "limit": str(limit)}
        if lat is not None and lon is not None:
            params["lat"] = f"{lat}"
            params["lon"] = f"{lon}"
        if bbox:
            params["bbox"] = bbox
        if osm_tag:
            params["osm_tag"] = osm_tag
        return self._get("/api", params)

    def reverse(self, lat: float, lon: float, lang: str = "en", limit: int = 1, radius_km: float | None = None) -> list[dict]:
        params = {"lat": f"{lat}", "lon": f"{lon}", "lang": lang, "limit": str(limit)}
        if radius_km is not None:
            params["radius"] = f"{radius_km}"
        return self._get("/reverse", params)

    def _get(self, path: str, params: dict[str, str]) -> list[dict]:
        url = f"{self.base_url}{path}?{urllib.parse.urlencode(params)}"
        try:
            data = self._fetch(url, self.timeout)
        except PhotonUnavailable:
            raise
        except Exception as exc:  # any transport error from an injected fetch
            raise PhotonUnavailable(str(exc)) from exc
        features = data.get("features") if isinstance(data, dict) else None
        if not isinstance(features, list):
            raise PhotonUnavailable("Photon answer has no feature list")
        return [f for f in features if _is_point_feature(f)]


def _is_point_feature(feature: object) -> bool:
    if not isinstance(feature, dict):
        return False
    geometry = feature.get("geometry") or {}
    coords = geometry.get("coordinates")
    return (
        geometry.get("type") == "Point"
        and isinstance(coords, list)
        and len(coords) >= 2
        and all(isinstance(c, (int, float)) for c in coords[:2])
        and isinstance(feature.get("properties"), dict)
    )
