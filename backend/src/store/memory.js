// In-memory store for tests and local development. Same behaviour as the D1
// store; values are deep-copied in and out so callers cannot change stored
// data by mutating what they got back.
import { hourOf, sameTopics } from './store.js';

const copy = (v) => (v == null ? v : structuredClone(v));
const inBox = (p, b) => p.lat >= b.south && p.lat <= b.north && p.lng >= b.west && p.lng <= b.east;
const ENDABLE = new Set(['published', 'removed', 'rejected']);

export class MemoryStore {
  #reports = new Map();
  #idem = new Map();
  #votes = new Map(); // reportId -> Map(uid -> vote)
  #accounts = new Map();
  #warnings = new Map();
  #meta = new Map();
  #probes = new Map();
  #speeds = new Map(); // `${wayId}:${dir}:${hour}` -> row
  #devices = new Map();
  #closures = new Map();

  // Reports -----------------------------------------------------------------

  async putReport(report) {
    if (!report?.id) throw new Error('Report needs an id');
    this.#reports.set(report.id, copy(report));
  }

  async getReport(id) {
    return copy(this.#reports.get(id) ?? null);
  }

  async reportsInCells(cells, { since = 0 } = {}) {
    const set = new Set(cells);
    return [...this.#reports.values()].filter((r) => set.has(r.gh5) && r.createdAt >= since).map(copy);
  }

  async reportsInBox(box, { now }) {
    return [...this.#reports.values()]
      .filter((r) => r.status === 'published' && r.expiresAt > now && inBox(r, box))
      .sort((a, b) => b.createdAt - a.createdAt)
      .map(copy);
  }

  async activeReports({ area, now }) {
    return [...this.#reports.values()]
      .filter((r) => r.status === 'published' && r.expiresAt > now && (!area || r.area === area))
      .sort((a, b) => b.createdAt - a.createdAt)
      .map(copy);
  }

  async pendingReports({ now, limit = 100 }) {
    return [...this.#reports.values()]
      .filter((r) => r.status === 'pending' && r.expiresAt > now)
      .sort((a, b) => b.confidence - a.confidence || a.createdAt - b.createdAt)
      .slice(0, limit)
      .map(copy);
  }

  async routableReports({ now }) {
    return [...this.#reports.values()].filter((r) => r.status === 'published' && r.routable === true && r.expiresAt > now).map(copy);
  }

  async reportsToSettle({ now, limit = 500 }) {
    return [...this.#reports.values()]
      .filter((r) => (r.status === 'published' || r.status === 'pending') && r.expiresAt <= now && r.settledAt == null)
      .sort((a, b) => a.expiresAt - b.expiresAt)
      .slice(0, limit)
      .map(copy);
  }

  async endedReports({ since, now, limit = 200 }) {
    return [...this.#reports.values()]
      .filter((r) => r.publishedAt != null && ENDABLE.has(r.status) && r.expiresAt > since && r.expiresAt <= now)
      .sort((a, b) => b.expiresAt - a.expiresAt)
      .slice(0, limit)
      .map(copy);
  }

  async stripReportAccounts(before) {
    let n = 0;
    for (const r of this.#reports.values()) {
      if (r.createdAt >= before || (r.uid == null && r.clientId == null)) continue;
      r.uid = null;
      r.clientId = null;
      n++;
    }
    return n;
  }

  // Idempotency -------------------------------------------------------------

  async getIdempotency(uid, clientId) {
    return copy(this.#idem.get(`${uid}\n${clientId}`) ?? null);
  }

  async idempotencyForReport(uid, reportId) {
    return [...this.#idem.values()]
      .filter((r) => r.uid === uid && r.reportId === reportId)
      .sort((a, b) => a.at - b.at)
      .map(copy);
  }

  async putIdempotency(record) {
    this.#idem.set(`${record.uid}\n${record.clientId}`, copy({ voteAt: null, withdrawnAt: null, ...record }));
  }

  async purgeIdempotency(before) {
    let n = 0;
    for (const [k, r] of this.#idem) if (r.at < before && this.#idem.delete(k)) n++;
    return n;
  }

  // Votes -------------------------------------------------------------------

  async putVote(vote) {
    if (!this.#votes.has(vote.reportId)) this.#votes.set(vote.reportId, new Map());
    this.#votes.get(vote.reportId).set(vote.uid, copy({ contradicted: false, ...vote }));
  }

  async votesFor(reportId) {
    return [...(this.#votes.get(reportId)?.values() ?? [])].sort((a, b) => a.at - b.at).map(copy);
  }

  async deleteVote(reportId, uid) {
    const byUid = this.#votes.get(reportId);
    const had = byUid?.delete(uid) ?? false;
    if (byUid && !byUid.size) this.#votes.delete(reportId);
    return had;
  }

  async purgeVotes(before) {
    const out = [];
    for (const [reportId, byUid] of this.#votes) {
      for (const [uid, v] of byUid) {
        if (v.at >= before) continue;
        byUid.delete(uid);
        out.push(copy(v));
      }
      if (!byUid.size) this.#votes.delete(reportId);
    }
    return out.sort((a, b) => a.at - b.at);
  }

  // Accounts ----------------------------------------------------------------

  async getAccount(uid) {
    return copy(this.#accounts.get(uid) ?? null);
  }

  async putAccount(account) {
    if (!account?.uid) throw new Error('Account needs a uid');
    this.#accounts.set(account.uid, copy(account));
  }

  // Warnings ----------------------------------------------------------------

  async putWarning(warning) {
    this.#warnings.set(warning.id, copy(warning));
  }

  async getWarning(id) {
    return copy(this.#warnings.get(id) ?? null);
  }

  async activeWarnings(now) {
    return [...this.#warnings.values()]
      .filter((w) => w.active !== false && (w.expiresAt == null || w.expiresAt > now))
      .sort((a, b) => a.id.localeCompare(b.id))
      .map(copy);
  }

  async endedWarnings({ since }) {
    return [...this.#warnings.values()]
      .filter((w) => w.active === false && (w.endedAt ?? 0) >= since)
      .sort((a, b) => b.endedAt - a.endedAt)
      .map(copy);
  }

  // Meta --------------------------------------------------------------------

  async getMeta(key) {
    return copy(this.#meta.get(key) ?? null);
  }

  async putMeta(key, value) {
    this.#meta.set(key, copy(value));
  }

  // Probes ------------------------------------------------------------------

  async putProbeBatch(batch) {
    this.#probes.set(batch.id, copy(batch));
  }

  async takeProbeBatches({ before, limit = 500 }) {
    const out = [...this.#probes.values()]
      .filter((b) => b.receivedAt < before)
      .sort((a, b) => a.receivedAt - b.receivedAt)
      .slice(0, limit);
    for (const b of out) this.#probes.delete(b.id);
    return out;
  }

  async purgeProbes(before) {
    let n = 0;
    for (const [id, b] of this.#probes) if (b.receivedAt < before && this.#probes.delete(id)) n++;
    return n;
  }

  // Segment speeds ----------------------------------------------------------

  async putSegmentSpeeds(speeds, at) {
    let n = 0;
    for (const s of speeds) {
      const key = `${s.wayId}:${s.dir}:${hourOf(at)}`;
      const cur = this.#speeds.get(key);
      if (cur && cur.updatedAt > at) continue;
      this.#speeds.set(key, copy({ ...s, at: s.at ?? null, updatedAt: at }));
      n++;
    }
    return n;
  }

  async segmentSpeedsNear(box, { since = 0 } = {}) {
    const latest = new Map();
    for (const row of this.#speeds.values()) {
      if (!row.at || row.updatedAt < since || !inBox(row.at, box)) continue;
      const k = `${row.wayId}:${row.dir}`;
      if (!latest.has(k) || latest.get(k).updatedAt < row.updatedAt) latest.set(k, row);
    }
    return [...latest.values()].map(copy);
  }

  async purgeSegmentSpeeds(before) {
    let n = 0;
    for (const [k, row] of this.#speeds) if (row.updatedAt < before && this.#speeds.delete(k)) n++;
    return n;
  }

  // Devices -----------------------------------------------------------------

  async putDevice(device) {
    this.#devices.set(device.key, copy(device));
  }

  async getDevice(key) {
    return copy(this.#devices.get(key) ?? null);
  }

  async devicesToSync({ limit = 50 } = {}) {
    return [...this.#devices.values()]
      .filter((d) => !sameTopics(d.topics, d.subscribed))
      .sort((a, b) => a.updatedAt - b.updatedAt)
      .slice(0, limit)
      .map(copy);
  }

  async purgeDevices(before) {
    const out = [];
    for (const [k, d] of this.#devices) {
      if (d.updatedAt < before) {
        this.#devices.delete(k);
        out.push(copy(d));
      }
    }
    return out;
  }

  // Admin closures ----------------------------------------------------------

  async putAdminClosure(closure) {
    this.#closures.set(closure.id, copy(closure));
  }

  async getAdminClosure(id) {
    return copy(this.#closures.get(id) ?? null);
  }

  async deleteAdminClosure(id) {
    return this.#closures.delete(id);
  }

  async activeAdminClosures(now) {
    return [...this.#closures.values()].filter((c) => c.until > now).sort((a, b) => a.createdAt - b.createdAt).map(copy);
  }
}

export const createMemoryStore = () => new MemoryStore();
