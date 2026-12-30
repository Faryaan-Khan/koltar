// Confidence score for a driver report.
//
//   base = wC·C + wR·R + wI·I                    (all components in [0, 1])
//   confidence = base − wG·G  (− a penalty when live speeds contradict a jam)
//
//   C  corroboration: other accounts that confirmed the report (still_there
//      votes, merged duplicates) or reported the same thing nearby, each
//      weighted by its trust, with diminishing returns 1 − exp(−n/2)
//   R  reputation of the reporter
//   I  independent evidence: something a crowd of fake accounts cannot make
//      up (measured road speeds for jams, an official rain warning for floods,
//      a corroborator with a track record)
//   G  "gone" pressure: share of recent vote weight saying the report is over
//
// Publishing and routing are separate decisions. A report from an account in
// good standing goes on the map at once, because a warning about a crash ahead
// is useless ten minutes late; its confidence is shown next to it. Routing is
// different: a closure moves every driver on the island, so a report only
// feeds routing once it is well corroborated or backed by independent evidence.
import { haversineM, headingDiff } from '../lib/geo.js';
import { MINUTE } from '../lib/time.js';
import { REPORT_TYPES, affectsRouting, effectiveHeading, lifeOf, sameKind } from './types.js';
import { MIN_TRUST_TO_PUBLISH, NEW_ACCOUNT_FLOOR, laplace } from './abuse.js';

// Corroboration carries the most weight because independent drivers seeing the
// same thing is the strongest everyday signal; reputation next, since a single
// report from a proven account is usually right; independent evidence is a
// bonus that mostly matters for the routing gate below.
export const WEIGHTS = Object.freeze({ c: 0.55, r: 0.3, i: 0.15 });
export const GONE_WEIGHT = 0.5; // gone votes can take away at most half the confidence
export const FLOWING_PENALTY = 0.2; // jam on a road where probes show normal speed

// Confidence needed to feed routing. With the weights above this takes a
// trusted reporter plus two established corroborators, or one corroborator and
// independent evidence; a lone report (≤ 0.3) never gets there.
export const TAU_ROUTE = 0.6;
// A pending report (low-trust reporter) is published without an admin once it
// reaches this and passes the same evidence gate as routing. Lower than
// TAU_ROUTE because such a reporter adds almost nothing through R: it takes two
// established corroborators, one of them with a track record, or four without.
export const TAU_PROMOTE = 0.45;
export const INDEPENDENT_MIN = 0.5; // I at or above this counts as independent evidence

// Sybil resistance. Anonymous accounts are free, so accounts younger than about
// a day and a half (trust < 0.5) count together as at most one corroborator,
// and only established accounts count towards the "two corroborators" gate.
export const ESTABLISHED_TRUST = 0.5;
export const NEW_ACCOUNT_CAP = 1;
export const MIN_ESTABLISHED_FOR_ROUTE = 2;

// Nearby reports that corroborate: same type, within 500 m (a jam or flood
// spreads along the road) and, for one-sided types, heading within 60° (roads
// bend between two reporters, but the other carriageway does not count).
export const CORROBORATION_RADIUS_M = 500;
export const CORROBORATION_HEADING_DEG = 60;

// Jam evidence from live speeds: full credit at or below half the free-flow
// speed, none from 80% up; at 90% or more the road is flowing normally.
export const JAM_FULL_RATIO = 0.5;
export const JAM_NONE_RATIO = 0.8;
export const FLOWING_RATIO = 0.9;

// Removal: things on the road change fast, so only votes from the last 20
// minutes (and the original report, if that recent) are weighed. Two distinct
// accounts must say "gone", and their weight must clearly beat the
// confirmations, so a single troll cannot wipe a report.
export const VOTE_WINDOW_MS = 20 * MINUTE;
export const REMOVE_MIN_VOTERS = 2;
export const REMOVE_RATIO = 1.5;

const clamp01 = (x) => Math.min(1, Math.max(0, x));
const round3 = (x) => Math.round(x * 1000) / 1000;
const trustOf = (x) => (Number.isFinite(x) ? clamp01(x) : NEW_ACCOUNT_FLOOR);

