// Common Alerting Protocol (CAP 1.2, OASIS) output for road reports and
// official warnings, plus the Atom index feed that lists them.
//
// CAP is what alert aggregators, broadcasters and national warning systems
// read, so publishing it lets them pick up incidents without a custom
// integration. Every document has two <info> blocks: en-MU and fr-MU.
// The mapping tables are documented in docs/alerts.md; keep both in step.
import { AREAS, areaOf } from '../lib/geo.js';
import { encode, MAP_PRECISION } from '../lib/geohash.js';
import { muTime, toMs, frTime } from '../lib/time.js';
import { levelInfo } from '../warnings/levels.js';
import { radiusFor } from './targeting.js';

export const CAP_NS = 'urn:oasis:names:tc:emergency:cap:1.2';
const LANG_TAG = { en: 'en-MU', fr: 'fr-MU' };
const STATUSES = new Set(['Actual', 'Test']);

/** Escapes text for XML content and attributes, and drops characters XML 1.0 cannot carry. */
export function xmlEscape(s) {
  return String(s ?? '')
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\uFFFE\uFFFF]/g, '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

// CAP identifiers and senders may not contain spaces, commas or the XML
// restricted characters.
const capToken = (s) => String(s ?? '').replace(/[\s,<>&"']/g, '_');

export const AREA_NAMES = Object.freeze({
  mauritius: { en: 'Mauritius', fr: 'Maurice' },
  rodrigues: { en: 'Rodrigues', fr: 'Rodrigues' },
});

// ---------------------------------------------------------------------------
// Road reports
// ---------------------------------------------------------------------------

/** CAP event per report type; a 'type/subtype' key wins over the type's. */
export const REPORT_EVENTS = Object.freeze({
  jam: { en: 'Traffic jam', fr: 'Embouteillage' },
  police: { en: 'Police presence', fr: 'Présence policière' },
  accident: { en: 'Road accident', fr: 'Accident de la route' },
  hazard: { en: 'Road hazard', fr: 'Danger sur la route' },
  flood: { en: 'Flooded road', fr: 'Route inondée' },
  closure: { en: 'Road closed', fr: 'Route fermée' },
  traffic_light: { en: 'Traffic lights out of order', fr: 'Feux de signalisation en panne' },
  camera: { en: 'Speed camera', fr: 'Radar' },
  'camera/fixed': { en: 'Speed camera', fr: 'Radar fixe' },
  'camera/mobile': { en: 'Mobile speed check', fr: 'Contrôle de vitesse mobile' },
});

const reportEvent = (r) => REPORT_EVENTS[`${r.type}/${r.subtype}`] ?? REPORT_EVENTS[r.type];

/**
 * Severity and suggested response by report type and subtype. Anything not
 * listed is Minor / Monitor.
 */
export const REPORT_SEVERITY = Object.freeze({
  'closure/*': { severity: 'Moderate', responseType: 'Avoid' },
  'accident/major': { severity: 'Moderate', responseType: 'Avoid' },
  'flood/impassable': { severity: 'Severe', responseType: 'Avoid' },
  'camera/*': { severity: 'Minor', responseType: 'Monitor' },
});

const DEFAULT_REPORT_SEVERITY = { severity: 'Minor', responseType: 'Monitor' };

export function reportSeverity({ type, subtype }) {
  return REPORT_SEVERITY[`${type}/${subtype}`] ?? REPORT_SEVERITY[`${type}/*`] ?? DEFAULT_REPORT_SEVERITY;
}

/** Observed when enough drivers agree, otherwise Likely. */
export const OBSERVED_CONFIDENCE = 0.6;

const hhmm = (v) => muTime(v).slice(11, 16);
const km = (m, lang) => {
  const s = String(Math.round(m / 100) / 10);
  return lang === 'fr' ? s.replace('.', ',') : s;
};

export const REPORT_TEXT = Object.freeze({
  en: {
    description: (r) =>
      `${r.text?.en ?? reportEvent(r)?.en ?? 'Road report'}. Reported by drivers at ${hhmm(r.createdAt)}` +
      (r.confirmations > 0 ? `, confirmed ${r.confirmations} ${r.confirmations === 1 ? 'time' : 'times'}.` : '.'),
    areaDesc: (r, area) => `Within ${km(radiusFor(r.type), 'en')} km of the reported location${area ? `, ${area.en}` : ''}`,
    cleared: (h) => `Cleared: ${h}`,
  },
  fr: {
    description: (r) =>
      `${r.text?.fr ?? reportEvent(r)?.fr ?? 'Signalement routier'}. Signalement fait par des conducteurs à ${frTime(hhmm(r.createdAt))}` +
      (r.confirmations > 0 ? `, confirmé ${r.confirmations} fois.` : '.'),
    areaDesc: (r, area) => `Dans un rayon de ${km(radiusFor(r.type), 'fr')} km autour du lieu signalé${area ? `, ${area.fr}` : ''}`,
    // Nouns rather than participles, so the text agrees with any title.
    cleared: (h) => `Fin du signalement : ${h}`,
  },
});

const isOver = (entity, now) =>
  entity.status === 'removed' ||
  entity.status === 'expired' ||
  entity.active === false ||
  (entity.expiresAt != null && toMs(entity.expiresAt) <= now);

// The time a Cancel is sent: when the entity was ended if known, else its
// expiry if that has passed, else now. Stable across requests so caches and
// signatures stay valid.
function endedAt(entity, now) {
  if (entity.endedAt) return entity.endedAt;
  if (entity.updatedAt && toMs(entity.updatedAt) <= now) return entity.updatedAt;
  if (entity.expiresAt && toMs(entity.expiresAt) <= now) return entity.expiresAt;
  return now;
}

function header({ sender, status, id, sent, cancelOf }) {
  const identifier = capToken(`${sender}:${id}${cancelOf ? ':cancel' : ''}`);
  const refs = cancelOf ? `\n  <references>${xmlEscape(`${capToken(sender)},${capToken(`${sender}:${id}`)},${muTime(cancelOf)}`)}</references>` : '';
  return `<?xml version="1.0" encoding="UTF-8"?>
<alert xmlns="${CAP_NS}">
  <identifier>${xmlEscape(identifier)}</identifier>
  <sender>${xmlEscape(capToken(sender))}</sender>
  <sent>${muTime(sent)}</sent>
  <status>${status}</status>
  <msgType>${cancelOf ? 'Cancel' : 'Alert'}</msgType>
  <scope>Public</scope>${refs}`;
}

function checkOpts(opts) {
  if (!opts?.sender) throw new Error('CAP sender is required');
  const status = opts.status ?? 'Test';
  if (!STATUSES.has(status)) throw new Error(`CAP status must be Actual or Test, got "${status}"`);
  return { ...opts, status, now: opts.now == null ? Date.now() : toMs(opts.now) };
}

const el = (name, value) => (value == null || value === '' ? '' : `\n    <${name}>${xmlEscape(value)}</${name}>`);
const param = (name, value) =>
  value == null ? '' : `\n    <parameter>\n      <valueName>${xmlEscape(name)}</valueName>\n      <value>${xmlEscape(value)}</value>\n    </parameter>`;

/**
 * CAP 1.2 document for a public road report.
 * @param report  public report (see docs/api.md)
 * @param opts    { sender, senderName: {en, fr}, status = 'Test', web, now = Date.now() }
 *                A removed, expired or past-expiry report gives msgType Cancel referencing the original.
 */
export function reportToCap(report, opts) {
  const o = checkOpts(opts);
  const over = isOver(report, o.now);
  const { severity, responseType } = reportSeverity(report);
  const certainty = (report.confidence ?? 0) >= OBSERVED_CONFIDENCE ? 'Observed' : 'Likely';
  const area = AREA_NAMES[areaOf(report)];
  const radiusKm = Math.round(radiusFor(report.type) / 100) / 10;
  const lat = +report.lat.toFixed(5);
  const lng = +report.lng.toFixed(5);

  const info = (lang) => {
    const t = REPORT_TEXT[lang];
    const headline = report.text?.[lang] ?? reportEvent(report)?.[lang] ?? '';
    return `
  <info>
    <language>${LANG_TAG[lang]}</language>
    <category>Transport</category>${el('event', reportEvent(report)?.[lang] ?? report.type)}
    <responseType>${over ? 'AllClear' : responseType}</responseType>
    <urgency>${over ? 'Past' : 'Immediate'}</urgency>
    <severity>${over ? 'Minor' : severity}</severity>
    <certainty>${over ? 'Observed' : certainty}</certainty>
    <effective>${muTime(report.createdAt)}</effective>${report.expiresAt ? `\n    <expires>${muTime(report.expiresAt)}</expires>` : ''}${el('senderName', o.senderName?.[lang])}${el('headline', over ? t.cleared(headline) : headline)}${el('description', t.description(report))}${el('web', o.web)}${param('reportType', `${report.type}/${report.subtype ?? ''}`)}${param('confirmations', Number.isFinite(report.confirmations) ? String(report.confirmations) : null)}
    <area>
      <areaDesc>${xmlEscape(t.areaDesc(report, area))}</areaDesc>
      <circle>${lat},${lng} ${radiusKm}</circle>
      <geocode>
        <valueName>geohash</valueName>
        <value>${encode(report.lat, report.lng, MAP_PRECISION)}</value>
      </geocode>
    </area>
  </info>`;
  };

  return `${header({
    sender: o.sender,
    status: o.status,
    id: report.id,
    sent: over ? endedAt(report, o.now) : report.createdAt,
    cancelOf: over ? report.createdAt : null,
  })}${info('en')}${info('fr')}
</alert>
`;
}

// ---------------------------------------------------------------------------
// Official warnings (Mauritius Meteorological Services)
// ---------------------------------------------------------------------------

export const WARNING_EVENTS = Object.freeze({
  cyclone: { en: 'Cyclone warning', fr: 'Avis de cyclone' },
  heavy: { en: 'Heavy rain warning', fr: 'Avis de fortes pluies' },
  torrential: { en: 'Torrential rain warning', fr: 'Avis de pluies torrentielles' },
});

/**
 * CAP fields per warning level. Cyclone classes follow the MMS definitions:
 * Class I 36-48 h before gusts of 120 km/h may reach the island, Class II
 * about 12 h before (in daylight), Class III about 6 h before, Class IV while
 * such gusts are being recorded.
 *
 * severity comes from src/warnings/levels.js, so the API and this feed
 * always agree.
 */
const capLevel = (kind, level, fields) => Object.freeze({ ...fields, severity: levelInfo(kind, level).severity });

export const WARNING_LEVELS = Object.freeze({
  class_1: capLevel('cyclone', 'class_1', { urgency: 'Expected', certainty: 'Possible', responseType: 'Prepare' }),
  class_2: capLevel('cyclone', 'class_2', { urgency: 'Expected', certainty: 'Likely', responseType: 'Prepare' }),
  class_3: capLevel('cyclone', 'class_3', { urgency: 'Immediate', certainty: 'Likely', responseType: 'Shelter' }),
  class_4: capLevel('cyclone', 'class_4', { urgency: 'Immediate', certainty: 'Observed', responseType: 'Shelter' }),
  termination: capLevel('cyclone', 'termination', { urgency: 'Past', certainty: 'Observed', responseType: 'AllClear' }),
  heavy: capLevel('rain', 'heavy', { urgency: 'Expected', certainty: 'Likely', responseType: 'Prepare' }),
  torrential: capLevel('rain', 'torrential', { urgency: 'Immediate', certainty: 'Likely', responseType: 'Shelter' }),
});

const warningEvent = (w) => (w.kind === 'cyclone' ? WARNING_EVENTS.cyclone : WARNING_EVENTS[w.level]);

/** CAP <polygon> ring of an area's bounding box, "lat,lon" pairs, closed. */
export function areaPolygon(area) {
  const b = AREAS[area];
  if (!b) throw new Error(`Unknown area "${area}"`);
  return [
    [b.south, b.west],
    [b.north, b.west],
    [b.north, b.east],
    [b.south, b.east],
    [b.south, b.west],
  ]
    .map(([la, lo]) => `${la},${lo}`)
    .join(' ');
}

// ended takes the level name ("Cyclone warning Class II"), not the headline,
// which already says "in force". issued takes 'HH:MM'.
const lowerFirst = (s) => s.charAt(0).toLowerCase() + s.slice(1);
export const WARNING_TEXT = Object.freeze({
  en: {
    ended: (name) => `No longer in force: ${name}`,
    issued: (hm) => `Bulletin issued by the Mauritius Meteorological Services at ${hm}.`,
  },
  fr: {
    ended: (name) => `N’est plus en vigueur : ${lowerFirst(name)}`,
    issued: (hm) => `Bulletin émis par les Services météorologiques de Maurice à ${frTime(hm)}.`,
  },
});

/**
 * CAP 1.2 document for an official warning.
 * @param warning  warning (see docs/api.md)
 * @param opts     as reportToCap; `web` is used when the warning has no sourceUrl.
 *                 An inactive or past-expiry warning gives msgType Cancel.
 */
export function warningToCap(warning, opts) {
  const o = checkOpts(opts);
  const event = warningEvent(warning);
  const level = WARNING_LEVELS[warning.level];
  if (!event || !level) throw new Error(`Unknown warning ${warning.kind}/${warning.level}`);
  const area = AREA_NAMES[warning.area];
  if (!area) throw new Error(`Unknown area "${warning.area}"`);
  const over = isOver(warning, o.now);
  const polygon = areaPolygon(warning.area);

  const info = (lang) => {
    const t = WARNING_TEXT[lang];
    const headline = warning.headline?.[lang] ?? event[lang];
    // A termination that has run its course keeps its headline: "no longer
    // in force" next to "warnings lifted" would read as if they were back.
    const endedHeadline =
      warning.level === 'termination' ? headline : t.ended(levelInfo(warning.kind, warning.level)?.name?.[lang] ?? event[lang]);
    return `
  <info>
    <language>${LANG_TAG[lang]}</language>
    <category>Met</category>
    <event>${xmlEscape(event[lang])}</event>
    <responseType>${over ? 'AllClear' : level.responseType}</responseType>
    <urgency>${over ? 'Past' : level.urgency}</urgency>
    <severity>${over ? 'Minor' : level.severity}</severity>
    <certainty>${over ? 'Observed' : level.certainty}</certainty>
    <effective>${muTime(warning.issuedAt)}</effective>${warning.expiresAt ? `\n    <expires>${muTime(warning.expiresAt)}</expires>` : ''}${el('senderName', o.senderName?.[lang])}${el('headline', over ? endedHeadline : headline)}${el('description', `${headline}. ${t.issued(hhmm(warning.issuedAt))}`)}${el('instruction', over ? null : warning.advice?.[lang])}${el('web', warning.sourceUrl ?? o.web)}${param('warningLevel', `${warning.kind}/${warning.level}`)}
    <area>
      <areaDesc>${xmlEscape(area[lang])}</areaDesc>
      <polygon>${polygon}</polygon>
    </area>
  </info>`;
  };

  return `${header({
    sender: o.sender,
    status: o.status,
    id: warning.id,
    sent: over ? endedAt(warning, o.now) : warning.issuedAt,
    cancelOf: over ? warning.issuedAt : null,
  })}${info('en')}${info('fr')}
</alert>
`;
}

// ---------------------------------------------------------------------------
// Atom index
// ---------------------------------------------------------------------------

export const DEFAULT_FEED_TITLE = Object.freeze({ en: 'Koltar: road incidents and official warnings, Mauritius', fr: 'Koltar : incidents routiers et avis officiels, Maurice' });
const both = (t) => (typeof t === 'string' ? t : [t?.en, t?.fr].filter(Boolean).join(' / '));

/**
 * Atom feed listing CAP documents, the usual shape for CAP feeds.
 * @param entries  reports and/or warnings; each links to `${baseUrl}/v1/cap/${id}.xml`
 * @param opts     { selfUrl, baseUrl, title: string | {en, fr}, updated? }
 */
export function capFeed(entries, { selfUrl, baseUrl, title = DEFAULT_FEED_TITLE, updated } = {}) {
  if (!selfUrl || !baseUrl) throw new Error('capFeed needs selfUrl and baseUrl');
  const base = String(baseUrl).replace(/\/+$/, '');
  let newest = 0;
  const items = entries.map((e) => {
    const isWarning = e.kind != null && e.headline != null;
    const at = e.updatedAt ?? e.lastConfirmedAt ?? (isWarning ? e.issuedAt : e.createdAt);
    newest = Math.max(newest, toMs(at));
    const href = `${base}/v1/cap/${encodeURIComponent(e.id)}.xml`;
    return `  <entry>
    <id>${xmlEscape(href)}</id>
    <title>${xmlEscape(both(isWarning ? e.headline : e.text))}</title>
    <updated>${muTime(at)}</updated>
    <category term="${isWarning ? 'warning' : 'report'}"/>
    <link rel="alternate" type="application/cap+xml" href="${xmlEscape(href)}"/>
  </entry>`;
  });
  const feedUpdated = updated != null ? toMs(updated) : newest || Date.now();
  return `<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <id>${xmlEscape(selfUrl)}</id>
  <title>${xmlEscape(both(title))}</title>
  <updated>${muTime(feedUpdated)}</updated>
  <author>
    <name>${xmlEscape(both(title))}</name>
  </author>
  <link rel="self" type="application/atom+xml" href="${xmlEscape(selfUrl)}"/>
${items.join('\n')}${items.length ? '\n' : ''}</feed>
`;
}
