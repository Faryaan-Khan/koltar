# Deployment

The backend is one Cloudflare Worker with a D1 database, one Durable Object
class and three Cron Triggers, plus a Firebase project for sign-in, App Check
and push. Everything below is on free plans.

Code: `src/worker.js` (entry), `wrangler.toml` (bindings), `schema/` (D1 migrations).

## Free-plan limits that matter

Values, source pages and the per-driver estimates are in `docs/adr/0001-storage.md` (read 30 Dec 2026). Recheck before launch; providers change them.

| Service | Free limit | What uses it here | Headroom |
|---|---|---|---|
| Workers requests | 100,000 a day, reset 00:00 UTC (04:00 Mauritius); cron runs count, Durable Object calls do not | Every API call; 1,440 + 288 + 1 cron runs a day | The first limit to bind, at about 1,000 drivers a day. Cache hits still count as requests, so caching does not help here; see the ADR for the fallback |
| Workers CPU | 10 ms a request or cron run | Report creation (scoring, a few queries), CAP signing | Signing is one Ed25519 operation; scoring is arithmetic. Watch `cpu_time` in Workers Logs |
| Workers subrequests | 50 a request (`fetch` and Cloudflare services), 1,000 to internal services; D1: 1,000 queries a request | FCM sends (about 12 for a flood report), topic changes, MMS polling (up to 17) | `POST /v1/devices` makes at most 40 topic changes and the minute job finishes the rest (30 a run) |
| Cron Triggers | 5 per account | 3 used | |
| D1 rows read | 5 million a day | Map lists, scoring (votes, nearby reports, accounts) | Binds at about 1,500 drivers a day unless feed responses are cached inside the Worker |
| D1 rows written | 100,000 a day | Reports, votes, accounts, idempotency, probe batches, road speeds | About 7,000 drivers a day if road speeds are posted as changes only, see below |
| D1 storage | 500 MB per database, 5 GB per account | Reports and votes grow; probes and speeds are purged | Years at expected volume for one database |
| Durable Objects | SQLite-backed classes only; 100,000 requests and 13,000 GB-s a day, separate from Workers requests | Probe batches (one request each), 1 shard call a minute, and a keep-awake alarm every 5 s while trips are held (at most about 11,000 GB-s a day) | Trip data in memory only; only the alarm time is stored |
| Firebase Auth | Anonymous sign-in at no cost; 100 sign-ups an hour per IP; 3,000 daily active users on Spark once on Identity Platform (needed for admin TOTP) | Every driver | Move to Blaze before 3,000 drivers a day; turn on automatic clean-up of anonymous accounts |
| Firebase App Check | Play Integrity: 10,000 requests a day per app on the standard tier; App Attest: no Firebase quota | One attestation per app session, then cached tokens | About 5,000 drivers a day; ask Google for a higher Play Integrity tier before launch (app must be on Google Play) |
| Firebase Cloud Messaging | No cost; 600,000 messages a minute; 2,000 topics per app instance; 3,000 topic changes a second per project | Topic sends | Far from all three |

### The D1 write budget

Rough writes per event: new report 4 to 6 rows (report, account, idempotency, re-scored neighbours), vote 3 to 5, device registration 1, probe batch 2 (insert, then delete when Routing takes it), road speed 1 per way per post.

- **Probe batches.** 1,000 drivers sharing speed for 2 hours a day, with the 10-minute trip id, close about 12,000 trips a day: 24,000 writes.
- **Road speeds.** Every way in every post is a write (one row per way, direction and hour). Posting all 5,000 ways every 5 minutes would be 1.4 million writes a day, 14 times the free limit. The Routing job should post only ways whose speed moved by 10% or more since its last post, or that are below 90% of free flow (the only speeds that change a decision here). That is expected to be a few hundred ways per post at peak.
- If writes still run short, the ADR's fallback applies: keep probe batches in the trip buffer Durable Objects until Routing pulls them, instead of D1.

## Set up

Prerequisites: a Cloudflare account, `wrangler` (`npx wrangler` is fine), a Firebase project.

