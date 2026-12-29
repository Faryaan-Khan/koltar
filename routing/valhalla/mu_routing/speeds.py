"""Live speeds from anonymous driver traces.

Flow (contracts.md, section 5; run every 5 minutes by `traffic_job`):

1. `LiveSpeeds.ingest()` takes a batch of cleaned traces, map-matches each one
   with Valhalla's `trace_attributes`, and turns it into one speed observation
   per directed edge the driver covered.
2. `LiveSpeeds.medians()` gives the median speed per edge over the last
   15 minutes, for edges seen in at least 3 distinct trips.
3. `LiveSpeeds.flush()` writes those medians into traffic.tar. Edges that drop
   below 3 trips go back to their normal speed.
4. `LiveSpeeds.segment_speeds()` gives the same medians per OSM way and
   direction, in the shape the backend's `POST /v1/internal/segment-speeds` takes.

A trace may carry a `trip` value: an opaque id that the backend gives each
batch. Pieces with the same id count as one trip (their speeds on an edge are
averaged first), so one driver on a long road cannot make up the 3 trips alone.
Without it, each piece counts as one trip. Ids are only held in memory for the
15-minute window.

Nothing here knows who drove: a trace is a list of points and times, and only
per-edge speeds are kept.
"""
from __future__ import annotations

import math
import statistics
import threading
import time
from collections import defaultdict, deque
from dataclasses import dataclass
from typing import Any, Callable, Iterable, Mapping

from .client import decode_polyline
from .islands import island_for
from .traffic import TrafficFile

WINDOW_S = 15 * 60
MIN_TRACES = 3
MAX_PLAUSIBLE_KPH = 180.0
UNMATCHED = 4294967295

TRACE_FILTERS = {
    "attributes": [
        "edge.id",
        "edge.way_id",
        "edge.speed",
        "edge.forward",
        "edge.length",
        "edge.begin_shape_index",
        "edge.end_shape_index",
        "shape",
        "matched.type",
        "matched.edge_index",
        "matched.distance_along_edge",
        "matched.begin_route_discontinuity",
        "matched.end_route_discontinuity",
    ],
    "action": "include",
}


@dataclass(frozen=True)
class Observation:
    edge: int
    kph: float
    t: float
    source: str = ""


@dataclass(frozen=True)
class EdgeInfo:
    """What the backend needs to know about one directed edge.

    `forward` is Valhalla's `edge.forward`: true when the edge runs the same way
    as the OSM way's node order, which is the backend's `fwd`.
    """

    way_id: int
    forward: bool
    free_flow_kph: float
    at: tuple[float, float, float] | None = None  # lat, lng, bearing

    @property
    def dir(self) -> str:
        return "fwd" if self.forward else "bwd"


def _bearing(a: tuple[float, float], b: tuple[float, float]) -> float:
    """Initial bearing from a to b, degrees in [0, 360). Points are (lat, lon)."""
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    y = math.sin(lo2 - lo1) * math.cos(la2)
    x = math.cos(la1) * math.sin(la2) - math.sin(la1) * math.cos(la2) * math.cos(lo2 - lo1)
    return math.degrees(math.atan2(y, x)) % 360.0


def edge_point(shape: list[tuple[float, float]], begin: int, end: int) -> tuple[float, float, float] | None:
    """Middle of the matched part of an edge, with the direction of travel there."""
    part = shape[begin:end + 1]
    if len(part) < 2:
        return None
    m_lat = 110_574.0

    def dist(p, q):
        m_lon = 111_320.0 * math.cos(math.radians((p[0] + q[0]) / 2))
        return math.hypot((q[0] - p[0]) * m_lat, (q[1] - p[1]) * m_lon)

    steps = [dist(p, q) for p, q in zip(part, part[1:])]
    half = sum(steps) / 2
    for (p, q), d in zip(zip(part, part[1:]), steps):
        if d > 0 and half <= d:
            f = half / d
            lat, lon = p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f
            return round(lat, 6), round(lon, 6), round(_bearing(p, q), 1) % 360.0
        half -= d
    return None


def edge_infos(matched: dict) -> dict[int, EdgeInfo]:
    """Way id, direction, free-flow speed and a point for each edge of a trace_attributes answer."""
    shape = decode_polyline(matched["shape"]) if isinstance(matched.get("shape"), str) else []
    out = {}
    for e in matched.get("edges") or []:
        try:
            edge, way_id, speed = int(e["id"]), int(e["way_id"]), float(e["speed"])
            forward = bool(e["forward"])
        except (KeyError, TypeError, ValueError):
            continue
        at = None
        if isinstance(e.get("begin_shape_index"), int) and isinstance(e.get("end_shape_index"), int):
            at = edge_point(shape, e["begin_shape_index"], e["end_shape_index"])
        out[edge] = EdgeInfo(way_id, forward, speed, at)
    return out


