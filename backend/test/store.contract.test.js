// One behaviour suite for every store: the memory store always, the D1 store
// when a D1 binding is available (node:sqlite stand-in here).
import { describe, test, before } from 'node:test';
import assert from 'node:assert/strict';
import { MemoryStore } from '../src/store/memory.js';
import { D1Store } from '../src/store/d1.js';
import { STORE_METHODS, assertStore } from '../src/store/store.js';
import { encode } from '../src/lib/geohash.js';
import { createSqliteD1 } from './helpers/d1-sqlite.js';

const NOW = Date.parse('2026-12-30T08:00:00+04:00');
const M = 60_000;
const H = 60 * M;
const D = 24 * H;

function report(over = {}) {
  const lat = over.lat ?? -20.188;
  const lng = over.lng ?? 57.489;
  return {
    id: 'r_1',
    clientId: 'c_00000001',
    uid: 'u_a',
    type: 'jam',
    subtype: 'heavy',
    lat,
    lng,
    heading: 180,
    gh5: encode(lat, lng, 5),
    gh7: encode(lat, lng, 7),
    area: 'mauritius',
    createdAt: NOW,
    expiresAt: NOW + 30 * M,
    until: null,
    status: 'published',
    confidence: 0.3,
    confirmations: 0,
    goneVotes: 0,
    lastConfirmedAt: null,
    reporterTrust: 1,
    reporterPublished: 0,
    routable: false,
    publishedAt: NOW,
    endedAt: null,
    settledAt: null,
    ...over,
  };
}

const stores = [['memory', async () => new MemoryStore()]];
const sqlite = await createSqliteD1();
stores.push(['d1', async () => (sqlite ? new D1Store(await createSqliteD1()) : null)]);

