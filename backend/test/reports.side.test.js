// Police and accidents on the other carriageway. On the M1 at Pailles the two
// carriageways run side by side, about 20 m apart: southbound towards
// Réduit at about 200°, northbound towards Port Louis at about 20°.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateReportInput, effectiveHeading } from '../src/reports/types.js';
import { newReport, findDuplicate, publicView } from '../src/reports/lifecycle.js';
import { assess } from '../src/reports/score.js';
import { encodePolyline6, reportsAlongRoute } from '../src/alerts/route.js';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, body, iso, offset } from './helpers.js';

const M = 60_000;
const SOUTH = { ...PAILLES_M1, heading: 200 }; // southbound carriageway
const NORTH = { ...offset(PAILLES_M1, 0, 20), heading: 20 }; // northbound, 20 m east
const fixAt = (p, at = NOW - 1000) => ({ lat: p.lat, lng: p.lng, accuracyM: 6, speedKph: 70, at: iso(at) });
const report = (type, where, side, clientId) =>
  body({ type, subtype: null, lat: where.lat, lng: where.lng, heading: where.heading, side, fix: fixAt(where), clientId });
const value = (...a) => validateReportInput(report(...a), NOW).value;
const make = (v, id, uid) => newReport(v, { id, uid, now: NOW, reporterTrust: 1 });

// Routes along each carriageway, 800 m long, through the reports.
const southRoute = [offset(PAILLES_M1, 400), offset(PAILLES_M1, -400)];
const northRoute = [offset(NORTH, -400), offset(NORTH, 400)];

test('side: police and accidents take my_side or other_side, default my_side; other types refuse it', () => {
  assert.equal(value('police', SOUTH, undefined, 'c_police01').side, 'my_side');
  assert.equal(value('police', SOUTH, null, 'c_police01').side, 'my_side');
  assert.equal(value('police', SOUTH, 'other_side', 'c_police01').side, 'other_side');
  assert.equal(value('accident', SOUTH, undefined, 'c_accide01').side, 'my_side');
  assert.equal(value('accident', SOUTH, 'other_side', 'c_accide01').side, 'other_side');
  assert.equal(value('accident', SOUTH, 'my_side', 'c_accide01').side, 'my_side');
  assert.equal(value('jam', SOUTH, null, 'c_jam00001').side, null);
  for (const [type, side] of [['jam', 'my_side'], ['jam', 'other_side'], ['flood', 'other_side'], ['camera', 'my_side'], ['police', 'left'], ['police', 1], ['accident', '']]) {
    assert.equal(validateReportInput(report(type, SOUTH, side, 'c_bad00001'), NOW).error, 'invalid_side', `${type} ${side}`);
  }
});

test('effective heading is turned round for the other side', () => {
  assert.equal(effectiveHeading({ heading: 20, side: 'other_side' }), 200);
  assert.equal(effectiveHeading({ heading: 350, side: 'other_side' }), 170);
  assert.equal(effectiveHeading({ heading: 20, side: 'my_side' }), 20);
  assert.equal(effectiveHeading({ heading: 20, side: null }), 20);
  assert.equal(effectiveHeading({ heading: null, side: 'other_side' }), null);
});

test('duplicates: an other-side police report merges with the police on that carriageway', () => {
  const southPolice = make(value('police', SOUTH, 'my_side', 'c_south001'), 'r_south', 'u_south');
  // A northbound driver sees the same police across the central reserve.
  assert.equal(findDuplicate(value('police', NORTH, 'other_side', 'c_north001'), [southPolice], NOW + M)?.id, 'r_south');
  // Police on the northbound carriageway itself is another check.
  assert.equal(findDuplicate(value('police', NORTH, 'my_side', 'c_north002'), [southPolice], NOW + M), null);
  // Two other-side reports from opposite directions are different checks.
  const crossed = make(value('police', SOUTH, 'other_side', 'c_south002'), 'r_cross', 'u_south');
  assert.equal(findDuplicate(value('police', NORTH, 'other_side', 'c_north003'), [crossed], NOW + M), null);
  assert.equal(findDuplicate(value('police', NORTH, 'my_side', 'c_north004'), [crossed], NOW + M)?.id, 'r_cross');
});

