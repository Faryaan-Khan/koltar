"""Live traffic job (contracts.md, section 5).

Every 5 minutes:

1. take the trimmed probe batches waiting at the backend,
   ``GET {API_URL}/v1/internal/probes?limit=500`` with
   ``Authorization: Bearer {INTERNAL_TOKEN}``, again while full pages come back;
2. map-match each batch with Valhalla's ``trace_attributes`` (one batch is one trip);
3. write the 15-minute median per directed edge, for edges seen in at least
   3 distinct trips, into traffic.tar, which valhalla_service reads live;
4. post the same speeds per OSM way and direction to
   ``POST {API_URL}/v1/internal/segment-speeds``.

A failed pull, batch, load or post is logged and the job goes on. Nothing is
queued for a retry: the next cycle posts the speeds of that moment. After each
cycle the job's status (load time and counts) is kept for the gateway's
``/status`` and written as JSON next to traffic.tar (``traffic.status.json``).

Run on its own:   ``python -m mu_routing.traffic_job [--once]``
In the gateway:   ``TRAFFIC_JOB=mu_routing.traffic_job:factory``

Settings come from the environment: ``API_URL``, ``INTERNAL_TOKEN``,
``VALHALLA_URL``, ``TRAFFIC_TAR``, ``TRAFFIC_INTERVAL_S``, ``TRAFFIC_STATUS``.
"""
from __future__ import annotations

import argparse
import json
import logging
import os
import signal
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Callable, Mapping

from .client import ValhallaHttp
from .speeds import MIN_TRACES, LiveSpeeds
from .traffic import TrafficFile

log = logging.getLogger(__name__)

INTERVAL_S = 300
PAGE_LIMIT = 500          # the backend's maximum for /v1/internal/probes
MAX_PAGES = 10            # pages taken per cycle at most
MAX_SPEEDS_PER_POST = 5000
MAX_ANSWER_BYTES = 32 * 1024 * 1024
MU_TIME = timezone(timedelta(hours=4))


def iso(ts: float | None) -> str | None:
    return None if ts is None else datetime.fromtimestamp(ts, MU_TIME).isoformat(timespec="seconds")


class BackendError(Exception):
    """The backend could not be reached or did not answer as documented."""


class Backend:
    """The two internal routes of the reports backend."""

    def __init__(self, api_url: str, token: str, timeout_s: float = 20.0):
        self.base_url = api_url.rstrip("/")
        self._token = token
        self.timeout_s = timeout_s

    def _call(self, method: str, path: str, body: Any = None) -> Any:
        data = None if body is None else json.dumps(body).encode()
        headers = {"Authorization": f"Bearer {self._token}", "Accept": "application/json"}
        if data is not None:
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(self.base_url + path, data=data, method=method, headers=headers)
        where = f"{method} {path.split('?')[0]}"
        try:
            with urllib.request.urlopen(request, timeout=self.timeout_s) as response:
                payload = response.read(MAX_ANSWER_BYTES + 1)
        except urllib.error.HTTPError as err:
            raise BackendError(f"{where}: HTTP {err.code} {_error_code(err)}".rstrip()) from None
        except (urllib.error.URLError, TimeoutError, OSError) as err:
            raise BackendError(f"{where}: {getattr(err, 'reason', err)}") from None
        if len(payload) > MAX_ANSWER_BYTES:
            raise BackendError(f"{where}: answer larger than {MAX_ANSWER_BYTES} bytes")
        try:
            return json.loads(payload)
        except ValueError:
            raise BackendError(f"{where}: answer is not JSON") from None

    def take_probes(self, limit: int = PAGE_LIMIT) -> list:
        """Probe batches, deleted at the backend once taken."""
        data = self._call("GET", f"/v1/internal/probes?limit={int(limit)}")
        batches = data.get("batches") if isinstance(data, dict) else None
        if not isinstance(batches, list):
            raise BackendError("GET /v1/internal/probes: answer has no batches list")
        return batches

    def post_segment_speeds(self, at: str, speeds: list[dict]) -> dict:
        data = self._call("POST", "/v1/internal/segment-speeds", {"at": at, "speeds": speeds})
        return data if isinstance(data, dict) else {}


def _error_code(err: urllib.error.HTTPError) -> str:
    try:
        body = json.loads(err.read(4096))
    except (ValueError, OSError):
        return ""
    code = body.get("error") if isinstance(body, dict) else None
    return code[:64] if isinstance(code, str) else ""


def _trace(batch: Any) -> Any:
    """One probe batch as a trace for LiveSpeeds; anything else is passed on and dropped there."""
    if not isinstance(batch, Mapping):
        return batch
    return {"trip": batch.get("trip"), "points": batch.get("points")}


