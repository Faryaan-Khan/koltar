"""What the gateway does to a route request before and after Valhalla (docs/api.md, section 1)."""

from __future__ import annotations

import copy
import math
import re
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any

from mu_search.islands import island_for

from . import geo
from .closures import Closure

LANGUAGES = ("en-US", "en-GB", "fr-FR")  # what Valhalla is asked for; the App sends en-US or fr-FR
DEFAULT_LANGUAGE = "en-GB"

# Valhalla error codes that mean "no route" or "no road near a location". With
# closures applied, the second one also happens when a location is inside one.
NO_ROUTE_CODES = {442, 171}
OSRM_NO_ROUTE_CODES = {"NoRoute", "NoSegment"}

NO_PATH_MESSAGE = "No path could be found for input"
OSRM_NO_PATH_MESSAGE = "Impossible route between points"
MAX_PROBES = 4


@dataclass(frozen=True)
class ExcludeLimits:
    """Valhalla's service_limits for exclude_polygons (its defaults are 10 km and 100)."""

    max_length_m: float = 10_000.0
    max_vertices: int = 100


@dataclass
class PreparedRoute:
    body: dict
    applied: list[Closure] = field(default_factory=list)
    skipped: list[Closure] = field(default_factory=list)
    caller_polygons: list = field(default_factory=list)


class RouteRejected(Exception):
    """The gateway answers this itself, without asking Valhalla."""

    def __init__(self, reason: str):
        super().__init__(reason)
        self.reason = reason


def no_route_body(reason: str, osrm: bool = False, **extra: Any) -> dict:
    """Valhalla's 442 error with ``reason`` added; OSRM-shaped when the caller asked for ``format: osrm``,
    as Valhalla itself answers then (``error_code`` is kept so one check works for both)."""
    if osrm:
        body = {"code": "NoRoute", "message": OSRM_NO_PATH_MESSAGE, "error_code": 442, "reason": reason}
    else:
        body = {"error_code": 442, "error": NO_PATH_MESSAGE, "status_code": 400, "reason": reason}
    body.update(extra)
    return body


def wants_osrm(body: Any) -> bool:
    return isinstance(body, dict) and body.get("format") == "osrm"


def pick_language(value: Any) -> str:
    """``en-US``, ``en-GB`` or ``fr-FR``. Those three are kept; ``fr``, ``fr_MU``... become ``fr-FR``;
    anything else ``en-GB``."""
    if not isinstance(value, str):
        return DEFAULT_LANGUAGE
    tag = value.strip().replace("_", "-").lower()
    for language in LANGUAGES:
        if tag == language.lower():
            return language
    return "fr-FR" if tag[:2] == "fr" else DEFAULT_LANGUAGE


def request_language(body: dict) -> str:
    """The language asked for: ``directions_options.language`` (what the App sends) or ``language``."""
    options = body.get("directions_options")
    if isinstance(options, dict) and options.get("language"):
        return pick_language(options["language"])
    return pick_language(body.get("language"))


# Valhalla's French roundabout ordinals read "1er", "2e", "3ème"... before "sortie", which is
# feminine: "1re sortie", "3e sortie". Street names such as "Rue du 1er Mai" are left alone.
_FIRST_EXIT = re.compile(r"\b1er(\s+sortie)")
_NTH_EXIT = re.compile(r"\b(\d+)(?:ème|eme)(\s+sortie)")


def fix_french_text(text: str) -> str:
    return _NTH_EXIT.sub(r"\1e\2", _FIRST_EXIT.sub(r"1re\1", text))


def localize(payload: Any) -> Any:
    """A French route answer with the ordinal fix applied to every string."""
    if isinstance(payload, str):
        return fix_french_text(payload)
    if isinstance(payload, list):
        return [localize(v) for v in payload]
    if isinstance(payload, dict):
        return {k: localize(v) for k, v in payload.items()}
    return payload


