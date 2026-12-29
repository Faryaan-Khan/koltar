"""The gateway's live speed sink: queued traces end up as live speeds Valhalla routes with."""
from __future__ import annotations

import time

import pytest

from conftest import drive, edge_names, loc
from mu_routing.sink import TrafficSink, factory
from mu_routing.speeds import LiveSpeeds
from test_speeds import M1_PATH, Clock, _pieces


class _Point:
    def __init__(self, p):
        self.lat, self.lon, self.t = p["lat"], p["lon"], int(p["t"])


class _Trace:
    """Same shape as the gateway's checked trace."""

    def __init__(self, piece, trip):
        self.points = tuple(_Point(p) for p in piece["points"])
        self.island = "mu"
        self.trip = trip




def test_full_queue_raises_the_given_error():
    class Full(RuntimeError):
        pass

    class Stuck:
        def ingest(self, batch):
            time.sleep(10)

    sink = TrafficSink("http://127.0.0.1:9", "/nonexistent.tar", busy_error=Full, live=Stuck())
    with pytest.raises(Full):
        for _ in range(500):
            sink.submit([])
    sink._stop.set()


def test_factory_reads_environment(monkeypatch, tmp_path):
    monkeypatch.setenv("TRAFFIC_TAR", str(tmp_path / "traffic.tar"))
    monkeypatch.setenv("TRAFFIC_FLUSH_S", "42")
    sink = factory(valhalla_url="http://127.0.0.1:9")
    try:
        assert sink._traffic_tar.endswith("traffic.tar") and sink._flush_s == 42
        assert sink.traffic_age_s() is None
    finally:
        sink.close()


@pytest.mark.graph
def test_sink_moves_route_off_slow_m1(service, graph, points, live_traffic):
    t0 = 1_767_052_800
    trips = [drive(points, M1_PATH, 30, t0 + i * 20) for i in range(3)]
    now = max(p["t"] for trip in trips for p in trip)
    sink = TrafficSink(service.base_url, str(graph / "traffic.tar"), flush_s=3600,
                       live=LiveSpeeds(service, clock=Clock(now)))
    try:
        for i, trip in enumerate(trips):
            sink.submit([_Trace(piece, f"trip{i}") for piece in _pieces(trip)])
        deadline = time.monotonic() + 30
        while not sink._queue.empty() and time.monotonic() < deadline:
            time.sleep(0.05)
        time.sleep(0.5)
        result = sink.flush_now()
        assert result["edges"] == 2
        assert sink.traffic_age_s() is not None
        route = service.route({"locations": [loc(points, "A"), loc(points, "E_END")],
                               "costing": "auto", "date_time": {"type": 0}})
        assert "M1" not in edge_names(service, route)
    finally:
        sink.close()
