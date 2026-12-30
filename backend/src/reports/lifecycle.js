// Report lifecycle: creation, duplicate merging, votes, expiry and the public
// JSON shape. All functions are pure: they return new objects and never write
// to storage.
//
// Status values:
//   published  on the map
//   pending    from a low-trust account, waiting for an admin (or for enough
//              corroboration, see score.js TAU_PROMOTE)
//   removed    taken down by "gone" votes
//   rejected   taken down by an admin
//
// A published report is on the map unless its type needs confirmations first
// (fixed speed cameras, see types.js showAfter): `establishedConfirmations`,
// set from score.assess, must reach that number before isPublic says yes.
import { haversineM, headingDiff, areaOf } from '../lib/geo.js';
import { encode, AREA_PRECISION, MAP_PRECISION } from '../lib/geohash.js';
import { muTime } from '../lib/time.js';
import { REPORT_TYPES, MAX_LIFE_FACTOR, reportText, validateFix, lifeOf, confirmationsToShow, sameKind, effectiveHeading, hasSide, isSideOf } from './types.js';
import { MIN_TRUST_TO_PUBLISH, MAX_VOTE_FROM_FIX_M, checkFixAt } from './abuse.js';

export const DUPLICATE_RADIUS_M = 150; // about one geohash-7 cell; one incident, not two
export const DUPLICATE_HEADING_DEG = 45; // beyond this it is another road or the other carriageway

const round3 = (x) => Math.round(x * 1000) / 1000;

/**
 * Builds the stored report from validated input. `at` is the report time (the
 * fix time, see abuse.reportTimeOf); it is `now` for a report sent at once and
 * earlier for one that waited in the app's offline queue. The life runs from it.
 * Confidence starts from the reporter's trust alone (score.js weighs it at
 * 0.3); run score.assess with the full context and applyAssessment afterwards.
 */
export function newReport(value, { id, uid, now, at = now, reporterTrust, reporterPublished = 0 }) {
  const until = value.type === 'closure' && value.until ? value.until : null;
  return {
    id,
    clientId: value.clientId,
    uid,
    type: value.type,
    subtype: value.subtype,
    lat: value.lat,
    lng: value.lng,
    heading: value.heading ?? null,
    side: value.side ?? null,
    gh5: encode(value.lat, value.lng, AREA_PRECISION),
    gh7: encode(value.lat, value.lng, MAP_PRECISION),
    area: areaOf(value),
    createdAt: at,
    expiresAt: until ?? at + lifeOf(value),
    until,
    status: reporterTrust < MIN_TRUST_TO_PUBLISH ? 'pending' : 'published',
    confidence: round3(0.3 * reporterTrust),
    confirmations: 0,
    establishedConfirmations: 0,
    goneVotes: 0,
    lastConfirmedAt: null,
    reporterTrust,
    reporterPublished,
  };
}

/** Not taken down and not expired. Pending reports count, so they can absorb duplicates. */
export function isActive(report, now) {
  return (report.status === 'published' || report.status === 'pending') && report.expiresAt > now;
}

/** Established confirmations still missing before the report can be shown (0 for most types). */
export function confirmationsMissing(report) {
  return Math.max(0, confirmationsToShow(report) - (report.establishedConfirmations ?? 0));
}

/**
 * Shown on the public map and feeds (GET /v1/reports, along-route, CAP, push):
 * published, not expired, and confirmed enough where the type asks for it.
 */
export function isPublic(report, now) {
  return report.status === 'published' && report.expiresAt > now && confirmationsMissing(report) === 0;
}

/**
 * Published and unexpired, but still waiting for confirmations (a fixed
 * camera). Shown only to established accounts on GET /v1/reports, marked
 * unconfirmed; never on the route list used for voice warnings, CAP or push.
 */
export function isUnconfirmed(report, now) {
  return report.status === 'published' && report.expiresAt > now && confirmationsMissing(report) > 0;
}

/**
 * Was the report ever on the public map? True for every type that needs no
 * confirmations; for the others, once `shownAt` is set (applyAssessment) or
 * the confirmations are there now. An ended report that was never shown gets
 * no CAP Cancel, since nobody outside saw it start.
 */
export function wasShown(report) {
  return confirmationsToShow(report) === 0 || report.shownAt != null || confirmationsMissing(report) === 0;
}

/**
 * An active report of the same type (and subtype, for cameras) within 150 m
 * and the same direction of travel. Headings are compared only for one-sided types and only when both
 * are known, as effective headings: a police report on the other carriageway
 * matches one made by a driver going the other way, and a closure in both
 * directions (no effective heading) matches a one-way closure either way. Returns the closest match or null.
 *
 * `at` is the new report's time. A report from the offline queue matches a
 * report still active now that it could have seen: one that had not ended by
 * `at` and was made no more than one lifetime after it. Once the match has
 * ended, the late report stands on its own (or is refused as too old).
 */
