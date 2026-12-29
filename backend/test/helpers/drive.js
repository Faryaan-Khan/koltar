// Synthetic drives on real Mauritius coordinates for traffic tests.
import { bearingDeg } from '../../src/lib/geo.js';

// Server clock used by the tests: 30 Dec 2026, 08:00 Mauritius Time.
export const NOW = Date.parse('2026-12-30T04:00:00Z');

export const PORT_LOUIS = { lat: -20.165, lng: 57.5 };
export const REDUIT = { lat: -20.235, lng: 57.495 };

/**
 * Points every `stepS` seconds along a straight line from `from` to `to`,
 * ending at `endS` (unix seconds). About 7.8 km for the default M1 leg.
 */
export function drive({ from = PORT_LOUIS, to = REDUIT, n = 95, stepS = 5, endS = Math.floor(NOW / 1000), speedKph = 60, accuracyM = 6 } = {}) {
  const heading = bearingDeg(from, to);
  const startS = endS - (n - 1) * stepS;
  return Array.from({ length: n }, (_, i) => {
    const f = i / (n - 1);
    return {
      lat: from.lat + (to.lat - from.lat) * f,
      lng: from.lng + (to.lng - from.lng) * f,
      t: startS + i * stepS,
      speedKph,
      heading,
      accuracyM,
    };
  });
}

export const tripId = () => crypto.randomUUID();
