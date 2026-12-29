import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { makeHarness } from './helpers/app.js';
import { parseMmsWarnings } from '../src/warnings/mms.js';
import { ingestWarnings } from '../src/api/service.js';
import { buildClosures, MAX_CLOSURES } from '../src/api/closures.js';
import { parseSignatureHeader, verifyBody } from '../src/alerts/sign.js';
import { NOW, PAILLES_M1, body, offset } from './helpers.js';

const fixture = (name) => readFileSync(new URL(`./fixtures/${name}`, import.meta.url), 'utf8');
const RAIN_AT = Date.parse('2027-03-02T15:00:00+04:00');
const torrential = () => parseMmsWarnings(fixture('sample-cap-torrential-mauritius.xml'), { now: RAIN_AT });
const ctxOf = (h) => ({ store: h.store, push: h.push, defer: () => {}, log: () => {} });

async function signingKey() {
  const { privateKey } = await crypto.subtle.generateKey({ name: 'Ed25519' }, true, ['sign', 'verify']);
  return JSON.stringify(await crypto.subtle.exportKey('jwk', privateKey));
}

test('warnings: unavailable before the first poll, never an empty "no warnings"', async () => {
  const h = makeHarness({ now: RAIN_AT });
  const r = await h.call('GET', '/v1/warnings');
  assert.equal(r.status, 200);
  assert.equal(r.body.source, null);
  assert.equal(r.body.status, 'warnings_unavailable');
});

test('warnings: a poll stores and pushes; a failed poll keeps the last known; an empty poll ends them', async () => {
  const h = makeHarness({ now: RAIN_AT });
  const ws = torrential();
  assert.equal(ws.length, 1);
  const res = await ingestWarnings(ctxOf(h), { source: 'mms-cap', warnings: ws, fetchedAt: RAIN_AT, errors: [] }, RAIN_AT);
  assert.equal(res.started.length, 1);
  assert.deepEqual(res.pushed.map((m) => m.message.topic).sort(), ['area_mauritius_en', 'area_mauritius_fr']);
  assert.equal(res.pushed[0].message.android.priority, 'high');

  let r = await h.call('GET', '/v1/warnings');
  assert.equal(r.body.source, 'mms-cap');
  assert.equal(r.body.status, 'ok');
  assert.equal(r.body.warnings.length, 1);
  const w = r.body.warnings[0];
  assert.equal(w.kind, 'rain');
  assert.equal(w.level, 'torrential');
  assert.match(w.issuedAt, /\+04:00$/);
  assert.ok(w.headline.en && w.headline.fr);
  assert.ok(!('active' in w));

  const again = await ingestWarnings(ctxOf(h), { source: 'mms-cap', warnings: torrential(), fetchedAt: RAIN_AT + 5 * 60_000 }, RAIN_AT + 5 * 60_000);
  assert.equal(again.pushed.length, 0, 'no push when nothing changed');

  h.clock.now = RAIN_AT + 10 * 60_000;
  await ingestWarnings(ctxOf(h), { source: null, warnings: [], fetchedAt: h.clock.now, errors: [{}] }, h.clock.now);
  r = await h.call('GET', '/v1/warnings');
  assert.equal(r.body.source, null);
  assert.equal(r.body.status, 'warnings_unavailable');
  assert.equal(r.body.warnings.length, 1, 'last known warning still shown');
  assert.ok(r.body.lastSuccessAt);

  h.clock.now = RAIN_AT + 15 * 60_000;
  const end = await ingestWarnings(ctxOf(h), { source: 'mms-cap', warnings: [], fetchedAt: h.clock.now }, h.clock.now);
  assert.equal(end.ended.length, 1);
  r = await h.call('GET', '/v1/warnings');
  assert.deepEqual(r.body.warnings, []);
  assert.equal(r.body.status, 'ok');
  const cap = await h.call('GET', `/v1/cap/${w.id}.xml`);
  assert.equal(cap.status, 200);
  assert.match(cap.text, /<msgType>Cancel<\/msgType>/);
  assert.match(cap.text, /<language>fr-MU<\/language>/);
});

test('warnings: a stale status (job not running) reads as unavailable', async () => {
  const h = makeHarness({ now: RAIN_AT });
  await ingestWarnings(ctxOf(h), { source: 'mms-cap', warnings: [], fetchedAt: RAIN_AT }, RAIN_AT);
  h.clock.now = RAIN_AT + 3600_000;
  assert.equal((await h.call('GET', '/v1/warnings')).body.status, 'warnings_unavailable');
});

test('cap.xml is signed and verifies with the published key', async () => {
  const key = await signingKey();
  const h = makeHarness({ now: NOW, config: { signingKey: key, signingKid: 'k2026' } });
  await h.call('POST', '/v1/reports', { uid: 'u_a', body: body() });
  const feed = await h.call('GET', '/v1/cap.xml');
  assert.equal(feed.status, 200);
  assert.match(feed.headers.get('content-type'), /atom\+xml/);
  assert.match(feed.text, /<entry>/);
  const sig = parseSignatureHeader(feed.headers.get('x-feed-signature'));
  assert.equal(sig.kid, 'k2026');
  const jwk = await h.call('GET', '/v1/.well-known/feed-signing-key.json');
  assert.equal(jwk.body.kid, 'k2026');
  assert.equal(jwk.body.d, undefined, 'private part never published');
  assert.equal(await verifyBody(feed.text, sig.sig, jwk.body), true);
  assert.equal(await verifyBody(feed.text + ' ', sig.sig, jwk.body), false);

  const id = (await h.store.activeReports({ now: NOW }))[0].id;
  const item = await h.call('GET', `/v1/cap/${id}.xml`);
  assert.match(item.text, /<msgType>Alert<\/msgType>/);
  assert.ok(await verifyBody(item.text, parseSignatureHeader(item.headers.get('x-feed-signature')).sig, jwk.body));
  assert.equal((await h.call('GET', '/v1/cap/r_unknown.xml')).status, 404);
});

