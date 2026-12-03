# Offnote web — security + performance audit (Round 2)

Scope: `handler.go`, `auth.go`, `notes.go`, `db.go`, `Dockerfile`, `compose.yaml`, `README.md`. Product context from `debate-round1-*.md` only; no UX relitigation.

## 1. Authentication / sessions

- **CRITICAL — no rate limiting on `/login`, `/register`, `/api/*`.** `bcrypt.CompareHashAndPassword` per attempt gives cheap CPU-DoS + online guessing on a LAN box. *Fix:* per-IP token bucket on login/register (e.g. 10/min, 429 + `Retry-After`). *Verify:* flood `POST /login` with wrong passwords, expect 429s and flat CPU.
- **SHOULD — first-user-admin race.** `Register` does `SELECT COUNT(*)` then `INSERT` outside a transaction; two concurrent first registers both read 0 and both become admin. *Fix:* wrap count+insert in a transaction or disable open registration once a user exists. *Verify:* fire two concurrent `POST /register` on a fresh `auth.db`, check `is_admin` rows.
- **SHOULD — cookie has no `Secure` (known, deliberate).** `HttpOnly` + `SameSite=Lax` is right; cleartext LAN means any LAN sniffer steals the 30-day bearer token. *Fix:* keep as-is only behind `tailscale serve`/reverse-proxy TLS, then set `Secure`. *Verify:* `curl -i` shows `Set-Cookie` without `Secure`; confirm cookie stops working / is set once TLS terminates.
- **SHOULD — session lifecycle is lazy.** 30-day expiry checked only on use, expired rows never purged, logout kills one token only, no "log out everywhere", no rotation. *Fix:* startup/periodic `DELETE FROM sessions WHERE expires_at < now`, add `EndAllSessions`. *Verify:* insert an expired session, confirm it lingers in `sessions` until next use.
- **NIT — password policy is length-only (min 8).** No max; bcrypt silently truncates past 72 bytes, so `password…X` variants collide. *Fix:* enforce 8–72 bytes, `TrimSpace` usernames. *Verify:* register with 100-char password, confirm a 72-char prefix also logs in (before fix).

## 2. Injection / XSS

