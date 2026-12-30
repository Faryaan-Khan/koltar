// Report types drivers can send, their lifetimes and input validation.
//
// Lifetimes are the time a report stays on the map with no votes. A "still
// there" vote pushes the end time out again (see lifecycle.js), so a long jam
// that drivers keep confirming stays visible, and a pothole nobody confirms
// fades out on its own.
import { isValidPoint } from '../lib/geo.js';
import { toMs, muTime, frTime, MINUTE, HOUR } from '../lib/time.js';

const t = (en, fr) => Object.freeze({ en, fr });
const DAY = 24 * HOUR;

/**
 * directional: the report applies to one side of the road, so the app shows it
 * only to drivers going the same way and duplicates merge only in the same
 * direction. A broken traffic light or a flooded road affects everyone.
 *
 * routingSubtypes: subtypes that close the road for routing (see
 * affectsRouting). Everything else is a warning only.
 *
 * subtype null: a report is sent on the first tap, before the driver picks a
 * subtype (the app lets them refine it for 60 s, PATCH /v1/reports/{id}).
 * Every type accepts it. It is shown with the type's own label and behaves
 * like `nullAs` where the type sets one, otherwise like no subtype at all: it
 * has the type's lifeMs, never needs confirmations and never closes the road
 * (a flood with no subtype is a warning, since only `impassable` reroutes).
 *
 * sides: values of `side` the type takes. A driver can report police, an
 *   accident or a closure on the other carriageway (`other_side`); the report
 *   then applies to the opposite direction (effectiveHeading). A closure can
 *   also be `both`: the road is shut in both directions, so the report has no
 *   direction at all. Default `my_side`. Other types refuse `side`
 *   (invalid_side).
 *
 * sideLabels: text for a side where it changes the wording (a closure in both
 *   directions), used by reportText in place of the subtype's label.
 *
 * nullAs: the subtype a null subtype behaves as (see kindOf). Types with one
 *   subtype behave as that one; a camera behaves as `mobile`, since only a
 *   fixed camera has the confirmation gate and the 30-day life.
 *
 * Optional, per subtype:
 *   subLifeMs       lifetime when it differs from the type's lifeMs
 *   showAfter       distinct confirmations from established accounts needed
 *                   before the report appears in public views (see
 *                   lifecycle.isPublic); 0 when not listed
 *   distinctSubtypes  subtypes are different things, not degrees of one
 *                   thing, so reports only merge or corroborate within the
 *                   same subtype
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
    nullAs: 'visible',
    sides: Object.freeze(['my_side', 'other_side']),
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
    sides: Object.freeze(['my_side', 'other_side']),
    label: t('Accident', 'Accident'),
    subLabels: Object.freeze({
      minor: t('Minor accident', 'Accident léger'),
      major: t('Major accident', 'Accident grave'),
    }),
  }),
  hazard: Object.freeze({
    subtypes: Object.freeze(['object', 'pothole', 'stopped_vehicle', 'animal', 'oil', 'roadworks', 'fog', 'slippery', 'blocked_lane']),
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
      fog: t('Fog', 'Brouillard'),
      slippery: t('Slippery road', 'Chaussée glissante'),
      blocked_lane: t('Lane blocked', 'Voie bloquée'),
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
    nullAs: 'closed',
    sides: Object.freeze(['my_side', 'other_side', 'both']),
    label: t('Road closure', 'Fermeture de route'),
    subLabels: Object.freeze({
      closed: t('Road closed', 'Route fermée'),
    }),
    sideLabels: Object.freeze({
      both: t('Road closed in both directions', 'Route fermée dans les deux sens'),
    }),
  }),
  traffic_light: Object.freeze({
    subtypes: Object.freeze(['not_working']),
    lifeMs: 12 * HOUR,
    directional: false,
    affectsRouting: false,
    routingSubtypes: Object.freeze([]),
    nullAs: 'not_working',
    label: t('Traffic lights', 'Feux de signalisation'),
    subLabels: Object.freeze({
      not_working: t('Traffic lights out of order', 'Feux de signalisation en panne'),
    }),
  }),
  // A fixed camera stays where it is for months, so it lives 30 days and is
  // kept alive by drivers passing it. A wrong one would sit on the map that
  // long, so it is shown only once three established accounts have confirmed
  // it. A mobile speed check moves within hours, like a police check.
  camera: Object.freeze({
    subtypes: Object.freeze(['fixed', 'mobile']),
    lifeMs: 2 * HOUR,
    subLifeMs: Object.freeze({ fixed: 30 * DAY }),
    showAfter: Object.freeze({ fixed: 3 }),
    distinctSubtypes: true,
    nullAs: 'mobile',
    directional: true,
    affectsRouting: false,
    routingSubtypes: Object.freeze([]),
    label: t('Speed camera', 'Radar'),
    subLabels: Object.freeze({
      fixed: t('Speed camera', 'Radar fixe'),
      mobile: t('Mobile speed check', 'Contrôle de vitesse mobile'),
    }),
  }),
});

/**
 * The subtype a report behaves as: its own, or for a null subtype the type's
 * `nullAs` (null when the type has none). Lifetimes, the confirmation gate,
 * duplicate matching and routing go by this; text goes by the stored subtype.
 */
