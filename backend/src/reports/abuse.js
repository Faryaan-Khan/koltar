// Abuse controls for driver reports: GPS plausibility, rate limits and
// account trust.
//
// Accounts are anonymous Firebase users, so making a new one is cheap. Trust
// therefore grows with account age and with a record of reports that held up,
// and the account record keeps only counters and a few timestamps, never a
// location.
import { areaOf, haversineM } from '../lib/geo.js';
import { MINUTE, HOUR } from '../lib/time.js';
import { lifeOf } from './types.js';

export const MAX_REPORT_FROM_FIX_M = 500; // the reporter can see roughly this far ahead
export const MAX_VOTE_FROM_FIX_M = 1000; // voters pass a report and vote a little later
export const MAX_FIX_AGE_MS = 2 * MINUTE; // votes: older fixes may come from a different place
export const MAX_FIX_FUTURE_MS = 30 * 1000; // phone clocks drift; more than this is forged
export const MAX_FIX_ACCURACY_M = 100; // worse than this cannot place a report on a road
// A report made with no signal waits in the app's queue. Its time is the fix
// time, so it can arrive this late and still count, if its life has not ended.
export const MAX_UPLOAD_DELAY_MS = 24 * HOUR;

function checkPlace(point, fix, maxDistM) {
  if (fix.accuracyM > MAX_FIX_ACCURACY_M) return { ok: false, error: 'poor_accuracy' };
  if (haversineM(point, fix) > maxDistM) return { ok: false, error: 'too_far_from_fix' };
  return { ok: true };
}

/**
 * Checks that a point (a report being voted on) and the phone's fix are in the
 * service area, recent, precise enough and close to each other.
 * `fix` must already be validated (validateFix), with `at` in ms.
 */
export function checkFixAt(point, fix, now, maxDistM) {
  if (!areaOf(fix) || !areaOf(point)) return { ok: false, error: 'out_of_area' };
  if (fix.at > now + MAX_FIX_FUTURE_MS || now - fix.at > MAX_FIX_AGE_MS) return { ok: false, error: 'stale_fix' };
  return checkPlace(point, fix, maxDistM);
}

/** Time of a report: when its fix was taken, never later than its arrival. */
export const reportTimeOf = (input, now) => Math.min(input.fix.at, now);

/** End of a report's life with no votes: `until` for a closure that has one, else report time + life. */
export const lifeEndOf = (input, at) => input.until ?? at + lifeOf(input);

/**
 * Checks a validated report input (validateReportInput().value) against its
 * fix. The fix time is the report time, so it may be old: a report queued
 * offline is refused as report_too_old only once more than 24 h have passed or
 * its life has ended by the time it arrives.
 */
export function checkFix(input, now) {
  const { fix } = input;
  if (!areaOf(fix) || !areaOf(input)) return { ok: false, error: 'out_of_area' };
  if (fix.at > now + MAX_FIX_FUTURE_MS) return { ok: false, error: 'stale_fix' };
  const at = reportTimeOf(input, now);
  if (now - at > MAX_UPLOAD_DELAY_MS || lifeEndOf(input, at) <= now) return { ok: false, error: 'report_too_old' };
  return checkPlace(input, fix, MAX_REPORT_FROM_FIX_M);
}

// Same type by the same account: one jam report every 2 minutes is plenty for
// a driver stuck in it. Police, cameras and closures are the types people spam
// to troll, so they wait longer.
export const COOLDOWNS = Object.freeze({
  jam: 2 * MINUTE,
  police: 5 * MINUTE,
  accident: 2 * MINUTE,
  hazard: 2 * MINUTE,
  flood: 2 * MINUTE,
  closure: 5 * MINUTE,
  traffic_light: 5 * MINUTE,
  camera: 5 * MINUTE,
});
export const HOURLY_CAP = 20; // reports per account in any hour of report time, all types
// Uploads per account per rolling hour of arrival time. Report times can be up
// to a day old, so without this an account could send a day's worth of
// backdated reports at once. Twice the hourly cap lets a full hour's offline
// queue go up alongside a full hour of live reports.
export const UPLOAD_HOURLY_CAP = 2 * HOURLY_CAP;
// The account keeps report times as long as a late report could still clash
// with them, and at most this many.
export const KEEP_REPORT_TIMES_MS = MAX_UPLOAD_DELAY_MS + HOUR;
export const MAX_KEPT_REPORT_TIMES = 100;

const ceilS = (ms) => Math.max(1, Math.ceil(ms / 1000));
const waitOf = (type) => COOLDOWNS[type] ?? 2 * MINUTE;

