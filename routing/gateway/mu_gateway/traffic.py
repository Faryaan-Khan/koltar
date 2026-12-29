"""Live traffic status for ``/status`` and ``/health`` (contracts.md, section 5).

The routing engine's traffic job (``mu_routing.traffic_job``) pulls probes from the backend,
loads speeds into Valhalla every 5 minutes and posts segment speeds back. It runs either inside
the gateway (``TRAFFIC_JOB=mu_routing.traffic_job:factory``) or as its own process; then the
gateway reads the status file the job writes next to traffic.tar (``TRAFFIC_STATUS``).

A job is any object with ``start()``, ``status() -> dict`` and ``close()``. The factory is called
once at start as ``factory(valhalla_url=...)`` and reads its own settings from the environment.
"""

from __future__ import annotations

import importlib
import json
import logging
import time
from collections.abc import Callable
from datetime import datetime
from pathlib import Path
from typing import Any, Protocol, runtime_checkable

log = logging.getLogger(__name__)

STALE_AFTER_S = 900.0  # three missed 5-minute cycles
MAX_STATUS_BYTES = 64 * 1024


@runtime_checkable
class TrafficJob(Protocol):
    def start(self) -> None: ...

    def status(self) -> dict: ...

    def close(self) -> None: ...


def load_job(spec: str | None, valhalla_url: str) -> TrafficJob | None:
    """The job named by ``package.module:factory``, or None when unset or it cannot be built."""
    if not spec:
        return None
    module_name, _, attr = spec.partition(":")
    if not module_name or not attr:
        raise ValueError("TRAFFIC_JOB must look like package.module:factory")
    factory = getattr(importlib.import_module(module_name), attr)
    try:
        job = factory(valhalla_url=valhalla_url)
    except ValueError as exc:  # missing settings: keep routing, report traffic as off
        log.error("traffic job not started: %s", exc)
        return None
    if not isinstance(job, TrafficJob):
        raise TypeError(f"{spec} did not return a traffic job")
    return job


def _parse_time(value: Any) -> float | None:
    if not isinstance(value, str):
        return None
    try:
        return datetime.fromisoformat(value).timestamp()
    except ValueError:
        return None


class TrafficStatus:
    """The job's last status, from the job in this process or from its status file."""

    def __init__(self, job: TrafficJob | None = None, status_file: str | None = None, clock: Callable[[], float] = time.time):
        self.job = job
        self.status_file = Path(status_file) if status_file else None
        self._clock = clock

    def _raw(self) -> tuple[str, dict | None]:
        if self.job is not None:
            return "gateway", self.job.status()
        if self.status_file is not None:
            try:
                with open(self.status_file, "rb") as fh:
                    data = json.loads(fh.read(MAX_STATUS_BYTES))
            except (OSError, ValueError):
                return "file", None
            return "file", data if isinstance(data, dict) else None
        return "none", None

    def age_s(self) -> float | None:
        _, raw = self._raw()
        loaded = _parse_time(raw.get("last_load_at")) if raw else None
        return None if loaded is None else max(0.0, self._clock() - loaded)

    def report(self) -> dict:
        source, raw = self._raw()
        raw = raw or {}
        loaded = _parse_time(raw.get("last_load_at"))
        age = None if loaded is None else max(0.0, self._clock() - loaded)
        if source == "none":
            state = "off"
        elif age is None or age > STALE_AFTER_S:
            state = "stale"
        else:
            state = "ok"
        keys = ("last_load_at", "last_run_at", "interval_s", "batches", "matched_batches", "failed_batches",
                "edges", "written", "cleared", "posted", "stored", "pull_ok", "load_ok", "post_ok", "errors")
        out = {"state": state, "runs_in": source, "age_s": None if age is None else int(age)}
        out.update({k: raw.get(k) for k in keys})
        return out

    def start(self) -> None:
        if self.job is not None:
            self.job.start()

    def close(self) -> None:
        if self.job is not None:
            self.job.close()
