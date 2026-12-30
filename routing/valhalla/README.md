# Routing engine (Valhalla)

Car, motorbike, bus, truck and walking routes for Mauritius and Rodrigues, in
English and French, with closures and floods avoided and live speeds from
drivers. Valhalla 3.9.3 does the routing; `mu_routing` (Python 3.11+,
standard library only) is what the gateway calls around it.

| Path | What it is |
|---|---|
| `build.sh` | Builds config, admins, tiles, `valhalla_tiles.tar` and `traffic.tar` from a country `.osm.pbf` |
| `mu_routing/closures.py` | Closures feed to `exclude_polygons`; routes blocked by a closure |
| `mu_routing/speeds.py` | Map-matches driver traces, keeps 15-minute median speeds per road segment |
| `mu_routing/traffic_job.py` | Every 5 minutes: probes from the backend, speeds into `traffic.tar`, segment speeds back to the backend |
| `mu_routing/traffic.py` | Reads and writes Valhalla's live traffic file in place |
| `mu_routing/narrative.py` | French roundabout ordinals ("1re sortie", "3e sortie") |
| `mu_routing/islands.py` | Main island / Rodrigues / outside coverage |
| `mu_routing/client.py` | Small HTTP client for `valhalla_service` |
| `tests/` | Unit tests, and tests against a graph built from the shared test network |
| `ci/routing.yml` | Test workflow (goes in `.github/workflows/`) |
| `../test/network/` | Synthetic Mauritius test network shared by the routing team |

The project contract (`contracts.md`, sections 2 and 5) is what these pieces
serve; [`docs/api.md`](../docs/api.md) has the details.

## Build

```sh
pip install pyvalhalla==3.9.3      # valhalla_build_* tools and valhalla_service
valhalla/build.sh mauritius-latest.osm.pbf build/valhalla
valhalla_service build/valhalla/valhalla.json 4    # listens on :8002
```

`build.sh` runs, in order: `valhalla_build_config`, `valhalla_build_admins`,
`valhalla_build_tiles`, `valhalla_build_extract --with-traffic`. Output:

| File | Use |
|---|---|
| `valhalla.json` | Server config, absolute paths |
| `admins.sqlite` | Country boundary; the graph takes driving side from it |
| `valhalla_tiles.tar` | Routing graph, memory-mapped by the server |
| `traffic.tar` | Live speeds, one 8-byte slot per directed edge, written by the gateway |

Environment: `VALHALLA_BIN` (tool directory), `JOBS` (threads), `TIMEZONES=1`
(also build `timezones.sqlite`; Mauritius has one zone, UTC+4, so routes work
without it), `KEEP_TILE_DIR=1` (keep the unpacked tiles).

`traffic.tar` belongs to the `valhalla_tiles.tar` built with it: slots follow
the edge order of each tile, so always ship and replace the two together.

The config raises Valhalla's `exclude_polygons` limits to 1000 km of perimeter
and 20,000 vertices, since every active closure goes with every route request
(a point closure is 9 vertices and about 160 m of perimeter).

### Sizes and memory

Measured on the test network (32 directed edges, 4 cores):

