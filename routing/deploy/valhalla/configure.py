"""Rewrite the build-time Valhalla config for the container.

Usage: python3 -I configure.py <valhalla.json> <data dir>  (prints the new config)

Sets the tile and traffic paths to the data volume, listens on 0.0.0.0:8002 and applies the
exclude_polygons limits the gateway relies on (MAX_EXCLUDE_LENGTH_M, MAX_EXCLUDE_VERTICES).
"""

import json
import os
import sys


def main() -> int:
    config_path, data_dir = sys.argv[1], sys.argv[2]
    with open(config_path, encoding="utf-8") as handle:
        config = json.load(handle)

    mjolnir = config.setdefault("mjolnir", {})
    mjolnir["tile_extract"] = os.path.join(data_dir, "valhalla_tiles.tar")
    mjolnir["traffic_extract"] = os.path.join(data_dir, "traffic.tar")
    mjolnir["tile_dir"] = os.path.join(data_dir, "tiles")  # unused when tile_extract exists

    httpd = config.setdefault("httpd", {}).setdefault("service", {})
    httpd["listen"] = "tcp://0.0.0.0:" + os.environ.get("VALHALLA_PORT", "8002")

    limits = config.setdefault("service_limits", {})
    limits["max_exclude_polygons_length"] = float(os.environ.get("MAX_EXCLUDE_LENGTH_M", "200000"))
    limits["max_exclude_polygons_vertices"] = int(os.environ.get("MAX_EXCLUDE_VERTICES", "5000"))

    json.dump(config, sys.stdout, indent=2)
    sys.stdout.write("\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
