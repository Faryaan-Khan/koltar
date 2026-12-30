# Driver reports: scoring and lifecycle

Code: `src/reports/`. Everything there is pure (no storage, no network), so the HTTP handlers load what they need from the store, call these functions and write back the result.

| File | Does |
|---|---|
| `types.js` | Report types, lifetimes, input validation, English and French text |
| `abuse.js` | GPS fix checks, per-type cooldowns, hourly cap, account trust |
| `score.js` | Confidence score, publish / pending / remove decision, routing gate |
| `lifecycle.js` | Stored report shape, duplicate merging, votes, expiry, public JSON |
| `closures.js` | Polygons routing must avoid (`GET /v1/closures.geojson`) |

## Creating a report

1. `validateReportInput(body, now)`: shape and values. `subtype` is optional for every type and stored as `null` when missing (see No subtype below). Error codes: `invalid_type`, `invalid_subtype`, `invalid_location`, `invalid_heading`, `invalid_fix`, `invalid_client_id`, `invalid_until`.
2. `checkFix(value, now)`: the phone's fix is inside Mauritius or Rodrigues, not more than 30 s in the future (clock drift), accuracy 100 m or better, and the reported point is within 500 m of it. The fix time is the report time (`reportTimeOf`, never later than arrival): a report made with no signal waits in the app's queue and keeps the time it was made. It is refused as `report_too_old` when it arrives more than 24 h after that time or after its life has ended (report time + the type's life, or `until` for a closure that has one). Errors: `out_of_area`, `stale_fix`, `report_too_old`, `poor_accuracy`, `too_far_from_fix`.
3. `uploadOk(account, now)`: at most 40 uploads per account per rolling hour of arrival time, so a day of backdated reports cannot be sent at once. Then `cooldownOk(account, type, at, now)` on report times: no two reports of the same type from the same account within 2 min of each other (5 min for police, cameras, closures and traffic lights), in whichever order they arrive, and at most 20 reports in any hour of report time. `retryAfterS` is the wait from now before a new report of that type would pass; the refused report never will, since its time is fixed.
4. Look for an earlier report with the same `clientId` from the same account first (offline retry), then `findDuplicate(value, candidates, now, at)` over reports in the `gh5` cell and its neighbours that are still active. A duplicate is the same type (and the same subtype for cameras: a mobile check next to a fixed camera is another thing) within 150 m and, for one-sided types, heading within 45°, that had not ended by the report time and was made no more than one lifetime after it. If one is found, treat the new report as a `still_there` vote on it at the report time (`applyVote`), so a late upload extends the life only from when it was seen, and store a vote for that account. A late upload older than that account's own vote on the report changes nothing. When the duplicate has already ended, the late report stands on its own if it is within its life.
5. Otherwise `newReport(value, { id, uid, now, at, reporterTrust, reporterPublished })`: `createdAt` is the report time and the life runs from it. Then `assess` and `applyAssessment`; the score's corroboration window and recent-vote window both use these times.
6. `noteReport(account, type, at, now)` and store the account.
7. Push only when more than 5 min of life is left (`MIN_LIFE_TO_PUSH_MS`).

## No subtype

The app sends a report on the first tap; the driver may then pick the subtype from the Undo bar (`PATCH /v1/reports/{id}`, see Refining a new report). Until then `subtype` is `null`. `kindOf(report)` in `types.js` gives the subtype the report behaves as, and `lifeOf`, `confirmationsToShow`, `sameKind` and `affectsRouting` all go by it; `reportText` goes by the stored subtype, so the text is the type's own label.

- Types with one subtype (`police`, `closure`, `traffic_light`) behave as that subtype (`nullAs` in `types.js`). A closure with no subtype is still a closed road and can feed routing once it passes the gate.
- `camera` behaves as `mobile`: 2 h life, no confirmation gate, and it merges with mobile checks but never with a fixed camera. Only `fixed` has the 30-day life and the 3-confirmation gate, so a wrong first tap can never put a camera on the map for a month.
- `flood` behaves as no subtype at all: a warning only. Only `impassable` is in `routingSubtypes`, so a flood with no subtype never reroutes anyone, however well it is corroborated.
- `jam`, `accident` and `hazard` have the type's life. Their subtypes are degrees of one thing (or, for hazards, merged anyway), so a report with no subtype merges with one that has a subtype, and the other way round, as before.
- Scoring is the same as with a subtype: the score never looks at the subtype except through `affectsRouting` (the routing gate) and `sameKind` (who corroborates).

## Refining a new report

`PATCH /v1/reports/{id}` (`refineReport` in `src/api/reports.js`) lets the reporter set the subtype, the side or both after the first tap. Decisions:

- **Who.** Only the reporter's account. Any other caller gets `404` `not_report_owner`, the same as for an id that does not exist, so ids cannot be probed. A report that merged into an existing one is that report's confirmation, not a report of the caller's, so it cannot be refined.
- **When.** Within `EDIT_WINDOW_MS` (60 s) of `receivedAt`, the arrival time set on creation; not of the fix time, so a report from the offline queue can still be refined when it goes up. Reports stored before `receivedAt` existed cannot be refined.
- **How often.** Several changes inside the window, each re-scored; the window never restarts. A chosen subtype cannot go back to `null`.
- **Repeats.** The same values again are `200` with `changed: false` and touch nothing, at any time, so a retry is safe.
- **Confirmations already in.** Merged duplicates and votes from other accounts confirm what the report was. A change of degree (`heavy` to `standstill`, `minor` to `major`, a flood to `impassable`) keeps them. A change that makes it another thing, which for now is a camera moving between `mobile` (or no subtype) and `fixed` (`sameKind` turns false), or any change of side (the effective heading turns round), is refused with `409` `edit_window_closed` once `confirmations` is above 0. A fixed camera therefore never starts with confirmations that were given for a mobile check.
- **Life.** `refine(report, { subtype, side }, now)` in `lifecycle.js` works the end time out again for the new subtype, from `createdAt` and `lastConfirmedAt` as if it had had that subtype from the start (capped at 3 lifetimes); a closure with `until` keeps it. A camera set to `fixed` is then held back until three established confirmations, like any new fixed camera; if it was public, `shownAt` is kept so its end is still a CAP Cancel.
- **Score and routing.** `reassess` runs `assess` and `applyAssessment` and stores `routable`; when `routable` changes the cached `GET /v1/closures.geojson` is rebuilt at once. Same-type reports around it are re-scored too, since it may now corroborate them or stop doing so.
- **Push.** Not sent again, except when the change newly makes the report routable or raises its CAP severity (`reportSeverity`: an accident set to `major`, a flood to `impassable`), or the re-score publishes a pending report. Other refinements reach drivers through the next map or route refresh under the same id; a second push for "heavy" after "traffic jam" would only be noise.
- **Duplicates after a change.** The report is not merged into another report after a change, even if it now matches one (a camera set to `fixed` next to a known fixed camera). Both stay; later reports merge into the closer one. Merging after the fact would move one account's report into another's.

## Side of the road

`police`, `accident` and `closure` take `side` (`sides` in `types.js`): `my_side`, the default, or `other_side`, for something the driver sees on the opposite carriageway of a dual road such as the M1. A closure can also be `both`, for a road shut in both directions (on a single carriageway such as Royal Road in Curepipe this is the usual case). Other types refuse `side` with `invalid_side`, and `both` on police or an accident is `invalid_side` too, so an app bug that sends a side for a jam shows up at once instead of being dropped.

The stored `heading` stays the reporter's own direction of travel. `effectiveHeading(report)` turns it round (heading + 180, mod 360) for `other_side`, and returns `null` for `both`, like a report with no heading. Every direction check uses it, and `null` matches any direction:

- `findDuplicate`: an `other_side` police report from a northbound driver merges with a `my_side` report from a southbound one, and not with a `my_side` report from another northbound driver. A both-way closure takes in a one-way closure report within 150 m from either direction, and a one-way report merges into a both-way closure the same way. Two one-way closures in opposite directions stay two reports.
- Widening on merge (`widenSide` in `lifecycle.js`): when another account's `both` report merges into a one-way closure, the closure becomes `both`. That only adds the other direction, so the confirmations it had, given for its own direction, still hold, and same-type reports around it are re-scored, since it now backs closures going the other way. Nothing narrows a both-way closure, and a one-way report from the opposite direction does not widen anything: it stands as its own closure with its own confirmations, which gives drivers in each direction the same alerts as one both-way closure without letting one direction's confirmations count for the other. The reporter's own second report never merges (5 min cooldown, and no self-confirmation), and a late upload older than that account's own vote changes nothing, as for any merge. The widened closure is not pushed again: push goes by place, not direction, so the same devices already had it.
- Corroboration in `assess` (nearby reports in the same direction within 60°): a both-way closure backs one-way closures in either direction and is backed by them; a one-way closure is not backed by one in the other direction.
- `reportsAlongRoute` in `src/alerts/route.js`, so the report is listed and voiced only on routes going the way it applies to; a both-way closure on routes either way.

A change of side with `PATCH`, `both` included, follows the rule above: allowed until another account has confirmed the report, refused with `edit_window_closed` after that, since the effective heading changes.

`publicView` shows `side` for these three types (with `heading` as reported); the app compares `heading` + 180 with the driver's direction when `side` is `other_side`, and shows a `both` closure whatever the direction. A both-way closure reads "Road closed in both directions" / "Route fermée dans les deux sens" (`sideLabels` in `types.js`, followed by the `until` time when there is one); a one-way closure keeps "Road closed", because the map and the route already show which way.

Routing does not use `side`. The box each closure puts into `GET /v1/closures.geojson` (60 m either side of the point) already covers both carriageways and does not depend on the heading, so a one-way and a both-way closure at the same point exclude the same area. The CAP feed and push do not use the direction either: push goes to the geohash cells around the point, and the CAP area is the point's area, so only the text changes.

## Account trust

```
trust = maturity × record × goneRecord
maturity   = clamp(age / 72 h, 0.2, 1)
record     = min(1, 2 · (published + 1) / (published + rejected + 2))
goneRecord = min(1, 2 · (goodGone + 1) / (gone + 2)),  goodGone = gone − goneContradicted
```

A new account starts at 0.2 and reaches 1 after three days with a clean record. Below `MIN_TRUST_TO_PUBLISH` (0.1) new reports are `pending` until an admin reviews them. A brand-new account drops below it after three rejected reports.

Counters on the account record:

- `published`: increment when a report ends its life (expires) without being removed or rejected **and** had at least one confirmation from another account. Counting at creation would let any fresh account earn a record by posting reports nobody checks.
- `rejected`: rejected by an admin, or removed by gone votes.
- `gone`: gone votes cast. `goneContradicted`: gone votes on a report that another account then confirmed as still there.
- A report its reporter withdrew (`DELETE /v1/reports/{id}`, `endedBy: "withdrawn"`) counts in none of these: it is neither published nor rejected, and gone votes it had contradicted no longer count as contradicted. A merged confirmation that is withdrawn takes back the contradictions it made.

The record keeps only counters, report types and timestamps (`recentReports`: type and report time; `recentUploads`: arrival times), never a location.

## Confidence score

```
confidence = 0.55·C + 0.30·R + 0.15·I − 0.5·G   (− 0.2 if live speeds show a jam is not there)
```

- **C, corroboration.** Other accounts backing the report: their `still_there` votes (merged duplicates count as such) and their own reports of the same type within 500 m, same direction within 60°, created within one lifetime. One entry per account, weighted by its trust. Accounts with trust below 0.5 together count as one corroborator at most. `C = 1 − exp(−n/2)` over the weighted count, so ten confirmations are not ten times one.
- **R, reputation.** The reporter's trust when the report was made, capped by their current record, so rejections since then count straight away.
- **I, independent evidence**, 0 or up to 1: for jams, live speed on the road at or below half the free-flow speed (none from 80% up); for floods, an active heavy or torrential rain warning; for any type, a corroborator with an established account (trust ≥ 0.5) that has published reports before.
- **G, gone pressure.** Weighted gone votes over all recent vote weight, in the last 20 minutes. The report itself counts as the reporter's still-there vote while it is that recent.

Typical values: a lone report from a trusted account is 0.30; add two established confirmations and it is about 0.65.

## Decisions

`assess(report, ctx)` returns `{ confidence, components, decision, routable, flags, detail }`.

- `publish`: the default for an account at or above `MIN_TRUST_TO_PUBLISH`. Drivers need warnings now, and the confidence is shown with the report.
- `pending`: reporter below `MIN_TRUST_TO_PUBLISH`. Published without an admin if confidence reaches 0.45 (`TAU_PROMOTE`) and the evidence gate below passes.
- `remove`: at least two distinct accounts voted gone in the last 20 minutes and their weight is more than 1.5 × the still-there weight in the same window. Young accounts are capped at one in total here too, so a group of fresh accounts cannot wipe a report a trusted driver just made.

`routable` (the report goes into `GET /v1/closures.geojson`) needs all of:

- the report closes the road (`closure`, or `flood` with subtype `impassable`),
- decision `publish`,
- confidence ≥ 0.6 (`TAU_ROUTE`),
- independent evidence (I ≥ 0.5) or at least two established corroborators.

A single closure from any account, or one confirmed by any number of brand-new accounts, never reroutes traffic.

Store `routable` on the report each time `assess` runs: `closures.js` reads the stored `routable: true` and never re-scores.

Flags: `no_independent_evidence`, `gone_votes`, `traffic_flowing`, `low_trust_reporter`.

Re-run `assess` whenever a vote arrives, a duplicate merges, a nearby report of the same type arrives, or segment speeds or rain warnings change, then `applyAssessment`. It sets `confidence`, marks a removed report `removed` with `expiresAt = now`, and publishes a pending report the score cleared. It never moves a published report back to pending.

## Lifetimes and votes

| Type | Life | One-sided |
|---|---|---|
| jam | 30 min | yes |
| police | 60 min | yes |
| accident | 90 min | yes |
| hazard | 2 h | yes |
| flood | 3 h | no |
| closure | 6 h or `until` (max 7 days) | yes, unless `side` is `both` |
| traffic_light | 12 h | no |
| camera, fixed | 30 days, shown after 3 confirmations | yes |
| camera, mobile | 2 h | yes |

A `still_there` vote sets the end to `now + life`, never earlier than the current end and never later than `createdAt + 3 × life`. A closure with `until` keeps `until`. The reporter's own confirmation does nothing. Pass `previousKind` to `applyVote` when the account had voted before, so a changed vote moves the counters instead of adding to both.

`lifeOf(report)` gives the life for a type and subtype.

`voteAllowed(report, fix, now)`: the report is active and the voter's fix is fresh, precise and within 1 km. Errors: `report_not_active`, `invalid_fix` and the fix codes above.

## Speed cameras

A fixed camera stays for months, so a report lives 30 days and each confirmation pushes it out by another 30 days (90 days at most from creation). A wrong one would stay on the map that long, so it is held back from public views until three distinct established accounts (trust ≥ 0.5) other than the reporter have confirmed it:

- `assess` counts them in `detail.establishedConfirmations`: accounts whose latest vote is `still_there`, merged duplicates included. Nearby separate reports do not count, since 500 m away can be another camera.
- `applyAssessment` stores the count on the report as `establishedConfirmations`.
- `isPublic(report, now)` is false while `confirmationsMissing(report)` is above 0. Use `isPublic`, not `status`, for every public output: `GET /v1/reports`, along-route, the CAP feed and pushes. The report is still active, so later reports of it merge into it and count.
- The reporter's own `POST` response (`publicView(report, { withStatus: true })`) carries `awaitingConfirmations`, so the app can say it will show once confirmed.

A mobile speed check lives 2 h and shows at once, like a police report. Both are one-sided (a camera faces one carriageway) and never affect routing. The gate is `showAfter` in `types.js`; `confirmationsToShow(report)` reads it.

`publicView(report)` gives the `GET /v1/reports` shape: no account id, client id or trust. Closures also carry `until`. Pass `{ withStatus: true }` for the reporter's own `POST` response.

## Closure polygons for routing

`GET /v1/closures.geojson` is built by `buildClosures` in `src/api/closures.js`, which the Routing team passes to Valhalla as `exclude_polygons`. It uses only reports whose stored `routable` flag is true (set from `assess` on every re-score) and that close the road (`closure`, or `flood` with subtype `impassable`), plus admin closures. Touching boxes are merged, boxes inside an admin closure are dropped, and at most 50 areas are returned, worst first. See the comments in that file for the details.
