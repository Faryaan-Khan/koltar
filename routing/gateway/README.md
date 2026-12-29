# Routing gateway

The one HTTP service the app, the web map and the backend talk to. It sits in front of
Valhalla (routing) and Photon (place search) and implements the Routing part of the project
contract (`contracts.md`, sections 2, 3 and 5); [`docs/api.md`](../docs/api.md) has the details.

Python 3.11+, standard library only. Place search reuses [`search/mu_search`](../search/README.md).

| Endpoint | What the gateway does |
|---|---|
| `POST /route` | Checks both ends are on the same island, keeps the language to `en-US`/`en-GB`/`fr-FR`, sets `date_time` to "leave now" when missing, adds active closures the caller did not already send as `exclude_polygons`, passes the request to Valhalla, adds `X-Closures-Applied`, explains 442 errors with `reason` |
| `GET /search`, `GET /reverse` | `mu_search`: Photon results merged with local place names |
| `GET /health` | Valhalla and Photon status, closures and traffic age, map data date; 503 when Valhalla or Photon is down |
| `GET /status` | What the background work last did: live traffic loads (time, counts, state) and the closures feed |
| `GET /fonts/{fontstack}/{range}.pbf` | Map label glyphs from `GLYPHS_DIR`, trying each name of a comma-separated stack in order |

## Run

```sh
cd gateway
PYTHONPATH=../search VALHALLA_URL=http://localhost:8002 PHOTON_URL=http://localhost:2322 \
  API_URL=https://api.example.mu python3 -m mu_gateway
```

In production it runs from the compose file in [`deploy/`](../deploy/).

### Settings

| Variable | Default | Meaning |
|---|---|---|
| `PORT`, `HOST` | `8080`, `0.0.0.0` | Where the gateway listens |
| `VALHALLA_URL` | `http://localhost:8002` | Valhalla service |
| `PHOTON_URL` | `http://localhost:2322` | Photon service |
| `API_URL` | unset | Base URL of the backend; closures are read from `<API_URL>/v1/closures.geojson`. Unset means no closures. `BACKEND_URL` is read when `API_URL` is unset |
| `LOCAL_NAMES` | `local-names.resolved.json` | Resolved local place names (built by `search/build.sh check`); missing file means Photon only |
| `TRAFFIC_JOB` | unset | `package.module:factory` of the live traffic job to run inside the gateway, normally `mu_routing.traffic_job:factory` (below). Unset: no job in this process |
| `TRAFFIC_TAR` | unset | Valhalla's live traffic file; the job writes it, and its status file `traffic.status.json` sits next to it |
| `TRAFFIC_STATUS` | next to `TRAFFIC_TAR` | Status file of a traffic job running in its own process, read for `/status` |
| `CLOSURES_INTERVAL_S` | `60` | Seconds between closure feed reads |
| `CLOSURES_MAX_STALE_S` | `1800` | How long the last good feed is used when reads fail |
| `MAX_EXCLUDE_LENGTH_M` | `10000` | Must equal Valhalla's `service_limits.max_exclude_polygons_length` |
| `MAX_EXCLUDE_VERTICES` | `100` | Must equal Valhalla's `service_limits.max_exclude_polygons_vertices` |
| `DATA_DATE` | from Valhalla | Overrides `data_date` in `/health` (otherwise the tile set's date from Valhalla's `/status`) |
| `CORS_ORIGIN` | `*` | `Access-Control-Allow-Origin` on every answer; empty turns CORS off |
| `GLYPHS_DIR` | unset | Folder of glyph PBFs, one sub-folder per font stack (`build/glyphs/fonts` from `tiles/fonts/build_glyphs.sh`). Unset: `/fonts` answers 404 |

