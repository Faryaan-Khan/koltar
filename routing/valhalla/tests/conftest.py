"""Shared fixtures: build the synthetic test network once and serve it.

The graph tests need the Valhalla tools (valhalla_build_config, _admins,
_tiles, _extract, valhalla_service) and pyosmium. Point VALHALLA_BIN at the
directory that holds them; tests that need them are skipped when they are missing.
"""
from __future__ import annotations

import json
import math
import os
import shutil
import socket
import subprocess
import sys
import time
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
NETWORK_DIR = ROOT / "test" / "network"
BUILD_SH = ROOT / "valhalla" / "build.sh"
sys.path.insert(0, str(NETWORK_DIR))

import make_network  # noqa: E402

from mu_routing.client import ValhallaHttp, decode_polyline  # noqa: E402

VALHALLA_BIN = os.environ.get("VALHALLA_BIN", "")
TOOLS = ("valhalla_build_config", "valhalla_build_admins", "valhalla_build_tiles",
         "valhalla_build_extract", "valhalla_service")


def _tool_path() -> str:
    return (VALHALLA_BIN + os.pathsep if VALHALLA_BIN else "") + os.environ.get("PATH", "")


def _have_tools() -> bool:
    path = _tool_path()
    return all(shutil.which(t, path=path) for t in TOOLS)


def _python_with_osmium() -> str | None:
    candidates = [sys.executable]
    if VALHALLA_BIN:
        candidates.insert(0, str(Path(VALHALLA_BIN) / "python3"))
    for py in candidates:
        if Path(py).exists() and subprocess.run(
            [py, "-c", "import osmium"], capture_output=True
        ).returncode == 0:
            return py
    return None


def _free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


@pytest.fixture(scope="session")
def points() -> dict[str, tuple[float, float]]:
    return make_network.points()


@pytest.fixture(scope="session")
def graph(tmp_path_factory) -> Path:
    """Build directory with valhalla.json, valhalla_tiles.tar and traffic.tar."""
    if not _have_tools():
        pytest.skip("Valhalla tools not found (set VALHALLA_BIN)")
    py = _python_with_osmium()
    if py is None:
        pytest.skip("pyosmium not found")
    work = tmp_path_factory.mktemp("graph")
    pbf = work / "mauritius-test.osm.pbf"
    subprocess.run([py, str(NETWORK_DIR / "to_pbf.py"), str(NETWORK_DIR / "mauritius-test.osm"), str(pbf)],
                   check=True)
    env = dict(os.environ, PATH=_tool_path(), JOBS="2")
    log = work / "build.log"
    with open(log, "w") as fh:
        proc = subprocess.run(["bash", str(BUILD_SH), str(pbf), str(work / "out")],
                              stdout=fh, stderr=subprocess.STDOUT, env=env)
    if proc.returncode != 0:
        raise RuntimeError(f"build failed, see {log}:\n{log.read_text()[-3000:]}")
    return work / "out"


@pytest.fixture(scope="session")
def service(graph, tmp_path_factory):
    """valhalla_service on a free local port, serving the test graph."""
    config = json.loads((graph / "valhalla.json").read_text())
    run = tmp_path_factory.mktemp("service")
    port = _free_port()
    config["httpd"]["service"]["listen"] = f"tcp://127.0.0.1:{port}"
    config["httpd"]["service"]["loopback"] = f"ipc://{run}/loopback"
    config["httpd"]["service"]["interrupt"] = f"ipc://{run}/interrupt"
    # The test network is tiny; the default (50 reachable nodes) would refuse
    # to snap to the Rodrigues road, which has 3 nodes.
    config["loki"]["service_defaults"]["minimum_reachability"] = 1
    cfg_path = run / "valhalla.json"
    cfg_path.write_text(json.dumps(config))
    exe = shutil.which("valhalla_service", path=_tool_path())
    log = open(run / "service.log", "w")
    proc = subprocess.Popen([exe, str(cfg_path), "2"], stdout=log, stderr=subprocess.STDOUT,
                            env=dict(os.environ, PATH=_tool_path()))
    client = ValhallaHttp(f"http://127.0.0.1:{port}")
    deadline = time.time() + 20
    while True:
        try:
            client.status()
            break
        except OSError:
            if time.time() > deadline or proc.poll() is not None:
                proc.kill()
                raise RuntimeError((run / "service.log").read_text()[-2000:])
            time.sleep(0.2)
    yield client
    proc.terminate()
    try:
        proc.wait(timeout=10)
    except subprocess.TimeoutExpired:
        proc.kill()
    log.close()


@pytest.fixture
def live_traffic(graph):
    """The traffic.tar the service has mapped; every slot is cleared afterwards."""
    from mu_routing.traffic import TrafficFile

    tf = TrafficFile(graph / "traffic.tar")
    tf.replace_all({})
    yield tf
    tf.replace_all({})
    tf.close()


# --- helpers ------------------------------------------------------------------

def loc(points, key: str) -> dict:
    lat, lon = points[key]
    return {"lat": lat, "lon": lon}


def drive(points, keys: list[str], speed_kph: float, t0: float, every_s: float = 3.0) -> list[dict]:
    """GPS points along the nodes in `keys` at a steady speed, one every `every_s` seconds."""
    m_lat = 110_574.0
    out, t = [], t0
    for k1, k2 in zip(keys, keys[1:]):
        (la1, lo1), (la2, lo2) = points[k1], points[k2]
        m_lon = 111_320.0 * math.cos(math.radians((la1 + la2) / 2))
        dist = math.hypot((la2 - la1) * m_lat, (lo2 - lo1) * m_lon)
        steps = max(1, int(dist / (speed_kph / 3.6 * every_s)))
        for i in range(steps):
            f = i / steps
            out.append({"lat": la1 + (la2 - la1) * f, "lon": lo1 + (lo2 - lo1) * f, "t": t})
            t += dist / steps / (speed_kph / 3.6)
    lat, lon = points[keys[-1]]
    out.append({"lat": lat, "lon": lon, "t": t})
    return out


def route_edges(client: ValhallaHttp, route: dict) -> list[dict]:
    """Edges of a native-format route, from trace_attributes on its shape (edge walk)."""
    edges = []
    for leg in route["trip"]["legs"]:
        # Routes that use live speeds can repeat a vertex where two edges meet;
        # edge_walk needs each vertex once.
        shape = []
        for lat, lon in decode_polyline(leg["shape"]):
            if not shape or shape[-1] != {"lat": lat, "lon": lon}:
                shape.append({"lat": lat, "lon": lon})
        res = client.trace_attributes({
            "shape": shape,
            "shape_match": "edge_walk",
            "costing": "auto",
            "filters": {"attributes": ["edge.id", "edge.names", "edge.drive_on_right",
                                       "edge.road_class", "edge.length"], "action": "include"},
        })
        edges += res["edges"]
    return edges


def edge_names(client: ValhallaHttp, route: dict) -> set[str]:
    return {n for e in route_edges(client, route) for n in e.get("names", [])}