1. **Firebase**
   - Authentication: enable the Anonymous provider. For admins, enable email sign-in with multi-factor authentication (TOTP), and set the `admin` custom claim on admin accounts with the Admin SDK from a trusted machine.
   - App Check: register the Android app with Play Integrity and the iOS app with App Attest. Note each app id (`1:<number>:android:<hash>`, `1:<number>:ios:<hash>`).
   - Project settings: note the project id and the project number.
   - Service accounts: create a key for a service account with the "Firebase Cloud Messaging API Admin" role only. Treat the JSON as a secret.
2. **D1**
   ```sh
   wrangler d1 create mauritius-nav          # copy database_id into wrangler.toml
   wrangler d1 migrations apply mauritius-nav --remote
   ```
3. **Variables.** Edit `[vars]` in `wrangler.toml`: project id and number, App Check app ids, allowed web origins, public base URL, `CAP_SENDER` (a domain you control), `FEED_KEY_ID`. Keep `CAP_STATUS = "Test"` and `PUSH_MODE = "dry"` for the first deploy.
4. **Secrets.**
   ```sh
   node scripts/gen-signing-key.mjs k1 > private-jwk.json
   wrangler secret put CAP_SIGNING_KEY < private-jwk.json && rm private-jwk.json
   wrangler secret put FIREBASE_SERVICE_ACCOUNT < service-account.json
   openssl rand -base64 48 | wrangler secret put INTERNAL_TOKEN
   ```
   Give `INTERNAL_TOKEN` to the Routing team through a password manager, never in chat or a repository.
5. **Deploy.** `wrangler deploy`. Check `GET /v1/health`, `GET /v1/warnings` (after 5 minutes `source` should be `mms-cap`) and `GET /v1/.well-known/feed-signing-key.json`.
6. **Go live with pushes.** Set `PUSH_MODE = "fcm"` and deploy. Set `CAP_STATUS = "Actual"` only when the service is announced.
7. **Cloudflare rules** (dashboard, free): a cache rule for the open-data paths above (respect origin `cache-control`), and a rate-limiting rule on `/v1/*` per IP as a second layer behind the in-Worker limits. The cache rule must bypass the cache for requests with an `Authorization` header: `GET /v1/reports` with a driver token returns unconfirmed fixed cameras to established accounts only, so a cached open answer must never be served to it, nor its answer to anyone else.

## Values that wait on the host

These are placeholders until the production host and domain are chosen. Set them in `[vars]` in `wrangler.toml` and deploy; no code change is needed.

| Variable | Placeholder | Set to |
|---|---|---|
| `CAP_SENDER` | `alerts.example.org` (also the default when unset) | A domain we control, for example `alerts.<our domain>`. It is the `<sender>` and the first part of every CAP identifier, so pick it once: changing it later makes every CAP identifier new to consumers. |
| `PUBLIC_BASE_URL` | `https://api.example.org` (unset: the address the request came in on) | The public HTTPS address of the API, without `/v1`. Feed entries and the Atom `self` link are built from it. |
| `WEB_URL` | `https://map.example.org` | The web map, sent as `<web>` in report CAP documents. |
| `ALLOWED_ORIGINS` | `https://map.example.org` | The web map's origin, for CORS. |

The CAP `<senderName>` is fixed to `Koltar` in both languages (`src/api/config.js`).

## Local development

```sh
npm test          # all tests, offline
npm run dev       # API on http://localhost:8787 with the in-memory store
```

`npm run dev` needs no accounts: App Check is off, pushes are dry-run, the
signing key is generated at start, and tokens are `Bearer dev:<uid>` (driver)
or `Bearer dev:<uid>:admin` (admin with a second factor). Set `DEV_WARNINGS=on`
to poll the real MMS feed. `wrangler dev` also works once `wrangler.toml` has a
real D1 id; apply migrations locally with `wrangler d1 migrations apply mauritius-nav --local`.

## Rotating keys

- **Feed signing key:** generate a new key with a new kid, set both secrets and `FEED_KEY_ID`, deploy. Consumers refetch the key when they see an unknown kid (`docs/alerts.md`).
- **Internal token:** set a new secret, give it to Routing, deploy.
- **Service account:** create a new key, `wrangler secret put FIREBASE_SERVICE_ACCOUNT`, deploy, then delete the old key in Google Cloud.