def _location_coord(location: Any) -> tuple[float, float] | None:
    if not isinstance(location, dict):
        return None
    lat, lon = location.get("lat"), location.get("lon")
    for v in (lat, lon):
        if isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(v):
            return None
    return (float(lon), float(lat))


def location_coords(body: dict) -> list[tuple[float, float]]:
    locations = body.get("locations")
    if not isinstance(locations, list):
        return []
    coords = []
    for location in locations:
        c = _location_coord(location)
        if c is not None:
            coords.append(c)
    return coords


def check_islands(body: dict) -> None:
    """Raise RouteRejected when a location is off both islands or the trip spans two islands."""
    coords = location_coords(body)
    if not coords:
        return  # Valhalla reports malformed locations itself
    islands = {island_for(lat, lon) for lon, lat in coords}
    if None in islands:
        raise RouteRejected("outside_coverage")
    if len(islands) > 1:
        raise RouteRejected("different_islands")


def _caller_polygons(value: Any) -> list:
    """exclude_polygons the caller sent, as a list of rings. GeoJSON input is turned into rings."""
    if value is None:
        return []
    if isinstance(value, list):
        return value
    if isinstance(value, dict):
        geometries = []
        if value.get("type") == "FeatureCollection":
            geometries = [f.get("geometry") for f in value.get("features") or [] if isinstance(f, dict)]
        elif value.get("type") == "Feature":
            geometries = [value.get("geometry")]
        else:
            geometries = [value]
        rings = []
        for g in geometries:
            if isinstance(g, dict) and g.get("type") == "Polygon" and g.get("coordinates"):
                rings.append(g["coordinates"][0])
            elif isinstance(g, dict) and g.get("type") == "MultiPolygon":
                rings.extend(p[0] for p in g.get("coordinates") or [] if p)
        return rings
    return []


def _caller_cost(rings: list) -> tuple[float, int]:
    length, vertices = 0.0, 0
    for ring in rings:
        try:
            length += geo.ring_length_m(ring)
            vertices += len(ring)
        except (TypeError, IndexError):
            continue
    return length, vertices


def _distance_to_trip(closure: Closure, coords: list[tuple[float, float]]) -> float:
    if not coords:
        return 0.0
    center = closure.center()
    return min(geo.distance_m(center, c) for c in coords)


def ring_key(ring: Any) -> tuple | None:
    """A ring compared by its points rounded to 6 decimals, without the closing point."""
    try:
        points = [(round(float(p[0]), 6), round(float(p[1]), 6)) for p in ring]
    except (TypeError, ValueError, IndexError):
        return None
    if len(points) > 1 and points[0] == points[-1]:
        points.pop()
    return tuple(points) or None


def prepare(body: dict, closures: list[Closure], limits: ExcludeLimits = ExcludeLimits()) -> PreparedRoute:
    """Copy of the request with language, date_time and closures set.

    Closures nearest the trip's locations go first; any that would push the request past
    Valhalla's exclude_polygons limits are left out (reported in ``skipped``). The App adds the
    closures feed to its own requests, so a closure ring the caller already sent is not added
    again: the caller's copy counts as that closure's.
    """
    out = copy.deepcopy(body)
    language = request_language(out)
    out["language"] = language
    if isinstance(out.get("directions_options"), dict):
        out["directions_options"]["language"] = language
    if not out.get("date_time"):
        out["date_time"] = {"type": 0}

    caller = _caller_polygons(out.get("exclude_polygons"))
    caller_keys = {k for k in map(ring_key, caller) if k is not None}
    length, vertices = _caller_cost(caller)
    coords = location_coords(out)

    applied: list[Closure] = []
    skipped: list[Closure] = []
    covered: set[tuple] = set()  # caller rings that are an applied closure's
    rings = list(caller)
    for closure in sorted(closures, key=lambda c: _distance_to_trip(c, coords)):
        polygons = closure.polygons()
        keys = [ring_key(r) for r in polygons]
        new = [r for r, k in zip(polygons, keys) if k not in caller_keys]
        c_len = sum(geo.ring_length_m(r) for r in new)
        c_vert = sum(len(r) for r in new)
        if new and (length + c_len > limits.max_length_m or vertices + c_vert > limits.max_vertices):
            skipped.append(closure)
            continue
        length += c_len
        vertices += c_vert
        applied.append(closure)
        covered.update(k for k in keys if k in caller_keys)
        rings.extend(new)

    if rings:
        out["exclude_polygons"] = rings
    else:
        out.pop("exclude_polygons", None)
    own = [r for r in caller if ring_key(r) not in covered]
    return PreparedRoute(body=out, applied=applied, skipped=skipped, caller_polygons=own)


