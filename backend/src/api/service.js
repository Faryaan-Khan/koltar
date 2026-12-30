// Ties the pure report, alert, warning and traffic modules to the store and
// push. Used by the HTTP handlers and the cron jobs.
//
// `ctx` everywhere: { store, push, defer(promise), log(event, detail), config }
//   push.send(fcmBodies) -> { sent, failed }
//   defer(promise) keeps work running after the response (waitUntil on Workers)
import { withNeighbours } from '../lib/geohash.js';
import { REPORT_TYPES, confirmationsToShow, lifeOf } from '../reports/types.js';
import { accountTrust, newAccount } from '../reports/abuse.js';
import { assess, ESTABLISHED_TRUST } from '../reports/score.js';
import { applyAssessment, isActive, isPublic, publicView } from '../reports/lifecycle.js';
import { cellsForReport, fcmMessages, reportAlert, warningAlert } from '../alerts/targeting.js';
import { diffWarnings } from '../warnings/mms.js';
import { SpeedIndex, SPEED_LIMITS } from '../traffic/speeds.js';

const DEG_M = 111_320;

/** Small box around a point, `m` metres each way. */
export function boxAround({ lat, lng }, m) {
  const dLat = m / DEG_M;
  const dLng = m / (DEG_M * Math.cos((lat * Math.PI) / 180));
  return { south: lat - dLat, north: lat + dLat, west: lng - dLng, east: lng + dLng };
}

// ---------------------------------------------------------------------------
// Accounts
// ---------------------------------------------------------------------------

export async function loadAccount(store, uid, now) {
  return (await store.getAccount(uid)) ?? { uid, ...newAccount(now) };
}

/** Per-request cache of account lookups. */
export function accountCache(store, now) {
  const seen = new Map();
  return async (uid) => {
    if (!seen.has(uid)) seen.set(uid, await loadAccount(store, uid, now));
    return seen.get(uid);
  };
}

// Reports older than 30 days lose their account id (docs/privacy.md). Their
// reporter can no longer be credited or charged, and is scored from what the
// report itself recorded.
async function bumpAccount(store, uid, now, field, by = 1) {
  if (uid == null) return null;
  const a = await loadAccount(store, uid, now);
  a[field] = Math.max(0, (a[field] ?? 0) + by);
  await store.putAccount(a);
  return a;
}

// ---------------------------------------------------------------------------
// Assessment
// ---------------------------------------------------------------------------

const RAIN_LEVELS = new Set(['heavy', 'torrential']);

async function liveSpeedAt(store, report, now) {
  const rows = await store.segmentSpeedsNear(boxAround(report, 200), { since: now - SPEED_LIMITS.freshMs });
  if (!rows.length) return null;
  const index = new SpeedIndex();
  for (const row of rows) index.put([row], row.updatedAt);
  return index.nearestSlowdown(report, now);
}

/** Everything score.assess needs, loaded from the store. */
export async function assessContext(store, report, now, { account = accountCache(store, now), warnings } = {}) {
  const nearby = (await store.reportsInCells(withNeighbours(report.gh5), { since: report.createdAt - lifeOf(report) })).filter(
    (r) => r.type === report.type && r.id !== report.id,
  );
  const votes = [];
  for (const v of await store.votesFor(report.id)) {
    const a = await account(v.uid);
    votes.push({ uid: v.uid, kind: v.kind, at: v.at, trust: accountTrust(a, now), published: a.published ?? 0 });
  }
  const reporter =
    report.uid == null ? { published: report.reporterPublished ?? 0, rejected: 0 } : await account(report.uid);
  const ctx = {
    nearby,
    votes,
    reporterTrust: report.reporterTrust,
    reporterHistory: { published: reporter.published ?? 0, rejected: reporter.rejected ?? 0 },
    measuredKph: null,
    freeFlowKph: null,
    rainWarning: false,
    now,
  };
  if (report.type === 'jam') {
    const speed = await liveSpeedAt(store, report, now);
    if (speed) Object.assign(ctx, { measuredKph: speed.kph, freeFlowKph: speed.freeFlowKph });
  }
  if (report.type === 'flood') {
    const active = warnings ?? (await store.activeWarnings(now));
    ctx.rainWarning = active.some((w) => w.kind === 'rain' && RAIN_LEVELS.has(w.level) && w.area === report.area);
  }
  return ctx;
}

/**
 * Re-scores a report and stores the result. Handles what a change of status
 * means: a newly published report is pushed; a report removed by votes ends
 * now and counts against its reporter.
 * @returns { report, result, published: bool, removed: bool, routableChanged: bool }
 */
