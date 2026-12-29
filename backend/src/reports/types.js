// Report types drivers can send, their lifetimes and input validation.
//
// Lifetimes are the time a report stays on the map with no votes. A "still
// there" vote pushes the end time out again (see lifecycle.js), so a long jam
// that drivers keep confirming stays visible, and a pothole nobody confirms
// fades out on its own.
import { isValidPoint } from '../lib/geo.js';
import { toMs, muTime, MINUTE, HOUR } from '../lib/time.js';

const t = (en, fr) => Object.freeze({ en, fr });

/**
 * directional: the report applies to one side of the road, so the app shows it
 * only to drivers going the same way and duplicates merge only in the same
 * direction. A broken traffic light or a flooded road affects everyone.
 *
 * routingSubtypes: subtypes that close the road for routing (see
 * affectsRouting). Everything else is a warning only.
 */
export const REPORT_TYPES = Object.freeze({
  jam: Object.freeze({
    subtypes: Object.freeze(['moderate', 'heavy', 'standstill']),
    lifeMs: 30 * MINUTE,
    directional: true,
    affectsRouting: false,
    routingSubtypes: Object.freeze([]),
    label: t('Traffic jam', 'Embouteillage'),
    subLabels: Object.freeze({
      moderate: t('Slow traffic', 'Circulation ralentie'),
      heavy: t('Heavy traffic jam', 'Embouteillage important'),
      standstill: t('Traffic at a standstill', 'Circulation à l’arrêt'),
    }),
  }),
  police: Object.freeze({
    subtypes: Object.freeze(['visible']),
    lifeMs: 60 * MINUTE,
    directional: true,
    affectsRouting: false,
    routingSubtypes: Object.freeze([]),
    label: t('Police', 'Police'),
    subLabels: Object.freeze({
      visible: t('Police on the road', 'Présence policière'),
    }),
  }),
  accident: Object.freeze({
    subtypes: Object.freeze(['minor', 'major']),
    lifeMs: 90 * MINUTE,
    directional: true,
    affectsRouting: false,
    routingSubtypes: Object.freeze([]),
    label: t('Accident', 'Accident'),
    subLabels: Object.freeze({
      minor: t('Minor accident', 'Accident léger'),
      major: t('Major accident', 'Accident grave'),
    }),
  }),
  hazard: Object.freeze({
    subtypes: Object.freeze(['object', 'pothole', 'stopped_vehicle', 'animal', 'oil', 'roadworks']),
    lifeMs: 2 * HOUR,
    directional: true,
    affectsRouting: false,
    routingSubtypes: Object.freeze([]),
    label: t('Hazard', 'Danger'),
    subLabels: Object.freeze({
      object: t('Object on the road', 'Objet sur la chaussée'),
      pothole: t('Pothole', 'Nid-de-poule'),
      stopped_vehicle: t('Vehicle stopped on the road', 'Véhicule arrêté sur la chaussée'),
      animal: t('Animal on the road', 'Animal sur la chaussée'),
      oil: t('Oil on the road', 'Huile sur la chaussée'),
      roadworks: t('Roadworks', 'Travaux sur la route'),
    }),
  }),
  flood: Object.freeze({
    subtypes: Object.freeze(['passable', 'impassable']),
    lifeMs: 3 * HOUR,
    directional: false,
    affectsRouting: true,
    routingSubtypes: Object.freeze(['impassable']),
    label: t('Flooded road', 'Route inondée'),
    subLabels: Object.freeze({
      passable: t('Flooded road, passable with care', 'Route inondée, praticable avec prudence'),
      impassable: t('Flooded road, impassable', 'Route inondée, impraticable'),
    }),
  }),
  closure: Object.freeze({
    subtypes: Object.freeze(['closed']),
    lifeMs: 6 * HOUR,
    directional: true,
    affectsRouting: true,
    routingSubtypes: Object.freeze(['closed']),
    label: t('Road closure', 'Fermeture de route'),
    subLabels: Object.freeze({
      closed: t('Road closed', 'Route fermée'),
    }),
  }),
  traffic_light: Object.freeze({
    subtypes: Object.freeze(['not_working']),
    lifeMs: 12 * HOUR,
    directional: false,
    affectsRouting: false,
    routingSubtypes: Object.freeze([]),
    label: t('Traffic lights', 'Feux de signalisation'),
    subLabels: Object.freeze({
      not_working: t('Traffic lights out of order', 'Feux de signalisation en panne'),
    }),
  }),
});

/** Votes can keep a report alive for at most this many lifetimes from creation. */
export const MAX_LIFE_FACTOR = 3;

