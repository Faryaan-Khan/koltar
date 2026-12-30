// Per-road speeds posted back by the routing job after map matching, used to
// corroborate jam reports. See docs/privacy.md (k-anonymity, retention).
import { areaOf, haversineM, headingDiff, isValidPoint } from '../lib/geo.js';
import { toMs } from '../lib/time.js';

export const SPEED_LIMITS = Object.freeze({
  minDistinctTrips: 3, // k-anonymity: fewer trips and the speed is refused
  maxKph: 180,
  maxSpeeds: 5000, // per request
  freshMs: 10 * 60_000, // older speeds are not used for live decisions
  retentionMs: 90 * 24 * 3_600_000,
});

const DIRS = new Set(['fwd', 'bwd']);
const isNum = (v) => typeof v === 'number' && Number.isFinite(v);
const isCount = (v) => Number.isSafeInteger(v) && v >= 0;

function cleanAt(at) {
  if (at == null) return { ok: true, value: null };
  if (typeof at !== 'object' || !isValidPoint(at) || areaOf(at) == null) return { ok: false };
  if (!isNum(at.bearing) || at.bearing < 0 || at.bearing >= 360) return { ok: false };
  return {
    ok: true,
    value: { lat: Number(at.lat.toFixed(5)), lng: Number(at.lng.toFixed(5)), bearing: Math.round(at.bearing) % 360 },
  };
}

/**
 * Checks a POST /v1/internal/segment-speeds body:
 *   { at, speeds: [{ wayId, dir, kph, freeFlowKph, samples, distinctTrips, at?: { lat, lng, bearing } }] }
 * `at` on the body is the time the speeds were measured; `at` on a speed is a
 * representative point on that way and direction. Speeds that fail a check
 * are skipped and counted; those from fewer than 3 distinct trips are
 * counted as `k_anonymity`. Only known fields are copied.
 *
 * @returns {{ ok: true, value: { at: number, speeds: object[] }, skipped: { invalid: number, k_anonymity: number } }
 *   | { ok: false, error: 'invalid_speeds' | 'too_many_speeds' | 'invalid_at' }}
 */
export function validateSegmentSpeeds(body) {
  if (body == null || typeof body !== 'object' || !Array.isArray(body.speeds)) {
    return { ok: false, error: 'invalid_speeds' };
  }
  if (body.speeds.length > SPEED_LIMITS.maxSpeeds) return { ok: false, error: 'too_many_speeds' };
  const at = toMs(body.at);
  if (!at) return { ok: false, error: 'invalid_at' };

  const speeds = [];
  const skipped = { invalid: 0, k_anonymity: 0 };
  for (const s of body.speeds) {
    if (s == null || typeof s !== 'object') { skipped.invalid++; continue; }
    const point = cleanAt(s.at);
    const valid =
      Number.isSafeInteger(s.wayId) && s.wayId > 0 &&
      DIRS.has(s.dir) &&
      isNum(s.kph) && s.kph >= 0 && s.kph <= SPEED_LIMITS.maxKph &&
      isNum(s.freeFlowKph) && s.freeFlowKph > 0 && s.freeFlowKph <= SPEED_LIMITS.maxKph &&
      isCount(s.samples) && isCount(s.distinctTrips) && s.samples >= s.distinctTrips &&
      point.ok;
    if (!valid) { skipped.invalid++; continue; }
    if (s.distinctTrips < SPEED_LIMITS.minDistinctTrips) { skipped.k_anonymity++; continue; }
    const out = {
      wayId: s.wayId,
      dir: s.dir,
      kph: Math.round(s.kph * 2) / 2,
      freeFlowKph: Math.round(s.freeFlowKph * 2) / 2,
      samples: s.samples,
      distinctTrips: s.distinctTrips,
    };
    if (point.value) out.at = point.value;
    speeds.push(out);
  }
  return { ok: true, value: { at, speeds }, skipped };
}

/**
 * Latest speed per way and direction. In memory; the 90-day aggregate table
 * lives in the store. Lookups by position scan every entry, which is fine for
 * the island's road network at current volumes; a geohash index is the next
 * step if it is not.
 */
export class SpeedIndex {
  #byWay = new Map();

  /**
   * @param {object[]} speeds validated speeds
   * @param {number} at measurement time in ms
   * @returns {number} speeds stored (older or under-k entries are ignored)
   */
  put(speeds, at) {
    let n = 0;
    for (const s of speeds) {
      if (!(s.distinctTrips >= SPEED_LIMITS.minDistinctTrips)) continue;
      const key = `${s.wayId}:${s.dir}`;
      const cur = this.#byWay.get(key);
      if (cur && cur.updatedAt > at) continue;
      this.#byWay.set(key, {
        wayId: s.wayId,
        dir: s.dir,
        kph: s.kph,
        freeFlowKph: s.freeFlowKph,
        samples: s.samples,
        distinctTrips: s.distinctTrips,
        at: s.at ?? null,
        updatedAt: at,
      });
      n++;
    }
    return n;
  }

  #fresh(e, now) {
    return e != null && now - e.updatedAt <= SPEED_LIMITS.freshMs && e.updatedAt <= now + 60_000;
  }

  /** Latest speed for a way and direction if measured in the last 10 minutes, else null. */
  get(wayId, dir, now = Date.now()) {
    const e = this.#byWay.get(`${wayId}:${dir}`);
    return this.#fresh(e, now) ? { ...e } : null;
  }

  /** kph / freeFlowKph for a fresh speed, else null. */
  ratio(wayId, dir, now = Date.now()) {
    const e = this.get(wayId, dir, now);
    return e ? e.kph / e.freeFlowKph : null;
  }

  /**
   * Nearest fresh speed whose representative point is within `radiusM` and
   * whose bearing is within `maxHeadingDiff` of `heading`, so the opposite
   * carriageway is ignored. With no heading, direction is not checked.
   * @returns {{ kph: number, freeFlowKph: number, ratio: number, distanceM: number } | null}
   */
  nearestSlowdown({ lat, lng, heading }, now = Date.now(), { radiusM = 150, maxHeadingDiff = 45 } = {}) {
    const here = { lat, lng };
    if (!isValidPoint(here)) return null;
    let best = null;
    for (const e of this.#byWay.values()) {
      if (!e.at || !this.#fresh(e, now)) continue;
      if (isNum(heading) && headingDiff(heading, e.at.bearing) > maxHeadingDiff) continue;
      const d = haversineM(here, e.at);
      if (d > radiusM || (best && d >= best.distanceM)) continue;
      best = { kph: e.kph, freeFlowKph: e.freeFlowKph, ratio: e.kph / e.freeFlowKph, distanceM: Math.round(d) };
    }
    return best;
  }

  /** Drops entries older than the retention window. Returns the count removed. */
  purge(now = Date.now(), maxAgeMs = SPEED_LIMITS.retentionMs) {
    let n = 0;
    for (const [k, e] of this.#byWay) {
      if (now - e.updatedAt > maxAgeMs) {
        this.#byWay.delete(k);
        n++;
      }
    }
    return n;
  }

  get size() {
    return this.#byWay.size;
  }
}
