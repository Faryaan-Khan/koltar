import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { NOW, body } from './helpers.js';
import { encodePolyline6 } from '../src/alerts/route.js';
import { settleExpired } from '../src/api/service.js';

const D = 24 * 3600_000;
const established = (store, uid) =>
  store.putAccount({ uid, createdAt: NOW - 10 * D, published: 3, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });
const camera = (clientId) => body({ type: 'camera', subtype: 'fixed', clientId });
const BBOX = '/v1/reports?bbox=57.4,-20.3,57.6,-20.1';

test('a fixed camera stays off the map, route list, CAP feed and push until three established accounts confirm it', async () => {
  const h = makeHarness({ now: NOW });
  for (const uid of ['u_a', 'u_b', 'u_c', 'u_d']) await established(h.store, uid);

  const first = await h.call('POST', '/v1/reports', { uid: 'u_a', body: camera('c_cam_00001') });
  assert.equal(first.status, 201);
  const id = first.body.report.id;
  await h.app.settle();
  assert.equal(h.push.sent.length, 0, 'not pushed while unconfirmed');

  const hidden = async () => {
    const list = await h.call('GET', BBOX, { appCheck: false });
    assert.ok(!list.body.reports.some((r) => r.id === id), 'not on the map');
    const route = encodePolyline6([{ lat: -20.17, lng: 57.489 }, { lat: -20.21, lng: 57.489 }]);
    const along = await h.call('POST', '/v1/reports/along-route', { uid: 'u_a', body: { polyline6: route, bufferM: 100 } });
    assert.ok(!along.body.reports.some((r) => r.id === id), 'not on the route list');
    const feed = await h.call('GET', '/v1/cap.xml', { appCheck: false });
    assert.ok(!feed.text.includes(id), 'not in the CAP feed');
    assert.equal((await h.call('GET', `/v1/cap/${id}.xml`, { appCheck: false })).status, 404);
  };
  await hidden();

  await h.call('POST', '/v1/reports', { uid: 'u_b', body: camera('c_cam_00002') });
  await h.call('POST', '/v1/reports', { uid: 'u_c', body: camera('c_cam_00003') });
  await h.app.settle();
  await hidden();

  const third = await h.call('POST', '/v1/reports', { uid: 'u_d', body: camera('c_cam_00004') });
  assert.equal(third.body.merged, true);
  await h.app.settle();
  const list = await h.call('GET', BBOX, { appCheck: false });
  assert.ok(list.body.reports.some((r) => r.id === id), 'shown after three confirmations');
});

const young = (store, uid) =>
  store.putAccount({ uid, createdAt: NOW - 3600_000, published: 0, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });
const voteFix = () => body().fix;
const ROUTE = encodePolyline6([{ lat: -20.17, lng: 57.489 }, { lat: -20.21, lng: 57.489 }]);

async function unconfirmedCamera(h) {
  for (const uid of ['u_a', 'u_b', 'u_c', 'u_d', 'u_e']) await established(h.store, uid);
  await young(h.store, 'u_new');
  const res = await h.call('POST', '/v1/reports', { uid: 'u_a', body: camera('c_cam_00001') });
  await h.app.settle();
  return res.body.report.id;
}

test('established accounts see an unconfirmed fixed camera on the map, marked, privately', async () => {
  const h = makeHarness({ now: NOW });
  const id = await unconfirmedCamera(h);

  const open = await h.call('GET', BBOX, { appCheck: false });
  assert.ok(!open.body.reports.some((r) => r.id === id), 'never in the open list');
  assert.match(open.headers.get('cache-control'), /^public/);

  const mine = await h.call('GET', BBOX, { uid: 'u_b' });
  assert.equal(mine.status, 200);
  const cam = mine.body.reports.find((r) => r.id === id);
  assert.equal(cam.unconfirmed, true);
  assert.equal(cam.confirmationsMissing, 3);
  assert.equal(mine.headers.get('cache-control'), 'private, no-store');

  const fresh = await h.call('GET', BBOX, { uid: 'u_new' });
  assert.equal(fresh.status, 200);
  assert.ok(!fresh.body.reports.some((r) => r.id === id), 'not for a young account');
  assert.equal(fresh.headers.get('cache-control'), 'private, no-store');

  assert.equal((await h.call('GET', BBOX, { uid: 'u_b', appCheck: false })).body.error, 'app_check_failed');
  assert.equal((await h.call('GET', BBOX, { appCheck: false, headers: { authorization: 'Bearer nope' } })).status, 401);
});

