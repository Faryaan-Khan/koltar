// The Errors table in docs/api.md and the error codes in docs/openapi.yaml
// must list every code the code can send, with the right status, so the app
// team can rely on them. The codes are read from src/: every quoted code in a
// fail(...) call and every `error: '<code>'` a validator returns.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { ERROR_MESSAGES } from '../src/api/http.js';

const ROOT = fileURLToPath(new URL('..', import.meta.url));
const read = (p) => readFileSync(join(ROOT, p), 'utf8');

function sourceFiles(dir) {
  const out = [];
  for (const name of readdirSync(join(ROOT, dir))) {
    const p = join(dir, name);
    if (statSync(join(ROOT, p)).isDirectory()) out.push(...sourceFiles(p));
    else if (name.endsWith('.js')) out.push(p);
  }
  return out;
}

/** Map code -> Set of statuses seen in src (empty set when the status is chosen elsewhere). */
function codesInSource() {
  const codes = new Map();
  const note = (code, status) => {
    if (!codes.has(code)) codes.set(code, new Set());
    if (status) codes.get(code).add(status);
  };
  for (const file of sourceFiles('src')) {
    for (const line of read(file).split('\n')) {
      if (/^\s*(\/\/|\*)/.test(line)) continue;
      const at = line.indexOf('fail(');
      if (at >= 0) {
        const call = line.slice(at);
        const literal = /^fail\((\d{3}), '([a-z][a-z0-9_]*)'/.exec(call);
        if (literal) note(literal[2], Number(literal[1]));
        for (const m of call.matchAll(/=== '([a-z][a-z0-9_]*)' \? (\d{3})/g)) note(m[1], Number(m[2]));
        for (const m of call.matchAll(/'([a-z][a-z0-9_]*)'/g)) note(m[1]);
      }
      for (const m of line.matchAll(/error: '([a-z][a-z0-9_]*)'/g)) note(m[1]);
    }
  }
  return codes;
}

/** Rows of the Errors table in docs/api.md: code -> status. */
function errorsTable() {
  const doc = read('docs/api.md');
  const start = doc.indexOf('\n## Errors\n');
  assert.ok(start >= 0, 'docs/api.md has an Errors section');
  const section = doc.slice(start + 1, doc.indexOf('\n## ', start + 1));
  const rows = new Map();
  for (const m of section.matchAll(/^\| `([a-z][a-z0-9_]*)` \| (\d{3}) \|/gm)) {
    assert.ok(!rows.has(m[1]), `${m[1]} listed twice`);
    rows.set(m[1], Number(m[2]));
  }
  return rows;
}

const SOURCE = codesInSource();
const TABLE = errorsTable();
const SPEC = read('docs/openapi.yaml');

test('the scan finds the codes it should', () => {
  for (const code of ['invalid_bbox', 'invalid_fix', 'report_too_old', 'method_not_allowed', 'cells_not_array', 'invalid_at']) {
    assert.ok(SOURCE.has(code), code);
  }
  assert.deepEqual([...SOURCE.get('report_too_old')], [422]);
});

test('every code the server sends has an English message, and every message is for a code it sends', () => {
  const sent = new Set([...SOURCE.keys(), 'internal_error']);
  for (const code of sent) assert.ok(ERROR_MESSAGES[code], `no message for ${code}`);
  for (const code of Object.keys(ERROR_MESSAGES)) assert.ok(sent.has(code), `message for a code never sent: ${code}`);
});

test('docs/api.md lists every code once, with the status the code uses', () => {
  for (const code of Object.keys(ERROR_MESSAGES)) assert.ok(TABLE.has(code), `missing from docs/api.md Errors: ${code}`);
  for (const code of TABLE.keys()) assert.ok(ERROR_MESSAGES[code], `docs/api.md lists an unknown code: ${code}`);
  for (const [code, statuses] of SOURCE) {
    for (const status of statuses) assert.equal(TABLE.get(code), status, `${code}: docs say ${TABLE.get(code)}, code sends ${status}`);
  }
  assert.equal(TABLE.get('internal_error'), 500);
});

test('docs/openapi.yaml lists every code, under the response for its status', () => {
  const list = /examples: \[([^\]]*)\]/.exec(SPEC.slice(SPEC.indexOf('    Error:')));
  assert.ok(list, 'Error.error has an examples list');
  const listed = list[1].split(',').map((x) => x.trim());
  assert.deepEqual([...listed].sort(), Object.keys(ERROR_MESSAGES).sort());

  const RESPONSE = { 400: 'BadRequest', 401: 'Unauthorized', 403: 'Forbidden', 404: 'NotFound', 405: 'MethodNotAllowed', 409: 'Conflict', 413: 'TooLarge', 422: 'TooOld', 429: 'TooMany', 500: 'ServerError' };
  for (const [code, status] of TABLE) {
    const name = RESPONSE[status];
    assert.ok(name, `no response component for ${status}`);
    const m = new RegExp(`\\n    ${name}:\\n      description: ([^\\n]*)`).exec(SPEC);
    assert.ok(m, `components.responses.${name}`);
    assert.match(m[1], new RegExp(`(?<![a-z_])${code}(?![a-z_])`), `${name} does not name ${code}`);
  }
});
