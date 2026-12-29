/**
 * Storage interface shared by the in-memory and D1 stores.
 *
 * Reports
 *   putReport(report)                       insert or replace by id
 *   getReport(id)                           report or null
 *   reportsInCells(cells, { since })        reports whose `gh5` is in `cells`, newer than `since` (ms)
 *   activeReports({ area?, now })           reports with status 'published' and expiresAt > now
 *
 * Votes (one per account per report; a later vote replaces the earlier one)
 *   putVote({ reportId, uid, kind, at })    kind: 'still_there' | 'gone'
 *   votesFor(reportId)                      [{ reportId, uid, kind, at }]
 *
 * Accounts (reputation only, no personal data)
 *   getAccount(uid)                         { uid, createdAt, published, rejected, gone } or null
 *   putAccount(account)
 *
 * Warnings (official, ingested)
 *   putWarning(warning) / activeWarnings(now)
 *
 * Probes (live traffic; see docs/privacy.md)
 *   putProbeBatch(batch)                    { id, receivedAt, area, points: [...] }
 *   takeProbeBatches({ before, limit })     returns and deletes batches received before `before`
 *   purgeProbes(olderThanMs)                deletes anything older, returns count
 *
 * Every method is async.
 */
export const STORE_METHODS = Object.freeze([
  'putReport',
  'getReport',
  'reportsInCells',
  'activeReports',
  'putVote',
  'votesFor',
  'getAccount',
  'putAccount',
  'putWarning',
  'activeWarnings',
  'putProbeBatch',
  'takeProbeBatches',
  'purgeProbes',
]);
