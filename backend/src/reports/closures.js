// Areas routing must avoid, as GeoJSON for Valhalla `exclude_polygons`
// (GET /v1/closures.geojson).
//
// Every polygon in a route request costs the router time, so reports close to
// each other are merged into one box and the list is capped, worst first:
// admin closures, then road closures, then impassable floods; within a kind,
// higher confidence first, then the newest.
import { muTime, toMs } from '../lib/time.js';
import { affectsRouting } from './types.js';
import { isPublic } from './lifecycle.js';

export const MAX_FEATURES = 50;
// Half the side of the box around a report: wide enough to catch the road the
// driver was on (GPS error and a two-lane road), narrow enough to leave most
// side streets open.
export const BOX_HALF_WIDTH_M = 40;

const M_PER_DEG_LAT = 111_320;
const KIND_RANK = Object.freeze({ admin: 0, closure: 1, flood: 2 });

const floor6 = (x) => Number((Math.floor(x * 1e6) / 1e6).toFixed(6));
const ceil6 = (x) => Number((Math.ceil(x * 1e6) / 1e6).toFixed(6));
const round6 = (x) => Number(x.toFixed(6));

/** Axis-aligned box of `halfM` metres around a point: { w, s, e, n } in degrees. */
export function boxAround({ lat, lng }, halfM = BOX_HALF_WIDTH_M) {
  const dLat = halfM / M_PER_DEG_LAT;
  const dLng = halfM / (M_PER_DEG_LAT * Math.cos((lat * Math.PI) / 180));
  return { w: lng - dLng, s: lat - dLat, e: lng + dLng, n: lat + dLat };
}

/** Do two boxes overlap or touch? */
export const boxesTouch = (a, b) => a.w <= b.e && b.w <= a.e && a.s <= b.n && b.s <= a.n;

const unionBox = (a, b) => ({ w: Math.min(a.w, b.w), s: Math.min(a.s, b.s), e: Math.max(a.e, b.e), n: Math.max(a.n, b.n) });

/**
 * Merges touching or overlapping boxes into their bounding box until no two
 * touch. A merged box can reach boxes neither part touched, hence the loop.
 * Items: { box, members: [...] }. Returns new items.
 */
export function mergeBoxes(items) {
  let groups = items.map((it) => ({ box: it.box, members: [...it.members] }));
  for (;;) {
    let merged = false;
    const out = [];
    for (const g of groups) {
      const hit = out.find((o) => boxesTouch(o.box, g.box));
      if (hit) {
        hit.box = unionBox(hit.box, g.box);
        hit.members.push(...g.members);
        merged = true;
      } else {
        out.push(g);
      }
    }
    groups = out;
    if (!merged) return groups;
  }
}

/** Closed ring [lng, lat], counter-clockwise, rounded outwards to 6 decimals so it never shrinks. */
function boxRing({ w, s, e, n }) {
  const [W, S, E, N] = [floor6(w), floor6(s), ceil6(e), ceil6(n)];
  return [[W, S], [E, S], [E, N], [W, N], [W, S]];
}

const isPos = (p) => Array.isArray(p) && p.length >= 2 && Number.isFinite(p[0]) && Number.isFinite(p[1]);

/** Polygon rings from an admin closure: a GeoJSON Polygon geometry or its bare coordinates. Null if unusable. */
function adminRings(polygon) {
  const coords = polygon?.type === 'Polygon' ? polygon.coordinates : polygon;
  if (!Array.isArray(coords) || coords.length === 0) return null;
  const rings = [];
  for (const ring of coords) {
    if (!Array.isArray(ring) || !ring.every(isPos)) return null;
    const pts = ring.map(([lng, lat]) => [round6(lng), round6(lat)]);
    const [first] = pts;
    const last = pts[pts.length - 1];
    if (first[0] !== last[0] || first[1] !== last[1]) pts.push([first[0], first[1]]);
    if (pts.length < 4) return null;
    rings.push(pts);
  }
  return rings;
}

/** Admin closure in force at `now`: `from` (optional) reached, `until` (null = open-ended) not reached. */
function adminActive(c, now) {
  if (c?.from != null && toMs(c.from) > now) return false;
  if (c?.until != null && toMs(c.until) <= now) return false;
  return true;
}

/** Sort key, smaller is worse (shown first). */
const rankKey = (m) => [KIND_RANK[m.kind], -(m.confidence ?? 0), -(m.createdAt ?? 0), String(m.id)];
function compareKeys(a, b) {
  for (let i = 0; i < a.length; i++) {
    if (a[i] < b[i]) return -1;
    if (a[i] > b[i]) return 1;
  }
  return 0;
}
const worst = (members) => members.reduce((best, m) => (compareKeys(rankKey(m), rankKey(best)) < 0 ? m : best));
const latestEnd = (ends) => (ends.some((u) => u == null) ? null : Math.max(...ends));

/**
 * @param reports       stored reports; only public, routable (`routable: true`
 *                      from score.assess) closures and impassable floods count
 * @param adminClosures [{ id, polygon, from?, until?, createdAt? }], `polygon`
 *                      a GeoJSON Polygon geometry (or its coordinates) in
 *                      [lng, lat]; `until` null for open-ended works
 * @param now           ms
 * @param opts          { maxFeatures = 50, halfWidthM = 40 }
 * @returns GeoJSON FeatureCollection of Polygons with properties
 *          { id, type: 'admin' | 'closure' | 'flood', until, sources }:
 *          `id` and `type` are those of the worst source, `until` the latest
 *          end among the sources (null when open-ended), `sources` every id
 *          merged into the feature, worst first.
 */
export function closurePolygons(reports, adminClosures, now, { maxFeatures = MAX_FEATURES, halfWidthM = BOX_HALF_WIDTH_M } = {}) {
  const features = [];

  for (const c of adminClosures ?? []) {
    if (!c?.id || !adminActive(c, now)) continue;
    const rings = adminRings(c.polygon);
    if (!rings) continue;
    const m = { id: c.id, kind: 'admin', confidence: 1, createdAt: toMs(c.createdAt), end: c.until == null ? null : toMs(c.until) };
    features.push({ rank: rankKey(m), rings, worst: m, members: [m] });
  }

  const items = [];
  for (const r of reports ?? []) {
    if (!r || r.routable !== true || !affectsRouting(r) || !isPublic(r, now)) continue;
    if (!Number.isFinite(r.lat) || !Number.isFinite(r.lng)) continue;
    const m = { id: r.id, kind: r.type, confidence: r.confidence, createdAt: r.createdAt, end: r.expiresAt ?? null };
    items.push({ box: boxAround(r, halfWidthM), members: [m] });
  }
  for (const g of mergeBoxes(items)) {
    const w = worst(g.members);
    features.push({ rank: rankKey(w), rings: [boxRing(g.box)], worst: w, members: g.members });
  }

  features.sort((a, b) => compareKeys(a.rank, b.rank));
  return {
    type: 'FeatureCollection',
    features: features.slice(0, Math.max(0, maxFeatures)).map((f) => {
      const end = latestEnd(f.members.map((m) => m.end));
      const sources = [...f.members].sort((a, b) => compareKeys(rankKey(a), rankKey(b))).map((m) => m.id);
      return {
        type: 'Feature',
        geometry: { type: 'Polygon', coordinates: f.rings },
        properties: { id: f.worst.id, type: f.worst.kind, until: end == null ? null : muTime(end), sources },
      };
    }),
  };
}
