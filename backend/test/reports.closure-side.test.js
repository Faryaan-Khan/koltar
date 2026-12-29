// Closures by direction. Royal Road through Curepipe is one carriageway with a
// lane each way: north-west towards Port Louis at about 320°, south-east
// towards Mahébourg at about 140°, so a closure there is often both ways. On
// the M1 at Pailles the two carriageways run about 20 m apart: southbound at
// about 200°, northbound at about 20°.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateReportInput, validateRefinement, effectiveHeading, reportText } from '../src/reports/types.js';
import { newReport, findDuplicate, publicView, widenSide } from '../src/reports/lifecycle.js';
import { assess } from '../src/reports/score.js';
import { encodePolyline6, reportsAlongRoute } from '../src/alerts/route.js';
import { buildClosures } from '../src/api/closures.js';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, body, iso, offset } from './helpers.js';

const S = 1000;
const M = 60_000;
const ROYAL_ROAD = { lat: -20.316, lng: 57.525 };
const TO_PORT_LOUIS = { ...ROYAL_ROAD, heading: 320 };
const TO_MAHEBOURG = { ...offset(ROYAL_ROAD, -40, 30), heading: 140 }; // 50 m further along, going the other way
const M1_SOUTH = { ...PAILLES_M1, heading: 200 };
const M1_NORTH = { ...offset(PAILLES_M1, 0, 20), heading: 20 };

const fixAt = (p, at = NOW - S) => ({ lat: p.lat, lng: p.lng, accuracyM: 6, speedKph: 40, at: iso(at) });
const closure = (where, side, clientId = 'c_closure01', at = NOW - S) =>
  body({ type: 'closure', subtype: null, lat: where.lat, lng: where.lng, heading: where.heading, side, fix: fixAt(where, at), clientId });
const value = (where, side) => validateReportInput(closure(where, side), NOW).value;
const make = (v, id, uid) => newReport(v, { id, uid, now: NOW, reporterTrust: 1 });

// 1 km of Royal Road each way through the report, and 800 m of each M1 carriageway.
const towardsPortLouis = [offset(ROYAL_ROAD, -500, 400), offset(ROYAL_ROAD, 500, -400)];
const towardsMahebourg = [...towardsPortLouis].reverse();
const m1South = [offset(PAILLES_M1, 400), offset(PAILLES_M1, -400)];
const m1North = [offset(M1_NORTH, -400), offset(M1_NORTH, 400)];

test('closure side: my_side, other_side or both, default my_side; both is for closures only', () => {
  assert.equal(value(TO_PORT_LOUIS, undefined).side, 'my_side');
  assert.equal(value(TO_PORT_LOUIS, null).side, 'my_side');
  assert.equal(value(TO_PORT_LOUIS, 'other_side').side, 'other_side');
  assert.equal(value(TO_PORT_LOUIS, 'both').side, 'both');
  for (const type of ['police', 'accident', 'jam', 'flood']) {
    const b = { ...closure(TO_PORT_LOUIS, 'both'), type };
    assert.equal(validateReportInput(b, NOW).error, 'invalid_side', type);
  }
  const stored = { type: 'closure', subtype: null, side: 'my_side' };
  assert.deepEqual(validateRefinement(stored, { side: 'both' }).value, { subtype: null, side: 'both' });
  assert.equal(validateRefinement({ type: 'police', subtype: null, side: 'my_side' }, { side: 'both' }).error, 'invalid_side');
});

test('a closure in both directions has no effective heading', () => {
  assert.equal(effectiveHeading({ type: 'closure', heading: 320, side: 'both' }), null);
  assert.equal(effectiveHeading({ type: 'closure', heading: 320, side: 'other_side' }), 140);
  assert.equal(effectiveHeading({ type: 'closure', heading: 320, side: 'my_side' }), 320);
});

test('text: "in both directions" for a both-way closure, plain "Road closed" one way', () => {
  const at = { type: 'closure', subtype: 'closed', createdAt: NOW };
  assert.deepEqual(reportText({ ...at, side: 'both' }), { en: 'Road closed in both directions', fr: 'Route fermée dans les deux sens' });
  assert.deepEqual(reportText({ ...at, subtype: null, side: 'both' }), { en: 'Road closed in both directions', fr: 'Route fermée dans les deux sens' });
  assert.deepEqual(reportText({ ...at, side: 'other_side' }), { en: 'Road closed', fr: 'Route fermée' });
  assert.deepEqual(reportText({ ...at, subtype: null, side: 'my_side' }), { en: 'Road closure', fr: 'Fermeture de route' });
  assert.deepEqual(reportText({ ...at, side: 'both', until: Date.parse('2026-12-30T18:00:00+04:00') }), {
    en: 'Road closed in both directions until 18:00',
    fr: 'Route fermée dans les deux sens jusqu’à 18h00',
  });
});

