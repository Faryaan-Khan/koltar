#!/usr/bin/env bash
# Builds the Photon search image for Mauritius and Rodrigues.
#
#   ./build.sh fetch     download photon.jar into build/context
#   ./build.sh discover  find the Photon JSON dump for Mauritius on the export server
#                        (the Mauritius dump, else the Africa dump) and write build/dump-url
#   ./build.sh import    download that dump and import it into build/context/photon_data,
#                        keeping country code mu only, with the alias places of
#                        data/aliases.json appended when that file exists
#                        (--no-aliases leaves them out)
#   ./build.sh image     docker build the image from build/context
#   ./build.sh check     run the image, try sample queries, resolve local-names.csv
#                        and write the app's alias list (data/aliases.json)
#   ./build.sh smoke     run the image, try sample queries and one alias place
#   ./build.sh all       fetch, discover, import (no aliases), image, check,
#                        import (with aliases), image, smoke
#
# Settings (environment variables):
#   PHOTON_VERSION          Photon release (default 1.3.0)
#   PHOTON_JAR_URL          where to get photon.jar
#   PHOTON_JAR_SHA256       expected checksum of photon.jar (pinned for the default version)
#   PHOTON_EXPORT_BASE      Photon export server (default https://download1.graphhopper.com/public)
#   PHOTON_DUMP_URL         Photon JSON dump (.jsonl.zst, or plain .jsonl); set by hand to skip discover
#   PHOTON_DUMP_SHA256      expected checksum of that dump (checked when set)
#   PHOTON_DUMP_CHANNEL     release (default: newest dated release dump) or versioned (<major.minor>-latest)
#   PHOTON_IMPORT_JAVA_OPTS JVM options for the import (for example -Xmx6g)
#   KEEP_DUMP               1 keeps the downloaded dump for another import
#   IMAGE                   image tag (default mu-photon:local)
#   PORT                    host port for check and smoke (default 2322)
#   ALIASES_OUT             alias list for the app (default ../data/aliases.json)
#   SMOKE_ALIAS             name to look up as an alias place in smoke (default: picked from the list)
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="${BUILD_DIR:-$HERE/build}"
COUNTRY=mu
LANGUAGES=en,fr
PHOTON_VERSION="${PHOTON_VERSION:-1.3.0}"
PHOTON_JAR_URL="${PHOTON_JAR_URL:-https://github.com/komoot/photon/releases/download/${PHOTON_VERSION}/photon-${PHOTON_VERSION}.jar}"
# sha256 of photon-1.3.0.jar as listed on the Photon 1.3.0 release page.
PINNED_JAR_SHA256_1_3_0=a89707c0045e4807b2a1180e132e68e108d998709f48b6c94b98a6e281f571a5
if [[ -z "${PHOTON_JAR_SHA256:-}" && "$PHOTON_VERSION" == 1.3.0 ]]; then
  PHOTON_JAR_SHA256="$PINNED_JAR_SHA256_1_3_0"
fi
PHOTON_JAR_SHA256="${PHOTON_JAR_SHA256:-}"
PHOTON_EXPORT_BASE="${PHOTON_EXPORT_BASE:-https://download1.graphhopper.com/public}"
PHOTON_EXPORT_BASE="${PHOTON_EXPORT_BASE%/}"
PHOTON_IMPORT_JAVA_OPTS="${PHOTON_IMPORT_JAVA_OPTS:-}"
IMAGE="${IMAGE:-mu-photon:local}"
PORT="${PORT:-2322}"
ALIASES_OUT="${ALIASES_OUT:-$HERE/../data/aliases.json}"
CONTEXT="$BUILD_DIR/context"
DUMP_URL_FILE="$BUILD_DIR/dump-url"
CONTAINER="mu-photon-check-$$"
# Downloads: https (and local files, for tests) only; redirects to https only.
CURL=(curl -fsSL --retry 3 --proto '=https,file' --proto-redir '=https')

log() { printf '\n== %s\n' "$*"; }
die() { printf 'error: %s\n' "$*" >&2; exit 1; }

fresh_dir() {
  rm -rf "$1"
  mkdir -p "$1"
}

disk() { df -h "$BUILD_DIR" | sed "s/^/$1: /"; }

