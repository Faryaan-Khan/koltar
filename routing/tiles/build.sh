#!/usr/bin/env bash
# Build the Mauritius (mu) and Rodrigues (rod) basemap packs from an
# OpenStreetMap extract with Planetiler and tiles/schema/basemap.yml.
# Packs are named after the island: mauritius.pmtiles and rodrigues.pmtiles.
#
# Usage: tiles/build.sh [options]
#   -i, --input FILE     country extract (.osm.pbf)   [data/osm/mauritius-latest.osm.pbf]
#   -l, --land FILE      OSM land polygons zip        [data/osm/land-polygons-split-3857.zip]
#   -o, --out DIR        output folder                [build/tiles]
#       --island NAME    mu, rod or all               [all]
#       --download       fetch the extract and the land polygons when missing
#       --no-check       skip tiles/scripts/check_pmtiles.py
#       --version DATE   data version for the manifest, YYYY-MM-DD
#                        [date of the extract's replication timestamp]
#       --manifest FILE  where to write the manifest  [tiles/manifest.json]
#   -h, --help
#
# Environment:
#   PLANETILER_VERSION   Planetiler release to use              [0.10.2]
#   PLANETILER_JAR       use this jar instead of downloading one
#   PLANETILER_SHA256    expected SHA-256 of the downloaded jar (checked when set)
#   JAVA_OPTS            JVM options                            [-Xmx2g]
#   PYTHON               Python 3 for the checks                [python3]
#
# Outputs <out>/mauritius.pmtiles and <out>/rodrigues.pmtiles plus a JSON summary
# of each (<out>/mauritius.json, <out>/rodrigues.json). With --island all it also
# writes the manifest the app reads (tiles/scripts/make_manifest.py); its URLs
# are placeholders that the release step fills in.
# Agaléga and St Brandon are outside both boxes and are left out.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SCHEMA="$ROOT/tiles/schema/basemap.yml"
CHECK="$ROOT/tiles/scripts/check_pmtiles.py"
MANIFEST_TOOL="$ROOT/tiles/scripts/make_manifest.py"

GEOFABRIK_URL="https://download.geofabrik.de/africa/mauritius-latest.osm.pbf"
LAND_URL="https://osmdata.openstreetmap.de/download/land-polygons-split-3857.zip"

PLANETILER_VERSION="${PLANETILER_VERSION:-0.10.2}"
JAVA_OPTS="${JAVA_OPTS:--Xmx2g}"
PYTHON="${PYTHON:-python3}"

INPUT="$ROOT/data/osm/mauritius-latest.osm.pbf"
LAND="$ROOT/data/osm/land-polygons-split-3857.zip"
OUT="$ROOT/build/tiles"
ISLAND="all"
DOWNLOAD=0
RUN_CHECK=1
VERSION=""
MANIFEST="$ROOT/tiles/manifest.json"

# Generous boxes around each island and its offshore islets (min_lon,min_lat,max_lon,max_lat).
# mu covers Round Island and Serpent Island in the north and Île aux Aigrettes in the south east.
declare -A FILE=(
  [mu]="mauritius"
  [rod]="rodrigues"
)
declare -A BOUNDS=(
  [mu]="57.20,-20.62,57.90,-19.75"
  [rod]="63.20,-19.90,63.60,-19.55"
)
# Layers each pack must contain, and values the app relies on. Every layer name
# must be one of the Protomaps basemap v4 set (checked with --only-protomaps).
declare -A LAYERS=(
  [mu]="earth,water,landuse,roads,transit,pois,places"
  [rod]="earth,roads,places"
)
declare -A EXPECT=(
  [mu]="--expect roads.ref=M1 --expect places.name:fr"
  [rod]="--expect places.name"
)

