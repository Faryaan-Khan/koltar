import { test } from 'node:test';
import assert from 'node:assert/strict';
import { REPORT_TYPES, validateReportInput, reportText, affectsRouting, lifeOf, confirmationsToShow } from '../src/reports/types.js';
import { COOLDOWNS, cooldownOk, noteReport, newAccount } from '../src/reports/abuse.js';
import {
  newReport,
  findDuplicate,
  applyVote,
  applyAssessment,
  isActive,
  isPublic,
  publicView,
  confirmationsMissing,
  isUnconfirmed,
  unconfirmedView,
  wasShown,
} from '../src/reports/lifecycle.js';
import { assess } from '../src/reports/score.js';
import { NOW, PAILLES_M1, body, offset } from './helpers.js';

const M = 60_000;
const H = 3600_000;
const D = 24 * H;

const camera = (subtype, over = {}) => body({ type: 'camera', subtype, ...over });
const value = (subtype, over) => validateReportInput(camera(subtype, over), NOW).value;
const make = (subtype, over = {}, opts = {}) =>
  newReport(value(subtype, over), { id: 'r_cam', uid: 'u_rep', now: NOW, reporterTrust: 1, ...opts });
const still = (uid, trust, at = NOW + 5 * M) => ({ uid, kind: 'still_there', at, trust });
const reassess = (r, votes, now = NOW + 10 * M) =>
  applyAssessment(r, assess(r, { votes, reporterTrust: 1, reporterHistory: { published: 3, rejected: 0 }, now }), now);

test('camera type: subtypes, lifetimes, labels, direction and cooldown', () => {
  const def = REPORT_TYPES.camera;
  assert.deepEqual([...def.subtypes], ['fixed', 'mobile']);
  assert.equal(lifeOf({ type: 'camera', subtype: 'fixed' }), 30 * D);
  assert.equal(lifeOf({ type: 'camera', subtype: 'mobile' }), 2 * H);
  assert.equal(lifeOf({ type: 'jam', subtype: 'heavy' }), 30 * M);
  assert.equal(confirmationsToShow({ type: 'camera', subtype: 'fixed' }), 3);
  assert.equal(confirmationsToShow({ type: 'camera', subtype: 'mobile' }), 0);
  assert.equal(confirmationsToShow({ type: 'closure', subtype: 'closed' }), 0);
  assert.equal(def.directional, true);
  assert.equal(def.affectsRouting, false);
  assert.equal(affectsRouting({ type: 'camera', subtype: 'fixed' }), false);
  assert.deepEqual(reportText({ type: 'camera', subtype: 'fixed' }), { en: 'Speed camera', fr: 'Radar fixe' });
  assert.deepEqual(reportText({ type: 'camera', subtype: 'mobile' }), { en: 'Mobile speed check', fr: 'Contrôle de vitesse mobile' });
  assert.equal(COOLDOWNS.camera, 5 * M);
  const acc = noteReport(newAccount(NOW - 10 * D), 'camera', NOW);
  assert.equal(cooldownOk(acc, 'camera', NOW + 4 * M).ok, false);
  assert.equal(cooldownOk(acc, 'camera', NOW + 5 * M).ok, true);
});

test('camera input validation', () => {
  assert.equal(validateReportInput(camera('fixed'), NOW).ok, true);
  assert.equal(validateReportInput(camera('mobile'), NOW).ok, true);
  // Sent on the first tap: stored as null, never guessed.
  assert.equal(validateReportInput(camera(undefined), NOW).value.subtype, null);
  assert.equal(validateReportInput(camera('average'), NOW).error, 'invalid_subtype');
  assert.equal(validateReportInput(camera('fixed', { until: new Date(NOW + H).toISOString() }), NOW).error, 'invalid_until');
});

test('a new fixed camera lives 30 days but is hidden until confirmed', () => {
  const r = make('fixed');
  assert.equal(r.status, 'published');
  assert.equal(r.expiresAt, NOW + 30 * D);
  assert.equal(r.establishedConfirmations, 0);
  assert.equal(isActive(r, NOW + M), true);
  assert.equal(isPublic(r, NOW + M), false);
  assert.equal(confirmationsMissing(r), 3);
  const own = publicView(r, { withStatus: true });
  assert.equal(own.status, 'published');
  assert.equal(own.awaitingConfirmations, 3);
  assert.equal('awaitingConfirmations' in publicView(r), false);
});

