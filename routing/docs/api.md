# Routing and search API (v0.3)

The project contract (`contracts.md`, sections 2, 3 and 5) is binding; this page gives the details of
how the routing server meets it.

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
  "directions_options": {"language": "en-US", "units": "kilometers"},
  "format": "osrm",
  "banner_instructions": true,
  "voice_instructions": true,
  "alternates": 2
}
```

- `costing`: `auto`, `motorcycle`, `bus`, `truck`, `pedestrian`.
- `directions_options.language` (or `language`): `en-US`, `en-GB` or `fr-FR`. Other French tags become
  `fr-FR`, anything else `en-GB`; the gateway sets both fields to the result.
- `format: "osrm"` plus `banner_instructions` and `voice_instructions` is what Ferrostar reads. Leave `format`
  out to get Valhalla's own JSON (the web map uses this).
- `date_time` may be sent; when left out the gateway always sets `{"type": 0}` (leave now). Valhalla ignores live
  speeds on requests without it.

What the gateway adds before passing the request to Valhalla:

- Every active closure and flooded area from the backend, as `exclude_polygons`. Polygons the caller already
  sent are kept, and a feed polygon equal to one of them (points rounded to 6 decimals) is not added twice,
  so the App can send the closures feed itself as the contract says. A route that can only be made by crossing one returns 442 with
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

## 4. Live speeds (the routing server pulls)

There is no push endpoint: the routing server's traffic job pulls `GET <API_URL>/v1/internal/probes`
every 5 minutes with `Authorization: Bearer <INTERNAL_TOKEN>`, map-matches each batch (one batch is one
trip), loads the median of the last 15 minutes per road segment into Valhalla's live traffic file, and
posts the same speeds to `POST <API_URL>/v1/internal/segment-speeds` as
`{wayId, dir, kph, freeFlowKph, samples, distinctTrips, at: {lat, lng, bearing}}`. Segments seen by fewer
than 3 distinct trips keep their normal speed and are never posted. The backend's `docs/openapi.yaml`
has the exact shapes. `POST /internal/speeds` was removed in v0.3.

## 5. Closures feed (backend provides, gateway reads)

The gateway reads `GET <API_URL>/v1/closures.geojson` every 60 seconds. Expected shape:

```json
{"type": "FeatureCollection", "generatedAt": "2026-12-30T08:15:00+04:00", "features": [{
  "type": "Feature",
  "geometry": {"type": "Polygon", "coordinates": [[[57.50, -20.16], [57.51, -20.16], [57.51, -20.17], [57.50, -20.17], [57.50, -20.16]]]},
  "properties": {"id": "rpt_123", "type": "flood", "until": "2026-12-30T14:00:00+04:00", "count": 2}
}]}
```

- `type`: `admin`, `closure`, `flood`. `until` is the area's end (or null); `count` is set on merged areas.
  The older `kind` and `expires_at` are still read when `type` or `until` is missing.
- Points or lines are also accepted; the gateway turns them into a 25 m polygon.
- Expired items are skipped. If the feed cannot be read, the last good copy is used for up to 30 minutes.

## 6. Health and status: `GET /health`, `GET /status`

`/health`: `{"valhalla": "ok", "photon": "ok", "closures_age_s": 12, "traffic_age_s": 240, "data_date": "2026-12-28"}`,
503 when Valhalla or Photon is down.

`/status`: the last live traffic load (`traffic.last_load_at`, its age, counts of batches, edges and posted
speeds, `state` `ok` / `stale` / `off`) and the closures feed (`age_s`, `active`, `generated_at`). Always 200.

## Errors

Valhalla's error body is passed through: `{"error_code": 442, "error": "No path could be found for input", "status_code": 400}`.
With `format: "osrm"` errors are OSRM-shaped (`{"code": "NoRoute", "message": ...}`) with `error_code` and `reason` added,
so one check on `error_code` works for both.
The gateway adds `reason` where it knows more (`blocked_by_closure`, `different_islands`, `outside_coverage`).
