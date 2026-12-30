// DELETE /v1/reports/{id}: the Undo button takes back a report, or the
// confirmation an upload merged into someone else's report.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, body, iso, offset } from './helpers.js';
import { EDIT_WINDOW_MS } from '../src/api/reports.js';
import { closuresGeoJson } from '../src/api/feeds.js';
import { settleExpired } from '../src/api/service.js';

const S = 1000;
const M = 60_000;
const D = 24 * 3600_000;
const JAM_LIFE = 30 * M;
const BBOX = '/v1/reports?bbox=57.4,-20.3,57.6,-20.1';
const fixAt = (p, at) => ({ lat: p.lat, lng: p.lng, accuracyM: 8, speedKph: 30, at: iso(at) });
const established = (store, uid) =>
  store.putAccount({ uid, createdAt: NOW - 10 * D, published: 3, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });

const post = (h, uid, over = {}) => h.call('POST', '/v1/reports', { uid, body: body({ subtype: null, ...over }) });
const del = (h, uid, id) => h.call('DELETE', `/v1/reports/${id}`, { uid });
const vote = (h, uid, id, kind) =>
  h.call('POST', `/v1/reports/${id}/votes`, { uid, body: { vote: kind, fix: fixAt(PAILLES_M1, h.clock.now - S) } });
/** The same thing a few metres away from another account, sent now: it merges. */
const nearby = (h, uid, clientId, over = {}, north = -30) => {
  const p = offset(PAILLES_M1, north);
  return post(h, uid, { ...over, ...p, clientId, fix: fixAt(p, h.clock.now - S) });
};
const listed = async (h) => (await h.call('GET', BBOX, { appCheck: false })).body.reports.map((x) => x.id);
const pushedFor = async (h, id) => {
  await h.app.settle();
  return h.push.sent.filter((m) => m.message.data?.id === id).length;
};
const features = (res) => (res.body.features ?? JSON.parse(res.text).features).map((f) => f.properties.id);

test('the reporter withdraws a report within 60 s: removed, off the map, marked withdrawn', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  assert.deepEqual(await listed(h), [id]);
  h.clock.now += 20 * S;
  const r = await del(h, 'u_a', id);
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, { ok: true, withdrawn: true });
  const stored = await h.store.getReport(id);
  assert.equal(stored.status, 'removed');
  assert.equal(stored.endedBy, 'withdrawn');
  assert.equal(stored.endedAt, h.clock.now);
  assert.equal(stored.updatedAt, h.clock.now);
  assert.equal(stored.expiresAt, h.clock.now);
  assert.equal(stored.routable, false);
  assert.deepEqual(await listed(h), []);
  assert.equal((await vote(h, 'u_b', id, 'still_there')).body.error, 'report_not_active');
});

test('a second DELETE answers the same 200, inside the window and after it', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  await del(h, 'u_a', id);
  const again = await del(h, 'u_a', id);
  assert.equal(again.status, 200);
  assert.deepEqual(again.body, { ok: true, withdrawn: true });
  h.clock.now += 10 * M;
  assert.deepEqual((await del(h, 'u_a', id)).body, { ok: true, withdrawn: true });
});

test('the window runs 60 s from arrival, not from the fix time; after it 409 edit_window_closed', async () => {
  const h = makeHarness({ now: NOW });
  const queued = await post(h, 'u_a', { fix: fixAt(PAILLES_M1, NOW - 20 * M) });
  assert.equal(Date.parse(queued.body.report.editableUntil), NOW + EDIT_WINDOW_MS);
  h.clock.now += EDIT_WINDOW_MS;
  assert.equal((await del(h, 'u_a', queued.body.report.id)).status, 200, 'editableUntil itself is still inside');

  const far = offset(PAILLES_M1, -3000);
  const late = (await post(h, 'u_b', { ...far, clientId: 'c_late0001', fix: fixAt(far, h.clock.now - S) })).body.report.id;
  h.clock.now += EDIT_WINDOW_MS + S;
  const r = await del(h, 'u_b', late);
  assert.equal(r.status, 409);
  assert.equal(r.body.error, 'edit_window_closed');
  assert.equal((await h.store.getReport(late)).status, 'published');
});

test('someone else, no such report or a rejected one: the same 404 not_report_owner', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  const other = await del(h, 'u_b', id);
  const none = await del(h, 'u_b', 'r_doesnotexist');
  assert.equal(other.status, 404);
  assert.deepEqual(other.body, none.body);
  assert.equal(other.body.error, 'not_report_owner');
  assert.equal((await h.store.getReport(id)).status, 'published');
  assert.equal((await del(h, 'u_a', 'bad%20id')).body.error, 'invalid_id');
  assert.equal((await h.call('DELETE', `/v1/reports/${id}`)).body.error, 'unauthenticated');
  assert.equal((await h.call('DELETE', `/v1/reports/${id}`, { uid: 'u_a', appCheck: false })).body.error, 'app_check_failed');

  const stored = await h.store.getReport(id);
  await h.store.putReport({ ...stored, status: 'rejected' });
  assert.equal((await del(h, 'u_a', id)).body.error, 'not_report_owner');
});

