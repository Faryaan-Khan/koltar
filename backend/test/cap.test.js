import test from 'node:test';
import assert from 'node:assert/strict';
import { reportToCap, warningToCap, capFeed, xmlEscape, reportSeverity, areaPolygon, CAP_NS, WARNING_LEVELS } from '../src/alerts/cap.js';
import { CYCLONE_LEVELS, RAIN_LEVELS } from '../src/warnings/levels.js';

const NOW = '2026-12-30T08:15:00+04:00';
const OPTS = {
  sender: 'cap.example.mu',
  senderName: { en: 'Road alerts Mauritius', fr: 'Alertes routières Maurice' },
  web: 'https://example.mu/map',
  now: NOW,
};

const report = (over = {}) => ({
  id: 'r_7Gk2',
  type: 'accident',
  subtype: 'major',
  lat: -20.3163,
  lng: 57.5259,
  heading: 182,
  createdAt: '2026-12-30T08:01:12+04:00',
  expiresAt: '2026-12-30T09:31:12+04:00',
  confidence: 0.82,
  confirmations: 4,
  text: { en: 'Major accident', fr: 'Accident grave' },
  status: 'published',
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
  advice: { en: 'Secure loose objects & stock up.', fr: "Attachez les objets et faites des provisions d'eau." },
  sourceUrl: 'https://metservice.intnet.mu/?a=b&c=d',
  active: true,
  ...over,
});

/**
 * Minimal well-formedness check: one root, balanced and properly nested
 * tags, quoted attributes, no stray '<' or unescaped '&' in text.
 */
