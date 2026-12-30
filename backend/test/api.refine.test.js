// PATCH /v1/reports/{id}: the reporter refines a report sent on the first tap.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, PHOENIX, body, iso, offset } from './helpers.js';
import { encodePolyline6 } from '../src/alerts/route.js';
import { EDIT_WINDOW_MS } from '../src/api/reports.js';

const S = 1000;
const M = 60_000;
const D = 24 * 3600_000;
const fixAt = (p, at) => ({ lat: p.lat, lng: p.lng, accuracyM: 8, speedKph: 30, at: iso(at) });
const established = (store, uid) =>
  store.putAccount({ uid, createdAt: NOW - 10 * D, published: 3, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });

const post = (h, uid, over = {}) => h.call('POST', '/v1/reports', { uid, body: body({ subtype: null, ...over }) });
const patch = (h, uid, id, b) => h.call('PATCH', `/v1/reports/${id}`, { uid, body: b });
/** A second report of the same thing a few metres away, from another account, sent now. */
const nearby = (h, uid, over, clientId, north = -30) => {
  const p = offset(over.lat != null ? over : PAILLES_M1, north);
  return post(h, uid, { ...over, ...p, clientId, fix: fixAt(p, h.clock.now - S) });
};
const pushedFor = async (h, id) => {
  await h.app.settle();
  return h.push.sent.filter((m) => m.message.data?.id === id).length;
};

test('the reporter sets the subtype within 60 s; the text and stored report follow', async () => {
  const h = makeHarness({ now: NOW });
  const r = await post(h, 'u_a');
  const id = r.body.report.id;
  assert.equal(r.body.report.subtype, null);
  h.clock.now += 20 * S;
  const p = await patch(h, 'u_a', id, { subtype: 'standstill' });
  assert.equal(p.status, 200);
  assert.equal(p.body.changed, true);
  assert.equal(p.body.report.subtype, 'standstill');
  assert.equal(p.body.report.status, 'published');
  assert.deepEqual(p.body.report.text, { en: 'Traffic at a standstill', fr: 'Circulation à l’arrêt' });
  assert.equal(p.body.report.expiresAt, r.body.report.expiresAt, 'a jam keeps the type life');
  assert.equal((await h.store.getReport(id)).subtype, 'standstill');

  // Several changes inside the window: the driver tapped the wrong chip.
  h.clock.now += 20 * S;
  assert.equal((await patch(h, 'u_a', id, { subtype: 'moderate' })).body.report.subtype, 'moderate');
  // The window runs from arrival and does not restart.
  h.clock.now = NOW + EDIT_WINDOW_MS + S;
  const late = await patch(h, 'u_a', id, { subtype: 'heavy' });
  assert.equal(late.status, 409);
  assert.equal(late.body.error, 'edit_window_closed');
});

test('the same values again are 200 with changed false, even after the window', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  await patch(h, 'u_a', id, { subtype: 'heavy' });
  const again = await patch(h, 'u_a', id, { subtype: 'heavy' });
  assert.equal(again.status, 200);
  assert.equal(again.body.changed, false);
  h.clock.now += 10 * M;
  const retry = await patch(h, 'u_a', id, { subtype: 'heavy' });
  assert.equal(retry.status, 200);
  assert.equal(retry.body.changed, false);
  assert.equal(retry.body.report.subtype, 'heavy');
});

test('the window is from arrival, not from the fix time of a queued report', async () => {
  const h = makeHarness({ now: NOW });
  const queued = await post(h, 'u_a', { fix: fixAt(PAILLES_M1, NOW - 20 * M) });
  assert.equal(queued.status, 201);
  assert.equal(queued.body.report.createdAt, '2026-12-30T07:40:00+04:00');
  h.clock.now += 30 * S;
  const p = await patch(h, 'u_a', queued.body.report.id, { subtype: 'heavy' });
  assert.equal(p.status, 200);
  assert.equal(p.body.changed, true);
});

