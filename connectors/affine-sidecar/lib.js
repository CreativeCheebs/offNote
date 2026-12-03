// Shared helpers for AFFiNE self-hosted API access (v0.27.4)
import fs from 'node:fs';
import http from 'node:http';
import https from 'node:https';
import { io } from 'socket.io-client';
import * as Y from 'yjs';

export const CLIENT_VERSION = process.env.AFFINE_CLIENT_VERSION || '0.27.4';

// A request context is `{ base, tls }`, built per job by makeContext(). All
// network helpers take it explicitly: nothing connector-specific lives in
// process-wide state, so concurrent jobs for different connectors cannot
// cross, and TLS relaxation can never leak to other connectors or libraries.

const warnedInsecure = new Set();

/**
 * Per-connector TLS options. Verification is ON by default. `ca_file` adds a
 * PEM CA bundle/self-signed cert to trust for this connector only;
 * `insecure_tls: true` disables verification for this connector only (loud,
 * one-time warning).
 */
export function tlsOptions(conn = {}, name = '(unnamed)') {
  const opts = { rejectUnauthorized: true };
  if (conn.ca_file) {
    try {
      opts.ca = fs.readFileSync(conn.ca_file);
    } catch (e) {
      throw new Error(`cannot read ca_file for connector '${name}' (${e.code || 'error'})`);
    }
  }
  if (conn.insecure_tls === true) {
    opts.rejectUnauthorized = false;
    if (!warnedInsecure.has(name)) {
      warnedInsecure.add(name);
      console.error(
        `[affine-sidecar] WARNING: connector '${name}' has insecure_tls=true - TLS certificate ` +
          'verification is DISABLED for its requests. Prefer "ca_file" with your CA/self-signed cert.',
      );
    }
  }
  return opts;
}

/** Build the per-job context. `base` has no hardcoded default on purpose. */
export function makeContext(job = {}, name) {
  const raw = job.base || job.url || process.env.AFFINE_BASE;
  if (!raw) {
    throw new Error(
      'no AFFiNE base URL - configure a "base" field on the connector, ' +
        'or set the AFFINE_BASE env var (CLI use only)',
    );
  }
  // Strip trailing slashes - "url/" + "/api/..." would double up.
  return { base: String(raw).replace(/\/+$/, ''), tls: tlsOptions(job, name) };
}

// Minimal request helper over node http(s) so TLS options stay scoped to this
// one request (global fetch cannot take per-request TLS options without an
// extra dependency).
function httpRequest(ctx, urlPath, { method = 'GET', headers = {}, body } = {}) {
  const url = new URL(ctx.base + urlPath);
  const mod = url.protocol === 'https:' ? https : http;
  const payload = body === undefined ? undefined : Buffer.from(body);
  return new Promise((resolve, reject) => {
    const req = mod.request(
      url,
      {
        method,
        headers: { ...headers, ...(payload ? { 'Content-Length': payload.length } : {}) },
        timeout: 30000,
        ...(url.protocol === 'https:' ? ctx.tls : {}),
      },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () =>
          resolve({
            status: res.statusCode,
            ok: res.statusCode >= 200 && res.statusCode < 300,
            setCookies: res.headers['set-cookie'] || [],
            text: Buffer.concat(chunks).toString('utf8'),
          }),
        );
        res.on('error', reject);
      },
    );
    req.on('timeout', () => req.destroy(new Error('request timeout')));
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

export async function signIn(ctx, email, password) {
  const res = await httpRequest(ctx, '/api/auth/sign-in', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password }),
  });
  // Never include the response body: it is upstream-controlled text.
  if (!res.ok) throw new Error(`sign-in failed: ${res.status}`);
  const cookie = res.setCookies.map((c) => c.split(';')[0]).join('; ');
  const csrf = (cookie.match(/affine_csrf_token=([^;]+)/) || [])[1];
  const user = JSON.parse(res.text);
  return { cookie, csrf, user };
}

export async function gql(ctx, session, query, variables) {
  const res = await httpRequest(ctx, '/graphql', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: session.cookie,
      'x-affine-csrf-token': session.csrf,
    },
    body: JSON.stringify({ query, variables }),
  });
  const json = JSON.parse(res.text);
  if (json.errors) throw new Error('GraphQL error: ' + JSON.stringify(json.errors));
  return json.data;
}

export function connect(ctx, session) {
  return new Promise((resolve, reject) => {
    const socket = io(ctx.base, {
      transports: ['websocket'],
      extraHeaders: { Cookie: session.cookie },
      ...ctx.tls,
    });
    const timer = setTimeout(() => {
      socket.close();
      reject(new Error('socket connect timeout'));
    }, 15000);
    socket.on('connect', () => {
      clearTimeout(timer);
      resolve(socket);
    });
    socket.on('connect_error', (e) => {
      clearTimeout(timer);
      socket.close();
      reject(e);
    });
  });
}

// Promisified emit with ack
export function emit(socket, event, payload) {
  return new Promise((resolve, reject) => {
    socket.timeout(15000).emit(event, payload, (err, ack) => {
      if (err) return reject(err);
      resolve(ack);
    });
  });
}

export async function joinWorkspace(socket, workspaceId) {
  return emit(socket, 'space:join', {
    spaceType: 'workspace',
    spaceId: workspaceId,
    clientVersion: CLIENT_VERSION,
  });
}

export async function loadDoc(socket, workspaceId, docId) {
  const ack = await emit(socket, 'space:load-doc', {
    spaceType: 'workspace',
    spaceId: workspaceId,
    docId,
  });
  return ack; // { data: { missing, state, timestamp } } or { error }
}

export async function pushDocUpdate(socket, workspaceId, docId, update /* Uint8Array */) {
  const ack = await emit(socket, 'space:push-doc-update', {
    spaceType: 'workspace',
    spaceId: workspaceId,
    docId,
    update: Buffer.from(update).toString('base64'),
  });
  return ack;
}

export { Y };
