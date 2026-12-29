import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateReportInput } from '../src/reports/types.js';
import {
  checkFix,
  checkFixAt,
  cooldownOk,
  uploadOk,
  noteReport,
  newAccount,
  accountTrust,
  maturity,
  COOLDOWNS,
  HOURLY_CAP,
  UPLOAD_HOURLY_CAP,
  MAX_KEPT_REPORT_TIMES,
  MIN_TRUST_TO_PUBLISH,
  NEW_ACCOUNT_FLOOR,
} from '../src/reports/abuse.js';
import { NOW, PAILLES_M1, PORT_LOUIS, RODRIGUES_PORT_MATHURIN, REUNION, body, iso, offset } from './helpers.js';

const H = 3600_000;
const M = 60_000;
const input = (over) => validateReportInput(body(over), NOW).value;
const fixAt = (p, over = {}) => ({ lat: p.lat, lng: p.lng, accuracyM: 10, at: iso(NOW - 5000), ...over });

test('fix checks pass for a nearby, fresh, precise fix', () => {
  assert.deepEqual(checkFix(input(), NOW), { ok: true });
  const rod = input({ ...RODRIGUES_PORT_MATHURIN, fix: fixAt(RODRIGUES_PORT_MATHURIN) });
  assert.deepEqual(checkFix(rod, NOW), { ok: true });
});

test('fix outside Mauritius and Rodrigues is refused', () => {
  const r = input({ ...REUNION, fix: fixAt(REUNION) });
  assert.deepEqual(checkFix(r, NOW), { ok: false, error: 'out_of_area' });
});

test('report more than 500 m from the fix is refused', () => {
  const far = offset(PAILLES_M1, 600);
  assert.equal(checkFix(input({ fix: fixAt(far) }), NOW).error, 'too_far_from_fix');
  const near = offset(PAILLES_M1, 450);
  assert.equal(checkFix(input({ fix: fixAt(near) }), NOW).ok, true);
  // Port Louis to Pailles is about 4 km.
  assert.equal(checkFix(input({ fix: fixAt(PORT_LOUIS) }), NOW).error, 'too_far_from_fix');
});

test('future fixes are refused; old ones only once the report is past its life or 24 h', () => {
  const at = (ms, over = {}) => checkFix(input({ fix: fixAt(PAILLES_M1, { at: iso(ms) }), ...over }), NOW);
  assert.equal(at(NOW + 45_000).error, 'stale_fix');
  assert.equal(at(NOW + 20_000).ok, true);
  assert.equal(at(NOW - 3 * M).ok, true, 'a jam lives 30 min');
  assert.equal(at(NOW - 29 * M).ok, true);
  assert.equal(at(NOW - 30 * M).error, 'report_too_old');
  assert.equal(at(NOW - 5 * H, { type: 'hazard', subtype: 'pothole' }).error, 'report_too_old');
  assert.equal(at(NOW - 23 * H, { type: 'camera', subtype: 'fixed' }).ok, true);
  assert.equal(at(NOW - 25 * H, { type: 'camera', subtype: 'fixed' }).error, 'report_too_old');
});

test('vote fixes still have to be under 2 min old', () => {
  const f = (ms) => ({ lat: PAILLES_M1.lat, lng: PAILLES_M1.lng, accuracyM: 10, at: ms });
  assert.equal(checkFixAt(PAILLES_M1, f(NOW - 3 * M), NOW, 1000).error, 'stale_fix');
  assert.equal(checkFixAt(PAILLES_M1, f(NOW - M), NOW, 1000).ok, true);
});

test('imprecise fixes are refused', () => {
  assert.equal(checkFix(input({ fix: fixAt(PAILLES_M1, { accuracyM: 150 }) }), NOW).error, 'poor_accuracy');
});

test('same-type cooldown, per type', () => {
  let acc = noteReport(newAccount(NOW - 10 * H), 'jam', NOW);
  const r = cooldownOk(acc, 'jam', NOW + 30_000);
  assert.equal(r.ok, false);
  assert.equal(r.retryAfterS, 90);
  assert.equal(cooldownOk(acc, 'accident', NOW + 30_000).ok, true);
  assert.equal(cooldownOk(acc, 'jam', NOW + COOLDOWNS.jam).ok, true);
  acc = noteReport(acc, 'police', NOW);
  assert.equal(cooldownOk(acc, 'police', NOW + 3 * M).ok, false);
  assert.equal(cooldownOk(acc, 'police', NOW + 5 * M).ok, true);
});