| | |
|---|---|
| Build time | 0.7 s |
| Build peak memory | 530 MB (fixed cost of the tile builder's tables) |
| `valhalla_tiles.tar` | 30 KB |
| `traffic.tar` | 10 KB |
| `admins.sqlite` | 6.7 MB (almost all of it SpatiaLite's built-in projection tables) |
| `valhalla_service`, 2 threads, after 50 routes | 82 MB resident |

Estimated for the whole country (main island and Rodrigues, all roads and
paths), to be replaced with figures from the first real build: OSM extract
20 to 40 MB, `valhalla_tiles.tar` 40 to 80 MB, 300,000 to 600,000 directed
edges so `traffic.tar` 2.5 to 5 MB, build peak memory 1 to 2 GB, build time
1 to 3 minutes, server 150 to 300 MB resident. Disk for a build: under 200 MB.

## Mauritius specifics

- **Driving on the left.** Valhalla's admin rules mark the boundary relation
  named `Mauritius` as left-hand traffic, and every edge inside it gets
  `drive_on_right = false`. Admins must be built from the same OSM file as the
  tiles (`build.sh` does). Turn-by-turn output carries `driving_side: left`.
- **Roundabouts.** Exits are counted around the ring in the mapped direction
  (clockwise here): "take the 2nd exit" / "prenez la 2e sortie". Valhalla's
  French text says "1er" and "3ème" before "sortie"; `narrative.localize()`
  corrects these to "1re" and "3e" for screen and voice.
- **Motorways.** Unnamed roads are announced by their `ref`, so "Turn right
  onto M1" / "Tournez à droite dans M1"; the same goes for M2, M3 and the A and
  B road numbers.
- **Languages.** `en-US`, `en-GB` and `fr-FR`, from `directions_options.language`
  (what the App sends) or `language`. Street names are read as signposted (the
  OSM `name` tag) in both languages; `name:fr` is kept in the data but Valhalla
  does not swap names by request language.
- **Islands.** There is no road between the main island and Rodrigues.
  Valhalla answers such a route with error 170 (unconnected regions);
  `islands.coverage_problem()` catches it first so the gateway answers 442 with
  `reason: different_islands`, or `outside_coverage` for a point on neither island.

## Closures and floods

```python
from mu_routing.client import ValhallaHttp
from mu_routing.closures import closures_from_feed, route_with_closures

closures = closures_from_feed(feed)           # GET <API_URL>/v1/closures.geojson
result = route_with_closures(ValhallaHttp(), request, closures)
# result.status, result.body, result.closures_applied (for X-Closures-Applied)
```

- Polygons are used as drawn (outer ring; holes are ignored so the whole
  area is avoided). Points become an octagon that contains the 25 m circle.
  Lines become one rectangle per segment, 25 m to each side and past each end.
- Items whose `until` has passed are skipped (`expires_at` is read when
  `until` is missing); items without a readable end stay until the backend
  drops them. The item's `type` (`admin`, `closure`, `flood`) is its kind.
- Polygons the caller sent are kept; closures are added after them.
- When the route fails with 442 (no path) or 171 (no road left near a
  location) and the same request without closures succeeds, the answer is 442
  with `reason: blocked_by_closure` and `closure_ids`: the items the open route
  would have crossed. Other errors pass through unchanged.

## Live speeds

The traffic job runs every 5 minutes, inside the gateway
(`TRAFFIC_JOB=mu_routing.traffic_job:factory`) or on its own:

```sh
API_URL=https://api.example.mu INTERNAL_TOKEN=... VALHALLA_URL=http://localhost:8002 \
  TRAFFIC_TAR=build/valhalla/traffic.tar python3 -m mu_routing.traffic_job      # --once: one cycle
```

| Variable | Default | Meaning |
|---|---|---|
| `API_URL` | required | Backend base URL |
| `INTERNAL_TOKEN` | required | The backend's shared secret, sent as `Authorization: Bearer` |
| `VALHALLA_URL` | `http://127.0.0.1:8002` | `valhalla_service` for `trace_attributes` |
| `TRAFFIC_TAR` | `/data/traffic.tar` | Valhalla's live traffic file |
| `TRAFFIC_INTERVAL_S` | `300` | Seconds between cycles |
| `TRAFFIC_STATUS` | `traffic.status.json` next to `TRAFFIC_TAR` | Where each cycle's status is written for the gateway's `/status` |

Each cycle:

1. Takes probe batches with `GET {API_URL}/v1/internal/probes?limit=500`
   (taken batches are deleted at the backend), again while a full page comes
   back, 10 pages at most. Each batch is `{trip, points: [{lat, lng, t}]}`
   with an opaque `trip` id of its own.
2. Map-matches each batch with `trace_attributes` (`map_snap`, filters
   `edge.id`, `edge.way_id`, `edge.speed`, `edge.forward`, `edge.length`,
   shape indexes and `shape`). Every point gets a position along the matched
   path; between two points the distance and time are shared out over the
   edges in between, so each directed edge covered by at least half its
   length (or 50 m) gets one speed. Time standing still counts. Pairs across a
   gap in the match, going backwards, or faster than 180 km/h are dropped.
   One batch that fails to match is dropped without stopping the cycle.
3. Per edge, the median over the last 15 minutes is kept when at least 3
   distinct trips saw it (pieces with the same `trip` id count once).
4. Writes the medians into `traffic.tar` and clears every other slot, so
   roads with too few trips go back to their normal speed. Only slots whose
   value changes are written; `valhalla_service` maps the file and uses new
   values on the next request.
5. Posts the same medians to `POST {API_URL}/v1/internal/segment-speeds`:
   `{at, speeds: [{wayId, dir, kph, freeFlowKph, samples, distinctTrips, at: {lat, lng, bearing}}]}`,
   5,000 per request at most. Nothing under 3 distinct trips is ever posted.

`wayId` is the edge's `edge.way_id`. `dir` comes from `edge.forward`, which is
true when the directed edge runs in the OSM way's node order: `fwd` then,
`bwd` otherwise (checked on the test network, where the M1 ways are drawn
west to east and Church Street is drawn from A to W). `freeFlowKph` is
`edge.speed`, which `trace_attributes` reports without live speeds because
the job sends no `date_time`. `at` is the middle of the matched part of the
edge, with the direction of travel there.

A failed pull, load or post is logged and shown at `/status`; the next cycle
tries again. Nothing is queued: the next post carries the speeds of that
moment.

The same steps by hand:

```python
from mu_routing.speeds import LiveSpeeds
from mu_routing.traffic import TrafficFile

speeds = LiveSpeeds(ValhallaHttp())
speeds.ingest(batches)                         # [{"trip": ..., "points": [...]}, ...]
with TrafficFile("build/valhalla/traffic.tar") as traffic:
    speeds.flush(traffic)
speeds.segment_speeds()                        # items for POST /v1/internal/segment-speeds
```

File format (from `baldr/traffictile.h` and `scripts/valhalla_build_extract`,
Valhalla 3.9.3): `index.bin`, then one entry per tile named like the tile.
Entry = header `<2Q4I` (tile id with level, last update, directed edge count,
version 3, two spares) and one little-endian `uint64` per directed edge.
Bitfields from bit 0: overall speed 7, speed 1/2/3 7 each, breakpoint 1 and 2
8 each, congestion 1/2/3 6 each, incidents 1, spare 1. Speeds are in 2 km/h
steps (127 unknown, 0 ignored); a slot is used only when breakpoint 1 is not 0.
We write one speed over the whole edge (both breakpoints 255) and congestion 0.
Congestion 63 would mark the edge closed, so it is never written; closures go
through `exclude_polygons`.

Live speeds only apply to routes with a departure time. Valhalla ignores them
when `date_time` is missing, which is why the gateway sets `{"type": 0}`.

## Tests

```sh
cd valhalla
VALHALLA_BIN=/path/to/venv/bin python3 -m pytest -q
```

`VALHALLA_BIN` must hold the Valhalla tools and a `python3` with pyosmium
(a venv with `pyvalhalla` and `osmium` installed). Without them the graph
tests are skipped and only the unit tests run. The graph tests convert
`test/network/mauritius-test.osm` to PBF, run `build.sh` into a temporary
directory, start `valhalla_service` on a free local port, and check:

| | Test |
|---|---|
| a | A route from Church Street takes the M1 ("Turn right onto M1", "Tournez à droite dans M1") |
| b | Roundabout exits 1, 2 and 3 in English and French, plain and OSRM output |
| c | Every edge on both islands has `drive_on_right = false`; OSRM steps say `driving_side: left` |
| d | A flood polygon or a point accident on the M1 moves the route to Royal Road; closing both roads, or covering the whole network, returns 442 `blocked_by_closure` with the right ids |
| e | A 10 km/h live speed on the M1 moves the route; a 100 km/h one does not; clearing it brings the M1 back |
| f | Main island to Rodrigues: Valhalla 170, gateway helper 442 `different_islands` |

Also tested: the one-way street, three slow drivers on the M1 rerouting
traffic end to end, two drivers not being enough, speeds expiring after 15
minutes, the traffic job pulling three trips each way from a stand-in backend,
moving the route off the M1 and posting the M1 way ids with `fwd` and `bwd`,
and the committed `.osm` matching its generator.

The test network config sets `loki.service_defaults.minimum_reachability` to
1, because the Rodrigues road in it has only three nodes; real data keeps the
default (50).
