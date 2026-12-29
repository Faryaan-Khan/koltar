"""Driver traces -> per-edge median speeds -> traffic.tar."""
from __future__ import annotations

import pytest

from conftest import drive, edge_names, loc
from mu_routing.speeds import LiveSpeeds, Observation, edge_speeds, valid_points

# --- one trace against a made-up trace_attributes answer ------------------------

EDGES = [{"id": 11, "length": 0.5}, {"id": 22, "length": 1.0}]  # km


def _mp(edge_index, frac, **extra):
    return dict({"type": "matched", "edge_index": edge_index, "distance_along_edge": frac}, **extra)


def _pts(times):
    return [{"lat": -20.2, "lon": 57.5, "t": t} for t in times]


def test_steady_speed_over_two_edges():
    # 0, 250, 500, 750, 1000, 1500 m along the path at 10 m/s
    mps = [_mp(0, 0.0), _mp(0, 0.5), _mp(1, 0.0), _mp(1, 0.25), _mp(1, 0.5), _mp(1, 1.0)]
    obs = edge_speeds(_pts([0, 25, 50, 75, 100, 150]), {"edges": EDGES, "matched_points": mps})
    assert {o.edge: round(o.kph, 6) for o in obs} == {11: 36.0, 22: 36.0}
    assert {o.edge: o.t for o in obs} == {11: 50, 22: 150}


def test_pair_spanning_edges_is_shared_by_length():
    # 500 m on edge 11 then 40 m on edge 22, in 54 s: edge 22 is barely touched
    obs = edge_speeds(_pts([0, 54]), {"edges": EDGES, "matched_points": [_mp(0, 0.0), _mp(1, 0.04)]})
    assert {o.edge: round(o.kph, 6) for o in obs} == {11: 36.0}


def test_partial_first_and_last_edges_scaled_to_whole_edge():
    # a 2-minute piece from 37.5 % to 62 % of one 4 km edge: trace_attributes
    # reports length 0.98 km with source/target_percent_along
    edges = [{"id": 7, "length": 0.98, "source_percent_along": 0.375, "target_percent_along": 0.62}]
    obs = edge_speeds(_pts([0, 120]), {"edges": edges, "matched_points": [_mp(0, 0.375), _mp(0, 0.62)]})
    assert [round(o.kph, 1) for o in obs] == [29.4]   # 980 m in 120 s


def test_standing_still_slows_the_edge():
    mps = [_mp(0, 0.0), _mp(0, 0.5), _mp(0, 0.5), _mp(0, 1.0)]
    obs = edge_speeds(_pts([0, 25, 85, 110]), {"edges": EDGES, "matched_points": mps})
    assert [round(o.kph, 3) for o in obs] == [round(500 / 110 * 3.6, 3)]


def test_gaps_and_bad_pairs_skipped():
    mps = [_mp(0, 0.0), _mp(0, 0.5, end_route_discontinuity=True), _mp(1, 0.0, begin_route_discontinuity=True),
           {"type": "unmatched", "edge_index": 4294967295}, _mp(1, 0.9), _mp(1, 0.2), _mp(1, 1.0)]
    obs = edge_speeds(_pts([0, 25, 30, 40, 50, 60, 61]), {"edges": EDGES, "matched_points": mps})
    # 0->1 gives 250 m on edge 11 (half of it: kept); 4->5 goes backwards; 5->6 is 2880 km/h
    assert [(o.edge, round(o.kph, 6)) for o in obs] == [(11, 36.0)]


def test_mismatched_answer_gives_nothing():
    assert edge_speeds(_pts([0, 10]), {"edges": EDGES, "matched_points": [_mp(0, 0)]}) == []
    assert edge_speeds(_pts([0, 10]), {}) == []


def test_point_validation():
    good = [{"lat": -20.2, "lon": 57.5, "t": 1}, {"lat": -20.21, "lon": 57.5, "t": 7}]
    assert valid_points(good)
    assert valid_points(good[:1]) is None
    assert valid_points([dict(good[0], lat="x"), good[1]]) is None
    assert valid_points([good[1], good[0]]) is None                         # time goes backwards
    assert valid_points([good[0], dict(good[1], lat=48.85, lon=2.35)]) is None  # outside coverage


# --- aggregation, with a stand-in matcher ----------------------------------------

class Clock:
    def __init__(self, t):
        self.t = t

    def __call__(self):
        return self.t


def _speeds_matching(per_trace: list[list[tuple[int, float]]], clock):
    answers = iter(per_trace)

    class Fake(LiveSpeeds):
        def match(self, points):
            return [Observation(e, kph, points[-1]["t"]) for e, kph in next(answers)]

    return Fake(matcher=lambda req: {}, clock=clock)


def _trace(t_end):
    return {"points": [{"lat": -20.2, "lon": 57.5, "t": t_end - 60}, {"lat": -20.21, "lon": 57.5, "t": t_end}]}


def test_median_needs_three_traces_within_15_minutes():
    clock = Clock(10_000)
    ls = _speeds_matching([[(1, 30), (2, 50)], [(1, 20), (2, 40)], [(1, 90)], [(2, 10)]], clock)
    assert ls.ingest([_trace(9_200), _trace(9_500)])["accepted"] == 2
    assert ls.medians() == {}
    ls.ingest([_trace(9_900)])
    assert ls.medians() == {1: 30}               # edge 2 has only 2 traces so far
    ls.ingest([_trace(9_950)])
    assert ls.medians() == {1: 30, 2: 40}
    clock.t = 9_200 + 15 * 60 + 1                 # first trace leaves the window
    assert ls.medians() == {}                     # both edges are down to 2 traces


