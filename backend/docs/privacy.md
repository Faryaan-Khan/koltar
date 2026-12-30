# Speed sharing, reports and privacy

This page explains what the app sends when a driver shares their speed, what the server does with it, and how long anything is kept, and how long driver reports, votes and account ids are kept. It is written for the engineers working on the app, the backend and the routing job, and it is the source for the speed-sharing and reporting parts of the public privacy policy.

Code: `src/traffic/probes.js`, `src/traffic/trips.js`, `src/traffic/speeds.js`. Tests: `test/traffic-*.test.js`.

## In one paragraph

Speed sharing is off until the driver turns it on. When it is on, the phone sends its position, speed and direction every few seconds while driving, with no account and no device id attached. The server waits until a drive segment ends, cuts off the start and the end so nobody can see where the driver lives or works, coarsens what is left, and passes it to the routing job under a throwaway label. The routing job turns many drivers' points into one average speed per road. A road speed is only kept if at least three different trips contributed to it. Raw points are gone within about 15 minutes of a segment ending; road averages are kept for 90 days.

## What the app sends

`POST /v1/probes`, only while speed sharing is on:

| Field | Meaning |
|---|---|
| `trip` | A random id the app makes when a drive starts and replaces every 10 minutes. It is not the account id, not a device id, and is never derived from either. |
| `points[]` | Up to 120 points, at least 1 second apart: `lat`, `lng`, `t` (Unix seconds), `speedKph`, `heading` (degrees), `accuracyM`. |
| `end` | Optional `true` on the last batch of a drive (or of a 10-minute id). |

The request carries App Check only. It never carries the Firebase ID token, so the server cannot tie probes to an account even by mistake. Any other field in the body is thrown away before anything is stored.

## What the server drops straight away

Each point is checked on arrival. A point is dropped, and only counted, when:

| Reason | Rule |
|---|---|
| `accuracy` | GPS accuracy worse than 30 m, or not given |
| `area` | Outside the main island or Rodrigues |
| `stale` | More than 10 minutes old |
| `future` | More than 30 seconds ahead of the server clock |
| `speed` | Speed missing, negative or above 180 km/h |
| `duplicate` | Same time as the previous point of the trip |
| `out_of_order` | Earlier than the previous point of the trip |
| `spacing` | Less than 1 second after the previous point |
| `jump` | Getting there from the previous point would need more than 250 km/h |
| `trip_full` | The trip already holds 1,200 points |

The response says how many points were kept and how many were dropped for each reason. That is all the app gets back.

## Holding a trip and cutting its ends

The server holds a trip's points in memory until the trip closes. A trip closes when:

- the app sends `end: true`, or
- no new point has arrived for 2 minutes, or
- the same trip id has been open for 15 minutes (the app should have rotated it after 10).

While a trip is open, the server keys it by a salted SHA-256 hash of the app's trip id. The salt is random, lives only in that server process's memory and changes on every restart. The app's trip id itself is never written anywhere.

When a trip closes, the server:

1. Removes every point within the first 300 m and the last 300 m of distance travelled.
2. Drops the whole trip if it covered less than 1 km.
3. Rounds what is left: coordinates to 5 decimals (about 1 m), time to whole seconds, speed to the nearest 0.5 km/h, heading and accuracy to whole numbers.
4. Gives the batch a new random id that is used once and never again, and hands it to the routing job. Batches are handed out in random order.
5. Deletes everything it held about that trip.

The 300 m cut protects the places where drives start and end, which are very often a home or a workplace.

### The server cut is the second layer

Because the app replaces its trip id every 10 minutes, one drive reaches the server as several trips. The server cuts 300 m at both ends of each of them, so a long drive loses a little more data at every rotation, but the server cannot tell which piece holds the drive's true start or end. **The app must therefore cut its own first and last 300 m of every drive before sending anything.** The server cut is a second layer in case the app's cut fails or is bypassed; it is not the main protection.

## What the routing job receives

`GET /v1/internal/probes` (internal token only) returns batches of `{ trip, points }`, where `trip` is the one-time random id from step 4 above. Taking a batch deletes it. The routing job matches the points to roads, averages them per road and direction, and may post the averages back.

## Road speeds and the three-trip rule

`POST /v1/internal/segment-speeds` accepts, per road and direction: `wayId` (OpenStreetMap way), `dir` (`fwd` or `bwd`), `kph`, `freeFlowKph`, `samples`, `distinctTrips`, and optionally `at: { lat, lng, bearing }`, a point on that road and direction.