test('Royal Road, Curepipe: a both-way closure absorbs one-way reports from either direction within 150 m', () => {
  const both = make(value(TO_PORT_LOUIS, 'both'), 'r_both', 'u_a');
  assert.equal(findDuplicate(value(TO_MAHEBOURG, 'my_side'), [both], NOW + M)?.id, 'r_both');
  assert.equal(findDuplicate(value(TO_PORT_LOUIS, 'my_side'), [both], NOW + M)?.id, 'r_both');
  assert.equal(findDuplicate(value(TO_MAHEBOURG, 'other_side'), [both], NOW + M)?.id, 'r_both');
  // 200 m along the road is another closure.
  const further = { ...offset(ROYAL_ROAD, -160, 120), heading: 140 };
  assert.equal(findDuplicate(value(further, 'my_side'), [both], NOW + M), null);

  // And the other way round: a both-way report merges into a one-way closure.
  const oneWay = make(value(TO_PORT_LOUIS, 'my_side'), 'r_one', 'u_a');
  assert.equal(findDuplicate(value(TO_MAHEBOURG, 'both'), [oneWay], NOW + M)?.id, 'r_one');
  // Two one-way closures in opposite directions stay apart.
  assert.equal(findDuplicate(value(TO_MAHEBOURG, 'my_side'), [oneWay], NOW + M), null);
});

test('M1 at Pailles: an other-side closure merges with the closure on that carriageway', () => {
  const south = make(value(M1_SOUTH, 'my_side'), 'r_south', 'u_a');
  assert.equal(findDuplicate(value(M1_NORTH, 'other_side'), [south], NOW + M)?.id, 'r_south');
  assert.equal(findDuplicate(value(M1_NORTH, 'my_side'), [south], NOW + M), null);
});

test('corroboration: a both-way closure counts with either direction', () => {
  const ctx = (nearby) => ({ nearby, votes: [], reporterTrust: 1, reporterHistory: { published: 2, rejected: 0 }, now: NOW + 2 * M });
  const other = (v, id, uid) => ({ ...make(v, id, uid), reporterTrust: 1, reporterPublished: 0 });
  const oneWay = { ...make(value(TO_PORT_LOUIS, 'my_side'), 'r_one', 'u_a'), status: 'published' };
  const both = { ...make(value(TO_PORT_LOUIS, 'both'), 'r_both', 'u_a'), status: 'published' };
  const bothOther = other(value(TO_MAHEBOURG, 'both'), 'r_b2', 'u_b');
  const opposite = other(value(TO_MAHEBOURG, 'my_side'), 'r_opp', 'u_b');
  assert.equal(assess(oneWay, ctx([bothOther])).detail.corroborators, 1);
  assert.equal(assess(both, ctx([opposite])).detail.corroborators, 1);
  assert.equal(assess(oneWay, ctx([opposite])).detail.corroborators, 0, 'the other direction does not back a one-way closure');
});

test('along-route: a both-way closure is listed in both directions, a one-way one only its own', () => {
  const both = publicView(make(value(TO_PORT_LOUIS, 'both'), 'r_both', 'u_a'));
  const oneWay = publicView(make(value(TO_PORT_LOUIS, 'my_side'), 'r_one', 'u_b'));
  assert.equal(both.side, 'both');
  assert.deepEqual(reportsAlongRoute(towardsPortLouis, [both, oneWay]).map((r) => r.id).sort(), ['r_both', 'r_one']);
  assert.deepEqual(reportsAlongRoute(towardsMahebourg, [both, oneWay]).map((r) => r.id), ['r_both']);

  const across = publicView(make(value(M1_NORTH, 'other_side'), 'r_across', 'u_c'));
  assert.deepEqual(reportsAlongRoute(m1South, [across]).map((r) => r.id), ['r_across']);
  assert.deepEqual(reportsAlongRoute(m1North, [across]).map((r) => r.id), []);
});

test('routing: the closure box is the same whatever the side', () => {
  const box = (side) => {
    const r = { ...make(value(TO_PORT_LOUIS, side), 'r_x', 'u_a'), status: 'published', routable: true, confidence: 0.9 };
    return buildClosures([r], [], { now: NOW + M }).features.map((f) => f.geometry);
  };
  assert.deepEqual(box('both'), box('my_side'));
  assert.deepEqual(box('other_side'), box('my_side'));
});

