# Offnote web

Self-hosted companion to the Offnote notes apps: sign in, capture and
browse notes in one timeline grouped by day, filter by tags, date, text
and place, see per-place counts, change settings. Notes also sync in from
other devices. Note text is immutable; pin, archive (with Undo) and saved
searches are this web view's own organization. One user = one SQLite file.

Stack: one static Go binary (stdlib `net/http`, `modernc.org/sqlite`,
bcrypt sessions), server-rendered pages with hand-rolled CSS (the "Pine &
Marigold" theme in `docs/design/REDESIGN-SPEC.md`, light and dark) and a
small `app.js`. No Node build, no CDN, system fonts only. Keyboard: Ctrl/Cmd+Enter
saves, `c` focuses the composer, `/` focuses search, Esc leaves the
composer. Everything works with JavaScript off. Vector /
semantic search is future work: the schema already reserves an
`embeddings_reserved` table, and search today is FTS5 + keyword
auto-tagging against the existing tag list.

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

## Data

`OFFNOTE_DATA` (default `./data`, `/data` in the container) holds
`auth.db` (users, sessions) and `notes/user_<id>.db`. Back the volume up;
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
