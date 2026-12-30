#!/usr/bin/env python3
"""Check a built PMTiles basemap before it is published.

Reads the PMTiles v3 header, metadata and every tile, then fails (exit 1) when
the file is empty, is not a vector tileset, lies outside the expected box, is
missing a layer or a value the app depends on, or (with --only-protomaps) has a
layer outside the Protomaps basemap v4 set.

Examples:
  check_pmtiles.py build/tiles/mauritius.pmtiles --bbox 57.20,-20.62,57.90,-19.75 \
      --layers earth,roads,places --expect roads.ref=M1 --expect places.name:fr
  check_pmtiles.py build/tiles/rodrigues.pmtiles --summary build/tiles/rodrigues.json

Standard library only, so it runs on a bare CI runner.
"""
import argparse
import gzip
import json
import os
import struct
import sys
import zlib

HEADER_LEN = 127
COMPRESSION = {0: "unknown", 1: "none", 2: "gzip", 3: "brotli", 4: "zstd"}
TILE_TYPE = {0: "unknown", 1: "mvt", 2: "png", 3: "jpeg", 4: "webp", 5: "avif"}
# Layer names of the Protomaps basemap v4 schema, the set the app and styles expect.
PROTOMAPS_LAYERS = ("earth", "water", "landuse", "roads", "buildings", "places", "pois", "boundaries", "transit")


class CheckError(Exception):
    pass


# ---------------------------------------------------------------- PMTiles

def read_header(buf):
    if len(buf) < HEADER_LEN or buf[:7] != b"PMTiles":
        raise CheckError("not a PMTiles file (bad magic)")
    if buf[7] != 3:
        raise CheckError(f"PMTiles version {buf[7]} is not supported (expected 3)")
    u64 = lambda off: struct.unpack_from("<Q", buf, off)[0]
    i32 = lambda off: struct.unpack_from("<i", buf, off)[0]
    return {
        "root_offset": u64(8), "root_length": u64(16),
        "metadata_offset": u64(24), "metadata_length": u64(32),
        "leaf_offset": u64(40), "leaf_length": u64(48),
        "data_offset": u64(56), "data_length": u64(64),
        "addressed_tiles": u64(72), "tile_entries": u64(80), "tile_contents": u64(88),
        "clustered": buf[96] == 1,
        "internal_compression": buf[97], "tile_compression": buf[98], "tile_type": buf[99],
        "min_zoom": buf[100], "max_zoom": buf[101],
        "bounds": [i32(102) / 1e7, i32(106) / 1e7, i32(110) / 1e7, i32(114) / 1e7],
        "center": [i32(119) / 1e7, i32(123) / 1e7, buf[118]],
    }


def decompress(data, kind):
    if kind in (0, 1):
        return data
    if kind == 2:
        try:
            return gzip.decompress(data)
        except OSError:
            return zlib.decompress(data)
    raise CheckError(f"{COMPRESSION.get(kind, kind)} compression is not supported by this checker")


def read_varint(buf, pos):
    result = shift = 0
    while True:
        if pos >= len(buf):
            raise CheckError("truncated varint")
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if not b & 0x80:
            return result, pos
        shift += 7


def read_directory(buf):
    n, pos = read_varint(buf, 0)
    entries = [{} for _ in range(n)]
    last = 0
    for e in entries:
        delta, pos = read_varint(buf, pos)
        last += delta
        e["tile_id"] = last
    for e in entries:
        e["run_length"], pos = read_varint(buf, pos)
    for e in entries:
        e["length"], pos = read_varint(buf, pos)
    for i, e in enumerate(entries):
        v, pos = read_varint(buf, pos)
        if v == 0 and i > 0:
            e["offset"] = entries[i - 1]["offset"] + entries[i - 1]["length"]
        else:
            e["offset"] = v - 1
    return entries


def tile_zoom(tile_id):
    z, start = 0, 0
    while True:
        count = 4 ** z
        if tile_id < start + count:
            return z
        start += count
        z += 1


