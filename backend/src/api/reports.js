// Report routes: map list, along-route list, create, refine, withdraw, vote.
import { AREAS } from '../lib/geo.js';
import { encode, withNeighbours, AREA_PRECISION } from '../lib/geohash.js';
import { REPORT_TYPES, MAX_LIFE_FACTOR, effectiveHeading, hasSide, sameKind, validateRefinement, validateReportInput } from '../reports/types.js';
import { accountTrust, checkFix, cooldownOk, noteReport, reportTimeOf, uploadOk } from '../reports/abuse.js';
import {
  applyVote,
  confirmationsMissing,
  findDuplicate,
  isActive,
  widenSide,
  isPublic,
  isUnconfirmed,
  isWithdrawn,
  newReport,
  publicView,
  refine,
  unconfirmedView,
  voteAllowed,
  withdraw,
  withoutConfirmation,
} from '../reports/lifecycle.js';
import { ESTABLISHED_TRUST } from '../reports/score.js';
import { decodePolyline6, reportsAlongRoute, MAX_BUFFER_M } from '../alerts/route.js';
import { reportSeverity } from '../alerts/cap.js';
import { muTime } from '../lib/time.js';
import { fail, json, readJson } from './http.js';
import { closuresGeoJson } from './feeds.js';
import { accountCache, contradictGoneVotes, loadAccount, reassess, reassessNeighbours, pushReport, uncontradictGoneVotes } from './service.js';

export const MAX_BBOX_DEG = 0.5;
export const MAX_ROUTE_POINTS = 20_000;
// The reporter may refine a new report's subtype or side from the app's Undo
// bar for this long after it arrived (receivedAt, not the fix time).
export { EDIT_WINDOW_MS } from '../reports/lifecycle.js';
import { EDIT_WINDOW_MS } from '../reports/lifecycle.js';
const ID_RE = /^[A-Za-z0-9_-]{1,64}$/;
const maxLifeMs = Math.max(...Object.values(REPORT_TYPES).map((d) => d.lifeMs)) * MAX_LIFE_FACTOR;

const listBody = (reports, now) => ({ generatedAt: muTime(now), reports });

/** 'west,south,east,north' -> box, or throws invalid_bbox. */
export function parseBbox(value) {
  const parts = String(value ?? '').split(',');
  if (parts.length !== 4) throw fail(400, 'invalid_bbox');
  const [west, south, east, north] = parts.map((p) => (p.trim() === '' ? NaN : Number(p)));
  const ok =
    [west, south, east, north].every(Number.isFinite) &&
    west < east && south < north &&
    east - west <= MAX_BBOX_DEG && north - south <= MAX_BBOX_DEG &&
    Math.abs(south) <= 90 && Math.abs(north) <= 90 && Math.abs(west) <= 180 && Math.abs(east) <= 180;
  if (!ok) throw fail(400, 'invalid_bbox');
  return { west, south, east, north };
}

const intersectsServiceArea = (b) =>
  Object.values(AREAS).some((a) => b.south <= a.north && b.north >= a.south && b.west <= a.east && b.east >= a.west);

/** Is this account established (trust ≥ 0.5, see score.js)? */
async function isEstablished(store, uid, now) {
  return accountTrust(await loadAccount(store, uid, now), now) >= ESTABLISHED_TRUST;
}

/**
 * Open data: no token needed. A request that carries a driver token (ID token
 * and App Check, checked like any driver route) from an established account
 * also gets fixed cameras still waiting for confirmations, marked
 * `unconfirmed`; that answer is private to the caller and never cached.
 */
