import { test } from 'node:test';
import assert from 'node:assert/strict';
import { assess, TAU_ROUTE, NEW_ACCOUNT_CAP } from '../src/reports/score.js';
import { NOW, PAILLES_M1, PHOENIX, PORT_LOUIS, offset } from './helpers.js';

const M = 60_000;

function report(over = {}) {
  return {
    id: 'r_1',
    uid: 'u_reporter',
    type: 'closure',
    subtype: 'closed',
    lat: PHOENIX.lat,
    lng: PHOENIX.lng,
    heading: 0,
    createdAt: NOW,
    expiresAt: NOW + 6 * 3600_000,
    status: 'published',
    reporterTrust: 1,
    ...over,
  };
}
const still = (uid, trust, at = NOW + 2 * M, published = 0) => ({ uid, kind: 'still_there', at, trust, published });
const gone = (uid, trust, at = NOW + 5 * M) => ({ uid, kind: 'gone', at, trust });
const ctx = (over = {}) => ({ nearby: [], votes: [], reporterTrust: 1, reporterHistory: { published: 4, rejected: 0 }, measuredKph: null, freeFlowKph: null, rainWarning: false, now: NOW + 5 * M, ...over });

test('lone report from a good account is published but not routable', () => {
  const a = assess(report(), ctx());
  assert.equal(a.decision, 'publish');
  assert.equal(a.routable, false);
  assert.ok(a.confidence > 0 && a.confidence < TAU_ROUTE);
  assert.ok(a.flags.includes('no_independent_evidence'));
  assert.deepEqual(Object.keys(a.components).sort(), ['c', 'g', 'i', 'r']);
  assert.equal(a.confidence, Math.round(a.confidence * 1000) / 1000);
});

test('single fake closure from a brand-new account never routes', () => {
  const a = assess(report({ reporterTrust: 0.2 }), ctx({ reporterTrust: 0.2, reporterHistory: { published: 0, rejected: 0 } }));
  assert.equal(a.routable, false);
});

test('closure confirmed by two established drivers is routable', () => {
  const a = assess(report(), ctx({ votes: [still('u_a', 1), still('u_b', 0.9)] }));
  assert.equal(a.decision, 'publish');
  assert.equal(a.detail.establishedCorroborators, 2);
  assert.ok(a.confidence >= TAU_ROUTE, String(a.confidence));
  assert.equal(a.routable, true);
});

test('one corroborator with a track record counts as independent evidence', () => {
  const a = assess(report(), ctx({ votes: [still('u_a', 0.9, NOW + M, 7)] }));
  assert.equal(a.components.i, 1);
  assert.equal(a.routable, true);
});

test('Sybil: 10 brand-new accounts confirming a closure do not make it routable', () => {
  const votes = Array.from({ length: 10 }, (_, k) => still(`u_new${k}`, 0.2));
  for (const reporterTrust of [0.2, 1]) {
    const a = assess(report({ reporterTrust }), ctx({ votes, reporterTrust }));
    assert.equal(a.routable, false, `reporterTrust ${reporterTrust}`);
    assert.ok(a.detail.effectiveCorroborators <= NEW_ACCOUNT_CAP);
    assert.equal(a.detail.establishedCorroborators, 0);
  }
  // Even with 100 of them.
  const many = Array.from({ length: 100 }, (_, k) => still(`u_new${k}`, 0.2));
  assert.equal(assess(report(), ctx({ votes: many })).routable, false);
  // Fresh accounts that have "published" reports still are not established.
  const seasoned = Array.from({ length: 10 }, (_, k) => still(`u_new${k}`, 0.2, NOW + M, 3));
  assert.equal(assess(report(), ctx({ votes: seasoned })).routable, false);
});

test('reporter cannot corroborate their own report', () => {
  const a = assess(report(), ctx({ votes: [still('u_reporter', 1)], nearby: [report({ id: 'r_2' })] }));
  assert.equal(a.detail.corroborators, 0);
});

test('nearby reports corroborate only on the same side of the road', () => {
  const same = report({ id: 'r_2', uid: 'u_a', ...offset(PHOENIX, 200), heading: 10, reporterTrust: 1 });
  const opposite = report({ id: 'r_3', uid: 'u_b', ...offset(PHOENIX, 100), heading: 185, reporterTrust: 1 });
  const far = report({ id: 'r_4', uid: 'u_c', ...PORT_LOUIS, reporterTrust: 1 });
  const otherType = report({ id: 'r_5', uid: 'u_d', type: 'jam', subtype: 'heavy', reporterTrust: 1 });
  const a = assess(report(), ctx({ nearby: [same, opposite, far, otherType] }));
  assert.equal(a.detail.corroborators, 1);
});

