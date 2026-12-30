// A small stand-in for a Cloudflare D1 binding over node:sqlite, so the D1
// store's SQL runs against the real schema in tests. Returns null when this
// Node build has no node:sqlite.
import { readFileSync, readdirSync } from 'node:fs';

// Every migration in schema/, applied in file-name order like wrangler does.
const SCHEMA_DIR = new URL('../../schema/', import.meta.url);
const migrations = () =>
  readdirSync(SCHEMA_DIR)
    .filter((f) => /^\d{4}_.+\.sql$/.test(f))
    .sort()
    .map((f) => readFileSync(new URL(f, SCHEMA_DIR), 'utf8'));

export async function createSqliteD1() {
  let DatabaseSync;
  try {
    ({ DatabaseSync } = await import('node:sqlite'));
  } catch {
    return null;
  }
  const db = new DatabaseSync(':memory:');
  for (const sql of migrations()) db.exec(sql);

  const statement = (sql, args = []) => ({
    bind: (...values) => statement(sql, values),
    async all() {
      return { results: db.prepare(sql).all(...args), success: true };
    },
    async first() {
      return db.prepare(sql).get(...args) ?? null;
    },
    async run() {
      const r = db.prepare(sql).run(...args);
      return { success: true, meta: { changes: Number(r.changes) } };
    },
  });

  return {
    prepare: (sql) => statement(sql),
    async batch(stmts) {
      db.exec('BEGIN');
      try {
        const out = [];
        for (const s of stmts) out.push(await s.run());
        db.exec('COMMIT');
        return out;
      } catch (err) {
        db.exec('ROLLBACK');
        throw err;
      }
    },
    close: () => db.close(),
  };
}
