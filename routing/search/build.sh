#!/usr/bin/env bash
# Builds the Photon search image for Mauritius and Rodrigues.
#
#   ./build.sh fetch     download Photon and the Mauritius search index into build/context
#   ./build.sh image     docker build the image from build/context
#   ./build.sh check     run the image, try sample queries, resolve local-names.csv
#                        and write the app's alias list (data/aliases.json)
#   ./build.sh all       the three steps above
#   ./build.sh import    rebuild build/context/photon_data from a Photon JSON dump
#                        plus data/aliases.json (run after check, then image again)
#
# Settings (environment variables):
#   PHOTON_VERSION     Photon release; must match the index format (default 0.7.0)
#   PHOTON_JAR_URL     where to get photon.jar
#   PHOTON_JAR_SHA256  expected checksum of photon.jar (strongly recommended in CI)
#   PHOTON_DB_URL      per-country Photon index for country code mu
#   IMAGE              image tag (default mu-photon:local)
#   PORT               host port for `check` (default 2322)
#   ALIASES_OUT        alias list for the app (default ../data/aliases.json)
#   PHOTON_DUMP_URL    Photon JSON dump (.jsonl.zst) covering Mauritius, for `import`
#   PHOTON_DUMP_SHA256 expected checksum of that dump (checked when set)
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="${BUILD_DIR:-$HERE/build}"
COUNTRY=mu
PHOTON_VERSION="${PHOTON_VERSION:-0.7.0}"
PHOTON_JAR_URL="${PHOTON_JAR_URL:-https://github.com/komoot/photon/releases/download/${PHOTON_VERSION}/photon-${PHOTON_VERSION}.jar}"
PHOTON_JAR_SHA256="${PHOTON_JAR_SHA256:-}"
PHOTON_DB_URL="${PHOTON_DB_URL:-https://download1.graphhopper.com/public/extracts/by-country-code/${COUNTRY}/photon-db-${COUNTRY}-latest.tar.bz2}"
IMAGE="${IMAGE:-mu-photon:local}"
PORT="${PORT:-2322}"
ALIASES_OUT="${ALIASES_OUT:-$HERE/../data/aliases.json}"
CONTAINER="mu-photon-check-$$"

log() { printf '\n== %s\n' "$*"; }
die() { printf 'error: %s\n' "$*" >&2; exit 1; }

fresh_dir() {
  rm -rf "$1"
  mkdir -p "$1"
}

fetch() {
  local download="$BUILD_DIR/download" extract="$BUILD_DIR/extract" context="$BUILD_DIR/context"
  fresh_dir "$download"

  log "Photon $PHOTON_VERSION"
  curl -fsSL --retry 3 -o "$download/photon.jar" "$PHOTON_JAR_URL"
  local jar_sha
  jar_sha="$(sha256sum "$download/photon.jar" | cut -d' ' -f1)"
  if [[ -n "$PHOTON_JAR_SHA256" ]]; then
    [[ "$jar_sha" == "$PHOTON_JAR_SHA256" ]] || die "photon.jar checksum $jar_sha does not match PHOTON_JAR_SHA256"
  else
    echo "photon.jar sha256 $jar_sha (set PHOTON_JAR_SHA256 to pin it)"
  fi

  log "Search index for country code $COUNTRY"
  curl -fSL --retry 3 -o "$download/photon-db.tar.bz2" "$PHOTON_DB_URL"
  if curl -fsSL --retry 3 -o "$download/photon-db.tar.bz2.md5" "$PHOTON_DB_URL.md5"; then
    local want got
    want="$(cut -d' ' -f1 < "$download/photon-db.tar.bz2.md5")"
    got="$(md5sum "$download/photon-db.tar.bz2" | cut -d' ' -f1)"
    [[ "$want" == "$got" ]] || die "index checksum $got does not match published $want"
    echo "index md5 ok"
  else
    echo "no published checksum for the index; continuing"
  fi

  # Only plain paths under photon_data/ may come out of the archive.
  tar -tjf "$download/photon-db.tar.bz2" > "$download/listing.txt"
  if grep -Ev '^photon_data(/|$)' "$download/listing.txt" > /dev/null; then
    die "index archive has entries outside photon_data/"
  fi
  if grep -E '(^|/)\.\.(/|$)' "$download/listing.txt" > /dev/null; then
    die "index archive has .. in a path"
  fi
  fresh_dir "$extract"
  tar -xjf "$download/photon-db.tar.bz2" -C "$extract" --no-same-owner --no-same-permissions

  fresh_dir "$context"
  mv "$download/photon.jar" "$context/photon.jar"
  mv "$extract/photon_data" "$context/photon_data"
  cat > "$context/DATA_INFO" <<INFO
photon_version=$PHOTON_VERSION
photon_jar_sha256=$jar_sha
index_url=$PHOTON_DB_URL
fetched_at=$(date -u +%Y-%m-%dT%H:%M:%SZ)
INFO
  rm -rf "$download" "$extract"
  du -sh "$context/photon_data" | sed 's/^/index size on disk: /'
}

