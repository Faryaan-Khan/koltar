"""The traffic job: probes from the backend -> traffic.tar -> segment speeds back to the backend."""
from __future__ import annotations

import json
import tarfile
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest

from conftest import drive, edge_names, loc
from mu_routing.graphid import GraphId
from mu_routing.speeds import LiveSpeeds, edge_point, edge_infos
from mu_routing.traffic import HEADER, TrafficFile, tile_value_from_name
from mu_routing.traffic_job import Backend, BackendError, TrafficJob, from_env
from test_speeds import M1_PATH, Clock

TOKEN = "test-internal-token"
T0 = 1_767_052_800


# --- helpers ------------------------------------------------------------------

def encode_polyline(points, precision=6):
    """(lat, lon) points to an encoded polyline, as Valhalla writes it."""
    factor, out, prev = 10 ** precision, [], (0, 0)
    for lat, lon in points:
        cur = (round(lat * factor), round(lon * factor))
        for value in (cur[0] - prev[0], cur[1] - prev[1]):
            value = ~(value << 1) if value < 0 else value << 1
            while value >= 0x20:
                out.append(chr((0x20 | (value & 0x1F)) + 63))
                value >>= 5
            out.append(chr(value + 63))
        prev = cur
    return "".join(out)


def make_tar(path: Path, count: int = 4) -> list[int]:
    """A traffic.tar with one level-2 tile of `count` edges; returns the edge ids."""
    name = "2/000/000/001.gph"
    data = HEADER.pack(tile_value_from_name(name), 0, count, 3, 0, 0) + b"\0" * (8 * count)
    src = path.parent / "tile.bin"
    src.write_bytes(data)
    with tarfile.open(path, "w", format=tarfile.USTAR_FORMAT) as tar:
        index = path.parent / "index.bin"
        index.write_bytes(b"\0" * 8)
        tar.add(index, arcname="index.bin")
        tar.add(src, arcname=name)
    return [GraphId(2, 1, i).value for i in range(count)]


EDGE_A, EDGE_B = GraphId(2, 1, 0).value, GraphId(2, 1, 1).value
SHAPE = [(-20.20, 57.50), (-20.20, 57.5048), (-20.1955, 57.5048)]  # east 500 m, then north 500 m


def fake_matcher(request):
    """trace_attributes for any 3-point trace: 500 m east on way 501 (forward), then
    500 m north on way 502 against its node order."""
    return {
        "edges": [
            {"id": EDGE_A, "way_id": 501, "speed": 60, "forward": True, "length": 0.5,
             "begin_shape_index": 0, "end_shape_index": 1},
            {"id": EDGE_B, "way_id": 502, "speed": 50, "forward": False, "length": 0.5,
             "begin_shape_index": 1, "end_shape_index": 2},
        ],
        "matched_points": [
            {"type": "matched", "edge_index": 0, "distance_along_edge": 0.0},
            {"type": "matched", "edge_index": 1, "distance_along_edge": 0.0},
            {"type": "matched", "edge_index": 1, "distance_along_edge": 1.0},
        ],
        "shape": encode_polyline(SHAPE),
    }


def batch(trip, t_end, seconds=100):
    return {"trip": trip, "points": [
        {"lat": -20.20, "lng": 57.50, "t": t_end - seconds, "speedKph": None},
        {"lat": -20.20, "lng": 57.5048, "t": t_end - seconds / 2},
        {"lat": -20.1955, "lng": 57.5048, "t": t_end},
    ]}


class MemoryBackend:
    def __init__(self, pages):
        self.pages = list(pages)
        self.posts: list[tuple[str, list]] = []
        self.post_error: Exception | None = None

    def take_probes(self, limit):
        if not self.pages:
            return []
        page = self.pages.pop(0)
        if isinstance(page, Exception):
            raise page
        return page

    def post_segment_speeds(self, at, speeds):
        if self.post_error:
            raise self.post_error
        self.posts.append((at, speeds))
        return {"ok": True, "stored": len(speeds), "skipped": {}, "rescored": 0}


@pytest.fixture
def tar(tmp_path):
    path = tmp_path / "traffic.tar"
    make_tar(path)
    return path


def job_for(backend, tar, now=T0 + 600, matcher=fake_matcher):
    clock = Clock(now)
    return TrafficJob(backend, LiveSpeeds(matcher, clock=clock), tar, clock=clock)


# --- edge details from trace_attributes ------------------------------------------