export async function listReports(req, c) {
  const box = parseBbox(c.url.searchParams.get('bbox'));
  const driver = req.headers.has('authorization') ? await c.auth.driver(req) : null;
  const withUnconfirmed = driver != null && (await isEstablished(c.store, driver.uid, c.now));
  const stored = intersectsServiceArea(box) ? await c.store.reportsInBox(box, { now: c.now }) : [];
  const reports = [];
  for (const r of stored) {
    if (isPublic(r, c.now)) reports.push(publicView(r));
    else if (withUnconfirmed && isUnconfirmed(r, c.now)) reports.push(unconfirmedView(r));
  }
  const cache = driver ? 'private, no-store' : 'public, max-age=15, s-maxage=15';
  return json(listBody(reports, c.now), 200, { 'cache-control': cache });
}

export async function alongRoute(req, c) {
  const body = await readJson(req);
  let points;
  try {
    points = decodePolyline6(body?.polyline6);
  } catch {
    throw fail(400, 'invalid_polyline');
  }
  if (points.length < 2 || points.length > MAX_ROUTE_POINTS) throw fail(400, 'invalid_polyline');
  const bufferM = body.bufferM ?? 60;
  if (typeof bufferM !== 'number' || !Number.isFinite(bufferM) || bufferM < 0 || bufferM > MAX_BUFFER_M) throw fail(400, 'invalid_buffer');

  let south = Infinity, north = -Infinity, west = Infinity, east = -Infinity;
  for (const p of points) {
    south = Math.min(south, p.lat);
    north = Math.max(north, p.lat);
    west = Math.min(west, p.lng);
    east = Math.max(east, p.lng);
  }
  const pad = 0.01; // ~1 km, more than the largest buffer
  const box = { south: south - pad, north: north + pad, west: west - pad, east: east + pad };
  const stored = intersectsServiceArea(box) ? await c.store.reportsInBox(box, { now: c.now }) : [];
  const matched = reportsAlongRoute(points, stored.filter((r) => isPublic(r, c.now)), { bufferM, now: c.now });
  const reports = matched.map((r) => ({ ...publicView(r), distanceAlongM: r.distanceAlongM }));
  return json(listBody(reports, c.now));
}

/**
 * The answer to an upload that merged into another report: that report as
 * anyone sees it, plus this upload's own arrival and the end of its Undo
 * window (DELETE), and `withdrawn: true` once it has been taken back.
 */
function mergedBody(report, receivedAt, withdrawnAt = null) {
  return {
    ok: true,
    report: publicView(report),
    merged: true,
    receivedAt: muTime(receivedAt),
    editableUntil: muTime(receivedAt + EDIT_WINDOW_MS),
    ...(withdrawnAt != null ? { withdrawn: true } : {}),
  };
}

// A retry answers as the first upload did, with the report as it is now. An
// upload that was withdrawn since says so, and is not counted again.
async function replay(c, record) {
  const report = await c.store.getReport(record.reportId);
  if (!report) return null;
  if (record.merged) return json(mergedBody(report, record.at, record.withdrawnAt), 200);
  const withdrawn = isWithdrawn(report) ? { withdrawn: true } : {};
  return json({ ok: true, report: publicView(report, { withStatus: true }), merged: false, ...withdrawn }, 201);
}