test('impassable flood during a rain warning has independent evidence', () => {
  const flood = report({ type: 'flood', subtype: 'impassable', heading: null });
  const dry = assess(flood, ctx({ votes: [still('u_a', 1)] }));
  const wet = assess(flood, ctx({ votes: [still('u_a', 1)], rainWarning: true }));
  assert.equal(dry.components.i, 0);
  assert.equal(wet.components.i, 1);
  assert.equal(dry.routable, false);
  assert.equal(wet.routable, true);
  assert.equal(assess(report({ type: 'flood', subtype: 'passable', heading: null }), ctx({ rainWarning: true })).routable, false);
});

test('jam backed by measured speeds; flowing traffic lowers confidence', () => {
  const jam = report({ type: 'jam', subtype: 'heavy', ...PAILLES_M1 });
  const base = assess(jam, ctx());
  const slow = assess(jam, ctx({ measuredKph: 14, freeFlowKph: 80 }));
  const flowing = assess(jam, ctx({ measuredKph: 78, freeFlowKph: 80 }));
  assert.equal(slow.components.i, 1);
  assert.ok(slow.confidence > base.confidence);
  assert.ok(flowing.flags.includes('traffic_flowing'));
  assert.ok(flowing.confidence < base.confidence);
  assert.equal(slow.routable, false); // jams never close roads
});

test('gone votes: two distinct established voters remove an unconfirmed report', () => {
  const r = report({ type: 'accident', subtype: 'minor', createdAt: NOW - 40 * M });
  const now = NOW + 5 * M;
  const a = assess(r, ctx({ now, votes: [gone('u_a', 1, now - M), gone('u_b', 0.8, now)] }));
  assert.equal(a.decision, 'remove');
  assert.ok(a.components.g > 0);
});

test('one gone vote never removes', () => {
  const r = report({ type: 'accident', subtype: 'minor', createdAt: NOW - 40 * M });
  const a = assess(r, ctx({ votes: [gone('u_a', 1)] }));
  assert.equal(a.decision, 'publish');
  assert.ok(a.flags.includes('gone_votes'));
});

test('recent confirmations outweigh gone votes', () => {
  const r = report({ type: 'police', subtype: 'visible', createdAt: NOW - 40 * M });
  const votes = [still('u_s1', 1, NOW + M), still('u_s2', 1, NOW + 2 * M), gone('u_a', 1), gone('u_b', 1)];
  assert.equal(assess(r, ctx({ votes })).decision, 'publish');
});

test('fresh accounts cannot gang up to remove a report a trusted driver just made', () => {
  const r = report({ type: 'police', subtype: 'visible', createdAt: NOW });
  const votes = Array.from({ length: 30 }, (_, k) => gone(`u_new${k}`, 0.2));
  assert.equal(assess(r, ctx({ votes })).decision, 'publish');
});

test('old confirmations do not block removal', () => {
  const r = report({ type: 'jam', subtype: 'heavy', createdAt: NOW - 60 * M });
  const now = NOW;
  const votes = [still('u_s1', 1, now - 45 * M), still('u_s2', 1, now - 40 * M), gone('u_a', 0.6, now - 2 * M), gone('u_b', 0.6, now)];
  assert.equal(assess(r, ctx({ votes, now })).decision, 'remove');
});

test('a later still_there vote replaces the same account’s gone vote', () => {
  const r = report({ type: 'accident', subtype: 'minor', createdAt: NOW - 40 * M });
  const votes = [gone('u_a', 1, NOW), gone('u_b', 1, NOW), still('u_b', 1, NOW + 2 * M)];
  const a = assess(r, ctx({ votes }));
  assert.equal(a.detail.goneVoters, 1);
  assert.equal(a.decision, 'publish');
});

test('low-trust reporter goes to pending, and is promoted only with strong evidence', () => {
  const r = report({ type: 'hazard', subtype: 'oil', reporterTrust: 0.05 });
  const c = { reporterTrust: 0.05, reporterHistory: { published: 0, rejected: 5 } };
  const a = assess(r, ctx(c));
  assert.equal(a.decision, 'pending');
  assert.ok(a.flags.includes('low_trust_reporter'));
  const votes = [still('u_a', 1, NOW, 5), still('u_b', 1, NOW, 2), still('u_c', 1)];
  assert.equal(assess(r, ctx({ ...c, votes })).decision, 'publish');
  const weak = [still('u_a', 1), still('u_b', 1)];
  assert.equal(assess(r, ctx({ ...c, votes: weak })).decision, 'pending');
});

test('rejections since the report lower reputation at once', () => {
  const clean = assess(report(), ctx());
  const later = assess(report(), ctx({ reporterHistory: { published: 0, rejected: 6 } }));
  assert.ok(later.components.r < clean.components.r);
});

test('two well-established but not perfect corroborators are enough', () => {
  const a = assess(report(), ctx({ votes: [still('u_a', 0.9), still('u_b', 0.9)] }));
  assert.equal(a.routable, true, String(a.confidence));
});
