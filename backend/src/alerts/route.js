// Reports along a planned route.
//
// The routing engine (Valhalla) returns the route shape as an encoded
// polyline with 6 decimal places. We decode it, project it onto a flat local
// plane (equirectangular around the route's mean latitude: the error is well
// under a metre over the 65 km length of Mauritius) and measure each report's
// distance to the nearest route segment.
import { encode, ALERT_PRECISION } from '../lib/geohash.js';
import { headingDiff } from '../lib/geo.js';
import { toMs } from '../lib/time.js';
import { effectiveHeading } from '../reports/types.js';

const EARTH_RADIUS_M = 6_371_000;
const RAD = Math.PI / 180;

// ---------------------------------------------------------------------------
// Polyline (precision 6)
// ---------------------------------------------------------------------------

/** Decodes an encoded polyline (precision 6 by default) into [{ lat, lng }]. */
export function decodePolyline6(str, precision = 6) {
  if (typeof str !== 'string') throw new Error('Polyline must be a string');
  const factor = 10 ** precision;
  const points = [];
  let i = 0;
  let lat = 0;
  let lng = 0;
  const next = () => {
    let result = 0;
    let shift = 0;
    let b;
    do {
      if (i >= str.length) throw new Error('Truncated polyline');
      b = str.charCodeAt(i++) - 63;
      if (b < 0 || b > 63) throw new Error('Invalid polyline character');
      result += (b & 0x1f) * 2 ** shift;
      shift += 5;
    } while (b >= 0x20);
    // Plain arithmetic instead of bit operations: precision-6 longitudes
    // need more than 31 bits once zig-zag encoded.
    return result % 2 === 1 ? -(result + 1) / 2 : result / 2;
  };
  while (i < str.length) {
    lat += next();
    lng += next();
    points.push({ lat: lat / factor, lng: lng / factor });
  }
  return points;
}

/** Encodes [{ lat, lng }] as a polyline (precision 6 by default). */
export function encodePolyline6(points, precision = 6) {
  const factor = 10 ** precision;
  let out = '';
  let prevLat = 0;
  let prevLng = 0;
  const put = (delta) => {
    let v = delta < 0 ? -delta * 2 - 1 : delta * 2;
    while (v >= 0x20) {
      out += String.fromCharCode((0x20 | (v % 0x20)) + 63);
      v = Math.floor(v / 0x20);
    }
    out += String.fromCharCode(v + 63);
  };
  for (const p of points) {
    const lat = Math.round(p.lat * factor);
    const lng = Math.round(p.lng * factor);
    put(lat - prevLat);
    put(lng - prevLng);
    prevLat = lat;
    prevLng = lng;
  }
  return out;
}

// ---------------------------------------------------------------------------
// Local projection and segments
// ---------------------------------------------------------------------------

function projector(points) {
  const lat0 = points.reduce((s, p) => s + p.lat, 0) / points.length;
  const lng0 = points[0].lng;
  const kx = Math.cos(lat0 * RAD) * RAD * EARTH_RADIUS_M;
  const ky = RAD * EARTH_RADIUS_M;
  return (p) => ({ x: (p.lng - lng0) * kx, y: (p.lat - lat0) * ky });
}

/** Segments with start offset along the route and compass bearing. Zero-length segments are dropped. */
function buildSegments(xy) {
  const segs = [];
  let along = 0;
  for (let i = 1; i < xy.length; i++) {
    const a = xy[i - 1];
    const b = xy[i];
    const dx = b.x - a.x;
    const dy = b.y - a.y;
    const len = Math.hypot(dx, dy);
    if (len === 0) continue;
    segs.push({ a, dx, dy, len, start: along, bearing: ((Math.atan2(dx, dy) / RAD) + 360) % 360 });
    along += len;
  }
  return segs;
}

/** Distance from p to a segment, and the offset of the closest point along it. */
function toSegment(p, s) {
  const t = Math.max(0, Math.min(1, ((p.x - s.a.x) * s.dx + (p.y - s.a.y) * s.dy) / (s.len * s.len)));
  const cx = s.a.x + t * s.dx;
  const cy = s.a.y + t * s.dy;
  return { dist: Math.hypot(p.x - cx, p.y - cy), along: s.start + t * s.len };
}

/**
 * Spatial grid over the segments, so each report only looks at the segments
 * near it instead of all of them.
 */
function segmentGrid(segs, size, pad) {
  const grid = new Map();
  for (let i = 0; i < segs.length; i++) {
    const s = segs[i];
    const x0 = Math.floor((Math.min(s.a.x, s.a.x + s.dx) - pad) / size);
    const x1 = Math.floor((Math.max(s.a.x, s.a.x + s.dx) + pad) / size);
    const y0 = Math.floor((Math.min(s.a.y, s.a.y + s.dy) - pad) / size);
    const y1 = Math.floor((Math.max(s.a.y, s.a.y + s.dy) + pad) / size);
    for (let gx = x0; gx <= x1; gx++) {
      for (let gy = y0; gy <= y1; gy++) {
        const k = `${gx}:${gy}`;
        const list = grid.get(k);
        if (list) list.push(i);
        else grid.set(k, [i]);
      }
    }
  }
  return (p) => grid.get(`${Math.floor(p.x / size)}:${Math.floor(p.y / size)}`) ?? [];
}

// ---------------------------------------------------------------------------
// Reports along the route
// ---------------------------------------------------------------------------

