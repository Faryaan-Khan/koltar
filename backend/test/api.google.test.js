import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import {
  APP_CHECK_JWKS,
  ID_TOKEN_JWKS,
  clearJwksCache,
  createPushSender,
  createTopicClient,
  verifyFirebaseAppCheck,
  verifyFirebaseIdToken,
} from '../src/api/google.js';
import { createAuth, timingSafeEqual } from '../src/api/auth.js';
import { b64url } from '../src/alerts/sign.js';

const NOW = Date.parse('2026-12-30T08:00:00+04:00');
const nowS = Math.floor(NOW / 1000);
const PROJECT = 'demo-project';
const NUMBER = '123456789';
const ALG = { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' };

const keys = await crypto.subtle.generateKey({ ...ALG, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) }, true, ['sign', 'verify']);
const otherKeys = await crypto.subtle.generateKey({ ...ALG, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) }, true, ['sign', 'verify']);
const jwk = { ...(await crypto.subtle.exportKey('jwk', keys.publicKey)), kid: 'k1', alg: 'RS256', use: 'sig' };

async function sign(claims, { kid = 'k1', key = keys.privateKey, typ = 'JWT' } = {}) {
  const h = b64url(JSON.stringify({ alg: 'RS256', kid, typ }));
  const p = b64url(JSON.stringify(claims));
  const s = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(`${h}.${p}`));
  return `${h}.${p}.${b64url(s)}`;
}

let fetched = [];
const fakeFetch = async (url, init) => {
  fetched.push({ url: String(url), init });
  if (url === ID_TOKEN_JWKS || url === APP_CHECK_JWKS) {
    return new Response(JSON.stringify({ keys: [jwk] }), { headers: { 'cache-control': 'public, max-age=600' } });
  }
  if (url === 'https://oauth2.googleapis.com/token') return Response.json({ access_token: 'ya29.test', expires_in: 3600 });
  if (String(url).includes('/messages:send')) return Response.json({ name: 'projects/demo/messages/1' });
  if (String(url).startsWith('https://iid.googleapis.com/')) return Response.json({ results: [{}] });
  return new Response('nope', { status: 404 });
};
const opts = { fetchImpl: fakeFetch, now: NOW };

beforeEach(() => {
  clearJwksCache();
  fetched = [];
});

const idClaims = (over = {}) => ({
  iss: `https://securetoken.google.com/${PROJECT}`,
  aud: PROJECT,
  sub: 'anon_uid_1',
  iat: nowS - 10,
  exp: nowS + 3600,
  auth_time: nowS - 10,
  firebase: { sign_in_provider: 'anonymous' },
  ...over,
});

test('Firebase ID token: valid anonymous token gives the uid', async () => {
  const claims = await verifyFirebaseIdToken(await sign(idClaims()), PROJECT, opts);
  assert.equal(claims.uid, 'anon_uid_1');
  await verifyFirebaseIdToken(await sign(idClaims()), PROJECT, opts);
  assert.equal(fetched.length, 1, 'keys cached');
});

test('Firebase ID token: rejects wrong audience, issuer, expiry, key and signature', async () => {
  const bad = [
    await sign(idClaims({ aud: 'other' })),
    await sign(idClaims({ iss: 'https://securetoken.google.com/other' })),
    await sign(idClaims({ exp: nowS - 3600 })),
    await sign(idClaims({ sub: '' })),
    await sign(idClaims(), { kid: 'unknown' }),
    await sign(idClaims(), { key: otherKeys.privateKey }),
    'not.a.jwt',
    'garbage',
  ];
  for (const t of bad) await assert.rejects(verifyFirebaseIdToken(t, PROJECT, opts));
});

