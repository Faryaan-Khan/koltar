"""Search and reverse lookup as the gateway serves them (docs/api.md, sections 2 and 3).

The parameters are Photon's own (``q``, ``lang``, ``limit``, ``lat``, ``lon``,
``bbox`` as minLon,minLat,maxLon,maxLat), plus ``island``, so a client written
for Photon's ``/api`` works unchanged against the gateway.

Order of results for ``search``:
1. local names that match strongly (exact, prefix or every word a prefix),
   best score first, then nearest to ``lat/lon`` when given;
2. Photon's results, in Photon's order, minus OSM objects already listed;
3. local names that only match weakly (substring), if there is room.

Every feature carries ``source`` (``local`` or ``osm``) and ``island``
(``mu`` or ``rod``). Photon results outside both islands are dropped.
"""

from __future__ import annotations

import logging
from dataclasses import dataclass
from typing import Mapping

from . import matching
from .islands import ISLANDS, BBox, distance_m, island_for
from .local_names import LocalHit, LocalIndex, LocalPlace
from .photon import PhotonClient, PhotonUnavailable

log = logging.getLogger(__name__)

LANGS = ("en", "fr")
DEFAULT_LIMIT = 8
MAX_LIMIT = 20
MIN_QUERY = 2
MAX_QUERY = 200

# Photon is asked for a few more results than needed, since some are dropped
# as duplicates of local names or as outside coverage.
_PHOTON_EXTRA = 6

# Properties every feature has, even when empty (docs/api.md, section 2).
REQUIRED_PROPERTIES = ("name", "osm_type", "osm_id", "osm_key", "osm_value", "city", "district", "island", "source")


class BadRequest(ValueError):
    """A parameter is missing or out of range. The gateway answers 400."""


@dataclass(frozen=True)
class SearchParams:
    q: str
    lang: str = "en"
    lat: float | None = None
    lon: float | None = None
    limit: int = DEFAULT_LIMIT
    island: str | None = None
    bbox: BBox | None = None

    def area(self) -> BBox | None:
        """The box results must fall in: ``bbox``, the island's box, or both overlapped."""
        island_box = ISLANDS[self.island] if self.island else None
        if self.bbox and island_box:
            return self.bbox.intersection(island_box)
        return self.bbox or island_box

    def accepts(self, lat: float, lon: float) -> bool:
        if self.island and island_for(lat, lon) != self.island:
            return False
        return self.bbox is None or self.bbox.contains(lat, lon)


def pick_lang(value: str | None) -> str:
    """``en`` or ``fr``; anything else (including ``fr-FR``) is mapped or falls back to ``en``."""
    if not value:
        return "en"
    value = value.strip().lower()[:2]
    return value if value in LANGS else "en"


def _parse_float(name: str, value: str | None, low: float, high: float) -> float | None:
    if value is None or value == "":
        return None
    try:
        number = float(value)
    except ValueError:
        raise BadRequest(f"{name} must be a number") from None
    if not low <= number <= high:
        raise BadRequest(f"{name} must be between {low} and {high}")
    return number


def parse_search_params(query: Mapping[str, str]) -> SearchParams:
    """Check ``/search`` query parameters. Raises BadRequest."""
    q = (query.get("q") or "").strip()
    if len(q) < MIN_QUERY:
        raise BadRequest(f"q must be at least {MIN_QUERY} characters")
    q = q[:MAX_QUERY]
    lat = _parse_float("lat", query.get("lat"), -90, 90)
    lon = _parse_float("lon", query.get("lon"), -180, 180)
    if (lat is None) != (lon is None):
        raise BadRequest("lat and lon must be sent together")
    raw_limit = query.get("limit")
    if raw_limit in (None, ""):
        limit = DEFAULT_LIMIT
    else:
        try:
            limit = int(raw_limit)
        except ValueError:
            raise BadRequest("limit must be a whole number") from None
        limit = max(1, min(MAX_LIMIT, limit))
    island = (query.get("island") or "").strip().lower() or None
    if island is not None and island not in ISLANDS:
        raise BadRequest("island must be mu or rod")
    bbox = None
    raw_bbox = (query.get("bbox") or "").strip()
    if raw_bbox:
        try:
            bbox = BBox.from_photon_param(raw_bbox)
        except ValueError as exc:
            raise BadRequest(str(exc)) from None
        # Also catches a box sent as lat,lon: it then lands far from both islands.
        if all(bbox.intersection(box) is None for box in ISLANDS.values()):
            raise BadRequest("bbox covers neither Mauritius nor Rodrigues (order is minLon,minLat,maxLon,maxLat)")
    params = SearchParams(q=q, lang=pick_lang(query.get("lang")), lat=lat, lon=lon, limit=limit, island=island,
                          bbox=bbox)
    if bbox is not None and island is not None and params.area() is None:
        raise BadRequest("bbox does not overlap the island")
    return params