- **SHOULD — FTS5 `MATCH ?` is parameterised (good) but raw syntax reaches FTS5.** `buildWhere` binds `f.Query` into `MATCH ?`, so no SQLi — but quotes, `*`, `OR`, `NEAR(` throw FTS5 syntax errors, and the page path turns them into "Could not load notes" / 500. *Fix:* sanitise by wrapping user terms in double quotes / escaping `"` before MATCH. *Verify:* search `"`, `*`, `OR` and watch for 500 vs results.
- **NIT — template escaping is correct; one URL-context gap.** `{{.Body}}`, `{{.Location}}`, chips all render in HTML-text context under `html/template`, so XSS is escaped. But `index.html` builds `href="/tag/{{.Name}}"` without URL-escaping, and the tag regex permits `/`, so tag `a/b` breaks routing (low severity: charset `[A-Za-z0-9_/-]` excludes quotes/brackets). *Fix:* `{{.Name | urlquery}}` in hrefs. *Verify:* create `#a/b` note, click sidebar new-window link, observe 404/misroute.
- **NIT — `Near` LIKE wildcards unescaped.** `"%" + near + "%"` lets `%`/`_` over-match. *Fix:* escape `%_\` in `f.Near`. *Verify:* search `near=%`, confirm it matches everything.
- **SHOULD — `embed_url` is user-controlled SSRF.** Any signed-in user sets an arbitrary server-side fetch target (LAN-reachable via `host.docker.internal`). *Fix:* validate scheme/host against an allowlist, deny loopback unless explicitly enabled. *Verify:* set `embed_url` to a LAN-internal port and observe the server dialling it.

## 3. Data loss / backup

- **CRITICAL — `docker compose down -v` deletes everything.** `auth.db` + all `notes/user_<id>.db` live only in the named volume `offnote-web-data`. *Fix:* document `down` (never `-v`) and add a host bind-mount or scheduled `VACUUM INTO` dump. *Verify:* `docker volume inspect`, rehearse backup + restore of one user DB.
- **SHOULD — no in-app backup/export.** Hoarder-round-1 demands boring full export; today the only path is manual volume copy. *Fix:* add JSON export endpoint (body, tags, dates, location). *Verify:* export a seeded account, reimport-checksum note count.
- **SHOULD — pre-migration `.bak-v<N>` is a raw file copy of a WAL-mode DB.** `db.go:backup` copies the main file only, omitting `-wal`/`-shm`, so the backup may be unrestorable. *Fix:* `CHECKPOINT(TRUNCATE)` or `VACUUM INTO backup` before stepping. *Verify:* run a v1→v2 migration under write load, then open the `.bak` with `PRAGMA integrity_check`.
- **NIT — user DB filename is keyed to `auth.db` row id.** Restoring one DB without the other silently orphans notes. *Fix:* export includes username/id mapping. *Verify:* restore a single `user_1.db` against a fresh `auth.db`.

## 4. Performance at hoarder scale (2k notes)

- **CRITICAL — semantic search loads 500 full notes per keystroke.** `SemanticList` calls `List` with `Limit 500`, each row then pays `tagsFor` (one query/note) + `loadVectors`, plus in-Go O(n·d) cosine and insertion sort — on every 300ms htmx keystroke. *Fix:* cap candidates (e.g. 100), batch tags in one JOIN, debounce/cancel in-flight `/partials/notes`. *Verify:* seed 2k notes with vectors, time one semantic query + count SQL statements.
- **SHOULD — N+1 `tagsFor` in every `List`.** 20 notes/page = 20 extra queries; 500 candidates = 500. *Fix:* single `SELECT note_id,name,auto … WHERE note_id IN (…)` mapped in Go. *Verify:* log query count for one page load before/after.
- **SHOULD — unbounded `MissingEmbeddings(udb, 1<<30)`.** Settings page + API load every unindexed id/body to count them. *Fix:* `SELECT COUNT(*) …` for the badge, paginate the list. *Verify:* settings-page latency with 2k unindexed notes.
- **NIT — `wordHit` compiles one regexp per known tag per ingest.** Fine at 30 tags, O(tags) compile at 300. *Fix:* precompile once per ingest or substring prefilter. *Verify:* time ingest with 500 tags.
- **NIT — htmx fragment weight.** Each keystroke returns full bodies; fine on LAN, wasteful on tail. Mitigated by pagination caps above; no further action.

## 5. Container hygiene

- **SHOULD — no `healthcheck` in compose** (only `GET /health` exists). A wedged binary looks `Up` forever. *Fix:* add `healthcheck: test: ["CMD", "/offnote-web"...]` — needs an exec-able probe in scratch, or `curl`-less `wget`; simplest is a tiny `/health` check via compose `test`. *Verify:* `docker ps` shows `healthy`, kill-path test flips to `unhealthy`.
- **SHOULD — scratch image runs as root, no CA certs/tzdata.** Minimal surface (good) but HTTPS embedding endpoints fail TLS verify and file ownership defaults to root. *Fix:* `USER 65532`, copy `ca-certificates.crt`. *Verify:* point `embed_url` at an `https://` endpoint, confirm failure before / success after; `docker exec whoami`.
- **SHOULD — no log rotation.** `log.Printf` → stdout with default `json-file` grows unbounded. *Fix:* `logging: options: {max-size: "10m", max-file: "3"}`. *Verify:* `docker inspect` logging options.
- **NIT — `restart: unless-stopped` is correct; `extra_hosts: host-gateway` is the right LAN-embeddings call.** Keep both.

## 3 decisions I refuse to make alone (owner calls)

1. **Open registration vs invite-only** after first admin: lock `/register` or keep open — changes threat model, not just code.
2. **TLS story for 192.168.0.8:8091**: `tailscale serve`, LAN reverse proxy, or accept cleartext LAN — decides whether `Secure` cookies are possible.
3. **Backup/export ownership**: named volume + manual dumps vs bind-mount vs in-app one-click export — decides what "never lose a decade of notes" promises.
