import { test } from 'node:test';
import assert from 'node:assert/strict';
import { closurePolygons, boxAround, boxesTouch, mergeBoxes, MAX_FEATURES, BOX_HALF_WIDTH_M } from '../src/reports/closures.js';
import { haversineM } from '../src/lib/geo.js';
import { NOW, PHOENIX, PORT_LOUIS, offset } from './helpers.js';

const M = 60_000;
const H = 3600_000;
// Royal Road, Curepipe, by the town hall.
const CUREPIPE = { lat: -20.316, lng: 57.525 };

let n = 0;
function report(over = {}) {
  n += 1;
  return {
    id: `r_${n}`,
    uid: `u_${n}`,
    type: 'closure',
    subtype: 'closed',
    lat: CUREPIPE.lat,
    lng: CUREPIPE.lng,
    heading: 0,
    createdAt: NOW - 10 * M,
    expiresAt: NOW + 3 * H,
    until: null,
    status: 'published',
    confidence: 0.7,
    confirmations: 2,
    establishedConfirmations: 2,
    routable: true,
    ...over,
  };
}
const at = (p, northM, eastM = 0) => ({ ...offset(p, northM, eastM) });
const decimals = (x) => (String(x).split('.')[1] ?? '').length;

test('two closures 30 m apart on Royal Road Curepipe become one polygon', () => {
  const a = report({ id: 'r_a' });
  const b = report({ id: 'r_b', ...at(CUREPIPE, 30), confidence: 0.8 });
  const fc = closurePolygons([a, b], [], NOW);
  assert.equal(fc.type, 'FeatureCollection');
  assert.equal(fc.features.length, 1);
  const f = fc.features[0];
  assert.equal(f.type, 'Feature');
  assert.equal(f.geometry.type, 'Polygon');
  assert.equal(f.properties.id, 'r_b', 'higher confidence leads');
  assert.equal(f.properties.type, 'closure');
  assert.deepEqual(f.properties.sources, ['r_b', 'r_a']);
  assert.equal(f.properties.until, '2026-12-30T11:00:00+04:00');

  const ring = f.geometry.coordinates[0];
  assert.equal(ring.length, 5);
  assert.deepEqual(ring[0], ring[4], 'closed ring');
  const lngs = ring.map((p) => p[0]);
  const lats = ring.map((p) => p[1]);
  // [lng, lat] order: longitudes around 57.5, latitudes around -20.3.
  assert.ok(lngs.every((x) => x > 57.5 && x < 57.55));
  assert.ok(lats.every((y) => y < -20.3 && y > -20.33));
  for (const v of ring.flat()) assert.ok(decimals(v) <= 6, String(v));
  // Box covers both points with 40 m to spare: about 110 m north–south, 80 m east–west.
  const s = Math.min(...lats);
  const nn = Math.max(...lats);
  const w = Math.min(...lngs);
  const e = Math.max(...lngs);
  const ns = haversineM({ lat: s, lng: w }, { lat: nn, lng: w });
  const ew = haversineM({ lat: s, lng: w }, { lat: s, lng: e });
  assert.ok(ns > 109.5 && ns < 111, `north-south ${ns}`);
  assert.ok(ew > 79.5 && ew < 81, `east-west ${ew}`);
  // Counter-clockwise exterior ring (RFC 7946): positive shoelace area.
  let area = 0;
  for (let i = 0; i < 4; i++) area += ring[i][0] * ring[i + 1][1] - ring[i + 1][0] * ring[i][1];
  assert.ok(area > 0);
});

test('closures 500 m apart stay separate', () => {
  const fc = closurePolygons([report(), report(at(CUREPIPE, 500))], [], NOW);
  assert.equal(fc.features.length, 2);
});

test('only public, routable closures and impassable floods count', () => {
  const ok = report({ id: 'r_ok' });
  const fc = closurePolygons(
    [
      ok,
      report({ ...at(PHOENIX, 0), routable: false }),
      report({ ...at(PHOENIX, 300), routable: undefined }),
      report({ ...at(PORT_LOUIS, 0), type: 'flood', subtype: 'passable' }),
      report({ ...at(PORT_LOUIS, 400), type: 'jam', subtype: 'standstill' }),
      report({ ...at(PORT_LOUIS, 800), status: 'pending' }),
      report({ ...at(PORT_LOUIS, 1200), status: 'removed' }),
      report({ ...at(PORT_LOUIS, 1600), expiresAt: NOW }),
      report({ id: 'r_flood', ...at(PORT_LOUIS, 2000), type: 'flood', subtype: 'impassable' }),
      null,
    ],
    null,
    NOW,
  );
  assert.deepEqual(fc.features.map((f) => f.properties.id).sort(), ['r_flood', 'r_ok']);
});

