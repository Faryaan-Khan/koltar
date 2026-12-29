# Test network

`mauritius-test.osm` is a small synthetic road network used by the routing tests
(no real OpenStreetMap extract is needed). `make_network.py` generates it; the
layout and the node names the tests use are described at the top of that file.

What it holds:

- an `admin_level=2` boundary for Mauritius (`ISO3166-1=MU`) around both islands,
  so the graph drives on the left
- the M1 motorway (`ref=M1`, 110 km/h) and Royal Road / Route Royale, a slower
  parallel road
- a four-arm roundabout mapped clockwise, with named arms (`name` and `name:fr`)
- a one-way street with a two-way detour
- a road on Rodrigues with no link to the main island

```sh
python3 make_network.py                          # rewrites mauritius-test.osm
python3 to_pbf.py mauritius-test.osm net.osm.pbf  # needs pyosmium
../../valhalla/build.sh net.osm.pbf /tmp/mu-test-graph
```

Node `Mx` keys in `make_network.points()` are on the M1; `Rx` on Royal Road;
`N_END`, `E_END`, `S_END` are the ends of the 1st, 2nd and 3rd roundabout exits
when coming from the M1; `ROD1` to `ROD3` are on Rodrigues.
