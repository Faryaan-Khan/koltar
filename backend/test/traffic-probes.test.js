import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import { validateProbeBody, cleanPoints, trimTrip, roundPoint, PROBE_LIMITS } from '../src/traffic/probes.js';
import { haversineM } from '../src/lib/geo.js';
import { NOW, drive, tripId } from './helpers/drive.js';

const nowS = Math.floor(NOW / 1000);
const pt = (over = {}) => ({ lat: -20.2, lng: 57.5, t: nowS, speedKph: 50, heading: 180, accuracyM: 5, ...over });

describe('validateProbeBody', () => {
  test('accepts a well-formed body and keeps only known fields', () => {
    const trip = tripId();
    const r = validateProbeBody(
      { trip, uid: 'account-123', points: [{ ...pt(), deviceId: 'abc' }], end: true },
      NOW,
    );
    assert.equal(r.ok, true);
    assert.equal(r.value.trip, trip);
    assert.equal(r.value.end, true);
    assert.deepEqual(Object.keys(r.value).sort(), ['end', 'points', 'trip']);
    assert.deepEqual(Object.keys(r.value.points[0]).sort(), ['accuracyM', 'heading', 'lat', 'lng', 'speedKph', 't']);
    assert.ok(!JSON.stringify(r.value).includes('account-123'));
    assert.ok(!JSON.stringify(r.value).includes('abc'));
  });

  test('end defaults to false unless exactly true', () => {
    assert.equal(validateProbeBody({ trip: tripId(), points: [pt()], end: 'yes' }, NOW).value.end, false);
  });

  test('rejects missing, short or odd trip ids', () => {
    for (const trip of [undefined, 42, '', 'short', 'has spaces in it here!!', 'x'.repeat(65)]) {
      assert.deepEqual(validateProbeBody({ trip, points: [pt()] }, NOW), { ok: false, error: 'invalid_trip' });
    }
  });

  test('rejects more than 120 points', () => {
    const points = Array.from({ length: PROBE_LIMITS.maxPoints + 1 }, (_, i) => pt({ t: nowS - i }));
    assert.deepEqual(validateProbeBody({ trip: tripId(), points }, NOW), { ok: false, error: 'too_many_points' });
    assert.equal(validateProbeBody({ trip: tripId(), points: points.slice(1) }, NOW).ok, true);
  });

  test('rejects malformed points', () => {
    const bad = [null, [], [null], [{ lat: '-20.2', lng: 57.5, t: nowS }], [pt({ t: undefined })], [pt({ speedKph: 'fast' })], [pt({ accuracyM: {} })]];
    for (const points of bad) {
      assert.deepEqual(validateProbeBody({ trip: tripId(), points }, NOW), { ok: false, error: 'invalid_points' });
    }
    assert.deepEqual(validateProbeBody(null, NOW), { ok: false, error: 'invalid_points' });
  });
});