export async function reassess(ctx, report, now, opts = {}) {
  const { store } = ctx;
  const result = assess(report, await assessContext(store, report, now, opts));
  let next = applyAssessment(report, result, now);
  next.routable = next.status === 'published' && result.routable;
  next.flags = result.flags;
  const published = report.status !== 'published' && next.status === 'published';
  const removed = report.status !== 'removed' && next.status === 'removed';
  if (published) next.publishedAt = now;
  if (removed) {
    next = { ...next, routable: false, endedAt: now, settledAt: now };
    await bumpAccount(store, report.uid, now, 'rejected');
  }
  await store.putReport(next);
  if (published) pushReport(ctx, next, now);
  const routableChanged = Boolean(report.routable) !== Boolean(next.routable);
  return { report: next, result, published, removed, routableChanged };
}

/** Re-scores the other active reports of the same type around `report` (a new nearby report). */
export async function reassessNeighbours(ctx, report, now, opts = {}) {
  const around = await ctx.store.reportsInCells(withNeighbours(report.gh5), { since: now - 3 * lifeOf(report) });
  const out = [];
  for (const r of around) {
    if (r.id === report.id || r.type !== report.type || !isActive(r, now)) continue;
    out.push(await reassess(ctx, r, now, opts));
  }
  return out;
}

/**
 * Someone other than the reporter said the report is still there: every
 * earlier "gone" vote from another account is now contradicted (once each).
 */
export async function contradictGoneVotes(ctx, report, uid, now) {
  if (uid === report.uid) return 0;
  let n = 0;
  for (const v of await ctx.store.votesFor(report.id)) {
    if (v.kind !== 'gone' || v.contradicted || v.uid === uid || v.at > now) continue;
    await ctx.store.putVote({ ...v, contradicted: true });
    await bumpAccount(ctx.store, v.uid, now, 'goneContradicted');
    n++;
  }
  return n;
}

/**
 * Takes back "gone" contradictions that a withdrawn report or confirmation
 * made (DELETE /v1/reports/{id}), and lowers each voter's goneContradicted.
 * - `by` null: the reporter withdrew the report, so it was not there and
 *   every contradicted "gone" vote on it was right.
 * - `by` an account, `at` its withdrawn still_there vote (already deleted):
 *   a "gone" vote cast up to `at` stays contradicted only while another
 *   account, not the reporter, still says still_there at or after it.
 */
export async function uncontradictGoneVotes(ctx, report, { by = null, at = Infinity } = {}, now) {
  const votes = await ctx.store.votesFor(report.id);
  let n = 0;
  for (const g of votes) {
    if (g.kind !== 'gone' || !g.contradicted || g.uid === by || g.at > at) continue;
    const stillBacked =
      by != null &&
      votes.some((s) => s.kind === 'still_there' && s.at >= g.at && s.uid !== g.uid && s.uid !== by && s.uid !== report.uid);
    if (stillBacked) continue;
    await ctx.store.putVote({ ...g, contradicted: false });
    await bumpAccount(ctx.store, g.uid, now, 'goneContradicted', -1);
    n++;
  }
  return n;
}

/**
 * Ends reports whose time is up. The reporter's `published` count goes up
 * only when the report was on the map, was never removed and at least one
 * other account confirmed it.
 */
export async function settleExpired(ctx, now, { limit = 500 } = {}) {
  const due = await ctx.store.reportsToSettle({ now, limit });
  let credited = 0;
  for (const r of due) {
    if (r.uid != null && r.status === 'published' && (r.confirmations ?? 0) >= 1) {
      await bumpAccount(ctx.store, r.uid, now, 'published');
      credited++;
    }
    await ctx.store.putReport({ ...r, routable: false, endedAt: r.endedAt ?? r.expiresAt, settledAt: now });
  }
  return { settled: due.length, credited };
}

/**
 * Votes are deleted after 30 days (docs/privacy.md), but a fixed camera can
 * stay on the map for up to 90. So that it does not drop off when the votes
 * that confirmed it go, each deleted still_there vote from an established
 * account on a report that is still active and needs confirmations is kept as
 * a bare count, `retiredConfirmations`, with no account id. Takes the votes
 * store.purgeVotes returned; returns how many were kept as counts.
 */
export async function retireVotes(ctx, votes, now) {
  const { store } = ctx;
  const byReport = new Map();
  for (const v of votes) {
    if (v.kind !== 'still_there') continue;
    if (!byReport.has(v.reportId)) byReport.set(v.reportId, []);
    byReport.get(v.reportId).push(v);
  }
  const account = accountCache(store, now);
  let kept = 0;
  for (const [id, list] of byReport) {
    const report = await store.getReport(id);
    if (!report || !isActive(report, now) || confirmationsToShow(report) === 0) continue;
    let n = 0;
    for (const v of list) {
      if (v.uid !== report.uid && accountTrust(await account(v.uid), now) >= ESTABLISHED_TRUST) n++;
    }
    if (!n) continue;
    await store.putReport({ ...report, retiredConfirmations: (report.retiredConfirmations ?? 0) + n });
    kept += n;
  }
  return kept;
}

