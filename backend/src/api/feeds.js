// Open data: official warnings, closures for routing, the signed CAP feed and
// its public key.
import { muTime } from '../lib/time.js';
import { isPublic, publicView, wasShown } from '../reports/lifecycle.js';
import { capFeed, reportToCap, warningToCap } from '../alerts/cap.js';
import { publicJwk, signatureHeader } from '../alerts/sign.js';
import { fail, json } from './http.js';
import { buildClosures } from './closures.js';
import { WARNINGS_STATUS_KEY } from './service.js';

const MINUTE = 60_000;
export const WARNINGS_STALE_MS = 20 * MINUTE; // four missed polls: the job is not running
export const CLOSURES_KEY = 'closures';
export const CLOSURES_MAX_AGE_MS = 90_000;
export const CAP_FEED_MAX_REPORTS = 500;
export const CAP_ENDED_REPORTS_MS = 60 * MINUTE;
export const CAP_ENDED_WARNINGS_MS = 24 * 60 * MINUTE;

const iso = (ms) => (ms == null ? null : muTime(ms));

export function warningView(w) {
  return {
    id: w.id,
    kind: w.kind,
    level: w.level,
    area: w.area,
    system: w.system ?? null,
    issuedAt: iso(w.issuedAt),
    expiresAt: iso(w.expiresAt),
    severity: w.severity,
    drivingImpact: w.drivingImpact,
    headline: w.headline,
    advice: w.advice,
    sourceUrl: w.sourceUrl ?? null,
  };
}

/**
 * When the last poll read nothing (or no poll ran recently) the answer says
 * so with source null and status 'warnings_unavailable', and still lists the
 * last warnings known to be in force: an empty list would read as "no
 * warnings", which is not known.
 */
export async function getWarnings(req, c) {
  const status = await c.store.getMeta(WARNINGS_STATUS_KEY);
  const warnings = (await c.store.activeWarnings(c.now)).map(warningView);
  const fresh = status && c.now - (status.fetchedAt ?? 0) <= WARNINGS_STALE_MS;
  const headers = { 'cache-control': 'public, max-age=60, s-maxage=60' };
  if (!status || !fresh || status.source == null) {
    return json(
      {
        generatedAt: muTime(c.now),
        source: null,
        status: 'warnings_unavailable',
        fetchedAt: iso(status?.fetchedAt),
        lastSuccessAt: iso(status?.lastSuccessAt),
        warnings,
      },
      200,
      headers,
    );
  }
  return json({ generatedAt: muTime(c.now), source: status.source, status: 'ok', fetchedAt: iso(status.fetchedAt), warnings }, 200, headers);
}

/** Builds and caches the closures collection. `force` skips the cache. */
export async function closuresGeoJson(c, { force = false } = {}) {
  if (!force) {
    const cached = await c.store.getMeta(CLOSURES_KEY);
    if (cached && c.now - cached.at < CLOSURES_MAX_AGE_MS) return cached.geojson;
  }
  const geojson = buildClosures(await c.store.routableReports({ now: c.now }), await c.store.activeAdminClosures(c.now), { now: c.now });
  geojson.generatedAt = muTime(c.now);
  await c.store.putMeta(CLOSURES_KEY, { at: c.now, geojson });
  return geojson;
}

export async function getClosures(req, c) {
  const geojson = await closuresGeoJson(c);
  return new Response(JSON.stringify(geojson), {
    headers: { 'content-type': 'application/geo+json; charset=utf-8', 'cache-control': 'public, max-age=30, s-maxage=30' },
  });
}

// ---------------------------------------------------------------------------
// CAP
// ---------------------------------------------------------------------------

function capOpts(c) {
  const cfg = c.config;
  return { sender: cfg.capSender, senderName: cfg.capSenderName, status: cfg.capStatus, web: cfg.webUrl || undefined, now: c.now };
}

const baseUrl = (c) => (c.config.publicBaseUrl || c.url.origin).replace(/\/+$/, '');

/** Report fields reportToCap needs; an admin rejection is published as a Cancel like a removal. */
const capReport = (r) => ({ ...publicView(r), status: r.status === 'rejected' ? 'removed' : r.status, endedAt: r.endedAt ?? null });

async function signed(c, body, contentType, maxAge) {
  const headers = { 'content-type': contentType, 'cache-control': `public, max-age=${maxAge}, s-maxage=${maxAge}` };
  if (c.config.signingKey) headers['x-feed-signature'] = await signatureHeader(body, c.config.signingKey, c.config.signingKid);
  return new Response(body, { headers });
}

export async function getCapFeed(req, c) {
  const { store, now } = c;
  const live = (await store.activeReports({ now })).filter((r) => isPublic(r, now)).slice(0, CAP_FEED_MAX_REPORTS);
  // A fixed camera that ended before it was ever confirmed was never public: no Cancel for it.
  const ended = (await store.endedReports({ since: now - CAP_ENDED_REPORTS_MS, now, limit: 200 })).filter(wasShown);
  const reports = [...live, ...ended].map((r) => ({ ...publicView(r), updatedAt: r.endedAt ?? r.lastConfirmedAt ?? r.createdAt }));
  const warnings = [...(await store.activeWarnings(now)), ...(await store.endedWarnings({ since: now - CAP_ENDED_WARNINGS_MS }))];
  const base = baseUrl(c);
  const body = capFeed([...warnings, ...reports], { selfUrl: `${base}/v1/cap.xml`, baseUrl: base, updated: now });
  return signed(c, body, 'application/atom+xml; charset=utf-8', 30);
}

export async function getCapItem(req, c) {
  const id = c.params.id;
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(id)) throw fail(400, 'invalid_id');
  let body;
  if (id.startsWith('w_')) {
    const w = await c.store.getWarning(id);
    if (!w) throw fail(404, 'not_found');
    body = warningToCap(w, capOpts(c));
  } else {
    const r = await c.store.getReport(id);
    if (!r || r.publishedAt == null) throw fail(404, 'not_found');
    // A fixed camera still waiting for confirmations is not public yet, and one
    // that ended before it was confirmed never was.
    if (r.status === 'published' && !r.endedAt && !isPublic(r, c.now)) throw fail(404, 'not_found');
    if (!wasShown(r)) throw fail(404, 'not_found');
    body = reportToCap(capReport(r), capOpts(c));
  }
  return signed(c, body, 'application/cap+xml; charset=utf-8', 60);
}

export async function getSigningKey(req, c) {
  if (!c.config.signingKey) throw fail(404, 'signing_key_not_configured');
  return json(publicJwk(c.config.signingKey, c.config.signingKid), 200, { 'cache-control': 'public, max-age=3600' });
}
