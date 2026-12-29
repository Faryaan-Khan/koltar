// Every route the app serves is described in docs/openapi.yaml, with its method.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { ROUTES } from '../src/api/app.js';

const spec = readFileSync(new URL('../docs/openapi.yaml', import.meta.url), 'utf8');

/** The `paths:` block as { path: Set(methods) }, read by indentation. */
function paths() {
  const out = {};
  let current = null;
  let inPaths = false;
  for (const line of spec.split('\n')) {
    if (/^paths:/.test(line)) inPaths = true;
    else if (/^\S/.test(line)) inPaths = false;
    if (!inPaths) continue;
    const p = /^ {2}(\/\S+):\s*$/.exec(line);
    if (p) out[(current = p[1])] = new Set();
    const m = /^ {4}(get|post|put|delete|patch):\s*$/.exec(line);
    if (m && current) out[current].add(m[1].toUpperCase());
  }
  return out;
}

const routePath = (re) =>
  re.source.replace(/^\^|\$$/g, '').replace(/\(\?<(\w+)>\[\^\/\]\+\)/g, '{$1}').replace(/\\\//g, '/').replace(/\\\./g, '.');

test('openapi.yaml covers every route and method', () => {
  const doc = paths();
  for (const [method, re] of ROUTES) {
    const p = routePath(re);
    assert.ok(doc[p], `missing path ${p}`);
    assert.ok(doc[p].has(method), `missing ${method} ${p}`);
  }
  const served = new Set(ROUTES.map(([m, re]) => `${m} ${routePath(re)}`));
  for (const [p, methods] of Object.entries(doc)) for (const m of methods) assert.ok(served.has(`${m} ${p}`), `documented but not served: ${m} ${p}`);
});
