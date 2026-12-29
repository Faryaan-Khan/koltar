// Abuse controls for driver reports: GPS plausibility, rate limits and
// account trust.
//
// Accounts are anonymous Firebase users, so making a new one is cheap. Trust
// therefore grows with account age and with a record of reports that held up,
// and the account record keeps only counters and a few timestamps, never a
// location.
import { areaOf, haversineM } from '../lib/geo.js';
import { MINUTE, HOUR } from '../lib/time.js';
import { REPORT_TYPES } from './types.js';

export const MAX_REPORT_FROM_FIX_M = 500; // the reporter can see roughly this far ahead
export const MAX_VOTE_FROM_FIX_M = 1000; // voters pass a report and vote a little later
export const MAX_FIX_AGE_MS = 2 * MINUTE; // older fixes may come from a different place
export const MAX_FIX_FUTURE_MS = 30 * 1000; // phone clocks drift; more than this is forged
export const MAX_FIX_ACCURACY_M = 100; // worse than this cannot place a report on a road

/**
 * Checks that a point (report or report being voted on) and the phone's fix are
 * in the service area, recent, precise enough and close to each other.
 * `fix` must already be validated (validateFix), with `at` in ms.
 */
export function checkFixAt(point, fix, now, maxDistM) {
  if (!areaOf(fix) || !areaOf(point)) return { ok: false, error: 'out_of_area' };
  if (fix.at > now + MAX_FIX_FUTURE_MS || now - fix.at > MAX_FIX_AGE_MS) return { ok: false, error: 'stale_fix' };
  if (fix.accuracyM > MAX_FIX_ACCURACY_M) return { ok: false, error: 'poor_accuracy' };
  if (haversineM(point, fix) > maxDistM) return { ok: false, error: 'too_far_from_fix' };
  return { ok: true };
}

/** Checks a validated report input (validateReportInput().value) against its fix. */
export function checkFix(input, now) {
  return checkFixAt(input, input.fix, now, MAX_REPORT_FROM_FIX_M);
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
export const HOURLY_CAP = 20; // reports per account per rolling hour, all types

const ceilS = (ms) => Math.max(1, Math.ceil(ms / 1000));

/** Is this account allowed to send a report of `type` now? */
export function cooldownOk(account, type, now) {
  const last = account?.lastByType?.[type];
  const wait = COOLDOWNS[type] ?? 2 * MINUTE;
  if (last != null && now - last < wait) return { ok: false, retryAfterS: ceilS(last + wait - now) };
  const recent = (account?.recentAt ?? []).filter((t) => now - t < HOUR);
  if (recent.length >= HOURLY_CAP) {
    const oldest = Math.min(...recent);
    return { ok: false, retryAfterS: ceilS(oldest + HOUR - now) };
  }
  return { ok: true };
}

/** A blank account record. `uid` is set by the caller. */
export function newAccount(now) {
  return { createdAt: now, published: 0, rejected: 0, gone: 0, goneContradicted: 0, lastByType: {}, recentAt: [] };
}

/** Records a report for rate limiting. Returns a new account object. */
export function noteReport(account, type, now) {
  const base = account ?? newAccount(now);
  const recentAt = (base.recentAt ?? []).filter((t) => now - t < HOUR);
  recentAt.push(now);
  return {
    ...base,
    lastByType: { ...(base.lastByType ?? {}), [type]: now },
    recentAt: recentAt.slice(-HOURLY_CAP),
  };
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
