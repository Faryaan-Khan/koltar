// Token-bucket rate limits, kept per Worker isolate. They stop a single noisy
// client; volumetric abuse is for Cloudflare's own rate-limiting rules (see
// docs/deployment.md). Per IP they are loose, because many phones share one
// address behind mobile carrier NAT; per account they are tight.
import { fail } from './http.js';

export function rateLimiter({ capacity, refillPerSec, maxKeys = 50_000 }) {
  const buckets = new Map();
  return (key, now = Date.now()) => {
    let b = buckets.get(key);
    if (!b) {
      if (buckets.size >= maxKeys) buckets.delete(buckets.keys().next().value);
      b = { tokens: capacity, at: now };
      buckets.set(key, b);
    }
    b.tokens = Math.min(capacity, b.tokens + (Math.max(0, now - b.at) / 1000) * refillPerSec);
    b.at = now;
    if (b.tokens < 1) return { ok: false, retryAfterS: Math.max(1, Math.ceil((1 - b.tokens) / refillPerSec)) };
    b.tokens -= 1;
    return { ok: true };
  };
}

export const DEFAULT_LIMITS = Object.freeze({
  ipRead: { capacity: 600, refillPerSec: 10 },
  ipWrite: { capacity: 120, refillPerSec: 2 },
  ipProbe: { capacity: 600, refillPerSec: 5 }, // one batch every 30-60 s per sharing driver
  account: { capacity: 10, refillPerSec: 1 / 6 }, // 10 a minute
});

/** The limiters an app instance uses, with a helper that throws 429. */
export function createLimits(limits = DEFAULT_LIMITS, { enabled = true } = {}) {
  const l = Object.fromEntries(Object.entries({ ...DEFAULT_LIMITS, ...limits }).map(([k, v]) => [k, rateLimiter(v)]));
  return {
    check(kind, key, now) {
      if (!enabled) return;
      const r = l[kind](key, now);
      if (!r.ok) throw fail(429, 'rate_limited', { retryAfterS: r.retryAfterS, now });
    },
  };
}

export function clientIp(request) {
  return (
    request.headers.get('cf-connecting-ip') ||
    (request.headers.get('x-forwarded-for') ?? '').split(',')[0].trim() ||
    'unknown'
  );
}