test('three established confirmations make a fixed camera public', () => {
  let r = make('fixed');
  const votes = [];
  for (const [i, uid] of ['u_a', 'u_b', 'u_c'].entries()) {
    votes.push(still(uid, 0.8, NOW + (i + 1) * M));
    r = applyVote(r, { uid, kind: 'still_there' }, NOW + (i + 1) * M);
    r = reassess(r, votes, NOW + (i + 1) * M);
    assert.equal(r.establishedConfirmations, i + 1);
    assert.equal(isPublic(r, NOW + (i + 1) * M), i === 2, uid);
  }
  assert.equal(publicView(r, { withStatus: true }).awaitingConfirmations, 0);
  // Confirmations keep it alive: one more life from the last one, at most 90 days in all.
  assert.equal(r.expiresAt, NOW + 3 * M + 30 * D);
  const late = applyVote(r, { uid: 'u_d', kind: 'still_there' }, NOW + 80 * D);
  assert.equal(late.expiresAt, NOW + 90 * D);
});

test('young accounts, the reporter and withdrawn votes do not unlock a fixed camera', () => {
  const r = make('fixed');
  const young = Array.from({ length: 8 }, (_, i) => still(`u_new${i}`, 0.3));
  let out = reassess(r, [...young, still('u_a', 0.9), still('u_b', 0.9)]);
  assert.equal(out.establishedConfirmations, 2);
  assert.equal(isPublic(out, NOW + 10 * M), false);

  out = reassess(r, [still('u_rep', 1), still('u_a', 0.9), still('u_b', 0.9)]);
  assert.equal(out.establishedConfirmations, 2, 'the reporter cannot confirm');

  out = reassess(r, [
    still('u_a', 0.9),
    still('u_b', 0.9),
    still('u_c', 0.9, NOW + M),
    { uid: 'u_c', kind: 'gone', at: NOW + 2 * M, trust: 0.9 },
  ]);
  assert.equal(out.establishedConfirmations, 2, 'latest vote per account counts');
});

test('a mobile speed check shows at once and lives 2 h', () => {
  const r = make('mobile');
  assert.equal(r.expiresAt, NOW + 2 * H);
  assert.equal(isPublic(r, NOW + M), true);
  assert.equal(isPublic(r, NOW + 2 * H), false);
  assert.equal('awaitingConfirmations' in publicView(r, { withStatus: true }), false);
});

test('fixed and mobile cameras do not merge or corroborate each other', () => {
  const fixed = make('fixed', { heading: 180 });
  const nearMobile = value('mobile', { ...offset(PAILLES_M1, -40), heading: 182 });
  const nearFixed = value('fixed', { ...offset(PAILLES_M1, -40), heading: 182 });
  assert.equal(findDuplicate(nearMobile, [fixed], NOW + M), null);
  assert.equal(findDuplicate(nearFixed, [fixed], NOW + M)?.id, 'r_cam');
  // Other carriageway: a camera facing northbound traffic is another camera.
  const otherSide = value('fixed', { ...offset(PAILLES_M1, -20), heading: 0 });
  assert.equal(findDuplicate(otherSide, [fixed], NOW + M), null);

  const mobile = { ...make('mobile'), id: 'r_mob', uid: 'u_other', reporterTrust: 0.9, reporterPublished: 5 };
  const a = assess(fixed, { nearby: [mobile], votes: [], reporterTrust: 1, now: NOW + M });
  assert.equal(a.detail.corroborators, 0);
});

test('fixed camera: unconfirmed until shown, then remembered as shown', () => {
  const cam = make('fixed');
  assert.ok(isUnconfirmed(cam, NOW));
  assert.ok(!wasShown(cam));
  assert.deepEqual(
    [unconfirmedView(cam).unconfirmed, unconfirmedView(cam).confirmationsMissing, 'uid' in unconfirmedView(cam)],
    [true, 3, false],
  );
  const shown = reassess(cam, [still('u_1', 0.9), still('u_2', 0.9), still('u_3', 0.9)]);
  assert.ok(isPublic(shown, NOW + 10 * M) && !isUnconfirmed(shown, NOW + 10 * M));
  assert.equal(shown.shownAt, NOW + 10 * M);
  const lost = reassess(shown, [still('u_1', 0.9), still('u_2', 0.9)], NOW + 20 * M);
  assert.equal(confirmationsMissing(lost), 1);
  assert.equal(lost.shownAt, NOW + 10 * M);
  assert.ok(wasShown(lost), 'its end still gets a CAP Cancel');
  assert.ok(wasShown(make('mobile')) && !isUnconfirmed(make('mobile'), NOW), 'types without confirmations');
});

test('fixed camera: deleted confirmations still count', () => {
  const cam = { ...make('fixed'), retiredConfirmations: 2 };
  assert.equal(reassess(cam, [still('u_1', 0.9)]).establishedConfirmations, 3);
});
