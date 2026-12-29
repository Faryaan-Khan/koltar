import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { NOW, body } from './helpers.js';
import { encodePolyline6 } from '../src/alerts/route.js';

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
