import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { drive, NOW, tripId } from './helpers/drive.js';
import { PAILLES_M1, body } from './helpers.js';

test('probes need App Check only and never read the account token', async () => {
  const h = makeHarness({ now: NOW });
  const trip = tripId();
  const no = await h.call('POST', '/v1/probes', { appCheck: false, body: { trip, points: drive().slice(0, 10) } });
  assert.equal(no.status, 401);
  assert.equal(no.body.error, 'app_check_failed');
  // A broken Authorization header changes nothing: it is not looked at.
  const r = await h.call('POST', '/v1/probes', { headers: { authorization: 'Bearer garbage' }, body: { trip, points: drive().slice(0, 10), uid: 'u_a' } });
  assert.equal(r.status, 202);
  assert.equal(r.body.kept, 10);
  assert.deepEqual(r.body.dropped, {});
  assert.equal((await h.call('POST', '/v1/probes', { body: { trip: 'short', points: [] } })).body.error, 'invalid_trip');
  assert.equal((await h.call('POST', '/v1/probes', { body: { trip, points: drive({ n: 121 }) } })).body.error, 'too_many_points');
});

test('internal probes: shared secret, take-and-delete, opaque per-batch ids', async () => {
  const h = makeHarness({ now: NOW });
  const trip = tripId();
  await h.call('POST', '/v1/probes', { body: { trip, points: drive().slice(0, 60) } });
  await h.call('POST', '/v1/probes', { body: { trip, points: drive().slice(60), end: true } });
  const { batches } = await h.trips.closeAll(NOW);
  for (const b of batches) await h.store.putProbeBatch({ id: b.id, receivedAt: NOW, area: b.area, points: b.points });

  assert.equal((await h.call('GET', '/v1/internal/probes')).status, 401);
  assert.equal((await h.call('GET', '/v1/internal/probes', { internal: 'wrong-secret' })).status, 401);
  assert.equal((await h.call('GET', '/v1/internal/probes?limit=0', { internal: true })).body.error, 'invalid_limit');

  h.clock.now += 1000;
  const r = await h.call('GET', '/v1/internal/probes?limit=10', { internal: true });
  assert.equal(r.status, 200);
  assert.equal(r.body.batches.length, 1);
  const out = r.body.batches[0];
  assert.match(out.trip, /^b_[0-9a-f]{24}$/);
  assert.notEqual(out.trip, batches[0].id);
  assert.ok(!r.text.includes(trip));
  assert.ok(out.points.length > 0 && out.points.length < drive().length);
  assert.deepEqual((await h.call('GET', '/v1/internal/probes', { internal: true })).body.batches, [], 'taken means deleted');
});

test('segment speeds: k-anonymity, storage and jam rescoring', async () => {
  const h = makeHarness({ now: NOW });
  const jam = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body({ fix: { ...body().fix, at: new Date(NOW - 2000).toISOString() } }) });
  assert.equal(jam.status, 201);
  const before = (await h.store.getReport(jam.body.report.id)).confidence;
  const p = PAILLES_M1;
  const speeds = {
    at: new Date(NOW).toISOString(),
    speeds: [
      { wayId: 101, dir: 'fwd', kph: 8, freeFlowKph: 60, samples: 9, distinctTrips: 5, at: { lat: p.lat, lng: p.lng, bearing: 180 } },
      { wayId: 102, dir: 'fwd', kph: 50, freeFlowKph: 60, samples: 2, distinctTrips: 2 },
    ],
  };
  assert.equal((await h.call('POST', '/v1/internal/segment-speeds', { body: speeds })).status, 401);
  const r = await h.call('POST', '/v1/internal/segment-speeds', { internal: true, body: speeds });
  assert.equal(r.status, 200);
  assert.equal(r.body.stored, 1);
  assert.deepEqual(r.body.skipped, { invalid: 0, k_anonymity: 1 });
  assert.equal(r.body.rescored, 1);
  const after = await h.store.getReport(jam.body.report.id);
  assert.ok(after.confidence > before, 'slow measured speed backs the jam');
  assert.equal((await h.call('POST', '/v1/internal/segment-speeds', { internal: true, body: { speeds: 'x' } })).body.error, 'invalid_speeds');
});
