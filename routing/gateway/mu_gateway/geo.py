"""Small geometry helpers in degrees, good enough at island scale (a few tens of km)."""

from __future__ import annotations

import math
from collections.abc import Iterable, Sequence

Coord = tuple[float, float]  # (lon, lat)
Ring = list[list[float]]  # closed ring of [lon, lat]

_M_PER_DEG_LAT = 111_320.0


def _m_per_deg_lon(lat: float) -> float:
    return _M_PER_DEG_LAT * math.cos(math.radians(lat))


def distance_m(a: Coord, b: Coord) -> float:
    """Great-circle distance in metres between two (lon, lat) points."""
    lon1, lat1 = a
    lon2, lat2 = b
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * 6_371_000.0 * math.asin(math.sqrt(min(1.0, h)))


def circle(center: Coord, radius_m: float, sides: int = 8) -> Ring:
    """Closed polygon with ``sides`` corners around a point."""
    lon, lat = center
    dlat = radius_m / _M_PER_DEG_LAT
    dlon = radius_m / _m_per_deg_lon(lat)
    ring = []
    for i in range(sides):
        angle = 2 * math.pi * i / sides
        ring.append([round(lon + dlon * math.cos(angle), 7), round(lat + dlat * math.sin(angle), 7)])
    ring.append(list(ring[0]))
    return ring


def segment_box(a: Coord, b: Coord, radius_m: float) -> Ring:
    """Rectangle around segment a-b, ``radius_m`` on each side and past each end."""
    lat0 = (a[1] + b[1]) / 2
    kx, ky = _m_per_deg_lon(lat0), _M_PER_DEG_LAT
    ax, ay = a[0] * kx, a[1] * ky
    bx, by = b[0] * kx, b[1] * ky
    dx, dy = bx - ax, by - ay
    length = math.hypot(dx, dy)
    if length < 1e-6:
        return circle(a, radius_m)
    ux, uy = dx / length, dy / length  # along
    nx, ny = -uy, ux  # across
    corners = [
        (ax - ux * radius_m + nx * radius_m, ay - uy * radius_m + ny * radius_m),
        (bx + ux * radius_m + nx * radius_m, by + uy * radius_m + ny * radius_m),
        (bx + ux * radius_m - nx * radius_m, by + uy * radius_m - ny * radius_m),
        (ax - ux * radius_m - nx * radius_m, ay - uy * radius_m - ny * radius_m),
    ]
    ring = [[round(x / kx, 7), round(y / ky, 7)] for x, y in corners]
    ring.append(list(ring[0]))
    return ring


def ring_length_m(ring: Sequence[Sequence[float]]) -> float:
    """Perimeter of a ring, closing it if needed."""
    total = 0.0
    points = list(ring)
    if points and list(points[0]) != list(points[-1]):
        points.append(points[0])
    for p, q in zip(points, points[1:]):
        total += distance_m((p[0], p[1]), (q[0], q[1]))
    return total


def ring_vertices(ring: Sequence[Sequence[float]]) -> int:
    return len(ring)


def bbox(rings: Iterable[Sequence[Sequence[float]]]) -> tuple[float, float, float, float]:
    """(min_lon, min_lat, max_lon, max_lat) over all rings."""
    xs, ys = [], []
    for ring in rings:
        for p in ring:
            xs.append(p[0])
            ys.append(p[1])
    return (min(xs), min(ys), max(xs), max(ys))


def point_in_ring(point: Coord, ring: Sequence[Sequence[float]]) -> bool:
    """Even-odd rule."""
    x, y = point
    inside = False
    n = len(ring)
    j = n - 1
    for i in range(n):
        xi, yi = ring[i][0], ring[i][1]
        xj, yj = ring[j][0], ring[j][1]
        if (yi > y) != (yj > y):
            cross_x = (xj - xi) * (y - yi) / (yj - yi) + xi
            if x < cross_x:
                inside = not inside
        j = i
    return inside


def _orient(a: Coord, b: Coord, c: Coord) -> float:
    return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])


def _on_segment(a: Coord, b: Coord, c: Coord) -> bool:
    return min(a[0], b[0]) <= c[0] <= max(a[0], b[0]) and min(a[1], b[1]) <= c[1] <= max(a[1], b[1])


def segments_intersect(p1: Coord, p2: Coord, q1: Coord, q2: Coord) -> bool:
    d1 = _orient(q1, q2, p1)
    d2 = _orient(q1, q2, p2)
    d3 = _orient(p1, p2, q1)
    d4 = _orient(p1, p2, q2)
    if ((d1 > 0 and d2 < 0) or (d1 < 0 and d2 > 0)) and ((d3 > 0 and d4 < 0) or (d3 < 0 and d4 > 0)):
        return True
    if d1 == 0 and _on_segment(q1, q2, p1):
        return True
    if d2 == 0 and _on_segment(q1, q2, p2):
        return True
    if d3 == 0 and _on_segment(p1, p2, q1):
        return True
    if d4 == 0 and _on_segment(p1, p2, q2):
        return True
    return False


def line_touches_ring(line: Sequence[Coord], ring: Sequence[Sequence[float]]) -> bool:
    """True when any point of the line is inside the ring or any segment crosses its edge."""
    if not line:
        return False
    box = bbox([ring])
    for p in line:
        if box[0] <= p[0] <= box[2] and box[1] <= p[1] <= box[3] and point_in_ring(p, ring):
            return True
    edges = [((ring[i][0], ring[i][1]), (ring[i + 1][0], ring[i + 1][1])) for i in range(len(ring) - 1)]
    for a, b in zip(line, line[1:]):
        if max(a[0], b[0]) < box[0] or min(a[0], b[0]) > box[2] or max(a[1], b[1]) < box[1] or min(a[1], b[1]) > box[3]:
            continue
        for e1, e2 in edges:
            if segments_intersect(a, b, e1, e2):
                return True
    return False


def decode_polyline(encoded: str, precision: int = 6) -> list[Coord]:
    """Decode an encoded polyline (Valhalla uses precision 6) into (lon, lat) points."""
    factor = 10**precision
    coords: list[Coord] = []
    index = lat = lon = 0
    length = len(encoded)
    while index < length:
        values = []
        for _ in range(2):
            shift = result = 0
            while True:
                byte = ord(encoded[index]) - 63
                index += 1
                result |= (byte & 0x1F) << shift
                shift += 5
                if byte < 0x20:
                    break
            values.append(~(result >> 1) if result & 1 else result >> 1)
        lat += values[0]
        lon += values[1]
        coords.append((lon / factor, lat / factor))
    return coords
