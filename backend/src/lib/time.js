// Mauritius Time is UTC+4 all year (no daylight saving since 2009).
export const MU_OFFSET_H = 4;

export const toMs = (v) => {
  if (v == null) return 0;
  if (typeof v === 'number') return v;
  if (v instanceof Date) return v.getTime();
  if (typeof v === 'string') return Date.parse(v) || 0;
  if (typeof v.toMillis === 'function') return v.toMillis();
  return 0;
};

/** ISO 8601 in Mauritius Time with an explicit offset and no fraction: 2026-12-30T08:15:00+04:00 */
export function muTime(v) {
  const local = new Date(toMs(v) + MU_OFFSET_H * 3600_000);
  return local.toISOString().replace(/\.\d{3}Z$/, '+04:00');
}

/** French clock time from 'HH:MM': '18:00' -> '18h00', as Mauritian papers print it. */
export const frTime = (hm) => hm.replace(':', 'h');

export const MINUTE = 60_000;
export const HOUR = 60 * MINUTE;
