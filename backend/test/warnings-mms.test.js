import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  parseMmsWarnings,
  parseCapAlert,
  parseCapFeed,
  resolveCapAlerts,
  fetchMmsWarnings,
  diffWarnings,
  classifyText,
  systemName,
  warningId,
  MmsFormatError,
  MMS_SOURCES,
  USER_AGENT,
} from '../src/warnings/mms.js';

const fixture = (name) => readFileSync(new URL(`./fixtures/${name}`, import.meta.url), 'utf8');
const t = (iso) => Date.parse(iso);
const HOUR = 3600_000;

const REAL_RAIN = 'mms-cap-heavy-rain-rodrigues-2026-12-22.xml';
const REAL_RAIN_URL = 'https://cap-sources.s3.amazonaws.com/mu-mms-en/2026-12-22-09-09-13.xml';
const REAL_CLASS1 = 'mms-cap-cyclone-class1-rodrigues-2026-12-14.xml';
const REAL_SWELL = 'mms-cap-heavy-swell-rodrigues-2026-12-15.xml';
const REAL_FEED = 'mms-cap-rss-2026-12-22.xml';

describe('CAP documents (real MMS alerts)', () => {
  test('heavy rain warning for Rodrigues while in force', () => {
    const [w, ...rest] = parseMmsWarnings(fixture(REAL_RAIN), {
      sourceUrl: REAL_RAIN_URL,
      now: t('2026-12-22T14:00:00+04:00'),
    });
    assert.equal(rest.length, 0);
    assert.equal(w.kind, 'rain');
    assert.equal(w.level, 'heavy');
    assert.equal(w.area, 'rodrigues');
    assert.equal(w.issuedAt, t('2026-12-22T13:09:13+04:00'));
    assert.equal(w.expiresAt, t('2026-12-22T15:00:00+04:00'));
    assert.equal(w.sourceUrl, REAL_RAIN_URL);
    assert.equal(w.active, true);
    assert.equal(w.id, 'w_rain_rodrigues_20261222');
    assert.equal(w.headline.en, 'Heavy rain warning in force');
    assert.equal(w.headline.fr, 'Avis de fortes pluies en vigueur');
    assert.equal(w.drivingImpact, 'caution');
    assert.equal(w.system, undefined);
  });

  test('the same alert after its expiry time gives no warning', () => {
    assert.deepEqual(parseMmsWarnings(fixture(REAL_RAIN), { now: t('2026-12-22T15:00:01+04:00') }), []);
  });

  test('cyclone warning Class 1 for Rodrigues with the storm name', () => {
    const [w] = parseMmsWarnings(fixture(REAL_CLASS1), { now: t('2026-12-14T13:00:00+04:00') });
    assert.equal(w.kind, 'cyclone');
    assert.equal(w.level, 'class_1');
    assert.equal(w.area, 'rodrigues');
    assert.equal(w.system, 'BERTRAND');
    assert.equal(w.id, 'w_cyclone_rodrigues_bertrand');
    assert.equal(w.severity, 'Moderate');
  });

  test('a heavy swell warning is not a road warning', () => {
    assert.deepEqual(parseMmsWarnings(fixture(REAL_SWELL), { now: t('2026-12-15T13:00:00+04:00') }), []);
  });

  test('parseCapAlert reads the envelope', () => {
    const r = parseCapAlert(fixture(REAL_RAIN));
    assert.equal(r.identifier, 'urn:oid:2.49.0.1.480.0.2026.12.22.9.9.13');
    assert.equal(r.status, 'Actual');
    assert.equal(r.msgType, 'Alert');
    assert.deepEqual(r.references, []);
    assert.equal(r.entries.length, 1);
  });
});

describe('CAP feed index (real MMS RSS)', () => {
  test('lists the items', () => {
    const items = parseCapFeed(fixture(REAL_FEED));
    assert.equal(items.length, 3);
    assert.equal(items[0].title, 'Heavy Rain Warning for Rodrigues');
    assert.equal(items[0].link, REAL_RAIN_URL);
    assert.equal(items[0].pubDate, t('2026-12-22T09:09:13Z'));
  });

  test('the feed alone gives recent warnings and drops stale ones', () => {
    const feed = fixture(REAL_FEED);
    const during = parseMmsWarnings(feed, { now: t('2026-12-22T14:00:00+04:00') });
    assert.deepEqual(
      during.map((w) => [w.kind, w.level, w.area, w.expiresAt]),
      [['rain', 'heavy', 'rodrigues', null]],
    );
    assert.deepEqual(parseMmsWarnings(feed, { now: t('2026-12-29T09:00:00+04:00') }), []);
  });

  test('another RSS feed is not mistaken for the MMS feed', () => {
    const other = '<?xml version="1.0"?><rss version="2.0"><channel><title>Some news</title><item><title>Cyclone Warning Class 2 in force</title></item></channel></rss>';
    assert.throws(() => parseMmsWarnings(other), MmsFormatError);
  });
});

