// POST /v1/devices: push registration. The server keeps the FCM token, the
// language and the geohash-6 cells the app asked for (home and current
// route), replaced on every call and dropped after 30 days without one. No
// account id and no location history are stored.
import { deviceCells, deviceTopics } from '../alerts/targeting.js';
import { sameTopics } from '../store/store.js';
import { fail, json, readJson } from './http.js';

// Cloudflare's free plan allows 50 outgoing requests per invocation, and each
// topic change is one request; the rest is finished by the minute job.
export const MAX_TOPIC_OPS = 40;
const TOKEN_RE = /^[A-Za-z0-9_:-]{20,4096}$/;
const enc = new TextEncoder();

export async function tokenKey(token) {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-256', enc.encode(token)));
  return [...d].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Brings a device's FCM topic subscriptions in line with `device.topics`,
 * removals first, at most `maxOps` changes. Returns the updated device; its
 * `subscribed` lists what is actually subscribed now.
 */
export async function syncTopics(topics, device, { maxOps = MAX_TOPIC_OPS, log } = {}) {
  const want = new Set(device.topics);
  const have = new Set(device.subscribed ?? []);
  const ops = [
    ...[...have].filter((t) => !want.has(t)).map((t) => ['unsubscribe', t]),
    ...[...want].filter((t) => !have.has(t)).map((t) => ['subscribe', t]),
  ];
  for (const [op, topic] of ops.slice(0, maxOps)) {
    try {
      await topics[op](device.token, topic);
      if (op === 'subscribe') have.add(topic);
      else have.delete(topic);
    } catch (err) {
      log?.('topic_sync_failed', `${op}: ${err?.message ?? err}`);
      break;
    }
  }
  return { ...device, subscribed: [...have].sort() };
}

export async function registerDevice(req, c) {
  const user = await c.auth.driver(req);
  c.limits.check('account', `u:${user.uid}`, c.now);
  const body = await readJson(req);
  if (typeof body?.token !== 'string' || !TOKEN_RE.test(body.token)) throw fail(400, 'invalid_token');
  if (body.lang !== 'en' && body.lang !== 'fr') throw fail(400, 'invalid_lang');
  const cells = deviceCells(body.cells);
  if (!cells.ok) throw fail(400, cells.error);

  const key = await tokenKey(body.token);
  const prev = await c.store.getDevice(key);
  let device = {
    key,
    token: body.token,
    lang: body.lang,
    cells: cells.cells,
    area: cells.area,
    topics: deviceTopics({ cells: cells.cells, area: cells.area, lang: body.lang }).sort(),
    subscribed: prev?.subscribed ?? [],
    updatedAt: c.now,
  };
  device = await syncTopics(c.topics, device, { log: c.log });
  await c.store.putDevice(device);
  return json({ ok: true, topics: device.topics, inSync: sameTopics(device.topics, device.subscribed) });
}
