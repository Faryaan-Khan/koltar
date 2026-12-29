# Backend API (v1)

Base URL: `https://<worker host>/v1`. JSON in and out (UTF-8). Times are ISO 8601 with offset; the server writes Mauritius Time (`+04:00`). Coordinates are WGS 84 `{ "lat": -20.16, "lng": 57.50 }`.

Errors: `{ "ok": false, "error": "<code>", "message": "<English text>" }` with HTTP 400, 401, 403, 404, 409, 413, 422 or 429 (`Retry-After` header on 429). Error codes are stable; the app translates them, the server never sends French text for errors.

Languages: every user-facing text the server produces is sent in both languages as `{ "en": "...", "fr": "..." }`. The app picks one.

## Who can call what

| Group | Auth | Used by |
|---|---|---|
| Open data | none | App, web map, anyone reading the feeds |
| Driver | `Authorization: Bearer <Firebase ID token>` (anonymous sign-in is enough) and `X-Firebase-AppCheck` (Play Integrity on Android, App Attest on iPhone) | App |
| Traffic intake | `X-Firebase-AppCheck` only, never an account token | App, only when the driver has turned speed sharing on |
| Internal | `Authorization: Bearer <INTERNAL_TOKEN>` (shared secret) | Routing team's jobs |
| Admin | Firebase ID token with `admin` claim and second factor | Moderation on the web map |

## Report types

| `type` | `subtype` values | Lives for (before votes) |
|---|---|---|
| `jam` | `moderate`, `heavy`, `standstill` | 30 min |
| `police` | `visible` | 60 min |
| `accident` | `minor`, `major` | 90 min |
| `hazard` | `object`, `pothole`, `stopped_vehicle`, `animal`, `oil`, `roadworks` | 2 h |
| `flood` | `passable`, `impassable` | 3 h |
| `closure` | `closed` (optional `until`) | 6 h, or `until` |
| `traffic_light` | `not_working` | 12 h |
| `camera` | `fixed` | 30 days; shown only after 3 confirmations from established accounts |
| `camera` | `mobile` | 2 h |

A "still there" vote pushes the end time out by the type's life again (capped at 3 × the life); "gone" votes end it early.

`subtype` may be left out for types with a single subtype (`police`, `closure`, `traffic_light`); `jam`, `accident`, `hazard`, `flood` and `camera` need it. A fixed camera and a mobile speed check are different things: they never merge into each other.

Same-type cooldown per account (the app can grey out the button for the same time): 5 min for `police`, `camera`, `closure` and `traffic_light`, 2 min for the others; 20 reports per account in any hour, all types. Both are measured on report times (`fix.at`). Over either limit the server answers `429` `report_cooldown` with `Retry-After` in seconds. The full list is under Rate limits.

## Rate limits

An account is the anonymous Firebase user of one install, so "per account" is per install. The limits below come from `src/api/ratelimit.js` and `src/reports/abuse.js`. Request limits are token buckets: a burst of N, then refilled at a steady rate. They are kept per Worker instance, so treat them as the most a client may send; the Cloudflare rule in front (`docs/deployment.md`) may cut in earlier for a single IP.

| Scope | Applies to | Limit | Over the limit |
|---|---|---|---|
| Per account | `POST /v1/reports`, `POST /v1/reports/{id}/votes` and `POST /v1/devices`, together | 10 at once, then 1 every 6 s (10 a minute; at most 610 in an hour) | `429` `rate_limited` |
| Per account, reports | uploads accepted (merged ones included, retries of the same `clientId` not) | 40 per rolling hour of arrival | `429` `rate_limited` |
| Per account, reports | same `type`, by report time | 1 per 2 min (`jam`, `accident`, `hazard`, `flood`); 1 per 5 min (`police`, `closure`, `traffic_light`, `camera`) | `429` `report_cooldown` |
| Per account, reports | all types, by report time | 20 in any hour | `429` `report_cooldown` |
| Per account, votes | | No limit of their own beyond the shared per-account bucket. One vote per account per report: a new vote replaces the earlier one. | |
| Per IP | open data: `GET` routes and `POST /v1/reports/along-route` | 600 at once, then 10 a second | `429` `rate_limited` |
| Per IP | driver and admin writes: reports, votes, devices, admin routes | 120 at once, then 2 a second | `429` `rate_limited` |
| Per IP | `POST /v1/probes` | 600 at once, then 5 a second | `429` `rate_limited` |

Probes have no account by design (`docs/privacy.md`), so their only limit is per IP, loose because many phones share one address behind mobile carrier NAT. There is no per App Check token limit: every install presents a token for the same Firebase app, and tokens are short-lived, so a limit keyed on the token would either be one bucket for every driver or reset each time the token changes. App Check decides whether a request comes from the genuine app; the per-IP bucket and the Cloudflare rule handle volume.

