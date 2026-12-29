#!/usr/bin/env python3
"""Write a tiny land polygon shapefile (zip, EPSG:3857) for the test build.

It has the same layout as land-polygons-split-3857.zip from
osmdata.openstreetmap.de, with one rectangle per island, so the full
pipeline can run without the 700 MB download.

Needs pyshp:  python3 -m pip install pyshp
Usage: make_land.py build/test/land.zip
"""
import math
import os
import sys
import tempfile
import zipfile

import shapefile

# Rough land boxes (min_lon, min_lat, max_lon, max_lat)
ISLANDS = {
    "mu": (57.30, -20.53, 57.81, -19.98),
    "rod": (63.33, -19.76, 63.50, -19.66),
}

PRJ_3857 = (
    'PROJCS["WGS 84 / Pseudo-Mercator",GEOGCS["WGS 84",DATUM["WGS_1984",SPHEROID["WGS 84",6378137,298.257223563]],'
    'PRIMEM["Greenwich",0],UNIT["degree",0.0174532925199433]],PROJECTION["Mercator_1SP"],'
    'PARAMETER["central_meridian",0],PARAMETER["scale_factor",1],PARAMETER["false_easting",0],'
    'PARAMETER["false_northing",0],UNIT["metre",1],AUTHORITY["EPSG","3857"]]'
)


def to_3857(lon, lat):
    r = 6378137.0
    return r * math.radians(lon), r * math.log(math.tan(math.pi / 4 + math.radians(lat) / 2))


def main(dest):
    os.makedirs(os.path.dirname(os.path.abspath(dest)), exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        base = os.path.join(tmp, "land_polygons")
        with shapefile.Writer(base, shapeType=shapefile.POLYGON) as shp:
            shp.field("FID", "N", 10)
            for fid, (x0, y0, x1, y1) in enumerate(ISLANDS.values()):
                ring = [to_3857(x0, y0), to_3857(x0, y1), to_3857(x1, y1), to_3857(x1, y0), to_3857(x0, y0)]
                shp.poly([ring])  # clockwise outer ring, as the shapefile format wants
                shp.record(fid)
        with open(base + ".prj", "w") as f:
            f.write(PRJ_3857)
        with zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED) as z:
            for ext in ("shp", "shx", "dbf", "prj"):
                z.write(f"{base}.{ext}", f"land-polygons-split-3857/land_polygons.{ext}")
    print(f"{dest}: {len(ISLANDS)} land polygons")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