def test_edge_infos_direction_free_flow_and_point():
    infos = edge_infos(fake_matcher({}))
    a, b = infos[EDGE_A], infos[EDGE_B]
    assert (a.way_id, a.dir, a.free_flow_kph) == (501, "fwd", 60)
    assert (b.way_id, b.dir, b.free_flow_kph) == (502, "bwd", 50)
    assert a.at[:2] == pytest.approx((-20.20, 57.5024), abs=1e-5) and a.at[2] == pytest.approx(90, abs=0.5)
    assert b.at[:2] == pytest.approx((-20.19775, 57.5048), abs=1e-5) and b.at[2] == pytest.approx(0, abs=0.5)


def test_edge_infos_skips_edges_without_way_or_speed():
    answer = {"edges": [{"id": 1, "speed": 50, "forward": True}, {"id": 2, "way_id": 7, "forward": True}]}
    assert edge_infos(answer) == {}


def test_edge_point_needs_two_shape_points():
    assert edge_point([(-20.2, 57.5)], 0, 0) is None
    assert edge_point(SHAPE, 0, 1)[2] == pytest.approx(90, abs=0.5)


# --- one cycle with a stand-in backend and matcher --------------------------------

def test_three_trips_are_loaded_and_posted(tar):
    backend = MemoryBackend([[batch("t1", T0 + 300), batch("t2", T0 + 400), batch("t3", T0 + 500)]])
    job = job_for(backend, tar)
    status = job.run_once()
    assert status["batches"] == 3 and status["matched_batches"] == 3
    assert status["edges"] == 2 and status["written"] == 2
    assert status["pull_ok"] and status["load_ok"] and status["post_ok"]
    assert status["last_load_at"] == "2025-12-30T04:10:00+04:00"

    with TrafficFile(tar) as tf:
        assert tf.live_speeds() == {EDGE_A: 36.0, EDGE_B: 36.0}

    [(at, speeds)] = backend.posts
    assert at == "2025-12-30T04:10:00+04:00"
    assert [(s["wayId"], s["dir"], s["kph"], s["freeFlowKph"], s["samples"], s["distinctTrips"]) for s in speeds] == [
        (501, "fwd", 36.0, 60.0, 3, 3), (502, "bwd", 36.0, 50.0, 3, 3)]
    assert speeds[0]["at"]["bearing"] == pytest.approx(90, abs=0.5)
    assert set(speeds[0]["at"]) == {"lat", "lng", "bearing"}
    assert json.loads(job.status_path.read_text()) == status == job.status()


def test_two_trips_are_never_posted(tar):
    backend = MemoryBackend([[batch("t1", T0 + 300), batch("t2", T0 + 400)]])
    status = job_for(backend, tar).run_once()
    assert backend.posts == [] and status["post_ok"] is None and status["edges"] == 0


def test_pieces_of_one_trip_count_once(tar):
    backend = MemoryBackend([[batch("t1", T0 + 300), batch("t1", T0 + 400), batch("t2", T0 + 500)]])
    job_for(backend, tar).run_once()
    assert backend.posts == []


def test_full_pages_are_taken_again(tar, monkeypatch):
    monkeypatch.setattr("mu_routing.traffic_job.PAGE_LIMIT", 2)
    backend = MemoryBackend([[batch("t1", T0 + 300), batch("t2", T0 + 400)], [batch("t3", T0 + 500)], [batch("t4", T0 + 500)]])
    status = job_for(backend, tar).run_once()
    assert status["batches"] == 3 and len(backend.pages) == 1


def test_bad_batches_do_not_stop_the_cycle(tar):
    calls = {"n": 0}

    def flaky(request):
        calls["n"] += 1
        if calls["n"] == 2:
            raise RuntimeError("valhalla hiccup")
        return fake_matcher(request)

    pages = [["junk", {"trip": "x", "points": "nope"}, {"trip": "y", "points": [{"lat": 1}]},
              batch("t1", T0 + 300), batch("t2", T0 + 350), batch("t3", T0 + 400), batch("t4", T0 + 500)]]
    backend = MemoryBackend(pages)
    status = job_for(backend, tar, matcher=flaky).run_once()
    assert status["batches"] == 7 and status["matched_batches"] == 3
    assert [s["distinctTrips"] for s in backend.posts[0][1]] == [3, 3]


