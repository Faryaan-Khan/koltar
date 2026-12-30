# Backend API (v1)

Base URL: `https://<worker host>/v1`. JSON in and out (UTF-8). Times are ISO 8601 with offset; the server writes Mauritius Time (`+04:00`). Coordinates are WGS 84 `{ "lat": -20.16, "lng": 57.50 }`.

Errors: `{ "ok": false, "error": "<code>", "message": "<English text>" }` with HTTP 400, 401, 403, 404, 405, 409, 413, 422, 429 or 500 (`Retry-After` header and `retryAt` in the body on 429). Error codes are stable; the app translates them, the server never sends French text for errors. Every code is listed under Errors below.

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
| `hazard` | `object`, `pothole`, `stopped_vehicle`, `animal`, `oil`, `roadworks`, `fog`, `slippery`, `blocked_lane` | 2 h |
| `flood` | `passable`, `impassable` | 3 h |
| `closure` | `closed` (optional `until`) | 6 h, or `until` |
| `traffic_light` | `not_working` | 12 h |
| `camera` | `fixed` | 30 days; shown only after 3 confirmations from established accounts |
| `camera` | `mobile` | 2 h |

A "still there" vote pushes the end time out by the type's life again (capped at 3 × the life); "gone" votes end it early.

`subtype` is optional for every type. The app sends a report on the first tap and the driver may pick the subtype afterwards (`PATCH /v1/reports/{id}`, within 60 s), so a missing or `null` subtype is stored and shown as `null`, with the type's own label as `text` (`jam`: "Traffic jam" / "Embouteillage", `police`: "Police"). Until a subtype is set, the report behaves as follows:

| `type` | No subtype behaves as |
|---|---|
| `jam`, `accident`, `hazard` | the type: its life above, no subtype-specific rule |
| `flood` | a warning only, life 3 h. It never reroutes anyone: only `impassable` goes into `GET /v1/closures.geojson` |
| `police`, `closure`, `traffic_light` | their single subtype (`visible`, `closed`, `not_working`): a closure with no subtype still closes the road for routing once it passes the routing gate |
| `camera` | `mobile`: 2 h, shown at once, merges with mobile checks. Only `fixed` has the 30-day life and the 3-confirmation gate |

A fixed camera and a mobile speed check are different things: they never merge into each other.

Same-type cooldown per account (the app can grey out the button for the same time): 5 min for `police`, `camera`, `closure` and `traffic_light`, 2 min for the others; 20 reports per account in any hour, all types. Both are measured on report times (`fix.at`). Over either limit the server answers `429` `report_cooldown` with `Retry-After` in seconds and `retryAt` in the body. The full list is under Rate limits.

### Report sheet mapping

The first tap on a report button sends `POST /v1/reports` with the `type` and no `subtype` (and no `side`, which is `my_side`). Each choice on the Undo bar then sends `PATCH /v1/reports/{id}` with the value below; a subtype and a side can go in one request. Undo itself sends `DELETE /v1/reports/{id}` with the id the `POST` answer gave, merged or not. With no choice in 60 s nothing more is sent.

| Choice key | Sheet text | Sent as |
|---|---|---|
| `sub_jam_moderate` | Moderate | `jam`, `subtype: "moderate"` |
| `sub_jam_heavy` | Heavy | `jam`, `subtype: "heavy"` |
| `sub_jam_standstill` | Standstill | `jam`, `subtype: "standstill"` |
| `sub_police_mine` | My side | `police`, `side: "my_side"` |
| `sub_police_other` | Other side | `police`, `side: "other_side"` |
| `sub_acc_minor` | Minor | `accident`, `subtype: "minor"` |
| `sub_acc_major` | Major | `accident`, `subtype: "major"` |
| `sub_acc_other` | Other side | `accident`, `side: "other_side"` |
| `sub_flood_water` | Water on road | `flood`, `subtype: "passable"` |
| `sub_flood_impassable` | Road impassable | `flood`, `subtype: "impassable"` |
| `sub_haz_object` | Object | `hazard`, `subtype: "object"` |
| `sub_haz_pothole` | Pothole | `hazard`, `subtype: "pothole"` |
| `sub_haz_vehicle` | Vehicle stopped | `hazard`, `subtype: "stopped_vehicle"` |
| `sub_haz_animal` | Animal | `hazard`, `subtype: "animal"` |
| `sub_haz_fog` | Fog | `hazard`, `subtype: "fog"` |
| `sub_haz_slippery` | Slippery road | `hazard`, `subtype: "slippery"` |
| `sub_haz_lane` | Lane blocked | `hazard`, `subtype: "blocked_lane"` |
| `cl_to_pl`, `cl_to_cp` | Towards Port Louis, Towards Curepipe (the places ahead of and behind the driver) | `closure`, `side: "my_side"` for the place the driver is heading towards, `side: "other_side"` for the place behind; the app works this out from the driver's direction |
| `cl_both` | Both directions | `closure`, `side: "both"`; the confirmation line (`cl_both_sent`) matches the server text "Road closed in both directions" / "Route fermée dans les deux sens" |
| Undo | Undo | `DELETE /v1/reports/{id}`, no body. On a merged answer only Undo applies: the subtype and side chips are not shown |

