// Every user-facing { en, fr } text the backend produces, checked for the
// same things a reviewer looks for: both languages present, actually
// translated, no English left in the French, French typography, and the same
// numbers on both sides.
import test from 'node:test';
import assert from 'node:assert/strict';
import { REPORT_TYPES, reportText } from '../src/reports/types.js';
import { CYCLONE_LEVELS, RAIN_LEVELS } from '../src/warnings/levels.js';
import { NOTICE } from '../src/alerts/targeting.js';
import { REPORT_EVENTS, WARNING_EVENTS, AREA_NAMES, REPORT_TEXT, WARNING_TEXT, DEFAULT_FEED_TITLE } from '../src/alerts/cap.js';
import { DEFAULT_SENDER_NAME } from '../src/api/config.js';

// Texts that are the same word in both languages (Koltar is the app's name).
const SAME_IN_BOTH = new Set(['Police', 'Accident', 'Rodrigues', 'Koltar']);

const ENGLISH_WORDS = ['the', 'and', 'road', 'traffic', 'warning', 'class', 'in force', 'near', 'you', 'until', 'reported', 'cleared', 'flood', 'jam', 'closed', 'lights'];
const englishRe = new RegExp(`(?<!\\p{L})(?:${ENGLISH_WORDS.join('|')})(?!\\p{L})`, 'iu');

const NOW = Date.parse('2026-12-30T08:01:12+04:00');
const HM = '08:01';

/** Every bilingual text, as [where, { en, fr }]. */
function collect() {
  const out = [];
  const add = (where, pair) => out.push([where, pair]);

  for (const [type, def] of Object.entries(REPORT_TYPES)) {
    add(`REPORT_TYPES.${type}.label`, def.label);
    for (const [sub, label] of Object.entries(def.subLabels)) add(`REPORT_TYPES.${type}.subLabels.${sub}`, label);
    for (const [side, label] of Object.entries(def.sideLabels ?? {})) add(`REPORT_TYPES.${type}.sideLabels.${side}`, label);
  }
  for (const [key, level] of Object.entries({ ...CYCLONE_LEVELS, ...RAIN_LEVELS })) {
    for (const field of ['name', 'headline', 'advice']) add(`levels.${key}.${field}`, level[field]);
  }
  for (const [key, pair] of Object.entries(REPORT_EVENTS)) add(`REPORT_EVENTS.${key}`, pair);
  for (const [key, pair] of Object.entries(WARNING_EVENTS)) add(`WARNING_EVENTS.${key}`, pair);
  for (const [key, pair] of Object.entries(AREA_NAMES)) add(`AREA_NAMES.${key}`, pair);
  add('DEFAULT_FEED_TITLE', DEFAULT_FEED_TITLE);
  add('DEFAULT_SENDER_NAME', DEFAULT_SENDER_NAME);
  add('NOTICE', { en: NOTICE.en(HM), fr: NOTICE.fr(HM) });

  // Generated report text: every type and subtype, and closures ending
  // within a day and later.
  const reports = [];
  for (const [type, def] of Object.entries(REPORT_TYPES)) {
    for (const subtype of [...def.subtypes, null]) reports.push({ type, subtype, createdAt: NOW });
  }
  reports.push({ type: 'closure', subtype: 'closed', createdAt: NOW, until: Date.parse('2026-12-30T18:00:00+04:00') });
  reports.push({ type: 'closure', subtype: 'closed', createdAt: NOW, until: Date.parse('2027-01-02T07:30:00+04:00') });
  for (const subtype of ['closed', null]) reports.push({ type: 'closure', subtype, side: 'both', createdAt: NOW });
  reports.push({ type: 'closure', subtype: 'closed', side: 'both', createdAt: NOW, until: Date.parse('2026-12-30T18:00:00+04:00') });
  reports.push({ type: 'closure', subtype: 'closed', side: 'both', createdAt: NOW, until: Date.parse('2027-01-02T07:30:00+04:00') });
  reports.push({ type: 'unknown', subtype: 'x', createdAt: NOW });
  for (const r of reports) {
    const where = `${r.type}/${r.subtype}${r.side ? ` ${r.side}` : ''}${r.until ? ' until' : ''}`;
    const text = reportText(r);
    add(`reportText ${where}`, text);
    for (const [n, confirmations] of [0, 1, 4].entries()) {
      const withText = { ...r, text, confirmations };
      add(`REPORT_TEXT.description ${where} #${n}`, { en: REPORT_TEXT.en.description(withText), fr: REPORT_TEXT.fr.description(withText) });
    }
    const bare = { ...r, confirmations: 2 };
    add(`REPORT_TEXT.description ${where} no text`, { en: REPORT_TEXT.en.description(bare), fr: REPORT_TEXT.fr.description(bare) });
    for (const area of Object.values(AREA_NAMES)) {
      add(`REPORT_TEXT.areaDesc ${where}`, { en: REPORT_TEXT.en.areaDesc(r, area), fr: REPORT_TEXT.fr.areaDesc(r, area) });
    }
    add(`REPORT_TEXT.cleared ${where}`, { en: REPORT_TEXT.en.cleared(text.en), fr: REPORT_TEXT.fr.cleared(text.fr) });
  }

  for (const [key, level] of Object.entries({ ...CYCLONE_LEVELS, ...RAIN_LEVELS })) {
    add(`WARNING_TEXT.ended ${key}`, { en: WARNING_TEXT.en.ended(level.name.en), fr: WARNING_TEXT.fr.ended(level.name.fr) });
  }
  add('WARNING_TEXT.issued', { en: WARNING_TEXT.en.issued('08:00'), fr: WARNING_TEXT.fr.issued('08:00') });
  return out;
}