fetch() {
  local download="$BUILD_DIR/download"
  fresh_dir "$download"

  log "Photon $PHOTON_VERSION"
  "${CURL[@]}" -o "$download/photon.jar" "$PHOTON_JAR_URL"
  local jar_sha
  jar_sha="$(sha256sum "$download/photon.jar" | cut -d' ' -f1)"
  if [[ -n "$PHOTON_JAR_SHA256" ]]; then
    [[ "$jar_sha" == "$PHOTON_JAR_SHA256" ]] || die "photon.jar checksum $jar_sha does not match PHOTON_JAR_SHA256"
    echo "photon.jar sha256 ok ($jar_sha)"
  else
    echo "photon.jar sha256 $jar_sha (set PHOTON_JAR_SHA256 to pin it)"
  fi

  fresh_dir "$CONTEXT"
  mv "$download/photon.jar" "$CONTEXT/photon.jar"
  cat > "$BUILD_DIR/jar.info" <<INFO
photon_version=$PHOTON_VERSION
photon_jar_sha256=$jar_sha
INFO
  rm -rf "$download"
}

# Reads the export server's listings for Mauritius and Africa, prints the links
# and writes the chosen dump address to build/dump-url.
discover() {
  mkdir -p "$BUILD_DIR"
  if [[ -n "${PHOTON_DUMP_URL:-}" ]]; then
    log "PHOTON_DUMP_URL is set; skipping discovery"
    printf '%s\n' "$PHOTON_DUMP_URL" > "$DUMP_URL_FILE"
    echo "$PHOTON_DUMP_URL"
    return
  fi
  local listing="$BUILD_DIR/listing"
  local country_url="$PHOTON_EXPORT_BASE/africa/mauritius/index.html"
  local continent_url="$PHOTON_EXPORT_BASE/africa/index.html"
  fresh_dir "$listing"

  log "Photon dumps on $PHOTON_EXPORT_BASE"
  "${CURL[@]}" -o "$listing/country.html" "$country_url" \
    || { echo "no listing at $country_url"; rm -f "$listing/country.html"; }
  "${CURL[@]}" -o "$listing/continent.html" "$continent_url" \
    || { echo "no listing at $continent_url"; rm -f "$listing/continent.html"; }
  rm -f "$DUMP_URL_FILE"
  python3 -I "$HERE/mu_search/photon_export.py" \
    --photon-version "$PHOTON_VERSION" --export-base "$PHOTON_EXPORT_BASE" \
    --country "$listing/country.html=$country_url" \
    --continent "$listing/continent.html=$continent_url" \
    --prefer "${PHOTON_DUMP_CHANNEL:-release}" --out "$DUMP_URL_FILE"
  rm -rf "$listing"
}

