"""Closures feed -> exclude_polygons, and routing around closures (d)."""
from __future__ import annotations

import math
from datetime import datetime, timedelta, timezone

import pytest

from conftest import edge_names, loc
from mu_routing.closures import (
    BUFFER_M,
    Closure,
    apply_closures,
    blocking_ids,
    closures_from_feed,
    line_hits_ring,
    point_ring,
    route_with_closures,
    segment_ring,
)

NOW = datetime(2026, 12, 30, 8, 0, tzinfo=timezone.utc)
LAT, LON = -20.16, 57.50


def _metres(lat0, lon0, lat, lon):
    return math.hypot((lat - lat0) * 110_574.0, (lon - lon0) * 111_320.0 * math.cos(math.radians(lat0)))


def _offset(lat, lon, north_m, east_m):
    return lat + north_m / 110_574.0, lon + east_m / (111_320.0 * math.cos(math.radians(lat)))


def feature(geometry, fid="rpt_1", kind="flood", expires=NOW + timedelta(hours=1)):
    props = {"id": fid, "kind": kind}
    if expires is not None:
        props["expires_at"] = expires.isoformat().replace("+00:00", "Z") if isinstance(expires, datetime) else expires
    return {"type": "Feature", "geometry": geometry, "properties": props}


def fc(*features):
    return {"type": "FeatureCollection", "features": list(features)}


# --- feed parsing ----------------------------------------------------------------

def test_polygon_passed_through_and_closed():
    ring = [[57.50, -20.16], [57.51, -20.16], [57.51, -20.17], [57.50, -20.17]]
    [c] = closures_from_feed(fc(feature({"type": "Polygon", "coordinates": [ring]})), NOW)
    assert c.id == "rpt_1" and c.kind == "flood"
    assert c.rings == [ring + [ring[0]]]


def test_point_becomes_25m_octagon_around_circle():
    [c] = closures_from_feed(fc(feature({"type": "Point", "coordinates": [LON, LAT]})), NOW)
    [ring] = c.rings
    assert len(ring) == 9 and ring[0] == ring[-1]
    # every vertex sits just outside 25 m, and every edge midpoint at 25 m or more
    for (x1, y1), (x2, y2) in zip(ring, ring[1:]):
        assert _metres(LAT, LON, y1, x1) == pytest.approx(BUFFER_M / math.cos(math.pi / 8), rel=0.01)
        assert _metres(LAT, LON, (y1 + y2) / 2, (x1 + x2) / 2) >= BUFFER_M * 0.995


def test_line_buffered_by_25m():
    a = [LON, LAT]
    b_lat, b_lon = _offset(LAT, LON, 0, 500)
    c_lat, c_lon = _offset(b_lat, b_lon, 300, 0)
    line = {"type": "LineString", "coordinates": [a, [b_lon, b_lat], [c_lon, c_lat]]}
    [c] = closures_from_feed(fc(feature(line)), NOW)
    assert len(c.rings) == 2
    near = _offset(LAT, LON, 20, 250)   # 20 m north of the first segment
    far = _offset(LAT, LON, 40, 250)    # 40 m north
    assert line_hits_ring([(near[1], near[0])], c.rings[0])
    assert not any(line_hits_ring([(far[1], far[0])], r) for r in c.rings)
    beyond_end = _offset(LAT, LON, 0, -20)  # 20 m before the start
    assert line_hits_ring([(beyond_end[1], beyond_end[0])], c.rings[0])


def test_multi_geometries():
    geom = {"type": "GeometryCollection", "geometries": [
        {"type": "MultiPoint", "coordinates": [[LON, LAT], [LON + 0.01, LAT]]},
        {"type": "MultiLineString", "coordinates": [[[LON, LAT], [LON + 0.01, LAT]]]},
        {"type": "MultiPolygon", "coordinates": [[[[57.5, -20.1], [57.6, -20.1], [57.6, -20.2], [57.5, -20.1]]]]},
    ]}
    [c] = closures_from_feed(fc(feature(geom)), NOW)
    assert len(c.rings) == 4


def test_expired_items_skipped():
    items = fc(
        feature({"type": "Point", "coordinates": [LON, LAT]}, "old", expires=NOW - timedelta(seconds=1)),
        feature({"type": "Point", "coordinates": [LON, LAT]}, "live", expires=NOW + timedelta(minutes=5)),
        feature({"type": "Point", "coordinates": [LON, LAT]}, "no_expiry", expires=None),
        feature({"type": "Point", "coordinates": [LON, LAT]}, "offset", expires="2026-12-30T12:30:00+04:00"),
        feature({"type": "Point", "coordinates": [LON, LAT]}, "offset_old", expires="2026-12-30T11:59:00+04:00"),
    )
    ids = [c.id for c in closures_from_feed(items, NOW)]
    assert ids == ["live", "no_expiry", "offset"]


def test_bad_features_ignored():
    items = fc(
        {"type": "Feature", "geometry": None, "properties": {"id": "x"}},
        feature({"type": "Point", "coordinates": ["a", "b"]}, "bad_point"),
        feature({"type": "Polygon", "coordinates": [[[57.5, -20.1], [57.6, -20.1]]]}, "two_points"),
        feature({"type": "Point", "coordinates": [LON, LAT]}, "good"),
    )
    assert [c.id for c in closures_from_feed(items, NOW)] == ["good"]


