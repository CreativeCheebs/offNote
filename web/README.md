# Offnote web

Self-hosted companion to the Offnote notes apps: sign in, capture and
browse notes in one timeline grouped by day, filter by tags, date, text
and place, see per-place counts, change settings. Notes also sync in from
other devices. Note text is immutable; pin, archive (with Undo) and saved
searches are this web view's own organization. One user = one SQLite file.

Stack: one static Go binary (stdlib `net/http`, `modernc.org/sqlite`,
bcrypt sessions), server-rendered pages with local CSS and a
small `app.js`. No Node build, no CDN, system fonts only. Keyboard: Ctrl/Cmd+Enter
saves, `c` focuses the composer, `/` focuses search, Esc leaves the
composer. Capture, search and archive work with JavaScript off. Clipboard buttons,
sign-in QR codes and individual device management need JavaScript.
Search uses FTS5 and optional meaning search. Select a hashtag in a note
to filter the list, or use the layout switcher above the composer.

## Appearance

In **Settings → Appearance**, choose System, Light, Dark, Paper, Sage or Night.
The three reading themes show a sample note. Open **Reading options** to try
different note sizes, line spacing, typefaces and contrast, then choose
**Save theme**. **Reset reading options** restores the selected theme's defaults.
The web app remembers the settings for each theme in your account. Android and
Windows keep their own choices. Saving a theme also works without JavaScript.

## Run locally

```sh
cd web
go test ./...
go run ./cmd/web            # :8080, ./data
```

## Link the desktop app

Sign in to the web companion, open **Settings**, and choose **Connect
desktop**. Enter the displayed server URL and code in Offnote on the PC under
**Settings → Sync → One-time code from web Settings**. The code expires in
10 minutes and works once. It is returned in a no-store POST response, never in
a URL or QR image. The **Linked devices** list in web Settings can revoke a
device later; **Sign out everywhere** also invalidates pending pairing codes.

## Deploy

Build the Linux binary and Docker image from Windows with:

```powershell
.\build.ps1
```

This writes `release/offnote-web`, `release/Dockerfile`, and
`release/compose.yaml`. It needs Go, but does not require Docker Desktop. Add
`-BuildImage` to also build the local `offnote-web:release` image when Docker
is available. Deployment builds the image on the Linux host from this same
release bundle. Pass the SSH target and an absolute remote directory:

```powershell
.\deploy.ps1 -SshTarget 'user@host' -RemoteDir '/home/user/offnote-web'
```

The deployment uploads to a unique staging directory and uses a remote lock to
prevent concurrent releases. It keeps timestamped copies of the prior files,
rebuilds and restarts the Compose service, then polls the candidate container's
health state for up to 120 seconds (the configured health probe interval is
30 seconds). It also confirms the `/data` mount still
uses the same named volume; on a first install, it checks that the volume has
the expected Compose volume and project labels. If deployment or either check
fails, it restores the prior files and attempts to restart the prior release.
Signals during a rollout also trigger rollback before the deployment lock is
released. The script never
runs `docker compose down -v`; the named `offnote-web-data` volume containing
all SQLite databases remains mounted. Keep real connection details outside
tracked files. The first account registered is the admin.

## Sign in a phone

Web, desktop and phone all use the same account. In **Settings → Sign in a
phone**, choose **Show sign-in code**: the page asks the server for a
one-time code and draws a QR of
`offnote://signin?server=<this address>&code=<code>` in the browser (no
CDN; the generator is `static/qrcodegen.js`, a port of Nayuki's MIT QR
library, checked against the C++ original by `go test`). The code works
once and expires after 10 minutes; the QR disappears then. Scanning signs
in the phone only, not the browser or the PC.

## Shared account settings

`connections`, `routing` and `transcription` (including the AFFiNE sidecar
token and the transcription API key) are stored once per account and every
device adopts them. `GET /api/account/config` returns
`{revision, updated_at, yaml}` (`?known=N` answers 204 when unchanged);
`PUT` with `{base_revision, yaml}` returns `{revision, updated_at}` or 409
with the server's copy. Bodies are capped at 256 KB and only those three
top-level keys are accepted (no YAML anchors, at most 16 levels deep and
20,000 nodes; `transcription.base_url` must be https). Only device tokens
read the full document: a browser session gets a copy without any
`api_key` or `*token*` keys and `"secrets_hidden": true`, so a browser that
writes the whole document back must re-enter them. Web Settings shows
Destinations read-only (edit them on the desktop or phone) and edits
**Voice to text** (https address, model, write-only API key; moving the
address to another host clears the saved key and asks for a new one). The
web saves Voice to text only after a desktop or phone has seeded the account, so a device's destinations are
never replaced by an almost empty document.

## Voice notes and drawings

Pushed notes may carry `kind` (`text`, `voice`, `ink`) and
`attachment {sha256, mime, size}`; pull adds `attachment_available`.
Devices upload the file with `PUT /api/attachments/{sha256}` (device token,
raw body, `audio/mp4`, `audio/mpeg`, `audio/aac`, `audio/ogg`,
`audio/webm`, `audio/wav` or `image/png`, at most 50 MB). The server checks
the hash before keeping the file at
`<OFFNOTE_DATA>/attachments/user_<id>/<sha256>`. The timeline plays audio,
shows drawings, and says "Audio not uploaded yet" until the file arrives.
Each account may store up to `OFFNOTE_ATTACHMENT_QUOTA_MB` (default 5120,
i.e. 5 GB; a full quota answers 507), upload two files at a time, and
uploads stop while the data volume has less than 1 GB free.

## Behind a proxy or Docker

Rate limits for signed-in requests count per account. Sign-in and code
redemption count per client address. Under Docker's default bridge
networking (`compose.yaml` publishes a port), the address the server sees
can be the Docker gateway for every client, so those per-address limits are
then shared by everyone on the network. `X-Forwarded-For` is ignored unless
the connecting address is listed in `OFFNOTE_TRUSTED_PROXIES` (comma list
of IPs or CIDRs, for example the reverse proxy in front of the container);
never list addresses that untrusted clients can connect from.

## Data

`OFFNOTE_DATA` (default `./data`, `/data` in the container) holds
`auth.db` (users, sessions), `notes/user_<id>.db` (notes, shared account
settings including their secrets) and `attachments/user_<id>/` (voice
recordings and drawings). Back the volume up;
never ship live database files — copy them out stopped, or `VACUUM INTO`
a backup first.

## Sync (server is the hub)

`POST /api/sync/push {notes: [{uuid, body, created_at, location,
tags}]}` stores what it has not seen (first write wins);
`GET /api/sync/pull?cursor=0&limit=` returns rows and a `next_cursor`;
pass that cursor on subsequent requests. The server insertion order includes
late offline uploads, regardless of their capture date. Dedupe is by
client-minted UUID; bodies are immutable.
Archive, pins and saved searches stay local to each web user.

## Meaning search (optional)

Point Settings at any OpenAI-compatible `/embeddings` endpoint (Ollama,
a llama.cpp server, vLLM) to search by meaning instead of words. New notes
are embedded on save; adding the endpoint later backfills everything
(Settings saves trigger it, or use Index past notes). Without an endpoint
the Meaning toggle falls back to keyword search with a notice. Vectors stay
in each user's own database (`embeddings_reserved` table).
