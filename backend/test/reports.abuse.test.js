import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateReportInput } from '../src/reports/types.js';
import {
  checkFix,
  cooldownOk,
  noteReport,
  newAccount,
  accountTrust,
  maturity,
  COOLDOWNS,
  HOURLY_CAP,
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

test('stale or future fixes are refused', () => {
  assert.equal(checkFix(input({ fix: fixAt(PAILLES_M1, { at: iso(NOW - 3 * M) }) }), NOW).error, 'stale_fix');
  assert.equal(checkFix(input({ fix: fixAt(PAILLES_M1, { at: iso(NOW + 45_000) }) }), NOW).error, 'stale_fix');
  assert.equal(checkFix(input({ fix: fixAt(PAILLES_M1, { at: iso(NOW + 20_000) }) }), NOW).ok, true);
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
  assert.ok(acc.recentAt.length <= HOURLY_CAP);
});

test('account record holds counters and timestamps only', () => {
  const acc = noteReport(null, 'jam', NOW);
  assert.deepEqual(Object.keys(acc).sort(), ['createdAt', 'gone', 'goneContradicted', 'lastByType', 'published', 'recentAt', 'rejected']);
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