describe('message sequences (hand-made samples)', () => {
  const rec = (name) => parseCapAlert(fixture(name), { sourceUrl: `https://example.invalid/${name}` });

  test('Class II then a Class III update: one Class III warning, storm name kept', () => {
    const now = t('2027-02-09T18:00:00+04:00');
    const ws = resolveCapAlerts([rec('sample-cap-cyclone-class3-mauritius.xml'), rec('sample-cap-cyclone-class2-mauritius.xml')], { now });
    assert.equal(ws.length, 1);
    assert.equal(ws[0].level, 'class_3');
    assert.equal(ws[0].system, 'ALVIN');
    assert.equal(ws[0].drivingImpact, 'avoid');
  });

  test('termination replaces the class warning and fades after 6 hours', () => {
    const records = [
      rec('sample-cap-cyclone-class2-mauritius.xml'),
      rec('sample-cap-cyclone-class3-mauritius.xml'),
      rec('sample-cap-cyclone-termination-mauritius.xml'),
    ];
    const soon = resolveCapAlerts(records, { now: t('2027-02-11T10:00:00+04:00') });
    assert.deepEqual(soon.map((w) => w.level), ['termination']);
    assert.equal(soon[0].id, 'w_cyclone_mauritius_alvin');
    assert.deepEqual(resolveCapAlerts(records, { now: t('2027-02-11T15:00:01+04:00') }), []);
  });

  test('a Cancel removes the warning it references', () => {
    const now = t('2027-03-02T18:00:00+04:00');
    const torrential = rec('sample-cap-torrential-mauritius.xml');
    assert.equal(resolveCapAlerts([torrential], { now }).length, 1);
    assert.deepEqual(resolveCapAlerts([torrential, rec('sample-cap-cancel-torrential-mauritius.xml')], { now }), []);
    assert.deepEqual(parseMmsWarnings(fixture('sample-cap-cancel-torrential-mauritius.xml'), { now }), []);
  });

  test('test and exercise messages are ignored', () => {
    const xml = fixture('sample-cap-torrential-mauritius.xml').replace('<cap:status>Actual</cap:status>', '<cap:status>Exercise</cap:status>');
    assert.deepEqual(parseMmsWarnings(xml, { now: t('2027-03-02T15:00:00+04:00') }), []);
  });
});

describe('bulletin pages (hand-made samples)', () => {
  const url = MMS_SOURCES.pages[0];

  test('Class II page', () => {
    const ws = parseMmsWarnings(fixture('sample-html-cyclone-class2-mauritius.html'), { sourceUrl: url });
    assert.equal(ws.length, 1, JSON.stringify(ws));
    const [w] = ws;
    assert.equal(w.kind, 'cyclone');
    assert.equal(w.level, 'class_2');
    assert.equal(w.area, 'mauritius');
    assert.equal(w.system, 'ALVIN');
    assert.equal(w.issuedAt, t('2027-02-09T10:10:00+04:00'));
    assert.equal(w.expiresAt, null);
    assert.equal(w.sourceUrl, url);
  });

  test('page with no warning in force', () => {
    assert.deepEqual(parseMmsWarnings(fixture('sample-html-no-warning.html'), { sourceUrl: url }), []);
  });

  test('unrecognised page throws instead of saying "no warnings"', () => {
    assert.throws(
      () => parseMmsWarnings(fixture('sample-unrecognised.html'), { sourceUrl: url }),
      (err) => err instanceof MmsFormatError && err.code === 'MMS_UNRECOGNISED',
    );
    assert.throws(() => parseMmsWarnings('{"warnings":[]}', { contentType: 'application/json' }), MmsFormatError);
    assert.throws(() => parseMmsWarnings('   '), MmsFormatError);
  });
});