usage() { sed -n '2,/^[^#]/{/^#/s/^# \{0,1\}//p;}' "$0"; }
log() { printf '[tiles] %s\n' "$*" >&2; }
die() { printf '[tiles] error: %s\n' "$*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    -i|--input) INPUT="$2"; shift 2 ;;
    -l|--land) LAND="$2"; shift 2 ;;
    -o|--out) OUT="$2"; shift 2 ;;
    --island) ISLAND="$2"; shift 2 ;;
    --download) DOWNLOAD=1; shift ;;
    --no-check) RUN_CHECK=0; shift ;;
    --version) VERSION="$2"; shift 2 ;;
    --manifest) MANIFEST="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; die "unknown option: $1" ;;
  esac
done

case "$ISLAND" in
  all) ISLANDS=(mu rod) ;;
  mu|rod) ISLANDS=("$ISLAND") ;;
  *) die "--island must be mu, rod or all" ;;
esac

command -v java >/dev/null || die "Java 21 or newer is needed (java not found)"
java_major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n1)"
[[ -n "$java_major" && "$java_major" -ge 21 ]] || die "Java 21 or newer is needed (found ${java_major:-unknown})"

# Fetch a file into its own folder. Downloads land next to nothing else.
fetch() {
  local url="$1" dest="$2"
  mkdir -p "$(dirname "$dest")"
  log "downloading $url"
  curl --fail --location --retry 3 --retry-delay 5 --silent --show-error -o "$dest.part" "$url"
  mv "$dest.part" "$dest"
}

if [[ ! -s "$INPUT" ]]; then
  [[ "$DOWNLOAD" -eq 1 ]] || die "extract not found: $INPUT (pass --download or --input FILE)"
  fetch "$GEOFABRIK_URL" "$INPUT"
fi
if [[ ! -s "$LAND" ]]; then
  [[ "$DOWNLOAD" -eq 1 ]] || die "land polygons not found: $LAND (pass --download or --land FILE)"
  fetch "$LAND_URL" "$LAND"
fi

JAR="${PLANETILER_JAR:-}"
if [[ -z "$JAR" ]]; then
  JAR="$ROOT/build/cache/planetiler-$PLANETILER_VERSION.jar"
  if [[ ! -s "$JAR" ]]; then
    fetch "https://github.com/onthegomap/planetiler/releases/download/v$PLANETILER_VERSION/planetiler.jar" "$JAR"
  fi
fi
[[ -s "$JAR" ]] || die "Planetiler jar not found: $JAR"
jar_sha="$(sha256sum "$JAR" | cut -d' ' -f1)"
if [[ -n "${PLANETILER_SHA256:-}" && "$jar_sha" != "$PLANETILER_SHA256" ]]; then
  die "Planetiler jar checksum $jar_sha does not match PLANETILER_SHA256"
fi
log "Planetiler $PLANETILER_VERSION ($jar_sha)"

mkdir -p "$OUT"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/tiles.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

for island in "${ISLANDS[@]}"; do
  target="$OUT/${FILE[$island]}.pmtiles"
  log "building $island (${BOUNDS[$island]}) -> $target"
  # shellcheck disable=SC2086
  java $JAVA_OPTS -jar "$JAR" generate-custom \
    --schema="$SCHEMA" \
    --osm_path="$INPUT" \
    --land_path="$LAND" \
    --bounds="${BOUNDS[$island]}" \
    --maxzoom=14 \
    --output="$target" \
    --tmpdir="$WORK/$island" \
    --force

  [[ -s "$target" ]] || die "$target was not written"
  if [[ "$RUN_CHECK" -eq 1 ]]; then
    # shellcheck disable=SC2086
    "$PYTHON" -I "$CHECK" "$target" \
      --bbox "${BOUNDS[$island]}" \
      --layers "${LAYERS[$island]}" \
      --only-protomaps \
      ${EXPECT[$island]} \
      --summary "$OUT/${FILE[$island]}.json"
  fi
done

if [[ "$ISLAND" == "all" ]]; then
  if [[ -n "$VERSION" ]]; then
    "$PYTHON" -I "$MANIFEST_TOOL" build --packs "$OUT" --version "$VERSION" --out "$MANIFEST"
  else
    "$PYTHON" -I "$MANIFEST_TOOL" build --packs "$OUT" --osm-pbf "$INPUT" --out "$MANIFEST"
  fi
fi

ls -l "$OUT"/*.pmtiles >&2
