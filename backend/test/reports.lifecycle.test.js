import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateReportInput, REPORT_TYPES } from '../src/reports/types.js';
import {
  newReport,
  findDuplicate,
  applyConfirmation,
  applyVote,
  applyAssessment,
  isActive,
  isPublic,
  publicView,
  voteAllowed,
} from '../src/reports/lifecycle.js';
import { assess } from '../src/reports/score.js';
import { NOW, PAILLES_M1, PHOENIX, PORT_LOUIS, body, iso, offset } from './helpers.js';

const M = 60_000;
const H = 3600_000;
const value = (over) => validateReportInput(body(over), NOW).value;
const make = (over = {}, opts = {}) => newReport(value(over), { id: 'r_1', uid: 'u_rep', now: NOW, reporterTrust: 1, ...opts });

test('newReport builds the stored shape', () => {
  const r = make();
  assert.equal(r.status, 'published');
  assert.equal(r.createdAt, NOW);
  assert.equal(r.expiresAt, NOW + 30 * M);
  assert.equal(r.gh5.length, 5);
  assert.equal(r.gh7.length, 7);
  assert.ok(r.gh7.startsWith(r.gh5));
  assert.equal(r.area, 'mauritius');
  assert.equal(r.confirmations, 0);
  assert.equal(r.goneVotes, 0);
  assert.equal(r.lastConfirmedAt, null);
  assert.equal(r.clientId, 'c_6f1c2a9e');
  for (const k of ['id', 'clientId', 'uid', 'type', 'subtype', 'lat', 'lng', 'heading', 'gh5', 'gh7', 'area', 'createdAt', 'expiresAt', 'until', 'status', 'confidence', 'confirmations', 'goneVotes', 'lastConfirmedAt', 'reporterTrust']) {
    assert.ok(k in r, k);
  }
});

test('low-trust reporters start pending; closures with until end then', () => {
  assert.equal(make({}, { reporterTrust: 0.05 }).status, 'pending');
  const until = NOW + 3 * H;
  const c = make({ type: 'closure', subtype: 'closed', until: iso(until) });
  assert.equal(c.expiresAt, until);
  assert.equal(c.until, until);
  assert.equal(make({ type: 'closure', subtype: 'closed' }).expiresAt, NOW + 6 * H);
});

test('duplicates merge within 150 m in the same direction', () => {
  const existing = make();
  const near = value({ ...offset(PAILLES_M1, -80), heading: 200 });
  assert.equal(findDuplicate(near, [existing], NOW + M)?.id, 'r_1');
  const tooFar = value({ ...offset(PAILLES_M1, -200), heading: 180 });
  assert.equal(findDuplicate(tooFar, [existing], NOW + M), null);
});

test('same road, opposite direction does NOT merge', () => {
  // M1 at Pailles: southbound report, a northbound driver reports the other carriageway 20 m away.
  const south = make({ heading: 180 });
  const north = value({ ...offset(PAILLES_M1, 0, 20), heading: 0 });
  assert.equal(findDuplicate(north, [south], NOW + M), null);
});

test('unknown heading or non-directional type merges regardless of direction', () => {
  const south = make({ heading: 180 });
  assert.ok(findDuplicate(value({ heading: null }), [south], NOW + M));
  const light = make({ type: 'traffic_light', subtype: 'not_working', heading: 90 });
  assert.ok(findDuplicate(value({ type: 'traffic_light', subtype: 'not_working', heading: 270 }), [light], NOW + M));
});

test('duplicate search ignores other types, expired and removed reports, and picks the closest', () => {
  const a = make({}, { id: 'r_a' });
  const b = newReport(value({ ...offset(PAILLES_M1, 60) }), { id: 'r_b', uid: 'u2', now: NOW, reporterTrust: 1 });
  const other = make({ type: 'accident', subtype: 'minor' }, { id: 'r_acc' });
  const removed = { ...make({}, { id: 'r_gone' }), status: 'removed' };
  const v = value({ ...offset(PAILLES_M1, 50) });
  assert.equal(findDuplicate(v, [a, b, other, removed], NOW + M).id, 'r_b');
  assert.equal(findDuplicate(v, [a, b], NOW + 31 * M), null);
});

test('still_there extends life, capped at 3 lifetimes', () => {
  let r = make(); // jam, 30 min
  r = applyVote(r, { uid: 'u_a', kind: 'still_there' }, NOW + 20 * M);
  assert.equal(r.expiresAt, NOW + 50 * M);
  assert.equal(r.confirmations, 1);
  assert.equal(r.lastConfirmedAt, NOW + 20 * M);
  r = applyVote(r, { uid: 'u_b', kind: 'still_there' }, NOW + 45 * M);
  r = applyVote(r, { uid: 'u_c', kind: 'still_there' }, NOW + 80 * M);
  assert.equal(r.expiresAt, NOW + 90 * M);
  assert.equal(r.confirmations, 3);
  // An early confirmation never shortens the life.
  const early = applyConfirmation(make(), { uid: 'u_a', now: NOW + M });
  assert.equal(early.expiresAt, NOW + 31 * M);
});

test('closures with until keep their end time on confirmation', () => {
  const until = NOW + 2 * H;
  const c = make({ type: 'closure', subtype: 'closed', until: iso(until) });
  assert.equal(applyConfirmation(c, { uid: 'u_a', now: NOW + 90 * M }).expiresAt, until);
});