function assertWellFormed(xml) {
  const body = xml.replace(/^<\?xml [^?]*\?>\s*/, '');
  assert.ok(!body.includes('<?'), 'single XML declaration at the start');
  const stack = [];
  let roots = 0;
  let pos = 0;
  const tagRe = /<(\/?)([A-Za-z_][\w.:-]*)((?:\s+[\w.:-]+="[^"<]*")*)\s*(\/?)>/g;
  let m;
  while ((m = tagRe.exec(body))) {
    const text = body.slice(pos, m.index);
    assert.ok(!text.includes('<'), `stray '<' before ${m[0]}`);
    assert.ok(!/&(?!(amp|lt|gt|quot|apos);)/.test(text), `unescaped '&' in "${text}"`);
    if (stack.length === 0) {
      assert.equal(text.trim(), '', 'text outside the root');
    }
    const [, closing, name, , selfClosing] = m;
    if (closing) {
      assert.equal(stack.pop(), name, `mismatched </${name}>`);
    } else if (!selfClosing) {
      if (stack.length === 0) roots++;
      stack.push(name);
    } else if (stack.length === 0) {
      roots++;
    }
    pos = tagRe.lastIndex;
  }
  assert.equal(body.slice(pos).trim(), '', 'trailing content');
  assert.equal(stack.length, 0, `unclosed: ${stack.join(', ')}`);
  assert.equal(roots, 1, 'exactly one root element');
}

const all = (xml, tag) => [...xml.matchAll(new RegExp(`<${tag}>([^<]*)</${tag}>`, 'g'))].map((x) => x[1]);
const one = (xml, tag) => all(xml, tag)[0];

test('the checker itself rejects broken XML', () => {
  assert.throws(() => assertWellFormed('<a><b></a></b>'));
  assert.throws(() => assertWellFormed('<a>x & y</a>'));
  assert.throws(() => assertWellFormed('<a></a><b></b>'));
  assert.throws(() => assertWellFormed('<a><b></a>'));
  assertWellFormed('<a x="1"><b/>t &amp; u</a>');
});

test('road report: header, both languages, area', () => {
  const xml = reportToCap(report(), OPTS);
  assertWellFormed(xml);
  assert.ok(xml.includes(`<alert xmlns="${CAP_NS}">`));
  assert.equal(one(xml, 'identifier'), 'cap.example.mu:r_7Gk2');
  assert.equal(one(xml, 'sent'), '2026-12-30T08:01:12+04:00');
  assert.equal(one(xml, 'status'), 'Test');
  assert.equal(one(xml, 'msgType'), 'Alert');
  assert.deepEqual(all(xml, 'language'), ['en-MU', 'fr-MU']);
  assert.deepEqual(all(xml, 'category'), ['Transport', 'Transport']);
  assert.deepEqual(all(xml, 'event'), ['Road accident', 'Accident de la route']);
  assert.deepEqual(all(xml, 'headline'), ['Major accident', 'Accident grave']);
  assert.deepEqual(all(xml, 'urgency'), ['Immediate', 'Immediate']);
  assert.deepEqual(all(xml, 'severity'), ['Moderate', 'Moderate']);
  assert.deepEqual(all(xml, 'certainty'), ['Observed', 'Observed']);
  assert.deepEqual(all(xml, 'senderName'), ['Road alerts Mauritius', 'Alertes routières Maurice']);
  assert.deepEqual(all(xml, 'expires'), ['2026-12-30T09:31:12+04:00', '2026-12-30T09:31:12+04:00']);
  assert.deepEqual(all(xml, 'circle'), ['-20.3163,57.5259 1.5', '-20.3163,57.5259 1.5']);
  assert.deepEqual(all(xml, 'areaDesc'), [
    'Within 1.5 km of the reported location, Mauritius',
    'Dans un rayon de 1,5 km autour du lieu signalé, Maurice',
  ]);
  assert.match(all(xml, 'description')[0], /^Major accident\. Reported by drivers at 08:01, confirmed 4 times\.$/);
  assert.match(all(xml, 'description')[1], /^Accident grave\. Signalement fait par des conducteurs à 08h01, confirmé 4 fois\.$/);
  assert.equal(all(xml, 'value').filter((v) => /^[0-9b-z]{7}$/.test(v)).length, 2);
  for (const t of all(xml, '(?:sent|effective|expires)')) assert.match(t, /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\+04:00$/);
  assert.ok(!xml.includes('<references>'));
});

test('certainty and severity follow the tables', () => {
  assert.deepEqual(all(reportToCap(report({ confidence: 0.4 }), OPTS), 'certainty'), ['Likely', 'Likely']);
  const jam = reportToCap(report({ type: 'jam', subtype: 'standstill', text: { en: 'Standstill', fr: 'À l’arrêt' } }), OPTS);
  assert.deepEqual(all(jam, 'severity'), ['Minor', 'Minor']);
  assert.deepEqual(all(jam, 'circle'), ['-20.3163,57.5259 0.8', '-20.3163,57.5259 0.8']);
  assert.equal(reportSeverity({ type: 'flood', subtype: 'impassable' }).severity, 'Severe');
  assert.equal(reportSeverity({ type: 'flood', subtype: 'passable' }).severity, 'Minor');
  assert.equal(reportSeverity({ type: 'closure', subtype: 'closed' }).severity, 'Moderate');
  assert.equal(reportSeverity({ type: 'accident', subtype: 'minor' }).severity, 'Minor');
});

test('speed cameras: event per subtype, Minor, police radius', () => {
  const fixed = reportToCap(report({ type: 'camera', subtype: 'fixed', text: undefined }), OPTS);
  assertWellFormed(fixed);
  assert.deepEqual(all(fixed, 'event'), ['Speed camera', 'Radar fixe']);
  assert.deepEqual(all(fixed, 'headline'), ['Speed camera', 'Radar fixe']);
  assert.deepEqual(all(fixed, 'severity'), ['Minor', 'Minor']);
  assert.deepEqual(all(fixed, 'responseType'), ['Monitor', 'Monitor']);
  assert.deepEqual(all(fixed, 'circle'), ['-20.3163,57.5259 0.5', '-20.3163,57.5259 0.5']);
  const mobile = reportToCap(report({ type: 'camera', subtype: 'mobile' }), OPTS);
  assert.deepEqual(all(mobile, 'event'), ['Mobile speed check', 'Contrôle de vitesse mobile']);
  assert.deepEqual(reportSeverity({ type: 'camera', subtype: 'mobile' }), { severity: 'Minor', responseType: 'Monitor' });
});

test('removed or expired report becomes a Cancel that references the original', () => {
  for (const over of [{ status: 'removed', updatedAt: '2026-12-30T08:10:00+04:00' }, { expiresAt: '2026-12-30T08:10:00+04:00' }]) {
    const xml = reportToCap(report(over), { ...OPTS, status: 'Actual' });
    assertWellFormed(xml);
    assert.equal(one(xml, 'msgType'), 'Cancel');
    assert.equal(one(xml, 'status'), 'Actual');
    assert.equal(one(xml, 'identifier'), 'cap.example.mu:r_7Gk2:cancel');
    assert.equal(one(xml, 'sent'), '2026-12-30T08:10:00+04:00');
    assert.equal(one(xml, 'references'), 'cap.example.mu,cap.example.mu:r_7Gk2,2026-12-30T08:01:12+04:00');
    assert.deepEqual(all(xml, 'responseType'), ['AllClear', 'AllClear']);
    assert.deepEqual(all(xml, 'headline'), ['Cleared: Major accident', 'Fin du signalement : Accident grave']);
  }
});

test('report text is escaped', () => {
  const xml = reportToCap(report({ id: 'r 1,<x>', text: { en: 'Oil & <glass> on "road"', fr: "Huile & verre sur l'autoroute\u0007" } }), {
    ...OPTS,
    senderName: { en: 'A & B', fr: 'A & B' },
  });
  assertWellFormed(xml);
  assert.ok(xml.includes('Oil &amp; &lt;glass&gt; on &quot;road&quot;'));
  assert.ok(xml.includes('Huile &amp; verre sur l&apos;autoroute'));
  assert.ok(!xml.includes('\u0007'));
  assert.equal(one(xml, 'identifier'), 'cap.example.mu:r_1__x_');
});

test('options are checked', () => {
  assert.throws(() => reportToCap(report(), { ...OPTS, sender: '' }));
  assert.throws(() => reportToCap(report(), { ...OPTS, status: 'Exercise' }));
});

test('cyclone warning: Met, island polygon, both languages', () => {
  const xml = warningToCap(warning(), OPTS);
  assertWellFormed(xml);
  assert.equal(one(xml, 'msgType'), 'Alert');
  assert.equal(one(xml, 'sent'), '2027-02-10T10:00:00+04:00');
  assert.deepEqual(all(xml, 'language'), ['en-MU', 'fr-MU']);
  assert.deepEqual(all(xml, 'category'), ['Met', 'Met']);
  assert.deepEqual(all(xml, 'event'), ['Cyclone warning', 'Avis de cyclone']);
  assert.deepEqual(all(xml, 'severity'), ['Severe', 'Severe']);
  assert.deepEqual(all(xml, 'urgency'), ['Expected', 'Expected']);
  assert.deepEqual(all(xml, 'areaDesc'), ['Mauritius', 'Maurice']);
  assert.match(all(xml, 'description')[0], /\. Bulletin issued by the Mauritius Meteorological Services at 10:00\.$/);
  assert.match(all(xml, 'description')[1], /\. Bulletin émis par les Services météorologiques de Maurice à 10h00\.$/);
  assert.deepEqual(all(xml, 'instruction'), ['Secure loose objects &amp; stock up.', 'Attachez les objets et faites des provisions d&apos;eau.']);
  assert.deepEqual(all(xml, 'web'), ['https://metservice.intnet.mu/?a=b&amp;c=d', 'https://metservice.intnet.mu/?a=b&amp;c=d']);
  assert.ok(!xml.includes('<expires>'));
  const ring = one(xml, 'polygon').split(' ');
  assert.equal(ring.length, 5);
  assert.equal(ring[0], ring[4]);
  assert.equal(ring[0], '-20.53,57.29');
});

test('rain warnings and Rodrigues', () => {
  const heavy = warningToCap(warning({ id: 'w_rain_1', kind: 'rain', level: 'heavy', headline: { en: 'Heavy rain warning', fr: 'Avis de fortes pluies' } }), OPTS);
  assert.deepEqual(all(heavy, 'event'), ['Heavy rain warning', 'Avis de fortes pluies']);
  const torrential = warningToCap(warning({ id: 'w_rain_2', kind: 'rain', level: 'torrential', area: 'rodrigues' }), OPTS);
  assertWellFormed(torrential);
  assert.deepEqual(all(torrential, 'event'), ['Torrential rain warning', 'Avis de pluies torrentielles']);
  assert.deepEqual(all(torrential, 'areaDesc'), ['Rodrigues', 'Rodrigues']);
  assert.equal(one(torrential, 'polygon'), areaPolygon('rodrigues'));
  assert.deepEqual(all(torrential, 'severity'), ['Extreme', 'Extreme']);
  assert.deepEqual(all(heavy, 'severity'), ['Severe', 'Severe']);
  assert.throws(() => warningToCap(warning({ level: 'class_9' }), OPTS));
  assert.throws(() => warningToCap(warning({ area: 'agalega' }), OPTS));
});

test('CAP and API severities agree for every warning level', () => {
  const levels = { ...CYCLONE_LEVELS, ...RAIN_LEVELS };
  assert.deepEqual(Object.keys(WARNING_LEVELS).sort(), Object.keys(levels).sort());
  for (const [key, level] of Object.entries(levels)) {
    assert.equal(WARNING_LEVELS[key].severity, level.severity, key);
    const kind = key in CYCLONE_LEVELS ? 'cyclone' : 'rain';
    const xml = warningToCap(warning({ id: `w_${key}`, kind, level: key }), OPTS);
    assert.deepEqual(all(xml, 'severity'), [level.severity, level.severity], key);
  }
});

test('inactive warning becomes a Cancel', () => {
  const xml = warningToCap(warning({ active: false, endedAt: '2027-02-12T06:00:00+04:00' }), OPTS);
  assertWellFormed(xml);
  assert.equal(one(xml, 'msgType'), 'Cancel');
  assert.equal(one(xml, 'sent'), '2027-02-12T06:00:00+04:00');
  assert.equal(one(xml, 'references'), 'cap.example.mu,cap.example.mu:w_cyclone_2027_02_class2,2027-02-10T10:00:00+04:00');
  assert.equal(all(xml, 'instruction').length, 0);
  assert.deepEqual(all(xml, 'headline'), [
    'No longer in force: Cyclone warning Class II',
    'N’est plus en vigueur : avis de cyclone de classe II',
  ]);
  const lifted = { en: 'Cyclone warnings lifted', fr: 'Fin des avis de cyclone' };
  const ended = warningToCap(warning({ level: 'termination', headline: lifted, active: false, endedAt: '2027-02-12T12:00:00+04:00' }), OPTS);
  assert.deepEqual(all(ended, 'headline'), [lifted.en, lifted.fr]);
});

test('atom feed lists each CAP document', () => {
  const xml = capFeed([report(), warning()], {
    selfUrl: 'https://api.example.mu/v1/cap.xml',
    baseUrl: 'https://api.example.mu/',
  });
  assertWellFormed(xml);
  assert.ok(xml.includes('<feed xmlns="http://www.w3.org/2005/Atom">'));
  assert.deepEqual(all(xml, 'id'), [
    'https://api.example.mu/v1/cap.xml',
    'https://api.example.mu/v1/cap/r_7Gk2.xml',
    'https://api.example.mu/v1/cap/w_cyclone_2027_02_class2.xml',
  ]);
  assert.ok(xml.includes('<link rel="alternate" type="application/cap+xml" href="https://api.example.mu/v1/cap/r_7Gk2.xml"/>'));
  assert.ok(xml.includes('<title>Major accident / Accident grave</title>'));
  assert.ok(xml.includes('<category term="warning"/>'));
  // Feed is as new as its newest entry.
  assert.equal(all(xml, 'updated')[0], '2027-02-10T10:00:00+04:00');
  assert.ok(xml.includes('<title>Koltar: road incidents and official warnings, Mauritius / Koltar : incidents routiers et avis officiels, Maurice</title>'));
});

test('empty atom feed is well-formed', () => {
  const xml = capFeed([], { selfUrl: 'https://api.example.mu/v1/cap.xml', baseUrl: 'https://api.example.mu', title: { en: 'Test', fr: 'Essai' }, updated: NOW });
  assertWellFormed(xml);
  assert.equal(one(xml, 'updated'), NOW);
  assert.throws(() => capFeed([], {}));
});

test('xmlEscape', () => {
  assert.equal(xmlEscape(`<a href="x">Tom & Jerry's</a>`), '&lt;a href=&quot;x&quot;&gt;Tom &amp; Jerry&apos;s&lt;/a&gt;');
  assert.equal(xmlEscape(null), '');
});
