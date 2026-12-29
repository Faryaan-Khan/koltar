#!/usr/bin/env python3
"""Helpers for tiles/fonts/build_glyphs.sh: name the fonts, pick ranges, check and pack the glyphs.

    glyphs.py stage FONT_DIR STAGE_DIR [--styles Regular,Bold,Italic]
        Copy each static font in FONT_DIR to STAGE_DIR/<stack name>.<ext>, the stack name being
        the font's family and style from its name table ("Atkinson Hyperlegible Next Regular").
        The glyph builder names its output folders after the file name.
    glyphs.py pack RAW_DIR OUT_DIR --version V --license FILE [--ranges ...] [--require FILE]
        Copy the chosen ranges of every stack in RAW_DIR to OUT_DIR/fonts/, check them, and
        write OUT_DIR/koltar-glyphs-V.zip, its .sha256 and OUT_DIR/glyphs.json.
    glyphs.py check GLYPH_DIR [--text ...]
        Decode every stack's PBFs and check that the sample text has a glyph for each character.

Standard library only. Font files are read as data and never executed.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import struct
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
STACKS_FILE = os.path.join(HERE, "fontstacks.json")

# Ranges of 256 code points that hold English and French text:
#   0-255      Basic Latin and Latin-1: letters, digits, é è ê ë à â ç î ï ô û ù ü ÿ, « », °, nbsp
#   256-511    Latin Extended-A: œ Œ Ÿ, and the ā ī ū that some transliterated names use
#   8192-8447  General Punctuation and Currency: ’ ‘ “ ” – — … • and the narrow nbsp French puts
#              before ; : ! ?, plus € and ₨
#   8448-8703  Letterlike symbols and arrows: № ℃ ™ ← ↑ → ↓
DEFAULT_RANGES = ("0-255", "256-511", "8192-8447", "8448-8703")

# Every stack in a pack must draw these: place names from both islands, the accented letters
# French needs, the euro sign, French quotes and the typographic apostrophe.
SAMPLE_TEXT = (
    "Rivière du Rempart, Pamplemousses, Mahébourg, Curepipe, Quatre Bornes, Port-Louis, "
    "Île aux Cerfs, Plaine Corail, Grand-Baie, Flacq, Savanne, Moka, Rose-Hill, Trou d’Eau Douce, "
    "Côte-d’Or, Baie-du-Tombeau, Cœur, Œuvre, Noël, Stade Anjalay, Hôpital, Gare, Ébène, Réduit, "
    "çéèêëàâîïôûùüÿÎÇÉÈÀÔœŒ€«» 0123456789 M1 A2 B28 « Rs 1 200 » – … "
    "ABCDEFGHIJKLMNOPQRSTUVWXYZ abcdefghijklmnopqrstuvwxyz"
)

STACK_NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9 _-]{0,99}$")
RANGE_NAME = re.compile(r"^(\d{1,5})-(\d{1,5})$")
FONT_EXTENSIONS = (".ttf", ".otf")
ZIP_DATE = (1980, 1, 1, 0, 0, 0)
GLYPH_BUFFER = 3  # border MapLibre expects around each SDF bitmap


class Problem(Exception):
    pass


# ---- font name table ----------------------------------------------------------------------------

def read_font(path: str) -> dict:
    """Family, style and variable flag from an sfnt file (TrueType or CFF OpenType)."""
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < 12:
        raise Problem(f"{path}: not a font file")
    tag = data[:4]
    if tag == b"ttcf":
        raise Problem(f"{path}: font collections (.ttc) are not supported; use one file per style")
    if tag not in (b"\x00\x01\x00\x00", b"OTTO", b"true"):
        raise Problem(f"{path}: not a TrueType or OpenType font")
    (num_tables,) = struct.unpack(">H", data[4:6])
    tables = {}
    for i in range(num_tables):
        rec = data[12 + 16 * i: 28 + 16 * i]
        if len(rec) < 16:
            raise Problem(f"{path}: truncated table directory")
        name, _, offset, length = struct.unpack(">4sIII", rec)
        tables[name] = (offset, length)
    if b"name" not in tables:
        raise Problem(f"{path}: no name table")
    offset, length = tables[b"name"]
    names = parse_name_table(data[offset: offset + length], path)
    family = names.get(16) or names.get(1)
    style = names.get(17) or names.get(2)
    if not family or not style:
        raise Problem(f"{path}: name table has no family or style name")
    return {"family": family.strip(), "style": style.strip(), "variable": b"fvar" in tables}


def parse_name_table(table: bytes, path: str) -> dict[int, str]:
    if len(table) < 6:
        raise Problem(f"{path}: truncated name table")
    _, count, string_offset = struct.unpack(">HHH", table[:6])
    found: dict[int, tuple[int, str]] = {}
    for i in range(count):
        rec = table[6 + 12 * i: 18 + 12 * i]
        if len(rec) < 12:
            break
        platform, encoding, language, name_id, length, offset = struct.unpack(">HHHHHH", rec)
        raw = table[string_offset + offset: string_offset + offset + length]
        if platform == 3 and encoding in (0, 1, 10):
            text = raw.decode("utf-16-be", errors="replace")
            rank = 0 if language == 0x409 else 1
        elif platform == 0:
            text = raw.decode("utf-16-be", errors="replace")
            rank = 2
        elif platform == 1 and encoding == 0 and language == 0:
            text = raw.decode("mac_roman", errors="replace")
            rank = 3
        else:
            continue
        if name_id in (1, 2, 16, 17) and (name_id not in found or rank < found[name_id][0]):
            found[name_id] = (rank, text)
    return {k: v for k, (_, v) in found.items()}


def stack_name(info: dict) -> str:
    return f"{info['family']} {info['style']}"


# ---- stage --------------------------------------------------------------------------------------

def stage(font_dir: str, stage_dir: str, styles: str) -> list[str]:
    wanted = None if styles == "all" else {s.strip().lower() for s in styles.split(",") if s.strip()}
    os.makedirs(stage_dir, exist_ok=True)
    if os.listdir(stage_dir):
        raise Problem(f"{stage_dir}: staging folder must be empty")
    stacks: dict[str, str] = {}
    for entry in sorted(os.listdir(font_dir)):
        path = os.path.join(font_dir, entry)
        ext = os.path.splitext(entry)[1].lower()
        if ext == ".ttc":
            raise Problem(f"{path}: font collections (.ttc) are not supported; use one file per style")
        if ext not in FONT_EXTENSIONS or not os.path.isfile(path):
            continue
        info = read_font(path)
        name = stack_name(info)
        if info["variable"]:
            print(f"skipping {entry}: variable font; use the static instances (one file per style)")
            continue
        if wanted is not None and info["style"].lower() not in wanted:
            print(f"skipping {entry}: style {info['style']!r} not in --styles")
            continue
        if not STACK_NAME.match(name):
            raise Problem(f"{path}: stack name {name!r} has characters other than letters, digits, space, - and _")
        if name in stacks:
            raise Problem(f"{path}: same stack name {name!r} as {stacks[name]}")
        stacks[name] = path
        shutil.copyfile(path, os.path.join(stage_dir, name + ext))
        print(f"{entry} -> {name}")
    if not stacks:
        raise Problem(f"{font_dir}: no static .ttf or .otf fonts to build")
    return sorted(stacks)


# ---- PBF decoding -------------------------------------------------------------------------------

def _varint(buf: bytes, pos: int) -> tuple[int, int]:
    result = shift = 0
    while True:
        if pos >= len(buf):
            raise Problem("truncated varint")
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if not b & 0x80:
            return result, pos
        shift += 7
        if shift > 63:
            raise Problem("varint too long")


def _fields(buf: bytes):
    pos = 0
    while pos < len(buf):
        key, pos = _varint(buf, pos)
        number, wire = key >> 3, key & 7
        if wire == 0:
            value, pos = _varint(buf, pos)
        elif wire == 2:
            length, pos = _varint(buf, pos)
            if pos + length > len(buf):
                raise Problem("truncated field")
            value, pos = buf[pos: pos + length], pos + length
        elif wire == 1:
            value, pos = buf[pos: pos + 8], pos + 8
        elif wire == 5:
            value, pos = buf[pos: pos + 4], pos + 4
        else:
            raise Problem(f"unsupported wire type {wire}")
        yield number, wire, value


def decode_glyphs(data: bytes) -> list[dict]:
    """Decode a MapLibre glyph PBF (glyphs.proto) into its font stacks and glyphs."""
    stacks = []
    for number, wire, value in _fields(data):
        if number != 1 or wire != 2:
            continue
        stack = {"name": None, "range": None, "glyphs": []}
        for n, w, v in _fields(value):
            if n == 1 and w == 2:
                stack["name"] = v.decode("utf-8")
            elif n == 2 and w == 2:
                stack["range"] = v.decode("utf-8")
            elif n == 3 and w == 2:
                glyph = {}
                for gn, gw, gv in _fields(v):
                    if gn == 1 and gw == 0:
                        glyph["id"] = gv
                    elif gn == 2 and gw == 2:
                        glyph["bitmap"] = len(gv)
                    elif gn in (3, 4, 7) and gw == 0:
                        glyph[{3: "width", 4: "height", 7: "advance"}[gn]] = gv
                if "id" not in glyph:
                    raise Problem("glyph without id")
                stack["glyphs"].append(glyph)
        stacks.append(stack)
    return stacks


def parse_range(name: str) -> tuple[int, int]:
    m = RANGE_NAME.match(name)
    if not m:
        raise Problem(f"bad range {name!r}")
    start, end = int(m.group(1)), int(m.group(2))
    if start % 256 or end != start + 255 or end > 65535:
        raise Problem(f"bad range {name!r}: ranges are 256 code points starting at a multiple of 256")
    return start, end


def range_of(codepoint: int) -> str:
    start = codepoint - codepoint % 256
    return f"{start}-{start + 255}"


def check(glyph_dir: str, text: str = SAMPLE_TEXT) -> dict[str, dict]:
    """Per stack: glyph count per range. Raises Problem when a sample character is missing."""
    stacks = sorted(d for d in os.listdir(glyph_dir) if os.path.isdir(os.path.join(glyph_dir, d)))
    if not stacks:
        raise Problem(f"{glyph_dir}: no font stacks")
    needed = {ord(c) for c in text}
    report = {}
    problems = []
    for name in stacks:
        have: set[int] = set()
        counts = {}
        for entry in sorted(os.listdir(os.path.join(glyph_dir, name))):
            if not entry.endswith(".pbf"):
                continue
            rng = entry[:-4]
            start, end = parse_range(rng)
            with open(os.path.join(glyph_dir, name, entry), "rb") as f:
                decoded = decode_glyphs(f.read())
            ids = set()
            for stack in decoded:
                for glyph in stack["glyphs"]:
                    if not start <= glyph["id"] <= end:
                        problems.append(f"{name}/{entry}: glyph {glyph['id']} outside its range")
                    # MapLibre reads each bitmap as (width + 2 * 3) x (height + 2 * 3) bytes.
                    size = (glyph.get("width", 0) + 2 * GLYPH_BUFFER) * (glyph.get("height", 0) + 2 * GLYPH_BUFFER)
                    if glyph.get("bitmap", 0) not in (0, size):
                        problems.append(f"{name}/{entry}: glyph {glyph['id']} bitmap is {glyph['bitmap']} bytes, "
                                        f"expected {size}")
                    ids.add(glyph["id"])
            counts[rng] = len(ids)
            have |= ids
        missing = sorted(needed - have)
        if missing:
            shown = ", ".join(f"{chr(c)!r} U+{c:04X} (range {range_of(c)})" for c in missing)
            problems.append(f"{name}: no glyph for {shown}")
        report[name] = counts
    if problems:
        raise Problem("\n".join(problems))
    return report


# ---- pack ---------------------------------------------------------------------------------------

def required_stacks(path: str | None) -> list[str]:
    if not path:
        return []
    with open(path, encoding="utf-8") as f:
        return sorted(set(json.load(f)["stacks"].values()))


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def pack(raw_dir: str, out_dir: str, version: str, licenses: list[str], ranges: list[str],
         require: str | None, builder: str, text: str = SAMPLE_TEXT) -> dict:
    if not re.match(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$", version):
        raise Problem(f"bad version {version!r}: letters, digits, '.', '-' and '_' only")
    for rng in ranges:
        parse_range(rng)
    if not licenses:
        raise Problem("no licence file: the font licence must ship inside the pack (--license)")
    for lic in licenses:
        if not os.path.isfile(lic):
            raise Problem(f"{lic}: licence file not found")

    fonts_out = os.path.join(out_dir, "fonts")
    if os.path.exists(fonts_out):
        shutil.rmtree(fonts_out)
    os.makedirs(fonts_out)
    stacks = sorted(d for d in os.listdir(raw_dir) if os.path.isdir(os.path.join(raw_dir, d)))
    missing = [s for s in required_stacks(require) if s not in stacks]
    if missing:
        raise Problem(f"the styles use {', '.join(missing)}, which the fonts did not produce "
                      f"(built: {', '.join(stacks) or 'none'})")
    for name in stacks:
        os.makedirs(os.path.join(fonts_out, name))
        for rng in ranges:
            src = os.path.join(raw_dir, name, f"{rng}.pbf")
            if not os.path.isfile(src):
                raise Problem(f"{src}: the builder wrote no file for this range")
            shutil.copyfile(src, os.path.join(fonts_out, name, f"{rng}.pbf"))

    report = check(fonts_out, text)

    manifest = {
        "version": version,
        "stacks": stacks,
        "ranges": list(ranges),
        "glyphs": report,
        "builder": builder,
        "url_template": "fonts/{fontstack}/{range}.pbf",
        "licenses": [f"LICENSES/{os.path.basename(p)}" for p in licenses],
    }
    with open(os.path.join(out_dir, "glyphs.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2, ensure_ascii=False)
        f.write("\n")

    zip_name = f"koltar-glyphs-{version}.zip"
    zip_path = os.path.join(out_dir, zip_name)
    entries = [("glyphs.json", os.path.join(out_dir, "glyphs.json"))]
    entries += [(f"LICENSES/{os.path.basename(p)}", p) for p in licenses]
    for name in stacks:
        for rng in ranges:
            entries.append((f"fonts/{name}/{rng}.pbf", os.path.join(fonts_out, name, f"{rng}.pbf")))
    # Fixed dates and order: the same glyphs give the same zip and the same checksum.
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for arcname, src in sorted(entries):
            info = zipfile.ZipInfo(arcname, ZIP_DATE)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            with open(src, "rb") as f:
                zf.writestr(info, f.read())
    digest = sha256_of(zip_path)
    with open(zip_path + ".sha256", "w", encoding="ascii") as f:
        f.write(f"{digest}  {zip_name}\n")
    manifest.update({"zip": zip_name, "sha256": digest, "bytes": os.path.getsize(zip_path)})
    return manifest


# ---- command line -------------------------------------------------------------------------------

def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("stage", help="name and copy the fonts for the builder")
    p.add_argument("font_dir")
    p.add_argument("stage_dir")
    p.add_argument("--styles", default="Regular,Bold,Italic",
                   help="comma-separated styles to build, or 'all' (default %(default)s)")

    p = sub.add_parser("pack", help="pick ranges, check, zip")
    p.add_argument("raw_dir")
    p.add_argument("out_dir")
    p.add_argument("--version", required=True)
    p.add_argument("--license", action="append", default=[], help="licence file to ship (repeat for several)")
    p.add_argument("--ranges", default=",".join(DEFAULT_RANGES))
    p.add_argument("--require", default=None, help="fontstacks.json whose stacks must all be built")
    p.add_argument("--builder", default="build_pbf_glyphs")
    p.add_argument("--text", default=SAMPLE_TEXT, help="sample text every stack must draw")

    p = sub.add_parser("check", help="decode a glyph folder and check the sample text")
    p.add_argument("glyph_dir")
    p.add_argument("--text", default=SAMPLE_TEXT)

    args = parser.parse_args(argv)
    try:
        if args.cmd == "stage":
            stage(args.font_dir, args.stage_dir, args.styles)
        elif args.cmd == "pack":
            ranges = [r.strip() for r in args.ranges.split(",") if r.strip()]
            result = pack(args.raw_dir, args.out_dir, args.version, args.license, ranges,
                          args.require, args.builder, args.text)
            for name in result["stacks"]:
                counts = ", ".join(f"{r}: {n}" for r, n in result["glyphs"][name].items())
                print(f"{name}: {counts}")
            print(f"wrote {os.path.join(args.out_dir, result['zip'])} ({result['bytes']} bytes, sha256 {result['sha256']})")
        else:
            for name, counts in check(args.glyph_dir, args.text).items():
                print(f"{name}: " + ", ".join(f"{r}: {n}" for r, n in counts.items()))
            print("all sample characters present")
    except Problem as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