export function findDuplicate(value, candidates, now, at = now) {
  const def = REPORT_TYPES[value.type];
  const life = lifeOf(value);
  let best = null;
  let bestM = Infinity;
  for (const c of candidates ?? []) {
    if (!sameKind(value, c) || !isActive(c, now)) continue;
    if (c.expiresAt <= at || c.createdAt - at > life) continue;
    const m = haversineM(value, c);
    if (m > DUPLICATE_RADIUS_M || m >= bestM) continue;
    const h1 = effectiveHeading(value);
    const h2 = effectiveHeading(c);
    if (def?.directional && h1 != null && h2 != null) {
      if (headingDiff(h1, h2) >= DUPLICATE_HEADING_DEG) continue;
    }
    best = c;
    bestM = m;
  }
  return best;
}

/**
 * The report once `value`, from another account, has merged into it: a
 * one-way closure becomes a both-way one when the merged report says both
 * directions are closed. That widens it and keeps the direction its
 * confirmations were for. A one-way report never narrows a both-way closure,
 * and one-way closures in opposite directions do not merge (findDuplicate),
 * so each direction keeps its own report and its own confirmations.
 */
export function widenSide(report, value) {
  if (value.side !== 'both' || report.side === 'both' || !isSideOf(report.type, 'both')) return report;
  return { ...report, side: 'both' };
}

/**
 * The report with a new subtype and side (PATCH /v1/reports/{id}). The life
 * is worked out again for the new subtype, from the report time and the last
 * confirmation as if it had had that subtype from the start: a camera
 * refined to `fixed` lives 30 days, a jam keeps 30 minutes. A closure with
 * `until` keeps it. A report that was public and is now held back for
 * confirmations (a camera refined to `fixed`) keeps `shownAt`, so that its
 * end is still announced in the CAP feed. Run score.assess and
 * applyAssessment afterwards.
 */
export function refine(report, { subtype, side }, now) {
  const next = { ...report, subtype, side };
  if (!next.until) next.expiresAt = lifeEnd(next);
  if (next.shownAt == null && isPublic(report, now) && !isPublic(next, now)) next.shownAt = now;
  return next;
}

/**
 * End time worked out from the report time and the last confirmation: one
 * life from each, capped at MAX_LIFE_FACTOR lives from the report time.
 */
function lifeEnd(report) {
  const life = lifeOf(report);
  const base = report.createdAt + life;
  const seen = report.lastConfirmedAt == null ? base : Math.min(report.lastConfirmedAt + life, report.createdAt + MAX_LIFE_FACTOR * life);
  return Math.max(base, seen);
}

/** How a report its own reporter took back is marked (DELETE /v1/reports/{id}). */
export const WITHDRAWN = 'withdrawn';

/** Was this report taken back by its own reporter? */
export const isWithdrawn = (report) => report?.endedBy === WITHDRAWN;

/**
 * The report once its reporter has taken it back: removed now, out of
 * routing and already settled, so it is never credited, and marked
 * `endedBy: 'withdrawn'` so that it is not counted as taken down by votes or
 * an admin either. A report that was public ends as any removed one does,
 * with a CAP Cancel; one never shown gets none (wasShown).
 */
export function withdraw(report, now) {
  return {
    ...report,
    status: 'removed',
    endedBy: WITHDRAWN,
    routable: false,
    expiresAt: Math.min(report.expiresAt, now),
    endedAt: now,
    updatedAt: now,
    settledAt: now,
  };
}

/**
 * The report once `uid` has taken back the still_there vote at `at` that its
 * merged upload counted (DELETE /v1/reports/{id}). `votes` are the votes still
 * on record, that one removed. The count drops by one. When that confirmation
 * was the latest, the last confirmation goes back to the latest one left and
 * the end time is worked out again from it, but only where every confirmation
 * is still on record (`allOnRecord`: none deleted after 30 days), and never
 * later than it was. A closure with `until` keeps it.
 */
export function withoutConfirmation(report, { uid, at, votes, allOnRecord = true }) {
  if (uid === report.uid) return report;
  const next = { ...report, confirmations: Math.max(0, (report.confirmations ?? 0) - 1) };
  if (report.lastConfirmedAt !== at) return next;
  const left = (votes ?? []).filter((v) => v.kind === 'still_there' && v.uid !== uid && v.uid !== report.uid).map((v) => v.at);
  next.lastConfirmedAt = left.length ? Math.max(...left) : null;
  if (!next.until && allOnRecord) next.expiresAt = Math.min(report.expiresAt, lifeEnd(next));
  return next;
}

/** End time after a confirmation at `now`: one more lifetime, capped at 3 lifetimes from creation. */
function extendedExpiry(report, now) {
  if (report.type === 'closure' && report.until) return report.until;
  const life = lifeOf(report);
  const cap = report.createdAt + MAX_LIFE_FACTOR * life;
  return Math.max(report.expiresAt, Math.min(now + life, cap));
}