/** Most report times in any one-hour window that contains `at`. */
function busiestHour(times, at) {
  let most = 0;
  for (const start of [at, ...times.filter((t) => t > at - HOUR && t <= at)]) {
    const n = times.filter((t) => t >= start && t < start + HOUR).length;
    most = Math.max(most, n);
  }
  return most;
}

/** Seconds until a new report of `type`, made now, would pass the same-type and hourly checks. */
function liveWaitS(log, type, now) {
  let wait = 0;
  for (const r of log) if (r.type === type) wait = Math.max(wait, r.at + waitOf(type) - now);
  const lastHour = log.map((r) => r.at).filter((t) => t > now - HOUR && t <= now).sort((a, b) => a - b);
  if (lastHour.length >= HOURLY_CAP) wait = Math.max(wait, lastHour[lastHour.length - HOURLY_CAP] + HOUR - now);
  return ceilS(wait);
}

/**
 * May this account make a report of `type` at report time `at`? Measured on
 * report times, so a queued report is judged against what the account
 * reported around the same time, in whatever order the uploads arrive.
 * `retryAfterS` is the wait, from `now`, before a new report of this type
 * would pass; the refused report itself never will, since its time is fixed.
 */
export function cooldownOk(account, type, at, now = at) {
  const log = account?.recentReports ?? [];
  const clash = log.some((r) => r.type === type && Math.abs(at - r.at) < waitOf(type));
  if (!clash && busiestHour(log.map((r) => r.at), at) < HOURLY_CAP) return { ok: true };
  return { ok: false, retryAfterS: liveWaitS(log, type, now) };
}

/** May this account upload another report now? Counts arrivals in the last hour. */
export function uploadOk(account, now) {
  const recent = (account?.recentUploads ?? []).filter((t) => now - t < HOUR);
  if (recent.length < UPLOAD_HOURLY_CAP) return { ok: true };
  return { ok: false, retryAfterS: ceilS(Math.min(...recent) + HOUR - now) };
}

/** A blank account record. `uid` is set by the caller. */
export function newAccount(now) {
  return { createdAt: now, published: 0, rejected: 0, gone: 0, goneContradicted: 0, recentReports: [], recentUploads: [] };
}

/**
 * Records a report made at `at` and uploaded at `now` (merged duplicates
 * included) for rate limiting. Returns a new account object.
 */
export function noteReport(account, type, at, now = at) {
  const base = account ?? newAccount(now);
  const recentReports = [...(base.recentReports ?? []), { type, at }]
    .filter((r) => now - r.at <= KEEP_REPORT_TIMES_MS)
    .sort((a, b) => a.at - b.at)
    .slice(-MAX_KEPT_REPORT_TIMES);
  const recentUploads = [...(base.recentUploads ?? []), now].filter((t) => now - t < HOUR).slice(-UPLOAD_HOURLY_CAP);
  const { lastByType, recentAt, ...rest } = base; // fields of the earlier record layout
  return { ...rest, recentReports, recentUploads };
}

export const ACCOUNT_MATURE_MS = 72 * HOUR; // an account counts fully after 3 days
export const NEW_ACCOUNT_FLOOR = 0.2; // a brand-new account still counts a little
export const MIN_TRUST_TO_PUBLISH = 0.1; // below this, new reports wait for an admin

/** Laplace-smoothed share of good outcomes: 0.5 with no history. */
export const laplace = (good, bad) => (good + 1) / (good + bad + 2);

/** Account age factor in [NEW_ACCOUNT_FLOOR, 1]. */
export function maturity(account, now) {
  const age = now - (account?.createdAt ?? now);
  return Math.min(1, Math.max(NEW_ACCOUNT_FLOOR, age / ACCOUNT_MATURE_MS));
}

/**
 * Trust in [0, 1] = age maturity × report record × "gone" vote record.
 *
 * Report record: published vs rejected reports (rejected = rejected by an
 * admin or removed by "gone" votes), Laplace-smoothed and doubled so that a
 * clean account scores 1 and a mostly rejected one tends to 0.
 *
 * "Gone" record: voting "gone" on a report that other drivers then confirm as
 * still there is how people try to wipe real reports (a police check, say).
 * Each such contradicted vote counts against the account the same way.
 */
export function accountTrust(account, now) {
  const a = account ?? {};
  const record = Math.min(1, 2 * laplace(a.published ?? 0, a.rejected ?? 0));
  const contradicted = a.goneContradicted ?? 0;
  const goneRecord = Math.min(1, 2 * laplace(Math.max(0, (a.gone ?? 0) - contradicted), contradicted));
  return maturity(account, now) * record * goneRecord;
}
