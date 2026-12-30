// The Worker entry wired to a D1 stand-in and a fake Durable Object namespace.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import worker, { TripBufferObject, build } from '../src/worker.js';
import { configFromEnv } from '../src/api/config.js';
import { createSqliteD1 } from './helpers/d1-sqlite.js';
import { CRONS } from '../src/jobs/index.js';

const db = await createSqliteD1();

function namespace() {
  const objects = new Map();
  return {
    idFromName: (n) => n,
    get(id) {
      if (!objects.has(id)) objects.set(id, new TripBufferObject({}, {}));
      const o = objects.get(id);
      return { fetch: (url, init) => o.fetch(new Request(url, init)) };
    },
  };
}

test('config: safe defaults, placeholders, explicit opt-ins', () => {
  const c = configFromEnv({});
  assert.equal(c.capStatus, 'Test');
  assert.equal(c.pushMode, 'dry');
  assert.equal(c.appCheckRequired, true);
  assert.deepEqual(c.allowedOrigins, ['*']);
  assert.deepEqual(c.capSenderName, { en: 'Koltar', fr: 'Koltar' });
  assert.equal(c.capSender, 'alerts.example.org', 'placeholder until the host is chosen');
  assert.equal(c.publicBaseUrl, '', 'feed links use the request address until set');
  assert.equal(configFromEnv({ CAP_SENDER: 'alerts.koltar.example' }).capSender, 'alerts.koltar.example');
  const d = configFromEnv({ CAP_STATUS: 'Actual', PUSH_MODE: 'fcm', ALLOWED_ORIGINS: 'https://a.example, https://b.example', APP_CHECK_APP_IDS: '1:1:android:a,1:1:ios:b' });
  assert.equal(d.capStatus, 'Actual');
  assert.equal(d.pushMode, 'fcm');
  assert.deepEqual(d.allowedOrigins, ['https://a.example', 'https://b.example']);
  assert.equal(d.appCheckAppIds.length, 2);
});

test('worker: fetch and scheduled run against D1 and Durable Objects', { skip: db ? false : 'no node:sqlite' }, async () => {
  const env = { DB: db, TRIP_BUFFER: namespace(), INTERNAL_TOKEN: 'x'.repeat(32) };
  const waits = [];
  const ctx = { waitUntil: (p) => waits.push(p) };
  const res = await worker.fetch(new Request('https://api.example/v1/health'), env, ctx);
  assert.equal(res.status, 200);
  assert.equal((await res.json()).ok, true);
  assert.equal(build(env), build(env), 'one app per isolate');

  const probes = await worker.fetch(new Request('https://api.example/v1/probes', { method: 'POST', body: '{}' }), env, ctx);
  assert.equal(probes.status, 401, 'App Check is required by default');

  const internal = await worker.fetch(new Request('https://api.example/v1/internal/probes', { headers: { authorization: `Bearer ${'x'.repeat(32)}` } }), env, ctx);
  assert.deepEqual(await internal.json(), { batches: [] });

  worker.scheduled({ cron: CRONS.minute, scheduledTime: Date.now() }, env, ctx);
  await Promise.all(waits);
  const closures = await worker.fetch(new Request('https://api.example/v1/closures.geojson'), env, ctx);
  assert.equal((await closures.json()).type, 'FeatureCollection');
});
