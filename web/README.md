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

## Deploy (Linux `192.168.0.8`, passwordless SSH as `aakash`)

The server keeps `~/offnote-web` (this folder's deploy files + the Linux
binary) and a Docker volume for `/data`. After every change: rebuild the
Linux binary, copy everything over, rebuild the image and restart.

```powershell
# From X:\Personal\Offnote\web
$env:GOOS = 'linux'; $env:CGO_ENABLED = '0'
go build -trimpath -ldflags '-s -w' -o offnote-web ./cmd/web
scp offnote-web Dockerfile compose.yaml aakash@192.168.0.8:offnote-web/
ssh aakash@192.168.0.8 'cd ~/offnote-web && docker compose up --build -d && sleep 3 && curl -sf http://localhost:8091/health && docker ps --filter name=offnote-web --format "{{.Status}}"'
```

Open `http://192.168.0.8:8091`. The first account registered is the admin.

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
