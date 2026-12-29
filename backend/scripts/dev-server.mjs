#!/usr/bin/env node
// Local API on Node with the in-memory store and dry-run push, so `npm run dev`
// works offline with no Cloudflare or Firebase account.
//
//   PORT=8787                  listen port
//   DEV_WARNINGS=on            poll the real MMS feed every 5 minutes (needs network)
//   FIREBASE_PROJECT_ID=...    verify real Firebase ID tokens instead of dev tokens
//
// Dev tokens: send `Authorization: Bearer dev:<uid>` for a driver and
// `dev:<uid>:admin` for an admin with a second factor. App Check is off.
// The internal token is printed at start.
import { createServer } from 'node:http';
import { randomBytes } from 'node:crypto';
import { createApp } from '../src/api/app.js';
import { configFromEnv } from '../src/api/config.js';
import { createPushSender, createTopicClient, verifyFirebaseIdToken } from '../src/api/google.js';
import { MemoryStore } from '../src/store/memory.js';
import { localTripBuffers } from '../src/store/trip-buffer-do.js';
import { minuteJob, warningsJob } from '../src/jobs/index.js';

const port = Number(process.env.PORT ?? 8787);
const internalToken = process.env.INTERNAL_TOKEN ?? randomBytes(24).toString('base64url');
const log = (event, detail = '') => console.log(`[${new Date().toISOString()}] ${event} ${detail}`);

async function devVerifyIdToken(token) {
  const [kind, uid, role] = token.split(':');
  if (kind !== 'dev' || !/^[A-Za-z0-9_-]{1,64}$/.test(uid ?? '')) throw new Error('Use a dev:<uid> token');
  return { uid, sub: uid, admin: role === 'admin' || undefined, firebase: role === 'admin' ? { sign_in_second_factor: 'totp' } : {} };
}

async function devSigningKey() {
  const { privateKey } = await crypto.subtle.generateKey({ name: 'Ed25519' }, true, ['sign', 'verify']);
  return JSON.stringify(await crypto.subtle.exportKey('jwk', privateKey));
}

const env = { ...process.env, APP_CHECK: 'off', PUSH_MODE: 'dry', CAP_STATUS: 'Test' };
const config = { ...configFromEnv(env), signingKey: process.env.CAP_SIGNING_KEY || (await devSigningKey()), signingKid: 'dev' };
const store = new MemoryStore();
const trips = localTripBuffers();
const push = createPushSender({ mode: 'dry' });
const topics = createTopicClient({ mode: 'dry' });
const projectId = process.env.FIREBASE_PROJECT_ID;

const app = createApp({
  store,
  config,
  push,
  topics,
  trips,
  log,
  internalToken,
  appCheckRequired: false,
  verifyIdToken: projectId ? (t) => verifyFirebaseIdToken(t, projectId) : devVerifyIdToken,
});

const server = createServer(async (req, res) => {
  try {
    const chunks = [];
    for await (const c of req) chunks.push(c);
    const body = chunks.length && req.method !== 'GET' && req.method !== 'HEAD' ? Buffer.concat(chunks) : undefined;
    const headers = new Headers();
    for (const [k, v] of Object.entries(req.headers)) if (v != null) headers.set(k, Array.isArray(v) ? v.join(', ') : v);
    headers.set('cf-connecting-ip', req.socket.remoteAddress ?? 'local');
    const request = new Request(`http://localhost:${port}${req.url}`, { method: req.method, headers, body });
    const response = await app.fetch(request);
    res.writeHead(response.status, Object.fromEntries(response.headers));
    res.end(Buffer.from(await response.arrayBuffer()));
    log(req.method, `${req.url} ${response.status}`);
  } catch (err) {
    log('dev_server_error', err?.stack ?? err);
    res.writeHead(500, { 'content-type': 'application/json' });
    res.end('{"ok":false,"error":"internal_error","message":"Internal error"}');
  }
});

const jobDeps = { store, trips, push, topics, config, log };
const every = (ms, fn) => setInterval(() => fn().catch((e) => log('job_failed', e?.message ?? e)), ms).unref();
every(60_000, async () => log('minute_job', JSON.stringify(await minuteJob(jobDeps, Date.now()))));
if (process.env.DEV_WARNINGS === 'on') {
  const poll = async () => log('warnings_job', JSON.stringify(await warningsJob(jobDeps, Date.now())));
  poll().catch((e) => log('job_failed', e?.message ?? e));
  every(5 * 60_000, poll);
}

server.listen(port, () => {
  console.log(`API on http://localhost:${port}/v1/health`);
  console.log(`Driver token: Bearer dev:<uid>   Admin token: Bearer dev:<uid>:admin`);
  console.log(`Internal token: Bearer ${internalToken}`);
  console.log(`Push is dry-run; ${push.sent.length} messages so far. App Check is off.`);
});
