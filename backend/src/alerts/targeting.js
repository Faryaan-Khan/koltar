// Who gets a push for a road report or an official warning.
//
// Devices subscribe to FCM topics, so the server never needs to know where a
// device is when it sends:
//   cell_<gh6>_<lang>   street-level reports, one topic per geohash-6 cell
//                       (about 1.15 km × 0.61 km here) around home and the route
//   area_<area>_<lang>  official warnings, everyone in Mauritius or Rodrigues
// The language suffix lets one send carry the right text for each device
// without a device registry lookup.
//
// FCM accepts at most 5 topics in one condition, so a report covering 20
// cells becomes 4 sends per language.
import { AREAS, areaOf } from '../lib/geo.js';
import { cellsCoveringCircle, bounds, encode, center, ALERT_PRECISION } from '../lib/geohash.js';
import { toMs, muTime, frTime } from '../lib/time.js';

export const LANGS = Object.freeze(['en', 'fr']);
export const FCM_CONDITION_MAX_TOPICS = 5;
export const MAX_DEVICE_CELLS = 30;

/**
 * Push radius per report type, in metres. Larger radius means drivers further
 * away hear about it; the cost is more people notified about a road they may
 * not take.
 */
export const ALERT_RADIUS_M = Object.freeze({
  accident: 1500, // drivers need time to pick another road before the queue reaches them
  closure: 1500, // same: a detour has to start before the last junction
  jam: 800, // only worth knowing when it is close to the driver's next turns
  police: 500, // matters only on the road itself
  hazard: 800, // object or pothole: warn a minute or so ahead in town traffic
  flood: 2000, // low roads flood together in heavy rain; nearby routes are likely hit too
  traffic_light: 600, // affects the junction and its approach roads only
  camera: 500, // a mobile speed check, like police, matters only on the road itself
});

const DEFAULT_RADIUS_M = 800;

export const radiusFor = (type) => ALERT_RADIUS_M[type] ?? DEFAULT_RADIUS_M;

/** Sorted geohash-6 cells that intersect the report's alert circle. */
export function cellsForReport(report) {
  if (!Number.isFinite(report?.lat) || !Number.isFinite(report?.lng)) throw new Error('Report has no position');
  return cellsCoveringCircle(report.lat, report.lng, radiusFor(report.type) / 1000, ALERT_PRECISION);
}

const areaCellCache = new Map();

/**
 * Every geohash-6 cell whose box overlaps the warning's area (about 4,900 for
 * the main island). For map shading and for checking a device's cells
 * against a warning; pushes for warnings go to the single area topic.
 */
export function cellsForWarning(warning) {
  const area = warning?.area;
  const box = AREAS[area];
  if (!box) throw new Error(`Unknown area "${area}"`);
  if (!areaCellCache.has(area)) areaCellCache.set(area, cellsInBox(box));
  return [...areaCellCache.get(area)];
}

function cellsInBox(box) {
  const probe = bounds(encode(box.south, box.west, ALERT_PRECISION));
  const dLat = probe.north - probe.south;
  const dLng = probe.east - probe.west;
  const out = new Set();
  // Walk cell centres from the south-west cell; the last row and column are
  // clamped to the box edge so a sliver at the edge is not missed.
  for (let lat = probe.south + dLat / 2; lat < box.north + dLat; lat += dLat) {
    for (let lng = probe.west + dLng / 2; lng < box.east + dLng; lng += dLng) {
      out.add(encode(Math.min(lat, box.north), Math.min(lng, box.east), ALERT_PRECISION));
    }
  }
  return [...out].sort();
}

function assertLang(lang) {
  if (!LANGS.includes(lang)) throw new Error(`Unsupported language "${lang}"`);
}

/** cell_<gh6>, or cell_<gh6>_<lang> when a language is given. */
export function cellTopic(cell, lang) {
  if (!/^[0-9b-hjkmnp-z]{6}$/.test(cell)) throw new Error(`Invalid cell "${cell}"`);
  if (lang === undefined) return `cell_${cell}`;
  assertLang(lang);
  return `cell_${cell}_${lang}`;
}

/** area_mauritius | area_rodrigues, with a _<lang> suffix when a language is given. */
export function areaTopic(area, lang) {
  if (!AREAS[area]) throw new Error(`Unknown area "${area}"`);
  if (lang === undefined) return `area_${area}`;
  assertLang(lang);
  return `area_${area}_${lang}`;
}

/** Topics a device subscribes to for its cells and area, in its language. */
export function deviceTopics({ cells = [], area, lang }) {
  const topics = cells.map((c) => cellTopic(c, lang));
  if (area) topics.push(areaTopic(area, lang));
  return topics;
}

// The cells are around home or along the route, and the server cannot tell
// which, so the wording fits both. The French noun agrees with any title.
export const NOTICE = Object.freeze({
  en: (hm) => `Reported nearby, ${hm}`,
  fr: (hm) => `Signalement à proximité, ${frTime(hm)}`,
});