def test_window_drops_old_observations():
    clock = Clock(10_000)
    ls = _speeds_matching([[(1, 30)], [(1, 20)], [(1, 90)]], clock)
    ls.ingest([_trace(9_200), _trace(9_500), _trace(9_600)])
    assert ls.medians() == {1: 30}
    clock.t = 9_600 + 15 * 60 + 1
    assert ls.medians() == {}


def test_same_trip_counts_once():
    clock = Clock(10_000)
    ls = _speeds_matching([[(1, 30)], [(1, 34)], [(1, 20)], [(1, 90)]], clock)
    ls.ingest([dict(_trace(9_800), trip="a"), dict(_trace(9_900), trip="a"), _trace(9_950)])
    assert ls.medians() == {}                     # trip "a" + one piece = 2 traces
    ls.ingest([_trace(9_990)])
    assert ls.medians() == {1: 32}                # median of mean(30, 34), 20, 90


def test_bad_traces_not_accepted():
    ls = LiveSpeeds(matcher=lambda req: {})
    assert ls.ingest([{"points": []}, {"nope": 1}, "x"])["accepted"] == 0


def test_matcher_errors_drop_the_trace():
    def boom(req):
        raise RuntimeError("no match")

    ls = LiveSpeeds(matcher=boom, clock=Clock(10_000))
    assert ls.ingest([_trace(9_999)]) == {"accepted": 1, "matched": 0, "observations": 0}


# --- end to end on the test network ------------------------------------------------

M1_PATH = ["W", "M1", "M2", "M3", "E"]


def _pieces(trace, seconds=120):
    """Cut a trip into pieces of at most `seconds`, as the backend does."""
    out, cur = [], []
    for p in trace:
        if cur and p["t"] - cur[0]["t"] > seconds:
            out.append(cur)
            cur = [cur[-1]]
        cur.append(p)
    if len(cur) > 1:
        out.append(cur)
    return [{"points": c} for c in out]


@pytest.mark.graph
def test_slow_drivers_on_m1_reroute_traffic(service, points, live_traffic):
    t0 = 1_767_052_800
    trips = [drive(points, M1_PATH, 30, t0 + i * 20) for i in range(3)]
    now = max(t["t"] for trip in trips for t in trip)
    ls = LiveSpeeds(service, clock=Clock(now))
    for i, trip in enumerate(trips):
        stats = ls.ingest([dict(piece, trip=f"tok{i}") for piece in _pieces(trip)])
        assert stats["accepted"] > 1 and stats["matched"] >= stats["accepted"] - 1
    medians = ls.medians()
    assert len(medians) == 2                       # the two directed M1 edges, W to E
    assert all(v == pytest.approx(30, abs=1.5) for v in medians.values()), medians

    result = ls.flush(live_traffic)
    assert result["written"] == 2 and result["edges"] == 2
    route = service.route({"locations": [loc(points, "A"), loc(points, "E_END")], "costing": "auto",
                           "date_time": {"type": 0}})
    assert "M1" not in edge_names(service, route)

    # East to West has no live speed: those edges keep their normal speed
    back = service.route({"locations": [loc(points, "E"), loc(points, "W")], "costing": "auto",
                          "date_time": {"type": 0}})
    assert "M1" in edge_names(service, back)


@pytest.mark.graph
def test_two_drivers_are_not_enough(service, points, live_traffic):
    t0 = 1_767_052_800
    trips = [drive(points, M1_PATH, 30, t0 + i * 20) for i in range(2)]
    ls = LiveSpeeds(service, clock=Clock(max(p["t"] for trip in trips for p in trip)))
    for i, trip in enumerate(trips):
        ls.ingest([dict(piece, trip=f"tok{i}") for piece in _pieces(trip)])
    assert ls.medians() == {}
    assert ls.flush(live_traffic)["written"] == 0


@pytest.mark.graph
def test_pieces_without_trip_token_count_separately(service, points):
    trip = drive(points, M1_PATH, 30, 1_767_052_800)
    ls = LiveSpeeds(service, clock=Clock(trip[-1]["t"]))
    ls.ingest(_pieces(trip))
    # one driver, 2-minute pieces: each 4 km M1 edge is seen by several pieces
    assert len(ls.medians()) == 2


@pytest.mark.graph
def test_speeds_expire_and_flush_clears(service, points, live_traffic):
    t0 = 1_767_052_800
    trips = [drive(points, M1_PATH, 30, t0 + i * 20) for i in range(3)]
    clock = Clock(max(p["t"] for trip in trips for p in trip))
    ls = LiveSpeeds(service, clock=clock)
    for trip in trips:
        ls.ingest(_pieces(trip))
    assert ls.flush(live_traffic)["written"] == 2
    clock.t += 20 * 60
    assert ls.flush(live_traffic) == {"written": 0, "cleared": 2, "unknown": 0, "edges": 0}
    assert live_traffic.live_speeds() == {}
