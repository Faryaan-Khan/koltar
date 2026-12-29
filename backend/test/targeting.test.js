import test from 'node:test';
import assert from 'node:assert/strict';
import {
  ALERT_RADIUS_M,
  cellsForReport,
  cellsForWarning,
  cellTopic,
  areaTopic,
  deviceTopics,
  fcmMessages,
  reportAlert,
  warningAlert,
  deviceCells,
  FCM_CONDITION_MAX_TOPICS,
} from '../src/alerts/targeting.js';
import { encode, bounds, center } from '../src/lib/geohash.js';
import { haversineM, AREAS } from '../src/lib/geo.js';
import { REPORT_TYPES } from '../src/reports/types.js';

const PORT_LOUIS = { lat: -20.1609, lng: 57.5012 };
const CUREPIPE = { lat: -20.3163, lng: 57.5259 };
const MAHEBOURG = { lat: -20.4081, lng: 57.7 };
const PORT_MATHURIN = { lat: -19.6833, lng: 63.4167 };

const NOW = Date.parse('2026-12-30T08:15:00+04:00');

const report = (over = {}) => ({
  id: 'r_test1',
  type: 'accident',
  subtype: 'major',
  ...PORT_LOUIS,
  heading: 182,
  createdAt: '2026-12-30T08:01:12+04:00',
  expiresAt: '2026-12-30T09:31:12+04:00',
  confidence: 0.82,
  confirmations: 4,
  text: { en: 'Major accident', fr: 'Accident grave' },
  ...over,
});

const warning = (over = {}) => ({
  id: 'w_cyclone_2027_02_class2',
  kind: 'cyclone',
  level: 'class_2',
  area: 'mauritius',
  issuedAt: '2027-02-10T10:00:00+04:00',
  expiresAt: null,
  headline: { en: 'Cyclone warning Class II in force', fr: 'Avis de cyclone de classe II en vigueur' },
  advice: { en: 'Secure loose objects and stock up.', fr: 'Attachez les objets et faites des provisions.' },
  sourceUrl: 'https://metservice.intnet.mu',
  active: true,
  ...over,
});

test('every report type has a radius', () => {
  for (const t of Object.keys(REPORT_TYPES)) {
    assert.ok(ALERT_RADIUS_M[t] >= 300 && ALERT_RADIUS_M[t] <= 3000, t);
  }
});

test('a mobile speed check is pushed as close as police', () => {
  assert.equal(ALERT_RADIUS_M.camera, 500);
  assert.equal(ALERT_RADIUS_M.camera, ALERT_RADIUS_M.police);
});

test('report cells cover the radius and nothing far away', () => {
  const cells = cellsForReport(report());
  assert.deepEqual(cells, [...cells].sort());
  assert.ok(cells.includes(encode(PORT_LOUIS.lat, PORT_LOUIS.lng, 6)));
  // Points on the circle all fall in a returned cell.
  for (let deg = 0; deg < 360; deg += 15) {
    const r = 1490 / 111_320;
    const p = { lat: PORT_LOUIS.lat + r * Math.cos((deg * Math.PI) / 180), lng: PORT_LOUIS.lng + (r * Math.sin((deg * Math.PI) / 180)) / Math.cos((PORT_LOUIS.lat * Math.PI) / 180) };
    assert.ok(cells.includes(encode(p.lat, p.lng, 6)), `bearing ${deg}`);
  }
  // No cell is entirely beyond the radius plus one cell diagonal.
  for (const c of cells) assert.ok(haversineM(center(c), PORT_LOUIS) < 1500 + 1300, c);
  assert.ok(cells.length > 10 && cells.length <= 30, `${cells.length} cells`);
});

test('a police report targets fewer cells than a flood', () => {
  const police = cellsForReport(report({ type: 'police', ...CUREPIPE }));
  const flood = cellsForReport(report({ type: 'flood', ...CUREPIPE }));
  assert.ok(police.length < flood.length);
  for (const c of police) assert.ok(flood.includes(c));
});

test('warning cells span the whole island and only it', () => {
  const mu = cellsForWarning(warning());
  for (const p of [PORT_LOUIS, CUREPIPE, MAHEBOURG]) assert.ok(mu.includes(encode(p.lat, p.lng, 6)));
  assert.ok(!mu.includes(encode(PORT_MATHURIN.lat, PORT_MATHURIN.lng, 6)));
  assert.ok(mu.length > 4000 && mu.length < 6000, `${mu.length}`);
  const rod = cellsForWarning(warning({ area: 'rodrigues' }));
  assert.ok(rod.includes(encode(PORT_MATHURIN.lat, PORT_MATHURIN.lng, 6)));
  // Corners of the box are covered.
  const b = AREAS.mauritius;
  for (const [lat, lng] of [[b.south, b.west], [b.north, b.east], [b.south, b.east], [b.north, b.west]]) {
    assert.ok(mu.includes(encode(lat, lng, 6)));
  }
  assert.throws(() => cellsForWarning({ area: 'reunion' }));
});