What the app should do:

- Read `Retry-After` (seconds) on every `429`.
- `rate_limited`: keep the request (a queued report stays queued) and send it again after `Retry-After`.
- `report_cooldown`: drop the report; its time is fixed, so it will not be accepted later. Use `Retry-After` to grey out that report button.
- Keep its own limits the same as the server's, so drivers rarely see a refusal: at most 1 report of the same type per 2 min (5 min for `police`, `closure`, `traffic_light`, `camera`), at most 20 reports an hour, and when emptying the offline queue no more than 10 requests at once and then one every 6 s.

## Open data

### `GET /v1/health`
`{ "ok": true, "version": "0.3.0" }`

### `GET /v1/reports?bbox=west,south,east,north`
Published, unexpired reports in the box (max box 0.5° × 0.5°). Cached 15 s.
```json
{
  "generatedAt": "2026-12-30T08:15:00+04:00",
  "reports": [
    {
      "id": "r_7Gk2...",
      "type": "accident",
      "subtype": "major",
      "lat": -20.2391, "lng": 57.4967,
      "heading": 182,
      "createdAt": "2026-12-30T08:01:12+04:00",
      "expiresAt": "2026-12-30T09:31:12+04:00",
      "confidence": 0.82,
      "confirmations": 4,
      "lastConfirmedAt": "2026-12-30T08:12:40+04:00",
      "text": { "en": "Major accident", "fr": "Accident grave" }
    }
  ]
}
```
`heading` is the direction of travel of the reporter (degrees, 0 = north), so the app can show only reports on the driver's side of a dual carriageway. It is `null` when unknown.
Closures also carry `"until"`: the end time the reporter gave, or `null` when none was given (the report then ends with its life).
Fixed cameras appear here only once confirmed by three established accounts. Until then the open list never includes them; their reporter sees them in the `POST` response.

Unconfirmed fixed cameras for established accounts: the request may carry the driver headers (`Authorization: Bearer <Firebase ID token>` and `X-Firebase-AppCheck`). Both are then checked as on any driver route, so a bad or missing token gives `401` `unauthenticated` or `app_check_failed`; leave `Authorization` off for the open list. When the account is established (trust 0.5 or more: a few days old with a clean record), the list also holds fixed cameras still waiting for confirmations, each with two more fields:
```json
{ "id": "r_Xc81...", "type": "camera", "subtype": "fixed", "...": "...", "unconfirmed": true, "confirmationsMissing": 2 }
```
The app shows them marked as unconfirmed and never speaks them in navigation. Reports without `unconfirmed` are confirmed. An answer to a request with a token is sent with `cache-control: private, no-store`; the open answer stays `public, max-age=15`. `POST /v1/reports/along-route`, the CAP feed and push never include unconfirmed cameras, whoever asks.

### `POST /v1/reports/along-route`
Body: `{ "polyline6": "<encoded route, precision 6>", "bufferM": 60 }`. Returns the same shape as `GET /v1/reports`, ordered by distance along the route, each with `distanceAlongM`. For the app's "on your route" list and voice warnings.

### `GET /v1/warnings`
Active official warnings (cyclone classes, heavy and torrential rain) from the Mauritius Meteorological Services.
```json
{
  "generatedAt": "...",
  "source": "mms-cap",
  "fetchedAt": "...",
  "warnings": [
    {
      "id": "w_cyclone_mauritius_alvin",
      "kind": "cyclone",
      "level": "class_2",
      "area": "mauritius",
      "system": "ALVIN",
      "issuedAt": "...",
      "expiresAt": "...",
      "severity": "Severe",
      "drivingImpact": "caution",
      "headline": { "en": "Cyclone warning Class II in force", "fr": "Avis de cyclone de classe II en vigueur" },
      "advice": { "en": "...", "fr": "..." },
      "sourceUrl": "https://..."
    }
  ]
}
```
`kind`: `cyclone` (`level`: `class_1` … `class_4`, `termination`) or `rain` (`level`: `heavy`, `torrential`). `area`: `mauritius` | `rodrigues`.
These `kind` and `level` values are stable: they keep their meaning and are never renamed. New ones may be added (another MMS warning type, or a new level for an existing kind) without a new API version, so the app must ignore a warning whose `kind` it does not know, and ignore a `level` it does not know on a known kind: it still shows that warning's `headline` and `advice`, but applies no level-specific rule of its own, so a new cyclone level is never hidden. Unknown `severity` and `drivingImpact` values are ignored the same way.
`source`: `mms-cap` (MMS CAP feed), `mms-html` (bulletin pages, fallback) or `null` when neither could be read; in that case the app shows "warnings unavailable", never "no warnings".
`id` stays the same while a warning changes level (`w_cyclone_<area>_<storm name or season>`, `w_rain_<area>_<start day>`). `system` is the storm name when MMS gives one. `severity` is CAP-style (`Minor` … `Extreme`); `drivingImpact` is `none` | `caution` | `avoid` | `stay_home`. `expiresAt` is `null` when the source gives no end time. See `docs/warnings-source.md`.