# import_dump <aliases|no-aliases> <keep: 0|1>
# Photon's JSON import reads the upstream dump followed by our alias places from
# standard input and writes photon_data/ into the folder it runs in.
import_dump() {
  local with_aliases="${1:-aliases}" keep="${2:-${KEEP_DUMP:-0}}"
  [[ -f "$CONTEXT/photon.jar" ]] || die "run ./build.sh fetch first"
  local url="${PHOTON_DUMP_URL:-}"
  if [[ -z "$url" ]]; then
    [[ -s "$DUMP_URL_FILE" ]] || die "run ./build.sh discover first, or set PHOTON_DUMP_URL"
    url="$(head -n1 "$DUMP_URL_FILE")"
  fi
  local decompress
  case "$url" in
    *.jsonl.zst)
      command -v zstd > /dev/null || die "zstd is needed to read the dump"
      decompress=(zstd -dc) ;;
    *.jsonl) decompress=(cat) ;;
    *) die "the dump must be .jsonl.zst or .jsonl: $url" ;;
  esac

  local dump_dir="$BUILD_DIR/dump" work="$BUILD_DIR/import" alias_dir="$BUILD_DIR/aliases"
  local dump="$dump_dir/dump"
  mkdir -p "$BUILD_DIR"
  disk "disk before import"
  if [[ -s "$dump" && -f "$dump_dir/SOURCE" && "$(cat "$dump_dir/SOURCE")" == "$url" ]]; then
    log "Photon JSON dump (already downloaded)"
  else
    log "Photon JSON dump"
    fresh_dir "$dump_dir"
    echo "$url"
    "${CURL[@]}" -o "$dump" "$url"
    printf '%s\n' "$url" > "$dump_dir/SOURCE"
  fi
  ls -l "$dump"
  local sha
  sha="$(sha256sum "$dump" | cut -d' ' -f1)"
  if [[ -n "${PHOTON_DUMP_SHA256:-}" ]]; then
    [[ "$sha" == "$PHOTON_DUMP_SHA256" ]] || die "dump checksum $sha does not match PHOTON_DUMP_SHA256"
    echo "dump sha256 ok ($sha)"
  else
    echo "dump sha256 $sha (set PHOTON_DUMP_SHA256 to pin it)"
  fi

  fresh_dir "$alias_dir"
  local alias_lines="$alias_dir/aliases.jsonl" alias_count=0
  : > "$alias_lines"
  if [[ "$with_aliases" == aliases && -s "$ALIASES_OUT" ]]; then
    (cd "$HERE" && python3 -m mu_search.photon_dump "$ALIASES_OUT" "$alias_lines")
    alias_count="$(wc -l < "$alias_lines" | tr -d ' ')"
  elif [[ "$with_aliases" == aliases ]]; then
    echo "no alias list at $ALIASES_OUT; importing the dump alone"
  fi

  log "Importing (country $COUNTRY, languages $LANGUAGES, $alias_count alias places)"
  fresh_dir "$work"
  # The dump's own header comes first; our lines carry none (the dump format
  # allows one header, at the start). The blank line keeps them off the dump's
  # last line.
  # shellcheck disable=SC2086 # PHOTON_IMPORT_JAVA_OPTS is a list of JVM options
  { "${decompress[@]}" "$dump"; printf '\n'; cat "$alias_lines"; } \
    | (cd "$work" && java $PHOTON_IMPORT_JAVA_OPTS -jar "$CONTEXT/photon.jar" import \
        -import-file - -country-codes "$COUNTRY" -languages "$LANGUAGES")
  [[ -d "$work/photon_data" ]] || die "the import wrote no photon_data folder"

  rm -rf "$CONTEXT/photon_data"
  mv "$work/photon_data" "$CONTEXT/photon_data"
  # The import leaves the database's lock files (node.lock, write.lock). Copied into an image
  # layer, they no longer match on disk and the server refuses to start, so they are removed.
  find "$CONTEXT/photon_data" -type f -name '*.lock' -print -delete | sed 's/^/removed lock file: /'
  {
    cat "$BUILD_DIR/jar.info" 2> /dev/null || echo "photon_version=$PHOTON_VERSION"
    echo "dump_url=$url"
    echo "dump_sha256=$sha"
    echo "aliases=$alias_count"
    echo "imported_at=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  } > "$CONTEXT/DATA_INFO"
  rm -rf "$work" "$alias_dir"
  if [[ "$keep" == 1 ]]; then
    echo "keeping the dump for the next import ($dump)"
  else
    rm -rf "$dump_dir"
  fi
  du -sh "$CONTEXT/photon_data" | sed 's/^/index size on disk: /'
  disk "disk after import"
}

image() {
  [[ -f "$CONTEXT/photon.jar" ]] || die "run ./build.sh fetch first"
  [[ -d "$CONTEXT/photon_data" && -f "$CONTEXT/DATA_INFO" ]] || die "run ./build.sh import first"
  log "docker build $IMAGE"
  docker build -f "$HERE/Dockerfile" --build-arg "PHOTON_VERSION=$PHOTON_VERSION" -t "$IMAGE" "$CONTEXT"
  docker image inspect "$IMAGE" --format 'image size: {{.Size}} bytes'
}

base() { echo "http://127.0.0.1:$PORT"; }

has_results() {
  python3 -I -c 'import json, sys; sys.exit(0 if json.load(sys.stdin).get("features") else 1)'
}

# Prints why the check container stopped: its state and the end of its log.
photon_report() {
  docker inspect --format 'container state: {{.State.Status}}, exit code {{.State.ExitCode}}, out of memory: {{.State.OOMKilled}}' \
    "$CONTAINER" 2>/dev/null || echo "container $CONTAINER is gone"
  echo "-- last 200 log lines of $CONTAINER"
  docker logs --tail 200 "$CONTAINER" 2>&1 || true
}

start_photon() {
  log "Starting $IMAGE on port $PORT"
  # No --rm: a container that stops must keep its log for photon_report.
  docker rm -f "$CONTAINER" > /dev/null 2>&1 || true
  docker run -d --name "$CONTAINER" -p "127.0.0.1:$PORT:2322" "$IMAGE" > /dev/null
  trap 'docker rm -f "$CONTAINER" > /dev/null 2>&1 || true' EXIT

  local ready=0 state
  for _ in $(seq 1 90); do
    if curl -fsS --noproxy 127.0.0.1 "$(base)/api?q=port+louis&limit=1" > /dev/null 2>&1; then
      ready=1
      break
    fi
    state="$(docker inspect --format '{{.State.Status}}' "$CONTAINER" 2>/dev/null || echo gone)"
    if [[ "$state" != running && "$state" != created ]]; then
      photon_report
      die "Photon stopped before it answered"
    fi
    sleep 2
  done
  if [[ "$ready" != 1 ]]; then
    photon_report
    die "Photon did not answer within 180 s"
  fi
  docker stats --no-stream --format 'memory in use: {{.MemUsage}}' "$CONTAINER" || true
}