// ---------------------------------------------------------------------------
// Push
// ---------------------------------------------------------------------------

function sendLater(ctx, bodies, what) {
  if (!bodies.length || !ctx.push) return bodies;
  const p = ctx.push.send(bodies).catch((err) => ctx.log?.('push_failed', `${what}: ${err?.message ?? err}`));
  if (ctx.defer) ctx.defer(p);
  return bodies;
}

// A report that arrives late from the offline queue may have only minutes left;
// an alert for something about to leave the map is noise.
export const MIN_LIFE_TO_PUSH_MS = 5 * 60_000;

/** FCM bodies for a newly published report, sent in the background. Returns the bodies. */
export function pushReport(ctx, report, now) {
  // Fixed cameras waiting for confirmations are not public yet, so they are not pushed.
  if (!isPublic(report, now)) return [];
  if (report.expiresAt - now < MIN_LIFE_TO_PUSH_MS) return [];
  const bodies = fcmMessages(reportAlert(publicView(report)), { cells: cellsForReport(report) }, { now });
  return sendLater(ctx, bodies, `report ${report.id}`);
}

export function pushWarning(ctx, warning, now) {
  const bodies = fcmMessages(warningAlert(warning), { area: warning.area }, { now });
  return sendLater(ctx, bodies, `warning ${warning.id}`);
}

// ---------------------------------------------------------------------------
// Official warnings
// ---------------------------------------------------------------------------

export const WARNINGS_STATUS_KEY = 'warnings_status';

/**
 * Stores the result of one MMS poll (warnings/mms.js fetchMmsWarnings).
 * A poll that could read nothing (source null) changes no warning: it only
 * records that warnings are unavailable. Otherwise warnings that started or
 * changed level are pushed, warnings no longer listed are ended (their CAP
 * document becomes a Cancel), and flood reports in an area whose rain warning
 * changed are re-scored.
 */
export async function ingestWarnings(ctx, fetched, now) {
  const { store } = ctx;
  const prevStatus = await store.getMeta(WARNINGS_STATUS_KEY);
  if (fetched.source == null) {
    await store.putMeta(WARNINGS_STATUS_KEY, {
      source: null,
      fetchedAt: fetched.fetchedAt ?? now,
      lastSuccessAt: prevStatus?.lastSuccessAt ?? null,
      lastSource: prevStatus?.source ?? prevStatus?.lastSource ?? null,
      errors: (fetched.errors ?? []).length,
    });
    return { unavailable: true, started: [], changed: [], ended: [], pushed: [] };
  }

  const previous = await store.activeWarnings(now);
  const current = fetched.warnings ?? [];
  const diff = diffWarnings(previous, current);
  const currentIds = new Set(current.map((w) => w.id));
  const changedIds = new Set([...diff.started, ...diff.changed].map((w) => w.id));
  const prevById = new Map(previous.map((w) => [w.id, w]));

  for (const w of previous) {
    if (!currentIds.has(w.id)) await store.putWarning({ ...w, active: false, endedAt: now, updatedAt: now });
  }
  for (const w of current) {
    const before = prevById.get(w.id);
    const changed = !before || before.level !== w.level || changedIds.has(w.id);
    await store.putWarning({
      ...w,
      active: true,
      endedAt: null,
      firstSeenAt: before?.firstSeenAt ?? now,
      updatedAt: changed ? now : before.updatedAt ?? now,
    });
  }

  const pushed = [];
  for (const w of [...diff.started, ...diff.changed]) pushed.push(...pushWarning(ctx, w, now));

  const rainAreas = new Set(
    [...diff.started, ...diff.changed, ...diff.ended].filter((w) => w.kind === 'rain').map((w) => w.area),
  );
  if (rainAreas.size) {
    const warnings = await store.activeWarnings(now);
    for (const area of rainAreas) {
      const floods = [...(await store.activeReports({ area, now })), ...(await store.pendingReports({ now, limit: 500 }))].filter(
        (r) => r.type === 'flood' && r.area === area,
      );
      for (const r of floods) await reassess(ctx, r, now, { warnings });
    }
  }

  await store.putMeta(WARNINGS_STATUS_KEY, {
    source: fetched.source,
    fetchedAt: fetched.fetchedAt ?? now,
    lastSuccessAt: fetched.fetchedAt ?? now,
    errors: (fetched.errors ?? []).length,
  });
  return { unavailable: false, ...diff, pushed };
}