The traffic job itself reads `API_URL`, `INTERNAL_TOKEN`, `TRAFFIC_TAR` and `TRAFFIC_INTERVAL_S`
(see [`valhalla/README.md`](../valhalla/README.md#live-speeds)).

## Route details

**Islands.** Every location must fall in the `mu` or `rod` box (shared with search, `mu_search/islands.py`).
Otherwise the gateway answers without asking Valhalla: 400 with `error_code` 442 and
`reason` `outside_coverage`, or `different_islands` when both islands appear in one trip.

**Language.** The App sends `directions_options.language` (`en-US` or `fr-FR`); `language` is read
when it is missing. `en-US`, `en-GB` and `fr-FR` are kept, any other `fr…` becomes `fr-FR` and anything
else `en-GB`. Both fields are set to the result. French answers get the exit ordinals fixed for screen
and voice ("1re sortie", "3e sortie"); street names such as "Rue du 1er Mai" are left alone.

**Closures.** The feed gives each area's `id`, `type` (`admin`, `closure`, `flood`), `until` and, for
merged areas, `count`; areas whose `until` has passed are dropped (`expires_at` is read when `until` is
missing). The App adds the feed to its own `exclude_polygons`: a feed ring equal to one the caller sent,
after rounding to 6 decimals, is not added again, and the caller's copy counts as that closure's (it
fits any limit and is named in `closure_ids`). Polygons are sent as they are (outer ring only; holes are ignored so the whole area is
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

## Map label glyphs

MapLibre draws labels from signed distance field glyphs fetched by 256-code-point range. The
styles set `"glyphs": "<gateway>/fonts/{fontstack}/{range}.pbf"`, and the gateway answers from
`GLYPHS_DIR/<font name>/<range>.pbf`:

- The stack in the URL is percent-encoded and may list several names separated by commas
  (`Atkinson%20Hyperlegible%20Next%20Bold%2CAtkinson%20Hyperlegible%20Next%20Regular`). The first
  name that has the range answers; none gives 404, and so does a range that was not built
  (only `0-255`, `256-511`, `8192-8447` and `8448-8703` are, see
  [`tiles/README.md`](../tiles/README.md#label-fonts)). MapLibre leaves out characters whose range
  is missing and draws the rest of the label.
- Answers are `application/x-protobuf` with `Cache-Control: public, max-age=2592000` (30 days) and
  an `ETag`; `If-None-Match` gets 304.
- Only names of letters, digits, spaces, `-` and `_` (at most 8 per stack) and ranges like
  `0-255.pbf` that start at a multiple of 256 are looked up; anything else is 400. The file found
  must resolve inside `GLYPHS_DIR`, so `..`, encoded slashes, absolute paths and symlinks out of
  the folder never reach another file.

## Live traffic

The routing engine's traffic job (`mu_routing.traffic_job`) takes probe batches from the backend's
`GET /v1/internal/probes`, loads the 15-minute median speeds into Valhalla's `traffic.tar` every
5 minutes and posts them back to `POST /v1/internal/segment-speeds`. In the compose setup it runs in
the gateway process (`TRAFFIC_JOB=mu_routing.traffic_job:factory`); it can also run on its own with
`python -m mu_routing.traffic_job`, and the gateway then reads its status file.

A job is any object with `start()`, `status() -> dict` and `close()`, made by
`factory(valhalla_url=...)`. When the factory cannot start (no `API_URL` or `INTERNAL_TOKEN`), the
gateway logs it and keeps routing without live traffic.

`GET /status`:

```json
{"traffic": {"state": "ok", "runs_in": "gateway", "age_s": 74,
             "last_load_at": "2026-12-30T08:15:00+04:00", "last_run_at": "2026-12-30T08:15:00+04:00",
             "interval_s": 300, "batches": 212, "matched_batches": 205, "failed_batches": 0,
             "edges": 311, "written": 40, "cleared": 12, "posted": 298, "stored": 298,
             "pull_ok": true, "load_ok": true, "post_ok": true, "errors": []},
 "closures": {"age_s": 12, "active": 3, "generated_at": "2026-12-30T08:16:00+04:00"}}
```

`state` is `ok` after a load in the last 15 minutes, `stale` when the last load is older or there has
been none yet, and `off` when no job runs here and no status file is set. `/health` reports the same
load's age as `traffic_age_s`.

The gateway no longer has a push endpoint for speeds: `POST /internal/speeds` left the contract when the
backend started keeping probes for the job to pull, and now answers 404.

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
bodies are never logged. The gateway takes no driver traces; the traffic job holds per-edge speeds and
opaque per-batch trip ids in memory for 15 minutes and sends the backend only per-road medians seen by
at least 3 distinct trips.
