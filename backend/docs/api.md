# Backend API (v1)

Base URL: `https://<worker host>/v1`. JSON in and out (UTF-8). Times are ISO 8601 with offset; the server writes Mauritius Time (`+04:00`). Coordinates are WGS 84 `{ "lat": -20.16, "lng": 57.50 }`.

Errors: `{ "ok": false, "error": "<code>", "message": "<English text>" }` with HTTP 400, 401, 403, 404, 409, 413 or 429 (`Retry-After` header on 429). Error codes are stable; the app translates them, the server never sends French text for errors.

Languages: every user-facing text the server produces is sent in both languages as `{ "en": "...", "fr": "..." }`. The app picks one.

## Who can call what

| Group | Auth | Used by |
|---|---|---|
| Open data | none | App, web map, anyone reading the feeds |
| Driver | `Authorization: Bearer <Firebase ID token>` (anonymous sign-in is enough) and `X-Firebase-AppCheck` (Play Integrity) | App |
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

A "still there" vote pushes the end time out by the type's life again (capped at 3 × the life); "gone" votes end it early.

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
`source`: `mms-cap` (MMS CAP feed), `mms-html` (bulletin pages, fallback) or `null` when neither could be read; in that case the app shows "warnings unavailable", never "no warnings".
`id` stays the same while a warning changes level (`w_cyclone_<area>_<storm name or season>`, `w_rain_<area>_<start day>`). `system` is the storm name when MMS gives one. `severity` is CAP-style (`Minor` … `Extreme`); `drivingImpact` is `none` | `caution` | `avoid` | `stay_home`. `expiresAt` is `null` when the source gives no end time. See `docs/warnings-source.md`.

### `GET /v1/closures.geojson`
GeoJSON FeatureCollection of areas routing must avoid: published `closure` reports, published `flood` reports with subtype `impassable`, and admin closures. Each feature is a Polygon (small box around the point, or the admin's shape) with properties `{ id, type, until }`. Cached 30 s. The Routing team turns these into Valhalla `exclude_polygons`.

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
`fix` is the phone's GPS fix when the button was pressed; the report must be within 500 m of it and the fix less than 2 min old. `clientId` is a random id the app makes per report so a retried upload from the offline queue is not counted twice.
Response `201`: `{ "ok": true, "report": { ...as in GET, plus "status": "published" | "pending" }, "merged": false }`. When a report of the same type already exists within 150 m in the same direction, the new one is counted as a confirmation of it: `200` with `"merged": true` and that report.

### `POST /v1/reports/{id}/votes`
`{ "vote": "still_there" | "gone", "fix": { ... } }` — the voter must be within 1 km. Response: the updated report, or `{ "ok": true, "removed": true }`.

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