image() {
  [[ -f "$BUILD_DIR/context/photon.jar" ]] || die "run ./build.sh fetch first"
  log "docker build $IMAGE"
  docker build -f "$HERE/Dockerfile" --build-arg "PHOTON_VERSION=$PHOTON_VERSION" -t "$IMAGE" "$BUILD_DIR/context"
  docker image inspect "$IMAGE" --format 'image size: {{.Size}} bytes'
}

has_results() {
  python3 -I -c 'import json, sys; sys.exit(0 if json.load(sys.stdin).get("features") else 1)'
}

check() {
  log "Starting $IMAGE on port $PORT"
  docker run -d --rm --name "$CONTAINER" -p "127.0.0.1:$PORT:2322" "$IMAGE" > /dev/null
  trap 'docker stop "$CONTAINER" > /dev/null 2>&1 || true' EXIT

  local base="http://127.0.0.1:$PORT" ready=0
  for _ in $(seq 1 90); do
    if curl -fsS --noproxy 127.0.0.1 "$base/api?q=port+louis&limit=1" > /dev/null 2>&1; then
      ready=1
      break
    fi
    sleep 2
  done
  if [[ "$ready" != 1 ]]; then
    docker logs "$CONTAINER" | tail -50
    die "Photon did not answer within 180 s"
  fi
  docker stats --no-stream --format 'memory in use: {{.MemUsage}}' "$CONTAINER"

  log "Sample queries"
  local failed=0 query
  for query in \
    "api?q=port+louis&lang=en" \
    "api?q=curepipe&lang=fr" \
    "api?q=ebene&lang=en" \
    "api?q=riviere+du+rempart&lang=fr" \
    "api?q=port+mathurin&lang=en" \
    "reverse?lat=-20.16&lon=57.50&lang=fr"; do
    if curl -fsS --noproxy 127.0.0.1 "$base/$query" | has_results; then
      echo "ok    /$query"
    else
      echo "EMPTY /$query"
      failed=1
    fi
  done
  [[ "$failed" == 0 ]] || die "a sample query returned nothing"

  log "Resolving local-names.csv"
  # A missing high-confidence row fails the alias step below, after the report is written.
  (cd "$HERE" && NO_PROXY="127.0.0.1,localhost" no_proxy="127.0.0.1,localhost" \
    python3 -m mu_search.resolve local-names.csv "$BUILD_DIR/local-names.resolved.json" --photon "$base") || true

  log "Alias list for the app"
  (cd "$HERE" && python3 -m mu_search.aliases "$BUILD_DIR/local-names.resolved.json" "$ALIASES_OUT" \
    --report "$BUILD_DIR/aliases.unresolved.txt")
}

# Photon's JSON import (-nominatim-import -import-file -) reads the upstream
# dump followed by our alias places and writes a fresh photon_data folder.
import_dump() {
  [[ -n "${PHOTON_DUMP_URL:-}" ]] || die "set PHOTON_DUMP_URL to a Photon JSON dump (.jsonl.zst)"
  [[ -f "$BUILD_DIR/context/photon.jar" ]] || die "run ./build.sh fetch first"
  [[ -s "$ALIASES_OUT" ]] || die "no alias list at $ALIASES_OUT; run ./build.sh check first"
  command -v zstd > /dev/null || die "zstd is needed to read the dump"
  local download="$BUILD_DIR/dump" extract="$BUILD_DIR/import"
  fresh_dir "$download"

  log "Photon JSON dump"
  curl -fSL --retry 3 -o "$download/dump.jsonl.zst" "$PHOTON_DUMP_URL"
  local sha
  sha="$(sha256sum "$download/dump.jsonl.zst" | cut -d' ' -f1)"
  if [[ -n "${PHOTON_DUMP_SHA256:-}" ]]; then
    [[ "$sha" == "$PHOTON_DUMP_SHA256" ]] || die "dump checksum $sha does not match PHOTON_DUMP_SHA256"
  else
    echo "dump sha256 $sha (set PHOTON_DUMP_SHA256 to pin it)"
  fi
  (cd "$HERE" && python3 -m mu_search.photon_dump "$ALIASES_OUT" "$download/aliases.jsonl")

  log "Importing the dump and the alias places"
  fresh_dir "$extract"
  { zstd -dc "$download/dump.jsonl.zst"; printf '\n'; cat "$download/aliases.jsonl"; } \
    | java -jar "$BUILD_DIR/context/photon.jar" -nominatim-import -import-file - \
        -data-dir "$extract" -languages en,fr -country-codes mu
  [[ -d "$extract/photon_data" ]] || die "the import wrote no photon_data folder"

  rm -rf "$BUILD_DIR/context/photon_data"
  mv "$extract/photon_data" "$BUILD_DIR/context/photon_data"
  cat >> "$BUILD_DIR/context/DATA_INFO" <<INFO
dump_url=$PHOTON_DUMP_URL
dump_sha256=$sha
aliases=$(wc -l < "$download/aliases.jsonl")
INFO
  rm -rf "$download" "$extract"
  du -sh "$BUILD_DIR/context/photon_data" | sed 's/^/index size on disk: /'
}

case "${1:-}" in
  fetch) fetch ;;
  image) image ;;
  check) check ;;
  all) fetch; image; check ;;
  import) import_dump ;;
  *) sed -n '2,/^set -euo/{/^#/s/^# \{0,1\}//p;}' "$0"; exit 2 ;;
esac