test('topic names', () => {
  const c = encode(PORT_LOUIS.lat, PORT_LOUIS.lng, 6);
  assert.equal(cellTopic(c), `cell_${c}`);
  assert.equal(cellTopic(c, 'fr'), `cell_${c}_fr`);
  assert.equal(areaTopic('mauritius', 'en'), 'area_mauritius_en');
  assert.equal(areaTopic('rodrigues'), 'area_rodrigues');
  assert.throws(() => cellTopic(c, 'de'));
  assert.throws(() => cellTopic('abc'));
  assert.throws(() => areaTopic('agalega'));
  assert.deepEqual(deviceTopics({ cells: [c], area: 'mauritius', lang: 'fr' }), [`cell_${c}_fr`, 'area_mauritius_fr']);
});

test('fcm messages: conditions of at most 5 topics, one set per language', () => {
  const r = report();
  const cells = cellsForReport(r);
  const msgs = fcmMessages(reportAlert(r), { cells }, { now: NOW });
  const perLang = Math.ceil(cells.length / FCM_CONDITION_MAX_TOPICS);
  assert.equal(msgs.length, perLang * 2);
  const seen = { en: new Set(), fr: new Set() };
  for (const { message: m } of msgs) {
    const topics = m.condition ? [...m.condition.matchAll(/'([^']+)' in topics/g)].map((x) => x[1]) : [m.topic];
    assert.ok(topics.length >= 1 && topics.length <= 5);
    const langs = new Set(topics.map((t) => t.slice(-2)));
    assert.equal(langs.size, 1, 'one language per message');
    const lang = [...langs][0];
    topics.forEach((t) => seen[lang].add(t.slice(5, 11)));
    assert.equal(m.notification.title, lang === 'en' ? 'Major accident' : 'Accident grave');
    assert.match(m.notification.body, lang === 'en' ? /^Reported nearby, 08:01$/ : /^Signalement à proximité, 08h01$/);
    assert.deepEqual(m.data, { kind: 'report', id: 'r_test1' });
    assert.equal(m.android.ttl, `${(Date.parse(r.expiresAt) - NOW) / 1000}s`);
  }
  assert.deepEqual([...seen.en].sort(), cells);
  assert.deepEqual([...seen.fr].sort(), cells);
});

test('fcm messages for a warning use the area topic', () => {
  const msgs = fcmMessages(warningAlert(warning()), { area: 'mauritius' }, { now: NOW });
  assert.deepEqual(msgs.map((m) => m.message.topic), ['area_mauritius_en', 'area_mauritius_fr']);
  assert.equal(msgs[1].message.notification.title, 'Avis de cyclone de classe II en vigueur');
  assert.equal(msgs[0].message.android.priority, 'high');
});

test('no messages for an expired alert', () => {
  const r = report({ expiresAt: '2026-12-30T08:00:00+04:00' });
  assert.deepEqual(fcmMessages(reportAlert(r), { cells: cellsForReport(r) }, { now: NOW }), []);
});

test('device cells validation', () => {
  const home = encode(CUREPIPE.lat, CUREPIPE.lng, 6);
  const work = encode(PORT_LOUIS.lat, PORT_LOUIS.lng, 6);
  assert.deepEqual(deviceCells([work, home, home.toUpperCase()]), { ok: true, cells: [home, work].sort(), area: 'mauritius' });
  assert.deepEqual(deviceCells([]), { ok: true, cells: [], area: null });
  assert.equal(deviceCells([encode(PORT_MATHURIN.lat, PORT_MATHURIN.lng, 6)]).area, 'rodrigues');
  assert.equal(deviceCells('mk2e8f').error, 'cells_not_array');
  assert.equal(deviceCells([home.slice(0, 5)]).error, 'invalid_cell');
  assert.equal(deviceCells(['mk2e8a']).error, 'invalid_cell'); // 'a' is not a geohash character
  assert.equal(deviceCells([42]).error, 'invalid_cell');
  // Kuala Lumpur is outside both service areas.
  assert.deepEqual(deviceCells([encode(3.139, 101.6869, 6)]), { ok: false, error: 'cell_outside_service_area', cell: encode(3.139, 101.6869, 6) });
  const many = cellsForReport(report({ type: 'flood' }));
  const tooMany = [...many, ...cellsForReport(report({ type: 'flood', ...CUREPIPE }))];
  assert.ok(tooMany.length > 30);
  assert.equal(deviceCells(tooMany).error, 'too_many_cells');
  // A coastal cell partly outside the box is still accepted.
  const edge = encode(AREAS.mauritius.north + 0.001, 57.5, 6);
  assert.ok(bounds(edge).south <= AREAS.mauritius.north);
  assert.equal(deviceCells([edge]).ok, true);
});