/**
 * Someone else saw the same thing: a merged duplicate or a still_there vote.
 * The reporter cannot confirm their own report. Pass `repeat: true` when this
 * account had already confirmed: the end time still moves, the count does not.
 * `now` is when it was seen, which for a merged report from the offline queue
 * is its report time, so a late upload extends the life only from then.
 */
export function applyConfirmation(report, { uid, now, repeat = false }) {
  if (uid === report.uid) return report;
  return {
    ...report,
    expiresAt: extendedExpiry(report, now),
    confirmations: report.confirmations + (repeat ? 0 : 1),
    lastConfirmedAt: Math.max(report.lastConfirmedAt ?? now, now),
  };
}

/**
 * vote: { uid, kind: 'still_there' | 'gone', previousKind? }
 * `previousKind` is this account's earlier vote on the report, if any (the
 * store keeps one vote per account), so changing a vote moves the counters
 * instead of double counting.
 */
export function applyVote(report, vote, now) {
  const prev = vote.previousKind ?? null;
  let next = { ...report };
  if (prev === 'gone' && vote.kind !== 'gone') next.goneVotes = Math.max(0, next.goneVotes - 1);
  if (prev === 'still_there' && vote.kind !== 'still_there' && vote.uid !== report.uid) {
    next.confirmations = Math.max(0, next.confirmations - 1);
  }
  if (vote.kind === 'still_there') {
    next = applyConfirmation(next, { uid: vote.uid, now, repeat: prev === 'still_there' });
  } else if (vote.kind === 'gone' && prev !== 'gone') {
    next.goneVotes += 1;
  }
  return next;
}

/**
 * Applies a score.assess result: new confidence, established confirmation
 * count, and the status change its decision implies. A removed report ends
 * now. A pending report is published when the score says so; published
 * reports are never sent back to pending.
 */
export function applyAssessment(report, result, now) {
  const next = { ...report, confidence: result.confidence };
  const established = result.detail?.establishedConfirmations;
  if (Number.isFinite(established)) next.establishedConfirmations = established;
  if (result.decision === 'remove' && isActive(report, now)) {
    next.status = 'removed';
    next.expiresAt = now;
  } else if (result.decision === 'publish' && report.status === 'pending') {
    next.status = 'published';
  }
  if (next.shownAt == null && confirmationsToShow(next) > 0 && isPublic(next, now)) next.shownAt = now;
  return next;
}

/**
 * Voter must be within 1 km of the report with a fresh, precise fix.
 * Returns { ok } or { ok: false, error } with the same codes as checkFix,
 * plus invalid_fix and report_not_active.
 */
export function voteAllowed(report, fix, now) {
  if (!isActive(report, now)) return { ok: false, error: 'report_not_active' };
  const f = validateFix(fix);
  if (!f) return { ok: false, error: 'invalid_fix' };
  return checkFixAt(report, f, now, MAX_VOTE_FROM_FIX_M);
}

/** publicView of an unconfirmed report, for established accounts: marked, with the confirmations still missing. */
export function unconfirmedView(report) {
  return { ...publicView(report), unconfirmed: true, confirmationsMissing: confirmationsMissing(report) };
}

/**
 * JSON shape of GET /v1/reports: no account id, client id or trust.
 * `side` is added for the types that take one (police, accident, closure):
 * `heading` stays the reporter's direction of travel, with `other_side` the
 * report applies to heading + 180, and a closure with `both` applies to both. `until` is added for closures; `status` with { withStatus: true } for the
 * reporter's own POST response, together with `awaitingConfirmations` for
 * types that are shown only once confirmed (fixed cameras).
 */
/** How long after arrival the reporter may refine a report with PATCH. */
export const EDIT_WINDOW_MS = 60_000;

export function publicView(report, { withStatus = false } = {}) {
  const out = {
    id: report.id,
    type: report.type,
    subtype: report.subtype,
    lat: report.lat,
    lng: report.lng,
    heading: report.heading ?? null,
    ...(hasSide(report.type) ? { side: report.side ?? 'my_side' } : {}),
    createdAt: muTime(report.createdAt),
    expiresAt: muTime(report.expiresAt),
    confidence: report.confidence,
    confirmations: report.confirmations,
    lastConfirmedAt: report.lastConfirmedAt == null ? null : muTime(report.lastConfirmedAt),
    text: reportText(report),
  };
  if (report.type === 'closure') out.until = report.until ? muTime(report.until) : null;
  if (withStatus) {
    out.status = report.status;
    // The reporter's own view carries the server's arrival time, so the app
    // counts the refine window from it rather than from its own send time.
    out.receivedAt = report.receivedAt == null ? null : muTime(report.receivedAt);
    out.editableUntil = report.receivedAt == null ? null : muTime(report.receivedAt + EDIT_WINDOW_MS);
    if (confirmationsToShow(report) > 0) out.awaitingConfirmations = confirmationsMissing(report);
  }
  return out;
}