def test_batch_that_raises_is_counted_and_skipped(tar, monkeypatch):
    backend = MemoryBackend([[batch("t1", T0 + 300), batch("t2", T0 + 400), batch("t3", T0 + 500)]])
    job = job_for(backend, tar)
    real = job.live.ingest

    def ingest(traces):
        if traces[0]["trip"] == "t2":
            raise ValueError("broken batch")
        return real(traces)

    monkeypatch.setattr(job.live, "ingest", ingest)
    status = job.run_once()
    assert status["failed_batches"] == 1 and status["batches"] == 2 and status["load_ok"]


def test_backend_errors_are_retried_next_cycle(tar):
    backend = MemoryBackend([BackendError("GET /v1/internal/probes: HTTP 500 internal_error"),
                             [batch("t1", T0 + 300), batch("t2", T0 + 400), batch("t3", T0 + 500)]])
    job = job_for(backend, tar)
    first = job.run_once()
    assert not first["pull_ok"] and first["load_ok"] and first["errors"]
    assert first["last_load_at"] is not None          # traffic.tar is still refreshed

    backend.post_error = BackendError("POST /v1/internal/segment-speeds: timed out")
    second = job.run_once()
    assert second["pull_ok"] and second["post_ok"] is False and second["posted"] == 0
    assert second["edges"] == 2

    backend.post_error = None
    third = job.run_once()                             # nothing new pulled: same speeds posted again
    assert third["post_ok"] and len(backend.posts) == 1 and len(backend.posts[0][1]) == 2


def test_missing_traffic_file_is_reported(tmp_path):
    backend = MemoryBackend([[batch("t1", T0 + 300), batch("t2", T0 + 400), batch("t3", T0 + 500)]])
    status = job_for(backend, tmp_path / "missing.tar").run_once()
    assert status["load_ok"] is False and status["last_load_at"] is None
    assert status["post_ok"] is True                   # the backend still gets the speeds


def test_background_thread_runs_and_stops(tar):
    backend = MemoryBackend([])
    job = job_for(backend, tar)
    job.interval_s = 3600
    job.start()
    deadline = time.monotonic() + 5
    while job.status()["last_run_at"] is None and time.monotonic() < deadline:
        time.sleep(0.02)
    job.close()
    assert job.status()["last_run_at"] is not None


def test_from_env_needs_url_and_token(tmp_path):
    with pytest.raises(ValueError):
        from_env({"API_URL": "http://127.0.0.1:9"})
    job = from_env({"API_URL": "http://127.0.0.1:9/", "INTERNAL_TOKEN": TOKEN,
                    "TRAFFIC_TAR": str(tmp_path / "t.tar"), "TRAFFIC_INTERVAL_S": "60"})
    assert job.backend.base_url == "http://127.0.0.1:9" and job.interval_s == 60
    assert job.status_path == tmp_path / "t.status.json"


# --- the HTTP client against a stand-in backend -------------------------------------

class FakeApi:
    """The backend's two internal routes, on 127.0.0.1."""

    def __init__(self, batches=(), delay_s=0.0):
        self.batches = list(batches)
        self.delay_s = delay_s
        self.requests: list[tuple[str, str, dict, dict | None, str | None]] = []
        outer = self

        class H(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _answer(self, status, payload):
                data = payload if isinstance(payload, bytes) else json.dumps(payload).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def _serve(self):
                parts = urllib.parse.urlsplit(self.path)
                length = int(self.headers.get("Content-Length") or 0)
                body = json.loads(self.rfile.read(length)) if length else None
                outer.requests.append((self.command, parts.path, dict(urllib.parse.parse_qsl(parts.query)),
                                       body, self.headers.get("Authorization")))
                time.sleep(outer.delay_s)
                if self.headers.get("Authorization") != f"Bearer {TOKEN}":
                    return self._answer(401, {"ok": False, "error": "unauthenticated", "message": "no"})
                if self.command == "GET" and parts.path == "/v1/internal/probes":
                    limit = int(dict(urllib.parse.parse_qsl(parts.query)).get("limit", 500))
                    taken, outer.batches = outer.batches[:limit], outer.batches[limit:]
                    return self._answer(200, {"batches": taken})
                if self.command == "POST" and parts.path == "/v1/internal/segment-speeds":
                    speeds = body["speeds"]
                    kept = [s for s in speeds if s["distinctTrips"] >= 3]
                    return self._answer(200, {"ok": True, "stored": len(kept),
                                              "skipped": {"invalid": 0, "k_anonymity": len(speeds) - len(kept)},
                                              "rescored": 0})
                return self._answer(404, {"ok": False, "error": "not_found", "message": "no"})

            do_GET = _serve
            do_POST = _serve

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), H)
        self.server.daemon_threads = True
        self.thread = threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)

    @property
    def url(self):
        return f"http://127.0.0.1:{self.server.server_address[1]}"

    def posts(self):
        return [r[3] for r in self.requests if r[0] == "POST"]

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, *exc):
        self.server.shutdown()
        self.server.server_close()


