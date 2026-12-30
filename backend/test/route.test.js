import test from 'node:test';
import assert from 'node:assert/strict';
import { decodePolyline6, encodePolyline6, reportsAlongRoute, routeCells } from '../src/alerts/route.js';
import { encode } from '../src/lib/geohash.js';
import { bearingDeg, haversineM } from '../src/lib/geo.js';

const PORT_LOUIS = { lat: -20.1609, lng: 57.5012 };
const CUREPIPE = { lat: -20.3163, lng: 57.5259 };
const MAHEBOURG = { lat: -20.4081, lng: 57.7 };
const PORT_MATHURIN = { lat: -19.6833, lng: 63.4167 };

// Rough line of the M1 from Port Louis to Curepipe.
const M1 = [PORT_LOUIS, { lat: -20.19, lng: 57.492 }, { lat: -20.234, lng: 57.498 }, { lat: -20.287, lng: 57.505 }, CUREPIPE];

/** Inserts points every `stepM` metres, like a routing engine's shape. */
function densify(waypoints, stepM = 20) {
  const out = [waypoints[0]];
  for (let i = 1; i < waypoints.length; i++) {
    const a = waypoints[i - 1];
    const b = waypoints[i];
    const n = Math.max(1, Math.ceil(haversineM(a, b) / stepM));
    for (let k = 1; k <= n; k++) out.push({ lat: a.lat + ((b.lat - a.lat) * k) / n, lng: a.lng + ((b.lng - a.lng) * k) / n });
  }
  return out;
}

/** Point `m` metres east (negative: west) of p. */
const east = (p, m) => ({ lat: p.lat, lng: p.lng + m / (111_320 * Math.cos((p.lat * Math.PI) / 180)) });
const lerp = (a, b, t) => ({ lat: a.lat + (b.lat - a.lat) * t, lng: a.lng + (b.lng - a.lng) * t });

const report = (id, at, over = {}) => ({
  id,
  type: 'jam',
  subtype: 'heavy',
  lat: at.lat,
  lng: at.lng,
  heading: null,
  createdAt: '2026-12-30T08:01:12+04:00',
  expiresAt: '2026-12-30T08:31:12+04:00',
  confidence: 0.7,
  confirmations: 1,
  text: { en: 'Heavy traffic', fr: 'Circulation dense' },
  ...over,
});

test('polyline: reference example at precision 5', () => {
  const pts = decodePolyline6('_p~iF~ps|U_ulLnnqC_mqNvxq`@', 5);
  assert.deepEqual(pts, [
    { lat: 38.5, lng: -120.2 },
    { lat: 40.7, lng: -120.95 },
    { lat: 43.252, lng: -126.453 },
  ]);
  assert.equal(encodePolyline6(pts, 5), '_p~iF~ps|U_ulLnnqC_mqNvxq`@');
});

test('polyline: precision 6 round trip, including values past 31 bits', () => {
  const pts = [PORT_LOUIS, CUREPIPE, MAHEBOURG, PORT_MATHURIN, { lat: -89.999999, lng: 179.999999 }, { lat: 0, lng: -179.999999 }];
  const back = decodePolyline6(encodePolyline6(pts));
  assert.equal(back.length, pts.length);
  back.forEach((p, i) => {
    assert.ok(Math.abs(p.lat - pts[i].lat) < 1e-9);
    assert.ok(Math.abs(p.lng - pts[i].lng) < 1e-9);
  });
  assert.deepEqual(decodePolyline6(''), []);
  assert.throws(() => decodePolyline6('_p~iF~ps|'));
  assert.throws(() => decodePolyline6(' '));
});

test('reports on the route are kept and ordered by distance along it', () => {
  const route = densify(M1);
  const reports = [
    report('far', east(lerp(M1[1], M1[2], 0.5), 400)),
    report('near-curepipe', lerp(M1[3], M1[4], 0.5)),
    report('pailles', east(M1[1], 30)),
    report('start', east(PORT_LOUIS, -20)),
  ];
  const got = reportsAlongRoute(route, reports);
  assert.deepEqual(got.map((r) => r.id), ['start', 'pailles', 'near-curepipe']);
  assert.ok(got[0].distanceAlongM < 40);
  assert.ok(Math.abs(got[1].distanceAlongM - haversineM(PORT_LOUIS, M1[1])) < 50);
  const total = M1.slice(1).reduce((s, p, i) => s + haversineM(M1[i], p), 0);
  assert.ok(got[2].distanceAlongM > total * 0.8 && got[2].distanceAlongM < total);
  // Original fields are kept and the input is not changed.
  assert.equal(got[1].text.fr, 'Circulation dense');
  assert.equal(reports[2].distanceAlongM, undefined);
});

test('buffer is respected', () => {
  const route = densify(M1);
  const r = report('side-road', east(lerp(M1[2], M1[3], 0.3), 100));
  assert.equal(reportsAlongRoute(route, [r]).length, 0);
  assert.equal(reportsAlongRoute(route, [r], { bufferM: 120 }).length, 1);
});

test('a jam on the other carriageway is left out, a flood is not', () => {
  const route = densify(M1);
  const spot = lerp(M1[2], M1[3], 0.5);
  const southbound = bearingDeg(M1[2], M1[3]);
  const northbound = (southbound + 180) % 360;
  const reports = [
    report('same-way', east(spot, 12), { heading: southbound + 20 }),
    report('other-way', east(spot, -12), { heading: northbound }),
    report('flood-other-way', east(spot, -12), { type: 'flood', subtype: 'impassable', heading: northbound }),
    report('light', east(spot, 5), { type: 'traffic_light', subtype: 'not_working', heading: northbound }),
    report('no-heading', east(spot, 5), { heading: null }),
    report('wide-angle', east(spot, 5), { heading: southbound + 70 }),
  ];
  const ids = reportsAlongRoute(route, reports).map((r) => r.id).sort();
  assert.deepEqual(ids, ['flood-other-way', 'light', 'no-heading', 'same-way']);
});

