// A small stand-in for a Cloudflare D1 binding over node:sqlite, so the D1
// store's SQL runs against the real schema in tests. Returns null when this
// Node build has no node:sqlite.
import { readFileSync } from 'node:fs';

const SCHEMA = new URL('../../schema/0001_init.sql', import.meta.url);

export async function createSqliteD1() {
  let DatabaseSync;
  try {
    ({ DatabaseSync } = await import('node:sqlite'));
  } catch {
    return null;
  }
  const db = new DatabaseSync(':memory:');
  db.exec(readFileSync(SCHEMA, 'utf8'));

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
