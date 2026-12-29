# Routing gateway

The one HTTP service the app, the web map and the backend talk to. It sits in front of
Valhalla (routing) and Photon (place search) and implements [`docs/api.md`](../docs/api.md).

Python 3.11+, standard library only. Place search reuses [`search/mu_search`](../search/README.md).

| Endpoint | What the gateway does |
|---|---|
| `POST /route` | Checks both ends are on the same island, forces `en-GB`/`fr-FR`, sets `date_time` to "leave now" when missing, adds active closures as `exclude_polygons`, passes the request to Valhalla, adds `X-Closures-Applied`, explains 442 errors with `reason` |
| `GET /search`, `GET /reverse` | `mu_search`: Photon results merged with local place names |
| `POST /internal/speeds` | Bearer-token check, trace checks, hands traces to the speed sink, answers `202 {"accepted": n}` |
| `GET /health` | Valhalla and Photon status, closures and traffic age, map data date |

## Run

```sh
cd gateway
PYTHONPATH=../search VALHALLA_URL=http://localhost:8002 PHOTON_URL=http://localhost:2322 \
  BACKEND_URL=https://api.example.mu python3 -m mu_gateway
```

In production it runs from the compose file in [`deploy/`](../deploy/).

### Settings

| Variable | Default | Meaning |
|---|---|---|
| `PORT`, `HOST` | `8080`, `0.0.0.0` | Where the gateway listens |
| `VALHALLA_URL` | `http://localhost:8002` | Valhalla service |
| `PHOTON_URL` | `http://localhost:2322` | Photon service |
| `BACKEND_URL` | unset | Base URL of the reports backend; closures are read from `<BACKEND_URL>/v1/closures.geojson`. Unset means no closures |
| `LOCAL_NAMES` | `local-names.resolved.json` | Resolved local place names (built by `search/build.sh check`); missing file means Photon only |
| `ROUTING_INGEST_TOKEN` | unset | Shared secret for `/internal/speeds`. Unset turns the endpoint off (503) |
| `SPEED_SINK` | unset | `package.module:factory` of the live speed sink (below). Unset: traces are accepted and dropped |
| `CLOSURES_INTERVAL_S` | `60` | Seconds between closure feed reads |
| `CLOSURES_MAX_STALE_S` | `1800` | How long the last good feed is used when reads fail |
| `MAX_EXCLUDE_LENGTH_M` | `10000` | Must equal Valhalla's `service_limits.max_exclude_polygons_length` |
| `MAX_EXCLUDE_VERTICES` | `100` | Must equal Valhalla's `service_limits.max_exclude_polygons_vertices` |
| `DATA_DATE` | from Valhalla | Overrides `data_date` in `/health` (otherwise the tile set's date from Valhalla's `/status`) |
| `CORS_ORIGIN` | `*` | `Access-Control-Allow-Origin` for public endpoints (not `/internal/*`); empty turns CORS off |

## Route details

**Islands.** Every location must fall in the `mu` or `rod` box (shared with search, `mu_search/islands.py`).
Otherwise the gateway answers without asking Valhalla: 400 with `error_code` 442 and
`reason` `outside_coverage`, or `different_islands` when both islands appear in one trip.

**Closures.** Polygons are sent as they are (outer ring only; holes are ignored so the whole area is
avoided). Points and lines become 25 m buffers: an 8-sided polygon per point, a box per line segment.
Valhalla caps the total perimeter and vertex count of `exclude_polygons` (defaults 10 km and 100
vertices). Caller polygons count first, then closures nearest the trip's locations, until the cap; any
left out are logged. Raise both caps in the Valhalla config (the compose file uses 200 km and 5,000) and
set the two `MAX_EXCLUDE_*` variables to match.

Valhalla never blocks the road a trip starts on, so a start point inside a closure still gets a route out.

**When Valhalla finds no route** (442, or 171 for a location with no road left), and closures were
applied, the gateway probes: first with every closure open; if a route exists, it closes the closures
that route crosses and tries again, adding whatever the next route crosses, until no route is left (at
most 4 probes). The answer is then

```json
{"error_code": 442, "error": "No path could be found for input", "status_code": 400,
 "reason": "blocked_by_closure", "closure_ids": ["rpt_north", "rpt_south"]}
```

If there is no route even with every closure open, Valhalla's error is passed through unchanged.

With `"format": "osrm"` (what the turn-by-turn engine sends) errors keep Valhalla's OSRM shape, with
`error_code`, `reason` and `closure_ids` added:
`{"code": "NoRoute", "message": "Impossible route between points", "error_code": 442, "reason": "different_islands"}`.

`X-Closures-Applied` is on every `/route` answer, errors included.

## Live speeds: the sink interface

`/internal/speeds` checks the token and the body, then hands the traces to a **speed sink**. The sink
belongs to the routing engine (`valhalla/`): it map-matches traces against Valhalla, works out speeds
per road segment, keeps the 15-minute median and writes Valhalla's live traffic file every 5 minutes.

What the gateway guarantees about each `Trace` it passes on (`mu_gateway/speeds.py`):

- 2 to 600 points, each `TracePoint(lat, lon, t)` with `t` in Unix seconds;
- every point inside one island's box, and `trace.island` is `"mu"` or `"rod"`;
- `t` never goes back;
- at most 1,000 traces per call. Traces that fail a check are dropped and not counted in `accepted`.

What a sink provides:

```python
class SpeedSink(Protocol):
    def submit(self, traces: Sequence[Trace]) -> None: ...   # queue and return fast; may raise SinkBusy (-> 503 + Retry-After)
    def traffic_age_s(self) -> float | None: ...             # seconds since the traffic file was last written; None if never
    def close(self) -> None: ...                              # stop background work at shutdown
```

To plug one in, expose a factory and point `SPEED_SINK` at it:

```python
# valhalla/live_speeds/sink.py
def create(valhalla_url: str) -> SpeedSink:
    return LiveSpeedSink(valhalla_url, traffic_tar=os.environ["TRAFFIC_TAR"])
```

```sh
SPEED_SINK=live_speeds.sink:create
```

`submit` runs on the request thread, so it should only queue. The sink's module and any libraries it
needs must be in the gateway image (see `deploy/gateway.Dockerfile`). In the compose setup the gateway
and Valhalla share the data volume, so the sink can write `traffic.tar` where Valhalla reads it.

`DiscardingSpeedSink` is the stand-in used until the real sink is set.

## Tests

```sh
cd gateway
python3 -m pytest -q                         # or: python3 -m unittest discover -s tests -t .
```

The unit and HTTP tests start local stand-ins for Valhalla, Photon and the backend on 127.0.0.1 and
need no network.

`tests/test_valhalla_live.py` runs the gateway against a real Valhalla on a nine-node road network
built during the test (two parallel roads, closures on one or both). It runs when the Valhalla tools
and the `osmium` module are installed, and is skipped otherwise:

```sh
pip install pyvalhalla osmium pytest
python3 -m pytest -q tests/test_valhalla_live.py
```

## Privacy

The access log records method, path, status and time only. Query strings (search text, positions) and
bodies are never logged. Speed traces are passed to the sink and not stored by the gateway.