/** Types whose heading says nothing about which carriageway is affected. */
const UNDIRECTED = new Set(['flood', 'traffic_light']);
export const HEADING_TOLERANCE_DEG = 60;
export const MAX_BUFFER_M = 500;

// When the route passes the same place twice (a loop, or out and back on the
// same road), prefer the first pass among matches this close to the best one.
const SAME_PLACE_M = 10;

const isDirectional = (r) => Number.isFinite(effectiveHeading(r)) && !UNDIRECTED.has(r.type);

/**
 * Reports within `bufferM` of the route, nearest-first along it.
 * A report with a heading (other than floods and traffic lights) only matches a
 * segment going the same way, within 60°, so a jam on the other carriageway is
 * left out. The heading compared is the effective one: a report with
 * `side: 'other_side'` (police, accident, closure) applies to heading + 180,
 * and a closure with `side: 'both'` has none, so it matches either way.
 *
 * @param points   route as [{ lat, lng }] (decodePolyline6)
 * @param reports  public reports
 * @param opts     { bufferM = 60, now? }  with `now` (ms or ISO), expired reports are dropped
 * @returns        copies of the matching reports with `distanceAlongM` (whole metres)
 */
export function reportsAlongRoute(points, reports, { bufferM = 60, now } = {}) {
  if (!Array.isArray(points) || points.length < 2 || !Array.isArray(reports) || reports.length === 0) return [];
  const buffer = Math.min(Math.max(Number(bufferM) || 0, 0), MAX_BUFFER_M);
  const nowMs = now == null ? null : toMs(now);

  // Cheap prefilter on the route's bounding box plus the buffer.
  let south = Infinity;
  let north = -Infinity;
  let west = Infinity;
  let east = -Infinity;
  for (const p of points) {
    if (p.lat < south) south = p.lat;
    if (p.lat > north) north = p.lat;
    if (p.lng < west) west = p.lng;
    if (p.lng > east) east = p.lng;
  }
  const padLat = buffer / (RAD * EARTH_RADIUS_M);
  const padLng = padLat / Math.cos(((south + north) / 2) * RAD);
  const candidates = reports.filter(
    (r) =>
      r &&
      Number.isFinite(r.lat) &&
      Number.isFinite(r.lng) &&
      (r.status == null || r.status === 'published') &&
      (nowMs == null || !r.expiresAt || toMs(r.expiresAt) > nowMs) &&
      r.lat >= south - padLat &&
      r.lat <= north + padLat &&
      r.lng >= west - padLng &&
      r.lng <= east + padLng,
  );
  if (candidates.length === 0) return [];

  const project = projector(points);
  const segs = buildSegments(points.map(project));
  if (segs.length === 0) return [];
  const nearby = segmentGrid(segs, Math.max(4 * buffer, 200), buffer);

  const out = [];
  for (const r of candidates) {
    const p = project(r);
    const directional = isDirectional(r);
    let best = null;
    for (const i of nearby(p)) {
      const s = segs[i];
      const m = toSegment(p, s);
      if (m.dist > buffer) continue;
      if (directional && headingDiff(effectiveHeading(r), s.bearing) > HEADING_TOLERANCE_DEG) continue;
      if (
        !best ||
        m.dist < best.dist - SAME_PLACE_M ||
        (m.dist <= best.dist + SAME_PLACE_M && m.along < best.along)
      ) {
        best = m;
      }
    }
    if (best) out.push({ ...r, distanceAlongM: Math.round(best.along) });
  }
  return out.sort((a, b) => a.distanceAlongM - b.distanceAlongM || String(a.id).localeCompare(String(b.id)));
}

// ---------------------------------------------------------------------------
// Cells a route crosses
// ---------------------------------------------------------------------------

// Geohash-6 cells here are at least ~610 m on a side; sampling every 50 m
// catches every cell except a sliver clipped at a corner.
const SAMPLE_STEP_M = 50;

/**
 * Geohash-6 cells the route crosses, in the order the route enters them.
 * With more than `max`, an even sample that keeps the first and last cell.
 * `startM` skips the part of the route already driven, so the app can
 * re-subscribe to what is ahead as the trip goes on.
 */
export function routeCells(points, { max = 30, startM = 0 } = {}) {
  if (!Array.isArray(points) || points.length === 0) return [];
  const seen = new Set();
  const order = [];
  const add = (lat, lng) => {
    const c = encode(lat, lng, ALERT_PRECISION);
    if (!seen.has(c)) {
      seen.add(c);
      order.push(c);
    }
  };
  if (points.length === 1) {
    add(points[0].lat, points[0].lng);
  } else {
    const xy = points.map(projector(points));
    let along = 0;
    for (let i = 1; i < points.length; i++) {
      const a = points[i - 1];
      const b = points[i];
      const len = Math.hypot(xy[i].x - xy[i - 1].x, xy[i].y - xy[i - 1].y);
      const end = along + len;
      if (end >= startM && len > 0) {
        const from = Math.max(0, (startM - along) / len);
        const steps = Math.max(1, Math.ceil((len * (1 - from)) / SAMPLE_STEP_M));
        for (let k = 0; k <= steps; k++) {
          const t = from + ((1 - from) * k) / steps;
          add(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t);
        }
      }
      along = end;
    }
  }
  if (order.length <= max) return order;
  if (max <= 0) return [];
  if (max === 1) return [order[0]];
  const picked = [];
  for (let k = 0; k < max; k++) picked.push(order[Math.round((k * (order.length - 1)) / (max - 1))]);
  return picked;
}
