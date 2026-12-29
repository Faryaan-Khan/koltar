import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import { validateSegmentSpeeds, SpeedIndex, SPEED_LIMITS } from '../src/traffic/speeds.js';
import { NOW } from './helpers/drive.js';

const MIN = 60_000;
const DAY = 24 * 60 * MIN;

// M1 near Réduit: the two carriageways are a few tens of metres apart.
const SOUTHBOUND = { wayId: 4_100_001, dir: 'fwd', kph: 12, freeFlowKph: 80, samples: 9, distinctTrips: 4, at: { lat: -20.22, lng: 57.496, bearing: 184 } };
const NORTHBOUND = { wayId: 4_100_002, dir: 'fwd', kph: 72, freeFlowKph: 80, samples: 6, distinctTrips: 3, at: { lat: -20.22, lng: 57.4963, bearing: 4 } };

const body = (speeds, at = new Date(NOW).toISOString()) => ({ at, speeds });

describe('validateSegmentSpeeds', () => {
  test('accepts valid speeds and copies only known fields', () => {
    const r = validateSegmentSpeeds(body([{ ...SOUTHBOUND, trip: 'abc-opaque', extra: 1 }]));
    assert.equal(r.ok, true);
    assert.equal(r.value.at, NOW);
    assert.deepEqual(r.skipped, { invalid: 0, k_anonymity: 0 });
    assert.deepEqual(Object.keys(r.value.speeds[0]).sort(), ['at', 'dir', 'distinctTrips', 'freeFlowKph', 'kph', 'samples', 'wayId']);
  });

  test('refuses speeds built from fewer than 3 distinct trips', () => {
    const r = validateSegmentSpeeds(body([
      { ...SOUTHBOUND, distinctTrips: 2 },
      { ...SOUTHBOUND, distinctTrips: 1, samples: 40 },
      { ...SOUTHBOUND, distinctTrips: 0, samples: 0 },
      NORTHBOUND,
    ]));
    assert.equal(r.value.speeds.length, 1);
    assert.deepEqual(r.skipped, { invalid: 0, k_anonymity: 3 });
  });

  test('skips malformed speeds', () => {
    const bad = [
      null,
      { ...SOUTHBOUND, wayId: 0 },
      { ...SOUTHBOUND, wayId: 1.5 },
      { ...SOUTHBOUND, dir: 'up' },
      { ...SOUTHBOUND, kph: 181 },
      { ...SOUTHBOUND, kph: -1 },
      { ...SOUTHBOUND, freeFlowKph: 0 },
      { ...SOUTHBOUND, samples: 2 }, // fewer samples than trips
      { ...SOUTHBOUND, distinctTrips: undefined },
      { ...SOUTHBOUND, at: { lat: -21.11, lng: 55.53, bearing: 10 } }, // Réunion
      { ...SOUTHBOUND, at: { lat: -20.22, lng: 57.496, bearing: 360 } },
    ];
    const r = validateSegmentSpeeds(body(bad));
    assert.equal(r.value.speeds.length, 0);
    assert.equal(r.skipped.invalid, bad.length);
  });

  test('rejects bad bodies', () => {
    assert.deepEqual(validateSegmentSpeeds(null), { ok: false, error: 'invalid_speeds' });
    assert.deepEqual(validateSegmentSpeeds({ at: NOW }), { ok: false, error: 'invalid_speeds' });
    assert.deepEqual(validateSegmentSpeeds({ speeds: [] }), { ok: false, error: 'invalid_at' });
    const many = Array.from({ length: SPEED_LIMITS.maxSpeeds + 1 }, () => SOUTHBOUND);
    assert.deepEqual(validateSegmentSpeeds(body(many)), { ok: false, error: 'too_many_speeds' });
  });

  test('the representative point is optional', () => {
    const { at, ...noPoint } = SOUTHBOUND;
    const r = validateSegmentSpeeds(body([noPoint]));
    assert.equal(r.value.speeds.length, 1);
    assert.equal('at' in r.value.speeds[0], false);
  });
});