### `GET /v1/closures.geojson`
GeoJSON FeatureCollection of areas routing must avoid, for Valhalla `exclude_polygons`. Cached 30 s.
- Sources: admin closures in force, and published `closure` and `flood`/`impassable` reports that passed the routing gate (well corroborated or backed by independent evidence; a lone report never reroutes anyone).
- Each report is a box 40 m either side of its point. Boxes that touch or overlap are merged into one box, repeatedly, until none touch. Admin closures keep their drawn shape.
- At most 50 features, worst first: admin closures, then closures, then impassable floods; then higher confidence; then newest.
- Polygon coordinates are `[lng, lat]`, 6 decimals, closed counter-clockwise rings.
```json
{
  "type": "FeatureCollection",
  "features": [
    {
      "type": "Feature",
      "geometry": { "type": "Polygon", "coordinates": [[[57.524616, -20.31636], [57.525384, -20.31636], [57.525384, -20.315371], [57.524616, -20.315371], [57.524616, -20.31636]]] },
      "properties": { "id": "r_7Gk2...", "type": "closure", "until": "2026-12-30T18:00:00+04:00", "sources": ["r_7Gk2...", "r_Q9b1..."] }
    }
  ]
}
```
`id` and `type` (`admin` | `closure` | `flood`) are the worst source's; `until` is the latest end among the sources, `null` for an open-ended admin closure; `sources` lists every id merged into the feature.

### `GET /v1/cap.xml`, `GET /v1/cap/{id}.xml`
Atom feed of published road incidents and official warnings, each a CAP 1.2 document with an English (`en-MU`) and a French (`fr-MU`) `<info>` block. Signed: `x-feed-signature: ed25519;kid=<id>;sig=<base64url>` over the exact body; key at `GET /v1/.well-known/feed-signing-key.json`.

## Driver

### `POST /v1/reports`
```json
{
  "type": "jam",
  "subtype": "heavy",
  "lat": -20.2391, "lng": 57.4967,
  "heading": 182,
  "fix": { "lat": -20.2390, "lng": 57.4969, "accuracyM": 8, "speedKph": 12, "at": "2026-12-30T08:01:10+04:00" },
  "clientId": "6f1c...",
  "until": null
}
```
`fix` is the phone's GPS fix when the button was pressed; the report must be within 500 m of it. `fix.at` is the report time: the report's `createdAt`, and its life runs from it.

Reports made with no signal: the app keeps the report in its queue with the fix it had when the button was pressed and sends it unchanged when signal returns. The server accepts it while `fix.at` is at most 24 h before arrival and the report's life has not ended (`fix.at` + the type's life, or `until` for a closure that has one); otherwise it answers `422` `report_too_old` and the app drops it. `fix.at` more than 30 s in the future is `400` `stale_fix`. A late report that matches a report still on the map counts as a confirmation of it as seen at `fix.at`; one with under 5 min of life left is published but not pushed.

`clientId` is a random id the app makes per report so a retried upload from the offline queue is not counted twice: a retry with the same `clientId` returns the original answer, even after the report has ended.
`until` is accepted only for `closure`: ISO 8601, in the future and at most 7 days ahead (longer works go through admin closures).
Response `201`: `{ "ok": true, "report": { ...as in GET, plus "status": "published" | "pending" }, "merged": false }`. A fixed camera's report also has `"awaitingConfirmations"`: how many more confirmations it needs before others see it (0 once shown). When a report of the same type already exists within 150 m in the same direction, the new one is counted as a confirmation of it: `200` with `"merged": true` and that report.

### `POST /v1/reports/{id}/votes`
`{ "vote": "still_there" | "gone", "fix": { ... } }` — the voter must be within 1 km, with the same fix rules as for reports. Response: the updated report, or `{ "ok": true, "removed": true }`. Voting on a report that has expired or been taken down gives `409` `report_not_active`. An unconfirmed fixed camera takes votes from established accounts only: anyone else gets `404` `report_not_found`, as if it did not exist. A `still_there` vote from an established account counts towards its three confirmations; the response then carries `unconfirmed` and `confirmationsMissing` until it is confirmed.

