#!/bin/sh
# Starts Valhalla on the routing data volume.
#
# /opt/routing-data holds the data that came with the image; /data is the volume shared with the
# gateway (which updates traffic.tar). When the image brings a different graph, the graph, its
# traffic file and the config are copied over; otherwise the volume is used as it is.
set -eu

SEED=/opt/routing-data
DATA=/data

if ! cmp -s "$SEED/TILES_SHA256" "$DATA/TILES_SHA256" 2>/dev/null; then
  echo "routing data: installing graph $(cut -c1-12 "$SEED/TILES_SHA256") into $DATA"
  for f in valhalla_tiles.tar traffic.tar valhalla.json; do
    cp "$SEED/$f" "$DATA/.$f.new"
    mv "$DATA/.$f.new" "$DATA/$f"
  done
  cp "$SEED/TILES_SHA256" "$DATA/TILES_SHA256"
else
  echo "routing data: graph $(cut -c1-12 "$DATA/TILES_SHA256") already in place"
fi

python3 -I /usr/local/lib/routing/configure.py "$DATA/valhalla.json" "$DATA" > "$DATA/valhalla.run.json"
exec valhalla_service "$DATA/valhalla.run.json" "${VALHALLA_THREADS:-2}"
