/**
 * Official warnings from the Mauritius Meteorological Services (MMS).
 *
 * Primary source: the MMS CAP 1.2 alert feed listed in the WMO Register of
 * Alerting Authorities (an RSS 2.0 index pointing at one CAP document per alert).
 * Fallback: the bulletin pages on metservice.intnet.mu, read as text.
 * See docs/warnings-source.md for what was checked and what is still unknown.
 *
 * Runs on Cloudflare Workers: Web-standard APIs only, no DOM or XML parser.
 */

import { levelInfo } from './levels.js';
import { HOUR, MU_OFFSET_H } from '../lib/time.js';

export const MMS_SOURCES = Object.freeze({
  capFeed: 'https://cap-sources.s3.amazonaws.com/mu-mms-en/rss.xml',
  pages: Object.freeze([
    'http://metservice.intnet.mu/cyclone-bulletin-english-mauritius.php',
    'http://metservice.intnet.mu/cyclone-bulletin-english-rodrigues.php',
    'http://metservice.intnet.mu/warning-bulletin-torrential-rain-warning.php',
    'http://metservice.intnet.mu/warning-bulletin-special-weather.php',
  ]),
});

export const USER_AGENT = 'MauritiusNavBackend/0.1 (official weather warnings reader)';
export const FETCH_TIMEOUT_MS = 8000;
/** Only feed items published this recently are fetched and considered. */
export const FEED_LOOKBACK_MS = 72 * HOUR;
export const FEED_MAX_ITEMS = 12;
const MAX_BODY_CHARS = 2_000_000;

/**
 * How long a warning stays active when its source gives no expiry time.
 * CAP documents from MMS carry <expires>; the RSS index and a termination
 * message may not.
 */
const TTL = Object.freeze({ termination: 6 * HOUR, cyclone: 12 * HOUR, rain: 6 * HOUR });
const ttlCapOnly = (e) => (e.level === 'termination' ? TTL.termination : Infinity);
const ttlFeedOnly = (e) => (e.level === 'termination' ? TTL.termination : TTL[e.kind]);

/** Thrown when a page or document is not in any layout we know. */
export class MmsFormatError extends Error {
  constructor(message) {
    super(message);
    this.name = 'MmsFormatError';
    this.code = 'MMS_UNRECOGNISED';
  }
}

// ---------------------------------------------------------------------------
// Text helpers

const NAMED_ENTITIES = {
  amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ',
  eacute: 'é', egrave: 'è', ecirc: 'ê', agrave: 'à', acirc: 'â', ccedil: 'ç',
  ocirc: 'ô', ucirc: 'û', ugrave: 'ù', icirc: 'î', iuml: 'ï', euml: 'ë',
  rsquo: '’', lsquo: '‘', ldquo: '“', rdquo: '”', ndash: '–', mdash: '—', deg: '°',
};

function decodeEntities(s) {
  return s.replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (all, name) => {
    if (name[0] === '#') {
      const code = name[1] === 'x' || name[1] === 'X' ? parseInt(name.slice(2), 16) : parseInt(name.slice(1), 10);
      return Number.isFinite(code) && code > 0 && code < 0x110000 ? String.fromCodePoint(code) : all;
    }
    const v = NAMED_ENTITIES[name.toLowerCase()];
    return v === undefined ? all : v;
  });
}

function xmlText(raw) {
  const cdata = /^\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*$/.exec(raw);
  return cdata ? cdata[1] : decodeEntities(raw);
}

const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** Inner XML of every element with this local name (any namespace prefix). */
function elements(xml, name) {
  const n = escapeRe(name);
  const re = new RegExp(`<(?:[\\w.-]+:)?${n}(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[\\w.-]+:)?${n}\\s*>`, 'g');
  return [...xml.matchAll(re)].map((m) => m[1]);
}

function firstText(xml, name) {
  const all = elements(xml, name);
  return all.length ? xmlText(all[0]).trim() : null;
}

const allText = (xml, name) => elements(xml, name).map((v) => xmlText(v).trim());

const stripComments = (s) => s.replace(/<!--[\s\S]*?-->/g, '');

const parseTime = (s) => {
  if (!s) return null;
  const t = Date.parse(s.trim());
  return Number.isFinite(t) ? t : null;
};

