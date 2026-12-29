#!/usr/bin/env bash
# Build the Valhalla routing graph for Mauritius (main island + Rodrigues).
#
# Usage: valhalla/build.sh <country.osm.pbf> [output dir]
#
# Output dir (default: build/valhalla) gets:
#   valhalla.json        server config (paths are absolute)
#   admins.sqlite        country boundaries; Valhalla reads driving side and
#                        default names from it, so it must come from the same file
#   valhalla_tiles/      routing tiles (removed after packing unless KEEP_TILE_DIR=1)
#   valhalla_tiles.tar   packed tiles, memory-mapped by the server
#   traffic.tar          live speed file, one 8-byte slot per directed edge
#   timezones.sqlite     only when TIMEZONES=1 (needs valhalla_build_timezones)
#
# The exclude_polygons limits are raised (1000 km of perimeter, 20000 vertices)
# because every active closure and flood is sent with each route request.
#
# Environment:
#   VALHALLA_BIN   directory with the valhalla_* tools (default: whatever is on PATH)
#   JOBS           build threads (default: all cores)
#   TIMEZONES=1    also build the timezone database. Mauritius has one zone
#                  (UTC+4, no daylight saving) so this is optional.
#   KEEP_TILE_DIR=1  keep the unpacked tile directory
set -euo pipefail

if [[ $# -lt 1 || ! -f "$1" ]]; then
  echo "usage: $0 <country.osm.pbf> [output dir]" >&2
  exit 2
fi

PBF="$(realpath "$1")"
OUT="$(realpath -m "${2:-build/valhalla}")"
JOBS="${JOBS:-$(nproc)}"
if [[ -n "${VALHALLA_BIN:-}" ]]; then
  export PATH="$VALHALLA_BIN:$PATH"
fi

for tool in valhalla_build_config valhalla_build_admins valhalla_build_tiles valhalla_build_extract; do
  command -v "$tool" >/dev/null || { echo "missing $tool (set VALHALLA_BIN)" >&2; exit 1; }
done

mkdir -p "$OUT"
rm -rf "$OUT/valhalla_tiles"
rm -f "$OUT/valhalla_tiles.tar" "$OUT/traffic.tar" "$OUT/admins.sqlite" "$OUT/timezones.sqlite"
mkdir -p "$OUT/valhalla_tiles"

echo "==> config"
valhalla_build_config \
  --mjolnir-tile-dir "$OUT/valhalla_tiles" \
  --mjolnir-tile-extract "$OUT/valhalla_tiles.tar" \
  --mjolnir-traffic-extract "$OUT/traffic.tar" \
  --mjolnir-admin "$OUT/admins.sqlite" \
  --mjolnir-concurrency "$JOBS" \
  --service-limits-max-exclude-polygons-length 1000000 \
  --service-limits-max-exclude-polygons-vertices 20000 \
  --mjolnir-timezone "$OUT/timezones.sqlite" \
  > "$OUT/valhalla.json"

if [[ "${TIMEZONES:-0}" == "1" ]]; then
  echo "==> timezones"
  command -v valhalla_build_timezones >/dev/null || { echo "missing valhalla_build_timezones" >&2; exit 1; }
  valhalla_build_timezones > "$OUT/timezones.sqlite"
fi

echo "==> admins"
valhalla_build_admins -c "$OUT/valhalla.json" "$PBF"

echo "==> tiles"
valhalla_build_tiles -c "$OUT/valhalla.json" -j "$JOBS" "$PBF"

echo "==> tile and traffic archives"
valhalla_build_extract -c "$OUT/valhalla.json" --with-traffic --overwrite

if [[ "${KEEP_TILE_DIR:-0}" != "1" ]]; then
  rm -rf "$OUT/valhalla_tiles"
fi

echo "==> done"
du -sh "$OUT"/valhalla_tiles.tar "$OUT"/traffic.tar "$OUT"/admins.sqlite