export function kindOf({ type, subtype }) {
  return subtype ?? REPORT_TYPES[type]?.nullAs ?? null;
}

/** Lifetime of a report (or input) with no votes: per subtype where set, else the type's. */
export function lifeOf(report) {
  const def = REPORT_TYPES[report.type];
  if (!def) throw new Error(`Unknown report type "${report.type}"`);
  return def.subLifeMs?.[kindOf(report)] ?? def.lifeMs;
}

/** Established confirmations a report needs before public views show it (0 for most). */
export function confirmationsToShow(report) {
  return REPORT_TYPES[report.type]?.showAfter?.[kindOf(report)] ?? 0;
}

/** Can reports `a` and `b` be the same thing? Same type, and same subtype where subtypes are distinct. */
export function sameKind(a, b) {
  if (a.type !== b.type) return false;
  return !REPORT_TYPES[a.type]?.distinctSubtypes || kindOf(a) === kindOf(b);
}

/** Votes can keep a report alive for at most this many lifetimes from creation. */
export const MAX_LIFE_FACTOR = 3;

/** A closure's `until` may be at most this far ahead; longer works go through admin closures. */
export const MAX_UNTIL_MS = 7 * 24 * HOUR;

/** Does this report close the road for routing? Closures, and floods marked impassable. */
export function affectsRouting(report) {
  const def = REPORT_TYPES[report?.type];
  return Boolean(def && def.routingSubtypes.includes(kindOf(report)));
}

/** Does this type take `side` (police, accident, closure)? */
export const hasSide = (type) => Boolean(REPORT_TYPES[type]?.sides);

/** Is `side` one the type takes? */
export const isSideOf = (type, side) => Boolean(REPORT_TYPES[type]?.sides?.includes(side));

/**
 * Direction of travel the report applies to: the reporter's heading, turned
 * round for a report on the other carriageway. null when the heading is
 * unknown, or for a closure in both directions, which applies to every
 * direction: direction checks (duplicates, corroboration, along-route) treat
 * null as matching any heading.
 */
export function effectiveHeading(report) {
  if (report?.heading == null || report.side === 'both') return null;
  return report.side === 'other_side' ? (report.heading + 180) % 360 : report.heading;
}

/** Is `subtype` allowed for `type`: one of its subtypes, or null (not chosen yet)? */
export const isSubtypeOf = (type, subtype) => subtype === null || Boolean(REPORT_TYPES[type]?.subtypes.includes(subtype));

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
 * `subtype` is optional for every type: missing or null is stored as null
 * (see REPORT_TYPES on how such a report behaves).
 *
 * @returns { ok: true, value } | { ok: false, error }
 */