def is_no_route(status: int, payload: Any) -> bool:
    if status < 400 or not isinstance(payload, dict):
        return False
    if payload.get("error_code") in NO_ROUTE_CODES:
        return True
    return payload.get("code") in OSRM_NO_ROUTE_CODES


def probe_body(prepared: PreparedRoute, closed: list[Closure] = ()) -> dict:
    """The same trip with only the caller's polygons and ``closed``, asking only for the route shape."""
    body = copy.deepcopy(prepared.body)
    rings = list(prepared.caller_polygons)
    for closure in closed:
        rings.extend(closure.polygons())
    if rings:
        body["exclude_polygons"] = rings
    else:
        body.pop("exclude_polygons", None)
    for key in ("format", "banner_instructions", "voice_instructions", "alternates", "id"):
        body.pop(key, None)
    body["directions_type"] = "none"
    return body


def _trip_shape(trip: Any) -> list[tuple[float, float]]:
    points: list[tuple[float, float]] = []
    legs = trip.get("legs") if isinstance(trip, dict) else None
    for leg in legs if isinstance(legs, list) else []:
        shape = leg.get("shape") if isinstance(leg, dict) else None
        if isinstance(shape, str):
            points.extend(geo.decode_polyline(shape, 6))
    return points


def route_shapes(payload: Any) -> list[list[tuple[float, float]]]:
    """Points of the best route and each alternate in a Valhalla JSON answer, as (lon, lat)."""
    if not isinstance(payload, dict):
        return []
    shapes = [_trip_shape(payload.get("trip"))]
    for alternate in payload.get("alternates") or []:
        if isinstance(alternate, dict):
            shapes.append(_trip_shape(alternate.get("trip")))
    return [s for s in shapes if s]


def crossed_closures(candidates: list[Closure], shapes: list[list[tuple[float, float]]], coords: list[tuple[float, float]]) -> list[Closure]:
    """Closures that a route crosses, or that cover a trip location."""
    out = []
    for closure in candidates:
        rings = closure.polygons()
        crossed = any(geo.line_touches_ring(shape, ring) for shape in shapes for ring in rings)
        if crossed or any(geo.point_in_ring(c, ring) for c in coords for ring in rings):
            out.append(closure)
    return out


def find_blocking(prepared: PreparedRoute, route: Callable[[dict], Any]) -> list[str] | None:
    """Ids of the closures that together leave no way through, or None if the trip fails without any.

    ``route(body)`` returns Valhalla's JSON answer for a probe, or None when it found no route.
    First probe: no closures. Each later probe closes what earlier routes crossed, and whatever the
    new route crosses is added, until no route is left (or ``MAX_PROBES`` is reached).
    """
    coords = location_coords(prepared.body)
    found: list[Closure] = []
    for attempt in range(MAX_PROBES):
        payload = route(probe_body(prepared, found))
        if payload is None:
            if attempt == 0:
                return None  # blocked even with every closure open: not a closure problem
            break
        remaining = [c for c in prepared.applied if c not in found]
        new = crossed_closures(remaining, route_shapes(payload), coords)
        if not new:
            break
        found.extend(new)
    return [c.id for c in found] or [c.id for c in prepared.applied]
