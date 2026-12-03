import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
import { appendNote } from './append-core.js';
import { makeContext, tlsOptions, signIn, Y } from './lib.js';
import { tokenMatches, FailureLimiter } from './auth.js';
import { Ledger } from './ledger.js';
import { createApp } from './server.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const tmp = () => fs.mkdtempSync(path.join(os.tmpdir(), 'sidecar-test-'));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

test('source never disables TLS verification process-wide', () => {
  const skip = ['security.test.js', 'package-lock.json', 'CHANGELOG.md', 'README.md'];
  const sources = fs.readdirSync(here).filter((f) => /\.(js|sh|json|md)$/.test(f) && !skip.includes(f));
  assert.ok(sources.includes('lib.js'));
  for (const f of sources) {
    assert.ok(!fs.readFileSync(path.join(here, f), 'utf8').includes('NODE_TLS_REJECT_UNAUTHORIZED'), f);
  }
  assert.equal(process.env.NODE_TLS_REJECT_UNAUTHORIZED, undefined);
});

test('TLS verifies by default; ca_file and insecure_tls are per connector', () => {
  assert.deepEqual(tlsOptions({}, 'a'), { rejectUnauthorized: true });
  const dir = tmp();
  const pem = path.join(dir, 'ca.pem');
  fs.writeFileSync(pem, 'PEM-DATA');
  const withCa = tlsOptions({ ca_file: pem }, 'b');
  assert.equal(withCa.rejectUnauthorized, true);
  assert.equal(withCa.ca.toString(), 'PEM-DATA');
  assert.throws(() => tlsOptions({ ca_file: path.join(dir, 'missing.pem') }, 'c'), /ca_file/);

  const errs = [];
  const orig = console.error;
  console.error = (...a) => errs.push(a.join(' '));
  try {
    assert.equal(tlsOptions({ insecure_tls: true }, 'loose').rejectUnauthorized, false);
    tlsOptions({ insecure_tls: true }, 'loose');
    assert.equal(tlsOptions({ insecure_tls: 'yes' }, 'strict').rejectUnauthorized, true);
  } finally {
    console.error = orig;
  }
  assert.equal(errs.filter((e) => e.includes('WARNING')).length, 1, 'warns once per connector');
  assert.equal(process.env.NODE_TLS_REJECT_UNAUTHORIZED, undefined);
});

test('makeContext requires a base and does not touch process.env', () => {
  const before = process.env.AFFINE_BASE;
  assert.equal(makeContext({ base: 'https://x.example///' }).base, 'https://x.example');
  assert.equal(process.env.AFFINE_BASE, before);
  if (!before) assert.throws(() => makeContext({}), /base/);
});

// --- cross-connector race ---------------------------------------------------

function fakeAffine() {
  const docs = new Map(); // `${base}|${docId}` -> Y.Doc
  const seenBases = [];
  const docFor = (base, id) => {
    const k = `${base}|${id}`;
    if (!docs.has(k)) {
      const d = new Y.Doc();
      if (id === 'page1') {
        const note = new Y.Map();
        note.set('sys:flavour', 'affine:note');
        note.set('sys:children', new Y.Array());
        d.getMap('blocks').set('note1', note);
      }
      docs.set(k, d);
    }
    return docs.get(k);
  };
  const deps = {
    makeContext,
    async signIn(ctx) {
      await sleep(Math.random() * 20);
      return { user: { id: 'u', email: 'e' }, base: ctx.base };
    },
    async connect(ctx, session) {
      await sleep(Math.random() * 20);
      assert.equal(session.base, ctx.base);
      return { close() {}, base: ctx.base };
    },
    async joinWorkspace() {},
    async loadDoc(socket, ws, id) {
      await sleep(Math.random() * 20);
      seenBases.push(socket.base);
      const d = docFor(socket.base, id);
      return { data: { missing: Buffer.from(Y.encodeStateAsUpdate(d)).toString('base64') } };
    },
    async pushDocUpdate(socket, ws, id, update) {
      await sleep(Math.random() * 20);
      seenBases.push(socket.base);
      Y.applyUpdate(docFor(socket.base, id), update);
      return {};
    },
  };
  return { deps, docs, seenBases };
}

