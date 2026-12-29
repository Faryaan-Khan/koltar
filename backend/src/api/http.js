// HTTP plumbing: errors, JSON responses, body reading, CORS and security headers.
import { muTime } from '../lib/time.js';

export const MAX_BODY_BYTES = 32 * 1024;

/** When a block of `retryAfterS` seconds from `now` lifts, rounded up to the second, in Mauritius Time. */
export const retryAtOf = (now, retryAfterS) => muTime(Math.ceil((now + retryAfterS * 1000) / 1000) * 1000);

/**
 * An error the client sees: { ok: false, error: code, message } with an HTTP status.
 * With `retryAfterS` the reply carries a Retry-After header; with `now` as
 * well, the body also carries `retryAt`, the time the block lifts.
 */
export class HttpError extends Error {
  constructor(status, code, message, { retryAfterS, now, extra } = {}) {
    super(message ?? code);
    this.status = status;
    this.code = code;
    this.retryAfterS = retryAfterS;
    this.extra = retryAfterS && Number.isFinite(now) ? { ...extra, retryAt: retryAtOf(now, retryAfterS) } : extra;
  }
}

// English text for each stable error code. The app shows its own English and
// French text per code; these are for logs and developers. Every code here is
// in the Errors table of docs/api.md (test/errors-doc.test.js).
export const ERROR_MESSAGES = Object.freeze({
  not_found: 'Not found',
  method_not_allowed: 'Method not allowed',
  invalid_json: 'Body must be JSON',
  payload_too_large: 'Request body is larger than 32 KB',
  unauthenticated: 'Sign-in token missing or invalid',
  app_check_failed: 'App Check token missing or invalid',
  admin_required: 'Admin access required',
  second_factor_required: 'Admin actions need two-factor sign-in',
  rate_limited: 'Too many requests, try again later',
  report_cooldown: 'Wait before sending another report of this type',
  invalid_bbox: 'bbox must be west,south,east,north within 0.5 degrees',
  invalid_polyline: 'polyline6 must be an encoded route with at least two points',
  invalid_buffer: 'bufferM must be a number from 0 to 500',
  invalid_type: 'Unknown report type',
  invalid_subtype: 'Unknown subtype for this report type',
  invalid_location: 'Report position is not valid',
  invalid_heading: 'heading must be from 0 to 360',
  invalid_side: 'side must be my_side or other_side, and only police and accidents take it',
  invalid_fix: 'GPS fix is missing or not valid',
  invalid_client_id: 'clientId must be 8 to 64 letters, digits, _ or -',
  invalid_until: 'until is only for closures and must be within 7 days',
  out_of_area: 'Position is outside Mauritius and Rodrigues',
  stale_fix: 'GPS fix is too old or in the future',
  report_too_old: 'Report is more than 24 hours old or its life has already ended',
  poor_accuracy: 'GPS fix is not precise enough',
  too_far_from_fix: 'Report is too far from your position',
  report_not_found: 'Report not found',
  report_not_active: 'Report has ended',
  not_report_owner: 'No report of yours with this id',
  edit_window_closed: 'This report can no longer be changed',
  invalid_vote: 'vote must be still_there or gone',
  invalid_token: 'token must be an FCM registration token',
  invalid_lang: 'lang must be en or fr',
  cells_not_array: 'cells must be an array',
  too_many_cells: 'At most 30 cells',
  invalid_cell: 'Cells must be geohash-6 strings',
  cell_outside_service_area: 'Cell is outside Mauritius and Rodrigues',
  invalid_trip: 'trip must be a random id of 16 to 64 characters',
  too_many_points: 'At most 120 points per batch',
  invalid_points: 'points must be a non-empty array of probe points',
  invalid_limit: 'limit must be a whole number from 1 to 500',
  invalid_speeds: 'speeds must be an array',
  too_many_speeds: 'At most 5000 speeds per request',
  invalid_at: 'at must be a time',
  invalid_polygon: 'polygon must be a GeoJSON Polygon inside Mauritius or Rodrigues',
  invalid_reason: 'reason must be { en, fr } text',
  closure_not_found: 'Closure not found',
  invalid_decision: 'decision must be publish or reject',
  not_reviewable: 'Only pending or published reports can be reviewed this way',
  invalid_id: 'Id is not valid',
  signing_key_not_configured: 'Feeds are not signed on this deployment',
  internal_error: 'Internal error',
});

export const fail = (status, code, opts) => new HttpError(status, code, ERROR_MESSAGES[code] ?? code, opts);

export const SECURITY_HEADERS = Object.freeze({
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
  'strict-transport-security': 'max-age=31536000; includeSubDomains',
  'x-frame-options': 'DENY',
  'content-security-policy': "default-src 'none'; frame-ancestors 'none'",
  'cross-origin-resource-policy': 'cross-origin',
});

export function json(data, status = 200, headers = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', ...headers },
  });
}

export function errorResponse(err) {
  const known = err instanceof HttpError;
  const status = known ? err.status : 500;
  const code = known ? err.code : 'internal_error';
  const body = { ok: false, error: code, message: known ? err.message : ERROR_MESSAGES.internal_error, ...(known ? err.extra : {}) };
  const headers = known && err.retryAfterS ? { 'retry-after': String(err.retryAfterS) } : {};
  if (known && err.allow) headers.allow = err.allow;
  return json(body, status, headers);
}

/** Reads a JSON body of at most MAX_BODY_BYTES. */
export async function readJson(request, { maxBytes = MAX_BODY_BYTES } = {}) {
  const declared = Number(request.headers.get('content-length'));
  if (Number.isFinite(declared) && declared > maxBytes) throw fail(413, 'payload_too_large');
  const buf = await request.arrayBuffer();
  if (buf.byteLength > maxBytes) throw fail(413, 'payload_too_large');
  try {
    return JSON.parse(new TextDecoder().decode(buf));
  } catch {
    throw fail(400, 'invalid_json');
  }
}

/** CORS headers for a request. `allowed` is a list of origins, or ['*']. */
export function corsHeaders(request, allowed) {
  const origin = request.headers.get('origin');
  const headers = {
    'access-control-allow-methods': 'GET, POST, PATCH, DELETE, OPTIONS',
    'access-control-allow-headers': 'authorization, content-type, x-firebase-appcheck',
    'access-control-expose-headers': 'x-feed-signature, retry-after',
    'access-control-max-age': '86400',
    vary: 'origin',
  };
  if (allowed.includes('*')) headers['access-control-allow-origin'] = '*';
  else if (origin && allowed.includes(origin)) headers['access-control-allow-origin'] = origin;
  return headers;
}

/** Copy of a response with extra headers (headers already set win). */
export function withHeaders(response, headers) {
  const res = new Response(response.body, response);
  for (const [k, v] of Object.entries(headers)) if (!res.headers.has(k)) res.headers.set(k, v);
  return res;
}
