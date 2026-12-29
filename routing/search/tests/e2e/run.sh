#!/usr/bin/env bash
# End-to-end check of build.sh and the Dockerfile without the real Photon or index:
# a stand-in jar and a tiny index are served from file:// URLs.
# Needs: javac/jar (JDK 21), docker, python3.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SEARCH="$(cd "$HERE/../.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

mkdir -p "$WORK/classes" "$WORK/index/photon_data" "$WORK/build"
javac --release 21 -d "$WORK/classes" "$HERE/StubPhoton.java"
jar --create --file "$WORK/photon.jar" --main-class StubPhoton -C "$WORK/classes" .
cp "$HERE/features.json" "$WORK/index/photon_data/features.json"
tar -cjf "$WORK/photon-db-mu-latest.tar.bz2" -C "$WORK/index" photon_data
(cd "$WORK" && md5sum photon-db-mu-latest.tar.bz2 > photon-db-mu-latest.tar.bz2.md5)

export PHOTON_JAR_URL="file://$WORK/photon.jar"
export PHOTON_JAR_SHA256="$(sha256sum "$WORK/photon.jar" | cut -d' ' -f1)"
export PHOTON_DB_URL="file://$WORK/photon-db-mu-latest.tar.bz2"
export BUILD_DIR="$WORK/build"
export IMAGE="mu-photon:e2e"
export PORT="${PORT:-23222}"
export ALIASES_OUT="$WORK/aliases.json"

"$SEARCH/build.sh" all

python3 - "$BUILD_DIR/local-names.resolved.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[1], encoding="utf-8"))
resolved = {p["alias"]: p["osm_id"] for p in data["places"]}
assert resolved["SSR International Airport"] == 9006, resolved
assert resolved["Grand Bay"] == 9007, resolved
assert resolved["Caudan"] == 9010, resolved
print(f"e2e ok: {len(resolved)} local names resolved, {len(data['unresolved'])} left for review")
PY

python3 - "$ALIASES_OUT" <<'PY'
import json, sys
entries = json.load(open(sys.argv[1], encoding="utf-8"))
assert entries and all(list(e) == ["id", "names", "aliases", "lat", "lng", "kind"] for e in entries), entries
ids = {e["id"] for e in entries}
assert "ssr-international-airport" in ids, ids
print(f"e2e ok: {len(entries)} places in aliases.json")
PY
docker image rm "$IMAGE" > /dev/null
