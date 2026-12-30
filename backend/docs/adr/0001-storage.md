# ADR 0001: Cloudflare D1 for storage

Status: accepted (Dec 30, 2026)

## Context

Banjir Alert Kedah stores reports in Firestore and serves its API from a Cloudflare Worker. A navigation app writes far more often: every report, every "still there" or "gone" vote, and, once speed sharing is on, a probe batch every 30 to 60 seconds from every sharing driver. Firestore's free quota is 20,000 writes and 50,000 reads a day.

## Decision

Keep the Worker and keep Firebase for sign-in, App Check and push (FCM), but store data in Cloudflare D1 (SQLite), bound to the same Worker. D1's free plan allows 100,000 written rows and 5 million read rows a day. All handlers go through the store interface in `src/store/store.js`, so an in-memory store runs the tests and a Firestore store can be added back if needed.

Open probe trips live in memory in one Durable Object class (`TripBufferObject`, 1 shard). Workers KV is not used.

## Free-plan limits we rely on

All pages below were read on 30 Dec 2026. Providers change these numbers; recheck before launch.

| Service | Limit (free plan) | Value | Source |
|---|---|---|---|
| Workers | Requests | 100,000 a day, reset 00:00 UTC; over the limit requests fail with error 1027 | [Workers limits](https://developers.cloudflare.com/workers/platform/limits/) |
| Workers | CPU time | 10 ms per HTTP request and per Cron Trigger run | [Workers limits](https://developers.cloudflare.com/workers/platform/limits/) |
| Workers | Subrequests | 50 per invocation (`fetch` and Cloudflare services); 1,000 to internal services | [Workers limits](https://developers.cloudflare.com/workers/platform/limits/) |
| Workers | Cron Triggers | 5 per account | [Workers limits](https://developers.cloudflare.com/workers/platform/limits/) |
| Workers | Memory | 128 MB per isolate | [Workers limits](https://developers.cloudflare.com/workers/platform/limits/) |
| D1 | Rows read | 5 million a day, reset 00:00 UTC; queries fail once reached | [D1 pricing](https://developers.cloudflare.com/d1/platform/pricing/) |
| D1 | Rows written | 100,000 a day, reset 00:00 UTC; queries fail once reached | [D1 pricing](https://developers.cloudflare.com/d1/platform/pricing/) |
| D1 | Storage | 500 MB per database, 5 GB per account, 10 databases | [D1 limits](https://developers.cloudflare.com/d1/platform/limits/) |
| D1 | Queries | 1,000 per Worker invocation; 100 bound parameters per query | [D1 limits](https://developers.cloudflare.com/d1/platform/limits/) |
| Durable Objects | Requests | 100,000 a day, a pool separate from Workers requests | [Durable Objects pricing](https://developers.cloudflare.com/durable-objects/platform/pricing/), [Workers pricing](https://developers.cloudflare.com/workers/platform/pricing/) |
| Durable Objects | Duration | 13,000 GB-s a day, charged as 128 MB per object while it runs or sits in memory unable to hibernate | [Durable Objects pricing](https://developers.cloudflare.com/durable-objects/platform/pricing/) |
| Durable Objects | Storage | SQLite-backed classes only: 5 million rows read and 100,000 written a day, 5 GB | [Durable Objects pricing](https://developers.cloudflare.com/durable-objects/platform/pricing/) |
| Durable Objects | Hibernation | After 10 s without a request an eligible object hibernates and its in-memory state is discarded | [Durable Object lifecycle](https://developers.cloudflare.com/durable-objects/concepts/durable-object-lifecycle/) |
| Firebase Cloud Messaging | Price | No cost | [Firebase pricing](https://firebase.google.com/pricing) |
| Firebase Cloud Messaging | Sends | 600,000 messages a minute per project (HTTP v1) | [FCM throttling and quotas](https://firebase.google.com/docs/cloud-messaging/throttling-and-quotas) |
| Firebase Cloud Messaging | Topics | 2,000 topics per app instance; subscribe or unsubscribe at most 3,000 QPS per project; 1,000 concurrent fanouts per project | [Topic messaging](https://firebase.google.com/docs/cloud-messaging/topic-messaging) |
| Firebase Cloud Messaging | Batch subscribe | 1,000 tokens per request | [Manage topic subscriptions](https://firebase.google.com/docs/cloud-messaging/manage-topic-subscriptions) |
| Firebase App Check | Price | No cost, subject to each attestation provider's quota | [Firebase pricing](https://firebase.google.com/pricing) |
| Firebase App Check | Play Integrity (Android) | 10,000 requests a day per app on the standard tier, shared by classic and standard requests; more on request once the app is on Google Play | [App Check](https://firebase.google.com/docs/app-check), [Play Integrity setup](https://developer.android.com/google/play/integrity/setup) |
| Firebase App Check | App Attest (iOS) | No Firebase quota; Apple's own limits apply and are not published on that page | [App Check](https://firebase.google.com/docs/app-check) |
| Firebase Authentication | Anonymous sign-up | 100 new accounts an hour per IP address; 100 million anonymous accounts | [Auth limits](https://firebase.google.com/docs/auth/limits) |
| Firebase Authentication | Daily active users | 3,000 a day on the Spark plan, for projects on Firebase Authentication with Identity Platform | [Auth limits](https://firebase.google.com/docs/auth/limits) |
| Firebase Authentication | Monthly active users | 50,000 at no cost; anonymous users are left out of the count when automatic clean-up is on | [Firebase pricing](https://firebase.google.com/pricing), [Identity Platform pricing](https://cloud.google.com/identity-platform/pricing) |

Notes on the table:

- The Identity Platform pricing page could only be read as a copy dated 27 Oct 2026.
- TOTP multi-factor for admins needs Firebase Authentication with Identity Platform ([TOTP MFA](https://firebase.google.com/docs/auth/web/totp-mfa)), so the 3,000 daily active user cap applies to us while the Firebase project stays on Spark. The page does not say whether anonymous users count towards it; we assume they do.
- Cache hits still count as Worker requests, even with Workers Cache turned on ([Workers Cache](https://developers.cloudflare.com/workers/cache/)). Caching saves CPU time and D1 reads, not requests.
- Daily Cloudflare limits reset at 00:00 UTC, which is 04:00 in Mauritius. A limit reached in the evening rush stays reached until 04:00.

## What we use per day at N drivers

N is the number of drivers who open the app on a given day. The app's refresh rates are not fixed yet, so these are planning figures. Per driver per day we assume: two drives of 25 minutes; the report list refreshed every minute while driving, warnings and closures every 5 minutes (about 70 feed reads); 2 device registrations; 0.2 reports and 1 vote; 3 in 10 drivers sharing speed at one probe batch a minute; 4 in 5 drivers on Android, with about 2.5 App Check attestations a day each.

Fixed load whatever N is: 1,729 cron runs and about 1,700 Routing calls (probe pulls each minute, speed posts each 5 minutes); 5,760 shard calls from the minute job; about 30,000 rows written for road speeds (about 100 changed ways per post) and purges; about 500,000 rows read by the jobs.

| Meter (free limit) | Per driver | N = 500 | N = 1,000 | N = 2,000 | N = 5,000 | Reached at |
|---|---|---|---|---|---|---|
| Workers requests (100,000) | 90 | 48,500 | 93,500 | 183,500 | 453,500 | about 1,050 drivers |
| D1 rows read (5 million) | 3,000 | 2.0 M | 3.5 M | 6.5 M | 15.5 M | about 1,500 drivers |
| Auth daily active users (3,000) | 1 | 500 | 1,000 | 2,000 | 5,000 | 3,000 drivers |
| Play Integrity (10,000) | 2 | 1,000 | 2,000 | 4,000 | 10,000 | about 5,000 drivers |
| Durable Object requests (100,000) | 15 | 13,260 | 20,760 | 35,760 | 80,760 | about 6,300 drivers |
| D1 rows written (100,000) | 10 | 35,000 | 40,000 | 50,000 | 80,000 | about 7,000 drivers |

FCM, D1 storage, CPU time and Durable Object duration stay far from their limits at these sizes.

## Which limit binds first, and the fallback

**Workers requests bind first, at about 1,000 drivers a day**, with D1 rows read close behind at about 1,500. D1 writes, which this ADR was first written around, bind only at about 7,000, as long as road speeds are posted as changes only (see `docs/deployment.md`).

Fallbacks, in order:

1. **Cache feed responses inside the Worker** (Cache API, keyed by the bounding box rounded to a grid), so drivers in the same area share one D1 query. This pushes the D1 read limit well past the request limit, but saves no requests.
2. **Slow the app down where drivers will not notice.** Report list every 2 minutes while driving and on map move, warnings and closures every 10 minutes, a probe batch every 2 minutes (120 points at 1 Hz, already the batch maximum). That is about 46 requests per driver and carries about 2,000 drivers a day on the free plan. The rates go into `docs/api.md` so the App team can match them.
3. **Workers Paid plan**, USD 5 a month minimum: 10 million requests a month included (about 330,000 a day), and D1 at 25 billion rows read and 50 million written a month ([Workers pricing](https://developers.cloudflare.com/workers/platform/pricing/)). That carries about 3,600 drivers a day at 90 requests each, or about 7,000 at 46. It costs money, so it needs the project lead's decision before launch.
4. **Firebase Blaze plan** before 3,000 drivers a day, to lift the daily active user cap, with automatic clean-up of anonymous accounts turned on so they stay out of the monthly count. Blaze needs a billing account.
5. **Play Integrity tier increase** before 5,000 drivers a day. The form needs the app on Google Play and can take up to a week.

If D1 writes still run short after that, probe batches stay in the trip buffer Durable Objects until Routing pulls them, instead of going through D1.

## Consequences

- No Firestore security rules: the app never writes to the database directly; every write goes through the API, which checks the caller.
- Queries are plain SQL with indexes on geohash prefix and expiry.
- A free limit, once reached, stops that service for everyone until 04:00 Mauritius time. Set Cloudflare notifications at 70% of daily Workers requests and D1 rows.
- A trip buffer shard that gets no request for about 10 seconds may be evicted, losing the open trips it holds in memory. The buffer runs as one shard, which sets an alarm every 5 s while it holds trips so it stays loaded between a trip's batches, and lets the alarm lapse when empty. Kept awake all day this is about 11,000 GB-s, within the 13,000 GB-s free; four shards would need about 44,000. Only the alarm time is stored, never trip data. If sharing traffic outgrows one shard, revisit with more shards on Workers Paid.