describe('text helpers', () => {
  test('classifyText', () => {
    assert.deepEqual(classifyText('Cyclone Warning Class 1 in force at Rodrigues'), { kind: 'cyclone', level: 'class_1' });
    assert.deepEqual(classifyText('A cyclone warning class IV is now in force'), { kind: 'cyclone', level: 'class_4' });
    assert.deepEqual(classifyText('Un avis de cyclone de classe III est en vigueur à Maurice'), { kind: 'cyclone', level: 'class_3' });
    assert.deepEqual(classifyText('Termination of all cyclone warnings in Mauritius'), { kind: 'cyclone', level: 'termination' });
    assert.deepEqual(classifyText('Avis de pluies torrentielles en vigueur'), { kind: 'rain', level: 'torrential' });
    assert.deepEqual(classifyText('The torrential rain warning has been lifted'), { kind: 'rain', ended: true });
    assert.equal(classifyText('There is no torrential rain warning in force.'), null);
    assert.deepEqual(classifyText('As of now torrential rain warning is in force'), { kind: 'rain', level: 'torrential' });
    assert.equal(classifyText('Torrential Rain Warning Bulletin', { requireInForce: true }), null);
    assert.equal(classifyText('Heavy swell warning for Rodrigues'), null);
  });

  test('systemName only takes the capitalised storm name', () => {
    assert.equal(systemName('Intense Tropical Cyclone BERTRAND is a potential threat'), 'BERTRAND');
    assert.equal(systemName('a tropical storm warning is possible'), null);
    assert.equal(systemName('Tempête tropicale modérée ALVIN'), null);
  });
});

describe('ids', () => {
  test('stable for the same warning and across a level change', () => {
    const a = parseMmsWarnings(fixture(REAL_RAIN), { now: t('2026-12-22T13:30:00+04:00') });
    const b = parseMmsWarnings(fixture(REAL_RAIN), { now: t('2026-12-22T14:30:00+04:00') });
    assert.equal(a[0].id, b[0].id);
    // The Class III update does not repeat the storm name; read together with
    // the Class II message it keeps the same id.
    const c2 = parseMmsWarnings(fixture('sample-cap-cyclone-class2-mauritius.xml'), { now: t('2027-02-09T12:00:00+04:00') });
    const c3 = resolveCapAlerts(
      ['sample-cap-cyclone-class2-mauritius.xml', 'sample-cap-cyclone-class3-mauritius.xml'].map((n) => parseCapAlert(fixture(n))),
      { now: t('2027-02-09T18:00:00+04:00') },
    );
    assert.equal(c3[0].level, 'class_3');
    assert.equal(c2[0].id, c3[0].id);
  });

  test('without a storm name the cyclone season is used', () => {
    assert.equal(warningId({ kind: 'cyclone', area: 'mauritius', startedAt: t('2027-02-01T10:00:00+04:00') }), 'w_cyclone_mauritius_season_2026_2027');
    assert.equal(warningId({ kind: 'cyclone', area: 'rodrigues', startedAt: t('2026-12-01T10:00:00+04:00') }), 'w_cyclone_rodrigues_season_2026_2027');
    assert.equal(warningId({ kind: 'rain', area: 'mauritius', startedAt: t('2027-03-01T23:30:00+04:00') }), 'w_rain_mauritius_20270301');
  });
});

describe('diffWarnings', () => {
  const w = (kind, level, area = 'mauritius', id = `w_${kind}_${area}`) => ({ id, kind, level, area, active: true });

  test('a new warning starts', () => {
    assert.deepEqual(diffWarnings([], [w('cyclone', 'class_2')]), { started: [w('cyclone', 'class_2')], changed: [], ended: [] });
  });

  test('Class II to Class III is a change', () => {
    const d = diffWarnings([w('cyclone', 'class_2')], [w('cyclone', 'class_3')]);
    assert.equal(d.started.length, 0);
    assert.equal(d.ended.length, 0);
    assert.equal(d.changed.length, 1);
    assert.equal(d.changed[0].level, 'class_3');
    assert.equal(d.changed[0].previousLevel, 'class_2');
  });

  test('termination ends the class warning and is not pushed as new', () => {
    const d = diffWarnings([w('cyclone', 'class_3')], [w('cyclone', 'termination')]);
    assert.deepEqual(d, { started: [], changed: [], ended: [w('cyclone', 'class_3')] });
  });

  test('a warning that disappears ends; an unchanged one is silent', () => {
    const rain = w('rain', 'heavy', 'rodrigues');
    assert.deepEqual(diffWarnings([rain], []), { started: [], changed: [], ended: [rain] });
    assert.deepEqual(diffWarnings([rain], [{ ...rain }]), { started: [], changed: [], ended: [] });
  });

  test('Mauritius and Rodrigues are separate', () => {
    const d = diffWarnings([w('cyclone', 'class_1', 'rodrigues')], [w('cyclone', 'class_1', 'mauritius')]);
    assert.equal(d.started.length, 1);
    assert.equal(d.ended.length, 1);
  });
});