for (const [name, make] of stores) {
  describe(`store contract: ${name}`, { skip: name === 'd1' && !sqlite ? 'no D1 binding (node:sqlite missing)' : false }, () => {
    let s;
    before(async () => {
      s = await make();
    });
    const fresh = async () => {
      s = await make();
      return s;
    };

    test('has every interface method', () => {
      assert.doesNotThrow(() => assertStore(s));
      for (const m of STORE_METHODS) assert.equal(typeof s[m], 'function', m);
    });

    test('reports: put, get, replace, copies', async () => {
      await fresh();
      const r = report();
      await s.putReport(r);
      const got = await s.getReport('r_1');
      assert.deepEqual(got, r);
      got.status = 'removed';
      assert.equal((await s.getReport('r_1')).status, 'published', 'returned object is a copy');
      await s.putReport({ ...r, confirmations: 2 });
      assert.equal((await s.getReport('r_1')).confirmations, 2);
      assert.equal(await s.getReport('nope'), null);
    });

    test('reports: by cells, by box, active, pending, routable', async () => {
      await fresh();
      const far = { lat: -20.286, lng: 57.497 };
      await s.putReport(report({ id: 'a' }));
      await s.putReport(report({ id: 'b', createdAt: NOW - 2 * H, expiresAt: NOW - H }));
      await s.putReport(report({ id: 'c', ...far, gh5: encode(far.lat, far.lng, 5), status: 'pending', confidence: 0.4, publishedAt: null }));
      await s.putReport(report({ id: 'd', status: 'pending', confidence: 0.6, publishedAt: null }));
      await s.putReport(report({ id: 'e', type: 'closure', subtype: 'closed', routable: true }));
      await s.putReport(report({ id: 'f', area: 'rodrigues', lat: -19.6833, lng: 63.4167, gh5: encode(-19.6833, 63.4167, 5) }));

      const gh5 = encode(-20.188, 57.489, 5);
      const inCell = (await s.reportsInCells([gh5], { since: NOW - H })).map((r) => r.id).sort();
      assert.deepEqual(inCell, ['a', 'd', 'e']);
      const many = Array.from({ length: 150 }, (_, i) => `zz${String(i).padStart(3, '0')}`);
      assert.equal((await s.reportsInCells([...many, gh5], { since: 0 })).length, 4, 'more cells than one statement takes');

      const box = { south: -20.2, west: 57.48, north: -20.18, east: 57.5 };
      assert.deepEqual((await s.reportsInBox(box, { now: NOW })).map((r) => r.id).sort(), ['a', 'e']);

      assert.deepEqual((await s.activeReports({ now: NOW })).map((r) => r.id).sort(), ['a', 'e', 'f']);
      assert.deepEqual((await s.activeReports({ area: 'rodrigues', now: NOW })).map((r) => r.id), ['f']);
      assert.deepEqual((await s.pendingReports({ now: NOW, limit: 10 })).map((r) => r.id), ['d', 'c'], 'highest confidence first');
      assert.deepEqual((await s.routableReports({ now: NOW })).map((r) => r.id), ['e']);
      assert.deepEqual(await s.routableReports({ now: NOW + D }), []);
    });

    test('reports: settle and ended', async () => {
      await fresh();
      await s.putReport(report({ id: 'old', expiresAt: NOW - M }));
      await s.putReport(report({ id: 'oldpending', status: 'pending', publishedAt: null, expiresAt: NOW - 2 * M }));
      await s.putReport(report({ id: 'settled', expiresAt: NOW - M, settledAt: NOW - M }));
      await s.putReport(report({ id: 'removed', status: 'removed', expiresAt: NOW - 3 * M, settledAt: NOW - 3 * M }));
      await s.putReport(report({ id: 'live' }));
      assert.deepEqual((await s.reportsToSettle({ now: NOW, limit: 10 })).map((r) => r.id), ['oldpending', 'old']);
      const ended = (await s.endedReports({ since: NOW - H, now: NOW })).map((r) => r.id).sort();
      assert.deepEqual(ended, ['old', 'removed', 'settled'], 'pending was never published');
    });

    test('idempotency records', async () => {
      await fresh();
      await s.putIdempotency({ uid: 'u_a', clientId: 'c_1', reportId: 'r_1', merged: false, at: NOW });
      await s.putIdempotency({ uid: 'u_a', clientId: 'c_2', reportId: 'r_2', merged: true, at: NOW - 2 * D });
      assert.deepEqual(await s.getIdempotency('u_a', 'c_1'), { uid: 'u_a', clientId: 'c_1', reportId: 'r_1', merged: false, at: NOW, voteAt: null, withdrawnAt: null });
      assert.equal((await s.getIdempotency('u_a', 'c_2')).merged, true);
      assert.equal(await s.getIdempotency('u_b', 'c_1'), null);
      assert.equal(await s.purgeIdempotency(NOW - D), 1);
      assert.equal(await s.getIdempotency('u_a', 'c_2'), null);
    });

    test('idempotency records: by report, with the merge vote and withdrawal', async () => {
      await fresh();
      await s.putIdempotency({ uid: 'u_a', clientId: 'c_2', reportId: 'r_9', merged: true, at: NOW, voteAt: NOW - 5000 });
      await s.putIdempotency({ uid: 'u_a', clientId: 'c_1', reportId: 'r_9', merged: true, at: NOW - M, voteAt: null });
      await s.putIdempotency({ uid: 'u_a', clientId: 'c_3', reportId: 'r_8', merged: false, at: NOW });
      await s.putIdempotency({ uid: 'u_b', clientId: 'c_1', reportId: 'r_9', merged: true, at: NOW });
      const mine = await s.idempotencyForReport('u_a', 'r_9');
      assert.deepEqual(mine.map((r) => r.clientId), ['c_1', 'c_2'], 'oldest arrival first');
      assert.equal(mine[1].voteAt, NOW - 5000);
      assert.equal(mine[0].withdrawnAt, null);
      await s.putIdempotency({ ...mine[1], withdrawnAt: NOW + 1000 });
      assert.equal((await s.getIdempotency('u_a', 'c_2')).withdrawnAt, NOW + 1000);
      assert.deepEqual(await s.idempotencyForReport('u_c', 'r_9'), []);
    });

    test('votes: one per account, replaced', async () => {
      await fresh();
      await s.putVote({ reportId: 'r_1', uid: 'u_b', kind: 'gone', at: NOW });
      await s.putVote({ reportId: 'r_1', uid: 'u_c', kind: 'still_there', at: NOW + 1 });
      await s.putVote({ reportId: 'r_1', uid: 'u_b', kind: 'still_there', at: NOW + 2, contradicted: true });
      const votes = await s.votesFor('r_1');
      assert.equal(votes.length, 2);
      assert.deepEqual(votes.find((v) => v.uid === 'u_b'), { reportId: 'r_1', uid: 'u_b', kind: 'still_there', at: NOW + 2, contradicted: true });
      assert.equal(votes.find((v) => v.uid === 'u_c').contradicted, false);
      assert.deepEqual(await s.votesFor('r_2'), []);
    });

    test('votes: delete one account\'s vote', async () => {
      await fresh();
      await s.putVote({ reportId: 'r_1', uid: 'u_b', kind: 'still_there', at: NOW });
      await s.putVote({ reportId: 'r_1', uid: 'u_c', kind: 'gone', at: NOW + 1 });
      assert.equal(await s.deleteVote('r_1', 'u_b'), true);
      assert.equal(await s.deleteVote('r_1', 'u_b'), false);
      assert.equal(await s.deleteVote('r_2', 'u_b'), false);
      assert.deepEqual((await s.votesFor('r_1')).map((v) => v.uid), ['u_c']);
    });

    test('votes: purge returns and deletes votes cast before the cutoff', async () => {
      await fresh();
      await s.putVote({ reportId: 'r_1', uid: 'u_b', kind: 'still_there', at: NOW - 31 * D });
      await s.putVote({ reportId: 'r_1', uid: 'u_c', kind: 'gone', at: NOW - 30 * D, contradicted: true });
      await s.putVote({ reportId: 'r_2', uid: 'u_b', kind: 'gone', at: NOW - 40 * D });
      await s.putVote({ reportId: 'r_2', uid: 'u_d', kind: 'still_there', at: NOW });
      const purged = await s.purgeVotes(NOW - 30 * D);
      assert.deepEqual(purged, [
        { reportId: 'r_2', uid: 'u_b', kind: 'gone', at: NOW - 40 * D, contradicted: false },
        { reportId: 'r_1', uid: 'u_b', kind: 'still_there', at: NOW - 31 * D, contradicted: false },
      ]);
      assert.deepEqual((await s.votesFor('r_1')).map((v) => v.uid), ['u_c'], 'a vote at the cutoff stays');
      assert.deepEqual((await s.votesFor('r_2')).map((v) => v.uid), ['u_d']);
      assert.deepEqual(await s.purgeVotes(NOW - 30 * D), []);
    });

    test('reports: strip account ids from reports created before the cutoff', async () => {
      await fresh();
      await s.putReport(report({ id: 'old', createdAt: NOW - 31 * D, expiresAt: NOW - 31 * D + 30 * M, status: 'removed' }));
      await s.putReport(report({ id: 'camera', type: 'camera', subtype: 'fixed', createdAt: NOW - 35 * D, expiresAt: NOW + 20 * D }));
      await s.putReport(report({ id: 'edge', createdAt: NOW - 30 * D }));
      await s.putReport(report({ id: 'new' }));
      assert.equal(await s.stripReportAccounts(NOW - 30 * D), 2);
      for (const id of ['old', 'camera']) {
        const r = await s.getReport(id);
        assert.equal(r.uid, null, id);
        assert.equal(r.clientId, null, id);
        assert.equal(r.lat, -20.188, 'the rest of the record stays');
      }
      assert.equal((await s.getReport('edge')).uid, 'u_a', 'a report at the cutoff keeps its id');
      assert.equal((await s.getReport('new')).clientId, 'c_00000001');
      assert.deepEqual((await s.activeReports({ now: NOW })).map((r) => r.id).sort(), ['camera', 'edge', 'new'], 'still listed');
      assert.equal(await s.stripReportAccounts(NOW - 30 * D), 0, 'nothing left to strip');
      await s.putReport({ ...(await s.getReport('camera')), confirmations: 4 });
      assert.equal((await s.getReport('camera')).confirmations, 4, 'an account-less report can be stored again');
    });

    test('accounts', async () => {
      await fresh();
      const a = { uid: 'u_a', createdAt: NOW, published: 1, rejected: 0, gone: 2, goneContradicted: 1, recentReports: [{ type: 'jam', at: NOW }], recentUploads: [NOW] };
      await s.putAccount(a);
      assert.deepEqual(await s.getAccount('u_a'), a);
      await s.putAccount({ ...a, published: 2 });
      assert.equal((await s.getAccount('u_a')).published, 2);
      assert.equal(await s.getAccount('u_x'), null);
    });

    test('warnings: active, expired, ended', async () => {
      await fresh();
      await s.putWarning({ id: 'w_a', kind: 'rain', level: 'heavy', area: 'mauritius', expiresAt: NOW + H, active: true });
      await s.putWarning({ id: 'w_b', kind: 'cyclone', level: 'class_2', area: 'mauritius', expiresAt: null, active: true });
      await s.putWarning({ id: 'w_c', kind: 'rain', level: 'heavy', area: 'rodrigues', expiresAt: NOW - M, active: true });
      await s.putWarning({ id: 'w_d', kind: 'rain', level: 'torrential', area: 'rodrigues', expiresAt: null, active: false, endedAt: NOW - M });
      assert.deepEqual((await s.activeWarnings(NOW)).map((w) => w.id), ['w_a', 'w_b']);
      assert.deepEqual((await s.endedWarnings({ since: NOW - H })).map((w) => w.id), ['w_d']);
      assert.deepEqual(await s.endedWarnings({ since: NOW }), []);
      assert.equal((await s.getWarning('w_b')).level, 'class_2');
    });

    test('meta', async () => {
      await fresh();
      assert.equal(await s.getMeta('k'), null);
      await s.putMeta('k', { source: null, at: NOW });
      assert.deepEqual(await s.getMeta('k'), { source: null, at: NOW });
      await s.putMeta('k', [1, 2]);
      assert.deepEqual(await s.getMeta('k'), [1, 2]);
    });

    test('probes: take deletes, purge drops old', async () => {
      await fresh();
      const pts = [{ lat: -20.2, lng: 57.5, t: 1, speedKph: 40, heading: 90, accuracyM: 5 }];
      await s.putProbeBatch({ id: 'b1', receivedAt: NOW - 2 * M, area: 'mauritius', points: pts });
      await s.putProbeBatch({ id: 'b2', receivedAt: NOW - M, area: 'mauritius', points: pts });
      await s.putProbeBatch({ id: 'b3', receivedAt: NOW, area: 'mauritius', points: pts });
      await s.putProbeBatch({ id: 'b4', receivedAt: NOW - 20 * M, area: 'mauritius', points: pts });
      assert.equal(await s.purgeProbes(NOW - 15 * M), 1);
      const taken = await s.takeProbeBatches({ before: NOW, limit: 1 });
      assert.deepEqual(taken.map((b) => b.id), ['b1']);
      assert.deepEqual(taken[0].points, pts);
      assert.deepEqual((await s.takeProbeBatches({ before: NOW, limit: 10 })).map((b) => b.id), ['b2']);
      assert.deepEqual((await s.takeProbeBatches({ before: NOW + 1, limit: 10 })).map((b) => b.id), ['b3']);
      assert.deepEqual(await s.takeProbeBatches({ before: NOW + 1, limit: 10 }), []);
    });

    test('segment speeds: latest per way, near a box, hourly rows, purge', async () => {
      await fresh();
      const sp = (over) => ({ wayId: 10, dir: 'fwd', kph: 20, freeFlowKph: 60, samples: 5, distinctTrips: 3, at: { lat: -20.2, lng: 57.49, bearing: 180 }, ...over });
      assert.equal(await s.putSegmentSpeeds([sp(), sp({ wayId: 11 }), sp({ wayId: 12, at: { lat: -20.4, lng: 57.6, bearing: 0 } })], NOW - 2 * H), 3);
      await s.putSegmentSpeeds([sp({ kph: 12 })], NOW - 5 * M);
      await s.putSegmentSpeeds([sp({ kph: 50 })], NOW - 6 * M); // older in the same hour: ignored
      const box = { south: -20.21, west: 57.48, north: -20.19, east: 57.5 };
      const near = await s.segmentSpeedsNear(box, { since: 0 });
      assert.equal(near.length, 2);
      const w10 = near.find((x) => x.wayId === 10);
      assert.equal(w10.kph, 12);
      assert.equal(w10.updatedAt, NOW - 5 * M);
      assert.deepEqual(w10.at, { lat: -20.2, lng: 57.49, bearing: 180 });
      assert.deepEqual((await s.segmentSpeedsNear(box, { since: NOW - 10 * M })).map((x) => x.wayId), [10]);
      assert.equal(await s.purgeSegmentSpeeds(NOW - H), 3);
      assert.equal((await s.segmentSpeedsNear(box, { since: 0 })).length, 1);
    });

    test('devices: sync list and 30-day purge', async () => {
      await fresh();
      const dev = (over) => ({ key: 'k1', token: 't'.repeat(40), lang: 'fr', area: 'mauritius', cells: ['mk2e8f'], topics: ['cell_mk2e8f_fr', 'area_mauritius_fr'], subscribed: [], updatedAt: NOW, ...over });
      await s.putDevice(dev());
      await s.putDevice(dev({ key: 'k2', subscribed: ['area_mauritius_fr', 'cell_mk2e8f_fr'] }));
      await s.putDevice(dev({ key: 'k3', updatedAt: NOW - 31 * D }));
      assert.deepEqual((await s.getDevice('k1')).topics, ['cell_mk2e8f_fr', 'area_mauritius_fr']);
      assert.deepEqual((await s.devicesToSync({ limit: 10 })).map((d) => d.key), ['k3', 'k1']);
      const purged = await s.purgeDevices(NOW - 30 * D);
      assert.deepEqual(purged.map((d) => d.key), ['k3']);
      assert.equal(purged[0].token, 't'.repeat(40));
      assert.equal(await s.getDevice('k3'), null);
    });

    test('admin closures', async () => {
      await fresh();
      const polygon = { type: 'Polygon', coordinates: [[[57.5, -20.2], [57.51, -20.2], [57.51, -20.19], [57.5, -20.2]]] };
      await s.putAdminClosure({ id: 'c_1', polygon, until: NOW + H, reason: null, createdAt: NOW, createdBy: 'u_admin' });
      await s.putAdminClosure({ id: 'c_2', polygon, until: NOW - M, reason: null, createdAt: NOW - H, createdBy: 'u_admin' });
      assert.deepEqual((await s.activeAdminClosures(NOW)).map((c) => c.id), ['c_1']);
      assert.deepEqual((await s.getAdminClosure('c_1')).polygon, polygon);
      assert.equal(await s.deleteAdminClosure('c_1'), true);
      assert.equal(await s.deleteAdminClosure('c_1'), false);
      assert.deepEqual(await s.activeAdminClosures(NOW), []);
    });
  });
}