const PAIRS = collect();

const sentences = (s) => s.split(/[.!?](?:\s+|$)/).filter((x) => x.trim()).length;
const digits = (s) => (s.match(/\d+/g) ?? []).sort();

test('the walk finds every table', () => {
  assert.ok(PAIRS.length > 150, `only ${PAIRS.length} texts`);
});

test('both languages are present and non-empty', () => {
  for (const [where, pair] of PAIRS) {
    assert.deepEqual(Object.keys(pair).sort(), ['en', 'fr'], where);
    for (const lang of ['en', 'fr']) {
      assert.equal(typeof pair[lang], 'string', `${where} ${lang}`);
      assert.ok(pair[lang].trim().length > 0, `${where} ${lang} empty`);
    }
  }
});

test('French is translated, not copied', () => {
  for (const [where, { en, fr }] of PAIRS) {
    if (SAME_IN_BOTH.has(en) && en === fr) continue;
    assert.notEqual(en, fr, where);
  }
});

test('no English words left in French', () => {
  for (const [where, { fr }] of PAIRS) {
    assert.doesNotMatch(fr, englishRe, `${where}: "${fr}"`);
  }
});

test('typography: apostrophes, times, spaces', () => {
  for (const [where, { en, fr }] of PAIRS) {
    assert.ok(!fr.includes("'"), `${where}: straight apostrophe in "${fr}"`);
    assert.doesNotMatch(fr, /\d{1,2}:\d{2}/, `${where}: French time with a colon in "${fr}"`);
    for (const m of fr.match(/\d+h\d+/g) ?? []) assert.match(m, /^\d{2}h\d{2}$/, `${where}: "${m}"`);
    for (const [lang, s] of [['en', en], ['fr', fr]]) {
      assert.ok(!/[\u00A0\u202F]/.test(s), `${where} ${lang}: non-breaking space`);
      assert.ok(!s.includes('  '), `${where} ${lang}: double space`);
      assert.equal(s, s.trim(), `${where} ${lang}: leading or trailing space`);
      assert.ok(!/undefined|null|NaN|\[object|\$\{/.test(s), `${where} ${lang}: unfilled value in "${s}"`);
    }
  }
});

test('same shape and numbers in both languages', () => {
  for (const [where, { en, fr }] of PAIRS) {
    assert.equal(en.endsWith('.'), fr.endsWith('.'), `${where}: full stop`);
    assert.equal(sentences(en), sentences(fr), `${where}: sentence count\n  ${en}\n  ${fr}`);
    assert.deepEqual(digits(en), digits(fr), `${where}: numbers\n  ${en}\n  ${fr}`);
  }
});

test('"jusqu’au" only before a date, "jusqu’à" only before a time', () => {
  const frs = PAIRS.map(([, p]) => p.fr);
  assert.ok(frs.some((s) => s.includes('jusqu’au 02/01')));
  assert.ok(frs.some((s) => s.includes('jusqu’à 18h00')));
  for (const s of frs) {
    assert.doesNotMatch(s, /jusqu’au (?!\d{2}\/\d{2})/, s);
    assert.doesNotMatch(s, /jusqu’à \d{2}\/\d{2}/, s);
  }
});
