import { test } from 'node:test';
import assert from 'node:assert/strict';
import { REPORT_TYPES, MAX_LIFE_FACTOR, validateReportInput, reportText, affectsRouting } from '../src/reports/types.js';
import { NOW, body, iso } from './helpers.js';

const H = 3600_000;

test('every type has bilingual labels for each subtype', () => {
  for (const [type, def] of Object.entries(REPORT_TYPES)) {
    assert.ok(def.lifeMs > 0, type);
    for (const lang of ['en', 'fr']) assert.ok(def.label[lang], `${type}.${lang}`);
    for (const s of def.subtypes) {
      assert.ok(def.subLabels[s]?.en && def.subLabels[s]?.fr, `${type}.${s}`);
    }
  }
  assert.equal(MAX_LIFE_FACTOR, 3);
  assert.equal(REPORT_TYPES.jam.lifeMs, 0.5 * H);
  assert.equal(REPORT_TYPES.closure.lifeMs, 6 * H);
  assert.equal(REPORT_TYPES.traffic_light.directional, false);
  assert.equal(REPORT_TYPES.flood.directional, false);
  assert.equal(REPORT_TYPES.accident.directional, true);
  assert.ok(Object.isFrozen(REPORT_TYPES) && Object.isFrozen(REPORT_TYPES.jam.subtypes));
});

test('valid input is normalised', () => {
  const r = validateReportInput(body(), NOW);
  assert.equal(r.ok, true);
  assert.equal(r.value.type, 'jam');
  assert.equal(r.value.heading, 180);
  assert.equal(typeof r.value.fix.at, 'number');
  assert.equal(r.value.until, null);
  assert.equal(r.value.fix.speedKph, 12);
});

test('a missing subtype is stored as null for every type; heading 360 becomes 0; null heading allowed', () => {
  const r = validateReportInput(body({ type: 'police', subtype: undefined, heading: 360 }), NOW);
  assert.equal(r.ok, true);
  assert.equal(r.value.subtype, null);
  assert.equal(validateReportInput(body({ subtype: null }), NOW).value.subtype, null);
  assert.equal(r.value.heading, 0);
  assert.equal(validateReportInput(body({ heading: null }), NOW).value.heading, null);
  assert.equal(validateReportInput(body({ heading: undefined }), NOW).value.heading, null);
});

test('validation error codes', () => {
  const cases = [
    [null, 'invalid_type'],
    [body({ type: 'speed_camera' }), 'invalid_type'],
    [body({ type: 'toString' }), 'invalid_type'],
    [body({ subtype: 'light' }), 'invalid_subtype'],
    [body({ subtype: 'visible' }), 'invalid_subtype'],
    [body({ subtype: 3 }), 'invalid_subtype'],
    [body({ subtype: '' }), 'invalid_subtype'],
    [body({ lat: '-20.1' }), 'invalid_location'],
    [body({ lat: 95 }), 'invalid_location'],
    [body({ lng: NaN }), 'invalid_location'],
    [body({ heading: -1 }), 'invalid_heading'],
    [body({ heading: 400 }), 'invalid_heading'],
    [body({ heading: '90' }), 'invalid_heading'],
    [body({ fix: null }), 'invalid_fix'],
    [body({ fix: { lat: -20.1, lng: 57.5, at: iso(NOW) } }), 'invalid_fix'],
    [body({ fix: { lat: -20.1, lng: 57.5, accuracyM: 5, at: 'yesterday' } }), 'invalid_fix'],
    [body({ fix: { lat: -20.1, lng: 57.5, accuracyM: 5, speedKph: -3, at: iso(NOW) } }), 'invalid_fix'],
    [body({ clientId: 'short' }), 'invalid_client_id'],
    [body({ clientId: 'has spaces in it' }), 'invalid_client_id'],
    [body({ clientId: 'x'.repeat(65) }), 'invalid_client_id'],
    [body({ until: iso(NOW + H) }), 'invalid_until'],
    [body({ type: 'closure', subtype: 'closed', until: iso(NOW - H) }), 'invalid_until'],
    [body({ type: 'closure', subtype: 'closed', until: iso(NOW + 8 * 24 * H) }), 'invalid_until'],
    [body({ type: 'closure', subtype: 'closed', until: 'soon' }), 'invalid_until'],
  ];
  for (const [b, code] of cases) {
    const r = validateReportInput(b, NOW);
    assert.equal(r.ok, false, JSON.stringify(b));
    assert.equal(r.error, code, JSON.stringify(b));
  }
});

test('closure accepts until within 7 days', () => {
  const r = validateReportInput(body({ type: 'closure', subtype: 'closed', until: iso(NOW + 5 * H) }), NOW);
  assert.equal(r.ok, true);
  assert.equal(r.value.until, NOW + 5 * H);
});

test('affectsRouting: closures and impassable floods only', () => {
  assert.equal(affectsRouting({ type: 'closure', subtype: 'closed' }), true);
  assert.equal(affectsRouting({ type: 'flood', subtype: 'impassable' }), true);
  assert.equal(affectsRouting({ type: 'flood', subtype: 'passable' }), false);
  assert.equal(affectsRouting({ type: 'accident', subtype: 'major' }), false);
  assert.equal(affectsRouting({ type: 'nope' }), false);
});

test('reportText in English and French', () => {
  assert.deepEqual(reportText({ type: 'jam', subtype: 'heavy' }), { en: 'Heavy traffic jam', fr: 'Embouteillage important' });
  assert.deepEqual(reportText({ type: 'accident', subtype: 'major' }), { en: 'Major accident', fr: 'Accident grave' });
  const until = Date.parse('2026-12-30T18:00:00+04:00');
  assert.deepEqual(reportText({ type: 'closure', subtype: 'closed', createdAt: NOW, until }), {
    en: 'Road closed until 18:00',
    fr: 'Route fermée jusqu’à 18h00',
  });
  const later = Date.parse('2027-01-02T07:30:00+04:00');
  assert.deepEqual(reportText({ type: 'closure', subtype: 'closed', createdAt: NOW, until: later }), {
    en: 'Road closed until 07:30 on 02/01',
    fr: 'Route fermée jusqu’au 02/01 à 07h30',
  });
});

test('hazard accepts fog, slippery road and blocked lane', async () => {
  const { validateReportInput, reportText } = await import('../src/reports/types.js');
  const { body, NOW } = await import('./helpers.js');
  for (const subtype of ['fog', 'slippery', 'blocked_lane']) {
    const r = validateReportInput(body({ type: 'hazard', subtype }), NOW);
    assert.equal(r.ok, true, subtype);
    const text = reportText({ type: 'hazard', subtype });
    assert.ok(text.en && text.fr && text.en !== text.fr, subtype);
  }
});
