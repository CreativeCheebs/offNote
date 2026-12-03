// Tiny HTTP sidecar for AFFiNE delivery from every Offnote client (Android and
// the Qt desktop app) - see connectors.example.json for the server-side
// connector config shape.
//
// Runs *next to* the AFFiNE server, so clients only ever make a plain HTTP
// POST naming a connector - the socket.io + Yjs CRDT sync logic and the AFFiNE
// credentials both stay server-side. A client only knows the sidecar's URL, a
// bearer token, and a connector name.
//
// Auth: a single shared bearer token (AFFINE_SIDECAR_TOKEN env var), compared
// in constant time, with a per-IP failed-auth limiter
// (valid tokens are never limited; TRUST_PROXY=1 keys on X-Forwarded-For). By default the service
// listens on 127.0.0.1 only; set HOST to expose it (see README).
//
// Errors returned to clients are stable codes only (invalid_request,
// unauthorized, ...). Details go to the server log, never note text or tokens.
//
// Usage:
//   AFFINE_SIDECAR_TOKEN=<random-string> PORT=8787 HOST=127.0.0.1 node server.js
import http from 'http';
import fs from 'fs';
import path from 'path';
import { fileURLToPath, pathToFileURL } from 'url';
import { appendNote as realAppendNote } from './append-core.js';
import { appendJob, validJournalDate } from './request.js';
import { tokenMatches, FailureLimiter } from './auth.js';
import { Ledger } from './ledger.js';
import { tlsOptions } from './lib.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

export const API_VERSION = 2;
export const FEATURES = ['client_id', 'block_id'];
const MAX_CLIENT_ID = 128;

function readBody(req) {
  return new Promise((resolve, reject) => {
    let buf = '';
    req.setEncoding('utf8');
    req.on('data', (d) => {
      buf += d;
      if (buf.length > 1_000_000) req.destroy(new Error('body too large'));
    });
    req.on('end', () => resolve(buf));
    req.on('error', reject);
  });
}

function send(res, status, body, extraHeaders = {}) {
  const json = JSON.stringify(body);
  res.writeHead(status, {
    'Content-Type': 'application/json',
    'Content-Length': Buffer.byteLength(json),
    ...extraHeaders,
  });
  res.end(json);
}

// Log an error without echoing anything that could carry note text or tokens
// beyond a short, single-line message.
function logError(context, e) {
  const msg = String(e?.message ?? e).replace(/\s+/g, ' ').slice(0, 300);
  console.error(`[affine-sidecar] ${context}: ${msg}`);
}

// Limiter key: the socket address, or with TRUST_PROXY the first
// X-Forwarded-For address (behind a local reverse proxy every socket is loopback).
function clientKey(req, trustProxy) {
  if (trustProxy) {
    const first = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim();
    if (first) return first.slice(0, 64);
  }
  return req.socket.remoteAddress || 'unknown';
}

/**
 * Build the HTTP server. Options exist so tests can inject a stub appendNote
 * and temp paths; production use goes through the defaults below.
 */
