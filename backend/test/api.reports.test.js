import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, body, iso, offset } from './helpers.js';
import { encodePolyline6 } from '../src/alerts/route.js';
import { muTime } from '../src/lib/time.js';

const M = 60_000;
const D = 24 * 3600_000;
const fixAt = (p, at) => ({ lat: p.lat, lng: p.lng, accuracyM: 8, speedKph: 30, at: iso(at) });
const established = (store, uid) => store.putAccount({ uid, createdAt: NOW - 10 * D, published: 3, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });

test('health', async () => {
  const h = makeHarness({ now: NOW });
  const r = await h.call('GET', '/v1/health');
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, { ok: true, version: '0.3.0' });
  assert.equal(r.headers.get('x-content-type-options'), 'nosniff');
  assert.equal(r.headers.get('access-control-allow-origin'), '*');
  const head = await h.call('HEAD', '/v1/health');
  assert.equal(head.status, 200);
  assert.equal(head.text, '');
});

test('unknown route is 404, wrong method 405, preflight 204', async () => {
  const h = makeHarness({ now: NOW });
  assert.equal((await h.call('GET', '/v1/nope')).body.error, 'not_found');
  const m = await h.call('DELETE', '/v1/reports');
  assert.equal(m.status, 405);
  assert.equal(m.body.error, 'method_not_allowed');
  assert.equal(typeof m.body.message, 'string');
  const o = await h.call('OPTIONS', '/v1/reports', { appCheck: false, headers: { origin: 'https://map.example.org' } });
  assert.equal(o.status, 204);
  assert.match(o.headers.get('access-control-allow-headers'), /x-firebase-appcheck/);
});

test('CORS allows only listed origins when a list is set', async () => {
  const h = makeHarness({ now: NOW, config: { allowedOrigins: ['https://map.example.org'] } });
  const ok = await h.call('GET', '/v1/health', { headers: { origin: 'https://map.example.org' } });
  assert.equal(ok.headers.get('access-control-allow-origin'), 'https://map.example.org');
  const no = await h.call('GET', '/v1/health', { headers: { origin: 'https://evil.example' } });
  assert.equal(no.headers.get('access-control-allow-origin'), null);
});