def iter_tiles(buf, header):
    """Yield (zoom, run_length, raw tile bytes) for every distinct tile entry."""
    ic = header["internal_compression"]
    stack = [(header["root_offset"], header["root_length"])]
    while stack:
        off, length = stack.pop()
        for e in read_directory(decompress(buf[off:off + length], ic)):
            if e["run_length"] == 0:
                stack.append((header["leaf_offset"] + e["offset"], e["length"]))
            else:
                start = header["data_offset"] + e["offset"]
                yield tile_zoom(e["tile_id"]), e["run_length"], buf[start:start + e["length"]]


# ---------------------------------------------------------------- MVT

def iter_fields(buf):
    pos = 0
    while pos < len(buf):
        key, pos = read_varint(buf, pos)
        field, wire = key >> 3, key & 7
        if wire == 0:
            value, pos = read_varint(buf, pos)
        elif wire == 2:
            size, pos = read_varint(buf, pos)
            value = buf[pos:pos + size]
            pos += size
        elif wire == 1:
            value = buf[pos:pos + 8]
            pos += 8
        elif wire == 5:
            value = buf[pos:pos + 4]
            pos += 4
        else:
            raise CheckError(f"unsupported protobuf wire type {wire}")
        yield field, wire, value


def decode_value(buf):
    for field, _, v in iter_fields(buf):
        if field == 1:
            return v.decode("utf-8", "replace")
        if field == 2:
            return struct.unpack("<f", v)[0]
        if field == 3:
            return struct.unpack("<d", v)[0]
        if field in (4, 5):
            return v
        if field == 6:
            return (v >> 1) ^ -(v & 1)
        if field == 7:
            return bool(v)
    return None


def decode_layers(tile):
    """Return {layer: {"features": n, "values": {key: set(values)}}} for one tile."""
    out = {}
    for field, _, layer_buf in iter_fields(tile):
        if field != 3:
            continue
        name, keys, values, features = None, [], [], []
        for f, _, v in iter_fields(layer_buf):
            if f == 1:
                name = v.decode("utf-8")
            elif f == 2:
                features.append(v)
            elif f == 3:
                keys.append(v.decode("utf-8"))
            elif f == 4:
                values.append(decode_value(v))
        layer = out.setdefault(name, {"features": 0, "values": {}})
        layer["features"] += len(features)
        for feat in features:
            for f, wire, v in iter_fields(feat):
                if f != 2 or wire != 2:
                    continue
                tags, pos = [], 0
                while pos < len(v):
                    t, pos = read_varint(v, pos)
                    tags.append(t)
                for k, val in zip(tags[0::2], tags[1::2]):
                    if k < len(keys) and val < len(values):
                        layer["values"].setdefault(keys[k], set()).add(values[val])
    return out


# ---------------------------------------------------------------- checks

def parse_bbox(text):
    parts = [float(x) for x in text.split(",")]
    if len(parts) != 4:
        raise argparse.ArgumentTypeError("bbox is min_lon,min_lat,max_lon,max_lat")
    return parts