test('a report removed by votes or ended is 409 report_not_active', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  const stored = await h.store.getReport(id);
  await h.store.putReport({ ...stored, status: 'removed', expiresAt: NOW });
  h.clock.now += 10 * S;
  const r = await del(h, 'u_a', id);
  assert.equal(r.status, 409);
  assert.equal(r.body.error, 'report_not_active');
  assert.equal((await h.store.getReport(id)).endedBy, undefined);
});

test('once another account confirmed it, the reporter cannot withdraw it', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  assert.equal((await nearby(h, 'u_b', 'c_bbbbbbbb')).body.merged, true);
  const r = await del(h, 'u_a', id);
  assert.equal(r.status, 409);
  assert.equal(r.body.error, 'edit_window_closed');
  assert.equal((await h.store.getReport(id)).status, 'published');
});

test('a withdraw pushes nothing', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  const before = await pushedFor(h, id);
  assert.ok(before > 0);
  await del(h, 'u_a', id);
  assert.equal(await pushedFor(h, id), before);
  assert.equal(h.push.sent.length, before, 'nothing else either');
});

test('a routable report withdrawn leaves the closures at once', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a', { type: 'closure' })).body.report.id;
  const stored = await h.store.getReport(id);
  await h.store.putReport({ ...stored, routable: true });
  await closuresGeoJson({ store: h.store, now: h.clock.now }, { force: true });
  assert.deepEqual(features(await h.call('GET', '/v1/closures.geojson')), [id]);
  h.clock.now += 10 * S;
  await del(h, 'u_a', id);
  assert.deepEqual(features(await h.call('GET', '/v1/closures.geojson')), [], 'no wait for the cache');
});

test('a same-type neighbour it was backing is scored again', async () => {
  const h = makeHarness({ now: NOW });
  const a = (await post(h, 'u_a')).body.report;
  const alone = (await h.store.getReport(a.id)).confidence;
  const p = offset(PAILLES_M1, -300);
  const b = await post(h, 'u_b', { ...p, clientId: 'c_bbbbbbbb', fix: fixAt(p, h.clock.now - S) });
  assert.equal(b.status, 201, '300 m apart: a separate report, not a merge');
  const backed = (await h.store.getReport(a.id)).confidence;
  assert.ok(backed > alone, 'the second report corroborates the first');
  h.clock.now += 10 * S;
  await del(h, 'u_b', b.body.report.id);
  assert.equal((await h.store.getReport(a.id)).confidence, alone);
});

test('a public report withdrawn gets a CAP Cancel; one never shown gets none', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  await del(h, 'u_a', id);
  const cap = await h.call('GET', `/v1/cap/${id}.xml`);
  assert.equal(cap.status, 200);
  assert.match(cap.text, /<msgType>Cancel<\/msgType>/);
  assert.match((await h.call('GET', '/v1/cap.xml')).text, new RegExp(id));

  await h.store.putAccount({ uid: 'u_bad', createdAt: NOW, published: 0, rejected: 5, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });
  const far = offset(PAILLES_M1, -3000);
  const pending = await post(h, 'u_bad', { ...far, clientId: 'c_pending1', fix: fixAt(far, NOW - S) });
  assert.equal(pending.body.report.status, 'pending');
  assert.equal((await del(h, 'u_bad', pending.body.report.id)).status, 200);
  assert.equal((await h.call('GET', `/v1/cap/${pending.body.report.id}.xml`)).status, 404);

  await established(h.store, 'u_cam');
  const cam = await post(h, 'u_cam', { type: 'camera', subtype: 'fixed', clientId: 'c_camera01' });
  assert.equal(cam.body.report.awaitingConfirmations, 3);
  await del(h, 'u_cam', cam.body.report.id);
  assert.equal((await h.call('GET', `/v1/cap/${cam.body.report.id}.xml`)).status, 404, 'a fixed camera never confirmed');
});

