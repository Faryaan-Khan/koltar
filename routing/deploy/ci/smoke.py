"""Smoke test of a running routing server with the real Mauritius data.

Usage: python3 -I deploy/ci/smoke.py http://127.0.0.1:8080
Reads ROUTING_INGEST_TOKEN from the environment for the speeds check (skipped when unset).
Prints one line per check and exits 1 if any failed.
"""

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

PORT_LOUIS = {"lat": -20.1609, "lon": 57.4989}
EBENE = {"lat": -20.2441, "lon": 57.4893}
PORT_MATHURIN = {"lat": -19.6833, "lon": 63.4200}
RODRIGUES_AIRPORT = {"lat": -19.7577, "lon": 63.3610}

failures = []


def call(base, method, path, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(base + path, data=data, method=method, headers=headers or {})
    if data is not None:
        request.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, dict(response.headers), json.load(response)
    except urllib.error.HTTPError as exc:
        return exc.code, dict(exc.headers), json.load(exc)


def check(name, ok, detail=""):
    print(f"{'ok  ' if ok else 'FAIL'} {name}{' - ' + detail if detail else ''}")
    if not ok:
        failures.append(name)


def main(base):
    status, _, health = call(base, "GET", "/health")
    check("health", status == 200 and health.get("valhalla") == "ok" and health.get("photon") == "ok", json.dumps(health))

    body = {"locations": [PORT_LOUIS, EBENE], "costing": "auto", "language": "fr-FR", "format": "osrm",
            "banner_instructions": True, "voice_instructions": True, "alternates": 2}
    status, headers, route = call(base, "POST", "/route", body)
    ok = status == 200 and route.get("code") == "Ok"
    distance = route["routes"][0]["distance"] if ok else 0
    check("Port Louis to Ebène (osrm, fr)", ok and 8_000 < distance < 25_000, f"{distance / 1000:.1f} km")
    if ok:
        steps = route["routes"][0]["legs"][0]["steps"]
        check("driving on the left", all(s.get("driving_side") == "left" for s in steps))
        check("French voice", route["routes"][0].get("voiceLocale") == "fr-FR")
    check("X-Closures-Applied header", "X-Closures-Applied" in headers)

    status, _, route = call(base, "POST", "/route", {"locations": [EBENE, PORT_LOUIS], "costing": "auto", "language": "en"})
    check("Ebène to Port Louis (valhalla json, en-GB)", status == 200 and route.get("trip", {}).get("language") == "en-GB")

    status, _, route = call(base, "POST", "/route", {"locations": [PORT_MATHURIN, RODRIGUES_AIRPORT], "costing": "auto"})
    check("Rodrigues: Port Mathurin to the airport", status == 200 and route.get("trip", {}).get("status") == 0)

    status, _, route = call(base, "POST", "/route", {"locations": [PORT_LOUIS, PORT_MATHURIN], "costing": "auto"})
    check("different islands", status == 400 and route.get("reason") == "different_islands")

    status, _, found = call(base, "GET", "/search?" + urllib.parse.urlencode({"q": "caudan", "lang": "fr"}))
    check("search caudan", status == 200 and bool(found.get("features")))
    status, _, found = call(base, "GET", "/search?" + urllib.parse.urlencode({"q": "port mathurin", "island": "rod"}))
    check("search Port Mathurin on Rodrigues", status == 200 and any(f["properties"]["island"] == "rod" for f in found.get("features", [])))
    status, _, found = call(base, "GET", "/reverse?lat=-20.1609&lon=57.4989&lang=fr")
    check("reverse in Port Louis", status == 200 and bool(found.get("features")))

    status, _, _ = call(base, "POST", "/internal/speeds", {"traces": []})
    check("speeds refused without token", status in (401, 503))
    token = os.environ.get("ROUTING_INGEST_TOKEN")
    if token:
        trace = {"points": [{"lat": -20.2441, "lon": 57.4893, "t": 1767052800}, {"lat": -20.2450, "lon": 57.4901, "t": 1767052806}]}
        status, _, answer = call(base, "POST", "/internal/speeds", {"traces": [trace]}, {"Authorization": f"Bearer {token}"})
        check("speeds accepted with token", status == 202 and answer == {"accepted": 1})

    print(f"\n{len(failures)} failed" if failures else "\nall checks passed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1].rstrip("/")))
