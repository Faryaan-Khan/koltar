// Test harness for the HTTP API: memory store, fake tokens, dry-run push,
// in-process trip buffers and a clock the test moves.
import { createApp } from '../../src/api/app.js';
import { MemoryStore } from '../../src/store/memory.js';
import { createPushSender, createTopicClient } from '../../src/api/google.js';
import { localTripBuffers } from '../../src/store/trip-buffer-do.js';

export const INTERNAL = 'internal-test-secret-0123456789';

// Fake ID tokens: "uid:<uid>" plus ":admin" and ":2fa" flags.
export async function fakeVerifyIdToken(token) {
  const [kind, uid, ...flags] = token.split(':');
  if (kind !== 'uid' || !uid) throw new Error('bad token');
  return {
    uid,
    sub: uid,
    admin: flags.includes('admin') || undefined,
    firebase: { sign_in_provider: 'anonymous', ...(flags.includes('2fa') ? { sign_in_second_factor: 'totp' } : {}) },
  };
}

export async function fakeVerifyAppCheck(token) {
  if (token !== 'app-ok') throw new Error('bad app check');
  return { sub: '1:123:android:abc' };
}

export function makeHarness({ now, config = {}, limits, rateLimits = false } = {}) {
  const clock = { now };
  const store = new MemoryStore();
  const push = createPushSender({ mode: 'dry' });
  const topics = createTopicClient({ mode: 'dry' });
  const trips = localTripBuffers({ now: () => clock.now });
  const logs = [];
  let n = 0;
  const app = createApp({
    store,
    push,
    topics,
    trips,
    now: () => clock.now,
    newId: (prefix) => `${prefix}_t${String(++n).padStart(4, '0')}`,
    verifyIdToken: fakeVerifyIdToken,
    verifyAppCheck: fakeVerifyAppCheck,
    internalToken: INTERNAL,
    limits,
    log: (...a) => logs.push(a),
    config: { capSender: 'alerts.example.org', capSenderName: { en: 'Road reports', fr: 'Signalements routiers' }, rateLimits, ...config },
  });

  /**
   * call('POST', '/v1/reports', { body, uid, admin, mfa, appCheck = true, internal, headers })
   * Returns { status, headers, body (parsed JSON or text) }.
   */
  async function call(method, path, opts = {}) {
    const headers = { ...(opts.headers ?? {}) };
    if (opts.uid) headers.authorization = `Bearer uid:${opts.uid}${opts.admin ? ':admin' : ''}${opts.mfa ? ':2fa' : ''}`;
    if (opts.internal) headers.authorization = `Bearer ${opts.internal === true ? INTERNAL : opts.internal}`;
    if (opts.appCheck !== false) headers['x-firebase-appcheck'] = opts.appCheck ?? 'app-ok';
    let body;
    if (opts.body !== undefined) {
      body = typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body);
      headers['content-type'] = 'application/json';
    }
    const res = await app.fetch(new Request(`https://api.test${path}`, { method, headers, body }));
    const text = await res.text();
    let parsed = text;
    if ((res.headers.get('content-type') ?? '').includes('json')) parsed = text ? JSON.parse(text) : null;
    return { status: res.status, headers: res.headers, body: parsed, text };
  }

  return { app, call, store, push, topics, trips, clock, logs };
}
