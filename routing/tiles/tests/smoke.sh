#!/usr/bin/env bash
# End-to-end test of the tile build on the small synthetic extract in
# tiles/tests/fixtures/sample.osm (a few roads, a roundabout, the Metro line,
# the Rodrigues ferry, a river, a district boundary, places with English and
# French names).
#
# Needs Java 21, Python 3 with osmium and pyshp, and network access to
# download Planetiler (or PLANETILER_JAR pointing at a local jar).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TEST="$ROOT/build/test-tiles"
PYTHON="${PYTHON:-python3}"

rm -rf "$TEST"
mkdir -p "$TEST"
"$PYTHON" "$ROOT/tiles/tests/osm_to_pbf.py" "$ROOT/tiles/tests/fixtures/sample.osm" "$TEST/sample.osm.pbf"
"$PYTHON" "$ROOT/tiles/tests/make_land.py" "$TEST/land.zip"

"$ROOT/tiles/build.sh" --input "$TEST/sample.osm.pbf" --land "$TEST/land.zip" --out "$TEST/out"

# The fixture has these on top of what build.sh already checks.
"$PYTHON" -I "$ROOT/tiles/scripts/check_pmtiles.py" "$TEST/out/mauritius.pmtiles" \
  --layers earth,water,landuse,buildings,roads,boundaries,transit,pois,places --only-protomaps \
  --expect roads.ref=B28 --expect roads.roundabout --expect roads.bridge \
  --expect transit.kind=light_rail --expect transit.kind=ferry \
  --expect pois.station=light_rail --expect pois.kind=speed_camera \
  --expect places.name:en=Port\ Louis --expect landuse.crop=sugarcane --expect water.kind=reef \
  --expect water.kind=river --expect boundaries.kind=county
"$PYTHON" -I "$ROOT/tiles/scripts/check_pmtiles.py" "$TEST/out/rodrigues.pmtiles" \
  --layers earth,roads,transit,places,landuse \
  --expect transit.kind=ferry --expect places.name:fr=Port-Mathurin
echo "smoke test passed"