def _matcher_call(matcher: Any) -> Callable[[dict], dict]:
    if callable(matcher):
        return matcher
    return matcher.trace_attributes


def valid_points(points: Any) -> list[dict] | None:
    """Points of one trace if they are usable, else None."""
    if not isinstance(points, list) or len(points) < 2:
        return None
    out = []
    for p in points:
        if not isinstance(p, Mapping):
            return None
        try:
            lon = p["lng"] if "lng" in p else p["lon"]  # the backend says lng
            lat, lon, t = float(p["lat"]), float(lon), float(p["t"])
        except (KeyError, TypeError, ValueError):
            return None
        if island_for(lat, lon) is None:
            return None
        out.append({"lat": lat, "lon": lon, "t": t})
    times = [p["t"] for p in out]
    if any(b < a for a, b in zip(times, times[1:])) or times[-1] - times[0] <= 0:
        return None
    return out


def edge_speeds(points: list[dict], matched: dict) -> list[Observation]:
    """Turn one trace and its trace_attributes answer into per-edge speeds.

    Each point's position along the matched path is the length of the edges
    before its edge plus its share of its own edge. Between two consecutive
    points the driver covered that distance in that time; the distance and
    time are shared out over the edges in between. An edge gets a speed when
    at least half of it (or 50 m) was covered. Time spent standing still
    counts towards the edge the driver stood on.
    """
    edges = matched.get("edges") or []
    mpts = matched.get("matched_points") or []
    if not edges or len(mpts) != len(points):
        return []
    # trace_attributes reports only the driven part of the first and last edge:
    # `length` is that part, and source/target_percent_along say where it starts
    # and ends on the edge. Scale back to the whole edge for positions and coverage.
    lengths = [float(e.get("length", 0.0)) * 1000.0 for e in edges]  # km -> m
    begins = [float(e.get("source_percent_along", 0.0)) for e in edges]
    ends = [float(e.get("target_percent_along", 1.0)) for e in edges]
    full = [
        length / (end - begin) if end - begin > 1e-6 else length
        for length, begin, end in zip(lengths, begins, ends)
    ]
    starts = [0.0]
    for length in lengths[:-1]:
        starts.append(starts[-1] + length)

    def position(mp: dict) -> float | None:
        idx = mp.get("edge_index")
        if mp.get("type") == "unmatched" or idx is None or idx == UNMATCHED or idx >= len(edges):
            return None
        along = (float(mp.get("distance_along_edge", 0.0)) - begins[idx]) * full[idx]
        return starts[idx] + max(0.0, min(lengths[idx], along))

    dist = defaultdict(float)
    secs = defaultdict(float)
    last_t: dict[int, float] = {}
    for i in range(len(points) - 1):
        a, b = mpts[i], mpts[i + 1]
        if a.get("end_route_discontinuity") or b.get("begin_route_discontinuity"):
            continue
        pa, pb = position(a), position(b)
        if pa is None or pb is None:
            continue
        dt = points[i + 1]["t"] - points[i]["t"]
        dpos = pb - pa
        if dt <= 0 or dpos < 0:
            continue
        if dpos / dt * 3.6 > MAX_PLAUSIBLE_KPH:
            continue
        if dpos == 0:
            secs[a["edge_index"]] += dt
            last_t[a["edge_index"]] = points[i + 1]["t"]
            continue
        for k in range(a["edge_index"], b["edge_index"] + 1):
            lo, hi = max(pa, starts[k]), min(pb, starts[k] + lengths[k])
            if hi <= lo:
                continue
            dist[k] += hi - lo
            secs[k] += dt * (hi - lo) / dpos
            last_t[k] = points[i + 1]["t"]

    out = []
    for k, d in dist.items():
        if secs[k] <= 0 or full[k] <= 0:
            continue
        if d < min(0.5 * full[k], 50.0):
            continue
        kph = d / secs[k] * 3.6
        out.append(Observation(int(edges[k]["id"]), kph, last_t[k]))
    return out


