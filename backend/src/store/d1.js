// Cloudflare D1 store (SQLite). Schema: schema/*.sql, applied in order.
//
// Every query is a prepared statement with bound values. D1 allows at most
// 100 bound values in one statement, so lookups by many cells are split.
import { hourOf, sameTopics } from './store.js';

const MAX_BIND = 90;
const parse = (s) => (s == null ? null : JSON.parse(s));
const nul = (v) => (v === undefined ? null : v);
const bool = (v) => (v ? 1 : 0);
const ENDABLE = "('published', 'removed', 'rejected')";

function chunks(list, size = MAX_BIND) {
  const out = [];
  for (let i = 0; i < list.length; i += size) out.push(list.slice(i, i + size));
  return out;
}

const idempotencyRow = (row) => ({
  uid: row.uid,
  clientId: row.client_id,
  reportId: row.report_id,
  merged: row.merged === 1,
  at: row.at,
  voteAt: row.vote_at ?? null,
  withdrawnAt: row.withdrawn_at ?? null,
});

const marks = (n) => Array.from({ length: n }, () => '?').join(', ');

export class D1Store {
  /** @param db a D1Database binding (env.DB) */
  constructor(db) {
    if (!db?.prepare) throw new Error('D1Store needs a D1 database binding');
    this.db = db;
  }

