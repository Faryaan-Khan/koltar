// Probe intake: shape checks, per-point drop rules and trip trimming.
// See docs/privacy.md for why each rule exists.
import { areaOf, haversineM, isValidPoint } from '../lib/geo.js';

export const PROBE_LIMITS = Object.freeze({
  maxPoints: 120, // per request
  maxAccuracyM: 30,
  maxAgeMs: 10 * 60_000, // older points are dropped
  maxFutureMs: 30_000, // clock skew allowed ahead of the server
  maxSpeedKph: 180,
  maxJumpKph: 250, // implied speed between consecutive points
  minSpacingS: 1,
});

// The app sends a random id (UUID or similar). Anything else is refused so a
// stable identifier such as an account id or device id is less likely to slip in.
const TRIP_RE = /^[A-Za-z0-9_-]{16,64}$/;

const isNum = (v) => typeof v === 'number' && Number.isFinite(v);
const optNum = (v) => v == null || isNum(v);

/**
 * Checks the shape of a POST /v1/probes body. Per-point quality rules are in
 * cleanPoints. Only the known fields are copied, so anything extra the client
 * sends (an account id, a device id) never reaches storage.
 *
 * @param {unknown} body
 * @param {number} [_now] accepted for symmetry with cleanPoints; unused
 * @returns {{ ok: true, value: { trip: string, points: object[], end: boolean } }
 *   | { ok: false, error: 'invalid_trip' | 'too_many_points' | 'invalid_points' }}
 */
export function validateProbeBody(body, _now) {
  if (body == null || typeof body !== 'object') return { ok: false, error: 'invalid_points' };
  if (typeof body.trip !== 'string' || !TRIP_RE.test(body.trip)) return { ok: false, error: 'invalid_trip' };
  const { points } = body;
  if (!Array.isArray(points) || points.length === 0) return { ok: false, error: 'invalid_points' };
  if (points.length > PROBE_LIMITS.maxPoints) return { ok: false, error: 'too_many_points' };

  const clean = [];
  for (const p of points) {
    if (p == null || typeof p !== 'object') return { ok: false, error: 'invalid_points' };
    if (!isNum(p.lat) || !isNum(p.lng) || !isNum(p.t)) return { ok: false, error: 'invalid_points' };
    if (!optNum(p.speedKph) || !optNum(p.heading) || !optNum(p.accuracyM)) {
      return { ok: false, error: 'invalid_points' };
    }
    clean.push({
      lat: p.lat,
      lng: p.lng,
      t: p.t,
      speedKph: p.speedKph ?? null,
      heading: p.heading ?? null,
      accuracyM: p.accuracyM ?? null,
    });
  }
  return { ok: true, value: { trip: body.trip, points: clean, end: body.end === true } };
}

/**
 * Applies the drop rules in order and keeps the rest. Sequence rules
 * (duplicate, out of order, spacing, jump) compare with the last kept point,
 * or with `prev` (the last point already held for the same trip).
 *
 * Reasons: accuracy, area, stale, future, speed, duplicate, out_of_order,
 * spacing, jump.
 *
 * @param {object[]} points validated points ({ lat, lng, t (unix s), speedKph, heading, accuracyM })
 * @param {number} now server time in ms
 * @param {{ prev?: object }} [opts]
 * @returns {{ kept: object[], dropped: Record<string, number> }}
 */
export function cleanPoints(points, now, { prev } = {}) {
  const L = PROBE_LIMITS;
  const kept = [];
  const dropped = {};
  const drop = (reason) => {
    dropped[reason] = (dropped[reason] ?? 0) + 1;
  };
  let last = prev ?? null;

  for (const p of points) {
    if (!isNum(p.accuracyM) || p.accuracyM < 0 || p.accuracyM > L.maxAccuracyM) { drop('accuracy'); continue; }
    if (!isValidPoint(p) || areaOf(p) == null) { drop('area'); continue; }
    const tMs = p.t * 1000;
    if (tMs < now - L.maxAgeMs) { drop('stale'); continue; }
    if (tMs > now + L.maxFutureMs) { drop('future'); continue; }
    if (!isNum(p.speedKph) || p.speedKph < 0 || p.speedKph > L.maxSpeedKph) { drop('speed'); continue; }

    if (last) {
      const dt = p.t - last.t;
      if (dt === 0) { drop('duplicate'); continue; }
      if (dt < 0) { drop('out_of_order'); continue; }
      if (dt < L.minSpacingS) { drop('spacing'); continue; }
      const impliedKph = (haversineM(last, p) / dt) * 3.6;
      if (impliedKph > L.maxJumpKph) { drop('jump'); continue; }
    }

    const point = {
      lat: p.lat,
      lng: p.lng,
      t: p.t,
      speedKph: p.speedKph,
      heading: isNum(p.heading) ? ((p.heading % 360) + 360) % 360 : null,
      accuracyM: p.accuracyM,
    };
    kept.push(point);
    last = point;
  }
  return { kept, dropped };
}

/**
 * Removes the first `headM` and the last `tailM` metres travelled. A trip
 * shorter than `minTripM` in total is dropped entirely.
 *
 * @param {object[]} points in time order
 * @returns {object[]} the middle part, or [] when nothing may be kept
 */
export function trimTrip(points, { headM = 300, tailM = 300, minTripM = 1000 } = {}) {
  if (!Array.isArray(points) || points.length < 2) return [];
  const cum = [0];
  for (let i = 1; i < points.length; i++) cum.push(cum[i - 1] + haversineM(points[i - 1], points[i]));
  const total = cum[cum.length - 1];
  if (total < minTripM) return [];
  return points.filter((_, i) => cum[i] > headM && total - cum[i] > tailM);
}

const round = (v, step) => Math.round(v / step) * step;

/**
 * Coarsens a point for hand-out: 5 decimals (~1 m), whole seconds, 0.5 kph,
 * whole degrees and metres.
 */
export function roundPoint(p) {
  return {
    lat: Number(p.lat.toFixed(5)),
    lng: Number(p.lng.toFixed(5)),
    t: Math.round(p.t),
    speedKph: round(p.speedKph, 0.5),
    heading: p.heading == null ? null : Math.round(p.heading) % 360,
    accuracyM: Math.round(p.accuracyM),
  };
}