### Report error codes
| Code | HTTP | When |
|---|---|---|
| `invalid_type` | 400 | Body is not an object, or `type` is not one of the types above |
| `invalid_subtype` | 400 | `subtype` missing (for types with more than one) or not one of the type's |
| `invalid_location` | 400 | `lat`/`lng` missing or not a valid point |
| `invalid_heading` | 400 | `heading` not a number from 0 to 360 |
| `invalid_fix` | 400 | `fix` missing or malformed (`lat`, `lng`, `accuracyM`, `at` required) |
| `invalid_client_id` | 400 | `clientId` not 8–64 characters of `A–Z a–z 0–9 _ -` |
| `invalid_until` | 400 | `until` on a type other than `closure`, not a time, in the past or more than 7 days ahead |
| `out_of_area` | 400 | Report or fix outside Mauritius and Rodrigues |
| `too_far_from_fix` | 400 | Report more than 500 m from the fix (vote: more than 1 km) |
| `stale_fix` | 400 | Fix more than 30 s in the future (vote: also more than 2 min old) |
| `report_too_old` | 422 | `fix.at` more than 24 h before arrival, or the report's life already over when it arrived; drop it from the queue |
| `poor_accuracy` | 400 | Fix accuracy worse than 100 m |
| `report_cooldown` | 429 | Same-type cooldown or hourly cap, measured on report times; drop the report, it will not be accepted later. `Retry-After` is the wait before a new report of that type |
| `rate_limited` | 429 | Request, vote or upload limit (see Rate limits); keep the report queued and retry after `Retry-After` |
| `report_not_active` | 409 | Vote on a report that has expired or been taken down |

### `POST /v1/devices`
`{ "token": "<FCM token>", "lang": "en" | "fr", "cells": ["mk2e8f"] }` — the app subscribes to push for the geohash-6 cells around home and the current route (max 30 cells). No location history is kept; the token and cells are replaced on each call and dropped after 30 days without a call.

## Traffic intake

### `POST /v1/probes`
Only sent when the driver has turned on speed sharing (off by default).
```json
{
  "trip": "c0a8...",
  "points": [ { "lat": -20.16, "lng": 57.50, "t": 1798600000, "speedKph": 42.5, "heading": 90, "accuracyM": 6 } ]
}
```
`trip` is a random id the app makes when a drive starts and replaces every 10 minutes, never linked to the account. Max 120 points per batch, points at least 1 s apart. The server drops points with accuracy worse than 30 m, points outside Mauritius and Rodrigues, and the first and last 300 m of every trip. Raw points are kept at most 15 minutes, until the Routing job takes them.

## Internal (Routing team)

### `GET /v1/internal/probes?limit=500`
Takes (and deletes) trimmed probe batches waiting for map matching: `{ "batches": [ { "trip": "<opaque, per batch>", "points": [...] } ] }`. Trip ids are replaced by per-batch opaque ids before they leave.

### `POST /v1/internal/segment-speeds`
After map matching, the Routing job may post back edge speeds so the backend can corroborate `jam` reports: `{ "at": "...", "speeds": [ { "wayId": 123, "dir": "fwd", "kph": 14, "freeFlowKph": 60, "samples": 5 } ] }`. Speeds with fewer than 3 distinct trips are refused (privacy).

## Admin

`POST /v1/admin/closures`, `DELETE /v1/admin/closures/{id}`, `GET /v1/admin/queue` (pending reports, highest score first), `POST /v1/admin/reports/{id}/review` `{ "decision": "publish" | "reject" }`.

## Changes since the first draft (Dec 30)

`docs/openapi.yaml` describes every route exactly as built; where this page and that file differ, the OpenAPI file wins.

- `GET /v1/warnings` adds `status` (`ok` | `warnings_unavailable`) and `lastSuccessAt`. When the last MMS read failed, or none ran in the last 20 minutes, `source` is null, `status` is `warnings_unavailable` and `warnings` lists the last warnings known to be in force. The app must show "warnings unavailable", never "no warnings", in that case.
- `GET /v1/closures.geojson` adds `generatedAt`; features carry `type` (`admin` | `closure` | `flood`), `until` (the closure's own end, or the report's expiry) and `count` for merged areas. Only reports that passed the routing evidence check are included.
- `POST /v1/devices` returns `{ ok, topics, inSync }`; `POST /v1/probes` returns `202 { ok, kept, dropped }` and accepts `end: true` on the last batch of a drive; `POST /v1/internal/segment-speeds` needs `distinctTrips` (at least 3) and an optional `at: { lat, lng, bearing }` per speed, and returns `{ ok, stored, skipped, rescored }`. `GET /v1/internal/probes` takes `limit` 1 to 500.
- Status codes: `405 method_not_allowed`, `500 internal_error`; a per-type report cooldown is `429 report_cooldown`, other limits `429 rate_limited`, both with `Retry-After`.
- Fixed speed cameras stay hidden from the open map, route list, CAP feed and push until three established accounts confirm them (merged reports or `still_there` votes). Established accounts that send their driver token with `GET /v1/reports` see them before that, marked `unconfirmed`. A camera that ends before it is confirmed never appears in the CAP feed.
- `HEAD` is answered like `GET`.
