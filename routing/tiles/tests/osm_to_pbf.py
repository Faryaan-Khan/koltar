#!/usr/bin/env python3
"""Convert an .osm XML file to .osm.pbf (Planetiler reads PBF only).

The header carries a fixed osmosis_replication_timestamp, like a Geofabrik
extract, so the manifest step can read the data date from it.

Needs pyosmium:  python3 -m pip install osmium
Usage: osm_to_pbf.py fixtures/sample.osm build/test/sample.osm.pbf
"""
import os
import sys

import osmium

DATA_TIMESTAMP = "2026-12-28T20:21:02Z"


def main(src, dest):
    os.makedirs(os.path.dirname(os.path.abspath(dest)), exist_ok=True)
    if os.path.exists(dest):
        os.remove(dest)
    header = osmium.io.Header()
    header.set("osmosis_replication_timestamp", DATA_TIMESTAMP)
    writer = osmium.SimpleWriter(dest, header=header)
    counts = {"n": 0, "w": 0, "r": 0}
    try:
        for obj in osmium.FileProcessor(src):
            writer.add(obj)
            counts[obj.type_str()] += 1
    finally:
        writer.close()
    print(f"{dest}: {counts['n']} nodes, {counts['w']} ways, {counts['r']} relations")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
