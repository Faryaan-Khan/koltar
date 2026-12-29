"""Capture a real gateway answer for the App's route parsing tests.

Builds the synthetic test network (test/network), serves it with valhalla_service, puts the
gateway in front, sends docs/reference-requests/route-auto-en-GB.json with its locations moved
onto the test network (A to E_END, standing in for Port Louis to Mahébourg) and writes the
answer to test/fixtures/route-port-louis-mahebourg.osrm.json.

    VALHALLA_BIN=/path/to/valhalla/bin python3 test/fixtures/capture_route.py
"""
from __future__ import annotations

import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "test" / "network"), str(ROOT / "valhalla"), str(ROOT / "gateway"), str(ROOT / "search")]

import make_network  # noqa: E402

OUT = ROOT / "test" / "fixtures" / "route-port-louis-mahebourg.osrm.json"
REQUEST = ROOT / "docs" / "reference-requests" / "route-auto-en-GB.json"


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def wait_for(url: str, proc: subprocess.Popen, log: Path) -> None:
    deadline = time.time() + 30
    while True:
        try:
            urllib.request.urlopen(url, timeout=2).read()
            return
        except urllib.error.HTTPError:
            return  # it answers; /health is 503 while the search index is not running
        except OSError:
            if time.time() > deadline or proc.poll() is not None:
                raise RuntimeError(log.read_text()[-2000:])
            time.sleep(0.2)


def main() -> int:
    tools = os.environ.get("VALHALLA_BIN", "")
    env = dict(os.environ, PATH=(tools + os.pathsep if tools else "") + os.environ["PATH"], JOBS="2")
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        pbf = work / "mauritius-test.osm.pbf"
        py = str(Path(tools) / "python3") if tools and (Path(tools) / "python3").exists() else sys.executable
        subprocess.run([py, str(ROOT / "test/network/to_pbf.py"), str(ROOT / "test/network/mauritius-test.osm"),
                        str(pbf)], check=True, env=env)
        subprocess.run(["bash", str(ROOT / "valhalla/build.sh"), str(pbf), str(work / "out")], check=True,
                       env=env, stdout=subprocess.DEVNULL)

        config = json.loads((work / "out/valhalla.json").read_text())
        vport, gport = free_port(), free_port()
        config["httpd"]["service"].update(listen=f"tcp://127.0.0.1:{vport}", loopback=f"ipc://{tmp}/loopback",
                                          interrupt=f"ipc://{tmp}/interrupt")
        config["loki"]["service_defaults"]["minimum_reachability"] = 1
        (work / "service.json").write_text(json.dumps(config))
        vlog, glog = work / "valhalla.log", work / "gateway.log"
        valhalla = subprocess.Popen([shutil.which("valhalla_service", path=env["PATH"]), str(work / "service.json"), "1"],
                                    stdout=open(vlog, "w"), stderr=subprocess.STDOUT, env=env)
        gateway = None
        try:
            wait_for(f"http://127.0.0.1:{vport}/status", valhalla, vlog)
            genv = dict(env, PORT=str(gport), VALHALLA_URL=f"http://127.0.0.1:{vport}",
                        PHOTON_URL="http://127.0.0.1:9", PYTHONPATH=os.pathsep.join(sys.path[:4]))
            genv.pop("API_URL", None)
            genv.pop("BACKEND_URL", None)
            gateway = subprocess.Popen([sys.executable, "-m", "mu_gateway"], stdout=open(glog, "w"),
                                       stderr=subprocess.STDOUT, env=genv)
            wait_for(f"http://127.0.0.1:{gport}/health", gateway, glog)

            request = json.loads(REQUEST.read_text())
            points = make_network.points()
            request["locations"] = [{"lat": points[k][0], "lon": points[k][1], "type": "break"} for k in ("A", "E_END")]
            req = urllib.request.Request(f"http://127.0.0.1:{gport}/route", data=json.dumps(request).encode(),
                                         headers={"Content-Type": "application/json"}, method="POST")
            with urllib.request.urlopen(req, timeout=20) as resp:
                answer = json.loads(resp.read())
        finally:
            for proc in (gateway, valhalla):
                if proc is not None:
                    proc.terminate()
                    proc.wait(timeout=10)

    steps = answer["routes"][0]["legs"][0]["steps"]
    assert all("bannerInstructions" in s for s in steps) and any(s.get("voiceInstructions") for s in steps)
    OUT.write_text(json.dumps(answer, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {OUT.relative_to(ROOT)} ({len(steps)} steps)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
