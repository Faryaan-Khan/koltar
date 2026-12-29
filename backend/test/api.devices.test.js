import { test } from 'node:test';
import assert from 'node:assert/strict';
import { makeHarness } from './helpers/app.js';
import { MAX_TOPIC_OPS, syncTopics, tokenKey } from '../src/api/devices.js';
import { encode } from '../src/lib/geohash.js';
import { NOW, PAILLES_M1, PORT_LOUIS } from './helpers.js';

const TOKEN = 'fcm_' + 'a'.repeat(60);
const home = encode(PAILLES_M1.lat, PAILLES_M1.lng, 6);
const work = encode(PORT_LOUIS.lat, PORT_LOUIS.lng, 6);

test('devices: register, replace cells and language, no account id stored', async () => {
  const h = makeHarness({ now: NOW });
  const r = await h.call('POST', '/v1/devices', { uid: 'u_a', body: { token: TOKEN, lang: 'fr', cells: [home, work] } });
  assert.equal(r.status, 200);
  assert.deepEqual(r.body.topics, [`area_mauritius_fr`, `cell_${home}_fr`, `cell_${work}_fr`].sort());
  assert.equal(r.body.inSync, true);
  const stored = await h.store.getDevice(await tokenKey(TOKEN));
  assert.ok(!JSON.stringify(stored).includes('u_a'));
  assert.equal(h.topics.calls.length, 3);

  const r2 = await h.call('POST', '/v1/devices', { uid: 'u_a', body: { token: TOKEN, lang: 'en', cells: [home] } });
  assert.deepEqual(r2.body.topics, ['area_mauritius_en', `cell_${home}_en`]);
  const ops = h.topics.calls.slice(3).map((c) => `${c.op}:${c.topic}`);
  assert.equal(ops.length, 5);
  assert.ok(ops.slice(0, 3).every((o) => o.startsWith('unsubscribe:')), 'removals first');
  assert.ok(ops.slice(3).every((o) => o.startsWith('subscribe:')));
});

test('devices: validation codes', async () => {
  const h = makeHarness({ now: NOW });
  const cases = [
    [{ token: 'short', lang: 'en', cells: [] }, 'invalid_token'],
    [{ token: TOKEN, lang: 'de', cells: [] }, 'invalid_lang'],
    [{ token: TOKEN, lang: 'en', cells: 'x' }, 'cells_not_array'],
    [{ token: TOKEN, lang: 'en', cells: ['nope!!'] }, 'invalid_cell'],
    [{ token: TOKEN, lang: 'en', cells: ['s00000'] }, 'cell_outside_service_area'],
  ];
  for (const [b, code] of cases) assert.equal((await h.call('POST', '/v1/devices', { uid: 'u_a', body: b })).body.error, code);
  assert.equal((await h.call('POST', '/v1/devices', { body: cases[0][0] })).status, 401);
});

test('syncTopics stops at the per-call budget and on a failure', async () => {
  const calls = [];
  const topics = {
    subscribe: async (t, topic) => {
      if (topic === 'boom') throw new Error('nope');
      calls.push(topic);
    },
    unsubscribe: async (t, topic) => calls.push(`-${topic}`),
  };
  const want = Array.from({ length: MAX_TOPIC_OPS + 5 }, (_, i) => `t${i}`);
  const d = await syncTopics(topics, { token: TOKEN, topics: want, subscribed: [] });
  assert.equal(d.subscribed.length, MAX_TOPIC_OPS);
  const again = await syncTopics(topics, d);
  assert.equal(again.subscribed.length, want.length);
  const stuck = await syncTopics(topics, { token: TOKEN, topics: ['a', 'boom', 'c'], subscribed: [] });
  assert.deepEqual(stuck.subscribed, ['a']);
});