export async function createReport(req, c) {
  const user = await c.auth.driver(req);
  c.limits.check('account', `u:${user.uid}`, c.now);
  const body = await readJson(req);
  const v = validateReportInput(body, c.now);
  if (!v.ok) throw fail(400, v.error);
  const value = v.value;
  const { store, now } = c;

  // A retry from the offline queue: same account and clientId. Checked before
  // the GPS fix, which is stale by the time a queued report is sent again.
  const seen = await store.getIdempotency(user.uid, value.clientId);
  if (seen) {
    const res = await replay(c, seen);
    if (res) return res;
  }

  // The report time is the fix time: a report made with no signal keeps the
  // time it was made, and is refused once its life has ended (report_too_old).
  const fix = checkFix(value, now);
  if (!fix.ok) throw fail(fix.error === 'report_too_old' ? 422 : 400, fix.error);
  const at = reportTimeOf(value, now);

  const account = await loadAccount(store, user.uid, now);
  const upload = uploadOk(account, now);
  if (!upload.ok) throw fail(429, 'rate_limited', { retryAfterS: upload.retryAfterS, now });
  const cool = cooldownOk(account, value.type, at, now);
  if (!cool.ok) throw fail(429, 'report_cooldown', { retryAfterS: cool.retryAfterS, now });

  const gh5 = encode(value.lat, value.lng, AREA_PRECISION);
  const candidates = await store.reportsInCells(withNeighbours(gh5), { since: now - maxLifeMs });
  const dup = findDuplicate(value, candidates, now, at);
  if (dup) {
    // Counted as a confirmation of the existing report, as seen at the report
    // time. A late upload older than this account's own vote changes nothing.
    const prev = (await store.votesFor(dup.id)).find((x) => x.uid === user.uid);
    const older = prev != null && prev.at > at;
    let voted = dup;
    let voteAt = null;
    if (user.uid !== dup.uid && !older) {
      voted = widenSide(applyVote(dup, { uid: user.uid, kind: 'still_there', previousKind: prev?.kind ?? null }, at), value);
      await store.putVote({ reportId: dup.id, uid: user.uid, kind: 'still_there', at, contradicted: false });
      await contradictGoneVotes(c, dup, user.uid, at);
      if (prev?.kind === 'gone') await bumpGone(store, user.uid, now, -1);
      voteAt = at;
    }
    await store.putAccount(noteReport(account, value.type, at, now));
    const { report } = await reassess(c, voted, now, { account: accountCache(store, now) });
    // A closure widened to both directions now backs closures the other way.
    if (report.side !== dup.side) await reassessNeighbours(c, report, now, { account: accountCache(store, now) });
    await store.putIdempotency({ uid: user.uid, clientId: value.clientId, reportId: report.id, merged: true, at: now, voteAt, withdrawnAt: null });
    return json(mergedBody(report, now), 200);
  }

  const trust = accountTrust(account, now);
  let report = newReport(value, { id: c.newId('r'), uid: user.uid, now, at, reporterTrust: trust, reporterPublished: account.published ?? 0 });
  report = { ...report, routable: false, receivedAt: now, publishedAt: report.status === 'published' ? now : null, endedAt: null, settledAt: null };
  await store.putReport(report);
  await store.putAccount(noteReport(account, value.type, at, now));
  await store.putIdempotency({ uid: user.uid, clientId: value.clientId, reportId: report.id, merged: false, at: now, voteAt: null, withdrawnAt: null });

  const wasPublished = report.status === 'published';
  ({ report } = await reassess(c, report, now));
  if (wasPublished && report.status === 'published') pushReport(c, report, now);
  await reassessNeighbours(c, report, now, { account: accountCache(store, now) });

  return json({ ok: true, report: publicView(report, { withStatus: true }), merged: false }, 201);
}

const SEVERITY_RANK = Object.freeze({ Minor: 0, Moderate: 1, Severe: 2, Extreme: 3 });
const severityOf = (report) => SEVERITY_RANK[reportSeverity(report).severity] ?? 0;
// The reporter's own view, as in the POST response: status, and for a fixed
// camera the confirmations it still awaits.
const ownView = (report) => publicView(report, { withStatus: true });

/**
 * PATCH /v1/reports/{id}: the reporter picks the subtype (or the side) of a
 * report sent on the first tap. Rules (docs/api.md):
 * - only the account that made it; any other id answers 404 not_report_owner,
 *   whether or not the report exists, so ids cannot be probed;
 * - within EDIT_WINDOW_MS of arrival; several changes are allowed inside it;
 * - the same values again answer 200 with changed: false, even after the window;
 * - once another account has confirmed the report, a change that would make it
 *   a different thing (a camera's kind) or turn its direction (side) is refused:
 *   those confirmations were for what it was;
 * - the report is re-scored; closures are rebuilt when `routable` changes; it
 *   is pushed again only when the change newly makes it routable or raises its
 *   CAP severity.
 */
