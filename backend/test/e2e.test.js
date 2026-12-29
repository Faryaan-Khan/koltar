// End to end on the memory store, through the HTTP app and the cron jobs:
//   1. report -> merged duplicate from a second account -> two gone votes -> removal
//   2. MMS warning starts (fixture) -> push plan -> warning ends -> CAP Cancel
//   3. probes -> trip closes -> internal hand-out with no trace of the app's trip id
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, body, iso, offset } from './helpers.js';
import { drive, tripId } from './helpers/drive.js';
import { URLS, mmsFetch } from './helpers/mms.js';
import { CRONS, runScheduled } from '../src/jobs/index.js';

const M = 60_000;
const D = 24 * 60 * M;
const fixAt = (p, at) => ({ lat: p.lat, lng: p.lng, accuracyM: 6, speedKph: 20, at: iso(at) });
const BBOX = '57.40,-20.30,57.60,-20.10';

test('report lifecycle: create, merge, two gone votes, removal', async () => {
  const h = makeHarness({ now: NOW });

  const created = await h.call('POST', '/v1/reports', { uid: 'u_reporter', body: body({ type: 'accident', subtype: 'major' }) });
  assert.equal(created.status, 201);
  const id = created.body.report.id;
  assert.equal(created.body.report.status, 'published');
  await h.app.settle();
  const firstPush = h.push.sent.length;
  assert.ok(firstPush > 0, 'published report is pushed to nearby cells');
  assert.ok(h.push.sent.every((m) => m.message.data.id === id && m.message.data.kind === 'report'));

  h.clock.now += 2 * M;
  const near = offset(PAILLES_M1, -40);
  const merged = await h.call('POST', '/v1/reports', {
    uid: 'u_second',
    body: body({ type: 'accident', subtype: 'major', ...near, clientId: 'c_second_1', fix: fixAt(near, h.clock.now - 1000) }),
  });
  assert.equal(merged.status, 200);
  assert.equal(merged.body.merged, true);
  assert.equal(merged.body.report.id, id);
  assert.equal(merged.body.report.confirmations, 1);
  await h.app.settle();
  assert.equal(h.push.sent.length, firstPush, 'a confirmation is not pushed again');

  // Two established drivers pass and say it has cleared.
  for (const uid of ['u_gone_1', 'u_gone_2']) {
    await h.store.putAccount({ uid, createdAt: NOW - 30 * D, published: 4, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });
  }
  h.clock.now += 5 * M;
  const vote = (uid) => h.call('POST', `/v1/reports/${id}/votes`, { uid, body: { vote: 'gone', fix: fixAt(PAILLES_M1, h.clock.now - 1000) } });
  const g1 = await vote('u_gone_1');
  assert.equal(g1.status, 200);
  assert.equal(g1.body.report.id, id, 'one gone vote is not enough');
  const g2 = await vote('u_gone_2');
  assert.deepEqual(g2.body, { ok: true, removed: true });

  const list = await h.call('GET', `/v1/reports?bbox=${BBOX}`);
  assert.deepEqual(list.body.reports, []);
  const stored = await h.store.getReport(id);
  assert.equal(stored.status, 'removed');
  assert.equal((await h.store.getAccount('u_reporter')).rejected, 1);
  assert.equal((await h.store.getAccount('u_gone_1')).gone, 1);
  const cap = await h.call('GET', `/v1/cap/${id}.xml`);
  assert.match(cap.text, /<msgType>Cancel<\/msgType>/);
  assert.match(cap.text, /<responseType>AllClear<\/responseType>/);

  // The minute job does not credit or settle a removed report again.
  h.clock.now += 3 * 3600_000;
  const job = await runScheduled(CRONS.minute, { store: h.store, trips: h.trips, push: h.push, topics: h.topics }, h.clock.now);
  assert.equal(job.settled, 0);
  assert.equal((await h.store.getAccount('u_reporter')).published, 0);
});

test('official warning: start from MMS fixture, push plan, end as CAP Cancel', async () => {
  const at = Date.parse('2027-03-02T15:00:00+04:00');
  const h = makeHarness({ now: at });
  const state = { items: [{ name: 'sample-cap-torrential-mauritius.xml', pubDate: at - 60 * M }] };
  const deps = { store: h.store, trips: h.trips, push: h.push, topics: h.topics, fetchImpl: mmsFetch(state), mmsUrls: URLS };

  const start = await runScheduled(CRONS.warnings, deps, at);
  assert.equal(start.source, 'mms-cap');
  assert.equal(start.started, 1);
  const plan = h.push.sent.map((m) => m.message);
  assert.deepEqual(plan.map((m) => m.topic).sort(), ['area_mauritius_en', 'area_mauritius_fr']);
  const fr = plan.find((m) => m.topic.endsWith('_fr'));
  assert.equal(fr.notification.title, 'Avis de pluies torrentielles en vigueur');
  assert.equal(fr.android.priority, 'high');

  const w = (await h.call('GET', '/v1/warnings')).body;
  assert.equal(w.status, 'ok');
  assert.equal(w.warnings.length, 1);
  const wid = w.warnings[0].id;
  assert.match((await h.call('GET', `/v1/cap/${wid}.xml`)).text, /<msgType>Alert<\/msgType>/);

  state.items = [];
  h.clock.now = at + 30 * M;
  const end = await runScheduled(CRONS.warnings, deps, h.clock.now);
  assert.equal(end.ended, 1);
  assert.equal(h.push.sent.length, 2, 'the end is not pushed');
  assert.deepEqual((await h.call('GET', '/v1/warnings')).body.warnings, []);
  const cancel = (await h.call('GET', `/v1/cap/${wid}.xml`)).text;
  assert.match(cancel, /<msgType>Cancel<\/msgType>/);
  assert.match(cancel, /<references>/);
  const feed = (await h.call('GET', '/v1/cap.xml')).text;
  assert.ok(feed.includes(`/v1/cap/${wid}.xml`), 'the Cancel stays in the feed for a day');
});

test('probes: trip closes and is handed out with no trace of the app trip id', async () => {
  const h = makeHarness({ now: NOW });
  const trip = tripId();
  const points = drive();
  for (let i = 0; i < points.length; i += 40) {
    const r = await h.call('POST', '/v1/probes', { body: { trip, points: points.slice(i, i + 40) } });
    assert.equal(r.status, 202);
  }
  const deps = { store: h.store, trips: h.trips, push: h.push, topics: h.topics };

  assert.equal((await runScheduled(CRONS.minute, deps, h.clock.now)).batches, 0, 'still open');
  h.clock.now += 3 * M; // idle for longer than 2 minutes
  const job = await runScheduled(CRONS.minute, deps, h.clock.now);
  assert.equal(job.batches, 1);

  for (const b of h.trips.buffers) {
    const held = [];
    for await (const kv of b.map.entries()) held.push(kv);
    assert.equal(held.length, 0, 'nothing left in the buffers');
  }

  const out = await h.call('GET', '/v1/internal/probes?limit=50', { internal: true });
  assert.equal(out.status, 200);
  assert.equal(out.body.batches.length, 1);
  const batch = out.body.batches[0];
  assert.ok(!out.text.includes(trip), 'trip id not in the hand-out');
  assert.notEqual(batch.trip, trip);
  assert.ok(batch.points.length > 0 && batch.points.length < points.length, 'ends trimmed');
  assert.ok(!JSON.stringify(h.logs).includes(trip), 'trip id not in logs');
  assert.ok(!JSON.stringify(h.push.sent).includes(trip));
  assert.deepEqual((await h.call('GET', '/v1/internal/probes', { internal: true })).body.batches, []);
});