/** A closure's `until` may be at most this far ahead; longer works go through admin closures. */
export const MAX_UNTIL_MS = 7 * 24 * HOUR;

/** Does this report close the road for routing? Closures, and floods marked impassable. */
export function affectsRouting(report) {
  const def = REPORT_TYPES[report?.type];
  return Boolean(def && def.routingSubtypes.includes(report.subtype));
}

const CLIENT_ID = /^[A-Za-z0-9_-]{8,64}$/;
const isObject = (v) => v != null && typeof v === 'object' && !Array.isArray(v);
const isNum = (v) => typeof v === 'number' && Number.isFinite(v);

/**
 * Validates a GPS fix: { lat, lng, accuracyM, speedKph?, at }.
 * Returns the normalised fix (at in ms) or null.
 */
export function validateFix(fix) {
  if (!isObject(fix)) return null;
  const { lat, lng, accuracyM, speedKph = null, at } = fix;
  if (!isNum(lat) || !isNum(lng) || !isValidPoint({ lat, lng })) return null;
  if (!isNum(accuracyM) || accuracyM < 0) return null;
  if (speedKph !== null && (!isNum(speedKph) || speedKph < 0)) return null;
  if (typeof at !== 'string' && !isNum(at)) return null;
  const atMs = toMs(at);
  if (!atMs) return null;
  return { lat, lng, accuracyM, speedKph, at: atMs };
}

/**
 * Validates the body of POST /v1/reports. Location plausibility (area, distance
 * to the fix, fix age) is checked separately in abuse.js.
 *
 * Types with a single subtype (police, closure, traffic_light) accept a missing
 * subtype and fill it in.
 *
 * @returns { ok: true, value } | { ok: false, error }
 */
export function validateReportInput(body, now) {
  if (!isObject(body)) return { ok: false, error: 'invalid_type' };
  const def = Object.hasOwn(REPORT_TYPES, body.type) ? REPORT_TYPES[body.type] : null;
  if (!def) return { ok: false, error: 'invalid_type' };

  let subtype = body.subtype;
  if (subtype == null && def.subtypes.length === 1) subtype = def.subtypes[0];
  if (!def.subtypes.includes(subtype)) return { ok: false, error: 'invalid_subtype' };

  const { lat, lng } = body;
  if (!isNum(lat) || !isNum(lng) || !isValidPoint({ lat, lng })) return { ok: false, error: 'invalid_location' };

  let heading = body.heading ?? null;
  if (heading !== null) {
    if (!isNum(heading) || heading < 0 || heading > 360) return { ok: false, error: 'invalid_heading' };
    heading = heading % 360;
  }

  const fix = validateFix(body.fix);
  if (!fix) return { ok: false, error: 'invalid_fix' };

  if (typeof body.clientId !== 'string' || !CLIENT_ID.test(body.clientId)) {
    return { ok: false, error: 'invalid_client_id' };
  }

  let until = null;
  if (body.until != null) {
    if (body.type !== 'closure' || typeof body.until !== 'string') return { ok: false, error: 'invalid_until' };
    until = toMs(body.until);
    if (!until || until <= now || until - now > MAX_UNTIL_MS) return { ok: false, error: 'invalid_until' };
  }

  return {
    ok: true,
    value: { type: body.type, subtype, lat, lng, heading, fix, clientId: body.clientId, until },
  };
}

// "18:00" in Mauritius Time, or "30/12 18:00" when the time is more than a day away.
function untilText(until, from) {
  const iso = muTime(until); // 2026-12-30T18:00:00+04:00
  const hm = iso.slice(11, 16);
  if (until - from <= 24 * HOUR) return { en: hm, fr: hm.replace(':', 'h') };
  const dm = `${iso.slice(8, 10)}/${iso.slice(5, 7)}`;
  return { en: `${dm} ${hm}`, fr: `${dm} à ${hm.replace(':', 'h')}` };
}

/** Bilingual one-line description of a report, e.g. { en: 'Heavy traffic jam', fr: 'Embouteillage important' }. */
export function reportText(report) {
  const def = REPORT_TYPES[report.type];
  if (!def) return { en: 'Road report', fr: 'Signalement routier' };
  const base = def.subLabels[report.subtype] ?? def.label;
  if (report.type === 'closure' && report.until) {
    const u = untilText(report.until, report.createdAt ?? report.until);
    return { en: `${base.en} until ${u.en}`, fr: `${base.fr} jusqu’à ${u.fr}` };
  }
  return { en: base.en, fr: base.fr };
}