  #all(sql, ...args) {
    return this.db.prepare(sql).bind(...args.map(nul)).all().then((r) => r.results ?? []);
  }

  #first(sql, ...args) {
    return this.db.prepare(sql).bind(...args.map(nul)).first();
  }

  #run(sql, ...args) {
    return this.db.prepare(sql).bind(...args.map(nul)).run();
  }

  #stmt(sql, ...args) {
    return this.db.prepare(sql).bind(...args.map(nul));
  }

  // Reports -----------------------------------------------------------------

  async putReport(r) {
    if (!r?.id) throw new Error('Report needs an id');
    await this.#run(
      `INSERT INTO reports (id, uid, client_id, type, gh5, area, lat, lng, status, confidence, routable,
         created_at, expires_at, published_at, settled_at, data)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT (id) DO UPDATE SET
         uid = excluded.uid, client_id = excluded.client_id, type = excluded.type, gh5 = excluded.gh5,
         area = excluded.area, lat = excluded.lat, lng = excluded.lng, status = excluded.status,
         confidence = excluded.confidence, routable = excluded.routable, created_at = excluded.created_at,
         expires_at = excluded.expires_at, published_at = excluded.published_at,
         settled_at = excluded.settled_at, data = excluded.data`,
      r.id, r.uid, r.clientId, r.type, r.gh5, r.area, r.lat, r.lng, r.status, r.confidence ?? 0,
      bool(r.routable), r.createdAt, r.expiresAt, r.publishedAt, r.settledAt, JSON.stringify(r),
    );
  }

  async getReport(id) {
    const row = await this.#first('SELECT data FROM reports WHERE id = ?', id);
    return row ? parse(row.data) : null;
  }

  async reportsInCells(cells, { since = 0 } = {}) {
    const unique = [...new Set(cells)];
    const out = [];
    for (const part of chunks(unique)) {
      const rows = await this.#all(
        `SELECT data FROM reports WHERE gh5 IN (${marks(part.length)}) AND created_at >= ?`,
        ...part, since,
      );
      for (const row of rows) out.push(parse(row.data));
    }
    return out;
  }

  async reportsInBox(box, { now }) {
    const rows = await this.#all(
      `SELECT data FROM reports
       WHERE status = 'published' AND expires_at > ?
         AND lat BETWEEN ? AND ? AND lng BETWEEN ? AND ?
       ORDER BY created_at DESC`,
      now, box.south, box.north, box.west, box.east,
    );
    return rows.map((row) => parse(row.data));
  }

  async activeReports({ area, now }) {
    const rows = area
      ? await this.#all(
          `SELECT data FROM reports WHERE status = 'published' AND expires_at > ? AND area = ? ORDER BY created_at DESC`,
          now, area,
        )
      : await this.#all(`SELECT data FROM reports WHERE status = 'published' AND expires_at > ? ORDER BY created_at DESC`, now);
    return rows.map((row) => parse(row.data));
  }

  async pendingReports({ now, limit = 100 }) {
    const rows = await this.#all(
      `SELECT data FROM reports WHERE status = 'pending' AND expires_at > ?
       ORDER BY confidence DESC, created_at ASC LIMIT ?`,
      now, limit,
    );
    return rows.map((row) => parse(row.data));
  }

  async routableReports({ now }) {
    const rows = await this.#all(
      `SELECT data FROM reports WHERE status = 'published' AND routable = 1 AND expires_at > ?`,
      now,
    );
    return rows.map((row) => parse(row.data));
  }

  async reportsToSettle({ now, limit = 500 }) {
    const rows = await this.#all(
      `SELECT data FROM reports
       WHERE settled_at IS NULL AND status IN ('published', 'pending') AND expires_at <= ?
       ORDER BY expires_at ASC LIMIT ?`,
      now, limit,
    );
    return rows.map((row) => parse(row.data));
  }

  async endedReports({ since, now, limit = 200 }) {
    const rows = await this.#all(
      `SELECT data FROM reports
       WHERE published_at IS NOT NULL AND status IN ${ENDABLE} AND expires_at > ? AND expires_at <= ?
       ORDER BY expires_at DESC LIMIT ?`,
      since, now, limit,
    );
    return rows.map((row) => parse(row.data));
  }

  async stripReportAccounts(before) {
    const res = await this.#run(
      `UPDATE reports SET uid = NULL, client_id = NULL, data = json_set(data, '$.uid', NULL, '$.clientId', NULL)
       WHERE created_at < ? AND (uid IS NOT NULL OR client_id IS NOT NULL)`,
      before,
    );
    return res.meta?.changes ?? 0;
  }

  // Idempotency -------------------------------------------------------------

  async getIdempotency(uid, clientId) {
    const row = await this.#first('SELECT * FROM idempotency WHERE uid = ? AND client_id = ?', uid, clientId);
    return row ? idempotencyRow(row) : null;
  }

  async idempotencyForReport(uid, reportId) {
    const rows = await this.#all('SELECT * FROM idempotency WHERE uid = ? AND report_id = ? ORDER BY at ASC', uid, reportId);
    return rows.map(idempotencyRow);
  }

  async putIdempotency(rec) {
    await this.#run(
      `INSERT INTO idempotency (uid, client_id, report_id, merged, at, vote_at, withdrawn_at) VALUES (?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT (uid, client_id) DO UPDATE SET report_id = excluded.report_id, merged = excluded.merged, at = excluded.at,
         vote_at = excluded.vote_at, withdrawn_at = excluded.withdrawn_at`,
      rec.uid, rec.clientId, rec.reportId, bool(rec.merged), rec.at, rec.voteAt, rec.withdrawnAt,
    );
  }

  async purgeIdempotency(before) {
    const res = await this.#run('DELETE FROM idempotency WHERE at < ?', before);
    return res.meta?.changes ?? 0;
  }

  // Votes -------------------------------------------------------------------

  async putVote(v) {
    await this.#run(
      `INSERT INTO votes (report_id, uid, kind, at, contradicted) VALUES (?, ?, ?, ?, ?)
       ON CONFLICT (report_id, uid) DO UPDATE SET kind = excluded.kind, at = excluded.at, contradicted = excluded.contradicted`,
      v.reportId, v.uid, v.kind, v.at, bool(v.contradicted),
    );
  }

  async votesFor(reportId) {
    const rows = await this.#all('SELECT * FROM votes WHERE report_id = ? ORDER BY at ASC', reportId);
    return rows.map((r) => ({ reportId: r.report_id, uid: r.uid, kind: r.kind, at: r.at, contradicted: r.contradicted === 1 }));
  }

  async deleteVote(reportId, uid) {
    const res = await this.#run('DELETE FROM votes WHERE report_id = ? AND uid = ?', reportId, uid);
    return (res.meta?.changes ?? 0) > 0;
  }

  async purgeVotes(before) {
    const rows = await this.#all('DELETE FROM votes WHERE at < ? RETURNING *', before);
    return rows
      .map((r) => ({ reportId: r.report_id, uid: r.uid, kind: r.kind, at: r.at, contradicted: r.contradicted === 1 }))
      .sort((a, b) => a.at - b.at);
  }

  // Accounts ----------------------------------------------------------------

  async getAccount(uid) {
    const row = await this.#first('SELECT data FROM accounts WHERE uid = ?', uid);
    return row ? parse(row.data) : null;
  }

  async putAccount(a) {
    if (!a?.uid) throw new Error('Account needs a uid');
    await this.#run(
      `INSERT INTO accounts (uid, created_at, data) VALUES (?, ?, ?)
       ON CONFLICT (uid) DO UPDATE SET data = excluded.data`,
      a.uid, a.createdAt ?? 0, JSON.stringify(a),
    );
  }

  // Warnings ----------------------------------------------------------------

  async putWarning(w) {
    await this.#run(
      `INSERT INTO warnings (id, active, expires_at, ended_at, data) VALUES (?, ?, ?, ?, ?)
       ON CONFLICT (id) DO UPDATE SET active = excluded.active, expires_at = excluded.expires_at,
         ended_at = excluded.ended_at, data = excluded.data`,
      w.id, bool(w.active !== false), w.expiresAt ?? null, w.endedAt ?? null, JSON.stringify(w),
    );
  }

  async getWarning(id) {
    const row = await this.#first('SELECT data FROM warnings WHERE id = ?', id);
    return row ? parse(row.data) : null;
  }

  async activeWarnings(now) {
    const rows = await this.#all(
      'SELECT data FROM warnings WHERE active = 1 AND (expires_at IS NULL OR expires_at > ?) ORDER BY id',
      now,
    );
    return rows.map((row) => parse(row.data));
  }

  async endedWarnings({ since }) {
    const rows = await this.#all('SELECT data FROM warnings WHERE active = 0 AND ended_at >= ? ORDER BY ended_at DESC', since);
    return rows.map((row) => parse(row.data));
  }

  // Meta --------------------------------------------------------------------

  async getMeta(key) {
    const row = await this.#first('SELECT value FROM meta WHERE key = ?', key);
    return row ? parse(row.value) : null;
  }

  async putMeta(key, value) {
    await this.#run(
      'INSERT INTO meta (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value',
      key, JSON.stringify(value),
    );
  }

  // Probes ------------------------------------------------------------------

  async putProbeBatch(b) {
    await this.#run(
      'INSERT OR REPLACE INTO probe_batches (id, received_at, area, points) VALUES (?, ?, ?, ?)',
      b.id, b.receivedAt, b.area, JSON.stringify(b.points),
    );
  }

  async takeProbeBatches({ before, limit = 500 }) {
    // One statement, so two callers cannot take the same batch.
    const rows = await this.#all(
      `DELETE FROM probe_batches WHERE id IN (
         SELECT id FROM probe_batches WHERE received_at < ? ORDER BY received_at LIMIT ?)
       RETURNING id, received_at, area, points`,
      before, limit,
    );
    return rows
      .map((r) => ({ id: r.id, receivedAt: r.received_at, area: r.area, points: parse(r.points) }))
      .sort((a, b) => a.receivedAt - b.receivedAt);
  }

  async purgeProbes(before) {
    const res = await this.#run('DELETE FROM probe_batches WHERE received_at < ?', before);
    return res.meta?.changes ?? 0;
  }

  // Segment speeds ----------------------------------------------------------

  async putSegmentSpeeds(speeds, at) {
    if (!speeds.length) return 0;
    const stmts = speeds.map((s) =>
      this.#stmt(
        `INSERT INTO segment_speeds (way_id, dir, hour, kph, free_flow_kph, samples, distinct_trips, lat, lng, bearing, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT (way_id, dir, hour) DO UPDATE SET
           kph = excluded.kph, free_flow_kph = excluded.free_flow_kph, samples = excluded.samples,
           distinct_trips = excluded.distinct_trips, lat = excluded.lat, lng = excluded.lng,
           bearing = excluded.bearing, updated_at = excluded.updated_at
         WHERE excluded.updated_at >= segment_speeds.updated_at`,
        s.wayId, s.dir, hourOf(at), s.kph, s.freeFlowKph, s.samples, s.distinctTrips,
        s.at?.lat ?? null, s.at?.lng ?? null, s.at?.bearing ?? null, at,
      ),
    );
    let n = 0;
    for (const part of chunks(stmts, 100)) {
      const results = await this.db.batch(part);
      for (const r of results) n += r.meta?.changes ?? 0;
    }
    return n;
  }

  async segmentSpeedsNear(box, { since = 0 } = {}) {
    const rows = await this.#all(
      `SELECT * FROM segment_speeds
       WHERE lat BETWEEN ? AND ? AND lng BETWEEN ? AND ? AND updated_at >= ?
       ORDER BY updated_at DESC`,
      box.south, box.north, box.west, box.east, since,
    );
    const latest = new Map();
    for (const r of rows) {
      const k = `${r.way_id}:${r.dir}`;
      if (latest.has(k)) continue;
      latest.set(k, {
        wayId: r.way_id,
        dir: r.dir,
        kph: r.kph,
        freeFlowKph: r.free_flow_kph,
        samples: r.samples,
        distinctTrips: r.distinct_trips,
        at: r.lat == null ? null : { lat: r.lat, lng: r.lng, bearing: r.bearing },
        updatedAt: r.updated_at,
      });
    }
    return [...latest.values()];
  }

  async purgeSegmentSpeeds(before) {
    const res = await this.#run('DELETE FROM segment_speeds WHERE updated_at < ?', before);
    return res.meta?.changes ?? 0;
  }

  // Devices -----------------------------------------------------------------

  async putDevice(d) {
    await this.#run(
      `INSERT INTO devices (key, token, lang, area, cells, topics, subscribed, in_sync, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT (key) DO UPDATE SET token = excluded.token, lang = excluded.lang, area = excluded.area,
         cells = excluded.cells, topics = excluded.topics, subscribed = excluded.subscribed,
         in_sync = excluded.in_sync, updated_at = excluded.updated_at`,
      d.key, d.token, d.lang, d.area ?? null, JSON.stringify(d.cells ?? []), JSON.stringify(d.topics ?? []),
      JSON.stringify(d.subscribed ?? []), bool(sameTopics(d.topics, d.subscribed)), d.updatedAt,
    );
  }

  #device(r) {
    return {
      key: r.key,
      token: r.token,
      lang: r.lang,
      area: r.area,
      cells: parse(r.cells),
      topics: parse(r.topics),
      subscribed: parse(r.subscribed),
      updatedAt: r.updated_at,
    };
  }

  async getDevice(key) {
    const row = await this.#first('SELECT * FROM devices WHERE key = ?', key);
    return row ? this.#device(row) : null;
  }

  async devicesToSync({ limit = 50 } = {}) {
    const rows = await this.#all('SELECT * FROM devices WHERE in_sync = 0 ORDER BY updated_at ASC LIMIT ?', limit);
    return rows.map((r) => this.#device(r));
  }

  async purgeDevices(before) {
    const rows = await this.#all('DELETE FROM devices WHERE updated_at < ? RETURNING *', before);
    return rows.map((r) => this.#device(r));
  }

  // Admin closures ----------------------------------------------------------

  async putAdminClosure(c) {
    await this.#run(
      `INSERT INTO admin_closures (id, until, created_at, data) VALUES (?, ?, ?, ?)
       ON CONFLICT (id) DO UPDATE SET until = excluded.until, data = excluded.data`,
      c.id, c.until, c.createdAt, JSON.stringify(c),
    );
  }

  async getAdminClosure(id) {
    const row = await this.#first('SELECT data FROM admin_closures WHERE id = ?', id);
    return row ? parse(row.data) : null;
  }

  async deleteAdminClosure(id) {
    const res = await this.#run('DELETE FROM admin_closures WHERE id = ?', id);
    return (res.meta?.changes ?? 0) > 0;
  }

  async activeAdminClosures(now) {
    const rows = await this.#all('SELECT data FROM admin_closures WHERE until > ? ORDER BY created_at ASC', now);
    return rows.map((row) => parse(row.data));
  }
}

export const createD1Store = (db) => new D1Store(db);