test('concurrent appends to connectors with different bases never cross', async () => {
  const { deps, docs, seenBases } = fakeAffine();
  const job = (base, text) => ({ base, email: 'e', password: 'p', workspaceId: 'w', pageId: 'page1', texts: [text] });
  const results = await Promise.all(
    Array.from({ length: 10 }, (_, i) => {
      const base = i % 2 ? 'https://b.example' : 'https://a.example';
      return appendNote(job(base, `note ${i}`), deps);
    }),
  );
  assert.ok(results.every((r) => r.pageId === 'page1' && typeof r.block_id === 'string'));
  const count = (base) => docs.get(`${base}|page1`).getMap('blocks').get('note1').get('sys:children').length;
  assert.equal(count('https://a.example'), 5);
  assert.equal(count('https://b.example'), 5);
  assert.ok(seenBases.length > 0);
  assert.ok(seenBases.every((b) => b === 'https://a.example' || b === 'https://b.example'));
  assert.equal(process.env.AFFINE_BASE, undefined);
});

test('signIn uses the context base; two concurrent bases stay separate', async () => {
  const mk = (tag) =>
    new Promise((resolve) => {
      const s = http.createServer((req, res) => {
        res.setHeader('Set-Cookie', [`affine_csrf_token=${tag}; Path=/`]);
        res.end(JSON.stringify({ id: tag }));
      });
      s.listen(0, '127.0.0.1', () => resolve(s));
    });
  const [s1, s2] = await Promise.all([mk('one'), mk('two')]);
  try {
    const b = (s) => `http://127.0.0.1:${s.address().port}`;
    const [r1, r2] = await Promise.all([
      signIn(makeContext({ base: b(s1) }), 'e', 'p'),
      signIn(makeContext({ base: b(s2) }), 'e', 'p'),
    ]);
    assert.equal(r1.user.id, 'one');
    assert.equal(r2.user.id, 'two');
    assert.equal(r1.csrf, 'one');
  } finally {
    s1.close();
    s2.close();
  }
});

// --- auth -------------------------------------------------------------------

test('token compare is exact and handles length mismatch', () => {
  assert.equal(tokenMatches('Bearer abc', 'abc'), true);
  for (const h of ['Bearer abd', 'Bearer ab', 'Bearer abcd', 'abc', '', undefined]) {
    assert.equal(tokenMatches(h, 'abc'), false);
  }
});

test('failure limiter blocks after max failures and recovers after the window', () => {
  let t = 1000;
  const l = new FailureLimiter({ max: 3, windowMs: 60_000, now: () => t });
  for (let i = 0; i < 3; i++) {
    assert.equal(l.retryAfter('ip'), 0);
    l.fail('ip');
  }
  assert.ok(l.retryAfter('ip') > 0);
  assert.equal(l.retryAfter('other'), 0);
  t += 61_000;
  assert.equal(l.retryAfter('ip'), 0);
});

// --- ledger -----------------------------------------------------------------

test('ledger persists atomically and is bounded', () => {
  const dir = tmp();
  const file = path.join(dir, 'ids.json');
  const l = new Ledger(file, 3);
  for (let i = 0; i < 5; i++) l.set(`k${i}`, { pageId: `p${i}` });
  assert.equal(l.get('k0'), undefined);
  assert.equal(l.get('k1'), undefined);
  l.flush();
  const reloaded = new Ledger(file, 3);
  assert.deepEqual(reloaded.get('k4'), { pageId: 'p4' });
  assert.deepEqual(fs.readdirSync(dir), ['ids.json'], 'no temp files left');
});

test('ledger coalesces writes, dedupes in memory, and flushes on demand', async () => {
  const dir = tmp();
  const file = path.join(dir, 'ids.json');
  const l = new Ledger(file, 10, 40);
  l.set('a', { n: 1 });
  l.set('b', { n: 2 });
  assert.deepEqual(l.get('a'), { n: 1 }, 'in-memory dedupe before any write');
  assert.equal(fs.existsSync(file), false, 'write is deferred');
  await sleep(150);
  assert.deepEqual(new Ledger(file).get('b'), { n: 2 }, 'one coalesced write landed');
  l.set('c', { n: 3 });
  l.flush();
  assert.deepEqual(new Ledger(file).get('c'), { n: 3 });
  assert.deepEqual(fs.readdirSync(dir), ['ids.json']);
});

