const EARTH_RADIUS_KM = 6371;
const toRad = (deg) => (deg * Math.PI) / 180;
const toDeg = (rad) => (rad * 180) / Math.PI;

/** Great-circle distance between two {lat, lng} points in kilometres. */
export function haversineKm(a, b) {
  const dLat = toRad(b.lat - a.lat);
  const dLng = toRad(b.lng - a.lng);
  const h =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.sin(dLng / 2) ** 2;
  return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1, Math.sqrt(h)));
}

export const haversineM = (a, b) => haversineKm(a, b) * 1000;

/** Initial bearing from a to b in degrees, 0 = north, clockwise. */
export function bearingDeg(a, b) {
  const y = Math.sin(toRad(b.lng - a.lng)) * Math.cos(toRad(b.lat));
  const x =
    Math.cos(toRad(a.lat)) * Math.sin(toRad(b.lat)) -
    Math.sin(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.cos(toRad(b.lng - a.lng));
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}

/** Smallest angle between two headings, 0..180. */
export function headingDiff(a, b) {
  const d = Math.abs(((a - b) % 360) + 360) % 360;
  return d > 180 ? 360 - d : d;
}

/**
 * Service areas. The main island and Rodrigues have no road link, so a point
 * outside both boxes is never a road report.
 */
export const AREAS = Object.freeze({
  mauritius: { south: -20.53, west: 57.29, north: -19.97, east: 57.81 },
  rodrigues: { south: -19.78, west: 63.32, north: -19.66, east: 63.51 },
});

/** 'mauritius' | 'rodrigues' | null */
export function areaOf({ lat, lng }) {
  for (const [name, b] of Object.entries(AREAS)) {
    if (lat >= b.south && lat <= b.north && lng >= b.west && lng <= b.east) return name;
  }
  return null;
}

export const isValidPoint = (p) =>
  p != null && Number.isFinite(p.lat) && Number.isFinite(p.lng) && Math.abs(p.lat) <= 90 && Math.abs(p.lng) <= 180;
