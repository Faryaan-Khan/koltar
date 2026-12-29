"""Closures and flooded areas from the backend feed, ``GET /v1/closures.geojson`` (contracts.md, section 4).

Each feature carries ``id``, ``type`` (admin, closure or flood), ``until`` (its end, or null)
and, for merged areas, ``count``; the collection carries ``generatedAt``. An older ``kind`` and
``expires_at`` are still read when ``type`` or ``until`` is missing.

The feed is read every ``interval_s`` seconds. When a read fails, the last good
copy keeps being used for ``max_stale_s`` seconds, then dropped.
"""

from __future__ import annotations

import json
import logging
import math
import threading
import time
import urllib.error
import urllib.request
from collections.abc import Callable, Iterable
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Any

from . import geo

log = logging.getLogger(__name__)

BUFFER_M = 25.0
MAX_FEED_BYTES = 5 * 1024 * 1024
KINDS = ("admin", "closure", "flood", "accident")


@dataclass(frozen=True)
class Closure:
    id: str
    kind: str
    rings: tuple[tuple[tuple[float, float], ...], ...]
    expires_at: datetime | None = None
    count: int = 1

    def is_active(self, now: datetime) -> bool:
        return self.expires_at is None or self.expires_at > now

    def polygons(self) -> list[geo.Ring]:
        return [[list(p) for p in ring] for ring in self.rings]

    @property
    def length_m(self) -> float:
        return sum(geo.ring_length_m(r) for r in self.rings)

    @property
    def vertices(self) -> int:
        return sum(len(r) for r in self.rings)

    def center(self) -> tuple[float, float]:
        box = geo.bbox(self.rings)
        return ((box[0] + box[2]) / 2, (box[1] + box[3]) / 2)


def _parse_time(value: Any) -> datetime | None:
    if not isinstance(value, str) or not value:
        return None
    text = value.strip()
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        moment = datetime.fromisoformat(text)
    except ValueError:
        return None
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=UTC)
    return moment


def _coord(value: Any) -> tuple[float, float] | None:
    if not isinstance(value, (list, tuple)) or len(value) < 2:
        return None
    lon, lat = value[0], value[1]
    if isinstance(lon, bool) or isinstance(lat, bool):
        return None
    if not isinstance(lon, (int, float)) or not isinstance(lat, (int, float)):
        return None
    if not (math.isfinite(lon) and math.isfinite(lat) and -180 <= lon <= 180 and -90 <= lat <= 90):
        return None
    return (float(lon), float(lat))


def _coords(values: Any) -> list[tuple[float, float]] | None:
    if not isinstance(values, list):
        return None
    out = []
    for value in values:
        c = _coord(value)
        if c is None:
            return None
        out.append(c)
    return out


def _outer_ring(rings: Any) -> tuple[tuple[float, float], ...] | None:
    """Outer ring of a GeoJSON polygon, closed. Holes are ignored (the whole area is avoided)."""
    if not isinstance(rings, list) or not rings:
        return None
    ring = _coords(rings[0])
    if ring is None or len(ring) < 3:
        return None
    if ring[0] != ring[-1]:
        ring.append(ring[0])
    if len(ring) < 4:
        return None
    return tuple(ring)


def _line_rings(points: list[tuple[float, float]]) -> list[tuple[tuple[float, float], ...]]:
    if len(points) == 1:
        return [_freeze(geo.circle(points[0], BUFFER_M))]
    return [_freeze(geo.segment_box(a, b, BUFFER_M)) for a, b in zip(points, points[1:])]


def _freeze(ring: geo.Ring) -> tuple[tuple[float, float], ...]:
    return tuple((p[0], p[1]) for p in ring)


def geometry_rings(geometry: Any) -> list[tuple[tuple[float, float], ...]]:
    """Polygons to avoid for one GeoJSON geometry. Points and lines get a 25 m buffer."""
    if not isinstance(geometry, dict):
        return []
    kind = geometry.get("type")
    coords = geometry.get("coordinates")
    rings: list[tuple[tuple[float, float], ...]] = []
    if kind == "Polygon":
        ring = _outer_ring(coords)
        if ring:
            rings.append(ring)
    elif kind == "MultiPolygon" and isinstance(coords, list):
        for polygon in coords:
            ring = _outer_ring(polygon)
            if ring:
                rings.append(ring)
    elif kind == "Point":
        c = _coord(coords)
        if c:
            rings.append(_freeze(geo.circle(c, BUFFER_M)))
    elif kind == "MultiPoint":
        for c in _coords(coords) or []:
            rings.append(_freeze(geo.circle(c, BUFFER_M)))
    elif kind == "LineString":
        points = _coords(coords)
        if points:
            rings.extend(_line_rings(points))
    elif kind == "MultiLineString" and isinstance(coords, list):
        for line in coords:
            points = _coords(line)
            if points:
                rings.extend(_line_rings(points))
    elif kind == "GeometryCollection":
        for part in geometry.get("geometries") or []:
            rings.extend(geometry_rings(part))
    return rings


