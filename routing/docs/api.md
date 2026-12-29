# Routing and search API (v0.2)

One routing server answers the app, the web map and the backend. It runs three
processes behind one small gateway:

- Valhalla (routing, map matching, live speeds)
- Photon (place search and reverse lookup)
- the gateway (adds closures and floods to every route, merges local place names into search, keeps traffic fresh)

Map tiles are static files and are not served by this server.

Base URL: `https://<routing host>` (host is still to be chosen). All responses are JSON, UTF-8.

## Islands

| id | Area | Map pack | Routing |
|---|---|---|---|
| `mu` | Mauritius main island | `mauritius.pmtiles` | yes |
| `rod` | Rodrigues | `rodrigues.pmtiles` | yes (no road link to `mu`) |

A route whose start and end are on different islands returns error 442 with `"reason": "different_islands"`
(the gateway checks this before asking Valhalla), which the app shows as
"These places are on different islands" / "Ces lieux sont sur des îles différentes".

## 1. Route: `POST /route`

The body is a Valhalla route request. The app's turn-by-turn engine (Ferrostar's Valhalla adapter) posts it
as is. Fields the app should send:

```json
{
  "locations": [{"lat": -20.2632, "lon": 57.4791}, {"lat": -20.1609, "lon": 57.4989}],
  "costing": "auto",
  "costing_options": {"auto": {}},
  "units": "kilometers",
  "language": "en-GB",
  "format": "osrm",
  "banner_instructions": true,
  "voice_instructions": true,
  "alternates": 2
}
```

- `costing`: `auto`, `motorcycle`, `bus`, `truck`, `pedestrian`.
- `language`: `en-GB` or `fr-FR`. Anything else is replaced with `en-GB`.
- `format: "osrm"` plus `banner_instructions` and `voice_instructions` is what Ferrostar reads. Leave `format`
  out to get Valhalla's own JSON (the web map uses this).
- `date_time` may be sent; when left out the gateway always sets `{"type": 0}` (leave now). Valhalla ignores live
  speeds on requests without it.

What the gateway adds before passing the request to Valhalla:

- Every active closure and flooded area from the backend, as `exclude_polygons`. Polygons the caller already
  sent are kept. A route that can only be made by crossing one returns 442 with
  `"reason": "blocked_by_closure"` and `"closure_ids": [...]`, the ids of the blocking items.
- A start point inside a closure still gets a route out of it.
- Valhalla's limits for these areas are raised to 200 km of total edge length and 5,000 points
  (`MAX_EXCLUDE_LENGTH_M`, `MAX_EXCLUDE_VERTICES`; the gateway and Valhalla must use the same values).
- French roundabout ordinals are corrected ("1re sortie", "2e sortie"). Street names come out as signposted;
  `name:fr` is not swapped in.
- Driving on the left, roundabout exit counting and motorway refs (M1, M2, M3) come from the map data; nothing to send.

Response header `X-Closures-Applied: <count>` tells the app how many closures were avoided.

## 2. Search: `GET /search` (also `GET /api`)

`/search?q=caudan&lang=fr&lat=-20.16&lon=57.50&limit=8&island=mu`

The same search answers at Photon's own path with Photon's parameters, so a client written for Photon works
unchanged: `/api?q=caudan&lang=fr&limit=8&bbox=56.5,-20.6,63.6,-19.6&lat=-20.16&lon=57.50`.

| param | required | notes |
|---|---|---|
| `q` | yes | as the user types; 2 characters or more |
| `lang` | no | `en` (default) or `fr`; picks `name:en` / `name:fr` when OSM has them |
| `lat`, `lon` | no | bias results toward the user |
| `limit` | no | 1 to 20, default 8 |
| `island` | no | `mu` or `rod` to keep results on one island |
| `bbox` | no | `minLon,minLat,maxLon,maxLat` (Photon's order); only results inside it. With `island`, the overlap of the two. A box that misses both islands, or has min above max, is a `400` |

Response: GeoJSON FeatureCollection (Photon's format). Each feature's `properties` has at least
`name`, `osm_type`, `osm_id`, `osm_key`, `osm_value`, `city`, `district`, `island`, and `source`
(`osm` or `local` for names from our own list, such as "Jumbo Phoenix" or "Pont Fer"). Local hits also carry
`osm_name` (the name OSM uses) and `category`.

If the search index is down and nothing in the local list matches, the answer is `503`.

## 3. Reverse: `GET /reverse?lat=&lon=&lang=&limit=`

Same response shape, nearest road or place first. `limit` is optional (default 1). A point outside both islands
returns an empty `features` list.

## 4. Live speeds: `POST /internal/speeds` (backend only)

The backend sends batches of anonymous driver traces it has already cleaned (no user id, no device id, trips cut
into pieces of at most 2 minutes, start and end trimmed by 200 m so homes are not stored).

Auth: `Authorization: Bearer <ROUTING_INGEST_TOKEN>` (shared secret, set as an environment variable on both sides).

```json
{"traces": [{"trip": "a1b2c3", "points": [{"lat": -20.2441, "lon": 57.4893, "t": 1767052800}, {"lat": -20.2450, "lon": 57.4901, "t": 1767052806}]}]}
```

`trip` is optional: a random token the backend makes per trip (new for every trip, never linked to a user), so one
driver on a long road counts once. Pieces without it each count as a separate driver.

The gateway map-matches each trace, turns it into a speed per road segment, and every 5 minutes writes the
median of the last 15 minutes into Valhalla's live traffic file. Segments with fewer than 3 traces keep their
normal speed. Answer: `202 {"accepted": <traces>}`.

## 5. Closures feed (backend provides, gateway reads)

The gateway reads `GET <BACKEND_URL>/v1/closures.geojson` every 60 seconds. Expected shape:

```json
{"type": "FeatureCollection", "features": [{
  "type": "Feature",
  "geometry": {"type": "Polygon", "coordinates": [[[57.50, -20.16], [57.51, -20.16], [57.51, -20.17], [57.50, -20.17], [57.50, -20.16]]]},
  "properties": {"id": "rpt_123", "kind": "flood", "expires_at": "2026-12-30T10:00:00Z"}
}]}
```

- `kind`: `flood`, `closure`, `accident`.
- Points or lines are also accepted; the gateway turns them into a 25 m polygon.
- Expired items are skipped. If the feed cannot be read, the last good copy is used for up to 30 minutes.

## 6. Health: `GET /health`

`{"valhalla": "ok", "photon": "ok", "closures_age_s": 12, "traffic_age_s": 240, "data_date": "2026-12-28"}`

## Errors

Valhalla's error body is passed through: `{"error_code": 442, "error": "No path could be found for input", "status_code": 400}`.
With `format: "osrm"` errors are OSRM-shaped (`{"code": "NoRoute", "message": ...}`) with `error_code` and `reason` added,
so one check on `error_code` works for both.
The gateway adds `reason` where it knows more (`blocked_by_closure`, `different_islands`, `outside_coverage`).
