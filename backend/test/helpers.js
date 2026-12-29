// Shared fixtures for report tests. Real places on the road network.
export const PORT_LOUIS = { lat: -20.1609, lng: 57.5012 };
export const PHOENIX = { lat: -20.286, lng: 57.497 };
export const PAILLES_M1 = { lat: -20.188, lng: 57.489 };
export const RODRIGUES_PORT_MATHURIN = { lat: -19.6833, lng: 63.4167 };
export const REUNION = { lat: -21.1151, lng: 55.5364 };

export const NOW = Date.parse('2026-12-30T08:00:00+04:00');
export const iso = (ms) => new Date(ms).toISOString();

/** Moves a point north by `m` metres (east with `eastM`). */
export function offset(p, northM, eastM = 0) {
  const dLat = northM / 111_320;
  const dLng = eastM / (111_320 * Math.cos((p.lat * Math.PI) / 180));
  return { lat: p.lat + dLat, lng: p.lng + dLng };
}

export function body(over = {}) {
  const at = over.at ?? NOW - 2000;
  return {
    type: 'jam',
    subtype: 'heavy',
    lat: PAILLES_M1.lat,
    lng: PAILLES_M1.lng,
    heading: 180,
    fix: { lat: PAILLES_M1.lat + 0.0002, lng: PAILLES_M1.lng, accuracyM: 8, speedKph: 12, at: iso(at) },
    clientId: 'c_6f1c2a9e',
    until: null,
    ...over,
  };
}