test('a withdrawn report never counts as published or rejected, and takes back gone contradictions', async () => {
  const h = makeHarness({ now: NOW });
  await established(h.store, 'u_a');
  const id = (await post(h, 'u_a')).body.report.id;
  await vote(h, 'u_troll', id, 'gone');
  h.clock.now += 5 * S;
  await vote(h, 'u_c', id, 'still_there');
  assert.equal((await h.store.getAccount('u_troll')).goneContradicted, 1);
  await vote(h, 'u_c', id, 'gone');
  assert.equal((await h.store.getReport(id)).confirmations, 0);

  h.clock.now += 5 * S;
  assert.equal((await del(h, 'u_a', id)).status, 200);
  assert.equal((await h.store.getAccount('u_troll')).goneContradicted, 0, 'the reporter says it was not there');
  assert.equal((await h.store.votesFor(id)).find((v) => v.uid === 'u_troll').contradicted, false);
  assert.equal((await h.store.getAccount('u_a')).rejected, 0);
  h.clock.now += 2 * JAM_LIFE;
  await settleExpired({ store: h.store }, h.clock.now);
  const reporter = await h.store.getAccount('u_a');
  assert.equal(reporter.published, 3, 'not credited');
  assert.equal(reporter.rejected, 0);
});

test('a retry of the same clientId after a withdraw answers withdrawn and creates nothing', async () => {
  const h = makeHarness({ now: NOW });
  const first = await post(h, 'u_a');
  const id = first.body.report.id;
  await del(h, 'u_a', id);
  h.clock.now += 5 * M;
  const retry = await post(h, 'u_a');
  assert.equal(retry.status, 201);
  assert.equal(retry.body.withdrawn, true);
  assert.equal(retry.body.report.id, id);
  assert.equal(retry.body.report.status, 'removed');
  assert.deepEqual(await listed(h), []);
  assert.equal((await h.store.reportsInCells([(await h.store.getReport(id)).gh5], { since: 0 })).length, 1);
});

test('the merged answer carries this upload\'s own receivedAt and editableUntil', async () => {
  const h = makeHarness({ now: NOW });
  const first = await post(h, 'u_a');
  h.clock.now += 40 * S;
  const merged = await nearby(h, 'u_b', 'c_bbbbbbbb');
  assert.equal(merged.status, 200);
  assert.equal(merged.body.merged, true);
  assert.equal(merged.body.report.id, first.body.report.id);
  assert.equal(Date.parse(merged.body.receivedAt), h.clock.now);
  assert.equal(Date.parse(merged.body.editableUntil), h.clock.now + EDIT_WINDOW_MS);
  assert.match(merged.body.editableUntil, /\+04:00$/);
  assert.ok(!('receivedAt' in merged.body.report), 'the other report\'s arrival is not shown');
  assert.ok(!('withdrawn' in merged.body));
});

test('DELETE on the merged id takes back only this driver\'s confirmation', async () => {
  const h = makeHarness({ now: NOW });
  const first = await post(h, 'u_a');
  const id = first.body.report.id;
  h.clock.now += 10 * M;
  const merged = await nearby(h, 'u_b', 'c_bbbbbbbb');
  assert.equal(merged.body.report.confirmations, 1);
  assert.ok(Date.parse(merged.body.report.expiresAt) > Date.parse(first.body.report.expiresAt), 'the merge extended the life');
  const pushes = h.push.sent.length;

  h.clock.now += 30 * S;
  const r = await del(h, 'u_b', id);
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, { ok: true, withdrawn: true });
  const stored = await h.store.getReport(id);
  assert.equal(stored.status, 'published', 'the other driver\'s report stays');
  assert.equal(stored.endedBy, undefined);
  assert.equal(stored.confirmations, 0);
  assert.equal(stored.lastConfirmedAt, null);
  assert.equal(stored.expiresAt, Date.parse(first.body.report.expiresAt), 'the life extension is undone');
  assert.deepEqual(await h.store.votesFor(id), []);
  assert.deepEqual(await listed(h), [id]);
  await h.app.settle();
  assert.equal(h.push.sent.length, pushes, 'nothing pushed');

  assert.deepEqual((await del(h, 'u_b', id)).body, { ok: true, withdrawn: true }, 'a second DELETE is the same 200');
  assert.equal((await del(h, 'u_c', id)).body.error, 'not_report_owner', 'never confirmed it');

  const retry = await nearby(h, 'u_b', 'c_bbbbbbbb');
  assert.equal(retry.status, 200);
  assert.equal(retry.body.merged, true);
  assert.equal(retry.body.withdrawn, true);
  assert.equal(retry.body.report.confirmations, 0, 'a retry is not counted again');
  assert.deepEqual(await h.store.votesFor(id), []);
});

test('the merge window runs from the merge\'s own arrival', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  h.clock.now += 50 * S;
  await nearby(h, 'u_b', 'c_bbbbbbbb');
  h.clock.now += 50 * S;
  assert.equal((await del(h, 'u_b', id)).status, 200, '100 s after the first report, 50 s after the merge');

  await nearby(h, 'u_c', 'c_cccccccc');
  h.clock.now += EDIT_WINDOW_MS + S;
  const late = await del(h, 'u_c', id);
  assert.equal(late.status, 409);
  assert.equal(late.body.error, 'edit_window_closed');
  assert.equal((await h.store.getReport(id)).confirmations, 1);
});

