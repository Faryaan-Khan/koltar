import test from 'node:test';
import assert from 'node:assert/strict';
import {
  b64url,
  b64urlDecode,
  signBody,
  verifyBody,
  signatureHeader,
  parseSignatureHeader,
  publicJwk,
} from '../src/alerts/sign.js';

async function keyPair() {
  const { privateKey, publicKey } = await crypto.subtle.generateKey({ name: 'Ed25519' }, true, ['sign', 'verify']);
  return {
    privateJwk: JSON.stringify(await crypto.subtle.exportKey('jwk', privateKey)),
    publicJwk: await crypto.subtle.exportKey('jwk', publicKey),
  };
}

const BODY = '<?xml version="1.0" encoding="UTF-8"?>\n<alert>Route fermée à Curepipe</alert>\n';

test('b64url round trip without padding or + /', () => {
  const bytes = Uint8Array.from({ length: 256 }, (_, i) => i);
  const s = b64url(bytes);
  assert.doesNotMatch(s, /[+/=]/);
  assert.deepEqual(b64urlDecode(s), bytes);
  assert.equal(new TextDecoder().decode(b64urlDecode(b64url('Mahébourg'))), 'Mahébourg');
  assert.throws(() => b64urlDecode('abc$'));
});

test('signature round trip and tampered body', async () => {
  const { privateJwk, publicJwk: pub } = await keyPair();
  const sig = await signBody(BODY, privateJwk);
  assert.equal(b64urlDecode(sig).length, 64);
  assert.equal(await verifyBody(BODY, sig, pub), true);
  assert.equal(await verifyBody(BODY.replace('fermée', 'ouverte'), sig, pub), false);
  // Flip one bit of the signature. Writing zeros over its last characters
  // changes nothing when the last byte is already 0, which for Ed25519 (the
  // top four bits of that byte are always 0) happens one time in 16.
  const flipped = b64urlDecode(sig);
  flipped[10] ^= 1;
  assert.equal(await verifyBody(BODY, b64url(flipped), pub), false);
  assert.equal(await verifyBody(BODY, 'not base64!', pub), false);
});

test('a different key does not verify', async () => {
  const a = await keyPair();
  const b = await keyPair();
  const sig = await signBody(BODY, a.privateJwk);
  assert.equal(await verifyBody(BODY, sig, b.publicJwk), false);
});

test('signature header carries kid and verifies', async () => {
  const { privateJwk, publicJwk: pub } = await keyPair();
  const header = await signatureHeader(BODY, privateJwk, 'feed-2026-12');
  assert.match(header, /^ed25519;kid=feed-2026-12;sig=[A-Za-z0-9_-]{86}$/);
  const parsed = parseSignatureHeader(header);
  assert.equal(parsed.kid, 'feed-2026-12');
  assert.equal(await verifyBody(BODY, parsed.sig, pub), true);
  await assert.rejects(signatureHeader(BODY, privateJwk, 'bad kid;sig=x'));
  assert.equal(parseSignatureHeader('rsa;kid=a;sig=b'), null);
  assert.equal(parseSignatureHeader('ed25519;kid=a'), null);
});

test('published key has no private part and still verifies', async () => {
  const { privateJwk } = await keyPair();
  const pub = publicJwk(privateJwk, 'k1');
  assert.equal(pub.d, undefined);
  assert.deepEqual(Object.keys(pub).sort(), ['alg', 'crv', 'kid', 'kty', 'use', 'x']);
  const sig = await signBody(BODY, privateJwk);
  assert.equal(await verifyBody(BODY, sig, pub), true);
});

test('rejects a key that is not a private Ed25519 JWK', async () => {
  const { publicJwk: pub } = await keyPair();
  await assert.rejects(signBody(BODY, JSON.stringify(pub)));
});