test('API on Royal Road: both-way closure in the view and along-route; side changes follow the PATCH rules', async () => {
  const h = makeHarness({ now: NOW });
  const post = (uid, where, side, clientId) => h.call('POST', '/v1/reports', { uid, body: closure(where, side, clientId, h.clock.now - S) });
  const along = async (points) =>
    (await h.call('POST', '/v1/reports/along-route', { body: { polyline6: encodePolyline6(points), bufferM: 60 } })).body.reports.map((r) => r.id);

  const r = await post('u_a', TO_PORT_LOUIS, undefined, 'c_closure01');
  assert.equal(r.status, 201);
  const id = r.body.report.id;
  assert.equal(r.body.report.side, 'my_side');
  assert.deepEqual(await along(towardsMahebourg), []);

  h.clock.now += 10 * S;
  const p = await h.call('PATCH', `/v1/reports/${id}`, { uid: 'u_a', body: { side: 'both' } });
  assert.equal(p.status, 200);
  assert.equal(p.body.report.side, 'both');
  assert.equal(p.body.report.heading, 320, 'heading stays the reporter’s own');
  assert.deepEqual(p.body.report.text, { en: 'Road closed in both directions', fr: 'Route fermée dans les deux sens' });
  assert.deepEqual(await along(towardsMahebourg), [id]);
  assert.deepEqual(await along(towardsPortLouis), [id]);

  // Once another account confirmed it, the side is fixed.
  const merged = await post('u_b', TO_MAHEBOURG, 'my_side', 'c_closure02');
  assert.equal(merged.body.merged, true);
  assert.equal(merged.body.report.id, id);
  assert.equal(merged.body.report.side, 'both');
  const back = await h.call('PATCH', `/v1/reports/${id}`, { uid: 'u_a', body: { side: 'my_side' } });
  assert.equal(back.status, 409);
  assert.equal(back.body.error, 'edit_window_closed');

  const police = await h.call('POST', '/v1/reports', { uid: 'u_c', body: { ...closure(TO_PORT_LOUIS, 'both', 'c_police01', h.clock.now - S), type: 'police' } });
  assert.equal(police.status, 400);
  assert.equal(police.body.error, 'invalid_side');
});

test('widenSide: a both-way report widens a one-way closure, nothing narrows a both-way one', () => {
  const oneWay = make(value(TO_PORT_LOUIS, 'my_side'), 'r_one', 'u_a');
  assert.equal(widenSide(oneWay, value(TO_MAHEBOURG, 'both')).side, 'both');
  assert.equal(widenSide(oneWay, value(TO_PORT_LOUIS, 'my_side')), oneWay);
  const both = make(value(TO_PORT_LOUIS, 'both'), 'r_both', 'u_a');
  assert.equal(widenSide(both, value(TO_MAHEBOURG, 'my_side')).side, 'both');
  const police = { type: 'police', side: 'my_side' };
  assert.equal(widenSide(police, { side: 'both' }), police);
});

test('API on Royal Road: another driver reporting both directions widens a one-way closure', async () => {
  const h = makeHarness({ now: NOW });
  const post = (uid, where, side, clientId) => h.call('POST', '/v1/reports', { uid, body: closure(where, side, clientId, h.clock.now - S) });
  const along = async (points) =>
    (await h.call('POST', '/v1/reports/along-route', { body: { polyline6: encodePolyline6(points), bufferM: 60 } })).body.reports.map((r) => r.id);

  const first = await post('u_a', TO_PORT_LOUIS, 'my_side', 'c_closure01');
  const id = first.body.report.id;
  assert.deepEqual(await along(towardsMahebourg), []);

  // A driver going the other way sees it closed for them too: its own one-way
  // report stays a separate closure, the other direction's confirmations stay apart.
  h.clock.now += M;
  const opposite = await post('u_b', TO_MAHEBOURG, 'my_side', 'c_closure02');
  assert.equal(opposite.status, 201);
  assert.notEqual(opposite.body.report.id, id);
  assert.equal((await h.store.getReport(id)).side, 'my_side');

  // A third driver says both ways: it merges into the nearer closure and widens it.
  h.clock.now += M;
  const both = await post('u_c', { ...offset(ROYAL_ROAD, 5), heading: 320 }, 'both', 'c_closure03');
  assert.equal(both.status, 200);
  assert.equal(both.body.merged, true);
  assert.equal(both.body.report.id, id);
  assert.equal(both.body.report.side, 'both');
  assert.equal(both.body.report.confirmations, 1);
  assert.deepEqual(both.body.report.text, { en: 'Road closed in both directions', fr: 'Route fermée dans les deux sens' });
  assert.equal((await h.store.getReport(id)).side, 'both');
  assert.deepEqual((await along(towardsMahebourg)).sort(), [id, opposite.body.report.id].sort());

  // A later one-way report merges into it and leaves it both ways.
  h.clock.now += M;
  const later = await post('u_d', TO_PORT_LOUIS, 'my_side', 'c_closure04');
  assert.equal(later.body.report.id, id);
  assert.equal(later.body.report.side, 'both');
  assert.equal(later.body.report.confirmations, 2);
});