test('someone else, or no such report: the same 404 not_report_owner', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  const other = await patch(h, 'u_b', id, { subtype: 'heavy' });
  const none = await patch(h, 'u_b', 'r_doesnotexist', { subtype: 'heavy' });
  assert.equal(other.status, 404);
  assert.equal(none.status, 404);
  assert.deepEqual(other.body, none.body);
  assert.equal(other.body.error, 'not_report_owner');
  // Checked before the body, so a bad body tells a stranger nothing either.
  assert.equal((await patch(h, 'u_b', id, { subtype: 'gridlock' })).body.error, 'not_report_owner');
  assert.equal((await patch(h, 'u_a', 'bad%20id', { subtype: 'heavy' })).body.error, 'invalid_id');
  assert.equal((await h.call('PATCH', `/v1/reports/${id}`, { body: { subtype: 'heavy' } })).body.error, 'unauthenticated');

  const stored = await h.store.getReport(id);
  await h.store.putReport({ ...stored, status: 'rejected' });
  assert.equal((await patch(h, 'u_a', id, { subtype: 'heavy' })).body.error, 'not_report_owner');
});

test('a merged report belongs to the report it confirmed', async () => {
  const h = makeHarness({ now: NOW });
  const first = await post(h, 'u_a');
  const merged = await nearby(h, 'u_b', {}, 'c_bbbbbbbb');
  assert.equal(merged.body.merged, true);
  assert.equal((await patch(h, 'u_b', merged.body.report.id, { subtype: 'heavy' })).body.error, 'not_report_owner');
  assert.equal((await patch(h, 'u_a', first.body.report.id, { subtype: 'heavy' })).status, 200, 'a change of degree keeps confirmations');
});

test('body errors: invalid_subtype and invalid_side', async () => {
  const h = makeHarness({ now: NOW });
  const jam = (await post(h, 'u_a')).body.report.id;
  const police = (await post(h, 'u_b', { type: 'police', clientId: 'c_police01' })).body.report.id;
  for (const [id, b, code] of [
    [jam, { subtype: 'gridlock' }, 'invalid_subtype'],
    [jam, { subtype: null }, 'invalid_subtype'],
    [jam, { subtype: 7 }, 'invalid_subtype'],
    [jam, {}, 'invalid_subtype'],
    [jam, [], 'invalid_subtype'],
    [jam, { side: 'other_side' }, 'invalid_side'],
    [police, { side: 'up' }, 'invalid_side'],
    [police, { subtype: 'heavy' }, 'invalid_subtype'],
  ]) {
    const r = await patch(h, id === jam ? 'u_a' : 'u_b', id, b);
    assert.equal(r.status, 400, JSON.stringify(b));
    assert.equal(r.body.error, code, JSON.stringify(b));
  }
  assert.equal((await patch(h, 'u_a', jam, '{nope')).body.error, 'invalid_json');
});

test('an ended or removed report is report_not_active', async () => {
  const h = makeHarness({ now: NOW });
  const id = (await post(h, 'u_a')).body.report.id;
  const stored = await h.store.getReport(id);
  await h.store.putReport({ ...stored, status: 'removed', expiresAt: NOW });
  h.clock.now += 10 * S;
  const r = await patch(h, 'u_a', id, { subtype: 'heavy' });
  assert.equal(r.status, 409);
  assert.equal(r.body.error, 'report_not_active');
});

test('a camera set to fixed lives 30 days and waits for confirmations; mobile stays 2 h', async () => {
  const h = makeHarness({ now: NOW });
  const cam = await post(h, 'u_a', { type: 'camera' });
  const id = cam.body.report.id;
  assert.equal(Date.parse(cam.body.report.expiresAt) - NOW + 2 * S, 2 * 3600_000);
  const listed = async () => (await h.call('GET', '/v1/reports?bbox=57.4,-20.3,57.6,-20.1')).body.reports.map((x) => x.id);
  assert.deepEqual(await listed(), [id], 'shown at once like a mobile check');

  h.clock.now += 15 * S;
  const fixed = await patch(h, 'u_a', id, { subtype: 'fixed' });
  assert.equal(fixed.status, 200);
  assert.equal(Date.parse(fixed.body.report.expiresAt), NOW - 2 * S + 30 * D);
  assert.equal(fixed.body.report.awaitingConfirmations, 3);
  assert.deepEqual(await listed(), [], 'held back until confirmed');
  assert.ok((await h.store.getReport(id)).shownAt != null, 'it was shown, so its end is still announced');

  h.clock.now += 15 * S;
  const back = await patch(h, 'u_a', id, { subtype: 'mobile' });
  assert.equal(Date.parse(back.body.report.expiresAt), NOW - 2 * S + 2 * 3600_000);
  assert.deepEqual(await listed(), [id]);
});

