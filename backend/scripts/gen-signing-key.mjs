#!/usr/bin/env node
// Makes an Ed25519 key pair for the signed CAP feed.
//
//   node scripts/gen-signing-key.mjs [kid] > private-jwk.json
//   wrangler secret put CAP_SIGNING_KEY < private-jwk.json
//   then set FEED_KEY_ID = "<kid>" in wrangler.toml and delete private-jwk.json
//
// The private JWK goes to stdout only; the public JWK and the steps go to
// stderr, so the secret is never mixed with anything else.
const kid = process.argv[2] ?? `k${new Date().toISOString().slice(0, 7).replace('-', '')}`;
if (!/^[A-Za-z0-9._-]{1,64}$/.test(kid)) {
  console.error('Key id must be 1-64 characters of A-Z a-z 0-9 . _ -');
  process.exit(1);
}
const { privateKey, publicKey } = await crypto.subtle.generateKey({ name: 'Ed25519' }, true, ['sign', 'verify']);
const priv = await crypto.subtle.exportKey('jwk', privateKey);
const pub = await crypto.subtle.exportKey('jwk', publicKey);
process.stdout.write(JSON.stringify(priv) + '\n');
console.error(`Key id: ${kid}`);
console.error(`Public key (served at /v1/.well-known/feed-signing-key.json): ${JSON.stringify({ ...pub, kid, use: 'sig', alg: 'EdDSA' })}`);
console.error('Next: wrangler secret put CAP_SIGNING_KEY < <the file you saved stdout to>, then FEED_KEY_ID in wrangler.toml.');
