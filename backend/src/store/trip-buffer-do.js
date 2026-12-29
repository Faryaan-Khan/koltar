// Open probe trips live in Durable Objects, because Worker isolates do not
// share memory and every batch of one trip has to reach the same buffer.
//
// A trip goes to one of N shards (default 4) chosen by a hash of the app's
// trip id. Each shard is one Durable Object holding a TripBuffer in memory
// only: nothing is written to Durable Object storage, so open trips are never
// on disk and are lost when the object is evicted (see docs/privacy.md).
//
// Both helpers below expose the same small interface to the API and the cron
// job:
//   add(trip, points, { end })  -> { kept, dropped }
//   closeAll(now)               -> { batches: [{ id, area, points }], purged }
import { TripBuffer } from '../traffic/trips.js';

export const TRIP_SHARDS = 4;

const enc = new TextEncoder();

/** Shard index for an app trip id: first 4 bytes of SHA-256, modulo `shards`. */
export async function shardOf(trip, shards = TRIP_SHARDS) {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-256', enc.encode(String(trip))));
  const n = ((d[0] << 24) | (d[1] << 16) | (d[2] << 8) | d[3]) >>> 0;
  return n % shards;
}

const json = (data, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { 'content-type': 'application/json' } });

/** Durable Object class (binding TRIP_BUFFER in wrangler.toml). */
export class TripBufferObject {
  constructor(_state, _env, { buffer } = {}) {
    // _state.storage is deliberately unused: memory only.
    this.buffer = buffer ?? new TripBuffer();
  }

  async fetch(request) {
    const { pathname } = new URL(request.url);
    if (request.method !== 'POST') return json({ ok: false, error: 'method_not_allowed' }, 405);
    let body;
    try {
      body = await request.json();
    } catch {
      return json({ ok: false, error: 'invalid_json' }, 400);
    }
    if (pathname === '/add') {
      if (typeof body?.trip !== 'string' || !Array.isArray(body.points)) return json({ ok: false, error: 'invalid_points' }, 400);
      const result = await this.buffer.add(body.trip, body.points, { end: body.end === true });
      return json({ ok: true, ...result });
    }
    if (pathname === '/close') {
      const now = Number.isFinite(body?.now) ? body.now : Date.now();
      const batches = await this.buffer.closeIdle(now);
      const purged = await this.buffer.purge(now);
      return json({ ok: true, batches, purged });
    }
    return json({ ok: false, error: 'not_found' }, 404);
  }
}

/** Trip buffers behind a Durable Object namespace binding. */
export function durableTripBuffers(namespace, { shards = TRIP_SHARDS } = {}) {
  const stub = (n) => namespace.get(namespace.idFromName(`trip-shard-${n}`));
  const call = async (n, path, body) => {
    const res = await stub(n).fetch(`https://trip-buffer${path}`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    });
    if (!res.ok) throw new Error(`Trip buffer ${path} failed: ${res.status}`);
    return res.json();
  };
  return {
    shards,
    async add(trip, points, { end = false } = {}) {
      const { kept, dropped } = await call(await shardOf(trip, shards), '/add', { trip, points, end });
      return { kept, dropped };
    },
    async closeAll(now) {
      const results = await Promise.all(Array.from({ length: shards }, (_, n) => call(n, '/close', { now })));
      return { batches: results.flatMap((r) => r.batches), purged: results.reduce((s, r) => s + r.purged, 0) };
    },
  };
}

/** The same interface in one process, for tests and the local dev server. */
export function localTripBuffers({ shards = TRIP_SHARDS, now = Date.now, options = {} } = {}) {
  const buffers = Array.from({ length: shards }, () => new TripBuffer({ now, ...options }));
  return {
    shards,
    buffers,
    async add(trip, points, { end = false } = {}) {
      return buffers[await shardOf(trip, shards)].add(trip, points, { end });
    },
    async closeAll(at = now()) {
      const batches = [];
      let purged = 0;
      for (const b of buffers) {
        batches.push(...(await b.closeIdle(at)));
        purged += await b.purge(at);
      }
      return { batches, purged };
    },
  };
}