def check(path, bbox=None, layers=(), expects=(), max_values=50, only_protomaps=False):
    size = os.path.getsize(path)
    if size == 0:
        raise CheckError("file is empty")
    with open(path, "rb") as f:
        buf = f.read()
    header = read_header(buf)
    problems = []

    if TILE_TYPE.get(header["tile_type"]) != "mvt":
        problems.append(f"tile type is {TILE_TYPE.get(header['tile_type'], header['tile_type'])}, expected mvt")
    if header["addressed_tiles"] == 0:
        problems.append("no tiles in the file")
    if bbox:
        tol = 0.01
        b = header["bounds"]
        inside = (b[0] >= bbox[0] - tol and b[1] >= bbox[1] - tol and b[2] <= bbox[2] + tol and b[3] <= bbox[3] + tol)
        if not inside:
            problems.append(f"bounds {b} fall outside the expected box {bbox}")

    metadata = json.loads(decompress(buf[header["metadata_offset"]:header["metadata_offset"] + header["metadata_length"]],
                                     header["internal_compression"]) or b"{}")
    meta_layers = {layer.get("id") for layer in metadata.get("vector_layers", [])}
    if "OpenStreetMap" not in json.dumps(metadata.get("attribution", "")):
        problems.append("metadata attribution does not credit OpenStreetMap contributors")

    zooms, layer_stats = {}, {}
    for z, run, raw in iter_tiles(buf, header):
        zooms[z] = zooms.get(z, 0) + run
        tile = decompress(raw, header["tile_compression"])
        for name, data in decode_layers(tile).items():
            stats = layer_stats.setdefault(name, {"features": 0, "values": {}})
            stats["features"] += data["features"]
            for key, vals in data["values"].items():
                bucket = stats["values"].setdefault(key, set())
                if len(bucket) < max_values * 20:
                    bucket.update(v for v in vals if isinstance(v, (str, int, bool)))

    for name in layers:
        if name not in meta_layers:
            problems.append(f"layer '{name}' is not listed in the metadata vector_layers")
        if layer_stats.get(name, {}).get("features", 0) == 0:
            problems.append(f"layer '{name}' has no features")

    if only_protomaps:
        for name in sorted((meta_layers | set(layer_stats)) - set(PROTOMAPS_LAYERS) - {None}):
            problems.append(f"layer '{name}' is not a Protomaps basemap v4 layer")

    for expect in expects:
        target, _, wanted = expect.partition("=")
        layer, _, key = target.partition(".")
        values = layer_stats.get(layer, {}).get("values", {}).get(key)
        if not values:
            problems.append(f"no feature in '{layer}' has '{key}'")
        elif wanted and not any(str(v) == wanted or str(v).split(" / ")[0] == wanted for v in values):
            problems.append(f"'{layer}.{key}' never equals '{wanted}'")

    summary = {
        "file": os.path.basename(path),
        "bytes": size,
        "min_zoom": header["min_zoom"],
        "max_zoom": header["max_zoom"],
        "bounds": header["bounds"],
        "tiles": header["addressed_tiles"],
        "tiles_per_zoom": {str(k): zooms[k] for k in sorted(zooms)},
        "layers": {
            name: {"features": s["features"], "keys": sorted(s["values"])}
            for name, s in sorted(layer_stats.items())
        },
    }
    refs = layer_stats.get("roads", {}).get("values", {}).get("ref")
    if refs:
        summary["road_refs_sample"] = sorted(str(r) for r in refs)[:max_values]
    return summary, problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("pmtiles")
    parser.add_argument("--bbox", type=parse_bbox, help="expected box min_lon,min_lat,max_lon,max_lat")
    parser.add_argument("--layers", default="", help="comma list of layers that must have features")
    parser.add_argument("--expect", action="append", default=[],
                        help="layer.key (key present) or layer.key=value (value present); repeatable")
    parser.add_argument("--only-protomaps", action="store_true",
                        help="fail on any layer outside the Protomaps basemap v4 set")
    parser.add_argument("--summary", help="write the summary as JSON to this file")
    args = parser.parse_args(argv)

    try:
        summary, problems = check(args.pmtiles, args.bbox, [l for l in args.layers.split(",") if l], args.expect,
                                  only_protomaps=args.only_protomaps)
    except (CheckError, OSError, ValueError) as exc:
        print(f"FAIL {args.pmtiles}: {exc}", file=sys.stderr)
        return 1

    if args.summary:
        with open(args.summary, "w", encoding="utf-8") as f:
            json.dump(summary, f, indent=2)
            f.write("\n")
    mb = summary["bytes"] / 1e6
    print(f"{summary['file']}: {mb:.1f} MB, {summary['tiles']} tiles, zoom {summary['min_zoom']}-{summary['max_zoom']}")
    for name, s in summary["layers"].items():
        print(f"  {name:<10} {s['features']:>8} features  keys: {', '.join(s['keys'])}")
    if problems:
        for p in problems:
            print(f"FAIL {summary['file']}: {p}", file=sys.stderr)
        return 1
    print(f"OK {summary['file']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