export async function refineReport(req, c) {
  const user = await c.auth.driver(req);
  c.limits.check('account', `u:${user.uid}`, c.now);
  const id = c.params.id;
  if (!ID_RE.test(id)) throw fail(400, 'invalid_id');
  const body = await readJson(req);
  const { store, now } = c;

  const report = await store.getReport(id);
  if (!report || report.uid == null || report.uid !== user.uid || report.status === 'rejected') throw fail(404, 'not_report_owner');
  const v = validateRefinement(report, body);
  if (!v.ok) throw fail(400, v.error);
  const { subtype, side } = v.value;
  const currentSide = report.side ?? (hasSide(report.type) ? 'my_side' : null);
  if (subtype === (report.subtype ?? null) && side === currentSide) {
    return json({ ok: true, report: ownView(report), changed: false });
  }
  if (report.receivedAt == null || now - report.receivedAt > EDIT_WINDOW_MS) throw fail(409, 'edit_window_closed');
  if (!isActive(report, now)) throw fail(409, 'report_not_active');

  let next = refine(report, { subtype, side }, now);
  const turned = !sameKind(report, next) || effectiveHeading(report) !== effectiveHeading(next);
  if (turned && (report.confirmations ?? 0) > 0) throw fail(409, 'edit_window_closed');

  const result = await reassess(c, next, now);
  next = result.report;
  if (Boolean(next.routable) !== Boolean(report.routable)) await closuresGeoJson(c, { force: true });
  const newlyRoutable = next.routable && !report.routable;
  if (!result.published && (newlyRoutable || severityOf(next) > severityOf(report))) pushReport(c, next, now);
  await reassessNeighbours(c, next, now, { account: accountCache(store, now) });
  return json({ ok: true, report: ownView(next), changed: true });
}

const WITHDRAWN_BODY = Object.freeze({ ok: true, withdrawn: true });

/**
 * DELETE /v1/reports/{id}: the Undo button. Rules (docs/api.md):
 * - the caller's own report: removed now (withdraw), within EDIT_WINDOW_MS of
 *   its arrival, while active and while no other account has confirmed it.
 *   Closures are rebuilt if it was routable; nothing is pushed; same-type
 *   neighbours it backed are re-scored; it never counts for or against the
 *   reporter, and "gone" votes it had contradicted are no longer contradicted;
 * - a report the caller's upload merged into (the id of the merged answer):
 *   only that upload's confirmation goes, within EDIT_WINDOW_MS of the
 *   upload's arrival. The other driver's report stays and is re-scored;
 * - anyone else, or no such report: 404 not_report_owner, as for PATCH;
 * - a second DELETE answers the same 200, even after the window.
 */
export async function withdrawReport(req, c) {
  const user = await c.auth.driver(req);
  c.limits.check('account', `u:${user.uid}`, c.now);
  const id = c.params.id;
  if (!ID_RE.test(id)) throw fail(400, 'invalid_id');

  const report = await c.store.getReport(id);
  if (!report || report.status === 'rejected') throw fail(404, 'not_report_owner');
  if (report.uid != null && report.uid === user.uid) return withdrawOwn(c, report);
  return withdrawMerge(c, report, user.uid);
}

async function withdrawOwn(c, report) {
  const { store, now } = c;
  if (isWithdrawn(report)) return json(WITHDRAWN_BODY);
  if (report.receivedAt == null || now - report.receivedAt > EDIT_WINDOW_MS) throw fail(409, 'edit_window_closed');
  if (!isActive(report, now)) throw fail(409, 'report_not_active');
  // Other drivers saw it too: their confirmations are not the reporter's to take back.
  if ((report.confirmations ?? 0) > 0) throw fail(409, 'edit_window_closed');

  const next = withdraw(report, now);
  await store.putReport(next);
  await uncontradictGoneVotes(c, report, {}, now);
  const around = await reassessNeighbours(c, next, now, { account: accountCache(store, now) });
  if (report.routable || around.some((r) => r.routableChanged)) await closuresGeoJson(c, { force: true });
  return json(WITHDRAWN_BODY);
}