def test_caller_polygons_kept():
    own = [[57.0, -20.0], [57.1, -20.0], [57.1, -20.1], [57.0, -20.0]]
    closure = Closure("c1", "closure", [point_ring(LON, LAT)])
    req = {"locations": [], "exclude_polygons": [own]}
    out = apply_closures(req, [closure])
    assert out["exclude_polygons"][0] == own and len(out["exclude_polygons"]) == 2
    assert req["exclude_polygons"] == [own]  # caller's request not changed
    assert "exclude_polygons" not in apply_closures({"locations": []}, [])


def test_blocking_ids_from_route_line():
    ring = segment_ring([LON, LAT], [LON + 0.001, LAT])
    hit, miss = Closure("hit", "flood", [ring]), Closure("miss", "flood", [point_ring(LON + 0.05, LAT)])
    line = [(LON + 0.0005, LAT - 0.01), (LON + 0.0005, LAT + 0.01)]  # crosses the rectangle, no vertex inside
    assert blocking_ids(line, [hit, miss]) == ["hit"]


# --- routing around closures on the test network (d) ---------------------------------

def _req(points, a="A", b="E_END"):
    return {"locations": [loc(points, a), loc(points, b)], "costing": "auto", "language": "en-GB"}


def _box(points, key, half_m=150):
    lat, lon = points[key]
    s, w = _offset(lat, lon, -half_m, -half_m)
    n, e = _offset(lat, lon, half_m, half_m)
    return {"type": "Polygon", "coordinates": [[[w, s], [e, s], [e, n], [w, n], [w, s]]]}


@pytest.mark.graph
def test_flood_polygon_on_m1_moves_route(service, points):
    base = route_with_closures(service, _req(points), [])
    assert base.ok and "M1" in edge_names(service, base.body)

    closures = closures_from_feed(fc(feature(_box(points, "M2"), "flood_m1")))
    res = route_with_closures(service, _req(points), closures)
    assert res.ok and res.closures_applied == 1
    names = edge_names(service, res.body)
    assert "M1" not in names and "Royal Road" in names
    assert res.body["trip"]["summary"]["length"] > base.body["trip"]["summary"]["length"]


@pytest.mark.graph
def test_point_accident_on_m1_moves_route(service, points):
    lat, lon = points["M2"]
    closures = closures_from_feed(fc(feature({"type": "Point", "coordinates": [lon, lat]}, "acc", "accident")))
    res = route_with_closures(service, _req(points), closures)
    assert res.ok and "M1" not in edge_names(service, res.body)


@pytest.mark.graph
def test_expired_closure_not_applied(service, points):
    closures = closures_from_feed(
        fc(feature(_box(points, "M2"), "old", expires=datetime.now(timezone.utc) - timedelta(minutes=1))))
    res = route_with_closures(service, _req(points), closures)
    assert res.ok and res.closures_applied == 0 and "M1" in edge_names(service, res.body)


@pytest.mark.graph
def test_both_roads_closed_is_blocked_by_closure(service, points):
    r_lat1, r_lon1 = points["R2"]
    r_lat2, r_lon2 = points["R3"]
    royal = {"type": "LineString", "coordinates": [[r_lon1, r_lat1], [r_lon2, r_lat2]]}
    closures = closures_from_feed(fc(feature(_box(points, "M2"), "flood_m1"),
                                     feature(royal, "works_royal", "closure")))
    res = route_with_closures(service, _req(points), closures)
    assert res.status == 400
    assert res.body["error_code"] == 442
    assert res.body["reason"] == "blocked_by_closure"
    assert res.body["closure_ids"] == ["flood_m1"]  # the way the open route would have taken


@pytest.mark.graph
def test_every_way_covered_returns_no_route(service, points):
    cover = {"type": "Polygon", "coordinates": [[
        [p[1], p[0]] for p in (
            _offset(*points["W"], -3000, -2500),
            _offset(*points["W"], -3000, 11500),
            _offset(*points["W"], 2500, 11500),
            _offset(*points["W"], 2500, -2500),
            _offset(*points["W"], -3000, -2500),
        )]]}
    closures = closures_from_feed(fc(feature(cover, "cyclone_flooding")))
    res = route_with_closures(service, _req(points), closures)
    assert res.status == 400
    assert res.body["reason"] == "blocked_by_closure"
    assert res.body["closure_ids"] == ["cyclone_flooding"]


@pytest.mark.graph
def test_other_errors_pass_through(service, points):
    # an unknown costing is a bad request, not a closure problem
    closures = closures_from_feed(fc(feature(_box(points, "M2"))))
    res = route_with_closures(service, dict(_req(points), costing="spaceship"), closures)
    assert res.status == 400 and "reason" not in res.body


def test_until_and_type_from_the_current_feed():
    ring = [[57.50, -20.16], [57.51, -20.16], [57.51, -20.17], [57.50, -20.16]]
    poly = {"type": "Polygon", "coordinates": [ring]}
    feed = {"type": "FeatureCollection", "generatedAt": "2026-12-30T12:00:00+04:00", "features": [
        {"type": "Feature", "geometry": poly, "properties": {"id": "a", "type": "admin", "until": None}},
        {"type": "Feature", "geometry": poly, "properties": {"id": "b", "type": "flood", "until": "2000-01-01T00:00:00+04:00",
                                                             "expires_at": "2099-01-01T00:00:00Z"}},
        {"type": "Feature", "geometry": poly, "properties": {"id": "c", "type": "closure", "until": "2099-01-01T00:00:00+04:00", "count": 3}},
    ]}
    assert [(c.id, c.kind) for c in closures_from_feed(feed)] == [("a", "admin"), ("c", "closure")]
