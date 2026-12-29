// A report is sent on the first tap, before the driver picks a subtype, so
// every type takes a null subtype. These tests pin how such a report behaves.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { REPORT_TYPES, validateReportInput, reportText, affectsRouting, lifeOf, confirmationsToShow, kindOf, sameKind } from '../src/reports/types.js';
import { newReport, findDuplicate, isPublic, publicView } from '../src/reports/lifecycle.js';
import { assess } from '../src/reports/score.js';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, PHOENIX, body, offset } from './helpers.js';

const M = 60_000;
const H = 3600_000;
const D = 24 * H;

const value = (over) => validateReportInput(body({ subtype: undefined, ...over }), NOW).value;
const make = (over = {}, opts = {}) => newReport(value(over), { id: 'r_n', uid: 'u_rep', now: NOW, reporterTrust: 1, ...opts });

test('every type accepts no subtype, stored as null and shown with the type label', () => {
  for (const [type, def] of Object.entries(REPORT_TYPES)) {
    const v = validateReportInput(body({ type, subtype: undefined }), NOW);
    assert.equal(v.ok, true, type);
    assert.equal(v.value.subtype, null, type);
    assert.equal(validateReportInput(body({ type, subtype: null }), NOW).value.subtype, null, type);
    assert.deepEqual(reportText({ type, subtype: null }), { en: def.label.en, fr: def.label.fr }, type);
  }
  assert.deepEqual(reportText({ type: 'jam', subtype: null }), { en: 'Traffic jam', fr: 'Embouteillage' });
  assert.deepEqual(reportText({ type: 'police', subtype: null }), { en: 'Police', fr: 'Police' });
});

test('a null subtype behaves as the type default: life, gate and routing', () => {
  assert.equal(lifeOf({ type: 'jam', subtype: null }), 30 * M);
  assert.equal(lifeOf({ type: 'police', subtype: null }), 60 * M);
  assert.equal(lifeOf({ type: 'flood', subtype: null }), 3 * H);
  assert.equal(kindOf({ type: 'jam', subtype: null }), null);
  assert.equal(kindOf({ type: 'police', subtype: null }), 'visible');
  assert.equal(kindOf({ type: 'closure', subtype: null }), 'closed');
  assert.equal(kindOf({ type: 'jam', subtype: 'heavy' }), 'heavy');

  // Only an impassable flood closes the road.
  assert.equal(affectsRouting({ type: 'flood', subtype: null }), false);
  // A closure has one subtype: no subtype is still a closed road.
  assert.equal(affectsRouting({ type: 'closure', subtype: null }), true);

  // A camera with no subtype is a mobile check: 2 h, shown at once.
  assert.equal(kindOf({ type: 'camera', subtype: null }), 'mobile');
  assert.equal(lifeOf({ type: 'camera', subtype: null }), 2 * H);
  assert.equal(confirmationsToShow({ type: 'camera', subtype: null }), 0);
  const cam = make({ type: 'camera' });
  assert.equal(cam.expiresAt, NOW + 2 * H);
  assert.equal(isPublic(cam, NOW + M), true);
  assert.equal(make({ type: 'camera', subtype: 'fixed' }).expiresAt, NOW + 30 * D);
});

test('a flood with no subtype never routes, even with a rain warning and corroboration', () => {
  const base = { id: 'r_f', uid: 'u_rep', type: 'flood', subtype: null, ...PHOENIX, heading: null, createdAt: NOW, expiresAt: NOW + 3 * H, status: 'published', reporterTrust: 1 };
  const votes = ['u_1', 'u_2', 'u_3'].map((uid) => ({ uid, kind: 'still_there', at: NOW + M, trust: 1, published: 4 }));
  const a = assess(base, { votes, reporterTrust: 1, reporterHistory: { published: 4, rejected: 0 }, rainWarning: true, now: NOW + 2 * M });
  assert.equal(a.decision, 'publish');
  assert.equal(a.routable, false);
  assert.ok(!a.flags.includes('no_independent_evidence'), 'not a routing type, so no routing flag');
  assert.equal(assess({ ...base, subtype: 'impassable' }, { votes, reporterTrust: 1, reporterHistory: { published: 4, rejected: 0 }, rainWarning: true, now: NOW + 2 * M }).routable, true);
});

test('duplicates: a camera with no subtype merges with a mobile check, never with a fixed camera', () => {
  const fixed = make({ type: 'camera', subtype: 'fixed' }, { id: 'r_fixed' });
  const mobile = make({ type: 'camera', subtype: 'mobile' }, { id: 'r_mobile' });
  const tap = value({ type: 'camera', ...offset(PAILLES_M1, -20) });
  assert.equal(sameKind(tap, fixed), false);
  assert.equal(sameKind(tap, mobile), true);
  assert.equal(findDuplicate(tap, [fixed], NOW + M), null);
  assert.equal(findDuplicate(tap, [fixed, mobile], NOW + M)?.id, 'r_mobile');
  // Degrees of one thing still merge: a jam with no subtype confirms a heavy jam.
  const heavy = make({ subtype: 'heavy' }, { id: 'r_heavy' });
  assert.equal(findDuplicate(value({ ...offset(PAILLES_M1, -30) }), [heavy], NOW + M)?.id, 'r_heavy');
});

test('POST /v1/reports without a subtype: 201, subtype null, the type label, the type life', async () => {
  const h = makeHarness({ now: NOW });
  const r = await h.call('POST', '/v1/reports', { uid: 'u_a', body: body({ subtype: undefined }) });
  assert.equal(r.status, 201);
  assert.equal(r.body.report.subtype, null);
  assert.deepEqual(r.body.report.text, { en: 'Traffic jam', fr: 'Embouteillage' });
  assert.equal(Date.parse(r.body.report.expiresAt) - Date.parse(r.body.report.createdAt), 30 * M);
  const stored = await h.store.getReport(r.body.report.id);
  assert.equal(stored.subtype, null);
  assert.equal(publicView(stored).subtype, null);
  const bad = await h.call('POST', '/v1/reports', { uid: 'u_b', body: body({ subtype: 'gridlock', clientId: 'c_badsub01' }) });
  assert.equal(bad.status, 400);
  assert.equal(bad.body.error, 'invalid_subtype');
});