test('corroboration counts an other-side report from the opposite direction', () => {
  const south = { ...make(value('accident', SOUTH, 'my_side', 'c_south001'), 'r_south', 'u_south'), status: 'published' };
  const across = { ...make(value('accident', NORTH, 'other_side', 'c_north001'), 'r_across', 'u_north'), reporterTrust: 1, reporterPublished: 0 };
  const ownSide = { ...make(value('accident', NORTH, 'my_side', 'c_north002'), 'r_north', 'u_other'), reporterTrust: 1, reporterPublished: 0 };
  const ctx = (nearby) => ({ nearby, votes: [], reporterTrust: 1, reporterHistory: { published: 2, rejected: 0 }, now: NOW + 2 * M });
  assert.equal(assess(south, ctx([across])).detail.corroborators, 1);
  assert.equal(assess(south, ctx([ownSide])).detail.corroborators, 0);
});

test('along-route uses the effective heading', () => {
  const across = publicView(make(value('police', NORTH, 'other_side', 'c_north001'), 'r_across', 'u_north'));
  const own = publicView(make(value('police', NORTH, 'my_side', 'c_north002'), 'r_own', 'u_north'));
  assert.deepEqual(reportsAlongRoute(southRoute, [across, own]).map((r) => r.id), ['r_across']);
  assert.deepEqual(reportsAlongRoute(northRoute, [across, own]).map((r) => r.id), ['r_own']);
});

test('API on the M1 at Pailles: merge across carriageways, side in the view, along-route per direction', async () => {
  const h = makeHarness({ now: NOW });
  const south = await h.call('POST', '/v1/reports', { uid: 'u_south', body: report('police', SOUTH, undefined, 'c_south001') });
  assert.equal(south.status, 201);
  assert.equal(south.body.report.side, 'my_side');
  assert.equal(south.body.report.heading, 200);

  const across = await h.call('POST', '/v1/reports', { uid: 'u_north', body: report('police', NORTH, 'other_side', 'c_north001') });
  assert.equal(across.status, 200);
  assert.equal(across.body.merged, true);
  assert.equal(across.body.report.id, south.body.report.id);
  assert.equal(across.body.report.confirmations, 1);

  const northPolice = await h.call('POST', '/v1/reports', { uid: 'u_other', body: report('police', NORTH, 'my_side', 'c_north002') });
  assert.equal(northPolice.status, 201, 'police on the northbound side is its own report');

  const acc = await h.call('POST', '/v1/reports', { uid: 'u_acc', body: report('accident', NORTH, 'other_side', 'c_accide01') });
  assert.equal(acc.status, 201);
  assert.equal(acc.body.report.side, 'other_side');
  assert.equal(acc.body.report.heading, 20);
  const stored = await h.store.getReport(acc.body.report.id);
  assert.equal(stored.side, 'other_side');

  const along = async (points) =>
    (await h.call('POST', '/v1/reports/along-route', { body: { polyline6: encodePolyline6(points), bufferM: 60 } })).body.reports.map((r) => r.id).sort();
  assert.deepEqual(await along(southRoute), [south.body.report.id, acc.body.report.id].sort());
  assert.deepEqual(await along(northRoute), [northPolice.body.report.id]);

  const list = await h.call('GET', '/v1/reports?bbox=57.4,-20.3,57.6,-20.1');
  const byId = Object.fromEntries(list.body.reports.map((r) => [r.id, r]));
  assert.equal(byId[acc.body.report.id].side, 'other_side');
  assert.equal(byId[south.body.report.id].side, 'my_side');

  const jam = await h.call('POST', '/v1/reports', { uid: 'u_jam', body: report('jam', SOUTH, 'other_side', 'c_jam00001') });
  assert.equal(jam.status, 400);
  assert.equal(jam.body.error, 'invalid_side');
  const plain = await h.call('POST', '/v1/reports', { uid: 'u_jam', body: report('jam', SOUTH, undefined, 'c_jam00002') });
  assert.equal(plain.status, 201);
  assert.ok(!('side' in plain.body.report));
});
