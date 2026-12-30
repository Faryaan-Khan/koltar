/**
 * Storage interface shared by the in-memory and D1 stores.
 *
 * Times are milliseconds since the epoch. Every `purge*` method takes a cutoff
 * time and deletes what is older than it. Every method is async.
 *
 * Reports (stored shape: reports/lifecycle.js newReport, plus the fields the
 * API adds: routable, publishedAt, endedAt, settledAt)
 *   putReport(report)                       insert or replace by id
 *   getReport(id)                           report or null
 *   reportsInCells(cells, { since })        reports whose `gh5` is in `cells`, created at or after `since`
 *   reportsInBox(box, { now })              published, unexpired, inside { south, west, north, east }
 *   activeReports({ area?, now })           status 'published' and expiresAt > now
 *   pendingReports({ now, limit })          status 'pending' and unexpired, highest confidence first
 *   routableReports({ now })                published, unexpired, routable
 *   reportsToSettle({ now, limit })         published or pending, expired, settledAt not set
 *   endedReports({ since, now, limit })     once published, ended in (since, now]
 *   stripReportAccounts(before)             sets uid and clientId to null on reports created
 *                                           before `before`; returns count (docs/privacy.md)
 *
 * Idempotency (offline queue retries; one record per account and clientId)
 *   getIdempotency(uid, clientId)           { uid, clientId, reportId, merged, at, voteAt, withdrawnAt }
 *                                           or null; `at` is the arrival, `voteAt` the time of the
 *                                           still_there vote a merged upload wrote (null if none),
 *                                           `withdrawnAt` when the upload was withdrawn (null if not)
 *   idempotencyForReport(uid, reportId)     this account's records for the report, oldest arrival first
 *   putIdempotency(record)
 *   purgeIdempotency(before)                returns count
 *
 * Votes (one per account per report; a later vote replaces the earlier one)
 *   putVote({ reportId, uid, kind, at, contradicted? })   kind: 'still_there' | 'gone'
 *   votesFor(reportId)                      [{ reportId, uid, kind, at, contradicted }]
 *   deleteVote(reportId, uid)               true when there was one
 *   purgeVotes(before)                      deletes votes cast before `before`; returns them
 *
 * Accounts (reputation only, no personal data)
 *   getAccount(uid)                         { uid, createdAt, published, rejected, gone,
 *                                             goneContradicted, recentReports: [{ type, at }],
 *                                             recentUploads: [ms] } or null
 *   putAccount(account)
 *
 * Warnings (official, ingested)
 *   putWarning(warning)                     insert or replace by id
 *   getWarning(id)
 *   activeWarnings(now)                     active !== false and (no expiresAt or expiresAt > now)
 *   endedWarnings({ since })                active === false and endedAt >= since
 *
 * Small state (last warnings poll, cached closures)
 *   getMeta(key) / putMeta(key, value)      value is any JSON value
 *
 * Probes (live traffic; see docs/privacy.md)
 *   putProbeBatch(batch)                    { id, receivedAt, area, points: [...] }
 *   takeProbeBatches({ before, limit })     returns and deletes batches received before `before`
 *   purgeProbes(before)                     returns count
 *
 * Segment speeds (k-anonymous road speeds, 90 days; one row per way, direction and hour)
 *   putSegmentSpeeds(speeds, at)            validated speeds (traffic/speeds.js); returns count
 *   segmentSpeedsNear(box, { since })       latest per way and direction with a point in the box,
 *                                           measured at or after `since`: [{ ...speed, updatedAt }]
 *   purgeSegmentSpeeds(before)              returns count
 *
 * Devices (push registrations; no account id, no location history)
 *   putDevice(device)                       { key, token, lang, cells, area, topics, subscribed, updatedAt }
 *   getDevice(key)
 *   devicesToSync({ limit })                devices whose `subscribed` topics differ from `topics`
 *   purgeDevices(before)                    deletes devices not updated since `before`; returns them
 *
 * Admin closures
 *   putAdminClosure(closure)                { id, polygon, until, reason, createdAt, createdBy }
 *   getAdminClosure(id)
 *   deleteAdminClosure(id)                  true when it existed
 *   activeAdminClosures(now)                until > now
 */
export const STORE_METHODS = Object.freeze([
  'putReport',
  'getReport',
  'reportsInCells',
  'reportsInBox',
  'activeReports',
  'pendingReports',
  'routableReports',
  'reportsToSettle',
  'endedReports',
  'stripReportAccounts',
  'getIdempotency',
  'idempotencyForReport',
  'putIdempotency',
  'purgeIdempotency',
  'putVote',
  'votesFor',
  'deleteVote',
  'purgeVotes',
  'getAccount',
  'putAccount',
  'putWarning',
  'getWarning',
  'activeWarnings',
  'endedWarnings',
  'getMeta',
  'putMeta',
  'putProbeBatch',
  'takeProbeBatches',
  'purgeProbes',
  'putSegmentSpeeds',
  'segmentSpeedsNear',
  'purgeSegmentSpeeds',
  'putDevice',
  'getDevice',
  'devicesToSync',
  'purgeDevices',
  'putAdminClosure',
  'getAdminClosure',
  'deleteAdminClosure',
  'activeAdminClosures',
]);

export const HOUR_MS = 3_600_000;

/** Hour bucket used by the segment speed table. */
export const hourOf = (ms) => Math.floor(ms / HOUR_MS);

/** Do two topic lists hold the same topics? */
export function sameTopics(a = [], b = []) {
  if (a.length !== b.length) return false;
  const s = new Set(a);
  return b.every((t) => s.has(t));
}

/** Throws when a store object lacks one of the interface methods. */
export function assertStore(store) {
  const missing = STORE_METHODS.filter((m) => typeof store?.[m] !== 'function');
  if (missing.length) throw new Error(`Store is missing: ${missing.join(', ')}`);
  return store;
}