test('an unconfirmed fixed camera is never on the route list used for voice warnings', async () => {
  const h = makeHarness({ now: NOW });
  const id = await unconfirmedCamera(h);
  for (const opts of [{ uid: 'u_b' }, { appCheck: false }]) {
    const along = await h.call('POST', '/v1/reports/along-route', { ...opts, body: { polyline6: ROUTE, bufferM: 100 } });
    assert.equal(along.status, 200);
    assert.ok(!along.body.reports.some((r) => r.id === id));
  }
});

test('only established accounts can vote on an unconfirmed fixed camera, and their still_there votes confirm it', async () => {
  const h = makeHarness({ now: NOW });
  const id = await unconfirmedCamera(h);
  const vote = (uid, kind = 'still_there') => h.call('POST', `/v1/reports/${id}/votes`, { uid, body: { vote: kind, fix: voteFix() } });

  const refused = await vote('u_new');
  assert.equal(refused.status, 404);
  assert.equal(refused.body.error, 'report_not_found');
  assert.equal((await vote('u_new', 'gone')).status, 404);
  assert.deepEqual(await h.store.votesFor(id), [], 'nothing recorded');

  const first = await vote('u_b');
  assert.equal(first.status, 200);
  assert.equal(first.body.report.unconfirmed, true);
  assert.equal(first.body.report.confirmationsMissing, 2);
  await vote('u_c');
  const third = await vote('u_d');
  assert.equal(third.body.report.unconfirmed, undefined, 'confirmed');
  await h.app.settle();
  assert.equal(h.push.sent.length, 0, 'confirming by votes sends no push');

  const open = await h.call('GET', BBOX, { appCheck: false });
  assert.ok(open.body.reports.some((r) => r.id === id), 'public after three established still_there votes');
  const along = await h.call('POST', '/v1/reports/along-route', { appCheck: false, body: { polyline6: ROUTE, bufferM: 100 } });
  assert.ok(along.body.reports.some((r) => r.id === id));
  assert.equal((await h.call('GET', `/v1/cap/${id}.xml`, { appCheck: false })).status, 200);
  assert.equal((await vote('u_new')).status, 200, 'anyone can vote once it is shown');
});

test('an established account voting gone on an unconfirmed camera is counted', async () => {
  const h = makeHarness({ now: NOW });
  const id = await unconfirmedCamera(h);
  const g = await h.call('POST', `/v1/reports/${id}/votes`, { uid: 'u_b', body: { vote: 'gone', fix: voteFix() } });
  assert.equal(g.status, 200);
  assert.equal((await h.store.votesFor(id))[0].kind, 'gone');
});

test('a fixed camera that ends unconfirmed never reaches the CAP feed', async () => {
  const h = makeHarness({ now: NOW });
  const id = await unconfirmedCamera(h);
  const stored = await h.store.getReport(id);
  await h.store.putReport({ ...stored, expiresAt: NOW + 1000 });
  h.clock.now = NOW + 2 * 60_000;
  await settleExpired({ store: h.store }, h.clock.now);
  assert.ok((await h.store.getReport(id)).endedAt);
  const feed = await h.call('GET', '/v1/cap.xml', { appCheck: false });
  assert.ok(!feed.text.includes(id), 'no Cancel for a camera nobody saw');
  assert.equal((await h.call('GET', `/v1/cap/${id}.xml`, { appCheck: false })).status, 404);
});