test('removed and expired reports are dropped', () => {
  const route = densify(M1);
  const spot = lerp(M1[1], M1[2], 0.5);
  const reports = [
    report('ok', spot),
    report('removed', spot, { status: 'removed' }),
    report('expired', spot, { expiresAt: '2026-12-30T08:00:00+04:00' }),
  ];
  assert.deepEqual(reportsAlongRoute(route, reports, { now: '2026-12-30T08:15:00+04:00' }).map((r) => r.id), ['ok']);
});

test('out and back on the same road: the first pass is used', () => {
  const route = densify([PORT_LOUIS, M1[1], PORT_LOUIS]);
  const r = report('flood', lerp(PORT_LOUIS, M1[1], 0.25), { type: 'flood' });
  const [got] = reportsAlongRoute(route, [r]);
  const leg = haversineM(PORT_LOUIS, M1[1]);
  assert.ok(Math.abs(got.distanceAlongM - leg * 0.25) < 30, `${got.distanceAlongM}`);
});

test('degenerate input', () => {
  assert.deepEqual(reportsAlongRoute([], [report('a', PORT_LOUIS)]), []);
  assert.deepEqual(reportsAlongRoute([PORT_LOUIS], [report('a', PORT_LOUIS)]), []);
  assert.deepEqual(reportsAlongRoute([PORT_LOUIS, PORT_LOUIS], [report('a', PORT_LOUIS)]), []);
  assert.deepEqual(reportsAlongRoute(densify(M1), []), []);
});

test('fast enough for a 60 km route and 2,000 reports', () => {
  // Port Louis → Curepipe → Mahébourg → back towards Port Louis, about 60 km.
  const route = densify([...M1, MAHEBOURG, { lat: -20.25, lng: 57.6 }, { lat: -20.2, lng: 57.55 }], 15);
  const length = route.slice(1).reduce((s, p, i) => s + haversineM(route[i], p), 0);
  assert.ok(length > 55_000 && length < 70_000, `${Math.round(length)} m`);
  let seed = 7;
  const rand = () => ((seed = (seed * 16807) % 2147483647) / 2147483647);
  const reports = [];
  for (let i = 0; i < 1900; i++) {
    reports.push(report(`r${i}`, { lat: -20.5 + rand() * 0.5, lng: 57.3 + rand() * 0.5 }, { heading: rand() < 0.5 ? null : rand() * 360 }));
  }
  for (let i = 0; i < 100; i++) reports.push(report(`on${i}`, route[Math.floor(rand() * route.length)], { type: 'hazard' }));
  const t0 = performance.now();
  const got = reportsAlongRoute(route, reports);
  const ms = performance.now() - t0;
  assert.ok(got.length >= 100);
  for (let i = 1; i < got.length; i++) assert.ok(got[i].distanceAlongM >= got[i - 1].distanceAlongM);
  assert.ok(ms < 250, `${ms.toFixed(1)} ms`);
});

test('route cells: in route order, start and end included', () => {
  const route = densify(M1);
  // About 19 km of the M1 already crosses a little over 30 cells.
  assert.equal(routeCells(route).length, 30);
  const cells = routeCells(route, { max: 100 });
  assert.ok(cells.length > 30 && cells.length < 40, `${cells.length}`);
  assert.equal(cells[0], encode(PORT_LOUIS.lat, PORT_LOUIS.lng, 6));
  assert.equal(cells.at(-1), encode(CUREPIPE.lat, CUREPIPE.lng, 6));
  assert.equal(new Set(cells).size, cells.length);
  // Every densified point's cell is in the list (no gaps on this route).
  for (const p of route) assert.ok(cells.includes(encode(p.lat, p.lng, 6)));
});

test('route cells: long routes are sampled evenly down to the limit', () => {
  const route = [PORT_LOUIS, CUREPIPE, MAHEBOURG, { lat: -20.25, lng: 57.78 }, { lat: -20.01, lng: 57.58 }];
  const all = routeCells(route, { max: 1000 });
  assert.ok(all.length > 30, `${all.length}`);
  const capped = routeCells(route);
  assert.equal(capped.length, 30);
  assert.equal(capped[0], all[0]);
  assert.equal(capped.at(-1), all.at(-1));
  for (const c of capped) assert.ok(all.includes(c));
  // Order is kept.
  const idx = capped.map((c) => all.indexOf(c));
  for (let i = 1; i < idx.length; i++) assert.ok(idx[i] > idx[i - 1]);
});

test('route cells: startM skips what has been driven', () => {
  const route = densify(M1);
  const ahead = routeCells(route, { startM: 15_000 });
  assert.ok(!ahead.includes(encode(PORT_LOUIS.lat, PORT_LOUIS.lng, 6)));
  assert.equal(ahead.at(-1), encode(CUREPIPE.lat, CUREPIPE.lng, 6));
  assert.deepEqual(routeCells(route, { startM: 1e9 }), []);
  assert.deepEqual(routeCells([PORT_MATHURIN]), [encode(PORT_MATHURIN.lat, PORT_MATHURIN.lng, 6)]);
});
