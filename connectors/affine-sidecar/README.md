# AFFiNE sidecar

A self-contained HTTP service that talks to AFFiNE over its sync API
(socket.io + Yjs CRDT). This is the **single place AFFiNE credentials
live** - no Offnote client (Android and the Qt desktop app) stores an AFFiNE
email/password/workspace_id anymore; they only know this service's URL, a
bearer token, and a connector *name*.

Everything the sidecar needs is in this one directory - `lib.js` and
`append-core.js` hold the actual sync-protocol logic, `server.js` is the HTTP
layer, `install.sh` sets it all up. Copy (or `git pull`) just this folder onto
the same host as your AFFiNE server.

Timestamped bullets from the desktop app (`- HH:mm:ss note text`) become native
AFFiNE bulleted list items, with multiline text kept in the same item. Older
clients' plain text entries retain their paragraph format. Update this sidecar
alongside the desktop app; existing notes are not rewritten.

## Install / update

```
./install.sh
```

Safe to re-run any number of times - re-running to pick up a code update
won't touch your credentials, port, or token unless you explicitly ask it to:

- `npm install` is idempotent
- `connectors.json` is only ever created from the template on first run,
  never overwritten after
- the token in `.env` is kept as-is unless you pass `--new-token`
- the systemd unit is regenerated and reloaded, not duplicated
- the service is restarted (brief, sub-second downtime), never left half-updated

`loginctl enable-linger` is applied so the service survives you logging out
of SSH, and it comes back after a reboot.

Options:

```
./install.sh --port 9000      # change the listening port
./install.sh --host 100.x.y.z # bind address (default 127.0.0.1, see below)
./install.sh --new-token      # rotate the sidecar token (update your clients after)
```

At the end of every run it prints how the service is bound and the token -
copy the token now; it is stored only in `.env` (mode 600).

## Network binding and TLS in front (HOST)

The sidecar listens on `HOST` (from `.env`, default `127.0.0.1`, loopback
only) and serves plain HTTP. Pick one:

- **Recommended:** keep `HOST=127.0.0.1` and terminate TLS in front of it,
  e.g. `tailscale serve --bg --https=443 http://127.0.0.1:8787` (or Caddy /
  nginx), then use the resulting `https://` URL as the client's `sidecar_url`.
  Note the sidecar then sees every request from 127.0.0.1, so failed-auth
  counting is shared across all clients (requests with a valid token are never
  rate-limited, so real clients are not locked out by someone else's bad
  tokens). If the proxy sets `X-Forwarded-For`, add `TRUST_PROXY=1` to `.env`
  to count failures per first forwarded address instead. It is off by default;
  enable it only when the proxy is the sole way to reach the sidecar, since
  otherwise clients could spoof the header.
- Debug/legacy only: set `HOST` to the host's tailnet (or LAN) IP to serve
  plain HTTP on that one address (`./install.sh --host <ip>`). Updated Android
  release builds refuse `http://` URLs, so this works only for debug builds
  and the desktop client.
- `HOST=0.0.0.0` binds every interface; avoid it.

**Upgrading an existing install:** before 1.2.0 the sidecar listened on all
interfaces. Set `HOST` explicitly in `.env` (or pass `--host`) when you
upgrade, or remote clients will stop connecting. To avoid a surprise outage,
`install.sh` keeps the old `0.0.0.0` binding (with a warning) when it finds
an existing `.env` that has no `HOST` line; change it once you have chosen.
If you start `node server.js` yourself or via your own unit, add `HOST` to its
environment.

## AFFiNE TLS

Connections to AFFiNE verify the server certificate by default. For an AFFiNE
instance with a private CA or self-signed certificate, add per connector:

```json
"ca_file": "/path/to/ca.pem"
```

Only as a last resort, `"insecure_tls": true` disables verification for that
connector's requests (and only those; a warning is logged at startup). Nothing
is changed process-wide.

## Configure

The first `./install.sh` run creates `connectors.json` from
`connectors.example.json` (gitignored - this file holds real credentials).
Edit it with one entry per named connector:

```json
{
  "affine_braindump": {
    "type": "affine",
    "email": "you@example.com",
    "password": "your-affine-password",
    "workspaceId": "your-workspace-id",
    "journal": true
  }
}
```

Use `"pageId": "..."` instead of `"journal": true` to target a fixed page.
`connectors.json` is re-read on every request, so edits apply without a
restart - only changing the port or rotating the token needs `./install.sh`
again.

## What address do I put in a client's `sidecar_url`?

Whatever address that specific device can route to this host over:

- Same LAN as the server → the LAN IP `install.sh` prints (e.g. `<lan-ip>`)
- Elsewhere, over Tailscale → the Tailscale IP or MagicDNS hostname of the
  server (or your `tailscale serve` HTTPS URL)

This requires `HOST` to cover that address (see above).

There's no single right answer here since it depends on your network - this
is not something an install script can decide for you, only surface the
options.

If you serve plain HTTP, Android additionally requires a
cleartext-traffic exception naming whichever host/IP you use (see
`android-offnote/app/src/debug/res/xml/network_security_config.xml`, which is
gitignored precisely so a private host never ends up in the public repo).

## API

`POST /append`, header `Authorization: Bearer <AFFINE_SIDECAR_TOKEN>`, JSON body:

```json
{
  "connector": "affine_braindump",
  "texts": ["note text"],
  "date": "2026-09-13"
}
```

The optional `date` selects the journal day in `YYYY-MM-DD` format. Offnote
sends the note's local saved day so a retry goes to the original journal. Older
clients may omit it and retain the connector's configured date or today's date.

Optional `client_id` (string, 1-128 chars) makes the call idempotent: a retry
with the same `client_id` and connector returns the earlier result without
appending again. The last 5000 ids are kept in `client-ids.json` next to
`connectors.json` (override with `LEDGER_PATH`). Only successes are recorded.

Returns `{ "ok": true, "pageId": "...", "block_id": "..." }` on a verified
round-trip (`block_ids` lists every created block; a repeat adds
`"duplicate": true`). Errors are stable codes, never raw messages:

| Status | `error` |
| --- | --- |
| 400 | `invalid_request` |
| 401 | `unauthorized` |
| 404 | `unknown_connector`, `not_found` |
| 429 | `rate_limited` (with `Retry-After`; too many failed auths from one client; valid tokens are never limited) |
| 500 | `server_misconfigured`, `internal_error` |
| 502 | `upstream_failed` (`{ "ok": false, ... }`; details in the server log) |

`GET /health` returns `{ "ok": true, "api": 2, "features": ["client_id", "block_id"] }`
with no auth, for a liveness check. Older sidecars return only `{ "ok": true }`.

## Tests

`npm test` (offline; no AFFiNE or network needed).