const MONTHS = {
  jan: 0, january: 0, janvier: 0,
  feb: 1, february: 1, fevrier: 1, 'février': 1,
  mar: 2, march: 2, mars: 2,
  apr: 3, april: 3, avril: 3,
  may: 4, mai: 4,
  jun: 5, june: 5, juin: 5,
  jul: 6, july: 6, juillet: 6,
  aug: 7, august: 7, aout: 7, 'août': 7,
  sep: 8, sept: 8, september: 8, septembre: 8,
  oct: 9, october: 9, octobre: 9,
  nov: 10, november: 10, novembre: 10,
  dec: 11, december: 11, decembre: 11, 'décembre': 11,
};

const muToMs = (y, mo, d, h, mi) => Date.UTC(y, mo, d, h - MU_OFFSET_H, mi);

function muParts(ms) {
  const d = new Date(ms + MU_OFFSET_H * HOUR);
  return { y: d.getUTCFullYear(), m: d.getUTCMonth() + 1, d: d.getUTCDate() };
}

// ---------------------------------------------------------------------------
// Classification of a headline or sentence

const ROMAN = { i: 1, ii: 2, iii: 3, iv: 4, 1: 1, 2: 2, 3: 3, 4: 4 };

const NEGATED_BEFORE = /(?:\b(?:no|not|nor|aucune?|sans)\s+|\bpas\s+d['’]\s*|\bpas\s+de\s+)(?:\w+\s+){0,2}$/i;
const ENDED = /(?<![a-zà-ÿ])(?:lifted|cancel(?:l)?ed|terminated|withdrawn|no longer in force|not in force|has been removed|lev[ée]e?s?|annul[ée]e?s?|n'est (?:plus|pas) en vigueur)(?![a-zà-ÿ])/i;
const IN_FORCE = /\b(?:in force|en vigueur|has been issued|is issued|was issued|remains|is maintained|est maintenu)/i;

const PATTERNS = [
  {
    re: /\b(?:termination of (?:all )?(?:the )?cyclone warnings?|cyclone warnings? (?:have|has) been terminated|fin (?:de tous les|des) avis de cyclone|safety bulletin|bulletin de s[ée]curit[ée])/i,
    hit: () => ({ kind: 'cyclone', level: 'termination' }),
  },
  {
    re: /\b(?:cyclone warning(?: of)?\s+class|avis de cyclone (?:de\s+)?classe)\s*(IV|I{1,3}|[1-4])\b/i,
    hit: (m) => ({ kind: 'cyclone', level: `class_${ROMAN[m[1].toLowerCase()]}` }),
  },
  {
    re: /\b(?:torrential rain(?:fall)? warning|avis de pluies? torrentielles?)/i,
    hit: () => ({ kind: 'rain', level: 'torrential' }),
  },
  {
    re: /\b(?:heavy rain(?:fall)? warning|avis de fortes pluies)/i,
    hit: () => ({ kind: 'rain', level: 'heavy' }),
  },
];

/**
 * What a line of text announces: { kind, level } for a warning in force,
 * { kind, ended: true } for one being lifted, or null.
 * With requireInForce, a bare mention (a menu link, a title) is not enough.
 */
export function classifyText(text, { requireInForce = false } = {}) {
  if (!text) return null;
  for (const { re, hit } of PATTERNS) {
    const m = re.exec(text);
    if (!m) continue;
    if (NEGATED_BEFORE.test(text.slice(Math.max(0, m.index - 24), m.index))) return null;
    const found = hit(m);
    const after = text.slice(m.index, m.index + m[0].length + 80);
    if (found.level !== 'termination' && ENDED.test(after)) {
      return found.kind === 'cyclone' ? { kind: 'cyclone', level: 'termination' } : { kind: found.kind, ended: true };
    }
    if (requireInForce && found.level !== 'termination' && !IN_FORCE.test(after)) continue;
    return found;
  }
  return null;
}

const SYSTEM_RE = /\b(?:tropical\s+(?:disturbance|depression|storm|cyclone)|cyclone|temp[êe]te\s+tropicale|d[ée]pression\s+tropicale)\s+([A-Za-z][A-Za-z'’-]{2,})/gi;
const NOT_A_NAME = new Set(['WARNING', 'WARNINGS', 'CLASS', 'BULLETIN', 'SEASON', 'SAFETY', 'IS', 'HAS', 'WILL']);

/** Name of the storm, written in capitals by MMS ("Intense Tropical Cyclone BERTRAND"). */
export function systemName(text) {
  if (!text) return null;
  for (const m of text.matchAll(SYSTEM_RE)) {
    const name = m[1];
    if (name === name.toUpperCase() && !NOT_A_NAME.has(name)) return name;
  }
  return null;
}

const OTHER_ISLANDS = /\b(?:agal[eé]ga|st\.?\s*brandon|saint[- ]brandon|cargados)\b/i;

/** 'mauritius' | 'rodrigues' | null (another island) | undefined (not stated). */
function areaFromText(text) {
  if (!text) return undefined;
  const after = /\b(?:in|at|for|over|on|to|à|a|sur|pour)\s+(Mauritius|Maurice|Rodrigues)\b/i.exec(text);
  if (after) return /rodrigues/i.test(after[1]) ? 'rodrigues' : 'mauritius';
  if (/\brodrigues\b/i.test(text)) return 'rodrigues';
  if (OTHER_ISLANDS.test(text)) return null;
  if (/\b(?:mauritius|maurice)\b/i.test(text)) return 'mauritius';
  return undefined;
}

function areaFromPoint(lat, lng) {
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) return undefined;
  if (lat > -21 && lat < -19.5 && lng > 56.9 && lng < 58.2) return 'mauritius';
  if (lat > -20.3 && lat < -19.3 && lng > 62.9 && lng < 64) return 'rodrigues';
  return null;
}

// ---------------------------------------------------------------------------
// Warning objects

function slug(s) {
  return s
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_|_$/g, '');
}

/** Cyclone seasons run from about November to May, so key them by July-to-June year. */
function seasonKey(ms) {
  if (ms == null) return 'unknown';
  const { y, m } = muParts(ms);
  return m >= 7 ? `${y}_${y + 1}` : `${y - 1}_${y}`;
}

function dayKey(ms) {
  if (ms == null) return 'unknown';
  const { y, m, d } = muParts(ms);
  return `${y}${String(m).padStart(2, '0')}${String(d).padStart(2, '0')}`;
}

/**
 * Stable id for one warning episode. It does not include the level, so an
 * upgrade from Class II to Class III keeps the same id.
 *  cyclone: w_cyclone_<area>_<storm name>, or the season when the name is not given
 *  rain:    w_rain_<area>_<day the episode started, Mauritius time>
 */
export function warningId({ kind, area, system, startedAt }) {
  if (kind === 'cyclone') {
    return `w_cyclone_${area}_${system ? slug(system) : `season_${seasonKey(startedAt)}`}`;
  }
  return `w_rain_${area}_${dayKey(startedAt)}`;
}

function makeWarning(e) {
  const info = levelInfo(e.kind, e.level);
  const w = {
    id: warningId({ kind: e.kind, area: e.area, system: e.system, startedAt: e.startedAt ?? e.issuedAt }),
    kind: e.kind,
    level: e.level,
    area: e.area,
    issuedAt: e.issuedAt ?? null,
    expiresAt: e.expiresAt ?? null,
    severity: info.severity,
    drivingImpact: info.drivingImpact,
    headline: { ...info.headline },
    advice: { ...info.advice },
    sourceUrl: e.sourceUrl ?? null,
    active: true,
  };
  if (e.system) w.system = e.system;
  return w;
}

const keyOf = (e) => `${e.kind}:${e.area}`;

/**
 * Turns a set of parsed CAP records (in any order) into the warnings in force
 * at `now`: newest message per kind and area wins, Cancel and Update remove the
 * messages they reference, and expired messages are dropped.
 */
export function resolveCapAlerts(records, { now = Date.now(), ttl = ttlCapOnly } = {}) {
  const sorted = records
    .filter((r) => r && r.status === 'Actual')
    .slice()
    .sort((a, b) => (a.sent ?? 0) - (b.sent ?? 0));
  const current = new Map();

  const dropReferenced = (refs) => {
    for (const [key, e] of current) if (refs.includes(e.identifier)) current.delete(key);
  };

  for (const r of sorted) {
    if (r.msgType === 'Cancel') {
      dropReferenced(r.references);
      for (const e of r.entries) current.delete(keyOf(e));
      continue;
    }
    const before = new Map(current);
    if (r.msgType === 'Update') dropReferenced(r.references);
    for (const e of r.entries) {
      const key = keyOf(e);
      const prev = before.get(key);
      if (e.ended) {
        current.delete(key);
        continue;
      }
      const entry = { ...e };
      if (prev && prev.level !== 'termination') {
        // Same episode: keep the storm name and the start time from the first message.
        if (!entry.system && prev.system) entry.system = prev.system;
        entry.startedAt = prev.startedAt ?? prev.issuedAt;
      }
      current.set(key, entry);
    }
  }

  const out = [];
  for (const e of current.values()) {
    if (e.expiresAt != null) {
      if (e.expiresAt <= now) continue;
    } else if (e.issuedAt != null && now - e.issuedAt >= ttl(e)) {
      continue;
    }
    out.push(makeWarning(e));
  }
  return out.sort((a, b) => a.id.localeCompare(b.id));
}

// ---------------------------------------------------------------------------
// CAP 1.2

const isCap = (s) => /<(?:[\w.-]+:)?alert\b[^>]*urn:oasis:names:tc:emergency:cap:1\.[12]/.test(s);
const isRss = (s) => /<rss\b[^>]*>/.test(s) && /<channel\b/.test(s);
const isAtom = (s) => /<feed\b[^>]*http:\/\/www\.w3\.org\/2005\/Atom/.test(s);
const isHtml = (s) => /<!doctype html|<html\b/i.test(s.slice(0, 4096));

/**
 * One CAP 1.2 document -> { identifier, sent, status, msgType, references, entries }.
 * entries holds one item per area the alert covers that is a warning we track.
 */
export function parseCapAlert(xml, { sourceUrl = null } = {}) {
  const doc = stripComments(xml);
  if (!isCap(doc)) throw new MmsFormatError('Not a CAP 1.2 alert');
  const identifier = firstText(doc, 'identifier');
  const status = firstText(doc, 'status');
  const msgType = firstText(doc, 'msgType');
  const sent = parseTime(firstText(doc, 'sent'));
  if (!identifier || !status || !msgType) throw new MmsFormatError('CAP alert is missing identifier, status or msgType');
  const refText = firstText(doc, 'references') || '';
  const references = refText
    .split(/\s+/)
    .filter(Boolean)
    .map((r) => r.split(',')[1] ?? r);

  const infos = elements(doc, 'info');
  const info =
    infos.find((i) => /^en\b/i.test(firstText(i, 'language') || 'en-US')) || infos[0] || null;
  const entries = [];
  if (info) {
    const headline = firstText(info, 'headline') || '';
    const event = firstText(info, 'event') || '';
    const description = firstText(info, 'description') || '';
    const found =
      classifyText(headline) ||
      classifyText(description, { requireInForce: true }) ||
      classifyText(`${event} warning`);
    if (found) {
      const web = firstText(info, 'web');
      const base = {
        kind: found.kind,
        level: found.level ?? null,
        ended: Boolean(found.ended),
        identifier,
        issuedAt: sent,
        startedAt: parseTime(firstText(info, 'onset')) ?? parseTime(firstText(info, 'effective')) ?? sent,
        expiresAt: parseTime(firstText(info, 'expires')),
        system: found.kind === 'cyclone' ? systemName(`${headline}\n${description}`) : null,
        sourceUrl: sourceUrl || web || null,
      };
      const areas = new Set();
      let otherIsland = false;
      for (const area of elements(info, 'area')) {
        let a = areaFromText(firstText(area, 'areaDesc'));
        if (a === undefined) {
          const pt = /(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)/.exec(firstText(area, 'polygon') || firstText(area, 'circle') || '');
          a = pt ? areaFromPoint(Number(pt[1]), Number(pt[2])) : undefined;
        }
        if (a) areas.add(a);
        else if (a === null) otherIsland = true;
      }
      if (!areas.size && !otherIsland) {
        const a = areaFromText(headline);
        if (a) areas.add(a);
        else if (a === undefined) areas.add('mauritius');
      }
      for (const area of areas) entries.push({ ...base, area });
    }
  }
  return { identifier, sent, status, msgType, references, entries };
}

// ---------------------------------------------------------------------------
// RSS 2.0 / Atom index of CAP alerts

/** Items of the MMS alert feed: { title, link, guid, pubDate (ms), description }. */
export function parseCapFeed(xml) {
  const doc = stripComments(xml);
  if (isRss(doc)) {
    const channel = elements(doc, 'channel')[0] || '';
    const head = channel.split(/<item\b/)[0];
    const title = firstText(head, 'title') || '';
    const selfLinks = head.match(/https?:\/\/[^\s"<>]*mu-mms[^\s"<>]*/g);
    if (!/meteorological services/i.test(title) && !selfLinks) {
      throw new MmsFormatError('RSS feed is not the MMS alert feed');
    }
    return elements(channel, 'item').map((item) => ({
      title: firstText(item, 'title') || '',
      link: firstText(item, 'link'),
      guid: firstText(item, 'guid'),
      pubDate: parseTime(firstText(item, 'pubDate')),
      description: firstText(item, 'description') || '',
    }));
  }
  if (isAtom(doc)) {
    const head = doc.split(/<entry\b/)[0];
    if (!/meteorological services|mu-mms/i.test(head)) throw new MmsFormatError('Atom feed is not the MMS alert feed');
    return [...doc.matchAll(/<entry\b[^>]*>([\s\S]*?)<\/entry>/g)].map(([, entry]) => {
      const href = /<link\b[^>]*href="([^"]+)"/.exec(entry);
      return {
        title: firstText(entry, 'title') || '',
        link: href ? decodeEntities(href[1]) : null,
        guid: firstText(entry, 'id'),
        pubDate: parseTime(firstText(entry, 'updated') || firstText(entry, 'published')),
        description: firstText(entry, 'summary') || firstText(entry, 'content') || '',
      };
    });
  }
  throw new MmsFormatError('Not an RSS or Atom feed');
}

/** A CAP-like record built from a feed item alone (no expiry time). */
function recordFromFeedItem(item) {
  const found = classifyText(item.title) || classifyText(item.description, { requireInForce: true });
  const entries = [];
  if (found) {
    const area = areaFromText(item.title);
    if (area !== null) {
      entries.push({
        kind: found.kind,
        level: found.level ?? null,
        ended: Boolean(found.ended),
        area: area || 'mauritius',
        identifier: item.guid || item.link,
        issuedAt: item.pubDate,
        startedAt: item.pubDate,
        expiresAt: null,
        system: found.kind === 'cyclone' ? systemName(`${item.title}\n${item.description}`) : null,
        sourceUrl: item.link,
      });
    }
  }
  return { identifier: item.guid || item.link, sent: item.pubDate, status: 'Actual', msgType: 'Alert', references: [], entries };
}

// ---------------------------------------------------------------------------
// HTML bulletin pages (fallback)

function htmlToLines(html) {
  return decodeEntities(
    stripComments(html)
      .replace(/<(script|style|noscript|svg|head)\b[\s\S]*?<\/\1\s*>/gi, ' ')
      .replace(/<(?:br|hr)\b[^>]*>/gi, '\n')
      .replace(/<\/?(?:p|div|li|ul|ol|tr|td|th|table|section|article|header|footer|h[1-6]|nav|aside|main|blockquote|pre)\b[^>]*>/gi, '\n')
      .replace(/<[^>]+>/g, ' '),
  )
    .split(/\n|(?<=[.!?])\s+(?=[A-Z])/)
    .map((l) => l.replace(/\s+/g, ' ').trim())
    .filter(Boolean);
}

const ISSUED_RE =
  /\b(?:issued|émis|emis|publi[ée])\b[^0-9]{0,20}(\d{1,2})\s*(?:[:h.]\s*(\d{2}))?\s*(?:hrs?|hours?|h)?\s*(?:on|le)?\s*(?:[A-Za-zéû]+day,?\s+|(?:lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche)\s+)?(\d{1,2})(?:st|nd|rd|th|er)?\s+([A-Za-zéû]+)\s+(\d{4})/i;

function issuedFromText(text) {
  const m = ISSUED_RE.exec(text);
  if (!m) return null;
  const month = MONTHS[m[4].toLowerCase()];
  if (month === undefined) return null;
  const h = Number(m[1]);
  const mi = m[2] ? Number(m[2]) : 0;
  if (h > 23 || mi > 59) return null;
  return muToMs(Number(m[5]), month, Number(m[3]), h, mi);
}

/** Reads the warnings announced on one MMS bulletin page. */
function parseHtmlPage(html, { sourceUrl }) {
  if (!/mauritius meteorological services|services? m[ée]t[ée]orologiques? (?:de )?maurice|metservice\.intnet\.mu/i.test(html)) {
    throw new MmsFormatError('HTML page is not an MMS page');
  }
  const lines = htmlToLines(html);
  const text = lines.join('\n');
  const pageArea = sourceUrl && /rodrigues/i.test(sourceUrl) ? 'rodrigues' : 'mauritius';
  const issuedAt = issuedFromText(text);
  const system = systemName(text);

  // A page shows the current state only, so a line saying a warning was lifted
  // needs no handling beyond not counting it; the first line in force wins.
  const inForce = new Map();
  for (const line of lines) {
    const found = classifyText(line, { requireInForce: true });
    if (!found || found.ended) continue;
    const a = areaFromText(line);
    if (a === null) continue;
    const area = a || pageArea;
    const key = `${found.kind}:${area}`;
    if (!inForce.has(key)) inForce.set(key, { ...found, area });
  }

  const out = [];
  for (const e of inForce.values()) {
    out.push(
      makeWarning({
        ...e,
        issuedAt,
        startedAt: issuedAt,
        expiresAt: null,
        system: e.kind === 'cyclone' ? system : null,
        sourceUrl,
      }),
    );
  }
  return out.sort((a, b) => a.id.localeCompare(b.id));
}

// ---------------------------------------------------------------------------
// Public entry points

/**
 * Parses one MMS response, whatever its format (detected from the content):
 *  - a CAP 1.2 alert document,
 *  - the RSS 2.0 or Atom index of CAP alerts (no expiry times: items older than
 *    6 h for rain or 12 h for cyclones are treated as stale),
 *  - an MMS bulletin HTML page.
 * Returns the warnings in force at `now` ([] when none).
 * Throws MmsFormatError when the content is in no known layout.
 */
export function parseMmsWarnings(text, { contentType = '', sourceUrl = null, now = Date.now() } = {}) {
  if (typeof text !== 'string' || !text.trim()) throw new MmsFormatError('Empty response');
  const body = text.replace(/^\uFEFF/, '');
  const head = body.slice(0, 8192);
  if (isCap(head) || isCap(body)) {
    return resolveCapAlerts([parseCapAlert(body, { sourceUrl })], { now });
  }
  if (isRss(body) || isAtom(head)) {
    const items = parseCapFeed(body);
    return resolveCapAlerts(items.map(recordFromFeedItem), { now, ttl: ttlFeedOnly });
  }
  if (isHtml(body)) return parseHtmlPage(body, { sourceUrl });
  throw new MmsFormatError(`Unrecognised MMS response${contentType ? ` (${contentType})` : ''}`);
}

async function getText(fetchImpl, url, timeoutMs = FETCH_TIMEOUT_MS) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetchImpl(url, {
      headers: {
        'User-Agent': USER_AGENT,
        Accept: 'application/rss+xml, application/cap+xml, application/xml;q=0.9, text/xml;q=0.9, text/html;q=0.8',
      },
      signal: controller.signal,
      redirect: 'follow',
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const text = await res.text();
    if (text.length > MAX_BODY_CHARS) throw new Error('Response too large');
    return { text, contentType: res.headers?.get?.('content-type') || '' };
  } catch (err) {
    if (err && err.name === 'AbortError') throw new Error(`Timed out after ${timeoutMs} ms`);
    throw err;
  } finally {
    clearTimeout(timer);
  }
}

/** A feed item link is followed only if it sits next to the feed itself. */
function sameFolder(link, feedUrl) {
  try {
    const a = new URL(link);
    const b = new URL(feedUrl);
    const dir = b.pathname.slice(0, b.pathname.lastIndexOf('/') + 1);
    return a.protocol === 'https:' && a.host === b.host && a.pathname.startsWith(dir) && !a.pathname.includes('..');
  } catch {
    return false;
  }
}

const errorOf = (url, err) => ({
  url,
  code: err?.code || 'FETCH_FAILED',
  message: String(err?.message || err),
});

/**
 * Current MMS warnings. Tries the CAP feed first (and each recent CAP document
 * it lists), then the bulletin pages. `errors` lists every URL that failed;
 * `source` is 'mms-cap', 'mms-html' or null when nothing could be read, in
 * which case the caller must not report "no warnings" as fact.
 */
export async function fetchMmsWarnings({
  fetchImpl = fetch,
  urls = MMS_SOURCES,
  now = Date.now(),
  timeoutMs = FETCH_TIMEOUT_MS,
} = {}) {
  const errors = [];
  const fetchedAt = now;

  if (urls.capFeed) {
    try {
      const feed = await getText(fetchImpl, urls.capFeed, timeoutMs);
      const items = parseCapFeed(feed.text)
        .filter((it) => it.pubDate == null || now - it.pubDate <= FEED_LOOKBACK_MS)
        .sort((a, b) => (b.pubDate ?? 0) - (a.pubDate ?? 0))
        .slice(0, FEED_MAX_ITEMS);
      const records = await Promise.all(
        items.map(async (item) => {
          if (!item.link || !sameFolder(item.link, urls.capFeed)) {
            if (item.link) errors.push({ url: item.link, code: 'LINK_NOT_FOLLOWED', message: 'Link is outside the feed folder' });
            return recordFromFeedItem(item);
          }
          try {
            const doc = await getText(fetchImpl, item.link, timeoutMs);
            return parseCapAlert(doc.text, { sourceUrl: item.link });
          } catch (err) {
            errors.push(errorOf(item.link, err));
            return recordFromFeedItem(item);
          }
        }),
      );
      const warnings = resolveCapAlerts(records, { now, ttl: ttlFeedOnly });
      return { warnings, fetchedAt, source: 'mms-cap', errors };
    } catch (err) {
      errors.push(errorOf(urls.capFeed, err));
    }
  }

  const byKey = new Map();
  let pagesRead = 0;
  for (const url of urls.pages || []) {
    try {
      const page = await getText(fetchImpl, url, timeoutMs);
      const found = parseMmsWarnings(page.text, { contentType: page.contentType, sourceUrl: url, now });
      pagesRead += 1;
      for (const w of found) if (!byKey.has(keyOf(w))) byKey.set(keyOf(w), w);
    } catch (err) {
      errors.push(errorOf(url, err));
    }
  }
  if (pagesRead > 0) {
    const warnings = [...byKey.values()].sort((a, b) => a.id.localeCompare(b.id));
    return { warnings, fetchedAt, source: 'mms-html', errors };
  }
  return { warnings: [], fetchedAt, source: null, errors };
}

/**
 * What changed between two lists of active warnings. Warnings are matched by
 * kind and area (one of each is in force at a time), so an upgrade is a change
 * even if the id moved. A cyclone 'termination' ends the class warning it
 * follows and is not itself pushed as a new warning.
 *  started: warnings to push as new
 *  changed: warnings whose level moved, with previousLevel and previousId
 *  ended:   previous warnings to send a CAP Cancel for
 */
export function diffWarnings(previous = [], current = []) {
  const live = (w) => w && w.active !== false && w.level !== 'termination';
  const prev = new Map(previous.filter(live).map((w) => [keyOf(w), w]));
  const cur = new Map(current.filter(live).map((w) => [keyOf(w), w]));
  const started = [];
  const changed = [];
  const ended = [];
  for (const [key, w] of cur) {
    const before = prev.get(key);
    if (!before) started.push(w);
    else if (before.level !== w.level) changed.push({ ...w, previousLevel: before.level, previousId: before.id });
  }
  for (const [key, w] of prev) if (!cur.has(key)) ended.push(w);
  return { started, changed, ended };
}
