# Store

Every handler talks to storage through the small interface in `store.js`, so
the same code runs against the in-memory store (tests, local dev) and Cloudflare
D1 (production, free plan). See `docs/adr/0001-storage.md`.