export function validateReportInput(body, now) {
  if (!isObject(body)) return { ok: false, error: 'invalid_type' };
  const def = Object.hasOwn(REPORT_TYPES, body.type) ? REPORT_TYPES[body.type] : null;
  if (!def) return { ok: false, error: 'invalid_type' };

  const subtype = body.subtype ?? null;
  if (!isSubtypeOf(body.type, subtype)) return { ok: false, error: 'invalid_subtype' };

  const { lat, lng } = body;
  if (!isNum(lat) || !isNum(lng) || !isValidPoint({ lat, lng })) return { ok: false, error: 'invalid_location' };

  let heading = body.heading ?? null;
  if (heading !== null) {
    if (!isNum(heading) || heading < 0 || heading > 360) return { ok: false, error: 'invalid_heading' };
    heading = heading % 360;
  }

  // Police, accidents and closures default to the reporter's own side; other types take no side.
  let side = body.side ?? null;
  if (side !== null && !isSideOf(body.type, side)) return { ok: false, error: 'invalid_side' };
  if (hasSide(body.type)) side ??= 'my_side';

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
    value: { type: body.type, subtype, lat, lng, heading, side, fix, clientId: body.clientId, until },
  };
}

/**
 * Validates the body of PATCH /v1/reports/{id} against the stored report:
 * `{ subtype?, side? }`, at least one of them. `subtype` must be one of the
 * type's (a chosen subtype cannot be taken back to null); `side` follows the
 * same rules as on POST, and null means the default. A field left out keeps
 * the report's current value.
 *
 * @returns { ok: true, value: { subtype, side } } | { ok: false, error }
 */
export function validateRefinement(report, body) {
  if (!isObject(body) || (!Object.hasOwn(body, 'subtype') && !Object.hasOwn(body, 'side'))) {
    return { ok: false, error: 'invalid_subtype' };
  }
  let subtype = report.subtype ?? null;
  if (Object.hasOwn(body, 'subtype')) {
    if (body.subtype === null || !isSubtypeOf(report.type, body.subtype)) return { ok: false, error: 'invalid_subtype' };
    subtype = body.subtype;
  }
  let side = report.side ?? (hasSide(report.type) ? 'my_side' : null);
  if (Object.hasOwn(body, 'side')) {
    if (body.side !== null && !isSideOf(report.type, body.side)) return { ok: false, error: 'invalid_side' };
    side = body.side ?? (hasSide(report.type) ? 'my_side' : null);
  }
  return { ok: true, value: { subtype, side } };
}

// "18:00" in Mauritius Time, or "18:00 on 30/12" when the time is more than a
// day away. `date` tells reportText to write "jusqu’au" rather than "jusqu’à".
function untilText(until, from) {
  const iso = muTime(until); // 2026-12-30T18:00:00+04:00
  const hm = iso.slice(11, 16);
  if (until - from <= 24 * HOUR) return { en: hm, fr: frTime(hm), date: false };
  const dm = `${iso.slice(8, 10)}/${iso.slice(5, 7)}`;
  return { en: `${hm} on ${dm}`, fr: `${dm} à ${frTime(hm)}`, date: true };
}

/**
 * Bilingual one-line description of a report, e.g. { en: 'Heavy traffic jam', fr: 'Embouteillage important' };
 * the type's own label when the subtype is null ({ en: 'Traffic jam', fr: 'Embouteillage' }).
 * A side with its own label replaces both ({ en: 'Road closed in both directions', ... }); a
 * one-way closure reads "Road closed", since the map and the route already say which way.
 */
export function reportText(report) {
  const def = REPORT_TYPES[report.type];
  if (!def) return { en: 'Road report', fr: 'Signalement routier' };
  const base = def.sideLabels?.[report.side] ?? def.subLabels[report.subtype] ?? def.label;
  if (report.type === 'closure' && report.until) {
    const u = untilText(report.until, report.createdAt ?? report.until);
    return { en: `${base.en} until ${u.en}`, fr: `${base.fr} ${u.date ? 'jusqu’au' : 'jusqu’à'} ${u.fr}` };
  }
  return { en: base.en, fr: base.fr };
}
