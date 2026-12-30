// Holds probe points per trip until the trip closes, then hands out trimmed,
// rounded batches under fresh opaque ids. See docs/privacy.md.
import { areaOf } from '../lib/geo.js';
import { cleanPoints, roundPoint, trimTrip } from './probes.js';

export const TRIP_DEFAULTS = Object.freeze({
  idleMs: 2 * 60_000, // a trip with no new points for this long is closed
  maxOpenMs: 15 * 60_000, // the app rotates ids every 10 min; force-close anything older
  retentionMs: 15 * 60_000, // raw points are deleted this long after close at the latest
  maxTripPoints: 1200, // 20 min at one point a second
});

// One salt per isolate/process. It never leaves memory, so a stored key cannot
// be tied back to the id the app sent, and keys change on every restart.
const PROCESS_SALT = crypto.getRandomValues(new Uint8Array(32));

const OPEN = 'open:';
const CLOSED = 'closed:';
const enc = new TextEncoder();

async function keyFor(salt, clientTrip) {
  const id = enc.encode(clientTrip);
  const buf = new Uint8Array(salt.length + id.length);
  buf.set(salt);
  buf.set(id, salt.length);
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', buf));
  let hex = '';
  for (const b of digest) hex += b.toString(16).padStart(2, '0');
  return OPEN + hex;
}

function shuffle(arr) {
  for (let i = arr.length - 1; i > 0; i--) {
    const r = crypto.getRandomValues(new Uint32Array(1))[0] % (i + 1);
    [arr[i], arr[r]] = [arr[r], arr[i]];
  }
  return arr;
}

/**
 * Per-trip holding buffer.
 *
 * Storage is any Map-like object with get/set/delete/entries; the methods may
 * be sync or return promises, so a Durable Object storage adapter fits. Keys:
 *   open:<salted SHA-256 of the app's trip id>   trip still receiving points
 *   closed:<server id>                           closed, waiting for closeIdle
 * Values: { sid, openedAt, lastAt, closedAt, points }. The app's trip id itself
 * is never stored.
 */
export class TripBuffer {
  constructor({
    now = Date.now,
    idleMs = TRIP_DEFAULTS.idleMs,
    maxOpenMs = TRIP_DEFAULTS.maxOpenMs,
    retentionMs = TRIP_DEFAULTS.retentionMs,
    maxTripPoints = TRIP_DEFAULTS.maxTripPoints,
    trim = {},
    map = new Map(),
    salt = PROCESS_SALT,
  } = {}) {
    Object.assign(this, { now, idleMs, maxOpenMs, retentionMs, maxTripPoints, trim, map, salt });
  }

  /**
   * Adds validated points (see validateProbeBody) for the app's trip id.
   * @returns {Promise<{ kept: number, dropped: Record<string, number> }>}
   */
  async add(clientTrip, points, { end = false } = {}) {
    const t = this.now();
    const key = await keyFor(this.salt, clientTrip);
    let entry = await this.map.get(key);

    if (entry && (t - entry.lastAt >= this.idleMs || t - entry.openedAt >= this.maxOpenMs)) {
      await this.#close(key, entry, Math.min(t, entry.lastAt + this.idleMs));
      entry = null;
    }
    const fresh = !entry;
    entry ??= { sid: crypto.randomUUID(), openedAt: t, lastAt: t, closedAt: null, points: [] };

    const { kept, dropped } = cleanPoints(points, t, { prev: entry.points.at(-1) });
    const room = Math.max(0, this.maxTripPoints - entry.points.length);
    if (kept.length > room) {
      dropped.trip_full = kept.length - room;
      kept.length = room;
    }

    if (kept.length) {
      entry.points.push(...kept);
      entry.lastAt = t;
    }
    if (entry.points.length === 0) {
      if (!fresh) await this.map.delete(key);
    } else if (end) {
      await this.#close(key, entry, t);
    } else {
      await this.map.set(key, entry);
    }
    return { kept: kept.length, dropped };
  }

  /**
   * Closes trips that went idle (or stayed open too long) and hands out every
   * closed trip: trimmed, rounded, under a fresh random id, in random order.
   * Trips too short to keep are discarded. Nothing about a handed-out trip
   * stays in the buffer.
   * @returns {Promise<Array<{ id: string, area: string, points: object[] }>>}
   */
  async closeIdle(now = this.now()) {
    const out = [];
    for (const [key, entry] of await this.#entries()) {
      const isOpen = key.startsWith(OPEN);
      if (isOpen && now - entry.lastAt < this.idleMs && now - entry.openedAt < this.maxOpenMs) continue;
      await this.map.delete(key);
      const points = trimTrip(entry.points, this.trim);
      if (points.length) out.push({ id: crypto.randomUUID(), area: areaOf(points[0]), points: points.map(roundPoint) });
    }
    return shuffle(out);
  }

  /**
   * Deletes raw points held past the retention window: closed trips
   * `retentionMs` after closing, open trips `retentionMs` after they would
   * have closed. Normally closeIdle hands trips out first; this is the backstop.
   * @returns {Promise<number>} trips deleted
   */
  async purge(now = this.now()) {
    let n = 0;
    for (const [key, entry] of await this.#entries()) {
      const closedAt = key.startsWith(OPEN)
        ? Math.min(entry.lastAt + this.idleMs, entry.openedAt + this.maxOpenMs)
        : entry.closedAt;
      if (now - closedAt >= this.retentionMs) {
        await this.map.delete(key);
        n++;
      }
    }
    return n;
  }

  async #close(key, entry, at) {
    await this.map.delete(key);
    entry.closedAt = at;
    await this.map.set(CLOSED + entry.sid, entry);
  }

  /** Number of trips held (open or waiting for hand-out). */
  async count() {
    return (await this.#entries()).length;
  }

  async #entries() {
    const all = [];
    for await (const kv of await this.map.entries()) all.push(kv);
    return all;
  }
}
