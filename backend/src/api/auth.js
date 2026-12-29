// Who is calling: driver (Firebase ID token + App Check), traffic intake (App
// Check only), internal jobs (shared secret) and admins (admin claim and a
// second factor). Token verifiers are injected, so tests use fake tokens.
import { fail } from './http.js';

const enc = new TextEncoder();

export function bearer(request) {
  const h = request.headers.get('authorization') ?? '';
  return /^Bearer [^\s]+$/.test(h) ? h.slice(7) : null;
}

/**
 * Constant-time string comparison: both sides are hashed first, so neither
 * the length nor the first differing byte shows in the timing.
 */
export async function timingSafeEqual(a, b) {
  const [x, y] = await Promise.all([
    crypto.subtle.digest('SHA-256', enc.encode(String(a ?? ''))),
    crypto.subtle.digest('SHA-256', enc.encode(String(b ?? ''))),
  ]);
  const u = new Uint8Array(x);
  const v = new Uint8Array(y);
  let diff = 0;
  for (let i = 0; i < u.length; i++) diff |= u[i] ^ v[i];
  return diff === 0 && typeof a === 'string' && typeof b === 'string';
}

/**
 * @param deps {
 *   verifyIdToken(token) -> claims with uid (throws when invalid),
 *   verifyAppCheck(token) -> claims (throws when invalid),
 *   internalToken: shared secret for the Routing jobs,
 *   appCheckRequired: false only for local development
 * }
 */
export function createAuth({ verifyIdToken, verifyAppCheck, internalToken, appCheckRequired = true }) {
  async function appCheck(request) {
    if (!appCheckRequired) return { skipped: true };
    const token = request.headers.get('x-firebase-appcheck');
    if (!token || !verifyAppCheck) throw fail(401, 'app_check_failed');
    try {
      return await verifyAppCheck(token);
    } catch {
      throw fail(401, 'app_check_failed');
    }
  }

  async function user(request) {
    const token = bearer(request);
    if (!token || !verifyIdToken) throw fail(401, 'unauthenticated');
    let claims;
    try {
      claims = await verifyIdToken(token);
    } catch {
      throw fail(401, 'unauthenticated');
    }
    if (!claims?.uid) throw fail(401, 'unauthenticated');
    return claims;
  }

  return {
    /** Driver: ID token (anonymous is fine) and App Check. */
    async driver(request) {
      const claims = await user(request);
      await appCheck(request);
      return claims;
    },

    /** Traffic intake: App Check only. The Authorization header is never read here. */
    appCheck,

    /** Routing jobs: Authorization: Bearer <INTERNAL_TOKEN>. */
    async internal(request) {
      const token = bearer(request);
      if (!internalToken || !token || !(await timingSafeEqual(token, internalToken))) throw fail(401, 'unauthenticated');
      return { internal: true };
    },

    /** Admin: ID token with the `admin` claim, signed in with a second factor. */
    async admin(request) {
      const claims = await user(request);
      if (claims.admin !== true) throw fail(403, 'admin_required');
      if (!claims.firebase?.sign_in_second_factor) throw fail(403, 'second_factor_required');
      return claims;
    },
  };
}