/** Sum of trust where young accounts together count as at most NEW_ACCOUNT_CAP. */
export function effectiveWeight(trusts) {
  let established = 0;
  let young = 0;
  for (const t of trusts) {
    if (t >= ESTABLISHED_TRUST) established += t;
    else young += t;
  }
  return established + Math.min(NEW_ACCOUNT_CAP, young);
}

/**
 * Same direction of travel, by effective heading (a report on the other carriageway is turned
 * round). A closure in both directions has no effective heading and goes with either.
 */
function sameDirection(def, a, b) {
  const ha = effectiveHeading(a);
  const hb = effectiveHeading(b);
  if (!def.directional || ha == null || hb == null) return true;
  return headingDiff(ha, hb) <= CORROBORATION_HEADING_DEG;
}

/** Latest vote per account. */
function latestVotes(votes) {
  const byUid = new Map();
  for (const v of votes ?? []) {
    if (!v?.uid) continue;
    const prev = byUid.get(v.uid);
    if (!prev || (v.at ?? 0) >= (prev.at ?? 0)) byUid.set(v.uid, v);
  }
  return [...byUid.values()];
}

/**
 * Other accounts backing the report: still_there votes and nearby reports of
 * the same type. One entry per account; an account whose latest vote is
 * "gone" is not a corroborator.
 */
function corroboratorsOf(report, def, nearby, votes) {
  const life = lifeOf(report);
  const out = new Map();
  const add = (uid, trust, published) => {
    const prev = out.get(uid);
    out.set(uid, {
      trust: Math.max(prev?.trust ?? 0, trustOf(trust)),
      published: Math.max(prev?.published ?? 0, published ?? 0),
    });
  };
  for (const o of nearby ?? []) {
    if (!o || o.id === report.id || !sameKind(report, o)) continue;
    // A report past 30 days has no account id (docs/privacy.md): it stands for an account of its own.
    if (o.uid != null && o.uid === report.uid) continue;
    if (o.status === 'rejected' || o.status === 'removed') continue;
    if (Math.abs((o.createdAt ?? 0) - (report.createdAt ?? 0)) > life) continue;
    if (haversineM(report, o) > CORROBORATION_RADIUS_M) continue;
    if (!sameDirection(def, report, o)) continue;
    add(o.uid ?? `report:${o.id}`, o.reporterTrust, o.reporterPublished);
  }
  for (const v of votes) {
    if (v.uid === report.uid) continue;
    if (v.kind === 'still_there') add(v.uid, v.trust, v.published);
    else if (v.kind === 'gone') out.delete(v.uid);
  }
  return [...out.values()];
}

/**
 * Distinct established accounts (trust ≥ 0.5) whose latest vote on the report
 * is still_there, the reporter excluded. Merged duplicates arrive as votes, so
 * they count; nearby separate reports do not. Votes deleted after 30 days
 * count through `retiredConfirmations` (service.retireVotes). Gates fixed
 * cameras (isPublic).
 */
function establishedConfirmationsOf(report, votes) {
  const live = votes.filter((v) => v.uid !== report.uid && v.kind === 'still_there' && trustOf(v.trust) >= ESTABLISHED_TRUST).length;
  return live + (report.retiredConfirmations ?? 0);
}

/** I: evidence that a crowd of fresh accounts cannot produce. */
function independentEvidence(report, ctx, corroborators) {
  let i = 0;
  const flags = [];
  const { measuredKph, freeFlowKph } = ctx;
  if (report.type === 'jam' && Number.isFinite(measuredKph) && Number.isFinite(freeFlowKph) && freeFlowKph > 0) {
    const ratio = measuredKph / freeFlowKph;
    i = Math.max(i, clamp01((JAM_NONE_RATIO - ratio) / (JAM_NONE_RATIO - JAM_FULL_RATIO)));
    if (ratio >= FLOWING_RATIO) flags.push('traffic_flowing');
  }
  if (report.type === 'flood' && ctx.rainWarning) i = 1;
  // A corroborator with published reports behind it and an established account
  // has cost its owner days and real reports; one of those is worth more than
  // any number of fresh accounts.
  if (corroborators.some((c) => c.published > 0 && c.trust >= ESTABLISHED_TRUST)) i = 1;
  return { i, flags };
}

