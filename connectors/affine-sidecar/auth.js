// Bearer-token check (constant time) and a small in-memory failed-auth limiter.
import crypto from 'node:crypto';

// Hash both sides so the comparison is over equal-length buffers and does not
// leak the token length.
export function tokenMatches(header, token) {
  const given = crypto.createHash('sha256').update(String(header || '')).digest();
  const want = crypto.createHash('sha256').update(`Bearer ${token}`).digest();
  return crypto.timingSafeEqual(given, want);
}

// Per-key failure counter over a sliding window. State is in memory only, so a
// restart clears it - acceptable for a private service.
export class FailureLimiter {
  constructor({ max = 10, windowMs = 60_000, maxKeys = 1000, now = Date.now } = {}) {
    this.max = max;
    this.windowMs = windowMs;
    this.maxKeys = maxKeys;
    this.now = now;
    this.hits = new Map(); // key -> timestamps[]
  }

  #recent(key) {
    const cutoff = this.now() - this.windowMs;
    const list = (this.hits.get(key) || []).filter((t) => t > cutoff);
    if (list.length) this.hits.set(key, list);
    else this.hits.delete(key);
    return list;
  }

  /** Seconds until retry is allowed, or 0 if the key is not blocked. */
  retryAfter(key) {
    const list = this.#recent(key);
    if (list.length < this.max) return 0;
    return Math.max(1, Math.ceil((list[0] + this.windowMs - this.now()) / 1000));
  }

  fail(key) {
    const list = this.#recent(key);
    list.push(this.now());
    this.hits.set(key, list);
    if (this.hits.size > this.maxKeys) this.hits.delete(this.hits.keys().next().value);
  }
}
