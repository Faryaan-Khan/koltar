"""Live speeds from anonymous driver traces.

Flow (see docs/api.md, section 4):

1. `LiveSpeeds.ingest()` takes a batch of cleaned traces, map-matches each one
   with Valhalla's `trace_attributes`, and turns it into one speed observation
   per directed edge the driver covered.
2. `LiveSpeeds.medians()` gives the median speed per edge over the last
   15 minutes, for edges seen in at least 3 traces.
3. `LiveSpeeds.flush()` writes those medians into traffic.tar (every 5 minutes
   in the gateway). Edges that drop below 3 traces go back to their normal speed.

A trace may carry an optional `trip` value: a random token the app makes for
one trip and never reuses. Pieces with the same token count as one trace (their
speeds on an edge are averaged first), so one driver on a long road cannot make
up the 3 traces alone. Without it, each piece counts as one trace. The token is
only held in memory for the 15-minute window.

Nothing here knows who drove: a trace is a list of points and times, and only
per-edge speeds are kept.
"""
from __future__ import annotations

import statistics
import threading
import time
from collections import defaultdict, deque
from dataclasses import dataclass
from typing import Any, Callable, Iterable, Mapping

from .islands import island_for
from .traffic import TrafficFile

WINDOW_S = 15 * 60
MIN_TRACES = 3
MAX_PLAUSIBLE_KPH = 180.0
UNMATCHED = 4294967295

TRACE_FILTERS = {
    "attributes": [
        "edge.id",
        "edge.length",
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
            lat, lon, t = float(p["lat"]), float(p["lon"]), float(p["t"])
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
        return edge_speeds(points, matched)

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
        if isinstance(trip, str) and 0 < len(trip) <= 64:
            return "trip:" + trip
        self._pieces += 1
        return f"piece:{self._pieces}"

    def _expire(self, now: float) -> None:
        cutoff = now - self.window_s
        self._obs = deque(o for o in self._obs if o.t >= cutoff)

    def medians(self, now: float | None = None) -> dict[int, float]:
        """Median km/h per edge over the window, for edges with enough traces."""
        now = self.clock() if now is None else now
        cutoff = now - self.window_s
        per_edge: dict[int, dict[str, list[float]]] = defaultdict(lambda: defaultdict(list))
        with self._lock:
            for o in self._obs:
                if cutoff <= o.t <= now:
                    per_edge[o.edge][o.source].append(o.kph)
        out = {}
        for edge, by_source in per_edge.items():
            if len(by_source) >= self.min_traces:
                out[edge] = statistics.median(statistics.fmean(v) for v in by_source.values())
        return out

    def flush(self, traffic: TrafficFile, now: float | None = None) -> dict[str, int]:
        """Write current medians into the traffic file; other edges are cleared."""
        now = self.clock() if now is None else now
        speeds = self.medians(now)
        result = traffic.replace_all(speeds, now=int(now))
        result["edges"] = len(speeds)
        return result
