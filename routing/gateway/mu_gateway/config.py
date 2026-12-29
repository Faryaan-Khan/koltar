"""Settings, read from environment variables."""

from __future__ import annotations

import os
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path


def _float(env: Mapping[str, str], name: str, default: float) -> float:
    value = env.get(name)
    return float(value) if value not in (None, "") else default


def _status_beside(traffic_tar: str | None) -> str | None:
    """Where the traffic job writes its status: next to traffic.tar."""
    return str(Path(traffic_tar).with_suffix(".status.json")) if traffic_tar else None


@dataclass(frozen=True)
class Settings:
    host: str = "0.0.0.0"
    port: int = 8080
    valhalla_url: str = "http://localhost:8002"
    photon_url: str = "http://localhost:2322"
    backend_url: str | None = None
    local_names: str = "local-names.resolved.json"
    ingest_token: str | None = None
    speed_sink: str | None = None
    traffic_job: str | None = None
    traffic_status: str | None = None
    closures_interval_s: float = 60.0
    closures_max_stale_s: float = 1800.0
    max_exclude_length_m: float = 10_000.0
    max_exclude_vertices: int = 100
    data_date: str | None = None
    cors_origin: str = "*"

    @classmethod
    def from_env(cls, env: Mapping[str, str] | None = None) -> Settings:
        env = os.environ if env is None else env
        return cls(
            host=env.get("HOST", cls.host),
            port=int(env.get("PORT") or cls.port),
            valhalla_url=env.get("VALHALLA_URL") or cls.valhalla_url,
            photon_url=env.get("PHOTON_URL") or cls.photon_url,
            backend_url=env.get("API_URL") or env.get("BACKEND_URL") or None,
            local_names=env.get("LOCAL_NAMES") or cls.local_names,
            ingest_token=env.get("ROUTING_INGEST_TOKEN") or None,
            speed_sink=env.get("SPEED_SINK") or None,
            traffic_job=env.get("TRAFFIC_JOB") or None,
            traffic_status=env.get("TRAFFIC_STATUS") or _status_beside(env.get("TRAFFIC_TAR")),
            closures_interval_s=_float(env, "CLOSURES_INTERVAL_S", cls.closures_interval_s),
            closures_max_stale_s=_float(env, "CLOSURES_MAX_STALE_S", cls.closures_max_stale_s),
            max_exclude_length_m=_float(env, "MAX_EXCLUDE_LENGTH_M", cls.max_exclude_length_m),
            max_exclude_vertices=int(_float(env, "MAX_EXCLUDE_VERTICES", cls.max_exclude_vertices)),
            data_date=env.get("DATA_DATE") or None,
            cors_origin=env.get("CORS_ORIGIN", cls.cors_origin),
        )