test('hourly cap across types', () => {
  let acc = null;
  const types = ['jam', 'accident', 'hazard', 'flood'];
  for (let i = 0; i < HOURLY_CAP; i++) acc = noteReport(acc, types[i % 4], NOW + i * 2 * M);
  const t = NOW + HOURLY_CAP * 2 * M; // 40 min after the first
  const r = cooldownOk(acc, 'traffic_light', t);
  assert.equal(r.ok, false);
  assert.equal(r.retryAfterS, 20 * 60);
  assert.equal(cooldownOk(acc, 'traffic_light', NOW + H).ok, true);
  assert.ok(acc.recentReports.length <= MAX_KEPT_REPORT_TIMES);
});

test('limits use report time, so a queued report is judged in its own hour', () => {
  // Live jam at NOW; a jam queued 10 min earlier arrives just after.
  let acc = noteReport(newAccount(NOW - 10 * H), 'jam', NOW);
  assert.equal(cooldownOk(acc, 'jam', NOW - 10 * M, NOW + M).ok, true);
  const clash = cooldownOk(acc, 'jam', NOW - M, NOW + M);
  assert.equal(clash.ok, false, 'within 2 min of the live one, in either order');
  assert.equal(clash.retryAfterS, 60, 'wait counted from now for a new report');
  acc = noteReport(acc, 'jam', NOW - 10 * M, NOW + M);
  assert.deepEqual(acc.recentReports.map((r) => r.at), [NOW - 10 * M, NOW]);

  // 20 reports in one hour three hours ago fill that hour, not this one.
  let busy = null;
  const types = ['jam', 'accident', 'hazard', 'flood'];
  for (let i = 0; i < HOURLY_CAP; i++) busy = noteReport(busy, types[i % 4], NOW - 3 * H + i * 2 * M, NOW);
  assert.equal(cooldownOk(busy, 'police', NOW - 3 * H + 50 * M, NOW).ok, false);
  assert.equal(cooldownOk(busy, 'police', NOW, NOW).ok, true);
});

test('uploads are capped per hour of arrival', () => {
  let acc = null;
  for (let i = 0; i < UPLOAD_HOURLY_CAP; i++) acc = noteReport(acc, 'hazard', NOW - 20 * H + i * 3 * M, NOW + i * 1000);
  const t = NOW + UPLOAD_HOURLY_CAP * 1000;
  const r = uploadOk(acc, t);
  assert.equal(r.ok, false);
  assert.equal(r.retryAfterS, 3600 - UPLOAD_HOURLY_CAP);
  assert.equal(uploadOk(acc, NOW + H).ok, true);
  assert.ok(acc.recentUploads.length <= UPLOAD_HOURLY_CAP);
});

test('account record holds counters and timestamps only', () => {
  const acc = noteReport(null, 'jam', NOW);
  assert.deepEqual(Object.keys(acc).sort(), ['createdAt', 'gone', 'goneContradicted', 'published', 'recentReports', 'recentUploads', 'rejected']);
  assert.equal(JSON.stringify(acc).includes('lat'), false);
});

test('trust matures over 72 hours from a floor of 0.2', () => {
  const acc = newAccount(NOW);
  assert.equal(accountTrust(acc, NOW), NEW_ACCOUNT_FLOOR);
  assert.equal(accountTrust(null, NOW), NEW_ACCOUNT_FLOOR);
  assert.equal(maturity(acc, NOW + 36 * H), 0.5);
  assert.equal(accountTrust(acc, NOW + 36 * H), 0.5);
  assert.equal(accountTrust(acc, NOW + 72 * H), 1);
  assert.equal(accountTrust(acc, NOW + 500 * H), 1);
});

test('rejected reports and contradicted gone votes lower trust', () => {
  const old = NOW - 30 * 24 * H;
  const clean = { ...newAccount(old), published: 12 };
  const bad = { ...newAccount(old), published: 1, rejected: 6 };
  assert.equal(accountTrust(clean, NOW), 1);
  assert.ok(accountTrust(bad, NOW) < 0.5);
  const griefer = { ...newAccount(old), gone: 10, goneContradicted: 9 };
  assert.ok(accountTrust(griefer, NOW) < 0.4, String(accountTrust(griefer, NOW)));
  const honest = { ...newAccount(old), gone: 10, goneContradicted: 0 };
  assert.equal(accountTrust(honest, NOW), 1);
});

test('new accounts with rejections fall under the publish threshold', () => {
  const fresh = newAccount(NOW);
  assert.ok(accountTrust(fresh, NOW) >= MIN_TRUST_TO_PUBLISH);
  const freshBad = { ...fresh, rejected: 3 };
  assert.ok(accountTrust(freshBad, NOW) < MIN_TRUST_TO_PUBLISH);
});