class TrafficJob:
    def __init__(
        self,
        backend: Backend,
        live: LiveSpeeds,
        traffic_tar: str | Path,
        interval_s: float = INTERVAL_S,
        status_path: str | Path | None = None,
        clock: Callable[[], float] | None = None,
    ):
        self.backend = backend
        self.live = live
        self.traffic_tar = Path(traffic_tar)
        self.interval_s = interval_s
        self.status_path = Path(status_path) if status_path else self.traffic_tar.with_suffix(".status.json")
        self.clock = clock or live.clock
        self._lock = threading.Lock()
        self._last_load: float | None = None
        self._status: dict = {"last_load_at": None, "last_run_at": None, "interval_s": interval_s}
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None

    # -- one cycle ---------------------------------------------------------
    def run_once(self) -> dict:
        counts = {"batches": 0, "matched_batches": 0, "failed_batches": 0}
        errors: list[str] = []
        pull_ok = True
        for _ in range(MAX_PAGES):
            try:
                batches = self.backend.take_probes(PAGE_LIMIT)
            except BackendError as exc:
                log.warning("taking probes failed: %s", exc)
                errors.append(str(exc))
                pull_ok = False
                break
            for batch in batches:
                try:
                    result = self.live.ingest([_trace(batch)])
                except Exception:  # one bad batch never stops the job
                    log.exception("probe batch failed")
                    counts["failed_batches"] += 1
                    continue
                counts["batches"] += 1
                counts["matched_batches"] += result["matched"]
            if len(batches) < PAGE_LIMIT:
                break

        now = self.clock()
        loaded = {"edges": 0, "written": 0, "cleared": 0, "unknown": 0}
        load_ok = True
        try:
            with TrafficFile(self.traffic_tar) as traffic:
                loaded = self.live.flush(traffic, now=now)
            with self._lock:
                self._last_load = now
        except Exception as exc:
            log.exception("loading speeds into %s failed", self.traffic_tar.name)
            errors.append(f"load: {exc}")
            load_ok = False

        speeds = [s for s in self.live.segment_speeds(now) if s["distinctTrips"] >= MIN_TRACES]
        post_ok: bool | None = None
        stored = 0
        if speeds:
            post_ok = True
            for start in range(0, len(speeds), MAX_SPEEDS_PER_POST):
                try:
                    answer = self.backend.post_segment_speeds(iso(now), speeds[start:start + MAX_SPEEDS_PER_POST])
                except BackendError as exc:
                    log.warning("posting segment speeds failed: %s", exc)
                    errors.append(str(exc))
                    post_ok = False
                    break
                stored += int(answer.get("stored") or 0)

        with self._lock:
            last_load = self._last_load
        status = {
            "last_load_at": iso(last_load),
            "last_run_at": iso(now),
            "interval_s": self.interval_s,
            **counts,
            "edges": loaded.get("edges", 0),
            "written": loaded.get("written", 0),
            "cleared": loaded.get("cleared", 0),
            "posted": len(speeds) if post_ok else 0,
            "stored": stored,
            "pull_ok": pull_ok,
            "load_ok": load_ok,
            "post_ok": post_ok,
            "errors": errors[:5],
        }
        with self._lock:
            self._status = status
        self._write_status(status)
        log.info("traffic: %d batches, %d edges loaded, %d speeds posted", counts["batches"], status["edges"], status["posted"])
        return status

    def status(self) -> dict:
        with self._lock:
            return dict(self._status)

    def _write_status(self, status: dict) -> None:
        try:
            fd, tmp = tempfile.mkstemp(dir=self.status_path.parent, prefix=".traffic-status-")
            with os.fdopen(fd, "w") as fh:
                json.dump(status, fh)
            os.replace(tmp, self.status_path)
        except OSError as exc:
            log.warning("could not write %s: %s", self.status_path.name, exc)

    # -- background --------------------------------------------------------
    def run_forever(self) -> None:
        while not self._stop.is_set():
            started = time.monotonic()
            try:
                self.run_once()
            except Exception:
                log.exception("traffic cycle failed")
            self._stop.wait(max(1.0, self.interval_s - (time.monotonic() - started)))

    def start(self) -> None:
        self._thread = threading.Thread(target=self.run_forever, name="traffic-job", daemon=True)
        self._thread.start()

    def close(self) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=10)


def from_env(env: Mapping[str, str] | None = None, valhalla_url: str | None = None) -> TrafficJob:
    env = os.environ if env is None else env
    api_url, token = env.get("API_URL"), env.get("INTERNAL_TOKEN")
    if not api_url or not token:
        raise ValueError("the traffic job needs API_URL and INTERNAL_TOKEN")
    valhalla = ValhallaHttp(valhalla_url or env.get("VALHALLA_URL") or "http://127.0.0.1:8002")
    return TrafficJob(
        Backend(api_url, token),
        LiveSpeeds(valhalla),
        env.get("TRAFFIC_TAR") or "/data/traffic.tar",
        interval_s=float(env.get("TRAFFIC_INTERVAL_S") or INTERVAL_S),
        status_path=env.get("TRAFFIC_STATUS") or None,
    )


def factory(valhalla_url: str) -> TrafficJob:
    """Entry point for the gateway (``TRAFFIC_JOB=mu_routing.traffic_job:factory``)."""
    return from_env(valhalla_url=valhalla_url)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m mu_routing.traffic_job", description=__doc__.split("\n")[0])
    parser.add_argument("--once", action="store_true", help="run one cycle, print its status and exit")
    args = parser.parse_args(argv)
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    try:
        job = from_env()
    except ValueError as exc:
        print(exc, file=sys.stderr)
        return 2
    if args.once:
        status = job.run_once()
        print(json.dumps(status))
        return 0 if status["pull_ok"] and status["load_ok"] else 1
    signal.signal(signal.SIGTERM, lambda *_: job._stop.set())
    signal.signal(signal.SIGINT, lambda *_: job._stop.set())
    job.run_forever()
    return 0


if __name__ == "__main__":
    sys.exit(main())
