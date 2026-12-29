# Alerts: push targeting, route matching and the CAP feed

Code: `src/alerts/`. Contract: [api.md](api.md).

## Push targeting

Pushes go through FCM topics, so the server never looks up where a device is.

| Topic | Who subscribes | Used for |
|---|---|---|
| `cell_<gh6>_<lang>` | Devices, for the geohash-6 cells around home and the current route (max 30, `POST /v1/devices`) | Road reports |
| `area_mauritius_<lang>`, `area_rodrigues_<lang>` | Every device in that service area | Official warnings (cyclone, heavy and torrential rain) |

`<lang>` is `en` or `fr`. Each device subscribes only in its own language, and each send carries the title and body in that language. A geohash-6 cell is about 1.15 km × 0.61 km here.

### Radius per report type

A report is pushed to every cell that touches a circle around it.

| Type | Radius | Cells (typical) | Why |
|---|---|---|---|
| `accident` | 1.5 km | ~20 | Drivers need time to choose another road before reaching the queue |
| `closure` | 1.5 km | ~20 | A detour has to start before the last junction |
| `flood` | 2 km | ~28 | Low roads flood together; nearby routes are likely affected too |
| `jam` | 800 m | ~8 | Only useful close to the driver's next turns |
| `hazard` | 800 m | ~8 | About a minute of warning in town traffic |
| `traffic_light` | 600 m | ~6 | The junction and its approaches |
| `police` | 500 m | ~4 | Matters on the road itself only |
| `camera` | 500 m | ~4 | Like police: a mobile speed check matters on the road itself only |

### Sends

FCM takes at most 5 topics per condition, so a report is sent as `ceil(cells / 5)` messages per language: an accident is about 8 sends, a flood about 12. A warning is one send per language to the area topic.

A device subscribed to cells in two different conditions receives the message twice. Every message has the alert id as Android notification `tag` and `apns-collapse-id`, so the phone shows it once; the app should also ignore a `data.id` it has already shown. Message TTL is the time left until the alert expires (max 6 h); nothing is sent for an alert that has already expired.

`data` is always `{ kind: 'report' | 'warning', id }`. The app fetches details from the API.

### Device cells

`deviceCells(cells)` accepts up to 30 distinct geohash-6 strings (lower case after normalising) whose box overlaps Mauritius or Rodrigues. Error codes: `cells_not_array`, `too_many_cells`, `invalid_cell`, `cell_outside_service_area`.

A 19 km stretch of the M1 already crosses about 32 cells, so the app cannot cover a whole long route at once. `routeCells(points, { startM })` returns the cells ahead of the driver's position in route order (evenly sampled down to 30); the app re-registers as the trip goes on.

## Reports along a route

`reportsAlongRoute(points, reports, { bufferM = 60 })`:

1. Drops reports outside the route's bounding box plus the buffer.
2. Projects everything onto a flat plane centred on the route (sub-metre error at island scale) and indexes route segments in a grid.
3. Keeps a report when it is within `bufferM` (max 500 m) of a segment. A report with a heading must also be within 60° of that segment's direction, so a jam on the other carriageway of a dual road is not listed. Floods and broken traffic lights affect both directions and ignore the heading.
4. Adds `distanceAlongM` and sorts by it. When the route passes the same place twice, the first pass counts.

A 60 km route with 2,000 reports takes a few milliseconds.

## CAP 1.2 feed

`GET /v1/cap.xml` is an Atom feed; each entry links to `GET /v1/cap/{id}.xml`, a CAP 1.2 document (`urn:oasis:names:tc:emergency:cap:1.2`) with two `<info>` blocks, `en-MU` and `fr-MU`. Times are Mauritius Time with offset (`2026-12-30T08:15:00+04:00`). `status` is `Test` until the service is announced.

