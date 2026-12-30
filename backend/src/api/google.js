// Google and Firebase over plain fetch and WebCrypto (no firebase-admin, which
// needs Node APIs that Workers do not have):
//   - Firebase ID token and App Check token verification (RS256, Google JWKS)
//   - service-account OAuth access token (JWT bearer grant)
//   - FCM HTTP v1 send and topic membership (Instance ID batch API)
// Every function takes an optional `fetchImpl` and `now` so tests run offline.
import { b64url, b64urlDecode } from '../alerts/sign.js';

const enc = new TextEncoder();
const dec = new TextDecoder();
const decodeJson = (part) => JSON.parse(dec.decode(b64urlDecode(part)));

export const ID_TOKEN_JWKS = 'https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com';
export const APP_CHECK_JWKS = 'https://firebaseappcheck.googleapis.com/v1/jwks';
const CLOCK_SKEW_S = 60;

const jwksCache = new Map(); // url -> { keys, exp }

async function getJwks(url, fetchImpl, nowMs) {
  const hit = jwksCache.get(url);
  if (hit && hit.exp > nowMs) return hit.keys;
  const res = await fetchImpl(url);
  if (!res.ok) throw new Error(`Could not fetch signing keys: ${res.status}`);
  const maxAge = Number(/max-age=(\d+)/.exec(res.headers.get('cache-control') ?? '')?.[1] ?? 3600);
  const { keys } = await res.json();
  jwksCache.set(url, { keys, exp: nowMs + Math.min(maxAge, 6 * 3600) * 1000 });
  return keys;
}

/** Forgets cached signing keys (tests, key rotation). */
export const clearJwksCache = () => jwksCache.clear();

/** Verifies an RS256 JWT against a JWKS URL. Returns { header, claims }. */
export async function verifyRs256(token, jwksUrl, { fetchImpl = fetch, now = Date.now() } = {}) {
  const parts = String(token ?? '').split('.');
  if (parts.length !== 3) throw new Error('Malformed token');
  const [h, p, s] = parts;
  const header = decodeJson(h);
  const claims = decodeJson(p);
  if (header.alg !== 'RS256') throw new Error('Unexpected token algorithm');
  const jwk = (await getJwks(jwksUrl, fetchImpl, now)).find((k) => k.kid === header.kid);
  if (!jwk) throw new Error('Unknown signing key');
  const key = await crypto.subtle.importKey('jwk', jwk, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['verify']);
  const ok = await crypto.subtle.verify('RSASSA-PKCS1-v1_5', key, b64urlDecode(s), enc.encode(`${h}.${p}`));
  if (!ok) throw new Error('Bad token signature');
  const nowS = Math.floor(now / 1000);
  if (typeof claims.exp !== 'number' || claims.exp < nowS - CLOCK_SKEW_S) throw new Error('Token expired');
  if (typeof claims.iat === 'number' && claims.iat > nowS + CLOCK_SKEW_S) throw new Error('Token issued in the future');
  return { header, claims };
}

/**
 * Firebase Auth ID token (anonymous sign-in included). Returns the claims
 * with `uid`. Checks issuer, audience, expiry and subject.
 */
export async function verifyFirebaseIdToken(token, projectId, opts = {}) {
  if (!projectId) throw new Error('Firebase project id is not set');
  const { claims } = await verifyRs256(token, ID_TOKEN_JWKS, opts);
  if (claims.iss !== `https://securetoken.google.com/${projectId}`) throw new Error('Wrong token issuer');
  if (claims.aud !== projectId) throw new Error('Wrong token audience');
  if (typeof claims.sub !== 'string' || !claims.sub || claims.sub.length > 128) throw new Error('Token has no subject');
  if (typeof claims.auth_time === 'number' && claims.auth_time > Math.floor((opts.now ?? Date.now()) / 1000) + CLOCK_SKEW_S) {
    throw new Error('Token auth time in the future');
  }
  return { ...claims, uid: claims.sub };
}

/**
 * Firebase App Check token (Play Integrity on Android, App Attest on iOS; both
 * reach the server as the same App Check JWT). `appIds`, when given, limits
 * which registered apps are accepted (claim `sub`).
 */
export async function verifyFirebaseAppCheck(token, projectNumber, { appIds = [], ...opts } = {}) {
  if (!projectNumber) throw new Error('Firebase project number is not set');
  const { header, claims } = await verifyRs256(token, APP_CHECK_JWKS, opts);
  if (header.typ !== 'JWT') throw new Error('Bad App Check token header');
  if (claims.iss !== `https://firebaseappcheck.googleapis.com/${projectNumber}`) throw new Error('Wrong App Check issuer');
  const aud = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
  if (!aud.includes(`projects/${projectNumber}`)) throw new Error('Wrong App Check audience');
  if (appIds.length && !appIds.includes(claims.sub)) throw new Error('App not registered for this API');
  return claims;
}

