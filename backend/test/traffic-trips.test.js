import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import { TripBuffer } from '../src/traffic/trips.js';
import { validateProbeBody } from '../src/traffic/probes.js';
import { haversineM } from '../src/lib/geo.js';
import { NOW, drive, tripId } from './helpers/drive.js';

const MIN = 60_000;

function setup(opts = {}) {
  const clock = { t: NOW };
  const map = new Map();
  const buf = new TripBuffer({ now: () => clock.t, map, ...opts });
  return { clock, map, buf };
}

const dump = (map) => JSON.stringify([...map.entries()]);
const decimals = (n) => (String(n).split('.')[1] ?? '').length;

describe('TripBuffer', () => {
  test('holds points until end, then hands out one trimmed, rounded batch', async () => {
    const { map, buf } = setup();
    const trip = tripId();
    const d = drive();

    const r1 = await buf.add(trip, d.slice(0, 60));
    assert.deepEqual(r1, { kept: 60, dropped: {} });
    assert.deepEqual(await buf.closeIdle(), [], 'nothing handed out while the trip is open');

    await buf.add(trip, d.slice(60), { end: true });
    const batches = await buf.closeIdle();
    assert.equal(batches.length, 1);
    const [b] = batches;
    assert.equal(b.area, 'mauritius');
    assert.ok(b.points.length > 0 && b.points.length < d.length);
    assert.ok(haversineM(d[0], b.points[0]) > 300);
    assert.ok(haversineM(b.points.at(-1), d.at(-1)) > 300);
    for (const p of b.points) {
      assert.ok(decimals(p.lat) <= 5 && decimals(p.lng) <= 5);
      assert.ok(Number.isInteger(p.t));
      assert.ok(Number.isInteger(p.speedKph * 2));
    }
    assert.equal(map.size, 0, 'nothing per-trip is kept after hand-out');
  });

  test('closes a trip after 2 minutes without new points', async () => {
    const { clock, buf } = setup();
    await buf.add(tripId(), drive());
    clock.t = NOW + 2 * MIN - 1;
    assert.deepEqual(await buf.closeIdle(), []);
    clock.t = NOW + 2 * MIN;
    assert.equal((await buf.closeIdle()).length, 1);
  });

  test('a later batch for an idle trip starts a new trip', async () => {
    const { clock, map, buf } = setup();
    const trip = tripId();
    const d = drive({ endS: Math.floor(NOW / 1000) });
    await buf.add(trip, d.slice(0, 50));
    clock.t = NOW + 3 * MIN;
    const later = drive({ endS: Math.floor(clock.t / 1000) });
    await buf.add(trip, later.slice(50));
    assert.equal([...map.keys()].filter((k) => k.startsWith('closed:')).length, 1);
    assert.equal([...map.keys()].filter((k) => k.startsWith('open:')).length, 1);
  });

  test('drops a trip shorter than 1 km entirely', async () => {
    const { map, buf } = setup();
    await buf.add(tripId(), drive({ to: { lat: -20.173, lng: 57.5 }, n: 20 }), { end: true });
    assert.deepEqual(await buf.closeIdle(), []);
    assert.equal(map.size, 0);
  });

  test('applies sequence rules across requests of the same trip', async () => {
    const { buf } = setup();
    const trip = tripId();
    const d = drive();
    await buf.add(trip, d.slice(0, 10));
    const r = await buf.add(trip, d.slice(5, 15));
    assert.deepEqual(r, { kept: 5, dropped: { out_of_order: 4, duplicate: 1 } });
  });

  test('the app trip id never appears in output or storage', async () => {
    const { clock, map, buf } = setup();
    const trips = [tripId(), tripId(), tripId()];
    const snapshots = [];
    for (const trip of trips) {
      const v = validateProbeBody({ trip, points: drive().slice(0, 60) }, clock.t);
      const res = await buf.add(v.value.trip, v.value.points);
      snapshots.push(JSON.stringify(res), dump(map));
    }
    for (const trip of trips) {
      await buf.add(trip, drive().slice(60), { end: true });
      snapshots.push(dump(map));
    }
    const out = await buf.closeIdle();
    assert.equal(out.length, 3);
    snapshots.push(JSON.stringify(out), dump(map));
    clock.t += 20 * MIN;
    await buf.purge();
    snapshots.push(dump(map));

    const all = snapshots.join('\n');
    for (const trip of trips) {
      assert.ok(!all.includes(trip), 'trip id leaked');
      assert.ok(!all.includes(trip.replaceAll('-', '')), 'trip id leaked without dashes');
    }
    for (const b of out) assert.ok(!trips.includes(b.id));
  });

  test('gives a fresh opaque id on every hand-out', async () => {
    const { clock, buf } = setup();
    const trip = tripId();
    const seen = new Set();
    for (let i = 0; i < 5; i++) {
      const stored = [];
      const before = buf.map;
      await buf.add(trip, drive({ endS: Math.floor(clock.t / 1000) }), { end: true });
      for (const [, e] of before) stored.push(e.sid);
      const [b] = await buf.closeIdle();
      assert.match(b.id, /^[0-9a-f-]{36}$/);
      assert.ok(!seen.has(b.id), 'id reused');
      assert.ok(!stored.includes(b.id), 'hand-out id equals the internal server id');
      seen.add(b.id);
      clock.t += 15 * MIN;
    }
  });

  test('keys differ between processes (salt) for the same trip id', async () => {
    const trip = tripId();
    const a = setup({ salt: crypto.getRandomValues(new Uint8Array(32)) });
    const b = setup({ salt: crypto.getRandomValues(new Uint8Array(32)) });
    await a.buf.add(trip, drive().slice(0, 5));
    await b.buf.add(trip, drive().slice(0, 5));
    assert.notDeepEqual([...a.map.keys()], [...b.map.keys()]);
  });

  test('purges closed trips 15 minutes after closing', async () => {
    const { clock, map, buf } = setup();
    await buf.add(tripId(), drive(), { end: true });
    clock.t = NOW + 15 * MIN - 1;
    assert.equal(await buf.purge(), 0);
    assert.equal(map.size, 1);
    clock.t = NOW + 15 * MIN;
    assert.equal(await buf.purge(), 1);
    assert.equal(map.size, 0);
  });

  test('purges open trips 15 minutes after they would have closed', async () => {
    const { clock, map, buf } = setup();
    await buf.add(tripId(), drive());
    clock.t = NOW + 2 * MIN + 15 * MIN - 1;
    assert.equal(await buf.purge(), 0);
    clock.t += 1;
    assert.equal(await buf.purge(), 1);
    assert.equal(map.size, 0);
  });

  test('force-closes a trip id kept open longer than 15 minutes', async () => {
    const { clock, buf } = setup();
    const trip = tripId();
    for (let i = 0; i < 16; i++) {
      clock.t = NOW + i * MIN;
      const endS = Math.floor(clock.t / 1000);
      await buf.add(trip, drive({ n: 12, stepS: 5, endS, from: { lat: -20.165 - i * 0.008, lng: 57.5 }, to: { lat: -20.173 - i * 0.008, lng: 57.5 } }));
    }
    clock.t = NOW + 16 * MIN;
    const out = await buf.closeIdle();
    assert.equal(out.length, 1);
  });

  test('caps points held per trip', async () => {
    const { buf } = setup({ maxTripPoints: 50 });
    const r = await buf.add(tripId(), drive().slice(0, 60));
    assert.deepEqual(r, { kept: 50, dropped: { trip_full: 10 } });
  });

  test('stores nothing when every point is dropped', async () => {
    const { map, buf } = setup();
    const r = await buf.add(tripId(), drive({ accuracyM: 80 }).slice(0, 5), { end: true });
    assert.deepEqual(r, { kept: 0, dropped: { accuracy: 5 } });
    assert.equal(map.size, 0);
  });

  test('works with an async Map-like store', async () => {
    const inner = new Map();
    const store = {
      get: async (k) => structuredClone(inner.get(k)),
      set: async (k, v) => void inner.set(k, structuredClone(v)),
      delete: async (k) => inner.delete(k),
      entries: async function* () { for (const [k, v] of inner) yield [k, structuredClone(v)]; },
    };
    const clock = { t: NOW };
    const buf = new TripBuffer({ now: () => clock.t, map: store });
    const trip = tripId();
    const d = drive();
    await buf.add(trip, d.slice(0, 40));
    await buf.add(trip, d.slice(40), { end: true });
    const out = await buf.closeIdle();
    assert.equal(out.length, 1);
    assert.equal(inner.size, 0);
  });
});
