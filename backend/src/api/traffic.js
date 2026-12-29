// Traffic intake and the Routing team's internal routes. See docs/privacy.md.
//
// POST /v1/probes is authenticated by App Check alone. The Authorization
// header is never read on this route, so probes cannot be tied to an account
// even by mistake.
import { encode, withNeighbours, AREA_PRECISION } from '../lib/geohash.js';
import { isActive } from '../reports/lifecycle.js';
import { validateProbeBody } from '../traffic/probes.js';
import { validateSegmentSpeeds } from '../traffic/speeds.js';
import { fail, json, readJson } from './http.js';
import { accountCache, reassess } from './service.js';

export const MAX_INTERNAL_LIMIT = 500;
export const MAX_RESCORE = 200; // jam reports re-scored per speeds post

const opaqueId = () => {
  const b = crypto.getRandomValues(new Uint8Array(12));
  return 'b_' + [...b].map((x) => x.toString(16).padStart(2, '0')).join('');
};

export async function postProbes(req, c) {
  await c.auth.appCheck(req);
  c.limits.check('ipProbe', `p:${c.ip}`, c.now);
  const v = validateProbeBody(await readJson(req), c.now);
  if (!v.ok) throw fail(400, v.error);
  const { kept, dropped } = await c.trips.add(v.value.trip, v.value.points, { end: v.value.end });
  return json({ ok: true, kept, dropped }, 202);
}

export async function takeProbes(req, c) {
  await c.auth.internal(req);
  const raw = c.url.searchParams.get('limit');
  const limit = raw == null ? MAX_INTERNAL_LIMIT : Number(raw);
  if (!Number.isInteger(limit) || limit < 1 || limit > MAX_INTERNAL_LIMIT) throw fail(400, 'invalid_limit');
  const batches = await c.store.takeProbeBatches({ before: c.now + 1, limit });
  // A fresh id per hand-out: nothing in the response matches anything stored.
  return json({ batches: batches.map((b) => ({ trip: opaqueId(), points: b.points })) });
}

export async function postSegmentSpeeds(req, c) {
  await c.auth.internal(req);
  const v = validateSegmentSpeeds(await readJson(req));
  if (!v.ok) throw fail(400, v.error);
  const { at, speeds } = v.value;
  const stored = await c.store.putSegmentSpeeds(speeds, at);

  // Live speeds back or contradict jam reports nearby: score them again.
  const cells = new Set();
  for (const s of speeds) if (s.at) for (const n of withNeighbours(encode(s.at.lat, s.at.lng, AREA_PRECISION))) cells.add(n);
  let rescored = 0;
  if (cells.size) {
    const accounts = accountCache(c.store, c.now);
    const jams = (await c.store.reportsInCells([...cells], { since: c.now - 3 * 3600_000 })).filter(
      (r) => r.type === 'jam' && isActive(r, c.now),
    );
    for (const r of jams.slice(0, MAX_RESCORE)) {
      await reassess(c, r, c.now, { account: accounts });
      rescored++;
    }
  }
  return json({ ok: true, stored, skipped: v.skipped, rescored });
}
