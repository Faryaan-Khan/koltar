import { test } from 'node:test';
import assert from 'node:assert/strict';
import { TripBufferObject, durableTripBuffers, localTripBuffers, shardOf, TRIP_SHARDS, KEEP_AWAKE_MS } from '../src/store/trip-buffer-do.js';
import { TripBuffer } from '../src/traffic/trips.js';
import { drive, NOW, tripId } from './helpers/drive.js';

test('shardOf is stable and spreads trips over the shards', async () => {
  const id = tripId();
  assert.equal(await shardOf(id), await shardOf(id));
  const seen = new Set();
  for (let i = 0; i < 64; i++) seen.add(await shardOf(tripId()));
  assert.equal(seen.size, TRIP_SHARDS);
  for (const s of seen) assert.ok(s >= 0 && s < TRIP_SHARDS);
});

// A fake Durable Object namespace: one object per name, like the real one.
function fakeNamespace(now) {
  const objects = new Map();
  return {
    objects,
    idFromName: (name) => name,
    get(id) {
      if (!objects.has(id)) objects.set(id, new TripBufferObject({}, {}, { buffer: new TripBuffer({ now }) }));
      const obj = objects.get(id);
      return { fetch: (url, init) => obj.fetch(new Request(url, init)) };
    },
  };
}

test('durable buffers route a trip to one object and hand out trimmed batches', async () => {
  let clock = NOW;
  const ns = fakeNamespace(() => clock);
  const buffers = durableTripBuffers(ns);
  const trip = tripId();
  const pts = drive();
  const first = await buffers.add(trip, pts.slice(0, 50));
  const second = await buffers.add(trip, pts.slice(50), { end: true });
  assert.equal(first.kept + second.kept, pts.length);
  assert.equal(ns.objects.size, 1, 'both batches reached the same shard');

  const { batches } = await buffers.closeAll(clock);
  assert.equal(batches.length, 1);
  assert.ok(batches[0].points.length < pts.length, 'ends trimmed');
  assert.notEqual(batches[0].id, trip);
  assert.ok(!JSON.stringify(batches).includes(trip), 'client trip id never leaves the buffer');
  assert.equal(ns.objects.size, TRIP_SHARDS, 'closeAll visits every shard');
});

test('the object refuses bad requests', async () => {
  const obj = new TripBufferObject({}, {});
  const post = (path, body) => obj.fetch(new Request(`https://trip-buffer${path}`, { method: 'POST', body }));
  assert.equal((await obj.fetch(new Request('https://trip-buffer/add'))).status, 405);
  assert.equal((await post('/add', '{')).status, 400);
  assert.equal((await post('/add', '{"trip":1}')).status, 400);
  assert.equal((await post('/other', '{}')).status, 404);
});

test('local buffers close idle trips', async () => {
  let clock = NOW;
  const buffers = localTripBuffers({ now: () => clock });
  const trip = tripId();
  await buffers.add(trip, drive());
  assert.equal((await buffers.closeAll(clock)).batches.length, 0, 'still open');
  clock += 3 * 60_000;
  const { batches } = await buffers.closeAll(clock);
  assert.equal(batches.length, 1);
  assert.equal(batches[0].area, 'mauritius');
});

// Durable Object storage that only records alarms, like the real alarm API.
function fakeStorage() {
  const s = { alarm: null, writes: 0 };
  return {
    s,
    getAlarm: async () => s.alarm,
    setAlarm: async (at) => { s.alarm = at; s.writes++; },
  };
}

test('a shard holding trips keeps itself awake with an alarm and lets it lapse when empty', async () => {
  let clock = NOW;
  const storage = fakeStorage();
  const obj = new TripBufferObject({ storage }, {}, { buffer: new TripBuffer({ now: () => clock }), now: () => clock });
  const post = (path, body) => obj.fetch(new Request(`https://trip-buffer${path}`, { method: 'POST', body: JSON.stringify(body) }));
  assert.equal(storage.s.alarm, null);

  const trip = tripId();
  const pts = drive();
  await post('/add', { trip, points: pts.slice(0, 40) });
  assert.equal(storage.s.alarm, NOW + KEEP_AWAKE_MS, 'alarm armed once a trip is held');

  // The alarm keeps firing while the trip is open, so the shard stays loaded
  // through a 60 s gap between batches.
  for (let t = 0; t < 60_000; t += KEEP_AWAKE_MS) {
    clock = storage.s.alarm;
    assert.equal(await obj.alarm(), true);
  }
  await post('/add', { trip, points: pts.slice(40), end: true });
  const closed = await (await post('/close', { now: clock })).json();
  assert.equal(closed.batches.length, 1, 'the trip is handed out whole');

  clock = storage.s.alarm;
  assert.equal(await obj.alarm(), false, 'no trips left: the alarm is not re-armed');
  const armed = storage.s.alarm;
  clock += 60_000;
  assert.equal(storage.s.alarm, armed, 'nothing new is set once empty');
  assert.ok(!JSON.stringify(storage.s).includes(trip), 'storage holds no trip data');
});

test('one shard by default', () => {
  assert.equal(TRIP_SHARDS, 1);
});