test('once another account confirmed it, a camera cannot change kind; a change of degree is fine', async () => {
  const h = makeHarness({ now: NOW });
  const cam = await post(h, 'u_a', { type: 'camera' });
  const id = cam.body.report.id;
  const merged = await nearby(h, 'u_b', { type: 'camera' }, 'c_camera02');
  assert.equal(merged.body.merged, true);
  assert.equal(merged.body.report.id, id);
  const toFixed = await patch(h, 'u_a', id, { subtype: 'fixed' });
  assert.equal(toFixed.status, 409);
  assert.equal(toFixed.body.error, 'edit_window_closed');
  // No subtype already behaves as a mobile check, so naming it is no change of kind.
  const toMobile = await patch(h, 'u_a', id, { subtype: 'mobile' });
  assert.equal(toMobile.status, 200);
  assert.equal(toMobile.body.report.confirmations, 1);
});

test('side: set within the window, refused once confirmed, and along-route follows it', async () => {
  const h = makeHarness({ now: NOW });
  const southbound = { ...PAILLES_M1, heading: 200 };
  const police = await post(h, 'u_a', { type: 'police', ...southbound });
  const id = police.body.report.id;
  assert.equal(police.body.report.side, 'my_side');
  const south = encodePolyline6([offset(PAILLES_M1, 400), offset(PAILLES_M1, -400)]);
  const north = encodePolyline6([offset(PAILLES_M1, -400, 20), offset(PAILLES_M1, 400, 20)]);
  const along = async (polyline6) => (await h.call('POST', '/v1/reports/along-route', { body: { polyline6 } })).body.reports.map((x) => x.id);
  assert.deepEqual(await along(south), [id]);
  assert.deepEqual(await along(north), []);

  const flipped = await patch(h, 'u_a', id, { side: 'other_side' });
  assert.equal(flipped.status, 200);
  assert.equal(flipped.body.report.side, 'other_side');
  assert.equal(flipped.body.report.heading, 200);
  assert.deepEqual(await along(south), []);
  assert.deepEqual(await along(north), [id]);
  assert.equal((await patch(h, 'u_a', id, { side: null })).body.report.side, 'my_side', 'null means my_side');

  const acc = await post(h, 'u_c', { type: 'accident', ...southbound, clientId: 'c_accide01' });
  const conf = await nearby(h, 'u_d', { type: 'accident', ...southbound }, 'c_accide02');
  assert.equal(conf.body.merged, true);
  const turn = await patch(h, 'u_c', acc.body.report.id, { side: 'other_side' });
  assert.equal(turn.status, 409);
  assert.equal(turn.body.error, 'edit_window_closed');
  const major = await patch(h, 'u_c', acc.body.report.id, { subtype: 'major' });
  assert.equal(major.status, 200);
  assert.equal(major.body.report.side, 'my_side');
});

test('a plain refinement is not pushed again; a rise in severity is', async () => {
  const h = makeHarness({ now: NOW });
  const jam = (await post(h, 'u_a')).body.report.id;
  const before = await pushedFor(h, jam);
  assert.ok(before > 0);
  await patch(h, 'u_a', jam, { subtype: 'heavy' });
  assert.equal(await pushedFor(h, jam), before, 'heavy after traffic jam is not news');

  const far = offset(PAILLES_M1, -3000);
  const acc = (await post(h, 'u_b', { type: 'accident', ...far, clientId: 'c_accide01', fix: fixAt(far, NOW - S) })).body.report.id;
  const accBefore = await pushedFor(h, acc);
  await patch(h, 'u_b', acc, { subtype: 'minor' });
  assert.equal(await pushedFor(h, acc), accBefore, 'minor is no more severe than an accident');
  await patch(h, 'u_b', acc, { subtype: 'major' });
  assert.ok((await pushedFor(h, acc)) > accBefore, 'major raises the severity');
});

test('a flood set to impassable can start routing: closures rebuilt at once and pushed', async () => {
  const h = makeHarness({ now: NOW });
  for (const uid of ['u_a', 'u_b', 'u_c']) await established(h.store, uid);
  const flood = { type: 'flood', ...PHOENIX, heading: null, fix: fixAt(PHOENIX, NOW - S) };
  const id = (await post(h, 'u_a', flood)).body.report.id;
  assert.equal((await nearby(h, 'u_b', flood, 'c_flood002')).body.merged, true);
  assert.equal((await nearby(h, 'u_c', flood, 'c_flood003', 40)).body.merged, true);
  assert.equal((await h.store.getReport(id)).routable, false, 'a flood with no subtype never routes');
  const empty = await h.call('GET', '/v1/closures.geojson');
  assert.deepEqual(empty.body.features ?? JSON.parse(empty.text).features, []);
  const before = await pushedFor(h, id);

  h.clock.now += 20 * S;
  const p = await patch(h, 'u_a', id, { subtype: 'impassable' });
  assert.equal(p.status, 200);
  assert.equal((await h.store.getReport(id)).routable, true);
  const closures = await h.call('GET', '/v1/closures.geojson');
  const features = (closures.body.features ?? JSON.parse(closures.text).features).map((f) => f.properties.id);
  assert.deepEqual(features, [id], 'no wait for the 90 s cache');
  assert.ok((await pushedFor(h, id)) > before);

  // Back to passable: out of routing straight away.
  h.clock.now += 10 * S;
  await patch(h, 'u_a', id, { subtype: 'passable' });
  assert.equal((await h.store.getReport(id)).routable, false);
  const after = await h.call('GET', '/v1/closures.geojson');
  assert.deepEqual((after.body.features ?? JSON.parse(after.text).features), []);
});