- A speed built from fewer than **3 distinct trips** is refused. One or two drivers on an empty road at night would otherwise be visible as individuals. The server checks this when the speed arrives and again when it stores it.
- Road speeds carry no trip ids. Any extra field the routing job sends is ignored.
- A road speed is used for live decisions (for example, to back up a driver's jam report) for 10 minutes after it was measured.
- The representative point lets the server compare a jam report with the nearest road speed in the same direction of travel, so the other side of a dual carriageway such as the M1 is not mistaken for the reported side. Matching uses a 150 m radius and a 45-degree heading window.

## How long things are kept

| Data | Kept for |
|---|---|
| Points of an open trip | Until the trip closes (15 minutes at most) |
| Points of a closed trip not yet handed out | 15 minutes after closing, then purged |
| Batches waiting for the routing job | 15 minutes after the trip closed, then purged (`purgeProbes`) |
| Anything per trip after hand-out | Nothing |
| Road speeds (no trip ids, at least 3 trips each) | 90 days |
| The salt used for trip keys | Memory of one server process only |
| Votes on driver reports | 30 days |
| Account id and `clientId` on a driver report | 30 days after the report time; the report itself stays |

## Driver reports, votes and accounts

Reports and votes are tied to an account: the anonymous Firebase user of one install, with no name, email or phone number. The account id is needed while a report is live, to stop one install confirming its own report, to rate-limit it and to credit or charge its record. After that it is only a link between a person's install and the places they drove past, so it is not kept.

Code: `src/jobs/index.js` (`dailyJob`, `RETENTION`), `src/api/service.js` (`retireVotes`), `src/store/` (`purgeVotes`, `stripReportAccounts`). Tests: `test/jobs.test.js`, `test/store.contract.test.js`, `test/reports.accountless.test.js`.

The daily job (02:30 Mauritius Time) does this:

| Data | Rule |
|---|---|
| Votes (`still_there` and `gone`, each with the voter's account id and time) | Deleted 30 days after they were cast. |
| Reports | 30 days after the report time (`createdAt`), the account id (`uid`) and the app's `clientId` are set to null. The rest of the report stays: type, place, times, status and counters. It is what the CAP feed and its history show, and nothing in it points to an account. |
| Offline-queue retry records (account id and `clientId`) | Deleted after one day. |
| Accounts | No time limit yet. An account record holds only counters (reports that held up, reports taken down, "gone" votes and how many were contradicted), its creation time and the report and upload times of the last 25 hours for rate limits. It holds no location, no report id and no vote. |

A fixed speed camera can stay on the map for up to 90 days, longer than its votes are kept. So that it does not drop off when the confirmations that put it there are deleted, each deleted "still there" vote from an established account on a camera that is still on the map is kept on the report as a bare count (`retiredConfirmations`), with no account id. An account whose vote was deleted can confirm the same camera again and count a second time; that needs an established account and more than 30 days, which is accepted.

After its account id is gone, a report can no longer credit or charge its reporter's record, and the reporter's own later vote on it is treated like anyone else's.

## What the app must do

1. **Off by default.** Speed sharing starts off on every install and after every reinstall.
2. **Opt-in screen.** Before turning it on, show a short screen in English and French that says what is sent (position, speed and direction while driving), that it is anonymous, that the start and end of drives are cut, and how long it is kept, with a link to the privacy policy. The driver turns it on with a clear action; nothing is pre-ticked.
3. **Stop sharing switch.** A switch in settings, and on the driving screen, turns sharing off. Turning it off stops sending immediately: the app drops any points waiting to be sent and does not upload them later.
4. **Cut the ends on the phone.** Keep the first 300 m of a drive on the phone and never send them. Buffer the last 300 m and discard them when the drive ends. Only then send.
5. **Rotate the trip id.** Make a new random id (for example `crypto.randomUUID()`) when a drive starts and every 10 minutes after that. Never derive it from the account, the device or the time.
6. **No identifiers.** Never send the account token, device id, advertising id or anything else stable with probes. Send only the fields listed above.
7. **Send `end: true`** on the last batch of a drive and on the last batch before each id rotation, so the server can close the trip without waiting.
8. **Only while driving.** Do not send probes while the app is navigating on foot, while stopped for long periods, or when the driver is not using navigation.

## Known limits and next steps

- The nearest-road lookup scans every stored road speed. If that becomes slow, add a geohash index on the representative points.
- Trip keys live in the memory of the process that receives the probes. In production this is a single Durable Object, so that all batches of one trip reach the same place; see `docs/adr/0001-storage.md`. While it holds trips it sets an alarm every 5 s so it is not evicted between batches; the alarm time is the only thing it writes to its storage, never a point or a trip id. A restart still loses open trips, which is acceptable.
- Rounding to 1 m and cutting 300 m do not make a single trip anonymous on their own; the protection comes from combining them with id rotation, the three-trip rule and short retention.