/** Weighted still_there vs gone in the recent vote window. */
function goneBalance(report, votes, reporterTrust, now) {
  const since = now - VOTE_WINDOW_MS;
  const recent = votes.filter((v) => (v.at ?? 0) >= since);
  const gone = recent.filter((v) => v.kind === 'gone');
  const still = recent.filter((v) => v.kind === 'still_there' && v.uid !== report.uid);
  const stillTrusts = still.map((v) => trustOf(v.trust));
  // The report itself is the reporter's "still there", unless the reporter has
  // since voted gone.
  const reporterVotedGone = gone.some((v) => v.uid === report.uid);
  if ((report.createdAt ?? 0) >= since && !reporterVotedGone) stillTrusts.push(trustOf(reporterTrust));
  const goneW = effectiveWeight(gone.map((v) => trustOf(v.trust)));
  const stillW = effectiveWeight(stillTrusts);
  return { goneVoters: gone.length, goneW, stillW, g: goneW > 0 ? goneW / (goneW + stillW) : 0 };
}

/**
 * @param report  stored report (lifecycle.newReport)
 * @param ctx     {
 *   nearby:          recent reports of the same type around the report (any status),
 *   votes:           [{ uid, kind: 'still_there' | 'gone', at, trust, published? }],
 *                    a merged duplicate is passed as a still_there vote,
 *   reporterTrust:   reporter's account trust (abuse.accountTrust),
 *   reporterHistory: { published, rejected } of the reporter's account,
 *   measuredKph, freeFlowKph: live speed on the matched road, or null,
 *   rainWarning:     an official heavy or torrential rain warning is active,
 *   now
 * }
 * `published` on a vote and `reporterPublished` on a nearby report are the
 * account's published report count; they feed the independent-evidence check.
 */
export function assess(report, ctx = {}) {
  const def = REPORT_TYPES[report.type];
  if (!def) throw new Error(`Unknown report type "${report.type}"`);
  const now = ctx.now ?? report.createdAt ?? 0;
  const votes = latestVotes(ctx.votes);
  const reporterTrust = trustOf(ctx.reporterTrust ?? report.reporterTrust);

  const corroborators = corroboratorsOf(report, def, ctx.nearby, votes);
  const nEff = effectiveWeight(corroborators.map((c) => c.trust));
  const established = corroborators.filter((c) => c.trust >= ESTABLISHED_TRUST).length;
  const c = 1 - Math.exp(-nEff / 2);

  // R: trust recorded with the report, capped by the reporter's current record
  // so that rejections since then count straight away.
  const h = ctx.reporterHistory ?? {};
  const r = Math.min(reporterTrust, Math.min(1, 2 * laplace(h.published ?? 0, h.rejected ?? 0)));

  const { i, flags } = independentEvidence(report, ctx, corroborators);
  const gone = goneBalance(report, votes, reporterTrust, now);

  let confidence = WEIGHTS.c * c + WEIGHTS.r * r + WEIGHTS.i * i - GONE_WEIGHT * gone.g;
  if (flags.includes('traffic_flowing')) confidence -= FLOWING_PENALTY;
  confidence = round3(clamp01(confidence));

  const evidenceGate = i >= INDEPENDENT_MIN || established >= MIN_ESTABLISHED_FOR_ROUTE;
  if (gone.goneVoters > 0) flags.push('gone_votes');

  let decision;
  if (gone.goneVoters >= REMOVE_MIN_VOTERS && gone.goneW > REMOVE_RATIO * gone.stillW) {
    decision = 'remove';
  } else if (reporterTrust < MIN_TRUST_TO_PUBLISH) {
    decision = confidence >= TAU_PROMOTE && evidenceGate ? 'publish' : 'pending';
    flags.push('low_trust_reporter');
  } else {
    decision = 'publish';
  }

  const routes = affectsRouting(report);
  if (routes && !evidenceGate) flags.push('no_independent_evidence');
  const routable = routes && decision === 'publish' && confidence >= TAU_ROUTE && evidenceGate;

  return {
    confidence,
    components: { c: round3(c), r: round3(r), i: round3(i), g: round3(gone.g) },
    decision,
    routable,
    flags,
    detail: {
      corroborators: corroborators.length,
      effectiveCorroborators: round3(nEff),
      establishedCorroborators: established,
      establishedConfirmations: establishedConfirmationsOf(report, votes),
      goneVoters: gone.goneVoters,
      goneWeight: round3(gone.goneW),
      stillWeight: round3(gone.stillW),
    },
  };
}