// 'HH:MM' in Mauritius Time.
const hhmm = (v) => muTime(v).slice(11, 16);

/** Push payload for a road report: { kind: 'report', id, title, body, expiresAt }. */
export function reportAlert(report) {
  const time = hhmm(report.createdAt);
  return {
    kind: 'report',
    id: report.id,
    title: { en: report.text?.en ?? '', fr: report.text?.fr ?? '' },
    body: { en: NOTICE.en(time), fr: NOTICE.fr(time) },
    expiresAt: report.expiresAt ?? null,
  };
}

/** Push payload for an official warning: { kind: 'warning', id, title, body, expiresAt }. */
export function warningAlert(warning) {
  return {
    kind: 'warning',
    id: warning.id,
    title: { en: warning.headline?.en ?? '', fr: warning.headline?.fr ?? '' },
    body: { en: warning.advice?.en ?? '', fr: warning.advice?.fr ?? '' },
    expiresAt: warning.expiresAt ?? null,
  };
}

// FCM drops a message that has waited longer than its TTL. Pushes that arrive
// after the incident has cleared do more harm than good.
const MAX_TTL_S = 6 * 3600;

function ttlSeconds(expiresAt, now) {
  if (!expiresAt) return MAX_TTL_S;
  const left = Math.floor((toMs(expiresAt) - now) / 1000);
  return Math.max(0, Math.min(MAX_TTL_S, left));
}

/**
 * FCM HTTP v1 request bodies for one alert.
 * @param alert  { kind, id, title: {en, fr}, body: {en, fr}, expiresAt? } (see reportAlert, warningAlert)
 * @param where  { cells?: [gh6], area?: 'mauritius' | 'rodrigues' }
 * @param opts   { now = Date.now() }
 * @returns      [{ message: { topic | condition, notification, data, android, apns } }]
 *               Empty when the alert has already expired.
 */
export function fcmMessages(alert, { cells = [], area } = {}, { now = Date.now() } = {}) {
  if (!alert?.kind || !alert?.id) throw new Error('Alert needs kind and id');
  const ttl = ttlSeconds(alert.expiresAt, now);
  if (ttl === 0) return [];
  const uniqueCells = [...new Set(cells)].sort();
  const out = [];
  for (const lang of LANGS) {
    const topics = uniqueCells.map((c) => cellTopic(c, lang));
    if (area) topics.push(areaTopic(area, lang));
    for (let i = 0; i < topics.length; i += FCM_CONDITION_MAX_TOPICS) {
      const group = topics.slice(i, i + FCM_CONDITION_MAX_TOPICS);
      const target = group.length === 1 ? { topic: group[0] } : { condition: group.map((t) => `'${t}' in topics`).join(' || ') };
      out.push({
        message: {
          ...target,
          notification: { title: alert.title?.[lang] ?? '', body: alert.body?.[lang] ?? '' },
          data: { kind: String(alert.kind), id: String(alert.id) },
          android: {
            priority: alert.kind === 'warning' ? 'high' : 'normal',
            ttl: `${ttl}s`,
            // Same tag: a device in two of the conditions shows one notification.
            notification: { tag: String(alert.id) },
          },
          apns: {
            headers: { 'apns-collapse-id': String(alert.id).slice(0, 64), 'apns-expiration': String(Math.floor(now / 1000) + ttl) },
          },
        },
      });
    }
  }
  return out;
}

const CELL_RE = /^[0-9b-hjkmnp-z]{6}$/;

const overlapsArea = (cell) => {
  const b = bounds(cell);
  return Object.values(AREAS).some((a) => b.south <= a.north && b.north >= a.south && b.west <= a.east && b.east >= a.west);
};

/**
 * Validates the `cells` of POST /v1/devices.
 * Returns { ok: true, cells: [sorted, unique], area } or { ok: false, error, cell? }.
 * `area` is the service area of the first cell, for the device's area topic.
 */
export function deviceCells(cells) {
  if (!Array.isArray(cells)) return { ok: false, error: 'cells_not_array' };
  const unique = [...new Set(cells.map((c) => (typeof c === 'string' ? c.toLowerCase() : c)))];
  if (unique.length > MAX_DEVICE_CELLS) return { ok: false, error: 'too_many_cells' };
  for (const c of unique) {
    if (typeof c !== 'string' || !CELL_RE.test(c)) return { ok: false, error: 'invalid_cell', cell: String(c) };
    if (!overlapsArea(c)) return { ok: false, error: 'cell_outside_service_area', cell: c };
  }
  const sorted = unique.sort();
  return { ok: true, cells: sorted, area: sorted.length ? nearestArea(sorted[0]) : null };
}

function nearestArea(cell) {
  const c = center(cell);
  const inside = areaOf(c);
  if (inside) return inside;
  // Edge cell whose centre is just outside the box: pick the closer island.
  return Math.abs(c.lng - 57.5) < Math.abs(c.lng - 63.4) ? 'mauritius' : 'rodrigues';
}