test('PATCH is listed in CORS and counted in the per-account bucket', async () => {
  const h = makeHarness({ now: NOW, rateLimits: true, limits: { account: { capacity: 2, refillPerSec: 0.01 } } });
  const o = await h.call('OPTIONS', '/v1/reports/r_x', { appCheck: false, headers: { origin: 'https://map.example.org' } });
  assert.match(o.headers.get('access-control-allow-methods'), /PATCH/);
  const id = (await post(h, 'u_a')).body.report.id;
  assert.equal((await patch(h, 'u_a', id, { subtype: 'heavy' })).status, 200);
  const limited = await patch(h, 'u_a', id, { subtype: 'standstill' });
  assert.equal(limited.status, 429);
  assert.equal(limited.body.error, 'rate_limited');
  assert.ok(limited.body.retryAt);
});

test('refine works the life out again from createdAt and the last confirmation', async () => {
  const { refine } = await import('../src/reports/lifecycle.js');
  const { validateRefinement } = await import('../src/reports/types.js');
  const base = { id: 'r_x', uid: 'u_a', type: 'camera', subtype: null, side: null, createdAt: NOW, expiresAt: NOW + 2 * 3600_000, lastConfirmedAt: null, until: null, status: 'published', establishedConfirmations: 0 };
  assert.equal(refine(base, { subtype: 'fixed', side: null }, NOW + S).expiresAt, NOW + 30 * D);
  const confirmed = { ...base, lastConfirmedAt: NOW + 50 * S, expiresAt: NOW + 50 * S + 2 * 3600_000 };
  assert.equal(refine(confirmed, { subtype: 'fixed', side: null }, NOW + M).expiresAt, NOW + 50 * S + 30 * D);
  const closure = { ...base, type: 'closure', until: NOW + 5 * 3600_000, expiresAt: NOW + 5 * 3600_000 };
  assert.equal(refine(closure, { subtype: 'closed', side: null }, NOW + S).expiresAt, NOW + 5 * 3600_000, 'until is kept');
  assert.deepEqual(validateRefinement({ type: 'police', subtype: null, side: 'other_side' }, { subtype: 'visible' }).value, { subtype: 'visible', side: 'other_side' });
  assert.deepEqual(validateRefinement({ type: 'jam', subtype: 'heavy', side: null }, { side: null }).value, { subtype: 'heavy', side: null });
});

test('the reporter sees receivedAt and editableUntil on POST and PATCH; others do not', async () => {
  const h = makeHarness({ now: NOW });
  const r = await post(h, 'u_a', { fix: fixAt(PAILLES_M1, NOW - 20 * M), clientId: 'c_recv_001' });
  assert.equal(r.status, 201);
  const received = Date.parse(r.body.report.receivedAt);
  assert.equal(received, h.clock.now, 'arrival time, not the queued fix time');
  assert.equal(Date.parse(r.body.report.editableUntil), received + EDIT_WINDOW_MS);
  assert.match(r.body.report.receivedAt, /\+04:00$/);
  const p = await patch(h, 'u_a', r.body.report.id, { subtype: 'standstill' });
  assert.equal(p.status, 200);
  assert.equal(p.body.report.receivedAt, r.body.report.receivedAt);
  assert.equal(p.body.report.editableUntil, r.body.report.editableUntil);
  const list = await h.call('GET', '/v1/reports?bbox=57.4,-20.3,57.6,-20.1', { appCheck: false });
  const seen = list.body.reports.find((x) => x.id === r.body.report.id);
  assert.ok(seen && !('receivedAt' in seen) && !('editableUntil' in seen));
});