test('reporter cannot confirm own report; repeat and changed votes do not double count', () => {
  const r = make();
  assert.equal(applyConfirmation(r, { uid: 'u_rep', now: NOW + M }), r);
  let x = applyVote(r, { uid: 'u_a', kind: 'still_there' }, NOW + M);
  x = applyVote(x, { uid: 'u_a', kind: 'still_there', previousKind: 'still_there' }, NOW + 10 * M);
  assert.equal(x.confirmations, 1);
  assert.equal(x.expiresAt, NOW + 40 * M);
  x = applyVote(x, { uid: 'u_a', kind: 'gone', previousKind: 'still_there' }, NOW + 12 * M);
  assert.equal(x.confirmations, 0);
  assert.equal(x.goneVotes, 1);
  x = applyVote(x, { uid: 'u_b', kind: 'gone' }, NOW + 13 * M);
  x = applyVote(x, { uid: 'u_b', kind: 'gone', previousKind: 'gone' }, NOW + 14 * M);
  assert.equal(x.goneVotes, 2);
});

test('gone votes remove the report through assess + applyAssessment', () => {
  let r = make({ type: 'accident', subtype: 'minor' });
  const now = NOW + 30 * M;
  const votes = [
    { uid: 'u_a', kind: 'gone', at: now - M, trust: 1 },
    { uid: 'u_b', kind: 'gone', at: now, trust: 0.7 },
  ];
  for (const v of votes) r = applyVote(r, v, v.at);
  const result = assess(r, { votes, reporterTrust: 1, now });
  assert.equal(result.decision, 'remove');
  r = applyAssessment(r, result, now);
  assert.equal(r.status, 'removed');
  assert.equal(r.expiresAt, now);
  assert.equal(isActive(r, now), false);
});

test('applyAssessment promotes pending and never demotes published', () => {
  const pending = make({}, { reporterTrust: 0.05 });
  assert.equal(applyAssessment(pending, { decision: 'publish', confidence: 0.5 }, NOW).status, 'published');
  const pub = make();
  const kept = applyAssessment(pub, { decision: 'pending', confidence: 0.1 }, NOW);
  assert.equal(kept.status, 'published');
  assert.equal(kept.confidence, 0.1);
});

test('isActive and isPublic', () => {
  const r = make();
  assert.equal(isActive(r, NOW + M), true);
  assert.equal(isPublic(r, NOW + M), true);
  assert.equal(isActive(r, NOW + 30 * M), false);
  const p = make({}, { reporterTrust: 0.05 });
  assert.equal(isActive(p, NOW + M), true);
  assert.equal(isPublic(p, NOW + M), false);
});

test('publicView matches the API shape and hides account data', () => {
  const r = applyVote(make({ type: 'accident', subtype: 'major', heading: 182 }), { uid: 'u_a', kind: 'still_there' }, NOW + 11 * M);
  const v = publicView(r);
  assert.deepEqual(Object.keys(v), ['id', 'type', 'subtype', 'lat', 'lng', 'heading', 'side', 'createdAt', 'expiresAt', 'confidence', 'confirmations', 'lastConfirmedAt', 'text']);
  assert.equal(v.side, 'my_side');
  assert.ok(!('side' in publicView(make())), 'a jam takes no side');
  assert.equal(v.createdAt, '2026-12-30T08:00:00+04:00');
  assert.equal(v.expiresAt, '2026-12-30T09:41:00+04:00');
  assert.equal(v.lastConfirmedAt, '2026-12-30T08:11:00+04:00');
  assert.deepEqual(v.text, { en: 'Major accident', fr: 'Accident grave' });
  const s = JSON.stringify(publicView(r, { withStatus: true }));
  for (const hidden of ['u_rep', 'c_6f1c2a9e', 'reporterTrust', 'gh5', 'goneVotes']) assert.equal(s.includes(hidden), false, hidden);
  assert.ok(s.includes('"status":"published"'));
  const c = publicView(make({ type: 'closure', subtype: 'closed', until: iso(NOW + 4 * H) }));
  assert.equal(c.until, '2026-12-30T12:00:00+04:00');
  assert.equal(c.text.fr, 'Route fermée jusqu’à 12h00');
});

test('voteAllowed: within 1 km with a fresh fix', () => {
  const r = make({ ...PHOENIX, fix: { ...PHOENIX, accuracyM: 6, at: iso(NOW - 1000) } });
  const fix = (p, over = {}) => ({ lat: p.lat, lng: p.lng, accuracyM: 10, at: iso(NOW + 4 * M), ...over });
  const t = NOW + 5 * M;
  assert.deepEqual(voteAllowed(r, fix(offset(PHOENIX, 900)), t), { ok: true });
  assert.equal(voteAllowed(r, fix(offset(PHOENIX, 1200)), t).error, 'too_far_from_fix');
  assert.equal(voteAllowed(r, fix(PORT_LOUIS), t).error, 'too_far_from_fix');
  assert.equal(voteAllowed(r, fix(PHOENIX, { at: iso(NOW) }), t).error, 'stale_fix');
  assert.equal(voteAllowed(r, fix(PHOENIX, { accuracyM: 300 }), t).error, 'poor_accuracy');
  assert.equal(voteAllowed(r, { lat: 'x' }, t).error, 'invalid_fix');
  assert.equal(voteAllowed(r, fix(PHOENIX), NOW + REPORT_TYPES.jam.lifeMs + M).error, 'report_not_active');
});
