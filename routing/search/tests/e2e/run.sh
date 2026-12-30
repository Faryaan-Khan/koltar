#!/usr/bin/env bash
# End-to-end check of build.sh and the Dockerfile without the real Photon or export
# server: a stand-in jar (StubPhoton.java) and a tiny JSON dump are served from
# file:// URLs, and `build.sh all` runs every step against them.
# Needs: javac/jar (JDK 21), docker, python3.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SEARCH="$(cd "$HERE/../.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

mkdir -p "$WORK/classes" "$WORK/dump" "$WORK/build"
javac --release 21 -d "$WORK/classes" "$HERE/StubPhoton.java"
jar --create --file "$WORK/photon.jar" --main-class StubPhoton -C "$WORK/classes" .

# A small dump in Photon's JSON dump format 0.1.0, made from features.json, with
# one place in another country that the import must leave out.
python3 -I - "$HERE/features.json" "$WORK/dump/photon-dump-test-1.3-latest.jsonl" <<'PY'
import json, sys
features = json.load(open(sys.argv[1], encoding="utf-8"))["features"]
lines = [
    {"type": "NominatimDumpFile", "content": {"version": "0.1.0", "generator": "e2e",
                                              "data_timestamp": "2026-01-01T00:00:00+00:00"}},
    {"type": "CountryInfo", "content": [{"country_code": "mu", "name": {"name": "Mauritius", "name:fr": "Maurice"}}]},
]
for f in features:
    p = f["properties"]
    place = {"place_id": p["osm_id"], "object_type": p["osm_type"], "object_id": p["osm_id"],
             "osm_key": p["osm_key"], "osm_value": p["osm_value"], "address_type": "other",
             "importance": 0.3, "name": {"name": p["name"]}, "country_code": p["countrycode"].lower(),
             "centroid": f["geometry"]["coordinates"]}
    if p.get("city"):
        place["address"] = {"city": p["city"]}
    lines.append({"type": "Place", "content": [place]})
lines.append({"type": "Place", "content": [{"place_id": 1, "object_type": "N", "object_id": 1,
              "osm_key": "place", "osm_value": "city", "name": {"name": "Saint-Denis"},
              "country_code": "re", "centroid": [55.45, -20.88]}]})
with open(sys.argv[2], "w", encoding="utf-8") as out:
    for obj in lines:
        out.write(json.dumps(obj, ensure_ascii=False, separators=(",", ":")) + "\n")
PY

export PHOTON_JAR_URL="file://$WORK/photon.jar"
export PHOTON_JAR_SHA256="$(sha256sum "$WORK/photon.jar" | cut -d' ' -f1)"
export PHOTON_DUMP_URL="file://$WORK/dump/photon-dump-test-1.3-latest.jsonl"
export BUILD_DIR="$WORK/build"
export IMAGE="mu-photon:e2e"
export PORT="${PORT:-23222}"
export ALIASES_OUT="$WORK/aliases.json"

"$SEARCH/build.sh" all

python3 -I - "$BUILD_DIR/local-names.resolved.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[1], encoding="utf-8"))
resolved = {p["alias"]: p["osm_id"] for p in data["places"]}
assert resolved["SSR International Airport"] == 9006, resolved
assert resolved["Grand Bay"] == 9007, resolved
assert resolved["Caudan"] == 9010, resolved
print(f"e2e ok: {len(resolved)} local names resolved, {len(data['unresolved'])} left for review")
PY

python3 -I - "$ALIASES_OUT" <<'PY'
import json, sys
entries = json.load(open(sys.argv[1], encoding="utf-8"))
assert entries and all(list(e) == ["id", "names", "aliases", "lat", "lng", "kind"] for e in entries), entries
ids = {e["id"] for e in entries}
assert "ssr-international-airport" in ids, ids
print(f"e2e ok: {len(entries)} places in aliases.json")
PY

python3 -I - "$BUILD_DIR/context" "$ALIASES_OUT" <<'PY'
import json, sys
from pathlib import Path
context = Path(sys.argv[1])
info = dict(line.split("=", 1) for line in (context / "DATA_INFO").read_text().splitlines())
entries = json.load(open(sys.argv[2], encoding="utf-8"))
assert info["photon_version"] and info["dump_sha256"], info
assert int(info["aliases"]) == len(entries), (info, len(entries))
index = (context / "photon_data" / "features.json").read_text(encoding="utf-8")
assert '"countrycode": "RE"' not in index, "the import kept a place outside country code mu"
assert index.count('"osm_key": "koltar"') == len(entries), "alias places missing from the index"
assert not (context.parent / "dump").exists(), "the dump was not removed after the last import"
locks = sorted(str(p.relative_to(context)) for p in (context / "photon_data").rglob("*.lock"))
assert not locks, f"lock files left in the image context: {locks}"
print(f"e2e ok: index holds {len(entries)} alias places and no other country")
PY
# The smoke step's container is started with --rm and may still be on its way out, so remove
# any container left on the image before the image itself.
docker ps -aq --filter "ancestor=$IMAGE" | xargs -r docker rm -f > /dev/null
docker image rm "$IMAGE" > /dev/null