test('corrupt ledger is renamed aside, not overwritten', () => {
  const dir = tmp();
  const file = path.join(dir, 'client-ids.json');
  fs.writeFileSync(file, '{corrupt');
  const warn = console.warn;
  let warned = '';
  console.warn = (m) => (warned += m);
  let l;
  try {
    l = new Ledger(file);
  } finally {
    console.warn = warn;
  }
  assert.equal(l.get('k'), undefined);
  assert.ok(warned.includes('corrupt'));
  const kept = fs.readdirSync(dir).filter((f) => f.startsWith('client-ids.json.corrupt-'));
  assert.equal(kept.length, 1);
  assert.equal(fs.readFileSync(path.join(dir, kept[0]), 'utf8'), '{corrupt');
  assert.equal(fs.existsSync(file), false);
});

// --- HTTP server ------------------------------------------------------------

async function withApp(opts, fn) {
  const dir = tmp();
  const connectorsPath = path.join(dir, 'connectors.json');
  fs.writeFileSync(
    connectorsPath,
    JSON.stringify({ c1: { type: 'affine', base: 'https://x.example', journal: true }, bad: { type: 'other' } }),
  );
  const calls = [];
  const app = createApp({
    token: 'secret-token',
    connectorsPath,
    appendNote: async (job) => {
      calls.push(job);
      await sleep(10);
      if (opts.fail) throw new Error('boom SECRET upstream body with note text');
      return { pageId: 'pg', block_id: `b${calls.length}`, block_ids: [`b${calls.length}`] };
    },
    ...opts.app,
  });
  await new Promise((r) => app.listen(0, '127.0.0.1', r));
  const port = app.address().port;
  const call = async (method, url, { body, token = 'secret-token', raw, headers: extra = {} } = {}) => {
    const res = await fetch(`http://127.0.0.1:${port}${url}`, {
      method,
      headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), 'Content-Type': 'application/json', ...extra },
      body: raw ?? (body === undefined ? undefined : JSON.stringify(body)),
    });
    return { status: res.status, json: await res.json(), headers: res.headers };
  };
  try {
    await fn({ call, calls, dir, app });
  } finally {
    app.close();
  }
}

test('/health is backward compatible and advertises api 2 features', async () => {
  await withApp({}, async ({ call }) => {
    const r = await call('GET', '/health', { token: null });
    assert.equal(r.status, 200);
    assert.equal(r.json.ok, true);
    assert.equal(r.json.api, 2);
    assert.deepEqual(r.json.features, ['client_id', 'block_id']);
  });
});

test('/append old-shape request still works and returns pageId plus block_id', async () => {
  await withApp({}, async ({ call }) => {
    const r = await call('POST', '/append', { body: { connector: 'c1', texts: ['hi'] } });
    assert.equal(r.status, 200);
    assert.equal(r.json.ok, true);
    assert.equal(r.json.pageId, 'pg');
    assert.equal(r.json.block_id, 'b1');
  });
});

test('client_id makes retries idempotent, including concurrent repeats', async () => {
  await withApp({}, async ({ call, calls, dir, app }) => {
    const body = { connector: 'c1', texts: ['hi'], client_id: 'id-1' };
    const [a, b] = await Promise.all([call('POST', '/append', { body }), call('POST', '/append', { body })]);
    const c = await call('POST', '/append', { body });
    assert.equal(calls.length, 1, 'appended exactly once');
    for (const r of [a, b, c]) {
      assert.equal(r.status, 200);
      assert.equal(r.json.block_id, 'b1');
    }
    const other = await call('POST', '/append', { body: { ...body, client_id: 'id-2' } });
    assert.equal(other.json.block_id, 'b2');
    app.flushLedger();
    assert.ok(fs.existsSync(path.join(dir, 'client-ids.json')));
  });
});

test('failed appends are not recorded, so a retry appends', async () => {
  await withApp({ fail: true }, async ({ call, calls }) => {
    const body = { connector: 'c1', texts: ['hi'], client_id: 'id-1' };
    assert.equal((await call('POST', '/append', { body })).status, 502);
    assert.equal((await call('POST', '/append', { body })).status, 502);
    assert.equal(calls.length, 2);
  });
});

