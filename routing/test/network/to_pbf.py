#!/usr/bin/env python3
"""Convert the test network .osm file to .osm.pbf (Valhalla's tile builder reads PBF only).

Usage: python3 to_pbf.py <input.osm> <output.osm.pbf>
"""
import sys
from pathlib import Path

import osmium


def convert(src: Path, dst: Path) -> None:
    dst.unlink(missing_ok=True)
    with osmium.SimpleWriter(str(dst)) as writer:
        for obj in osmium.FileProcessor(str(src)):
            writer.add(obj)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    convert(Path(sys.argv[1]), Path(sys.argv[2]))
