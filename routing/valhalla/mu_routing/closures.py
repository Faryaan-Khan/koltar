"""Closures, floods and accidents as no-go areas for routing.

The backend publishes active items as GeoJSON (docs/api.md, section 5). Each
item becomes one or more Valhalla `exclude_polygons` rings:

- Polygon / MultiPolygon: the outer ring as is (holes are ignored, so the
  whole area is avoided).
- Point / MultiPoint: an octagon drawn around a 25 m circle.
- LineString / MultiLineString: one rectangle per segment, 25 m either side
  and 25 m past each end.

Items whose `until` (or the older `expires_at`) has passed are skipped. An
item without a readable end stays active until the backend removes it. The
item's `type` (admin, closure, flood) is kept as its kind.

When the request with closures finds no route but the same request without
them does, the route is blocked by a closure; `route_with_closures` then
answers error 442 with reason `blocked_by_closure` and the ids of the items
that the unblocked route would have crossed.
"""
from __future__ import annotations

import copy
import math
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Iterable, Mapping, Sequence

from .client import ValhallaError, decode_polyline
from .islands import coverage_problem
from .narrative import localize

BUFFER_M = 25.0
NO_ROUTE_CODES = (171, 442)
M_PER_DEG_LAT = 110_574.0

Ring = list[list[float]]  # [[lon, lat], ...], closed


@dataclass
class Closure:
    id: str
    kind: str
    rings: list[Ring] = field(default_factory=list)


def _parse_time(value: Any) -> datetime | None:
    if not isinstance(value, str) or not value:
        return None
    text = value.strip()
    if text.endswith(("Z", "z")):
        text = text[:-1] + "+00:00"
    try:
        parsed = datetime.fromisoformat(text)
    except ValueError:
        return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed


def _m_per_deg_lon(lat: float) -> float:
    return 111_320.0 * math.cos(math.radians(lat))


def _valid_coord(c: Any) -> bool:
    return (
        isinstance(c, Sequence)
        and len(c) >= 2
        and all(isinstance(v, (int, float)) and math.isfinite(v) for v in c[:2])
        and -180 <= c[0] <= 180
        and -90 <= c[1] <= 90
    )


def point_ring(lon: float, lat: float, radius_m: float = BUFFER_M) -> Ring:
    """Octagon that contains the circle of radius_m around the point."""
    r = radius_m / math.cos(math.pi / 8)
    kx, ky = _m_per_deg_lon(lat), M_PER_DEG_LAT
    ring = []
    for i in range(8):
        a = math.pi / 8 + i * math.pi / 4
        ring.append([round(lon + r * math.cos(a) / kx, 7), round(lat + r * math.sin(a) / ky, 7)])
    ring.append(ring[0])
    return ring


def segment_ring(a: Sequence[float], b: Sequence[float], radius_m: float = BUFFER_M) -> Ring:
    """Rectangle around segment a-b, radius_m either side and past each end."""
    lat0 = (a[1] + b[1]) / 2
    kx, ky = _m_per_deg_lon(lat0), M_PER_DEG_LAT
    dx, dy = (b[0] - a[0]) * kx, (b[1] - a[1]) * ky
    length = math.hypot(dx, dy)
    if length < 1e-6:
        return point_ring(a[0], a[1], radius_m)
    ux, uy = dx / length, dy / length
    nx, ny = -uy, ux
    corners = [
        (-radius_m, -radius_m, a),
        (-radius_m, radius_m, a),
        (radius_m, radius_m, b),
        (radius_m, -radius_m, b),
    ]
    ring = []
    for along, side, p in corners:
        x = along * ux + side * nx
        y = along * uy + side * ny
        ring.append([round(p[0] + x / kx, 7), round(p[1] + y / ky, 7)])
    ring.append(ring[0])
    return ring


def _close(ring: list) -> Ring | None:
    pts = [[float(c[0]), float(c[1])] for c in ring if _valid_coord(c)]
    if len(pts) != len(ring) or len(pts) < 3:
        return None
    if pts[0] != pts[-1]:
        pts.append(pts[0])
    return pts if len(pts) >= 4 else None


def geometry_rings(geometry: Mapping, radius_m: float = BUFFER_M) -> list[Ring]:
    gtype = geometry.get("type")
    coords = geometry.get("coordinates")
    rings: list[Ring] = []
    if gtype == "Polygon":
        if coords and (r := _close(coords[0])):
            rings.append(r)
    elif gtype == "MultiPolygon":
        for poly in coords or []:
            if poly and (r := _close(poly[0])):
                rings.append(r)
    elif gtype == "Point":
        if _valid_coord(coords):
            rings.append(point_ring(coords[0], coords[1], radius_m))
    elif gtype == "MultiPoint":
        rings += [point_ring(c[0], c[1], radius_m) for c in coords or [] if _valid_coord(c)]
    elif gtype == "LineString":
        rings += _line_rings(coords or [], radius_m)
    elif gtype == "MultiLineString":
        for line in coords or []:
            rings += _line_rings(line, radius_m)
    elif gtype == "GeometryCollection":
        for g in geometry.get("geometries") or []:
            if isinstance(g, Mapping):
                rings += geometry_rings(g, radius_m)
    return rings


def _line_rings(line: list, radius_m: float) -> list[Ring]:
    pts = [c for c in line if _valid_coord(c)]
    if len(pts) != len(line) or not pts:
        return []
    if len(pts) == 1:
        return [point_ring(pts[0][0], pts[0][1], radius_m)]
    return [segment_ring(a, b, radius_m) for a, b in zip(pts, pts[1:])]