describe('fetchMmsWarnings', () => {
  const NOW = t('2026-12-22T14:00:00+04:00');

  function fakeFetch(routes) {
    const calls = [];
    const impl = async (url, init) => {
      calls.push({ url, init });
      const r = routes[url];
      if (r instanceof Error) throw r;
      if (!r) return new Response('not found', { status: 404 });
      return new Response(r.body, { status: r.status ?? 200, headers: { 'content-type': r.type ?? 'text/xml' } });
    };
    return { impl, calls };
  }

  test('reads the CAP feed and each recent alert', async () => {
    const { impl, calls } = fakeFetch({
      [MMS_SOURCES.capFeed]: { body: fixture(REAL_FEED) },
      [REAL_RAIN_URL]: { body: fixture(REAL_RAIN) },
    });
    const res = await fetchMmsWarnings({ fetchImpl: impl, now: NOW });
    assert.equal(res.source, 'mms-cap');
    assert.equal(res.fetchedAt, NOW);
    assert.deepEqual(res.errors, []);
    assert.equal(res.warnings.length, 1);
    assert.equal(res.warnings[0].expiresAt, t('2026-12-22T15:00:00+04:00'));
    assert.equal(res.warnings[0].sourceUrl, REAL_RAIN_URL);
    assert.deepEqual(calls.map((c) => c.url), [MMS_SOURCES.capFeed, REAL_RAIN_URL]);
    for (const c of calls) {
      assert.equal(c.init.headers['User-Agent'], USER_AGENT);
      assert.ok(c.init.signal instanceof AbortSignal);
    }
  });

  test('when an alert document fails, the feed item is used and the error kept', async () => {
    const { impl } = fakeFetch({ [MMS_SOURCES.capFeed]: { body: fixture(REAL_FEED) }, [REAL_RAIN_URL]: { status: 503, body: '' } });
    const res = await fetchMmsWarnings({ fetchImpl: impl, now: NOW });
    assert.equal(res.source, 'mms-cap');
    assert.deepEqual(res.warnings.map((w) => [w.level, w.expiresAt]), [['heavy', null]]);
    assert.equal(res.errors.length, 1);
    assert.equal(res.errors[0].url, REAL_RAIN_URL);
  });

  test('links outside the feed folder are not followed', async () => {
    const feed = fixture(REAL_FEED).replace(REAL_RAIN_URL, 'https://elsewhere.example.invalid/alert.xml');
    const { impl, calls } = fakeFetch({ [MMS_SOURCES.capFeed]: { body: feed } });
    const res = await fetchMmsWarnings({ fetchImpl: impl, now: NOW });
    assert.equal(calls.length, 1);
    assert.equal(res.errors[0].code, 'LINK_NOT_FOLLOWED');
    assert.equal(res.warnings.length, 1);
  });

  test('falls back to the bulletin pages when the feed is down', async () => {
    const { impl } = fakeFetch({
      [MMS_SOURCES.capFeed]: new TypeError('network down'),
      [MMS_SOURCES.pages[0]]: { body: fixture('sample-html-cyclone-class2-mauritius.html'), type: 'text/html' },
      [MMS_SOURCES.pages[2]]: { body: fixture('sample-html-no-warning.html'), type: 'text/html' },
    });
    const res = await fetchMmsWarnings({ fetchImpl: impl, now: NOW });
    assert.equal(res.source, 'mms-html');
    assert.deepEqual(res.warnings.map((w) => [w.kind, w.level, w.area]), [['cyclone', 'class_2', 'mauritius']]);
    assert.deepEqual(res.errors.map((e) => e.url), [MMS_SOURCES.capFeed, MMS_SOURCES.pages[1], MMS_SOURCES.pages[3]]);
  });

  test('nothing readable: no source, errors listed', async () => {
    const { impl } = fakeFetch({ [MMS_SOURCES.pages[0]]: { body: fixture('sample-unrecognised.html'), type: 'text/html' } });
    const res = await fetchMmsWarnings({ fetchImpl: impl, now: NOW });
    assert.equal(res.source, null);
    assert.deepEqual(res.warnings, []);
    assert.equal(res.errors.length, 1 + MMS_SOURCES.pages.length);
    assert.ok(res.errors.some((e) => e.code === 'MMS_UNRECOGNISED'));
  });

  test('a request that hangs is aborted', async () => {
    const hang = (url, init) =>
      new Promise((_, reject) => init.signal.addEventListener('abort', () => reject(Object.assign(new Error('aborted'), { name: 'AbortError' }))));
    const res = await fetchMmsWarnings({ fetchImpl: hang, now: NOW, timeoutMs: 20, urls: { capFeed: MMS_SOURCES.capFeed, pages: [] } });
    assert.equal(res.source, null);
    assert.match(res.errors[0].message, /Timed out after 20 ms/);
  });
});