class LiveSpeeds:
    """Keeps per-edge observations and writes medians into traffic.tar."""

    def __init__(
        self,
        matcher: Any,
        costing: str = "auto",
        window_s: int = WINDOW_S,
        min_traces: int = MIN_TRACES,
        clock: Callable[[], float] = time.time,
    ):
        self._match = _matcher_call(matcher)
        self.costing = costing
        self.window_s = window_s
        self.min_traces = min_traces
        self.clock = clock
        self._obs: deque[Observation] = deque()
        self._info: dict[int, EdgeInfo] = {}
        self._lock = threading.Lock()
        self._pieces = 0

    def match(self, points: list[dict]) -> list[Observation]:
        request = {
            "shape": [{"lat": p["lat"], "lon": p["lon"]} for p in points],
            "costing": self.costing,
            "shape_match": "map_snap",
            "filters": TRACE_FILTERS,
        }
        try:
            matched = self._match(request)
        except Exception:  # an unmatched trace is dropped, not an error for the batch
            return []
        obs = edge_speeds(points, matched)
        if obs:
            infos = edge_infos(matched)
            with self._lock:
                for o in obs:
                    if o.edge in infos:
                        self._info[o.edge] = infos[o.edge]
        return obs

    def ingest(self, traces: Iterable[Any]) -> dict[str, int]:
        """Map-match a batch ({"points": [...]} items). Returns counts."""
        accepted = matched = observations = 0
        now = self.clock()
        new: list[Observation] = []
        for trace in traces:
            points = valid_points(trace.get("points") if isinstance(trace, Mapping) else None)
            if points is None:
                continue
            accepted += 1
            obs = self.match(points)
            if obs:
                matched += 1
            source = self._source(trace)
            for o in obs:
                new.append(Observation(o.edge, o.kph, min(o.t, now), source))
        with self._lock:
            self._obs.extend(new)
            observations = len(new)
            self._expire(now)
        return {"accepted": accepted, "matched": matched, "observations": observations}

    def _source(self, trace: Mapping) -> str:
        trip = trace.get("trip")
        if isinstance(trip, str) and 0 < len(trip) <= 128:
            return "trip:" + trip
        self._pieces += 1
        return f"piece:{self._pieces}"

    def _expire(self, now: float) -> None:
        cutoff = now - self.window_s
        self._obs = deque(o for o in self._obs if o.t >= cutoff)
        seen = {o.edge for o in self._obs}
        self._info = {e: i for e, i in self._info.items() if e in seen}

    def _by_trip(self, now: float) -> dict[int, dict[str, list[float]]]:
        """Speeds per edge and trip over the window, for edges with enough trips."""
        cutoff = now - self.window_s
        per_edge: dict[int, dict[str, list[float]]] = defaultdict(lambda: defaultdict(list))
        with self._lock:
            for o in self._obs:
                if cutoff <= o.t <= now:
                    per_edge[o.edge][o.source].append(o.kph)
        return {e: s for e, s in per_edge.items() if len(s) >= self.min_traces}

    @staticmethod
    def _median(by_source: dict[str, list[float]]) -> float:
        return statistics.median(statistics.fmean(v) for v in by_source.values())

    def medians(self, now: float | None = None) -> dict[int, float]:
        """Median km/h per edge over the window, for edges with enough trips."""
        now = self.clock() if now is None else now
        return {edge: self._median(s) for edge, s in self._by_trip(now).items()}

    def segment_speeds(self, now: float | None = None) -> list[dict]:
        """The medians per OSM way and direction, as `POST /v1/internal/segment-speeds` items.

        Only edges seen in at least `min_traces` distinct trips are listed, and only
        those whose way id and free-flow speed are known.
        """
        now = self.clock() if now is None else now
        groups = self._by_trip(now)
        with self._lock:
            infos = {e: self._info.get(e) for e in groups}
        out = []
        for edge, by_source in sorted(groups.items()):
            info = infos[edge]
            if info is None or info.way_id < 1 or info.free_flow_kph <= 0:
                continue
            item = {
                "wayId": info.way_id,
                "dir": info.dir,
                "kph": round(min(self._median(by_source), MAX_PLAUSIBLE_KPH), 1),
                "freeFlowKph": round(min(info.free_flow_kph, MAX_PLAUSIBLE_KPH), 1),
                "samples": sum(len(v) for v in by_source.values()),
                "distinctTrips": len(by_source),
            }
            if info.at is not None:
                item["at"] = {"lat": info.at[0], "lng": info.at[1], "bearing": info.at[2]}
            out.append(item)
        return out

    def flush(self, traffic: TrafficFile, now: float | None = None) -> dict[str, int]:
        """Write current medians into the traffic file; other edges are cleared."""
        now = self.clock() if now is None else now
        speeds = self.medians(now)
        result = traffic.replace_all(speeds, now=int(now))
        result["edges"] = len(speeds)
        return result