test('a later confirmation by someone else keeps its own life extension', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  h.clock.now += 10 * M;
  await nearby(h, 'u_b', 'c_bbbbbbbb');
  h.clock.now += 20 * S;
  const still = await vote(h, 'u_c', id, 'still_there');
  const extended = Date.parse(still.body.report.expiresAt);
  h.clock.now += 10 * S;
  await del(h, 'u_b', id);
  const stored = await h.store.getReport(id);
  assert.equal(stored.confirmations, 1);
  assert.equal(stored.expiresAt, extended);
  assert.equal(stored.lastConfirmedAt, NOW + 10 * M + 20 * S, "the vote counts from its arrival");
});

test('a merge withdrawn takes back the gone contradictions it made, not others', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  await vote(h, 'u_troll', id, 'gone');
  h.clock.now += 10 * S;
  await nearby(h, 'u_b', 'c_bbbbbbbb');
  assert.equal((await h.store.getAccount('u_troll')).goneContradicted, 1);
  await del(h, 'u_b', id);
  assert.equal((await h.store.getAccount('u_troll')).goneContradicted, 0);
  assert.equal((await h.store.votesFor(id)).find((v) => v.uid === 'u_troll').contradicted, false);

  // With another still_there after the gone vote, the contradiction stands.
  const h2 = makeHarness({ now: NOW });
  const id2 = (await post(h2, 'u_a')).body.report.id;
  await vote(h2, 'u_troll', id2, 'gone');
  h2.clock.now += 5 * S;
  await vote(h2, 'u_c', id2, 'still_there');
  h2.clock.now += 5 * S;
  await nearby(h2, 'u_b', 'c_bbbbbbbb');
  await del(h2, 'u_b', id2);
  assert.equal((await h2.store.getAccount('u_troll')).goneContradicted, 1);
});

test('a routable report losing a withdrawn confirmation leaves the closures at once', async () => {
  const h = makeHarness({ now: NOW });
  for (const uid of ['u_a', 'u_b', 'u_c']) await established(h.store, uid);
  const id = (await post(h, 'u_a', { type: 'closure' })).body.report.id;
  await nearby(h, 'u_b', 'c_bbbbbbbb', { type: 'closure' });
  await nearby(h, 'u_c', 'c_cccccccc', { type: 'closure' }, 40);
  assert.equal((await h.store.getReport(id)).routable, true, 'two confirmations pass the routing gate');
  assert.deepEqual(features(await h.call('GET', '/v1/closures.geojson')), [id]);
  h.clock.now += 10 * S;
  await del(h, 'u_c', id);
  await del(h, 'u_b', id);
  assert.equal((await h.store.getReport(id)).routable, false);
  assert.deepEqual(features(await h.call('GET', '/v1/closures.geojson')), [], 'no wait for the cache');
});

test('a merged confirmation on a report that has since ended is 409 report_not_active', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  await nearby(h, 'u_b', 'c_bbbbbbbb');
  const stored = await h.store.getReport(id);
  await h.store.putReport({ ...stored, status: 'removed', expiresAt: h.clock.now });
  h.clock.now += 10 * S;
  const r = await del(h, 'u_b', id);
  assert.equal(r.status, 409);
  assert.equal(r.body.error, 'report_not_active');
});

test('DELETE is listed in CORS and counted in the per-account and per-IP buckets', async () => {
  const h = makeHarness({ now: NOW, rateLimits: true, limits: { account: { capacity: 2, refillPerSec: 0.01 } } });
  const o = await h.call('OPTIONS', '/v1/reports/r_x', { appCheck: false, headers: { origin: 'https://map.example.org' } });
  assert.match(o.headers.get('access-control-allow-methods'), /DELETE/);
  const id = (await post(h, 'u_a')).body.report.id;
  assert.equal((await del(h, 'u_a', id)).status, 200);
  const limited = await del(h, 'u_a', id);
  assert.equal(limited.status, 429);
  assert.equal(limited.body.error, 'rate_limited');

  const ip = makeHarness({ now: NOW, rateLimits: true, limits: { ipWrite: { capacity: 2, refillPerSec: 0.01 } } });
  const id2 = (await post(ip, 'u_a')).body.report.id;
  assert.equal((await del(ip, 'u_a', id2)).status, 200);
  const blocked = await del(ip, 'u_a', id2);
  assert.equal(blocked.status, 429);
  assert.equal(blocked.body.error, 'rate_limited');
});
