// Reports made with no signal and sent later from the app's queue: the report
// time is the fix time, and the report counts as long as its life has not ended.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, body, iso, offset } from './helpers.js';
import { muTime } from '../src/lib/time.js';
import { UPLOAD_HOURLY_CAP } from '../src/reports/abuse.js';

const M = 60_000;
const H = 60 * M;
const D = 24 * H;
const fixAt = (p, at) => ({ lat: p.lat, lng: p.lng, accuracyM: 8, speedKph: 30, at: iso(at) });
const queued = (at, over = {}) => body({ fix: fixAt(PAILLES_M1, at), ...over });
const post = (h, uid, b) => h.call('POST', '/v1/reports', { uid, body: b });

test('a jam made 20 min ago is accepted and lives 30 min from then', async () => {
  const h = makeHarness({ now: NOW });
  const made = NOW - 20 * M;
  const r = await post(h, 'u_a', queued(made));
  assert.equal(r.status, 201);
  assert.equal(r.body.report.createdAt, muTime(made));
  assert.equal(r.body.report.expiresAt, muTime(made + 30 * M));
  const stored = await h.store.getReport(r.body.report.id);
  assert.equal(stored.createdAt, made);
  assert.equal(stored.publishedAt, NOW, 'published when it arrived');
});

test('a jam made 6 h ago is refused as too old', async () => {
  const h = makeHarness({ now: NOW });
  const r = await post(h, 'u_a', queued(NOW - 6 * H));
  assert.equal(r.status, 422);
  assert.equal(r.body.error, 'report_too_old');
  const edge = await post(h, 'u_a', queued(NOW - 30 * M, { clientId: 'c_edge0001' }));
  assert.equal(edge.body.error, 'report_too_old', 'its life ended exactly now');
});

test('a closure with an end time is accepted 23 h late and refused 25 h late', async () => {
  const h = makeHarness({ now: NOW });
  const until = iso(NOW + 2 * H);
  const closure = (at, clientId) => queued(at, { type: 'closure', subtype: 'closed', until, clientId });
  const ok = await post(h, 'u_a', closure(NOW - 23 * H, 'c_close001'));
  assert.equal(ok.status, 201);
  assert.equal(ok.body.report.createdAt, muTime(NOW - 23 * H));
  assert.equal(ok.body.report.expiresAt, muTime(NOW + 2 * H));

  const late = await post(h, 'u_b', closure(NOW - 25 * H, 'c_close002'));
  assert.equal(late.status, 422);
  assert.equal(late.body.error, 'report_too_old');

  const noEnd = await post(h, 'u_c', queued(NOW - 23 * H, { type: 'closure', subtype: 'closed', clientId: 'c_close003' }));
  assert.equal(noEnd.body.error, 'report_too_old', 'without until a closure lives 6 h');
});

test('a fix in the future is refused', async () => {
  const h = makeHarness({ now: NOW });
  const r = await post(h, 'u_a', queued(NOW + 2 * M));
  assert.equal(r.status, 400);
  assert.equal(r.body.error, 'stale_fix');
  const drift = await post(h, 'u_a', queued(NOW + 20_000, { clientId: 'c_drift001' }));
  assert.equal(drift.status, 201);
  assert.equal(drift.body.report.createdAt, muTime(NOW), 'never later than its arrival');
});

test('a retried upload still returns the original report after its life', async () => {
  const h = makeHarness({ now: NOW });
  const b = queued(NOW - 20 * M);
  const first = await post(h, 'u_a', b);
  h.clock.now += H;
  const again = await post(h, 'u_a', b);
  assert.equal(again.status, 201);
  assert.equal(again.body.report.id, first.body.report.id);
  assert.equal(again.body.report.createdAt, first.body.report.createdAt);
});

test('a late report merges into a report it could have seen, from its own time', async () => {
  const h = makeHarness({ now: NOW });
  const live = await post(h, 'u_a', body());
  h.clock.now = NOW + 20 * M;
  const near = offset(PAILLES_M1, -50);
  const late = await post(h, 'u_b', body({ ...near, clientId: 'c_late0001', fix: fixAt(near, NOW + 5 * M) }));
  assert.equal(late.status, 200);
  assert.equal(late.body.merged, true);
  assert.equal(late.body.report.id, live.body.report.id);
  assert.equal(late.body.report.confirmations, 1);
  assert.equal(late.body.report.lastConfirmedAt, muTime(NOW + 5 * M));
  assert.equal(late.body.report.expiresAt, muTime(NOW + 35 * M), 'one life from when it was seen, not from arrival');
  const [vote] = await h.store.votesFor(live.body.report.id);
  assert.equal(vote.at, NOW + 5 * M);
});

test('a late report whose match has ended stands on its own', async () => {
  const h = makeHarness({ now: NOW });
  const live = await post(h, 'u_a', body());
  h.clock.now = NOW + 40 * M; // the first jam ended at NOW + 30 min
  const r = await post(h, 'u_b', queued(NOW + 25 * M, { clientId: 'c_late0002' }));
  assert.equal(r.status, 201);
  assert.equal(r.body.merged, false);
  assert.notEqual(r.body.report.id, live.body.report.id);
  assert.equal(r.body.report.expiresAt, muTime(NOW + 55 * M));
});

test('cooldowns use report time: a queued report is judged against its own moment', async () => {
  const h = makeHarness({ now: NOW });
  const far = offset(PAILLES_M1, -3000);
  assert.equal((await post(h, 'u_a', body())).status, 201);
  const earlier = await post(h, 'u_a', body({ ...far, clientId: 'c_queue001', fix: fixAt(far, NOW - 10 * M) }));
  assert.equal(earlier.status, 201, 'made 10 min before the live one');
  const clash = await post(h, 'u_a', body({ ...far, clientId: 'c_queue002', fix: fixAt(far, NOW - 11 * M) }));
  assert.equal(clash.status, 429);
  assert.equal(clash.body.error, 'report_cooldown');
});

test('uploads are capped per hour of arrival', async () => {
  const h = makeHarness({ now: NOW });
  const uploads = Array.from({ length: UPLOAD_HOURLY_CAP }, (_, i) => NOW - 30 * M + i * 1000);
  await h.store.putAccount({ uid: 'u_a', createdAt: NOW - 10 * D, published: 3, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: uploads });
  const r = await post(h, 'u_a', queued(NOW - 20 * H, { type: 'camera', subtype: 'fixed' }));
  assert.equal(r.status, 429);
  assert.equal(r.body.error, 'rate_limited');
  assert.equal(Number(r.headers.get('retry-after')), 30 * 60);
});

test('a late report with under 5 min left is not pushed', async () => {
  const h = makeHarness({ now: NOW });
  const short = await post(h, 'u_a', queued(NOW - 27 * M));
  assert.equal(short.status, 201);
  assert.equal(short.body.report.status, 'published');
  await h.app.settle();
  assert.equal(h.push.sent.length, 0);

  const far = offset(PAILLES_M1, -3000);
  await post(h, 'u_b', body({ ...far, clientId: 'c_push0001', fix: fixAt(far, NOW - 20 * M) }));
  await h.app.settle();
  assert.ok(h.push.sent.length > 0, 'ten minutes left is still worth an alert');
});
