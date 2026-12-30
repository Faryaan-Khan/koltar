# Store

Every handler talks to storage through the interface in `store.js`, so the
same code runs against the in-memory store (tests, local dev) and Cloudflare
D1 (production, free plan). See `docs/adr/0001-storage.md`.

| File | What |
|---|---|
| `store.js` | The interface: method list and what each returns |
| `memory.js` | In-memory store for tests and `npm run dev` |
| `d1.js` | D1 store; schema in `schema/` (migrations, applied in order) |
| `trip-buffer-do.js` | Durable Object that holds open probe trips in memory (one shard, kept awake by an alarm while it holds trips) |

`test/store.contract.test.js` runs one behaviour suite against both stores. The
D1 run uses `node:sqlite` with the real schema as a stand-in for a D1 binding
and is skipped on Node builds without it.