describe('SpeedIndex', () => {
  const loaded = () => {
    const idx = new SpeedIndex();
    idx.put(validateSegmentSpeeds(body([SOUTHBOUND, NORTHBOUND])).value.speeds, NOW);
    return idx;
  };

  test('get returns the latest speed for 10 minutes', () => {
    const idx = loaded();
    assert.equal(idx.get(SOUTHBOUND.wayId, 'fwd', NOW + 10 * MIN).kph, 12);
    assert.equal(idx.get(SOUTHBOUND.wayId, 'fwd', NOW + 10 * MIN + 1), null);
    assert.equal(idx.get(SOUTHBOUND.wayId, 'bwd', NOW), null);
  });

  test('ratio is kph over free-flow speed', () => {
    const idx = loaded();
    assert.equal(idx.ratio(SOUTHBOUND.wayId, 'fwd', NOW), 12 / 80);
    assert.equal(idx.ratio(999, 'fwd', NOW), null);
  });

  test('an older update does not replace a newer one', () => {
    const idx = loaded();
    idx.put([{ ...SOUTHBOUND, kph: 60 }], NOW - MIN);
    assert.equal(idx.get(SOUTHBOUND.wayId, 'fwd', NOW).kph, 12);
    idx.put([{ ...SOUTHBOUND, kph: 30 }], NOW + MIN);
    assert.equal(idx.get(SOUTHBOUND.wayId, 'fwd', NOW + MIN).kph, 30);
  });

  test('put also refuses under-k speeds', () => {
    const idx = new SpeedIndex();
    assert.equal(idx.put([{ ...SOUTHBOUND, distinctTrips: 2 }], NOW), 0);
    assert.equal(idx.size, 0);
  });

  test('nearestSlowdown matches the carriageway in the report direction', () => {
    const idx = loaded();
    const report = { lat: -20.2205, lng: 57.4961 };
    const south = idx.nearestSlowdown({ ...report, heading: 182 }, NOW);
    assert.equal(south.kph, 12);
    assert.equal(south.ratio, 12 / 80);
    const north = idx.nearestSlowdown({ ...report, heading: 2 }, NOW);
    assert.equal(north.kph, 72);
    assert.equal(idx.nearestSlowdown({ ...report, heading: 90 }, NOW), null);
  });

  test('nearestSlowdown ignores the opposite carriageway even when it is closer', () => {
    const idx = loaded();
    // Standing on the northbound line, heading south.
    const r = idx.nearestSlowdown({ lat: -20.22, lng: 57.4963, heading: 185 }, NOW);
    assert.equal(r.kph, 12);
  });

  test('nearestSlowdown respects radius and freshness', () => {
    const idx = loaded();
    const far = { lat: -20.235, lng: 57.495, heading: 184 }; // about 1.7 km south
    assert.equal(idx.nearestSlowdown(far, NOW), null);
    assert.ok(idx.nearestSlowdown(far, NOW, { radiusM: 2000 }));
    assert.equal(idx.nearestSlowdown({ lat: -20.2201, lng: 57.496, heading: 184 }, NOW + 11 * MIN), null);
  });

  test('purge keeps aggregated speeds 90 days', () => {
    const idx = loaded();
    assert.equal(idx.purge(NOW + 90 * DAY), 0);
    assert.equal(idx.purge(NOW + 90 * DAY + 1), 2);
    assert.equal(idx.size, 0);
  });

  test('stored entries carry no trip ids', () => {
    const idx = new SpeedIndex();
    const v = validateSegmentSpeeds(body([{ ...SOUTHBOUND, trip: 'opaque-1', trips: ['a', 'b', 'c'] }]));
    idx.put(v.value.speeds, NOW);
    const e = idx.get(SOUTHBOUND.wayId, 'fwd', NOW);
    assert.ok(!JSON.stringify(e).includes('opaque-1'));
    assert.equal('trips' in e, false);
  });
});