def _collection(features: list[dict]) -> dict:
    return {"type": "FeatureCollection", "features": features}


def _local_feature(hit: LocalHit, lang: str) -> dict:
    place: LocalPlace = hit.place
    return {
        "type": "Feature",
        "geometry": {"type": "Point", "coordinates": [place.lon, place.lat]},
        "properties": {
            "name": place.display_name(lang),
            "osm_name": place.osm_name,
            "osm_type": place.osm_type,
            "osm_id": place.osm_id,
            "osm_key": place.osm_key,
            "osm_value": place.osm_value,
            "city": place.city,
            "district": place.district,
            "category": place.category,
            "island": place.island,
            "source": "local",
        },
    }


def _osm_feature(feature: dict) -> dict | None:
    """Photon feature with ``island`` and ``source`` added; None if outside coverage."""
    lon, lat = feature["geometry"]["coordinates"][:2]
    island = island_for(lat, lon)
    if island is None:
        return None
    properties = dict(feature["properties"])
    for key in REQUIRED_PROPERTIES:
        properties.setdefault(key, None)
    properties["island"] = island
    properties["source"] = "osm"
    return {"type": "Feature", "geometry": {"type": "Point", "coordinates": [lon, lat]}, "properties": properties}


def _osm_key(feature: dict) -> tuple[str, int] | None:
    props = feature["properties"]
    osm_type, osm_id = props.get("osm_type"), props.get("osm_id")
    if not osm_type or osm_id is None:
        return None
    try:
        return (str(osm_type).upper()[:1], int(osm_id))
    except (TypeError, ValueError):
        return None


class SearchService:
    def __init__(self, photon: PhotonClient, local: LocalIndex | None = None):
        self.photon = photon
        self.local = local or LocalIndex()

    def search(self, params: SearchParams) -> dict:
        """Place search. Raises PhotonUnavailable only when there is nothing local to show."""
        hits = [h for h in self.local.find(params.q, island=params.island) if params.accepts(h.place.lat, h.place.lon)]
        strong = [h for h in hits if h.score >= matching.STRONG]
        weak = [h for h in hits if h.score < matching.STRONG]
        if params.lat is not None and params.lon is not None:
            def order(hit: LocalHit) -> tuple[int, float]:
                return (-hit.score, distance_m(params.lat, params.lon, hit.place.lat, hit.place.lon))

            strong.sort(key=order)
            weak.sort(key=order)

        features: list[dict] = []
        seen: set[tuple[str, int]] = set()
        for hit in strong:
            if len(features) >= params.limit:
                break
            features.append(_local_feature(hit, params.lang))
            seen.add(hit.place.key)

        if len(features) < params.limit:
            try:
                photon_features = self.photon.search(
                    params.q,
                    lang=params.lang,
                    lat=params.lat,
                    lon=params.lon,
                    limit=params.limit + _PHOTON_EXTRA,
                    bbox=area.as_photon_param() if (area := params.area()) else None,
                )
            except PhotonUnavailable:
                if not features and not weak:
                    raise
                log.warning("Photon unavailable; answering %r from local names only", params.q)
                photon_features = []
            for raw in photon_features:
                if len(features) >= params.limit:
                    break
                feature = _osm_feature(raw)
                if feature is None:
                    continue
                lon, lat = feature["geometry"]["coordinates"]
                if not params.accepts(lat, lon):
                    continue
                key = _osm_key(feature)
                if key is not None:
                    if key in seen:
                        continue
                    seen.add(key)
                features.append(feature)

        for hit in weak:
            if len(features) >= params.limit:
                break
            if hit.place.key in seen:
                continue
            seen.add(hit.place.key)
            features.append(_local_feature(hit, params.lang))

        return _collection(features)

    def reverse(self, lat: float, lon: float, lang: str = "en", limit: int = 1) -> dict:
        """Nearest road or place first. A point outside both islands gives an empty collection."""
        lang = pick_lang(lang)
        if island_for(lat, lon) is None:
            return _collection([])
        limit = max(1, min(MAX_LIMIT, limit))
        features = []
        for raw in self.photon.reverse(lat, lon, lang=lang, limit=limit):
            feature = _osm_feature(raw)
            if feature is not None:
                features.append(feature)
        return _collection(features[:limit])