test('without a signing key the feed is unsigned and the key route says so', async () => {
  const h = makeHarness({ now: NOW });
  const feed = await h.call('GET', '/v1/cap.xml');
  assert.equal(feed.headers.get('x-feed-signature'), null);
  const k = await h.call('GET', '/v1/.well-known/feed-signing-key.json');
  assert.equal(k.status, 404);
  assert.equal(k.body.error, 'signing_key_not_configured');
});

// ---------------------------------------------------------------------------
// Closures

const ring = (w, s, e, n) => [[w, s], [e, s], [e, n], [w, n], [w, s]];
const routable = (id, p, over = {}) => ({ id, type: 'closure', subtype: 'closed', lat: p.lat, lng: p.lng, routable: true, confidence: 0.7, expiresAt: NOW + 3600_000, until: null, ...over });

test('closures: touching boxes merge, corner neighbours stay apart, admin areas absorb reports', () => {
  const a = PAILLES_M1;
  const b = offset(a, 0, 100); // overlapping box east of a
  const far = offset(a, 5000);
  const corner = offset(far, 120, 120); // touches far only at a corner
  const inAdmin = offset(a, -3000);
  const admin = { id: 'c_admin', polygon: { type: 'Polygon', coordinates: [ring(inAdmin.lng - 0.01, inAdmin.lat - 0.01, inAdmin.lng + 0.01, inAdmin.lat + 0.01)] }, until: NOW + 3600_000 };
  const g = buildClosures(
    [routable('r1', a), routable('r2', b, { type: 'flood', subtype: 'impassable', confidence: 0.9 }), routable('r3', far), routable('r4', corner), routable('r5', inAdmin), routable('r6', far, { routable: false })],
    [admin],
    { now: NOW },
  );
  assert.equal(g.type, 'FeatureCollection');
  const ids = g.features.map((f) => f.properties.id);
  assert.deepEqual(ids, ['c_admin', 'r2', 'r3', 'r4']);
  const merged = g.features[1];
  assert.equal(merged.properties.type, 'flood', 'merged area takes the worst type');
  assert.equal(merged.properties.count, 2);
  for (const f of g.features) {
    const c = f.geometry.coordinates[0];
    assert.deepEqual(c[0], c[c.length - 1]);
    assert.equal(f.geometry.type, 'Polygon');
  }
});

test('closures: at most 50, worst first', () => {
  const many = Array.from({ length: 80 }, (_, i) => routable(`r${String(i).padStart(2, '0')}`, offset(PAILLES_M1, i * 500), { confidence: i / 100, type: i % 2 ? 'flood' : 'closure' }));
  const g = buildClosures(many, [], { now: NOW });
  assert.equal(g.features.length, MAX_CLOSURES);
  assert.ok(g.features.slice(0, 40).every((f) => f.properties.type === 'flood'));
  assert.equal(g.features[0].properties.id, 'r79');
});

test('GET closures.geojson and admin closures', async () => {
  const h = makeHarness({ now: NOW });
  const admin = { uid: 'u_admin', admin: true, mfa: true };
  const poly = { type: 'Polygon', coordinates: [ring(57.49, -20.2, 57.5, -20.19)] };
  const bad = [
    [{ polygon: { type: 'Point' }, until: '2026-12-31T00:00:00+04:00' }, 'invalid_polygon'],
    [{ polygon: { type: 'Polygon', coordinates: [ring(55.4, -21.2, 55.5, -21.1)] }, until: '2026-12-31T00:00:00+04:00' }, 'invalid_polygon'],
    [{ polygon: poly, until: '2020-01-01T00:00:00+04:00' }, 'invalid_until'],
    [{ polygon: poly, until: '2026-12-31T00:00:00+04:00', reason: { en: 'x' } }, 'invalid_reason'],
  ];
  for (const [b, code] of bad) assert.equal((await h.call('POST', '/v1/admin/closures', { ...admin, body: b })).body.error, code);
  assert.equal((await h.call('POST', '/v1/admin/closures', { uid: 'u_x', body: { polygon: poly } })).status, 403);

  const created = await h.call('POST', '/v1/admin/closures', { ...admin, body: { polygon: poly, until: '2026-12-31T00:00:00+04:00', reason: { en: 'Roadworks', fr: 'Travaux' } } });
  assert.equal(created.status, 201);
  const id = created.body.closure.id;
  let g = await h.call('GET', '/v1/closures.geojson');
  assert.equal(g.status, 200);
  assert.match(g.headers.get('content-type'), /geo\+json/);
  assert.equal(g.headers.get('cache-control'), 'public, max-age=30, s-maxage=30');
  assert.deepEqual(g.body.features.map((f) => f.properties), [{ id, type: 'admin', until: '2026-12-31T00:00:00+04:00' }]);

  assert.equal((await h.call('DELETE', `/v1/admin/closures/${id}`, admin)).body.deleted, true);
  assert.equal((await h.call('DELETE', `/v1/admin/closures/${id}`, admin)).body.error, 'closure_not_found');
  g = await h.call('GET', '/v1/closures.geojson');
  assert.deepEqual(g.body.features, []);
});