sample_queries() {
  log "Sample queries"
  local failed=0 query
  for query in \
    "api?q=port+louis&lang=en" \
    "api?q=curepipe&lang=fr" \
    "api?q=ebene&lang=en" \
    "api?q=riviere+du+rempart&lang=fr" \
    "api?q=port+mathurin&lang=en" \
    "reverse?lat=-20.16&lon=57.50&lang=fr"; do
    if curl -fsS --noproxy 127.0.0.1 "$(base)/$query" | has_results; then
      echo "ok    /$query"
    else
      echo "EMPTY /$query"
      failed=1
    fi
  done
  [[ "$failed" == 0 ]] || die "a sample query returned nothing"
}

check() {
  start_photon
  sample_queries

  log "Resolving local-names.csv"
  # A missing high-confidence row fails the alias step below, after the report is written.
  (cd "$HERE" && NO_PROXY="127.0.0.1,localhost" no_proxy="127.0.0.1,localhost" \
    python3 -m mu_search.resolve local-names.csv "$BUILD_DIR/local-names.resolved.json" --photon "$(base)") || true

  log "Alias list for the app"
  (cd "$HERE" && python3 -m mu_search.aliases "$BUILD_DIR/local-names.resolved.json" "$ALIASES_OUT" \
    --report "$BUILD_DIR/aliases.unresolved.txt")
}

# The name smoke looks up as an alias place: SMOKE_ALIAS, else "jumbo" when the
# list has it, else the first entry's first alias (or its English name).
smoke_alias() {
  if [[ -n "${SMOKE_ALIAS:-}" ]]; then
    printf '%s\n' "$SMOKE_ALIAS"
    return
  fi
  python3 -I - "$ALIASES_OUT" <<'PY'
import json, sys
entries = json.load(open(sys.argv[1], encoding="utf-8"))
def words(entry):
    return " ".join([*entry["names"].values(), *entry.get("aliases", [])]).lower().split()
if any("jumbo" in words(e) for e in entries):
    print("jumbo")
elif entries:
    print((entries[0].get("aliases") or [entries[0]["names"]["en"]])[0])
PY
}

smoke() {
  local aliases
  aliases="$(sed -n 's/^aliases=//p' "$CONTEXT/DATA_INFO" 2> /dev/null || true)"
  start_photon
  sample_queries

  log "Alias place"
  if [[ -z "$aliases" || "$aliases" == 0 ]]; then
    echo "the image holds no alias places; nothing to look up"
    return
  fi
  local name query
  name="$(smoke_alias)"
  [[ -n "$name" ]] || die "no alias name to look up in $ALIASES_OUT"
  query="$(python3 -I -c 'import sys, urllib.parse as u; print(u.urlencode({"q": sys.argv[1], "limit": 20, "osm_tag": "koltar"}))' "$name")"
  if curl -fsS --noproxy 127.0.0.1 "$(base)/api?$query" | python3 -I -c '
import json, sys
features = json.load(sys.stdin).get("features") or []
sys.exit(0 if any(f["properties"].get("osm_key") == "koltar" for f in features) else 1)'; then
    echo "ok    /api?$query ($aliases alias places in the image)"
  else
    die "no alias place found for \"$name\" (/api?$query)"
  fi
}

case "${1:-}" in
  fetch) fetch ;;
  discover) discover ;;
  import)
    case "${2:-}" in
      "") import_dump aliases ;;
      --no-aliases) import_dump no-aliases ;;
      *) die "unknown option for import: $2" ;;
    esac
    ;;
  image) image ;;
  check) check ;;
  smoke) smoke ;;
  all)
    fetch
    discover
    import_dump no-aliases 1
    image
    (check)   # own subshell, so its container stops before the second import
    import_dump aliases "${KEEP_DUMP:-0}"
    image
    smoke
    ;;
  *) sed -n '2,/^set -euo/{/^#/s/^# \{0,1\}//p;}' "$0"; exit 2 ;;
esac
