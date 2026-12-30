// The HTTP API: routing, CORS, security headers, per-IP limits and errors.
// Contract: docs/api.md (OpenAPI: docs/openapi.yaml).
//
// createApp takes every dependency as an argument (store, token verifiers,
// push sender, topic client, trip buffers, clock), so the Worker, the local
// dev server and the tests run the same code.
import { b64url } from '../alerts/sign.js';
import { createAuth } from './auth.js';
import { HttpError, SECURITY_HEADERS, corsHeaders, errorResponse, fail, json, withHeaders } from './http.js';
import { clientIp, createLimits } from './ratelimit.js';
import { alongRoute, createReport, listReports, refineReport, voteReport, withdrawReport } from './reports.js';
import { getCapFeed, getCapItem, getClosures, getSigningKey, getWarnings } from './feeds.js';
import { postProbes, postSegmentSpeeds, takeProbes } from './traffic.js';
import { registerDevice } from './devices.js';
import { createClosure, deleteClosure, getQueue, reviewReport } from './admin.js';

export const VERSION = '0.3.0';

const health = (req, c) => json({ ok: true, version: c.config.version ?? VERSION });

// [method, path, handler, per-IP limiter]. Routes with their own checks
// (probes, internal) use their own limiter or none.
export const ROUTES = Object.freeze([
  ['GET', /^\/v1\/health$/, health, 'ipRead'],
  ['GET', /^\/v1\/reports$/, listReports, 'ipRead'],
  ['POST', /^\/v1\/reports\/along-route$/, alongRoute, 'ipRead'],
  ['POST', /^\/v1\/reports$/, createReport, 'ipWrite'],
  ['PATCH', /^\/v1\/reports\/(?<id>[^/]+)$/, refineReport, 'ipWrite'],
  ['DELETE', /^\/v1\/reports\/(?<id>[^/]+)$/, withdrawReport, 'ipWrite'],
  ['POST', /^\/v1\/reports\/(?<id>[^/]+)\/votes$/, voteReport, 'ipWrite'],
  ['GET', /^\/v1\/warnings$/, getWarnings, 'ipRead'],
  ['GET', /^\/v1\/closures\.geojson$/, getClosures, 'ipRead'],
  ['GET', /^\/v1\/cap\.xml$/, getCapFeed, 'ipRead'],
  ['GET', /^\/v1\/cap\/(?<id>[^/]+)\.xml$/, getCapItem, 'ipRead'],
  ['GET', /^\/v1\/\.well-known\/feed-signing-key\.json$/, getSigningKey, 'ipRead'],
  ['POST', /^\/v1\/devices$/, registerDevice, 'ipWrite'],
  ['POST', /^\/v1\/probes$/, postProbes, null],
  ['GET', /^\/v1\/internal\/probes$/, takeProbes, null],
  ['POST', /^\/v1\/internal\/segment-speeds$/, postSegmentSpeeds, null],
  ['GET', /^\/v1\/admin\/queue$/, getQueue, 'ipWrite'],
  ['POST', /^\/v1\/admin\/reports\/(?<id>[^/]+)\/review$/, reviewReport, 'ipWrite'],
  ['POST', /^\/v1\/admin\/closures$/, createClosure, 'ipWrite'],
  ['DELETE', /^\/v1\/admin\/closures\/(?<id>[^/]+)$/, deleteClosure, 'ipWrite'],
]);

export const newId = (prefix) => `${prefix}_${b64url(crypto.getRandomValues(new Uint8Array(12)))}`;

function match(method, pathname) {
  const allowed = new Set();
  for (const [m, re, handler, limit] of ROUTES) {
    const hit = re.exec(pathname);
    if (!hit) continue;
    allowed.add(m);
    if (m === 'GET') allowed.add('HEAD');
    if (m !== method) continue;
    const params = {};
    for (const [k, v] of Object.entries(hit.groups ?? {})) {
      try {
        params[k] = decodeURIComponent(v);
      } catch {
        throw fail(400, 'invalid_id');
      }
    }
    return { handler, limit, params };
  }
  if (!allowed.size) throw fail(404, 'not_found');
  allowed.add('OPTIONS');
  const err = fail(405, 'method_not_allowed');
  err.allow = [...allowed].sort().join(', ');
  throw err;
}

/**
 * @param deps {
 *   store, config,
 *   verifyIdToken, verifyAppCheck, internalToken, appCheckRequired,
 *   push: { send(bodies) }, topics: { subscribe, unsubscribe }, trips: { add, closeAll },
 *   now = Date.now, newId, log, limits (createLimits options)
 * }
 */
export function createApp(deps) {
  const config = { version: VERSION, allowedOrigins: ['*'], capStatus: 'Test', ...deps.config };
  const auth =
    deps.auth ??
    createAuth({
      verifyIdToken: deps.verifyIdToken,
      verifyAppCheck: deps.verifyAppCheck,
      internalToken: deps.internalToken,
      appCheckRequired: deps.appCheckRequired ?? true,
    });
  const limits = createLimits(deps.limits ?? {}, { enabled: config.rateLimits !== false });
  const now = deps.now ?? Date.now;
  const log = deps.log ?? (() => {});
  const pending = new Set();

  const shared = {
    store: deps.store,
    config,
    auth,
    limits,
    push: deps.push,
    topics: deps.topics,
    trips: deps.trips,
    newId: deps.newId ?? newId,
    log,
  };

  async function fetch(request, { waitUntil } = {}) {
    const url = new URL(request.url);
    const cors = corsHeaders(request, config.allowedOrigins);
    if (request.method === 'OPTIONS') return withHeaders(new Response(null, { status: 204 }), { ...cors, ...SECURITY_HEADERS });
    const defer = (p) => {
      const guarded = Promise.resolve(p).catch((err) => log('deferred_failed', String(err?.message ?? err)));
      if (waitUntil) waitUntil(guarded);
      else {
        pending.add(guarded);
        guarded.finally(() => pending.delete(guarded));
      }
    };
    const head = request.method === 'HEAD';
    let res;
    try {
      const { handler, limit, params } = match(head ? 'GET' : request.method, url.pathname);
      const c = { ...shared, now: now(), url, ip: clientIp(request), params, defer };
      if (limit) limits.check(limit, `${limit}:${c.ip}`, c.now);
      res = await handler(request, c);
    } catch (err) {
      if (!(err instanceof HttpError)) log('internal_error', String(err?.stack ?? err));
      res = errorResponse(err);
    }
    if (head) res = new Response(null, res);
    return withHeaders(res, { ...cors, ...SECURITY_HEADERS });
  }

  /** Waits for background work (pushes) started by earlier requests. For tests and the dev server. */
  async function settle() {
    while (pending.size) await Promise.allSettled([...pending]);
  }

  return { fetch, settle, context: shared };
}