// ---------------------------------------------------------------------------
// Service-account access token
// ---------------------------------------------------------------------------

export const FCM_SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
let tokenCache = null; // { email, token, exp }

async function importPrivateKey(pem) {
  const body = String(pem).replace(/-----[^-]+-----/g, '').replace(/\s+/g, '');
  const der = Uint8Array.from(atob(body), (c) => c.charCodeAt(0));
  return crypto.subtle.importKey('pkcs8', der, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
}

/** OAuth access token for a service-account JSON (Worker secret FIREBASE_SERVICE_ACCOUNT). */
export async function getAccessToken(serviceAccount, { fetchImpl = fetch, now = Date.now(), scope = FCM_SCOPE } = {}) {
  const nowS = Math.floor(now / 1000);
  if (tokenCache && tokenCache.email === serviceAccount.client_email && tokenCache.exp - 60 > nowS) return tokenCache.token;
  const header = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const claims = b64url(
    JSON.stringify({ iss: serviceAccount.client_email, scope, aud: 'https://oauth2.googleapis.com/token', iat: nowS, exp: nowS + 3600 }),
  );
  const key = await importPrivateKey(serviceAccount.private_key);
  const sig = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, enc.encode(`${header}.${claims}`));
  const res = await fetchImpl('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: `${header}.${claims}.${b64url(sig)}` }),
  });
  if (!res.ok) throw new Error(`OAuth token request failed: ${res.status}`);
  const json = await res.json();
  tokenCache = { email: serviceAccount.client_email, token: json.access_token, exp: nowS + (json.expires_in ?? 3600) };
  return tokenCache.token;
}

// ---------------------------------------------------------------------------
// FCM
// ---------------------------------------------------------------------------

/**
 * Push sender. `mode`:
 *   'fcm'  real sends with the service account
 *   'dry'  nothing leaves the server; messages are kept in `sent` (dev, tests)
 * send(bodies) takes the request bodies built by alerts/targeting.js fcmMessages.
 */
export function createPushSender({ mode = 'dry', projectId, serviceAccount, fetchImpl = fetch, now = Date.now, log = () => {} } = {}) {
  const sent = [];
  if (mode === 'dry') {
    return {
      mode,
      sent,
      async send(bodies) {
        sent.push(...bodies);
        return { sent: bodies.length, failed: 0, dryRun: true };
      },
    };
  }
  if (!projectId || !serviceAccount) throw new Error('FCM needs a project id and a service account');
  return {
    mode,
    sent,
    async send(bodies) {
      const token = await getAccessToken(serviceAccount, { fetchImpl, now: now() });
      const results = await Promise.allSettled(
        bodies.map(async (body) => {
          const res = await fetchImpl(`https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`, {
            method: 'POST',
            headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
            body: JSON.stringify(body),
          });
          if (!res.ok) throw new Error(`FCM send failed: ${res.status}`);
          return res.json();
        }),
      );
      const failed = results.filter((r) => r.status === 'rejected');
      for (const f of failed) log('fcm_send_failed', String(f.reason?.message ?? f.reason));
      return { sent: results.length - failed.length, failed: failed.length, dryRun: false };
    },
  };
}

/**
 * FCM topic membership. Same modes as the push sender. Each call changes one
 * topic for one token, so a device with 31 topics costs 31 requests; callers
 * keep within the Worker's subrequest limit (see api/devices.js).
 */
export function createTopicClient({ mode = 'dry', serviceAccount, fetchImpl = fetch, now = Date.now } = {}) {
  const calls = [];
  if (mode === 'dry') {
    return {
      mode,
      calls,
      async subscribe(token, topic) {
        calls.push({ op: 'subscribe', token, topic });
      },
      async unsubscribe(token, topic) {
        calls.push({ op: 'unsubscribe', token, topic });
      },
    };
  }
  if (!serviceAccount) throw new Error('Topic management needs a service account');
  const call = async (op, token, topic) => {
    const access = await getAccessToken(serviceAccount, { fetchImpl, now: now() });
    const res = await fetchImpl(`https://iid.googleapis.com/iid/v1:${op === 'subscribe' ? 'batchAdd' : 'batchRemove'}`, {
      method: 'POST',
      headers: { authorization: `Bearer ${access}`, access_token_auth: 'true', 'content-type': 'application/json' },
      body: JSON.stringify({ to: `/topics/${topic}`, registration_tokens: [token] }),
    });
    if (!res.ok) throw new Error(`Topic ${op} failed: ${res.status}`);
    const json = await res.json();
    const err = json.results?.[0]?.error;
    if (err) throw new Error(`Topic ${op} failed: ${err}`);
  };
  return {
    mode,
    calls,
    subscribe: (token, topic) => call('subscribe', token, topic),
    unsubscribe: (token, topic) => call('unsubscribe', token, topic),
  };
}