describe('cleanPoints drop rules', () => {
  const only = (p, prev) => cleanPoints([p], NOW, { prev });

  test('keeps a good point', () => {
    const r = only(pt());
    assert.equal(r.kept.length, 1);
    assert.deepEqual(r.dropped, {});
  });

  test('accuracy worse than 30 m or missing', () => {
    assert.deepEqual(only(pt({ accuracyM: 31 })).dropped, { accuracy: 1 });
    assert.deepEqual(only(pt({ accuracyM: null })).dropped, { accuracy: 1 });
    assert.equal(only(pt({ accuracyM: 30 })).kept.length, 1);
  });

  test('outside Mauritius and Rodrigues', () => {
    assert.deepEqual(only(pt({ lat: -21.11, lng: 55.53 })).dropped, { area: 1 }); // Saint-Denis, Réunion
    assert.deepEqual(only(pt({ lat: 3.14, lng: 101.69 })).dropped, { area: 1 });
    assert.equal(only(pt({ lat: -19.68, lng: 63.42 })).kept.length, 1); // Port Mathurin, Rodrigues
  });

  test('more than 10 minutes old', () => {
    assert.deepEqual(only(pt({ t: nowS - 601 })).dropped, { stale: 1 });
    assert.equal(only(pt({ t: nowS - 600 })).kept.length, 1);
  });

  test('more than 30 s in the future', () => {
    assert.deepEqual(only(pt({ t: nowS + 31 })).dropped, { future: 1 });
    assert.equal(only(pt({ t: nowS + 30 })).kept.length, 1);
  });

  test('speed above 180 kph, negative or missing', () => {
    assert.deepEqual(only(pt({ speedKph: 181 })).dropped, { speed: 1 });
    assert.deepEqual(only(pt({ speedKph: -1 })).dropped, { speed: 1 });
    assert.deepEqual(only(pt({ speedKph: null })).dropped, { speed: 1 });
    assert.equal(only(pt({ speedKph: 180 })).kept.length, 1);
  });

  test('duplicates and out-of-order points', () => {
    const a = pt({ t: nowS - 10 });
    const r = cleanPoints([a, { ...a }, pt({ t: nowS - 20 }), pt({ t: nowS - 5, lat: -20.2001 })], NOW);
    assert.equal(r.kept.length, 2);
    assert.deepEqual(r.dropped, { duplicate: 1, out_of_order: 1 });
  });

  test('points closer than 1 s apart', () => {
    const r = cleanPoints([pt({ t: nowS - 2 }), pt({ t: nowS - 1.5, lat: -20.2001 }), pt({ t: nowS - 1, lat: -20.2002 })], NOW);
    assert.equal(r.kept.length, 2);
    assert.deepEqual(r.dropped, { spacing: 1 });
  });

  test('implausible jumps (over 250 kph implied)', () => {
    // Port Louis to Mahébourg (about 37 km) in 60 s.
    const a = pt({ lat: -20.165, lng: 57.5, t: nowS - 60 });
    const b = pt({ lat: -20.408, lng: 57.7, t: nowS });
    assert.deepEqual(cleanPoints([a, b], NOW).dropped, { jump: 1 });
    // 100 m in 2 s is 180 kph: allowed.
    const c = pt({ lat: -20.165 - 0.0009, lng: 57.5, t: nowS - 58 });
    assert.equal(cleanPoints([a, c], NOW).kept.length, 2);
  });

  test('sequence rules also apply against the previous held point', () => {
    const prev = pt({ t: nowS - 5 });
    assert.deepEqual(only(pt({ t: nowS - 5 }), prev).dropped, { duplicate: 1 });
    assert.deepEqual(only(pt({ t: nowS - 6 }), prev).dropped, { out_of_order: 1 });
  });

  test('counts several reasons in one batch', () => {
    const r = cleanPoints(
      [pt({ t: nowS - 3 }), pt({ accuracyM: 50 }), pt({ lat: 0, lng: 0 }), pt({ t: nowS - 2, lat: -20.2001 })],
      NOW,
    );
    assert.equal(r.kept.length, 2);
    assert.deepEqual(r.dropped, { accuracy: 1, area: 1 });
  });

  test('normalises heading to 0..360', () => {
    assert.equal(only(pt({ heading: -90 })).kept[0].heading, 270);
    assert.equal(only(pt({ heading: null })).kept[0].heading, null);
  });

  test('a full M1 drive passes untouched', () => {
    const d = drive();
    const r = cleanPoints(d, NOW);
    assert.equal(r.kept.length, d.length);
  });
});

describe('trimTrip', () => {
  const pathLen = (pts) => pts.slice(1).reduce((s, p, i) => s + haversineM(pts[i], p), 0);

  test('removes the first and last 300 m', () => {
    const d = drive(); // ~7.8 km, ~83 m between points
    const out = trimTrip(d);
    assert.ok(out.length > 0 && out.length < d.length);
    const fromStart = haversineM(d[0], out[0]);
    const fromEnd = haversineM(out.at(-1), d.at(-1));
    assert.ok(fromStart > 300 && fromStart < 300 + 90, `start cut ${fromStart}`);
    assert.ok(fromEnd > 300 && fromEnd < 300 + 90, `end cut ${fromEnd}`);
    assert.ok(Math.abs(pathLen(d) - pathLen(out) - fromStart - fromEnd) < 1);
  });

  test('drops a trip shorter than 1 km entirely', () => {
    const short = drive({ to: { lat: -20.173, lng: 57.5 }, n: 20 }); // ~890 m
    assert.ok(pathLen(short) < 1000);
    assert.deepEqual(trimTrip(short), []);
    assert.deepEqual(trimTrip([]), []);
    assert.deepEqual(trimTrip([pt()]), []);
  });

  test('honours custom distances', () => {
    const d = drive();
    assert.ok(trimTrip(d, { headM: 1000, tailM: 1000 }).length < trimTrip(d).length);
    assert.deepEqual(trimTrip(d, { minTripM: 10_000 }), []);
  });
});

describe('roundPoint', () => {
  test('rounds coordinates, time, speed and heading', () => {
    const r = roundPoint({ lat: -20.1650049, lng: 57.4999951, t: 1798600000.6, speedKph: 42.74, heading: 359.7, accuracyM: 6.4 });
    assert.deepEqual(r, { lat: -20.165, lng: 57.5, t: 1798600001, speedKph: 42.5, heading: 0, accuracyM: 6 });
    assert.equal(roundPoint({ ...r, speedKph: 42.76 }).speedKph, 43);
  });
});