export function createApp({
  token,
  connectorsPath = path.join(__dirname, 'connectors.json'),
  ledgerPath = path.join(path.dirname(connectorsPath), 'client-ids.json'),
  appendNote = realAppendNote,
  limiter = new FailureLimiter(),
  trustProxy = false,
} = {}) {
  const ledger = new Ledger(ledgerPath);
  const inflight = new Map(); // ledger key -> Promise<result>

  // Throws (never exits the process) so a config mistake fails just the one
  // request, instead of taking the whole server down.
  function loadConnectors() {
    if (!fs.existsSync(connectorsPath)) {
      throw new Error(`no connector config at ${connectorsPath} (copy connectors.example.json)`);
    }
    return JSON.parse(fs.readFileSync(connectorsPath, 'utf8'));
  }

  // Reloaded per-request (cheap, small file) so editing connectors.json takes
  // effect without restarting the process.
  const connector = (name) => loadConnectors()[name];

  async function runAppend(key, job) {
    const result = await appendNote(job);
    if (key) {
      try {
        ledger.set(key, result);
      } catch (e) {
        logError('could not persist idempotency ledger', e);
      }
    }
    return result;
  }

  const server = http.createServer(async (req, res) => {
    try {
      if (req.method === 'GET' && req.url === '/health') {
        return send(res, 200, { ok: true, api: API_VERSION, features: FEATURES });
      }

      if (req.method !== 'POST' || req.url !== '/append') {
        return send(res, 404, { error: 'not_found' });
      }

      // A valid token is never rate-limited; only failed attempts are counted.
      if (!tokenMatches(req.headers['authorization'], token)) {
        const ip = clientKey(req, trustProxy);
        const wait = limiter.retryAfter(ip);
        if (wait > 0) {
          return send(res, 429, { error: 'rate_limited' }, { 'Retry-After': String(wait) });
        }
        limiter.fail(ip);
        return send(res, 401, { error: 'unauthorized' });
      }

      let body;
      try {
        body = JSON.parse(await readBody(req));
      } catch {
        return send(res, 400, { error: 'invalid_request' });
      }
      if (!body || typeof body !== 'object' || Array.isArray(body)) {
        return send(res, 400, { error: 'invalid_request' });
      }

      const { connector: connectorName, texts, date, client_id: clientId } = body;
      if (typeof connectorName !== 'string' || !connectorName) {
        return send(res, 400, { error: 'invalid_request' });
      }
      if (!Array.isArray(texts) || !texts.some((t) => typeof t === 'string' && t.trim())) {
        return send(res, 400, { error: 'invalid_request' });
      }
      if (date !== undefined && !validJournalDate(date)) {
        return send(res, 400, { error: 'invalid_request' });
      }
      if (
        clientId !== undefined &&
        (typeof clientId !== 'string' || clientId.length < 1 || clientId.length > MAX_CLIENT_ID)
      ) {
        return send(res, 400, { error: 'invalid_request' });
      }

      let conn;
      try {
        conn = connector(connectorName);
      } catch (e) {
        logError('connector config unreadable', e);
        return send(res, 500, { error: 'server_misconfigured' });
      }
      if (!conn) return send(res, 404, { error: 'unknown_connector' });
      if (conn.type !== 'affine') return send(res, 400, { error: 'invalid_request' });

      const key = clientId === undefined ? null : `${connectorName}\n${clientId}`;
      const earlier = key && ledger.get(key);
      if (earlier) return send(res, 200, { ok: true, ...earlier, duplicate: true });

      try {
        let pending = key && inflight.get(key);
        const owner = !pending;
        if (owner) {
          pending = runAppend(key, { ...appendJob(conn, texts, date), name: connectorName });
          if (key) {
            inflight.set(key, pending);
            pending.then(
              () => inflight.delete(key),
              () => inflight.delete(key),
            );
          }
        }
        const result = await pending;
        return send(res, 200, { ok: true, ...result, ...(owner ? {} : { duplicate: true }) });
      } catch (e) {
        logError(`append via '${connectorName}' failed`, e);
        return send(res, 502, { ok: false, error: 'upstream_failed' });
      }
    } catch (e) {
      logError('request handler failed', e);
      if (!res.headersSent) send(res, 500, { error: 'internal_error' });
    }
  });
  server.flushLedger = () => ledger.flush();
  return server;
}

function main() {
  const PORT = Number(process.env.PORT || 8787);
  const HOST = process.env.HOST || '127.0.0.1';
  const TOKEN = process.env.AFFINE_SIDECAR_TOKEN;
  if (!TOKEN) {
    console.error('[affine-sidecar] AFFINE_SIDECAR_TOKEN is required');
    process.exit(1);
  }
  const connectorsPath = process.env.CONNECTORS_PATH || path.join(__dirname, 'connectors.json');

  // Surface the one-time insecure_tls warnings at startup, not on first use.
  try {
    for (const [name, conn] of Object.entries(JSON.parse(fs.readFileSync(connectorsPath, 'utf8')))) {
      if (conn?.type === 'affine') tlsOptions(conn, name);
    }
  } catch (e) {
    logError('startup connector check', e);
  }

  const server = createApp({
    token: TOKEN,
    connectorsPath,
    trustProxy: process.env.TRUST_PROXY === '1',
    ...(process.env.LEDGER_PATH ? { ledgerPath: process.env.LEDGER_PATH } : {}),
  });
  for (const sig of ['SIGTERM', 'SIGINT']) {
    process.on(sig, () => {
      try {
        server.flushLedger();
      } catch (e) {
        logError('ledger flush on shutdown', e);
      }
      process.exit(0);
    });
  }
  server.listen(PORT, HOST, () => {
    console.log(`[affine-sidecar] listening on ${HOST}:${PORT}, connectors from ${connectorsPath}`);
    if (HOST === '0.0.0.0' || HOST === '::') {
      console.log('[affine-sidecar] WARNING: bound to all interfaces over plain HTTP; restrict with HOST or a firewall');
    }
  });

  // Defense in depth: a single bad request should never take the whole service
  // down. Log and keep serving rather than crashing the process.
  process.on('uncaughtException', (e) => logError('uncaught exception (still running)', e));
  process.on('unhandledRejection', (e) => logError('unhandled rejection (still running)', e));
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main();