async function withdrawMerge(c, report, uid) {
  const { store, now } = c;
  const merges = (await store.idempotencyForReport(uid, report.id)).filter((r) => r.merged);
  if (!merges.length) throw fail(404, 'not_report_owner');
  const last = merges.at(-1);
  if (last.withdrawnAt != null) return json(WITHDRAWN_BODY);
  if (now - last.at > EDIT_WINDOW_MS) throw fail(409, 'edit_window_closed');
  if (!isActive(report, now)) throw fail(409, 'report_not_active');

  let next = report;
  const mine = (await store.votesFor(report.id)).find((v) => v.uid === uid);
  // Only the vote this upload wrote; a later vote of the caller's own stays.
  if (mine && mine.kind === 'still_there' && last.voteAt != null && mine.at === last.voteAt) {
    await store.deleteVote(report.id, uid);
    const votes = await store.votesFor(report.id);
    // Votes and account ids both go after 30 days: with the account id gone,
    // older confirmations may be missing too, so the end time is kept.
    const allOnRecord = report.uid != null && !((report.retiredConfirmations ?? 0) > 0);
    next = withoutConfirmation(report, { uid, at: mine.at, votes, allOnRecord });
    await uncontradictGoneVotes(c, report, { by: uid, at: mine.at }, now);
  }
  for (const r of merges) if (r.withdrawnAt == null) await store.putIdempotency({ ...r, withdrawnAt: now });
  const result = await reassess(c, next, now);
  if (result.routableChanged) await closuresGeoJson(c, { force: true });
  return json(WITHDRAWN_BODY);
}

async function bumpGone(store, uid, now, by) {
  const a = await loadAccount(store, uid, now);
  a.gone = Math.max(0, (a.gone ?? 0) + by);
  await store.putAccount(a);
}

export async function voteReport(req, c) {
  const user = await c.auth.driver(req);
  c.limits.check('account', `u:${user.uid}`, c.now);
  const id = c.params.id;
  if (!ID_RE.test(id)) throw fail(400, 'invalid_id');
  const body = await readJson(req);
  if (body?.vote !== 'still_there' && body?.vote !== 'gone') throw fail(400, 'invalid_vote');
  const { store, now } = c;

  const report = await store.getReport(id);
  if (!report || report.status === 'rejected') throw fail(404, 'report_not_found');
  // A fixed camera waiting for confirmations exists only for established accounts.
  if (confirmationsMissing(report) > 0 && !(await isEstablished(store, user.uid, now))) throw fail(404, 'report_not_found');
  const allowed = voteAllowed(report, body.fix, now);
  if (!allowed.ok) throw fail(allowed.error === 'report_not_active' ? 409 : 400, allowed.error);

  const prev = (await store.votesFor(id)).find((x) => x.uid === user.uid);
  const kind = body.vote;
  let next = report;
  const ownConfirmation = kind === 'still_there' && user.uid === report.uid;
  if (!ownConfirmation) {
    next = applyVote(report, { uid: user.uid, kind, previousKind: prev?.kind ?? null }, now);
    await store.putVote({ reportId: id, uid: user.uid, kind, at: now, contradicted: false });
    if (kind === 'gone' && prev?.kind !== 'gone') await bumpGone(store, user.uid, now, 1);
    if (kind === 'still_there' && prev?.kind === 'gone') await bumpGone(store, user.uid, now, -1);
    if (kind === 'still_there') await contradictGoneVotes(c, report, user.uid, now);
  }

  const { report: after, removed } = await reassess(c, next, now);
  if (removed) return json({ ok: true, removed: true });
  return json({ ok: true, report: isUnconfirmed(after, now) ? unconfirmedView(after) : publicView(after) });
}
