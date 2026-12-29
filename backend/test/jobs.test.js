import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MemoryStore } from '../src/store/memory.js';
import { localTripBuffers } from '../src/store/trip-buffer-do.js';
import { createPushSender, createTopicClient } from '../src/api/google.js';
import { CRONS, RETENTION, dailyJob, minuteJob, runScheduled, warningsJob } from '../src/jobs/index.js';
import { encode } from '../src/lib/geohash.js';
import { drive, NOW, tripId } from './helpers/drive.js';
import { URLS, mmsFetch } from './helpers/mms.js';

const M = 60_000;
const D = 24 * 60 * M;

function deps(now = NOW) {
  const clock = { now };
  return {
    clock,
    store: new MemoryStore(),
    trips: localTripBuffers({ now: () => clock.now }),
    push: createPushSender({ mode: 'dry' }),
    topics: createTopicClient({ mode: 'dry' }),
    log: () => {},
  };
}

const report = (over) => {
  const lat = -20.188;
  const lng = 57.489;
  return {
    id: 'r', clientId: 'c_00000000', uid: 'u_a', type: 'closure', subtype: 'closed', lat, lng, heading: 180,
    gh5: encode(lat, lng, 5), gh7: encode(lat, lng, 7), area: 'mauritius', createdAt: NOW - 2 * 3600_000,
    expiresAt: NOW - M, until: null, status: 'published', confidence: 0.7, confirmations: 0, goneVotes: 0,
    lastConfirmedAt: null, reporterTrust: 1, reporterPublished: 0, routable: false, publishedAt: NOW - 2 * 3600_000,
    endedAt: null, settledAt: null, ...over,
  };
};

test('minute job: closes trips into probe batches and purges old raw probes', async () => {
  const d = deps();
  await d.trips.add(tripId(), drive(), { end: true });
  await d.store.putProbeBatch({ id: 'old', receivedAt: NOW - RETENTION.probesMs - 1, area: 'mauritius', points: [] });
  const r = await minuteJob(d, NOW);
  assert.equal(r.batches, 1);
  assert.equal(r.purgedProbes, 1);
  const taken = await d.store.takeProbeBatches({ before: NOW + 1, limit: 10 });
  assert.equal(taken.length, 1);
  assert.equal(taken[0].receivedAt, NOW);
});

test('minute job: settles expired reports and credits only confirmed ones', async () => {
  const d = deps();
  await d.store.putReport(report({ id: 'confirmed', uid: 'u_a', confirmations: 1 }));
  await d.store.putReport(report({ id: 'lonely', uid: 'u_b' }));
  await d.store.putReport(report({ id: 'pending', uid: 'u_c', status: 'pending', publishedAt: null, confirmations: 2 }));
  await d.store.putReport(report({ id: 'live', uid: 'u_d', expiresAt: NOW + 10 * M, routable: true }));
  const r = await minuteJob(d, NOW);
  assert.equal(r.settled, 3);
  assert.equal(r.credited, 1);
  assert.equal((await d.store.getAccount('u_a')).published, 1);
  assert.equal(await d.store.getAccount('u_b'), null);
  assert.equal(await d.store.getAccount('u_c'), null);
  const c = await d.store.getReport('confirmed');
  assert.equal(c.settledAt, NOW);
  assert.equal(c.endedAt, c.expiresAt);
  assert.equal((await minuteJob(d, NOW + M)).settled, 0, 'settled once');
  assert.equal(r.closures, 1, 'closures refreshed with the live routable report');
  assert.equal((await d.store.getMeta('closures')).geojson.features[0].properties.id, 'live');
});

test('minute job: finishes topic changes within its budget', async () => {
  const d = deps();
  const topics = Array.from({ length: 31 }, (_, i) => `cell_t${i}`);
  await d.store.putDevice({ key: 'k', token: 'tok', lang: 'en', area: 'mauritius', cells: [], topics, subscribed: [], updatedAt: NOW });
  const r = await minuteJob(d, NOW);
  assert.equal(r.topicOps, 30);
  await minuteJob(d, NOW + M);
  assert.deepEqual(await d.store.devicesToSync({}), []);
});

test('warnings job: stores, pushes once, records an unreadable source', async () => {
  const d = deps();
  const at = Date.parse('2027-03-02T15:00:00+04:00');
  const state = { items: [{ name: 'sample-cap-torrential-mauritius.xml', pubDate: at - 60 * M }] };
  d.fetchImpl = mmsFetch(state);
  d.mmsUrls = URLS;
  const r = await warningsJob(d, at);
  assert.deepEqual(r, { source: 'mms-cap', active: 1, started: 1, changed: 0, ended: 0, pushes: 2 });
  assert.equal(d.push.sent.length, 2);
  assert.equal((await warningsJob(d, at + 5 * M)).pushes, 0);

  state.down = true;
  const down = await warningsJob(d, at + 10 * M);
  assert.equal(down.source, null);
  assert.equal((await d.store.activeWarnings(at + 10 * M)).length, 1, 'a failed read ends nothing');
  assert.equal((await d.store.getMeta('warnings_status')).source, null);
});

test('daily job: drops silent devices, old speeds and idempotency records', async () => {
  const d = deps();
  await d.store.putDevice({ key: 'old', token: 'tok-old', lang: 'en', area: 'mauritius', cells: [], topics: ['area_mauritius_en'], subscribed: ['area_mauritius_en'], updatedAt: NOW - 31 * D });
  await d.store.putDevice({ key: 'new', token: 'tok-new', lang: 'en', area: 'mauritius', cells: [], topics: [], subscribed: [], updatedAt: NOW - D });
  await d.store.putSegmentSpeeds([{ wayId: 1, dir: 'fwd', kph: 10, freeFlowKph: 50, samples: 3, distinctTrips: 3, at: null }], NOW - 91 * D);
  await d.store.putIdempotency({ uid: 'u', clientId: 'c', reportId: 'r', merged: false, at: NOW - 2 * D });
  const r = await dailyJob(d, NOW);
  assert.deepEqual(r, { devices: 1, speeds: 1, idempotency: 1 });
  assert.equal(await d.store.getDevice('old'), null);
  assert.ok(await d.store.getDevice('new'));
  assert.deepEqual(d.topics.calls, [{ op: 'unsubscribe', token: 'tok-old', topic: 'area_mauritius_en' }]);
});

test('runScheduled picks the job by cron expression', async () => {
  const d = deps();
  d.fetchImpl = mmsFetch({ items: [], down: true });
  d.mmsUrls = URLS;
  assert.equal((await runScheduled(CRONS.minute, d, NOW)).job, 'minute');
  assert.equal((await runScheduled(CRONS.warnings, d, NOW)).job, 'warnings');
  assert.equal((await runScheduled(CRONS.daily, d, NOW)).job, 'daily');
  assert.equal((await runScheduled('0 0 1 1 *', d, NOW)).job, null);
});
