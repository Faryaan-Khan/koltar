# ADR 0001: Cloudflare D1 for storage

Status: proposed

## Context

Banjir Alert Kedah stores reports in Firestore and serves its API from a Cloudflare Worker. A navigation app writes far more often: every report, every "still there" or "gone" vote, and, once speed sharing is on, a probe batch every 30 to 60 seconds from every sharing driver. Firestore's free quota is 20,000 writes and 50,000 reads a day.

## Decision

Keep the Worker and keep Firebase for sign-in, App Check and push (FCM), but store data in Cloudflare D1 (SQLite), bound to the same Worker. D1's free plan allows 100,000 written rows and 5 million read rows a day, and 5 GB of storage. All handlers go through the store interface in `src/store/store.js`, so an in-memory store runs the tests and a Firestore store can be added back if needed.

## Consequences

- No Firestore security rules: the app never writes to the database directly; every write goes through the API, which checks the caller.
- Queries are plain SQL with indexes on geohash prefix and expiry.
- If the free write quota gets tight, probe batches move to a Durable Object that aggregates in memory and writes once a minute.