def closures_from_feed(
    feed: Mapping, now: datetime | None = None, radius_m: float = BUFFER_M
) -> list[Closure]:
    """Active closures from the backend's FeatureCollection."""
    now = now or datetime.now(timezone.utc)
    out: list[Closure] = []
    for i, feature in enumerate(feed.get("features") or []):
        if not isinstance(feature, Mapping) or not isinstance(feature.get("geometry"), Mapping):
            continue
        props = feature.get("properties") or {}
        expires = _parse_time(props.get("until")) or _parse_time(props.get("expires_at"))
        if expires is not None and expires <= now:
            continue
        rings = geometry_rings(feature["geometry"], radius_m)
        if not rings:
            continue
        kind = props.get("type") or props.get("kind") or "closure"
        out.append(Closure(str(props.get("id", f"feature_{i}")), str(kind), rings))
    return out


def exclude_polygons(closures: Iterable[Closure]) -> list[Ring]:
    return [ring for c in closures for ring in c.rings]


def apply_closures(request: Mapping, closures: Sequence[Closure]) -> dict:
    """Copy of the route request with closures added to any polygons the caller sent."""
    req = copy.deepcopy(dict(request))
    own = list(req.get("exclude_polygons") or [])
    req["exclude_polygons"] = own + exclude_polygons(closures)
    if not req["exclude_polygons"]:
        del req["exclude_polygons"]
    return req


# --- geometry tests used to name the blocking items -------------------------

def _point_in_ring(lon: float, lat: float, ring: Ring) -> bool:
    inside = False
    for (x1, y1), (x2, y2) in zip(ring, ring[1:]):
        if (y1 > lat) != (y2 > lat):
            x = x1 + (lat - y1) * (x2 - x1) / (y2 - y1)
            if lon < x:
                inside = not inside
    return inside


def _cross(o, a, b) -> float:
    return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])


def _segments_intersect(p1, p2, q1, q2) -> bool:
    d1, d2 = _cross(q1, q2, p1), _cross(q1, q2, p2)
    d3, d4 = _cross(p1, p2, q1), _cross(p1, p2, q2)
    if ((d1 > 0) != (d2 > 0)) and ((d3 > 0) != (d4 > 0)) and d1 and d2 and d3 and d4:
        return True

    def on_seg(a, b, c):
        return min(a[0], b[0]) <= c[0] <= max(a[0], b[0]) and min(a[1], b[1]) <= c[1] <= max(a[1], b[1])

    return (
        (d1 == 0 and on_seg(q1, q2, p1))
        or (d2 == 0 and on_seg(q1, q2, p2))
        or (d3 == 0 and on_seg(p1, p2, q1))
        or (d4 == 0 and on_seg(p1, p2, q2))
    )


def line_hits_ring(line: Sequence[tuple[float, float]], ring: Ring) -> bool:
    """line is [(lon, lat), ...]."""
    if any(_point_in_ring(x, y, ring) for x, y in line):
        return True
    for p1, p2 in zip(line, line[1:]):
        for q1, q2 in zip(ring, ring[1:]):
            if _segments_intersect(p1, p2, q1, q2):
                return True
    return False


def blocking_ids(line: Sequence[tuple[float, float]], closures: Iterable[Closure]) -> list[str]:
    ids = []
    for c in closures:
        if any(line_hits_ring(line, ring) for ring in c.rings) and c.id not in ids:
            ids.append(c.id)
    return ids


# --- routing ------------------------------------------------------------------

@dataclass
class RouteResult:
    status: int
    body: dict
    closures_applied: int = 0

    @property
    def ok(self) -> bool:
        return self.status == 200


def _error(reason: str, message: str, **extra) -> RouteResult:
    body = {"error_code": 442, "error": message, "status_code": 400, "reason": reason}
    body.update(extra)
    return RouteResult(400, body)


def route_with_closures(client: Any, request: Mapping, closures: Sequence[Closure]) -> RouteResult:
    """Route around every closure; tell blocked-by-closure apart from other failures.

    `client` needs a `route(dict) -> dict` method that raises
    `client.ValhallaError` on an error answer (see `ValhallaHttp`).
    """
    problem = coverage_problem(request.get("locations") or [])
    if problem == "different_islands":
        return _error(problem, "These places are on different islands")
    if problem == "outside_coverage":
        return _error(problem, "A location is outside Mauritius and Rodrigues")

    applied = len(closures)
    try:
        response = client.route(apply_closures(request, closures))
        options = request.get("directions_options")
        language = (options.get("language") if isinstance(options, Mapping) else None) or request.get("language")
        return RouteResult(200, localize(response, language), applied)
    except ValhallaError as err:
        first_error = err
    # 171: a location has no road left near it; 442: no path. Anything else
    # (bad request, limits) is passed through unchanged.
    if not closures or first_error.error_code not in NO_ROUTE_CODES:
        return RouteResult(first_error.status, first_error.body)

    probe = {
        k: v
        for k, v in request.items()
        if k not in ("format", "banner_instructions", "voice_instructions", "alternates")
    }
    probe["directions_type"] = "none"
    try:
        unblocked = client.route(probe)
    except ValhallaError:
        return RouteResult(first_error.status, first_error.body)

    line: list[tuple[float, float]] = []
    for leg in unblocked.get("trip", {}).get("legs", []):
        line += [(lon, lat) for lat, lon in decode_polyline(leg.get("shape", ""))]
    ids = blocking_ids(line, closures)
    return _error("blocked_by_closure", "No path could be found for input", closure_ids=ids)