Sender: `<senderName>` is `Koltar` in both `<info>` blocks, and the Atom feed's title is "Koltar: road incidents and official warnings, Mauritius / Koltar : incidents routiers et avis officiels, Maurice". The `<sender>` id (`CAP_SENDER`, a domain we control) and the base address of the feed links (`PUBLIC_BASE_URL`) are configuration values that wait on the production host; until they are set the sender is the placeholder `alerts.example.org` and links use the address the request came in on. See `docs/deployment.md`.

### Road reports

| Field | Value |
|---|---|
| `category` | `Transport` |
| `urgency` | `Immediate` |
| `certainty` | `Observed` when confidence ≥ 0.6, else `Likely` |
| `area` | `<circle>` of the push radius above, plus `<geocode>` `geohash` = the report's geohash-7 cell |
| `parameter` | `reportType` (`accident/major`), `confirmations` |

| Report | `severity` | `responseType` |
|---|---|---|
| `flood/impassable` | Severe | Avoid |
| `closure/*` | Moderate | Avoid |
| `accident/major` | Moderate | Avoid |
| `camera/*` | Minor | Monitor |
| anything else | Minor | Monitor |

### Official warnings

`severity` is the level's severity in `src/warnings/levels.js`, the same value the API returns. The severity and driving impact per level are our own reading of the MMS guidance and must be checked by someone who knows MMS warnings before v1.0 (`docs/warnings-source.md`, "To check before v1.0"). `category` `Met`; area is the bounding box of Mauritius or Rodrigues as a `<polygon>`, `areaDesc` `Mauritius` / `Maurice` or `Rodrigues`. `instruction` carries the MMS advice and `web` the MMS page.

| Level | `event` (en / fr) | `urgency` | `severity` | `certainty` | `responseType` |
|---|---|---|---|---|---|
| Cyclone `class_1` | Cyclone warning / Avis de cyclone | Expected | Moderate | Possible | Prepare |
| Cyclone `class_2` | 〃 | Expected | Severe | Likely | Prepare |
| Cyclone `class_3` | 〃 | Immediate | Extreme | Likely | Shelter |
| Cyclone `class_4` | 〃 | Immediate | Extreme | Observed | Shelter |
| Cyclone `termination` | 〃 | Past | Minor | Observed | AllClear |
| Rain `heavy` | Heavy rain warning / Avis de fortes pluies | Expected | Severe | Likely | Prepare |
| Rain `torrential` | Torrential rain warning / Avis de pluies torrentielles | Immediate | Extreme | Likely | Shelter |

### Ended items

A report that is removed or expired, or a warning that is no longer active, is published as `msgType` `Cancel` with identifier `<sender>:<id>:cancel` and `<references>sender,sender:id,original-sent</references>`. Its `sent` is when the item ended (`endedAt`, else `updatedAt`, else `expiresAt`), so the document is the same on every request.

## Verifying the signature

Every feed response carries

```
x-feed-signature: ed25519;kid=<key id>;sig=<base64url signature>
```

The signature is Ed25519 over the exact bytes of the response body.

1. Fetch `GET /v1/.well-known/feed-signing-key.json` once and cache it. It holds the public key as a JWK: `{ "kty": "OKP", "crv": "Ed25519", "x": "...", "kid": "...", "use": "sig", "alg": "EdDSA" }`.
2. Split the header on `;`, check the first part is `ed25519`, read `kid` and `sig`.
3. Pick the key with that `kid`. If it is unknown, fetch the key file again (the key may have been rotated); if still unknown, reject.
4. Base64url-decode `sig` (no padding) and verify it against the raw body bytes, before any parsing or re-encoding.
5. Reject the document if verification fails.

In JavaScript (browser, Node 20+, Workers):

```js
const key = await crypto.subtle.importKey('jwk', jwk, { name: 'Ed25519' }, false, ['verify']);
const ok = await crypto.subtle.verify({ name: 'Ed25519' }, key, sigBytes, bodyBytes);
```

`src/alerts/sign.js` has `verifyBody(body, sig, publicJwk)` and `parseSignatureHeader(value)` for this.
