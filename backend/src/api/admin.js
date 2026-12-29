// Moderation routes for the web map. Every route needs the `admin` claim and
// a sign-in with a second factor (auth.admin).
import { areaOf } from '../lib/geo.js';
import { muTime, toMs } from '../lib/time.js';
import { isActive, publicView } from '../reports/lifecycle.js';
import { fail, json, readJson } from './http.js';
import { closuresGeoJson } from './feeds.js';
import { loadAccount, pushReport, reassess } from './service.js';

export const MAX_CLOSURE_DAYS = 90;
export const MAX_RING_POINTS = 200;
const ID_RE = /^[A-Za-z0-9_-]{1,64}$/;
const DAY = 24 * 3600_000;

function adminView(r) {
  return {
    ...publicView(r, { withStatus: true }),
    goneVotes: r.goneVotes ?? 0,
    reporterTrust: r.reporterTrust,
    flags: r.flags ?? [],
  };
}

export async function getQueue(req, c) {
  await c.auth.admin(req);
  const reports = await c.store.pendingReports({ now: c.now, limit: 100 });
  return json({ ok: true, generatedAt: muTime(c.now), reports: reports.map(adminView) });
}

export async function reviewReport(req, c) {
  const admin = await c.auth.admin(req);
  const id = c.params.id;
  if (!ID_RE.test(id)) throw fail(400, 'invalid_id');
  const body = await readJson(req);
  if (body?.decision !== 'publish' && body?.decision !== 'reject') throw fail(400, 'invalid_decision');
  const { store, now } = c;
  const report = await store.getReport(id);
  if (!report) throw fail(404, 'report_not_found');
  if (!isActive(report, now)) throw fail(409, 'not_reviewable');
  const reviewed = { reviewedAt: now, reviewedBy: admin.uid };

  if (body.decision === 'publish') {
    if (report.status !== 'pending') throw fail(409, 'not_reviewable');
    const published = { ...report, ...reviewed, status: 'published', publishedAt: now };
    await store.putReport(published);
    const { report: after } = await reassess(c, published, now);
    if (after.status === 'published') pushReport(c, after, now);
    if (after.routable) await closuresGeoJson(c, { force: true });
    return json({ ok: true, report: adminView(after) });
  }

  const rejected = { ...report, ...reviewed, status: 'rejected', routable: false, expiresAt: now, endedAt: now, settledAt: now };
  await store.putReport(rejected);
  if (report.uid != null) {
    const account = await loadAccount(store, report.uid, now);
    await store.putAccount({ ...account, rejected: (account.rejected ?? 0) + 1 });
  }
  if (report.routable) await closuresGeoJson(c, { force: true });
  return json({ ok: true, report: adminView(rejected) });
}

const isPos = (p) => Array.isArray(p) && p.length >= 2 && Number.isFinite(p[0]) && Number.isFinite(p[1]);

/** GeoJSON Polygon, one closed ring of 4 to 200 positions, every vertex in one service area. */
export function validatePolygon(poly) {
  if (poly?.type !== 'Polygon' || !Array.isArray(poly.coordinates) || poly.coordinates.length !== 1) return null;
  const ring = poly.coordinates[0];
  if (!Array.isArray(ring) || ring.length < 4 || ring.length > MAX_RING_POINTS || !ring.every(isPos)) return null;
  const [f, l] = [ring[0], ring[ring.length - 1]];
  if (f[0] !== l[0] || f[1] !== l[1]) return null;
  const areas = new Set(ring.map(([lng, lat]) => areaOf({ lat, lng })));
  if (areas.size !== 1 || areas.has(null)) return null;
  return { type: 'Polygon', coordinates: [ring.map(([lng, lat]) => [lng, lat])] };
}

function validateReason(reason) {
  if (reason == null) return { ok: true, value: null };
  const ok = (s) => typeof s === 'string' && s.trim().length > 0 && s.length <= 200;
  if (typeof reason !== 'object' || !ok(reason.en) || !ok(reason.fr)) return { ok: false };
  return { ok: true, value: { en: reason.en.trim(), fr: reason.fr.trim() } };
}

const closureView = (x) => ({
  id: x.id,
  polygon: x.polygon,
  until: muTime(x.until),
  reason: x.reason,
  createdAt: muTime(x.createdAt),
});

export async function createClosure(req, c) {
  const admin = await c.auth.admin(req);
  const body = await readJson(req);
  const polygon = validatePolygon(body?.polygon);
  if (!polygon) throw fail(400, 'invalid_polygon');
  const until = typeof body.until === 'string' ? toMs(body.until) : 0;
  if (!until || until <= c.now || until - c.now > MAX_CLOSURE_DAYS * DAY) throw fail(400, 'invalid_until');
  const reason = validateReason(body.reason);
  if (!reason.ok) throw fail(400, 'invalid_reason');
  const closure = { id: c.newId('c'), polygon, until, reason: reason.value, createdAt: c.now, createdBy: admin.uid };
  await c.store.putAdminClosure(closure);
  await closuresGeoJson(c, { force: true });
  return json({ ok: true, closure: closureView(closure) }, 201);
}

export async function deleteClosure(req, c) {
  await c.auth.admin(req);
  const id = c.params.id;
  if (!ID_RE.test(id)) throw fail(400, 'invalid_id');
  if (!(await c.store.deleteAdminClosure(id))) throw fail(404, 'closure_not_found');
  await closuresGeoJson(c, { force: true });
  return json({ ok: true, deleted: true });
}
