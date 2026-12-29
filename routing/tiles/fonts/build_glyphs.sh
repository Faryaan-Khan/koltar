#!/usr/bin/env bash
# Build the map label glyphs (signed distance field PBFs, {fontstack}/{range}.pbf) from a
# folder of font files, and pack them for offline use in the app.
#
# Usage: tiles/fonts/build_glyphs.sh --fonts DIR [options]
#   -f, --fonts DIR        folder with the .ttf/.otf files (one file per style)  [$FONTS_DIR]
#   -o, --out DIR          output folder                                         [build/glyphs]
#   -v, --version V        pack version, used in the zip name                    [UTC date, YYYY-MM-DD]
#       --styles LIST      styles to build, comma-separated, or "all"            [Regular,Bold,Italic]
#       --ranges LIST      glyph ranges to keep                                  [0-255,256-511,8192-8447,8448-8703]
#       --license FILE     licence text to ship in the pack (repeatable)         [OFL.txt, LICENSE* or
#                          COPYING* found in the font folder]
#       --any-font         do not require the stacks the styles use (tiles/fonts/fontstacks.json);
#                          for test builds with another font
#       --install-builder  install the pinned glyph builder with cargo when it is missing
#   -h, --help
#
# Environment:
#   BUILD_PBF_GLYPHS          builder binary to use                        [on PATH, or the installed copy]
#   BUILD_PBF_GLYPHS_VERSION  builder version for --install-builder        [1.5.1]
#   PYTHON                    Python 3                                     [python3]
#
# Output:
#   <out>/fonts/<stack>/<range>.pbf   what the gateway serves (GLYPHS_DIR=<out>/fonts)
#   <out>/glyphs.json                 stacks, ranges, glyph counts, version
#   <out>/koltar-glyphs-<version>.zip and .zip.sha256   the offline pack: fonts/, glyphs.json, LICENSES/
#
# The builder is build_pbf_glyphs (crates.io, BSD-3-Clause), which renders every range of every
# font; only the ranges in --ranges are kept. The build fails when a stack lacks a glyph for the
# French and English sample text in tiles/fonts/glyphs.py.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
HERE="$ROOT/tiles/fonts"
HELPER="$HERE/glyphs.py"
PYTHON="${PYTHON:-python3}"
BUILDER_VERSION="${BUILD_PBF_GLYPHS_VERSION:-1.5.1}"
TOOLS="$ROOT/build/cache/glyph-tools"

FONTS="${FONTS_DIR:-}"
OUT="$ROOT/build/glyphs"
VERSION=""
STYLES="Regular,Bold,Italic"
RANGES="0-255,256-511,8192-8447,8448-8703"
LICENSES=()
REQUIRE="$HERE/fontstacks.json"
INSTALL=0

usage() { sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d' | sed 's/^# \{0,1\}//'; }
die() { echo "build_glyphs: $*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    -f|--fonts) FONTS="$2"; shift 2 ;;
    -o|--out) OUT="$2"; shift 2 ;;
    -v|--version) VERSION="$2"; shift 2 ;;
    --styles) STYLES="$2"; shift 2 ;;
    --ranges) RANGES="$2"; shift 2 ;;
    --license) LICENSES+=("$2"); shift 2 ;;
    --any-font) REQUIRE=""; shift ;;
    --install-builder) INSTALL=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; die "unknown option $1" ;;
  esac
done

[[ -n "$FONTS" ]] || die "no font folder: pass --fonts DIR or set FONTS_DIR"
[[ -d "$FONTS" ]] || die "$FONTS: not a folder"
FONTS="$(cd "$FONTS" && pwd)"
VERSION="${VERSION:-$(date -u +%Y-%m-%d)}"

# Licence: the font licence (SIL OFL for Atkinson Hyperlegible Next) ships inside the pack.
if [[ ${#LICENSES[@]} -eq 0 ]]; then
  shopt -s nullglob nocaseglob
  for candidate in "$FONTS"/OFL*.txt "$FONTS"/LICENSE* "$FONTS"/LICENCE* "$FONTS"/COPYING*; do
    [[ -f "$candidate" ]] && LICENSES+=("$candidate")
  done
  shopt -u nullglob nocaseglob
fi
[[ ${#LICENSES[@]} -gt 0 ]] || die "no licence file in $FONTS (OFL.txt, LICENSE*, COPYING*); pass --license FILE"

# Builder: an explicit binary, one on PATH, the copy installed here, or install the pinned one.
BUILDER="${BUILD_PBF_GLYPHS:-}"
if [[ -z "$BUILDER" ]]; then
  if [[ -x "$TOOLS/bin/build_pbf_glyphs" ]]; then
    BUILDER="$TOOLS/bin/build_pbf_glyphs"
  elif command -v build_pbf_glyphs >/dev/null 2>&1; then
    BUILDER="$(command -v build_pbf_glyphs)"
  elif [[ $INSTALL -eq 1 ]]; then
    command -v cargo >/dev/null 2>&1 || die "cargo is needed to install build_pbf_glyphs (https://rustup.rs)"
    echo "installing build_pbf_glyphs $BUILDER_VERSION into $TOOLS"
    mkdir -p "$TOOLS"
    (cd "$TOOLS" && CARGO_TARGET_DIR="$TOOLS/target" \
      cargo install build_pbf_glyphs --version "=$BUILDER_VERSION" --locked --root "$TOOLS")
    rm -rf "$TOOLS/target"
    BUILDER="$TOOLS/bin/build_pbf_glyphs"
  else
    die "build_pbf_glyphs not found; run with --install-builder or set BUILD_PBF_GLYPHS"
  fi
fi
FOUND_VERSION="$("$BUILDER" --version | awk '{print $2}')"
if [[ "$FOUND_VERSION" != "$BUILDER_VERSION" ]]; then
  echo "warning: build_pbf_glyphs $FOUND_VERSION found, $BUILDER_VERSION is the tested version" >&2
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/stage" "$WORK/raw" "$OUT"

echo "== naming the fonts in $FONTS"
"$PYTHON" -I "$HELPER" stage "$FONTS" "$WORK/stage" --styles "$STYLES"

echo "== rendering glyphs with build_pbf_glyphs $FOUND_VERSION"
"$BUILDER" "$WORK/stage" "$WORK/raw" > "$WORK/builder.log" 2>&1 || { cat "$WORK/builder.log" >&2; die "build_pbf_glyphs failed"; }
grep -v '^Processing ' "$WORK/builder.log" || true
if grep -q '^ERROR' "$WORK/builder.log"; then die "build_pbf_glyphs could not render a font (see above)"; fi

echo "== keeping ranges $RANGES, checking and packing"
PACK_ARGS=(pack "$WORK/raw" "$OUT" --version "$VERSION" --ranges "$RANGES" --builder "build_pbf_glyphs $FOUND_VERSION")
[[ -n "$REQUIRE" ]] && PACK_ARGS+=(--require "$REQUIRE")
for lic in "${LICENSES[@]}"; do PACK_ARGS+=(--license "$lic"); done
"$PYTHON" -I "$HELPER" "${PACK_ARGS[@]}"

echo "glyphs for the gateway: GLYPHS_DIR=$OUT/fonts"