- Police has one subtype, `visible`, which is also what no subtype behaves as. "My side" and "Other side" are the `side`, never a subtype, so the app leaves `subtype` out (or sends `visible`).
- For an accident, `minor` and `major` are the subtype and "Other side" is the `side`; the two are independent.
- `oil` and `roadworks` hazards have no button on the sheet yet; the server takes them.
- A change of side is refused with `409` `edit_window_closed` once another account has confirmed the report (see `PATCH /v1/reports/{id}`).
- Undo is refused with `409` `edit_window_closed` once another account has confirmed the driver's own report (see `DELETE /v1/reports/{id}`); the app then keeps the report and closes the bar.

## Rate limits

An account is the anonymous Firebase user of one install, so "per account" is per install. The limits below come from `src/api/ratelimit.js` and `src/reports/abuse.js`. Request limits are token buckets: a burst of N, then refilled at a steady rate. They are kept per Worker instance, so treat them as the most a client may send; the Cloudflare rule in front (`docs/deployment.md`) may cut in earlier for a single IP.

| Scope | Applies to | Limit | Over the limit |
|---|---|---|---|
| Per account | `POST /v1/reports`, `PATCH /v1/reports/{id}`, `DELETE /v1/reports/{id}`, `POST /v1/reports/{id}/votes` and `POST /v1/devices`, together | 10 at once, then 1 every 6 s (10 a minute; at most 610 in an hour) | `429` `rate_limited` |
| Per account, reports | uploads accepted (merged ones included, retries of the same `clientId` not) | 40 per rolling hour of arrival | `429` `rate_limited` |
| Per account, reports | same `type`, by report time | 1 per 2 min (`jam`, `accident`, `hazard`, `flood`); 1 per 5 min (`police`, `closure`, `traffic_light`, `camera`) | `429` `report_cooldown` |
| Per account, reports | all types, by report time | 20 in any hour | `429` `report_cooldown` |
| Per account, votes | | No limit of their own beyond the shared per-account bucket. One vote per account per report: a new vote replaces the earlier one. | |
| Per IP | open data: `GET` routes and `POST /v1/reports/along-route` | 600 at once, then 10 a second | `429` `rate_limited` |
| Per IP | driver and admin writes: reports (`POST`, `PATCH` and `DELETE`), votes, devices, admin routes | 120 at once, then 2 a second | `429` `rate_limited` |
| Per IP | `POST /v1/probes` | 600 at once, then 5 a second | `429` `rate_limited` |

Probes have no account by design (`docs/privacy.md`), so their only limit is per IP, loose because many phones share one address behind mobile carrier NAT. There is no per App Check token limit: every install presents a token for the same Firebase app, and tokens are short-lived, so a limit keyed on the token would either be one bucket for every driver or reset each time the token changes. App Check decides whether a request comes from the genuine app; the per-IP bucket and the Cloudflare rule handle volume.

What the app should do:

