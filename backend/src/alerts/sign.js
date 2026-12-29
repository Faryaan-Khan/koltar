// Ed25519 signatures on the public feeds (CAP and Atom).
//
// The server signs the exact response bytes and sends the result in
//   x-feed-signature: ed25519;kid=<key id>;sig=<base64url signature>
// Consumers fetch the public key from /v1/.well-known/feed-signing-key.json,
// pick it by `kid` and verify before trusting an alert. See docs/alerts.md.
//
// WebCrypto only, so the same code runs on Workers, Node 20+ and browsers.

const enc = new TextEncoder();

/** base64url without padding, from a string (UTF-8) or bytes. */
export function b64url(input) {
  const bytes = typeof input === 'string' ? enc.encode(input) : new Uint8Array(input);
  let bin = '';
  for (let i = 0; i < bytes.length; i += 0x8000) {
    bin += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  }
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

/** Bytes from base64url (padding optional). Throws on characters outside the alphabet. */
export function b64urlDecode(str) {
  const s = String(str).replace(/-/g, '+').replace(/_/g, '/');
  if (!/^[A-Za-z0-9+/]*$/.test(s)) throw new Error('Invalid base64url');
  const bin = atob(s + '='.repeat((4 - (s.length % 4)) % 4));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
}

const toBytes = (body) => (typeof body === 'string' ? enc.encode(body) : new Uint8Array(body));

// Importing a key is cheap but not free; the secret does not change while an
// isolate lives, so keep the last one.
let cachedSigningKey = null;

async function importSigningKey(privateJwkString) {
  if (cachedSigningKey?.source === privateJwkString) return cachedSigningKey.key;
  const jwk = typeof privateJwkString === 'string' ? JSON.parse(privateJwkString) : privateJwkString;
  if (jwk.kty !== 'OKP' || jwk.crv !== 'Ed25519' || !jwk.d) throw new Error('Signing key must be a private Ed25519 JWK');
  const key = await crypto.subtle.importKey('jwk', jwk, { name: 'Ed25519' }, false, ['sign']);
  cachedSigningKey = { source: privateJwkString, key };
  return key;
}

/**
 * Detached signature over the exact body bytes, base64url.
 * @param body              string (encoded as UTF-8) or bytes
 * @param privateJwkString  private Ed25519 JWK as a JSON string (Worker secret FEED_SIGNING_KEY)
 */
export async function signBody(body, privateJwkString) {
  const key = await importSigningKey(privateJwkString);
  return b64url(await crypto.subtle.sign({ name: 'Ed25519' }, key, toBytes(body)));
}

/** Verifies a body against a public Ed25519 JWK (object or JSON string). False on any malformed input. */
export async function verifyBody(body, sigB64url, publicJwk) {
  try {
    const jwk = typeof publicJwk === 'string' ? JSON.parse(publicJwk) : publicJwk;
    const { d: _private, ...pub } = jwk;
    const key = await crypto.subtle.importKey('jwk', pub, { name: 'Ed25519' }, false, ['verify']);
    return await crypto.subtle.verify({ name: 'Ed25519' }, key, b64urlDecode(sigB64url), toBytes(body));
  } catch {
    return false;
  }
}

/** Value of the x-feed-signature header: 'ed25519;kid=<kid>;sig=<base64url>'. */
export async function signatureHeader(body, privateJwkString, kid) {
  if (!/^[A-Za-z0-9._-]{1,64}$/.test(String(kid ?? ''))) throw new Error('Key id must be 1-64 characters of A-Z a-z 0-9 . _ -');
  return `ed25519;kid=${kid};sig=${await signBody(body, privateJwkString)}`;
}

/** Parses an x-feed-signature header. Returns { alg, kid, sig } or null. */
export function parseSignatureHeader(value) {
  const [alg, ...params] = String(value ?? '').split(';').map((p) => p.trim());
  if (alg !== 'ed25519') return null;
  const out = { alg };
  for (const p of params) {
    const i = p.indexOf('=');
    if (i > 0) out[p.slice(0, i)] = p.slice(i + 1);
  }
  return out.kid && out.sig ? out : null;
}

/** Public half of a private JWK, for /v1/.well-known/feed-signing-key.json. */
export function publicJwk(privateJwkString, kid) {
  const { kty, crv, x } = typeof privateJwkString === 'string' ? JSON.parse(privateJwkString) : privateJwkString;
  return { kty, crv, x, kid, use: 'sig', alg: 'EdDSA' };
}
