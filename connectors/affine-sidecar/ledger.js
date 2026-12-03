// Small persistent idempotency ledger: "connector/client_id" -> earlier result.
// Bounded (oldest evicted). The in-memory map is authoritative for dedupe;
// disk writes are coalesced (at most one per `delayMs`), atomic (temp file +
// rename), and flushed explicitly on shutdown via flush().
import fs from 'node:fs';
import path from 'node:path';

export class Ledger {
  constructor(file, max = 5000, delayMs = 500) {
    this.file = file;
    this.max = max;
    this.delayMs = delayMs;
    this.map = new Map();
    this.timer = null;
    let text;
    try {
      text = fs.readFileSync(file, 'utf8');
    } catch {
      return; // Missing ledger: start empty.
    }
    try {
      for (const [k, v] of JSON.parse(text)) this.map.set(k, v);
    } catch {
      // Corrupt ledger: keep it for inspection instead of overwriting it.
      this.map.clear();
      const moved = `${file}.corrupt-${Date.now()}`;
      try {
        fs.renameSync(file, moved);
        console.warn(`[affine-sidecar] idempotency ledger was corrupt; moved to ${moved}, starting empty`);
      } catch {
        console.warn('[affine-sidecar] idempotency ledger was corrupt and could not be moved; starting empty');
      }
    }
  }

  get(key) {
    return this.map.get(key);
  }

  set(key, value) {
    this.map.delete(key);
    this.map.set(key, value);
    while (this.map.size > this.max) this.map.delete(this.map.keys().next().value);
    if (!this.timer) {
      this.timer = setTimeout(() => {
        try {
          this.flush();
        } catch (e) {
          console.error(`[affine-sidecar] ledger write failed: ${String(e?.message ?? e).slice(0, 300)}`);
        }
      }, this.delayMs);
      this.timer.unref();
    }
  }

  /** Write pending changes now (atomic temp + rename). */
  flush() {
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    const tmp = `${this.file}.${process.pid}.tmp`;
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    fs.writeFileSync(tmp, JSON.stringify([...this.map]), { mode: 0o600 });
    fs.renameSync(tmp, this.file);
  }
}