test('App Check token: project number, audience and registered apps', async () => {
  const c = (over) => ({ iss: `https://firebaseappcheck.googleapis.com/${NUMBER}`, aud: [`projects/${NUMBER}`, `projects/${PROJECT}`], sub: '1:123:android:abc', exp: nowS + 3600, iat: nowS, ...over });
  assert.equal((await verifyFirebaseAppCheck(await sign(c()), NUMBER, opts)).sub, '1:123:android:abc');
  assert.ok(await verifyFirebaseAppCheck(await sign(c({ sub: '1:123:ios:def' })), NUMBER, { ...opts, appIds: ['1:123:android:abc', '1:123:ios:def'] }));
  await assert.rejects(verifyFirebaseAppCheck(await sign(c({ sub: '1:999:web:x' })), NUMBER, { ...opts, appIds: ['1:123:android:abc'] }));
  await assert.rejects(verifyFirebaseAppCheck(await sign(c({ iss: 'https://firebaseappcheck.googleapis.com/1' })), NUMBER, opts));
  await assert.rejects(verifyFirebaseAppCheck(await sign(c({ aud: ['projects/1'] })), NUMBER, opts));
  await assert.rejects(verifyFirebaseAppCheck(await sign(c(), { typ: 'X' }), NUMBER, opts));
});

test('FCM sender and topic client call Google with a service-account token', async () => {
  const { privateKey } = await crypto.subtle.generateKey({ ...ALG, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) }, true, ['sign']);
  const der = new Uint8Array(await crypto.subtle.exportKey('pkcs8', privateKey));
  const pem = `-----BEGIN PRIVATE KEY-----\n${btoa(String.fromCharCode(...der))}\n-----END PRIVATE KEY-----\n`;
  const sa = { client_email: 'push@demo.iam.gserviceaccount.com', private_key: pem };
  const push = createPushSender({ mode: 'fcm', projectId: PROJECT, serviceAccount: sa, fetchImpl: fakeFetch, now: () => NOW });
  const r = await push.send([{ message: { topic: 'area_mauritius_en' } }, { message: { topic: 'area_mauritius_fr' } }]);
  assert.deepEqual(r, { sent: 2, failed: 0, dryRun: false });
  const sends = fetched.filter((f) => f.url.includes('messages:send'));
  assert.equal(sends.length, 2);
  assert.equal(sends[0].init.headers.authorization, 'Bearer ya29.test');

  const topics = createTopicClient({ mode: 'fcm', serviceAccount: sa, fetchImpl: fakeFetch, now: () => NOW });
  await topics.subscribe('tok', 'cell_mk2e8f_en');
  await topics.unsubscribe('tok', 'cell_mk2e8f_en');
  assert.ok(fetched.some((f) => f.url.endsWith('batchAdd')));
  assert.ok(fetched.some((f) => f.url.endsWith('batchRemove')));
  assert.throws(() => createPushSender({ mode: 'fcm' }));
});

test('dry-run push keeps messages and sends nothing', async () => {
  const push = createPushSender();
  assert.equal(push.mode, 'dry');
  assert.deepEqual(await push.send([{ message: { topic: 't' } }]), { sent: 1, failed: 0, dryRun: true });
  assert.equal(push.sent.length, 1);
});

test('timingSafeEqual and the internal guard', async () => {
  assert.equal(await timingSafeEqual('abc', 'abc'), true);
  assert.equal(await timingSafeEqual('abc', 'abd'), false);
  assert.equal(await timingSafeEqual('abc', 'abcd'), false);
  assert.equal(await timingSafeEqual(undefined, ''), false);
  const auth = createAuth({ internalToken: 's3cret-value' });
  const req = (h) => new Request('https://x/', { headers: h });
  assert.ok(await auth.internal(req({ authorization: 'Bearer s3cret-value' })));
  await assert.rejects(auth.internal(req({ authorization: 'Bearer s3cret-valuE' })), (e) => e.code === 'unauthenticated');
  const noSecret = createAuth({});
  await assert.rejects(noSecret.internal(req({ authorization: 'Bearer ' })), (e) => e.status === 401);
});