- Read `Retry-After` (seconds) on every `429`; the body's `retryAt` is the same moment as a Mauritius Time clock time.
- `rate_limited`: keep the request (a queued report stays queued) and send it again after `Retry-After`.
- `report_cooldown`: drop the report; its time is fixed, so it will not be accepted later. Use `Retry-After` (or `retryAt`) to grey out that report button.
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
`police`, `accident` and `closure` reports also carry `side`: `my_side` (the reporter's own carriageway, the default) or `other_side`, and for closures `both`. With `other_side` the report applies to traffic going the other way, so the direction it applies to is `heading` + 180 (mod 360); compare that, not `heading`, with the driver's direction. A `both` closure applies to every direction: show it whatever the driver's heading. Other types have no `side` field.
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
- Each report is a box 60 m either side of its point (`REPORT_BOX_M`), wide enough for both carriageways, so a closure's `side` does not change it. Boxes that touch or overlap are merged into one box, repeatedly, until none touch. Admin closures keep their drawn shape.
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
  "side": null,
  "fix": { "lat": -20.2390, "lng": 57.4969, "accuracyM": 8, "speedKph": 12, "at": "2026-12-30T08:01:10+04:00" },
  "clientId": "6f1c...",
  "until": null
}
```
`fix` is the phone's GPS fix when the button was pressed; the report must be within 500 m of it. `fix.at` is the report time: the report's `createdAt`, and its life runs from it.

Reports made with no signal: the app keeps the report in its queue with the fix it had when the button was pressed and sends it unchanged when signal returns. The server accepts it while `fix.at` is at most 24 h before arrival and the report's life has not ended (`fix.at` + the type's life, or `until` for a closure that has one); otherwise it answers `422` `report_too_old` and the app drops it. `fix.at` more than 30 s in the future is `400` `stale_fix`. A late report that matches a report still on the map counts as a confirmation of it as seen at `fix.at`; one with under 5 min of life left is published but not pushed.

`subtype` may be left out or `null` (see Report types); it can be set within 60 s with `PATCH /v1/reports/{id}`.

`side` is for `police`, `accident` and `closure` only: `my_side` (default) or `other_side`, for something the driver sees on the opposite carriageway, and for `closure` also `both`, for a road closed in both directions. Leave it out or send `null` for other types; any other value, `both` on police or an accident, or a `side` on another type, is `400` `invalid_side`. A `both` closure has no direction: it merges with closure reports at the same place from either direction, is listed on routes either way and reads "Road closed in both directions" / "Route fermée dans les deux sens". A `both` report from another driver that merges into a one-way closure turns it into a `both` closure (the response shows the new `side`); a one-way report from the opposite direction stays a separate closure. It closes the same area for routing as a one-way closure, since the closure box covers both carriageways. The server keeps `heading` as the driver's own direction and treats an `other_side` report as applying to `heading` + 180: that is the direction used to merge duplicates (an `other_side` police report merges with a `my_side` one from a driver on that carriageway), to count corroborating reports, and to match the route in `POST /v1/reports/along-route`.

`clientId` is a random id the app makes per report so a retried upload from the offline queue is not counted twice: a retry with the same `clientId` returns the original answer, even after the report has ended. After a withdraw (`DELETE /v1/reports/{id}`) the retry still creates nothing and is not counted again: it answers as before with `"withdrawn": true`, and for the driver's own report `"status": "removed"`. The app drops it from the queue.
`until` is accepted only for `closure`: ISO 8601, in the future and at most 7 days ahead (longer works go through admin closures).
Response `201`: `{ "ok": true, "report": { ...as in GET, plus "status": "published" | "pending", "receivedAt", "editableUntil" }, "merged": false }`. `receivedAt` is when the server got the report (Mauritius Time) and `editableUntil` is `receivedAt` + 60 s, the end of the `PATCH` window; the app counts the Undo bar from these, not from its own send time, so a report sent late from the offline queue still gets its full window. Only the reporter's own answers (this one and `PATCH`) carry them; `GET` lists never do. A fixed camera's report also has `"awaitingConfirmations"`: how many more confirmations it needs before others see it (0 once shown). When a report of the same type already exists within 150 m in the same direction, the new one is counted as a confirmation of it: `200` with `"merged": true` and that report, as anyone sees it. The answer adds this upload's own `receivedAt` and `editableUntil` at the top level, next to `merged` (not inside `report`, whose arrival is the other reporter's); the app keeps the report's `id` for Undo and counts the bar from these:
```json
{ "ok": true, "report": { "id": "r_7Gk2...", "...": "..." }, "merged": true, "receivedAt": "2026-12-30T08:01:13+04:00", "editableUntil": "2026-12-30T08:02:13+04:00" }
```

### `PATCH /v1/reports/{id}`
The app sends a report on the first tap and shows an Undo bar where the driver can pick the subtype (and, for police, accidents and closures, the side). This route sets them.
```json
{ "subtype": "standstill" }
```
Body: `subtype`, `side`, or both; a field left out keeps its current value. `subtype` must be one of the type's subtypes (a chosen subtype cannot be set back to `null`); `side` follows the rules of `POST /v1/reports`, and `null` means `my_side`.

Rules:

- Only the account that made the report. For any other id, whether the report exists or not, the answer is `404` `not_report_owner`, so report ids cannot be probed. A report that merged into another one (`"merged": true` on `POST`) belongs to the other reporter, so it cannot be refined; the app drops the choice.
- Within 60 s of the report's arrival at the server (not of `fix.at`, so a report sent from the offline queue can still be refined when it goes up). After that: `409` `edit_window_closed`.
- Several changes are allowed inside the 60 s (a driver who taps the wrong chip picks again); the window does not restart.
- Sending the values the report already has answers `200` with `"changed": false` and changes nothing, even after the 60 s, so a retried request is safe.
- Once another account has confirmed the report (a merged duplicate or a `still_there` vote), a change that makes it a different thing is refused with `409` `edit_window_closed`: a camera changing between `mobile` (or no subtype) and `fixed`, or any change of `side`. Their confirmations were for what it was. A change of degree, such as `heavy` to `standstill` or `minor` to `major`, is still allowed and keeps the confirmations.
- A report that has ended or been removed is `409` `report_not_active`.

After a change the report is scored again: its life is worked out for the new subtype from `createdAt` (a camera set to `fixed` lives 30 days and is then held back until three established accounts confirm it; one set to `mobile` lives 2 h), and so is `routable` (a flood set to `impassable` can feed routing once it passes the routing gate). `GET /v1/closures.geojson` is rebuilt at once when that changes. The report is pushed again only when the change newly makes it routable or raises its CAP severity (an accident set to `major`, a flood to `impassable`); any other change shows up on the next map and route refresh, with the same id.

Response `200`: `{ "ok": true, "report": { ...as in the POST response }, "changed": true }`.

Errors: `invalid_id`, `invalid_json`, `invalid_subtype` (also for a body with neither `subtype` nor `side`), `invalid_side`, `unauthenticated`, `app_check_failed`, `not_report_owner`, `edit_window_closed`, `report_not_active`, `payload_too_large`, `rate_limited`. The request counts towards the per-account bucket under Rate limits.

### `DELETE /v1/reports/{id}`
Undo on the report bar: the driver takes back what the last tap sent. No body; the driver headers as on any driver route. The id is the one the `POST` answer gave, so it names the driver's own report, or, after a merged answer, the other report the upload confirmed.

Rules:

- Only an account that sent this report, or whose upload merged into it. For anyone else, and for an id that does not exist, the answer is `404` `not_report_owner`, the same as `PATCH`. A rejected report is `404` too.
- Within 60 s of arrival: of the report for the driver's own report, of the merged upload for a merged one (`editableUntil` in either answer). After that: `409` `edit_window_closed`. A report that has ended or been removed for another reason is `409` `report_not_active`.
- A second `DELETE` answers the same `200`, at any time, so a retried request is safe.

The driver's own report:

- It is removed now and marked `endedBy: "withdrawn"`, with `endedAt` and `updatedAt` set. It leaves the map, the route list and `GET /v1/closures.geojson` at once (the closures are rebuilt straight away when it was routable, or when a neighbour it backed stops being routable). Nothing is pushed.
- It never counts for or against the reporter: not as a report that held up, not as one taken down. Any "gone" vote on it that a "still there" had contradicted is no longer counted as contradicted. The same-type cooldown and the hourly upload count still include it, so withdrawing and sending again does not get round them.
- Other reports of the same type that it corroborated are scored again.
- A report that was public gets a CAP Cancel in `GET /v1/cap.xml` and `GET /v1/cap/{id}.xml`, as a removed report does. One that never was (a pending report, or a fixed camera not yet confirmed) gets none.
- Once another account has confirmed it (a merged upload or a `still_there` vote), it is refused with `409` `edit_window_closed`: those drivers saw it too. The app keeps the report and closes the bar.

A merged upload:

- Only this driver's confirmation goes: the `still_there` vote the upload wrote is deleted, the count drops by one, the "gone" contradictions it made are taken back (unless another account's "still there" still backs them), and the report is scored again. The other driver's report stays; closures are rebuilt at once if its `routable` changes. Nothing is pushed.
- The end time the confirmation added is taken back when it was the latest one: the report's life is worked out again from `createdAt` and the latest confirmation left. A confirmation from someone else after it keeps its own extension. Reports older than 30 days keep their end time, since older votes are no longer on record. A one-way closure that the upload widened to `both` stays `both`.
- When the driver had voted on the report after the upload, that later vote stays; the answer is still `200`.

Response `200`: `{ "ok": true, "withdrawn": true }`, the same for both cases and for a repeat.

Errors: `invalid_id`, `unauthenticated`, `app_check_failed`, `not_report_owner`, `edit_window_closed`, `report_not_active`, `rate_limited`. The request counts towards the per-account bucket and the per-IP write bucket under Rate limits.

### `POST /v1/reports/{id}/votes`
`{ "vote": "still_there" | "gone", "fix": { ... } }` — the voter must be within 1 km, with the same fix rules as for reports. Response: the updated report, or `{ "ok": true, "removed": true }`. Voting on a report that has expired or been taken down gives `409` `report_not_active`. An unconfirmed fixed camera takes votes from established accounts only: anyone else gets `404` `report_not_found`, as if it did not exist. A `still_there` vote from an established account counts towards its three confirmations; the response then carries `unconfirmed` and `confirmationsMissing` until it is confirmed.

### Report error codes
Every code a report or vote can get, with its status, is in the Errors table below (the rows for `POST /v1/reports`, `PATCH /v1/reports/{id}` and `POST /v1/reports/{id}/votes`).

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

## Errors

Every error has the same body and the usual response headers (`content-type: application/json; charset=utf-8`, `cache-control: no-store`, CORS and security headers):

```json
{ "ok": false, "error": "<code>", "message": "<English text for developers>" }
```

The app keys its own English and French text on `error` and never shows `message`. Codes are stable and keep their meaning; a new code may be added, so the app must treat an unknown code by its HTTP status (any 4xx: show a generic error and do not retry; 5xx: retry later).

A `401` looks like this; there is no `WWW-Authenticate` header and no other field:
```http
HTTP/1.1 401 Unauthorized
content-type: application/json; charset=utf-8
cache-control: no-store