test('ranking: admin, then closure, then flood; confidence; newest', () => {
  const admin = {
    id: 'a_motorway',
    polygon: { type: 'Polygon', coordinates: [[[57.5, -20.2], [57.51, -20.2], [57.51, -20.19], [57.5, -20.19]]] },
    until: '2027-01-05T18:00:00+04:00',
  };
  const flood = report({ id: 'r_flood', ...at(PORT_LOUIS, 0), type: 'flood', subtype: 'impassable', confidence: 0.99 });
  const oldC = report({ id: 'r_old', ...at(PHOENIX, 0), confidence: 0.7, createdAt: NOW - 60 * M });
  const newC = report({ id: 'r_new', ...at(PHOENIX, 1000), confidence: 0.7, createdAt: NOW - 5 * M });
  const sure = report({ id: 'r_sure', ...at(PHOENIX, 2000), confidence: 0.9 });
  const fc = closurePolygons([flood, oldC, newC, sure], [admin], NOW);
  assert.deepEqual(fc.features.map((f) => f.properties.id), ['a_motorway', 'r_sure', 'r_new', 'r_old', 'r_flood']);
  const a = fc.features[0];
  assert.equal(a.properties.type, 'admin');
  assert.equal(a.properties.until, '2027-01-05T18:00:00+04:00');
  assert.deepEqual(a.properties.sources, ['a_motorway']);
  // The admin ring is closed for them.
  const ring = a.geometry.coordinates[0];
  assert.equal(ring.length, 5);
  assert.deepEqual(ring[0], ring[4]);
});

test('admin closures: open-ended, not yet started, ended, unusable', () => {
  const sq = [[[57.5, -20.2], [57.51, -20.2], [57.51, -20.19], [57.5, -20.19], [57.5, -20.2]]];
  const fc = closurePolygons(
    [],
    [
      { id: 'a_open', polygon: sq, until: null },
      { id: 'a_later', polygon: sq, from: NOW + H, until: null },
      { id: 'a_done', polygon: sq, until: NOW - M },
      { id: 'a_bad', polygon: [[[57.5, -20.2], ['x', -20.2]]] },
      { id: 'a_short', polygon: [[[57.5, -20.2], [57.51, -20.2]]] },
      { polygon: sq },
    ],
    NOW,
  );
  assert.deepEqual(fc.features.map((f) => f.properties.id), ['a_open']);
  assert.equal(fc.features[0].properties.until, null);
});

test('at most 50 features, worst first', () => {
  assert.equal(MAX_FEATURES, 50);
  // 60 closures 1 km apart, alternating confidence, along the west of the island.
  const many = Array.from({ length: 60 }, (_, i) =>
    report({ id: `r_${String(i).padStart(2, '0')}`, ...at(PORT_LOUIS, -1000 * (i % 30), 1000 * Math.floor(i / 30)), confidence: i % 2 ? 0.65 : 0.95 }),
  );
  const fc = closurePolygons(many, [], NOW);
  assert.equal(fc.features.length, 50);
  const conf = new Map(many.map((r) => [r.id, r.confidence]));
  const shown = fc.features.map((f) => conf.get(f.properties.id));
  assert.equal(shown.filter((c) => c === 0.95).length, 30);
  assert.deepEqual(shown.slice(0, 30), Array(30).fill(0.95));
  assert.equal(closurePolygons(many, [], NOW, { maxFeatures: 5 }).features.length, 5);
});

test('merging repeats until no boxes touch', () => {
  // A and B overlap; C touches only the box around both.
  const A = { box: boxAround(CUREPIPE), members: ['A'] };
  const B = { box: boxAround(at(CUREPIPE, 70, 70)), members: ['B'] };
  const C = { box: boxAround(at(CUREPIPE, 100, -50)), members: ['C'] };
  assert.equal(boxesTouch(A.box, C.box), false);
  assert.equal(boxesTouch(B.box, C.box), false);
  const out = mergeBoxes([C, A, B]);
  assert.equal(out.length, 1);
  assert.deepEqual(out[0].members.sort(), ['A', 'B', 'C']);
  assert.equal(BOX_HALF_WIDTH_M, 40);
});

test('merged features end with their last source; sources are listed worst first', () => {
  const a = report({ id: 'r_a', expiresAt: NOW + H, confidence: 0.9 });
  const b = report({ id: 'r_b', ...at(CUREPIPE, 20), expiresAt: NOW + 5 * H, confidence: 0.6 });
  const f = closurePolygons([b, a], [], NOW).features[0];
  assert.equal(f.properties.id, 'r_a');
  assert.deepEqual(f.properties.sources, ['r_a', 'r_b']);
  assert.equal(f.properties.until, '2026-12-30T13:00:00+04:00');
});