def parse_feed(data: Any, now: datetime | None = None) -> list[Closure]:
    """Active closures from a FeatureCollection. Bad or expired features are skipped."""
    now = now or datetime.now(UTC)
    if not isinstance(data, dict) or data.get("type") != "FeatureCollection" or not isinstance(data.get("features"), list):
        raise ValueError("closures feed is not a GeoJSON FeatureCollection")
    out: list[Closure] = []
    for index, feature in enumerate(data["features"]):
        if not isinstance(feature, dict):
            continue
        props = feature.get("properties") if isinstance(feature.get("properties"), dict) else {}
        raw_id = props.get("id", feature.get("id"))
        closure_id = str(raw_id) if raw_id not in (None, "") else f"feature_{index}"
        kind = props.get("type", props.get("kind"))
        kind = kind if kind in KINDS else "closure"
        expires_at = _parse_time(props.get("until")) or _parse_time(props.get("expires_at"))
        count = props.get("count")
        count = count if isinstance(count, int) and not isinstance(count, bool) and count > 0 else 1
        if expires_at is not None and expires_at <= now:
            continue
        rings = geometry_rings(feature.get("geometry"))
        if not rings:
            log.warning("closure %s has no usable geometry; skipped", closure_id[:64])
            continue
        out.append(Closure(id=closure_id[:128], kind=kind, rings=tuple(rings), expires_at=expires_at, count=count))
    return out


class ClosureStore:
    """Last good copy of the feed, shared between the poller and request threads."""

    def __init__(self, max_stale_s: float = 1800.0, clock: Callable[[], float] = time.time):
        self.max_stale_s = max_stale_s
        self._clock = clock
        self._lock = threading.Lock()
        self._closures: list[Closure] = []
        self._fetched_at: float | None = None
        self.generated_at: str | None = None  # the feed's own generatedAt, as sent

    def replace(self, closures: Iterable[Closure], generated_at: str | None = None) -> None:
        with self._lock:
            self._closures = list(closures)
            self._fetched_at = self._clock()
            self.generated_at = generated_at

    def age_s(self) -> float | None:
        with self._lock:
            if self._fetched_at is None:
                return None
            return max(0.0, self._clock() - self._fetched_at)

    def active(self) -> list[Closure]:
        """Closures in force now; empty once the last good copy is older than ``max_stale_s``."""
        with self._lock:
            closures, fetched_at = self._closures, self._fetched_at
        now_ts = self._clock()
        if fetched_at is None or now_ts - fetched_at > self.max_stale_s:
            return []
        now = datetime.fromtimestamp(now_ts, UTC)
        return [c for c in closures if c.is_active(now)]


def _http_get_json(url: str, timeout: float) -> Any:
    request = urllib.request.Request(url, headers={"Accept": "application/geo+json, application/json"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        payload = response.read(MAX_FEED_BYTES + 1)
    if len(payload) > MAX_FEED_BYTES:
        raise ValueError("closures feed is larger than 5 MB")
    return json.loads(payload)


class ClosurePoller:
    """Background thread that refreshes a ClosureStore from ``<backend>/v1/closures.geojson``."""

    def __init__(
        self,
        backend_url: str,
        store: ClosureStore,
        interval_s: float = 60.0,
        timeout_s: float = 10.0,
        fetch: Callable[[str, float], Any] | None = None,
    ):
        self.url = backend_url.rstrip("/") + "/v1/closures.geojson"
        self.store = store
        self.interval_s = interval_s
        self.timeout_s = timeout_s
        self._fetch = fetch or _http_get_json
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None

    def poll_once(self) -> bool:
        try:
            data = self._fetch(self.url, self.timeout_s)
            closures = parse_feed(data)
        except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
            age = self.store.age_s()
            log.warning("closures feed unreadable (%s); last good copy is %s s old", exc, "none" if age is None else int(age))
            return False
        generated_at = data.get("generatedAt")
        self.store.replace(closures, generated_at if isinstance(generated_at, str) and _parse_time(generated_at) else None)
        log.info("closures feed: %d active", len(closures))
        return True

    def _run(self) -> None:
        while not self._stop.is_set():
            self.poll_once()
            self._stop.wait(self.interval_s)

    def start(self) -> None:
        self._thread = threading.Thread(target=self._run, name="closures-poller", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=5)
