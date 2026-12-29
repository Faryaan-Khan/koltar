"""Live speed ingest (docs/api.md, section 4).

The gateway checks the request, turns it into ``Trace`` objects and hands them to a
``SpeedSink``. The sink owns everything after that: map matching against Valhalla,
speeds per road segment, the 15-minute median and writing Valhalla's traffic file
every 5 minutes. The routing engine provides the real sink; ``DiscardingSpeedSink``
stands in until it is plugged in.

Plugging in a sink: set ``SPEED_SINK=package.module:factory``. The gateway calls
``factory(valhalla_url=...)`` once at start and expects an object with the
``SpeedSink`` methods below.
"""

from __future__ import annotations

import importlib
import logging
import math
import threading
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any, Protocol, runtime_checkable

from mu_search.islands import island_for

log = logging.getLogger(__name__)

MAX_TRACES = 1000
MAX_POINTS = 600
MIN_POINTS = 2


@dataclass(frozen=True)
class TracePoint:
    lat: float
    lon: float
    t: int  # Unix seconds


@dataclass(frozen=True)
class Trace:
    """One cleaned piece of a trip: at most about 2 minutes, all on one island, times not going back."""

    points: tuple[TracePoint, ...]
    island: str  # "mu" or "rod"
    trip: str | None = None  # optional per-trip token so one driver counts once per road


@runtime_checkable
class SpeedSink(Protocol):
    def submit(self, traces: Sequence[Trace]) -> None:
        """Take a batch of checked traces. Called on the request thread: queue the work and return fast.
        May raise ``SinkBusy`` when its queue is full; the gateway then answers 503."""

    def traffic_age_s(self) -> float | None:
        """Seconds since live speeds were last written for Valhalla, or None if never."""

    def close(self) -> None:
        """Stop background work; called once when the gateway shuts down."""


class SinkBusy(RuntimeError):
    """The sink cannot take more traces right now."""


class BadTraces(ValueError):
    """The request body is not in the documented shape. The gateway answers 400."""


class DiscardingSpeedSink:
    """Counts traces and drops them. Live traffic stays off until a real sink is set."""

    def __init__(self, **_: Any):
        self._lock = threading.Lock()
        self.received = 0

    def submit(self, traces: Sequence[Trace]) -> None:
        with self._lock:
            self.received += len(traces)

    def traffic_age_s(self) -> float | None:
        return None

    def close(self) -> None:
        pass


def _number(value: Any) -> float | None:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    return float(value) if math.isfinite(value) else None


def _trace(raw: Any) -> Trace | None:
    """A checked trace, or None to drop it (too short, off the islands, crossing islands, time going back)."""
    if not isinstance(raw, dict) or not isinstance(raw.get("points"), list):
        return None
    points_raw = raw["points"]
    if not MIN_POINTS <= len(points_raw) <= MAX_POINTS:
        return None
    points = []
    island = None
    last_t = None
    for p in points_raw:
        if not isinstance(p, dict):
            return None
        lat, lon, t = _number(p.get("lat")), _number(p.get("lon")), p.get("t")
        if lat is None or lon is None or isinstance(t, bool) or not isinstance(t, int):
            return None
        here = island_for(lat, lon)
        if here is None or (island is not None and here != island):
            return None
        if last_t is not None and t < last_t:
            return None
        island, last_t = here, t
        points.append(TracePoint(lat=lat, lon=lon, t=t))
    trip = raw.get("trip")
    if not (isinstance(trip, str) and 0 < len(trip) <= 64):
        trip = None
    return Trace(points=tuple(points), island=island, trip=trip)


def parse_traces(body: Any) -> tuple[list[Trace], int]:
    """(accepted traces, number dropped). Raises BadTraces when the body itself is malformed."""
    if not isinstance(body, dict) or not isinstance(body.get("traces"), list):
        raise BadTraces('body must be {"traces": [...]}')
    raw_traces = body["traces"]
    if len(raw_traces) > MAX_TRACES:
        raise BadTraces(f"at most {MAX_TRACES} traces per request")
    accepted = []
    for raw in raw_traces:
        trace = _trace(raw)
        if trace is not None:
            accepted.append(trace)
    return accepted, len(raw_traces) - len(accepted)


def load_sink(spec: str | None, valhalla_url: str) -> SpeedSink:
    """``package.module:factory`` from SPEED_SINK, or the discarding stand-in when unset."""
    if not spec:
        log.warning("SPEED_SINK not set; live speeds are accepted and discarded")
        return DiscardingSpeedSink()
    module_name, _, attr = spec.partition(":")
    if not module_name or not attr:
        raise ValueError("SPEED_SINK must look like package.module:factory")
    factory = getattr(importlib.import_module(module_name), attr)
    sink = factory(valhalla_url=valhalla_url)
    if not isinstance(sink, SpeedSink):
        raise TypeError(f"{spec} did not return a SpeedSink")
    return sink