def test_client_sends_token_limit_and_body():
    with FakeApi([batch("t1", T0)]) as api:
        client = Backend(api.url + "/", TOKEN)
        assert client.take_probes(500) == [batch("t1", T0)]
        answer = client.post_segment_speeds("2025-12-30T08:00:00+04:00", [
            {"wayId": 1, "dir": "fwd", "kph": 10, "freeFlowKph": 60, "samples": 3, "distinctTrips": 3}])
        assert answer["stored"] == 1
    (m1, p1, q1, _, auth1), (m2, p2, _, body, _) = api.requests
    assert (m1, p1, q1, auth1) == ("GET", "/v1/internal/probes", {"limit": "500"}, f"Bearer {TOKEN}")
    assert (m2, p2, body["at"]) == ("POST", "/v1/internal/segment-speeds", "2025-12-30T08:00:00+04:00")


def test_client_errors_name_the_route_not_the_token():
    with FakeApi() as api:
        with pytest.raises(BackendError) as err:
            Backend(api.url, "wrong").take_probes()
    assert "401 unauthenticated" in str(err.value) and "wrong" not in str(err.value)
    with pytest.raises(BackendError):
        Backend("http://127.0.0.1:9", TOKEN, timeout_s=1).take_probes()


def test_client_timeout_is_an_error():
    with FakeApi(delay_s=1.0) as api:
        with pytest.raises(BackendError):
            Backend(api.url, TOKEN, timeout_s=0.2).take_probes()


# --- end to end on the test network ------------------------------------------------

def _batch_for(trip, points):
    return {"trip": trip, "points": [{"lat": p["lat"], "lng": p["lon"], "t": int(p["t"])} for p in points]}


@pytest.mark.graph
def test_job_moves_route_off_slow_m1_and_posts_way_and_dir(service, graph, points, live_traffic):
    east = [drive(points, M1_PATH, 30, T0 + i * 20, every_s=9) for i in range(3)]
    west = [drive(points, list(reversed(M1_PATH)), 45, T0 + i * 20, every_s=9) for i in range(3)]
    assert all(len(trip) <= 120 for trip in east + west)  # one backend batch each
    now = max(p["t"] for trip in east + west for p in trip)
    batches = [_batch_for(f"e{i}", trip) for i, trip in enumerate(east)]
    batches += [_batch_for(f"w{i}", trip) for i, trip in enumerate(west)]
    with FakeApi(batches) as api:
        clock = Clock(now)
        job = TrafficJob(Backend(api.url, TOKEN), LiveSpeeds(service, clock=clock), graph / "traffic.tar", clock=clock,
                         status_path=graph / "job-status.json")
        status = job.run_once()
        [posted] = api.posts()

    assert status["batches"] == 6 and status["matched_batches"] == 6
    assert status["edges"] == 4 and status["post_ok"] and status["stored"] == 4

    route = service.route({"locations": [loc(points, "A"), loc(points, "E_END")], "costing": "auto",
                           "date_time": {"type": 0}})
    assert "M1" not in edge_names(service, route)

    # The test network maps M1 as two ways, W-M1-M2 (104) and M2-M3-E (105), drawn west to east.
    got = {(s["wayId"], s["dir"]): s for s in posted["speeds"]}
    assert set(got) == {(104, "fwd"), (105, "fwd"), (104, "bwd"), (105, "bwd")}
    for (way, direction), s in got.items():
        assert s["kph"] == pytest.approx(30 if direction == "fwd" else 45, abs=2), s
        assert s["freeFlowKph"] == 110                    # edge.speed is the free-flow speed, not the live one
        assert s["distinctTrips"] == 3 and s["samples"] == 3
        assert s["at"]["lat"] == pytest.approx(-20.25, abs=1e-4)
        assert s["at"]["bearing"] == pytest.approx(90 if direction == "fwd" else 270, abs=1)
    west_end = points["W"][1]
    assert got[(104, "fwd")]["at"]["lng"] < got[(105, "fwd")]["at"]["lng"]
    assert west_end < got[(104, "bwd")]["at"]["lng"] < got[(105, "bwd")]["at"]["lng"]
