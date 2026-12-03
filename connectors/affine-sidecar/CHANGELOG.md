# Changelog

All notable changes to the AFFiNE sidecar. Format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### 1.2.0 (not released)

#### Security
- Failed-auth limiting no longer locks out valid clients: requests with a valid
  token are never rate-limited; optional `TRUST_PROXY=1` keys failures on
  `X-Forwarded-For` (off by default).
- A corrupt idempotency ledger is renamed to `client-ids.json.corrupt-<ts>`
  with a warning instead of being overwritten; ledger writes are coalesced
  (500 ms) and flushed on SIGTERM/SIGINT.
- Docs: `tailscale serve` (https) is the recommended setup; plain http on the
  tailnet IP is debug/legacy only because updated Android release builds
  refuse `http://`. Both clients now send `client_id` for idempotent retries.
- TLS certificate verification is now on by default. The process-wide
  `NODE_TLS_REJECT_UNAUTHORIZED=0` is removed. Per connector, `ca_file` trusts
  a PEM CA/self-signed cert, and `insecure_tls: true` explicitly disables
  verification for that connector only (loud startup warning).
- The server binds to `HOST` (default `127.0.0.1`) instead of all interfaces.
  **Existing deployments must set `HOST` explicitly** (see README).
- Bearer token compared in constant time; repeated failed auth from one IP
  returns 429 with `Retry-After`.
- Clients get stable error codes (`invalid_request`, `unauthorized`,
  `rate_limited`, `unknown_connector`, `upstream_failed`, ...) instead of raw
  error messages or upstream bodies. Details are logged server-side only.
- `install.sh` sets `connectors.json` to mode 600 and tells you to copy the
  token when it prints it. Private hostnames/IPs removed from tracked files.

#### Added
- `POST /append` accepts an optional `client_id` (string, 1-128 chars). Repeats
  return the earlier result without appending again (persistent ledger of the
  last 5000 ids, `client-ids.json`, or `LEDGER_PATH`). Responses may include
  `block_id` (and `block_ids`); duplicates add `duplicate: true`.
- `GET /health` now also returns `api: 2` and `features: ["client_id","block_id"]`.
- `install.sh --host`, `HOST` in `.env`, and `node --test` suite.

#### Fixed
- Concurrent appends to connectors with different `base` URLs could cross
  because the base was held in a global env var; it is now passed per request.

#### Changed
- A request with no non-empty `texts` now returns 400 `invalid_request`
  (previously 502).
