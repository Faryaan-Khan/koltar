// Reports older than 30 days keep no account id (docs/privacy.md). Everything
// that reads a report must still work on them.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { assess } from '../src/reports/score.js';
import { settleExpired } from '../src/api/service.js';
import { MemoryStore } from '../src/store/memory.js';
import { encode } from '../src/lib/geohash.js';
import { makeHarness } from './helpers/app.js';
import { NOW, PAILLES_M1, iso, offset } from './helpers.js';

const M = 60_000;
const D = 24 * 60 * M;

function stored(over = {}) {
  const { lat, lng } = over.lat != null ? over : PAILLES_M1;
  return {
    id: 'r_old', clientId: null, uid: null, type: 'camera', subtype: 'fixed', lat, lng, heading: 180,
    gh5: encode(lat, lng, 5), gh7: encode(lat, lng, 7), area: 'mauritius', createdAt: NOW - 40 * D,
    expiresAt: NOW + 20 * D, until: null, status: 'published', confidence: 0.6, confirmations: 3,
    establishedConfirmations: 3, goneVotes: 0, lastConfirmedAt: NOW - D, reporterTrust: 1, reporterPublished: 2,
    routable: false, publishedAt: NOW - 40 * D, endedAt: null, settledAt: null, ...over,
  };
}

const established = (store, uid) =>
  store.putAccount({ uid, createdAt: NOW - 10 * D, published: 3, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] });

const voteFix = (p = PAILLES_M1) => ({ lat: p.lat + 0.0002, lng: p.lng, accuracyM: 8, at: iso(NOW - 2000) });

test('score: account-less nearby reports count as separate accounts, never as the reporter', () => {
  const report = { id: 'r_1', uid: null, type: 'jam', subtype: 'heavy', ...PAILLES_M1, heading: 180, createdAt: NOW, expiresAt: NOW + 30 * M, status: 'published', reporterTrust: 1 };
  const near = (id, north) => ({ ...report, id, ...offset(PAILLES_M1, north), reporterTrust: 0.8 });
  const ctx = { nearby: [near('a', 50), near('b', 100)], votes: [], reporterTrust: 1, reporterHistory: { published: 2, rejected: 0 }, now: NOW + M };
  assert.equal(assess(report, ctx).detail.corroborators, 2);
});

test('settling an account-less report credits nobody and does not fail', async () => {
  const store = new MemoryStore();
  await store.putReport(stored({ expiresAt: NOW - M }));
  const res = await settleExpired({ store }, NOW);
  assert.deepEqual(res, { settled: 1, credited: 0 });
  assert.equal((await store.getReport('r_old')).settledAt, NOW);
});

test('votes, removal and admin review work on an account-less report', async () => {
  const h = makeHarness({ now: NOW });
  for (const uid of ['u_a', 'u_b', 'u_c']) await established(h.store, uid);
  await h.store.putReport(stored({ type: 'hazard', subtype: 'object', expiresAt: NOW + 30 * M, establishedConfirmations: 0 }));

  const still = await h.call('POST', '/v1/reports/r_old/votes', { uid: 'u_a', body: { vote: 'still_there', fix: voteFix() } });
  assert.equal(still.status, 200);

  await h.store.putReport(stored({ id: 'r_rev', type: 'hazard', subtype: 'object', status: 'published', expiresAt: NOW + 30 * M }));
  const review = await h.call('POST', '/v1/admin/reports/r_rev/review', { uid: 'u_admin', admin: true, mfa: true, body: { decision: 'reject' } });
  assert.equal(review.status, 200);
  assert.equal(review.body.report.status, 'rejected');

  await h.call('POST', '/v1/reports/r_old/votes', { uid: 'u_b', body: { vote: 'gone', fix: voteFix() } });
  const gone = await h.call('POST', '/v1/reports/r_old/votes', { uid: 'u_c', body: { vote: 'gone', fix: voteFix() } });
  assert.deepEqual(gone.body, { ok: true, removed: true });
  assert.equal((await h.store.getReport('r_old')).status, 'removed');
  assert.equal(await h.store.getAccount(null), null, 'no account record made for a missing id');
});
