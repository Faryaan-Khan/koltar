"""A stand-in for Photon's HTTP API, built from a fixture file. No network."""

from __future__ import annotations

import json
import urllib.parse
from pathlib import Path

from mu_search.islands import distance_m
from mu_search.matching import WORD_PREFIX, score

FIXTURES = Path(__file__).parent / "fixtures"


class FakePhoton:
    def __init__(self, path: Path = FIXTURES / "photon_features.json", fail: bool = False):
        self.features = json.loads(path.read_text(encoding="utf-8"))["features"]
        self.fail = fail
        self.calls: list[tuple[str, dict]] = []

    def __call__(self, url: str, timeout: float) -> dict:
        parsed = urllib.parse.urlsplit(url)
        params = dict(urllib.parse.parse_qsl(parsed.query))
        self.calls.append((parsed.path, params))
        if self.fail:
            raise ConnectionError("connection refused")
        if parsed.path == "/api":
            return self._search(params)
        if parsed.path == "/reverse":
            return self._reverse(params)
        raise AssertionError(f"unexpected path {parsed.path}")

    def _localised(self, feature: dict, lang: str) -> dict:
        feature = json.loads(json.dumps(feature))
        props = feature["properties"]
        if lang == "fr" and props.get("name_fr"):
            props["name"] = props["name_fr"]
        props.pop("name_fr", None)
        return feature

    def _search(self, params: dict) -> dict:
        q = params["q"]
        bbox = [float(x) for x in params["bbox"].split(",")] if "bbox" in params else None
        tag = params.get("osm_tag")
        out = []
        for feature in self.features:
            props = feature["properties"]
            lon, lat = feature["geometry"]["coordinates"]
            if bbox and not (bbox[0] <= lon <= bbox[2] and bbox[1] <= lat <= bbox[3]):
                continue
            if tag:
                key, _, value = tag.partition(":")
                if props["osm_key"] != key or (value and props["osm_value"] != value):
                    continue
            # Photon folds accents itself; the fake does the same.
            names = [props.get("name"), props.get("name_fr")]
            if max(score(q, n) for n in names) >= WORD_PREFIX:
                out.append(self._localised(feature, params.get("lang", "en")))
        return {"type": "FeatureCollection", "features": out[: int(params.get("limit", 15))]}

    def _reverse(self, params: dict) -> dict:
        lat, lon = float(params["lat"]), float(params["lon"])
        ranked = sorted(
            self.features,
            key=lambda f: distance_m(lat, lon, f["geometry"]["coordinates"][1], f["geometry"]["coordinates"][0]),
        )
        limit = int(params.get("limit", 1))
        return {"type": "FeatureCollection", "features": [self._localised(f, params.get("lang", "en")) for f in ranked[:limit]]}
