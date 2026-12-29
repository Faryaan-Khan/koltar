"""Live speed sink for the gateway.

Plugged in with ``SPEED_SINK=mu_routing.sink:factory``. Traces are queued on the
request thread, map-matched on a worker thread, and the median speed per road
segment is written into ``traffic.tar`` every ``TRAFFIC_FLUSH_S`` seconds.
"""

from __future__ import annotations

import logging
import os
import queue
import threading
import time
from collections.abc import Sequence
from typing import Any

from .client import ValhallaHttp
from .speeds import LiveSpeeds
from .traffic import TrafficFile

log = logging.getLogger(__name__)

QUEUE_BATCHES = 200
FLUSH_S = 300


class Busy(RuntimeError):
    pass


class TrafficSink:
    def __init__(
        self,
        valhalla_url: str,
        traffic_tar: str,
        flush_s: float = FLUSH_S,
        busy_error: type[Exception] = Busy,
        live: LiveSpeeds | None = None,
    ):
        self._live = live or LiveSpeeds(ValhallaHttp(valhalla_url))
        self._traffic_tar = traffic_tar
        self._flush_s = flush_s
        self._busy_error = busy_error
        self._queue: queue.Queue = queue.Queue(maxsize=QUEUE_BATCHES)
        self._stop = threading.Event()
        self._last_write: float | None = None
        self._worker = threading.Thread(target=self._run, name="live-speeds", daemon=True)
        self._worker.start()

    def submit(self, traces: Sequence[Any]) -> None:
        batch = [_as_dict(t) for t in traces]
        try:
            self._queue.put_nowait(batch)
        except queue.Full:
            raise self._busy_error("live speed queue is full") from None

    def traffic_age_s(self) -> float | None:
        return None if self._last_write is None else time.time() - self._last_write

    def close(self) -> None:
        self._stop.set()
        self._worker.join(timeout=5)

    def flush_now(self) -> dict[str, int]:
        with TrafficFile(self._traffic_tar) as traffic:
            result = self._live.flush(traffic)
        self._last_write = time.time()
        return result

    def _run(self) -> None:
        next_flush = time.monotonic() + self._flush_s
        while not self._stop.is_set():
            try:
                batch = self._queue.get(timeout=1.0)
                self._live.ingest(batch)
            except queue.Empty:
                pass
            except Exception:
                log.exception("live speed batch failed")
            if time.monotonic() >= next_flush:
                next_flush = time.monotonic() + self._flush_s
                try:
                    result = self.flush_now()
                    log.info("live speeds written: %s", result)
                except Exception:
                    log.exception("writing live speeds failed")


def _as_dict(trace: Any) -> dict:
    if isinstance(trace, dict):
        return trace
    out = {"points": [{"lat": p.lat, "lon": p.lon, "t": p.t} for p in trace.points]}
    trip = getattr(trace, "trip", None)
    if trip:
        out["trip"] = trip
    return out


def factory(valhalla_url: str) -> TrafficSink:
    busy: type[Exception] = Busy
    try:
        from mu_gateway.speeds import SinkBusy

        busy = SinkBusy
    except ImportError:
        pass
    return TrafficSink(
        valhalla_url=valhalla_url,
        traffic_tar=os.environ.get("TRAFFIC_TAR", "/data/traffic.tar"),
        flush_s=float(os.environ.get("TRAFFIC_FLUSH_S", FLUSH_S)),
        busy_error=busy,
    )
