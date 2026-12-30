#!/usr/bin/env python3
"""Write tiles/manifest.json, the list of map packs the app downloads.

Each region entry gives the pack's id, English and French names, data version
(the date of the OpenStreetMap extract), download URL, SHA-256, size in bytes
and bounding box. The box is read from the built file's PMTiles header.

    make_manifest.py build --packs build/tiles --osm-pbf data/osm/mauritius-latest.osm.pbf
    make_manifest.py build --packs build/tiles --version 2026-12-30 --out tiles/manifest.json
    make_manifest.py fill-url tiles/manifest.json \\
        --base-url https://github.com/<owner>/<repo>/releases/download/tiles-2026-12-30

`build` writes the URL as a placeholder ("@RELEASE_URL@/<file>"); the release
step replaces it with `fill-url` once it knows the release address.

Standard library only.
"""
import argparse
import datetime as dt
import hashlib
import json
import math
import os
import struct
import sys
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from check_pmtiles import HEADER_LEN, CheckError, iter_fields, read_header  # noqa: E402

DEFAULT_OUT = os.path.normpath(os.path.join(HERE, "..", "manifest.json"))
URL_PLACEHOLDER = "@RELEASE_URL@"

# id, file stem, English name, French name. Order is the order in the manifest.
REGIONS = [
    ("mu", "mauritius", "Mauritius", "Maurice"),
    ("rod", "rodrigues", "Rodrigues", "Rodrigues"),
]


class ManifestError(Exception):
    pass


# ---------------------------------------------------------------- OSM data date

def osm_data_date(path):
    """Date (YYYY-MM-DD, UTC) of an .osm.pbf extract, from its header block.

    Uses osmosis_replication_timestamp (field 32), which Geofabrik sets to the
    time of the last change included in the extract.
    """
    with open(path, "rb") as f:
        raw = f.read(4)
        if len(raw) != 4:
            raise ManifestError(f"{path}: not an .osm.pbf file (too short)")
        (header_len,) = struct.unpack(">I", raw)
        if header_len > 64 * 1024:
            raise ManifestError(f"{path}: not an .osm.pbf file (blob header too large)")
        blob_type, data_size = None, 0
        for field, _, value in iter_fields(f.read(header_len)):
            if field == 1:
                blob_type = value.decode("utf-8", "replace")
            elif field == 3:
                data_size = value
        if blob_type != "OSMHeader" or not 0 < data_size <= 32 * 1024 * 1024:
            raise ManifestError(f"{path}: first block is not an OSMHeader")
        blob = f.read(data_size)
    data = None
    for field, _, value in iter_fields(blob):
        if field == 1:
            data = bytes(value)
        elif field == 3:
            data = zlib.decompress(value)
    if data is None:
        raise ManifestError(f"{path}: header block uses an unsupported compression")
    for field, _, value in iter_fields(data):
        if field == 32 and value > 0:
            return dt.datetime.fromtimestamp(value, dt.timezone.utc).strftime("%Y-%m-%d")
    raise ManifestError(f"{path}: header has no osmosis_replication_timestamp; pass --version")


def check_version(text):
    try:
        dt.date.fromisoformat(text)
    except ValueError:
        raise argparse.ArgumentTypeError("version must be a date, YYYY-MM-DD") from None
    return text


# ---------------------------------------------------------------- manifest

def sha256_and_size(path):
    digest = hashlib.sha256()
    size = 0
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
            size += len(chunk)
    return digest.hexdigest(), size


def pack_bbox(path):
    with open(path, "rb") as f:
        header = read_header(f.read(HEADER_LEN))
    west, south, east, north = header["bounds"]
    if not (-180 <= west < east <= 180 and -90 <= south < north <= 90):
        raise ManifestError(f"{path}: header bounds {header['bounds']} are not a valid box")
    # Rounded outwards to 4 decimals (about 11 m) so the box still covers the pack.
    out = lambda v, up: (math.ceil if up else math.floor)(round(v * 1e4, 6)) / 1e4  # noqa: E731
    return [out(west, False), out(south, False), out(east, True), out(north, True)]


def build_manifest(packs_dir, version, base_url=URL_PLACEHOLDER, allow_missing=False):
    regions = []
    for region_id, stem, name_en, name_fr in REGIONS:
        path = os.path.join(packs_dir, f"{stem}.pmtiles")
        if not os.path.isfile(path):
            if allow_missing:
                continue
            raise ManifestError(f"pack not found: {path}")
        sha, size = sha256_and_size(path)
        if size == 0:
            raise ManifestError(f"pack is empty: {path}")
        regions.append({
            "id": region_id,
            "name_en": name_en,
            "name_fr": name_fr,
            "version": version,
            "url": f"{base_url.rstrip('/')}/{stem}.pmtiles",
            "sha256": sha,
            "bytes": size,
            "bbox": pack_bbox(path),
        })
    if not regions:
        raise ManifestError(f"no packs found in {packs_dir}")
    return {"regions": regions}


def fill_url(manifest, base_url):
    if not base_url.startswith("https://"):
        raise ManifestError("base URL must start with https://")
    for region in manifest["regions"]:
        url = region["url"]
        if not url.startswith(URL_PLACEHOLDER + "/"):
            raise ManifestError(f"region {region['id']} has no URL placeholder (url is {url})")
        region["url"] = base_url.rstrip("/") + url[len(URL_PLACEHOLDER):]
    return manifest


def write_json(path, data):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)

    b = sub.add_parser("build", help="write the manifest from built packs")
    b.add_argument("--packs", required=True, help="folder with mauritius.pmtiles and rodrigues.pmtiles")
    source = b.add_mutually_exclusive_group(required=True)
    source.add_argument("--osm-pbf", help="extract the packs were built from; its date becomes the version")
    source.add_argument("--version", type=check_version, help="data version as YYYY-MM-DD")
    b.add_argument("--out", default=DEFAULT_OUT, help="manifest path (default tiles/manifest.json)")
    b.add_argument("--allow-missing", action="store_true", help="list only the packs that exist")

    f = sub.add_parser("fill-url", help="replace the URL placeholder with the release address")
    f.add_argument("manifest")
    f.add_argument("--base-url", required=True, help="https address the pack files are served from")

    args = parser.parse_args(argv)
    try:
        if args.command == "build":
            version = args.version or osm_data_date(args.osm_pbf)
            manifest = build_manifest(args.packs, version, allow_missing=args.allow_missing)
            write_json(args.out, manifest)
            print(f"wrote {args.out}: " + ", ".join(f"{r['id']} {r['bytes']} bytes" for r in manifest["regions"])
                  + f", version {version}")
        else:
            with open(args.manifest, encoding="utf-8") as fh:
                manifest = fill_url(json.load(fh), args.base_url)
            write_json(args.manifest, manifest)
            print(f"filled URLs in {args.manifest}")
    except (ManifestError, CheckError, OSError, ValueError) as exc:
        print(f"FAIL manifest: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