{ "ok": false, "error": "unauthenticated", "message": "Sign-in token missing or invalid" }
```
With `"error": "app_check_failed"` and `"message": "App Check token missing or invalid"` when the App Check token is the problem. The ID token is checked first, so a request missing both gets `unauthenticated`. On `unauthenticated` the app refreshes the Firebase ID token (or signs in again) and retries once; on `app_check_failed` it gets a new App Check token and retries once.

A `429` carries `Retry-After` in whole seconds (at least 1), and the body adds `retryAt`: the time the block lifts, ISO 8601 in Mauritius Time (`+04:00`), the arrival time plus `Retry-After`, rounded up to the second. It has no other field. A same-type cooldown looks like this:
```http
HTTP/1.1 429 Too Many Requests
content-type: application/json; charset=utf-8
cache-control: no-store
retry-after: 118

{ "ok": false, "error": "report_cooldown", "message": "Wait before sending another report of this type", "retryAt": "2026-12-30T08:03:58+04:00" }
```
`rate_limited` has the same shape with `"message": "Too many requests, try again later"`. `Retry-After` is exposed to the web map through CORS (`access-control-expose-headers`). The app can show `retryAt` as a clock time on a greyed-out button without working it out from `Retry-After`; when the phone clock is off, `Retry-After` is the one to count down from.

| Code | HTTP | When |
|---|---|---|
| `invalid_json` | 400 | Any route with a body: the body is not valid JSON |
| `invalid_bbox` | 400 | `GET /v1/reports`: `bbox` missing, not four numbers `west,south,east,north`, or larger than 0.5° either way |
| `invalid_polyline` | 400 | `POST /v1/reports/along-route`: `polyline6` missing or not decodable, or fewer than 2 or more than 20,000 points |
| `invalid_buffer` | 400 | `POST /v1/reports/along-route`: `bufferM` not a number from 0 to 500 |
| `invalid_type` | 400 | `POST /v1/reports`: body is not an object, or `type` is not one of the report types |
| `invalid_subtype` | 400 | `POST /v1/reports`: `subtype` given and not one of the type's (it may be left out or `null`). `PATCH /v1/reports/{id}`: `subtype` `null` or not one of the type's, or a body with neither `subtype` nor `side` |
| `invalid_location` | 400 | `POST /v1/reports`: `lat`/`lng` missing or not a valid point |
| `invalid_heading` | 400 | `POST /v1/reports`: `heading` not a number from 0 to 360 |
| `invalid_side` | 400 | `POST /v1/reports` and `PATCH /v1/reports/{id}`: `side` given on a type other than `police`, `accident` or `closure`, or not `my_side` or `other_side` (or `both`, for `closure`) |
| `invalid_fix` | 400 | `POST /v1/reports` and votes: `fix` missing or malformed (`lat`, `lng`, `accuracyM`, `at` required) |
| `invalid_client_id` | 400 | `POST /v1/reports`: `clientId` not 8–64 characters of `A–Z a–z 0–9 _ -` |
| `invalid_until` | 400 | `POST /v1/reports`: `until` on a type other than `closure`, not a time, in the past or more than 7 days ahead. `POST /v1/admin/closures`: `until` missing, in the past or more than 90 days ahead |
| `out_of_area` | 400 | `POST /v1/reports` and votes: report, voted report or fix outside Mauritius and Rodrigues |
| `too_far_from_fix` | 400 | `POST /v1/reports`: report more than 500 m from the fix; votes: more than 1 km |
| `stale_fix` | 400 | `POST /v1/reports`: fix more than 30 s in the future; votes: also more than 2 min old |
| `poor_accuracy` | 400 | `POST /v1/reports` and votes: fix accuracy worse than 100 m |
| `invalid_vote` | 400 | Votes: `vote` is not `still_there` or `gone` |
| `invalid_id` | 400 | A path id that is not 1–64 characters of `A–Z a–z 0–9 _ -` (1–128 for `GET /v1/cap/{id}.xml`) or cannot be URL-decoded |
| `invalid_token` | 400 | `POST /v1/devices`: `token` is not an FCM registration token |
| `invalid_lang` | 400 | `POST /v1/devices`: `lang` is not `en` or `fr` |
| `cells_not_array` | 400 | `POST /v1/devices`: `cells` is not an array |
| `too_many_cells` | 400 | `POST /v1/devices`: more than 30 distinct cells |
| `invalid_cell` | 400 | `POST /v1/devices`: a cell is not a geohash-6 string |
| `cell_outside_service_area` | 400 | `POST /v1/devices`: a cell does not touch Mauritius or Rodrigues |
| `invalid_trip` | 400 | `POST /v1/probes`: `trip` is not 16–64 characters of `A–Z a–z 0–9 _ -` |
| `too_many_points` | 400 | `POST /v1/probes`: more than 120 points |
| `invalid_points` | 400 | `POST /v1/probes`: body not an object, `points` empty or not an array, or a point without numeric `lat`, `lng` and `t`, or with a `speedKph`, `heading` or `accuracyM` that is not a number |
| `invalid_limit` | 400 | `GET /v1/internal/probes`: `limit` is not a whole number from 1 to 500 |
| `invalid_speeds` | 400 | `POST /v1/internal/segment-speeds`: body not an object or `speeds` not an array |
| `too_many_speeds` | 400 | `POST /v1/internal/segment-speeds`: more than 5,000 speeds |
| `invalid_at` | 400 | `POST /v1/internal/segment-speeds`: `at` is not a time |
| `invalid_polygon` | 400 | `POST /v1/admin/closures`: not a GeoJSON Polygon with one closed ring of 4 to 200 positions, all in one service area |
| `invalid_reason` | 400 | `POST /v1/admin/closures`: `reason` given but not `{ en, fr }`, each 1–200 characters |
| `invalid_decision` | 400 | `POST /v1/admin/reports/{id}/review`: `decision` is not `publish` or `reject` |
| `unauthenticated` | 401 | Driver and admin routes, and `GET /v1/reports` when `Authorization` is sent: no `Authorization: Bearer <token>`, or the Firebase ID token fails verification. Internal routes: missing or wrong `INTERNAL_TOKEN` |
| `app_check_failed` | 401 | Driver routes, `POST /v1/probes`, and `GET /v1/reports` when `Authorization` is sent: `X-Firebase-AppCheck` missing or not a valid App Check token for one of our apps |
| `admin_required` | 403 | Admin routes: the ID token has no `admin` claim |
| `second_factor_required` | 403 | Admin routes: the admin did not sign in with a second factor |
| `not_found` | 404 | Unknown path; `GET /v1/cap/{id}.xml` for an item that does not exist or is not public |
| `report_not_found` | 404 | Votes and admin review: no such report. Votes also: the report was rejected, or it is a fixed camera waiting for confirmations and the voter's account is not established |
| `not_report_owner` | 404 | `PATCH /v1/reports/{id}`: no report with this id made by the caller's account (the same answer whether or not the report exists). `DELETE /v1/reports/{id}`: the same, unless the caller's upload merged into the report |
| `closure_not_found` | 404 | `DELETE /v1/admin/closures/{id}`: no such closure |
| `signing_key_not_configured` | 404 | `GET /v1/.well-known/feed-signing-key.json` on a deployment without a signing key |
| `method_not_allowed` | 405 | A known path with a method it does not serve. The `Allow` header lists the methods that path takes, e.g. `Allow: DELETE, OPTIONS, PATCH` on `/v1/reports/{id}` |
| `report_not_active` | 409 | Votes, `PATCH` and `DELETE /v1/reports/{id}`: the report has expired or been taken down |
| `edit_window_closed` | 409 | `PATCH /v1/reports/{id}`: more than 60 s since the report arrived, or a change of a camera's kind or of `side` after another account confirmed it. `DELETE /v1/reports/{id}`: more than 60 s since the report (or the merged upload) arrived, or the driver's own report has been confirmed by another account |
| `not_reviewable` | 409 | Admin review: the report has ended, or `publish` on a report that is not pending |
| `payload_too_large` | 413 | Any route with a body: larger than 32 KB |
| `report_too_old` | 422 | `POST /v1/reports`: `fix.at` more than 24 h before arrival, or the report's life already over when it arrived; drop it from the queue |
| `rate_limited` | 429 | Any limit under Rate limits except the cooldown: keep the request (a queued report stays queued) and send it again after `Retry-After` |
| `report_cooldown` | 429 | `POST /v1/reports`: same-type cooldown or hourly cap, measured on report times; drop the report, it will not be accepted later. `Retry-After` is the wait before a new report of that type |
| `internal_error` | 500 | Anything unexpected on the server; the details go to the server log only. Retry later |

`test/errors-doc.test.js` checks that every code the code can send is in this table with the right status, and in `docs/openapi.yaml`.

## Changes since the first draft (Dec 30)

`docs/openapi.yaml` describes every route exactly as built; where this page and that file differ, the OpenAPI file wins.

- `GET /v1/warnings` adds `status` (`ok` | `warnings_unavailable`) and `lastSuccessAt`. When the last MMS read failed, or none ran in the last 20 minutes, `source` is null, `status` is `warnings_unavailable` and `warnings` lists the last warnings known to be in force. The app must show "warnings unavailable", never "no warnings", in that case.
- `GET /v1/closures.geojson` adds `generatedAt`; features carry `type` (`admin` | `closure` | `flood`), `until` (the closure's own end, or the report's expiry) and `count` for merged areas. Only reports that passed the routing evidence check are included.
- `POST /v1/devices` returns `{ ok, topics, inSync }`; `POST /v1/probes` returns `202 { ok, kept, dropped }` and accepts `end: true` on the last batch of a drive; `POST /v1/internal/segment-speeds` needs `distinctTrips` (at least 3) and an optional `at: { lat, lng, bearing }` per speed, and returns `{ ok, stored, skipped, rescored }`. `GET /v1/internal/probes` takes `limit` 1 to 500.
- Status codes: `405 method_not_allowed`, `500 internal_error`; a per-type report cooldown is `429 report_cooldown`, other limits `429 rate_limited`, both with `Retry-After`.
- Fixed speed cameras stay hidden from the open map, route list, CAP feed and push until three established accounts confirm them (merged reports or `still_there` votes). Established accounts that send their driver token with `GET /v1/reports` see them before that, marked `unconfirmed`. A camera that ends before it is confirmed never appears in the CAP feed.
- `HEAD` is answered like `GET`.
- One-tap reports: `subtype` is optional for every type (stored as `null`), and `PATCH /v1/reports/{id}` sets it, or the side, within 60 s of arrival. `police` and `accident` take `side` (`my_side` | `other_side`), and `closure` takes `my_side` | `other_side` | `both`. Every `429` body carries `retryAt`.
- Undo: `DELETE /v1/reports/{id}` withdraws the driver's own report, or only their confirmation of the report their upload merged into, within 60 s of arrival. The merged `POST` answer adds the upload's own `receivedAt` and `editableUntil`, and a retry of a withdrawn upload answers `"withdrawn": true`.
