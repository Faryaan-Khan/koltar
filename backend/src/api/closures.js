// GET /v1/closures.geojson: areas routing must avoid, as GeoJSON Polygons
// that the Routing team passes to Valhalla as exclude_polygons.
//
// Sources: routable reports (closures, impassable floods that passed the
// evidence gate in score.js) and admin closures. To keep route requests
// light, boxes that touch or overlap are merged when their union is close to
// a rectangle, report boxes inside an admin closure are dropped, and at most
// 50 polygons are returned, worst first.
import { muTime } from '../lib/time.js';
import { boxAround } from './service.js';

export const REPORT_BOX_M = 60; // half-size of the box around a reported point
export const MAX_CLOSURES = 50;
// Two boxes merge when their bounding box is at most this many times their
// combined area, so a straight run of closures along a road becomes one
// rectangle but two boxes touching only at a corner stay apart.
export const MERGE_SLACK = 1.25;

// Worst first: an admin closure is authoritative, an impassable flood is
// dangerous, a closure report is an inconvenience.
const RANK = { admin: 3, flood: 2, closure: 1 };

const area = (b) => (b.north - b.south) * (b.east - b.west);
const touches = (a, b) => a.west <= b.east && b.west <= a.east && a.south <= b.north && b.south <= a.north;
const envelope = (a, b) => ({
  south: Math.min(a.south, b.south),
  west: Math.min(a.west, b.west),
  north: Math.max(a.north, b.north),
  east: Math.max(a.east, b.east),
});

/** Ray casting; `ring` is GeoJSON [[lng, lat], ...]. */
export function pointInRing(lng, lat, ring) {
  let inside = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [xi, yi] = ring[i];
    const [xj, yj] = ring[j];
    if (yi > lat !== yj > lat && lng < ((xj - xi) * (lat - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

const boxInRing = (b, ring) =>
  [
    [b.west, b.south],
    [b.east, b.south],
    [b.east, b.north],
    [b.west, b.north],
  ].every(([x, y]) => pointInRing(x, y, ring));

const boxRing = (b) => [
  [b.west, b.south],
  [b.east, b.south],
  [b.east, b.north],
  [b.west, b.north],
  [b.west, b.south],
];

const worse = (a, b) => b.rank - a.rank || b.confidence - a.confidence || String(a.id).localeCompare(String(b.id));

/** Merges touching report boxes in place (greedy, until nothing changes). */
function mergeBoxes(items) {
  let changed = true;
  while (changed) {
    changed = false;
    outer: for (let i = 0; i < items.length; i++) {
      for (let j = i + 1; j < items.length; j++) {
        const a = items[i];
        const b = items[j];
        if (!touches(a.box, b.box)) continue;
        const env = envelope(a.box, b.box);
        if (area(env) > MERGE_SLACK * (area(a.box) + area(b.box))) continue;
        const lead = worse(a, b) <= 0 ? a : b;
        items[i] = {
          ...lead,
          box: env,
          until: a.until == null || b.until == null ? null : Math.max(a.until, b.until),
          count: a.count + b.count,
        };
        items.splice(j, 1);
        changed = true;
        break outer;
      }
    }
  }
  return items;
}

/**
 * @param reports   routable reports (store.routableReports)
 * @param closures  admin closures (store.activeAdminClosures)
 */
export function buildClosures(reports, closures, { now, max = MAX_CLOSURES } = {}) {
  const admin = closures.map((c) => ({
    id: c.id,
    type: 'admin',
    rank: RANK.admin,
    confidence: 1,
    until: c.until,
    ring: c.polygon.coordinates[0],
    count: 1,
  }));
  const rings = admin.map((a) => a.ring);
  let boxes = reports
    .filter((r) => r.routable && r.expiresAt > now)
    .map((r) => ({
      id: r.id,
      type: r.type,
      rank: RANK[r.type] ?? 1,
      confidence: r.confidence ?? 0,
      until: r.until ?? r.expiresAt,
      box: boxAround(r, REPORT_BOX_M),
      count: 1,
    }))
    .filter((b) => !rings.some((ring) => boxInRing(b.box, ring)));
  boxes = mergeBoxes(boxes);

  const all = [...admin, ...boxes.map((b) => ({ ...b, ring: boxRing(b.box) }))].sort(worse).slice(0, max);
  return {
    type: 'FeatureCollection',
    features: all.map((f) => ({
      type: 'Feature',
      geometry: { type: 'Polygon', coordinates: [f.ring] },
      properties: { id: f.id, type: f.type, until: f.until == null ? null : muTime(f.until), ...(f.count > 1 ? { count: f.count } : {}) },
    })),
  };
}