test('invalid client_id and other bad input give invalid_request', async () => {
  await withApp({}, async ({ call, calls }) => {
    const ok = { connector: 'c1', texts: ['hi'] };
    const bads = [
      { ...ok, client_id: 'x'.repeat(129) },
      { ...ok, client_id: '' },
      { ...ok, client_id: 5 },
      { ...ok, date: '2026-02-30' },
      { connector: 'c1' },
      { connector: 'c1', texts: ['  '] },
      { texts: ['hi'] },
      { connector: 'bad', texts: ['hi'] },
    ];
    for (const body of bads) {
      const r = await call('POST', '/append', { body });
      assert.equal(r.status, 400, JSON.stringify(body));
      assert.deepEqual(r.json, { error: 'invalid_request' });
    }
    const r = await call('POST', '/append', { raw: '{not json secret' });
    assert.deepEqual(r.json, { error: 'invalid_request' });
    const unknown = await call('POST', '/append', { body: { connector: 'nope', texts: ['a'] } });
    assert.equal(unknown.json.error, 'unknown_connector');
    const maxId = await call('POST', '/append', { body: { ...ok, client_id: 'x'.repeat(128) } });
    assert.equal(maxId.status, 200);
    assert.equal(calls.length, 1);
  });
});

test('upstream failures return a generic code, never the raw message', async () => {
  await withApp({ fail: true }, async ({ call }) => {
    const errs = [];
    const orig = console.error;
    console.error = (...a) => errs.push(a.join(' '));
    let r;
    try {
      r = await call('POST', '/append', { body: { connector: 'c1', texts: ['private note text'] } });
    } finally {
      console.error = orig;
    }
    assert.equal(r.status, 502);
    assert.deepEqual(r.json, { ok: false, error: 'upstream_failed' });
    assert.ok(errs.some((e) => e.includes('failed')), 'details logged server side');
    assert.ok(!errs.join('').includes('private note text'));
    assert.ok(!errs.join('').includes('secret-token'));
  });
});

test('bad token gets unauthorized; repeated failures get 429 with Retry-After', async () => {
  const limiter = new FailureLimiter({ max: 3 });
  await withApp({ app: { limiter } }, async ({ call, calls }) => {
    const body = { connector: 'c1', texts: ['hi'] };
    for (let i = 0; i < 3; i++) {
      const r = await call('POST', '/append', { body, token: 'wrong' });
      assert.equal(r.status, 401);
      assert.deepEqual(r.json, { error: 'unauthorized' });
    }
    const blocked = await call('POST', '/append', { body, token: 'wrong' });
    assert.equal(blocked.status, 429);
    assert.ok(Number(blocked.headers.get('retry-after')) >= 1);
    assert.equal((await call('POST', '/append', { body })).status, 200, 'valid token is never limited');
    assert.equal(calls.length, 1);
    assert.equal((await call('GET', '/health', { token: null })).status, 200);
  });
});

test('TRUST_PROXY keys failures on the first X-Forwarded-For address', async () => {
  const body = { connector: 'c1', texts: ['hi'] };
  const bad = (ip) => ({ body, token: 'wrong', headers: { 'X-Forwarded-For': `${ip}, 10.0.0.1` } });
  await withApp({ app: { limiter: new FailureLimiter({ max: 2 }), trustProxy: true } }, async ({ call }) => {
    for (let i = 0; i < 2; i++) assert.equal((await call('POST', '/append', bad('1.1.1.1'))).status, 401);
    assert.equal((await call('POST', '/append', bad('1.1.1.1'))).status, 429);
    assert.equal((await call('POST', '/append', bad('2.2.2.2'))).status, 401, 'other client unaffected');
  });
  await withApp({ app: { limiter: new FailureLimiter({ max: 2 }) } }, async ({ call }) => {
    for (let i = 0; i < 2; i++) assert.equal((await call('POST', '/append', bad(`3.3.3.${i}`))).status, 401);
    assert.equal((await call('POST', '/append', bad('4.4.4.4'))).status, 429, 'header ignored by default');
  });
});