test('create report: published, listed in the box, pushed to nearby cells', async () => {
  const h = makeHarness({ now: NOW });
  const r = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  assert.equal(r.status, 201);
  assert.equal(r.body.ok, true);
  assert.equal(r.body.merged, false);
  assert.equal(r.body.report.status, 'published');
  assert.equal(r.body.report.type, 'jam');
  assert.deepEqual(r.body.report.text, { en: 'Heavy traffic jam', fr: 'Embouteillage important' });
  assert.ok(!('uid' in r.body.report) && !('clientId' in r.body.report));

  const list = await h.call('GET', '/v1/reports?bbox=57.4,-20.3,57.6,-20.1', { appCheck: false });
  assert.equal(list.status, 200);
  assert.equal(list.headers.get('cache-control'), 'public, max-age=15, s-maxage=15');
  assert.deepEqual(list.body.reports.map((x) => x.id), [r.body.report.id]);

  await h.app.settle();
  assert.ok(h.push.sent.length >= 2, 'one send per language at least');
  const langs = new Set(h.push.sent.map((m) => (m.message.topic ?? m.message.condition).match(/_(en|fr)'?/)[1]));
  assert.deepEqual([...langs].sort(), ['en', 'fr']);
  assert.ok(h.push.sent.every((m) => m.message.data.id === r.body.report.id));
});

test('create report needs a token and App Check', async () => {
  const h = makeHarness({ now: NOW });
  const a = await h.call('POST', '/v1/reports', { body: body() });
  assert.equal(a.status, 401);
  assert.equal(a.body.error, 'unauthenticated');
  const b = await h.call('POST', '/v1/reports', { uid: 'u_a', appCheck: false, body: body() });
  assert.equal(b.body.error, 'app_check_failed');
  const c = await h.call('POST', '/v1/reports', { uid: 'u_a', appCheck: 'forged', body: body() });
  assert.equal(c.status, 401);
});

test('create report validation and fix errors use stable codes', async () => {
  const h = makeHarness({ now: NOW });
  const cases = [
    [body({ type: 'ufo' }), 'invalid_type'],
    [body({ clientId: 'x' }), 'invalid_client_id'],
    [body({ fix: { ...body().fix, at: iso(NOW + M) } }), 'stale_fix'],
    [body({ ...offset(PAILLES_M1, 2000) }), 'too_far_from_fix'],
    [body({ lat: -21.1151, lng: 55.5364, fix: { ...body().fix, lat: -21.1151, lng: 55.5364 } }), 'out_of_area'],
  ];
  for (const [b, code] of cases) {
    const r = await h.call('POST', '/v1/reports', { uid: 'u_a', body: b });
    assert.equal(r.status, 400, code);
    assert.equal(r.body.error, code);
  }
  const j = await h.call('POST', '/v1/reports', { uid: 'u_a', body: '{nope' });
  assert.equal(j.body.error, 'invalid_json');
  const big = await h.call('POST', '/v1/reports', { uid: 'u_a', body: JSON.stringify({ pad: 'x'.repeat(33 * 1024) }) });
  assert.equal(big.status, 413);
  assert.equal(big.body.error, 'payload_too_large');
});

test('a retried upload returns the original report, even with a stale fix', async () => {
  const h = makeHarness({ now: NOW });
  const first = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  h.clock.now += 10 * M;
  const again = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  assert.equal(again.status, 201);
  assert.equal(again.body.report.id, first.body.report.id);
  const other = await h.call('POST', '/v1/reports', { uid: 'u_b', body: body({ fix: fixAt(PAILLES_M1, h.clock.now - 1000) }) });
  assert.notEqual(other.body.report.id, undefined);
});

test('same type again too soon is refused with Retry-After', async () => {
  const h = makeHarness({ now: NOW });
  await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  const far = offset(PAILLES_M1, -3000);
  const r = await h.call('POST', '/v1/reports', {
    uid: 'u_a',
    body: body({ ...far, clientId: 'c_second01', fix: fixAt(far, NOW - 1000) }),
  });
  assert.equal(r.status, 429);
  assert.equal(r.body.error, 'report_cooldown');
  assert.ok(Number(r.headers.get('retry-after')) > 0);
});

test('a second report nearby is merged as a confirmation', async () => {
  const h = makeHarness({ now: NOW });
  const first = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  h.clock.now += M;
  const near = offset(PAILLES_M1, -50);
  const second = await h.call('POST', '/v1/reports', { uid: 'u_b', body: body({ ...near, clientId: 'c_bbbbbbbb', fix: fixAt(near, h.clock.now - 1000) }) });
  assert.equal(second.status, 200);
  assert.equal(second.body.merged, true);
  assert.equal(second.body.report.id, first.body.report.id);
  assert.equal(second.body.report.confirmations, 1);
  const votes = await h.store.votesFor(first.body.report.id);
  assert.deepEqual(votes.map((v) => [v.uid, v.kind]), [['u_b', 'still_there']]);
  const replay = await h.call('POST', '/v1/reports', { uid: 'u_b', body: body({ ...near, clientId: 'c_bbbbbbbb', fix: fixAt(near, NOW - 5 * M) }) });
  assert.equal(replay.status, 200);
  assert.equal(replay.body.merged, true);
  assert.equal(replay.body.report.confirmations, 1, 'not counted twice');
});

test('votes: errors, still_there extends, two gone votes remove', async () => {
  const h = makeHarness({ now: NOW });
  const { body: created } = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  const id = created.report.id;
  const vote = (uid, kind, p = PAILLES_M1) => h.call('POST', `/v1/reports/${id}/votes`, { uid, body: { vote: kind, fix: fixAt(p, h.clock.now - 1000) } });

  assert.equal((await h.call('POST', '/v1/reports/r_missing/votes', { uid: 'u_b', body: { vote: 'gone', fix: fixAt(PAILLES_M1, NOW) } })).status, 404);
  assert.equal((await h.call('POST', `/v1/reports/${id}/votes`, { uid: 'u_b', body: { vote: 'maybe' } })).body.error, 'invalid_vote');
  assert.equal((await vote('u_b', 'gone', offset(PAILLES_M1, 3000))).body.error, 'too_far_from_fix');

  h.clock.now += 10 * M;
  const still = await vote('u_c', 'still_there');
  assert.equal(still.status, 200);
  assert.equal(still.body.report.confirmations, 1);
  assert.ok(Date.parse(still.body.report.expiresAt) > Date.parse(created.report.expiresAt));

  await established(h.store, 'u_d');
  await established(h.store, 'u_e');
  h.clock.now += M;
  const g1 = await vote('u_d', 'gone');
  assert.equal(g1.body.report.id, id);
  const g2 = await vote('u_e', 'gone');
  assert.deepEqual(g2.body, { ok: true, removed: true });

  const stored = await h.store.getReport(id);
  assert.equal(stored.status, 'removed');
  assert.equal(stored.endedAt, h.clock.now);
  assert.equal((await h.store.getAccount('u_a')).rejected, 1);
  assert.equal((await h.store.getAccount('u_d')).gone, 1);
  const late = await vote('u_f', 'still_there');
  assert.equal(late.status, 409);
  assert.equal(late.body.error, 'report_not_active');
});

test('a gone vote later contradicted counts against the voter', async () => {
  const h = makeHarness({ now: NOW });
  const { body: created } = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  const id = created.report.id;
  const vote = (uid, kind) => h.call('POST', `/v1/reports/${id}/votes`, { uid, body: { vote: kind, fix: fixAt(PAILLES_M1, h.clock.now - 1000) } });
  await vote('u_troll', 'gone');
  h.clock.now += M;
  await vote('u_c', 'still_there');
  await vote('u_d', 'still_there');
  const troll = await h.store.getAccount('u_troll');
  assert.equal(troll.gone, 1);
  assert.equal(troll.goneContradicted, 1, 'once, not once per confirmation');
});

test('bbox is required and limited to 0.5 degrees', async () => {
  const h = makeHarness({ now: NOW });
  for (const q of ['', '?bbox=1,2,3', '?bbox=57,-21,58,-20', '?bbox=57.6,-20.3,57.4,-20.1', '?bbox=a,b,c,d']) {
    const r = await h.call('GET', `/v1/reports${q}`);
    assert.equal(r.status, 400, q);
    assert.equal(r.body.error, 'invalid_bbox');
  }
  const outside = await h.call('GET', '/v1/reports?bbox=10,10,10.2,10.2');
  assert.deepEqual(outside.body.reports, []);
});

test('along-route lists reports in route order with distanceAlongM', async () => {
  const h = makeHarness({ now: NOW });
  const a = PAILLES_M1;
  const b = offset(PAILLES_M1, -1500);
  await h.call('POST', '/v1/reports', { uid: 'u_a', body: body({ ...b, clientId: 'c_aaaaaaaa', fix: fixAt(b, NOW - 1000) }) });
  await h.call('POST', '/v1/reports', { uid: 'u_b', body: body({ ...a, clientId: 'c_bbbbbbbb' }) });
  const route = encodePolyline6([offset(a, 200), offset(b, -200)]); // heading south, like the reports
  const r = await h.call('POST', '/v1/reports/along-route', { body: { polyline6: route, bufferM: 60 } });
  assert.equal(r.status, 200);
  assert.equal(r.body.reports.length, 2);
  assert.ok(r.body.reports[0].distanceAlongM < r.body.reports[1].distanceAlongM);
  const back = await h.call('POST', '/v1/reports/along-route', { body: { polyline6: encodePolyline6([offset(b, -200), offset(a, 200)]) } });
  assert.equal(back.body.reports.length, 0, 'other carriageway');
  assert.equal((await h.call('POST', '/v1/reports/along-route', { body: { polyline6: '??' } })).body.error, 'invalid_polyline');
  assert.equal((await h.call('POST', '/v1/reports/along-route', { body: { polyline6: route, bufferM: 900 } })).body.error, 'invalid_buffer');
});

test('per-IP and per-account limits return 429 with Retry-After', async () => {
  const h = makeHarness({ now: NOW, rateLimits: true, limits: { ipRead: { capacity: 2, refillPerSec: 0.1 }, account: { capacity: 1, refillPerSec: 0.01 } } });
  await h.call('GET', '/v1/health');
  await h.call('GET', '/v1/health');
  const r = await h.call('GET', '/v1/health');
  assert.equal(r.status, 429);
  assert.equal(r.body.error, 'rate_limited');
  assert.ok(Number(r.headers.get('retry-after')) >= 1);
  await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  const second = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body({ clientId: 'c_other000' }) });
  assert.equal(second.status, 429);
  assert.equal(second.body.error, 'rate_limited');
});

test('a low-trust account goes to the admin queue; review publishes or rejects', async () => {
  const h = makeHarness({ now: NOW });
  await h.store.putAccount({ uid: 'u_bad', createdAt: NOW, published: 0, rejected: 5, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });
  const r = await h.call('POST', '/v1/reports', { uid: 'u_bad', body: body() });
  assert.equal(r.body.report.status, 'pending');
  const listed = await h.call('GET', '/v1/reports?bbox=57.4,-20.3,57.6,-20.1');
  assert.deepEqual(listed.body.reports, []);

  assert.equal((await h.call('GET', '/v1/admin/queue', { uid: 'u_x' })).body.error, 'admin_required');
  assert.equal((await h.call('GET', '/v1/admin/queue', { uid: 'u_x', admin: true })).body.error, 'second_factor_required');
  const q = await h.call('GET', '/v1/admin/queue', { uid: 'u_x', admin: true, mfa: true });
  assert.equal(q.status, 200);
  assert.deepEqual(q.body.reports.map((x) => x.id), [r.body.report.id]);
  assert.ok(!('uid' in q.body.reports[0]));

  const review = (decision, id = r.body.report.id) => h.call('POST', `/v1/admin/reports/${id}/review`, { uid: 'u_x', admin: true, mfa: true, body: { decision } });
  assert.equal((await review('maybe')).body.error, 'invalid_decision');
  const pub = await review('publish');
  assert.equal(pub.body.report.status, 'published');
  await h.app.settle();
  assert.ok(h.push.sent.length > 0);
  assert.equal((await review('publish')).body.error, 'not_reviewable');
  const rej = await review('reject');
  assert.equal(rej.body.report.status, 'rejected');
  assert.equal((await h.store.getAccount('u_bad')).rejected, 6);
  const cap = await h.call('GET', `/v1/cap/${r.body.report.id}.xml`);
  assert.match(cap.text, /<msgType>Cancel<\/msgType>/);
});

test('a duplicate is not merged across directions or types', async () => {
  const h = makeHarness({ now: NOW });
  await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  const other = await h.call('POST', '/v1/reports', { uid: 'u_b', body: body({ heading: 0, clientId: 'c_oppos001' }) });
  assert.equal(other.status, 201);
  const acc = await h.call('POST', '/v1/reports', { uid: 'u_c', body: body({ type: 'accident', subtype: 'minor', clientId: 'c_accident' }) });
  assert.equal(acc.status, 201);
});

test('429 replies carry retryAt, the Mauritius time the block lifts', async () => {
  const h = makeHarness({ now: NOW + 400, rateLimits: true, limits: { ipRead: { capacity: 1, refillPerSec: 0.1 } } });
  await h.call('GET', '/v1/health');
  const limited = await h.call('GET', '/v1/health');
  assert.equal(limited.status, 429);
  assert.equal(limited.body.error, 'rate_limited');
  const wait = Number(limited.headers.get('retry-after'));
  assert.equal(wait, 10);
  // Arrival 08:00:00.400 plus 10 s, rounded up to the next second.
  assert.equal(limited.body.retryAt, '2026-12-30T08:00:11+04:00');
  assert.deepEqual(Object.keys(limited.body).sort(), ['error', 'message', 'ok', 'retryAt']);

  const c = makeHarness({ now: NOW });
  await c.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  const far = offset(PAILLES_M1, -3000);
  const cool = await c.call('POST', '/v1/reports', { uid: 'u_a', body: body({ ...far, clientId: 'c_second01', fix: fixAt(far, NOW - 1000) }) });
  assert.equal(cool.body.error, 'report_cooldown');
  const s = Number(cool.headers.get('retry-after'));
  assert.equal(cool.body.retryAt, muTime(NOW + s * 1000));
  assert.match(cool.body.retryAt, /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\+04:00$/);
});

test('405 lists the allowed methods in Allow', async () => {
  const h = makeHarness({ now: NOW });
  const r = await h.call('GET', '/v1/reports/r_abc');
  assert.equal(r.status, 405);
  assert.equal(r.body.error, 'method_not_allowed');
  assert.equal(r.headers.get('allow'), 'DELETE, OPTIONS, PATCH');
  const list = await h.call('DELETE', '/v1/reports');
  assert.match(list.headers.get('allow'), /GET/);
  assert.match(list.headers.get('allow'), /HEAD/);
  assert.match(list.headers.get('allow'), /POST/);
});
