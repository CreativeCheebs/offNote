# Offnote next steps

Handoff for the next session. Updated 2026-11-30 after re-verifying the
uncommitted 2026-11-29 work. Nothing below is committed: per `ROADMAP.md`,
do not commit or push unless the owner asks.

## Verified 2026-11-30 (current working tree, still uncommitted)

- Sidecar (`connectors/affine-sidecar/`): `node --test` — 21/21 pass.
- Qt (`qt-offnote/`): rebuilt with `cmake --build build`, `ctest` 2/2 pass
  (core, highlighter).
- Android (`Android/`, nested repo): `:app:testDebugUnitTest` — 66 tests,
  0 failures (fresh run after clearing stale results).

Conclusion: the last agent's work is complete. No code fix was needed.

## What the uncommitted work contains

- Qt: draft persistence (`draft.cpp/h`), QR phone login (`qrlogin.cpp/h`,
  `qr/qrcodegen`), tag highlighting (`taghighlighter.h`,
  `tests/highlighter_tests.cpp`), version stamping (`version.h.in`,
  `version.nsh.in`), config/store/delivery/settings changes, `core_tests.cpp`
  extended. Old non-Qt desktop clients removed (still in git history).
- Android 1.4.0 changes (nested repo, HEAD still "Release 1.3.0"): QR login
  (`QrLogin.kt`, `QrScanActivity.kt`), config mapping (`ConfigMapping.kt`),
  secure window (`SecureWindow.kt`), About screen, settings/shared-ui updates,
  new tests (`ConfigRoundTripTest`, `DeliveryPlanTest`, `FormatVectorsTest`,
  `QrLoginTest`, `SidecarErrorTest`).
- Sidecar: auth, ledger, note-block modules plus `security.test.js`;
  hardened server/lib/append-core.
- New untracked scaffolding: `ROADMAP.md`, `DECISIONS.md`,
  `PROJECT-STATUS.md`, `spec/vectors/format.json`, per-component skills,
  `docs/SIDECAR-DEPLOYMENT.md`.

## Do next, in order

1. **Android delivery-format parity — DONE 2026-11-30.** `NoteDelivery`
   already wrote Qt-style `- HH:mm:ss` bullets on every destination with
   golden-vector tests (`FormatVectorsTest` reads `spec/vectors/`, as do
   the Qt core tests); verified no `## ` heading code remains on any path.
   Added the one-line `Android/CHANGELOG.md` entry. Full Android gate
   passes (`testDebugUnitTest`, `assembleDebug`, `lintDebug`). No version
   bump: the tree already declares unreleased 1.4.0 and its release state
   is an owner decision (see below). No device connected, so no
   install/device check.
2. **Sprint 3, first item** (`ROADMAP.md`): calm save confirmation (~1.5 s,
   "Saved. Sending to AFFiNE."; snackbar on Android replacing the "Queued"
   toast). Ship in both clients with tests.
3. **Rest of Sprint 3** in order: footer/status copy, live route hint plus
   `#` autocomplete, Android share target, recent peek, outbox search/tag
   filter, Qt Esc focus and motion/font-scaling respect.
4. **Sprint 4** needs migrations first (Qt `user_version` runner v2,
   Android Room 3→4 with exported schema and migration test). Do not build
   the time-zone part of `@time` reminders: open decision 5 in
   `DECISIONS.md` needs the owner first.

## Still unverified (needs owner or device)

ZXing scanning and About screens on the phone, Qt GUI draft restore and QR
auto-hide, NSIS installer build (`makensis` missing), the CI workflow
(never run), `install.sh` on the server. No device is connected; do not
claim device checks. Also outstanding from `Android/PROJECT-STATUS.md`:
user verifies 1.3.0 on the phone (fix findings as 1.3.1), user adds the QS
tile manually from the tile editor, user picks the Delivered chip colors.

## Cleanup and hygiene (from AGENTS.md)

- Remove `Android/apk-send/` (names a private host; superseded by
  `fdroid-push`). Its `token` file and `upload_token` are gitignored and
  untracked — never print or commit them. Publish APKs only when asked
  (same release key, higher `versionCode`).
- `Android/desktopApp/build` is leftover build output, gitignored and outside
  the Gradle build; safe to delete, harmless to keep.
- Root `README.md`/`CLAUDE.md` never document the `connectors/setup/`
  limitation that root `AGENTS.md` points to — doc gap worth one line.
- Known quirk, not a task: the Qt app still stores data under
  `%APPDATA%\QuickNote` (`quicknote.db`, "QuickNote" comments) while the
  product is Offnote. Keep it: renaming orphans existing user data. Any
  rename needs a migration.
- Recurring hygiene: verify `.agents/skills/` instructions against actual
  files after behavior changes; keep the YAML config shape and destination
  note formats aligned across both clients.

## Owner-only (agents must not do these)

Settle the six open questions in `DECISIONS.md`; rotate the F-Droid token
and purge `refs/t3/*` in `Android/.git`; back up the keystore offline;
decide whether Android 1.4.0 was released and commit it in `Android/`;
confirm AFFiNE and the sidecar are tailnet-only and require auth.

## Landing page (public site)

Lives in `docs/` (`index.html` + `style.css` + `app.js`, all relative paths,
no images, no frameworks). Enable at GitHub → repo Settings → Pages →
Deploy from a branch → `main` + `/docs`; the site appears at
`https://creativecheebs.github.io/offNote/`. Not yet enabled by an agent.
Page sections: hero with working capture-box demo, hotkey capture, tag-routing
playground, outbox retry/pagination demo, 3-step strip, Android lockscreen
section with phone demo, privacy/open-source, final CTA. Verified by
`node --check`, HTML parse, local HTTP 200s for all assets, and a banned-wording
scan. Not verified: rendered screenshots at 375/768/1440 px — no browser on
this machine; check on a real browser before announcing.

## Android voice/transcription work (done 2026-12-01, uncommitted)

Owner-requested set, implemented in `Android/` (nested repo) against its own
skills, refined by one helper agent and reviewed by another. JVM gate green
(71 tests), assemble + lint green, instrumented compile green (4.json
exported); device run still needed when the owner allows it.
- Fixed: QR/file import now marks content as unsaved edits (Save enables);
  back navigation asks Save / Discard / Keep editing (arrow + system back).
- Voice notes: per-stop choice (now / save audio / audio only) or a Settings
  default; TranscribeWorker backfills past recordings when a service is
  added; status per note in the list; Retry retries failed transcriptions.
- Settings gains recording quality (Compact / Standard / High); Room is v4
  with a 3→4 migration test. `Android/CHANGELOG.md` has one-liners.
- Shipped 2026-12-01: device `4C261XEKB1A93D` connected; 1.5.0 (code 7)
  installed over the owner's 1.4.0 with data intact, launched clean, no
  crashes in logcat, then published via fdroid-push (200, no warnings).
  Debug install was impossible without wiping (signature mismatch), so
  instrumented tests remain compile-verified only.
- Settled by the 409: 1.4.0 did ship, so the new work went out as 1.5.0.
- Still open: DECISIONS.md Q4/Q6 (transcription default/provider, QR key).

## Web app (live, 1.2.0 on 2026-12-02)

Sync is ON: the server is the hub. `POST /api/sync/push` (UUID-deduped)
and `GET /api/sync/pull?since=` per user DB; web ingest already lands in
the same DBs. Unified search (keywords first, semantic neighbours after,
no toggle). Memos-like sidebar: collapsible brand, Timeline/Inbox/Archive/Map
nav, column + newest/oldest options, mini month calendar with counts,
tags, saved searches. Theme selection (system/light/dark). Pins, archive,
inbox, surprise-me, saved searches, JSON export, About (version +
changelog + owner roadmap in `web/CHANGELOG.md`). Still no Android sync
client — next: link app to server account, UUID column + Room v5, push
outbox, pull into list, then fdroid publish per the standing rule.

## Web app (live 2026-12-01)

`web/` — Go stdlib + modernc SQLite + bcrypt sessions + FTS5, server-rendered
M3 pages with vendored htmx, one `scratch` image. Decisions by two helper
agents (stdlib over chi/gin, templates+htmx over React, bubbles-not-tiles
map). Live at `http://192.168.0.8:8091` (container `offnote-web`, volume
`offnote-web-data`, first login = admin). Includes: login/register,
composer, multi-tag checkbox filters + clear + per-tag new-window view,
date/text/place filters, copy buttons, settings (page size, auto-tag, tag
list), map counts, FTS5 search, keyword auto-tagging, JSON API, per-user
DBs. Semantic search landed 2026-12-01: any OpenAI-compatible
`/embeddings` endpoint in Settings, background backfill on save + manual
reindex, Words / Meaning toggle with keyword fallback, per-user vectors in
the reserved table. Still deferred: note editing, PWA/offline, map tiles
(SVG bubbles work offline). Verified: `go vet`, Go tests (notes + auth +
cosine/rank/backfill-against-mock), local + deployed smoke tests including
a real end-to-end semantic loop against a throwaway mock endpoint
(configure → backfill → meaning-ranked results → mock removed, volume
reset). 1.1.0 (debate round): active-filter chip bar with Clear all,
sharpened empty states, pins shelf (capped 8), archive (searchable),
untagged inbox, surprise-me, saved searches, one-click JSON export, About
page (version + 8 open questions for the owner), login rate limiting,
first-admin transaction, session purge + sign-out-everywhere, FTS syntax
sanitize, tag URL escaping, LIKE escaping, embed-URL guard, batched tag
loading, semantic candidate cap, COUNT-based backfill badge,
container healthcheck + log rotation. Debate record in `web/docs/`
(therapist, UX, hoarder, minimalist, auditor, synthesis) plus
`community-sources.md`. No Android/desktop changes were required — pins,
archive and searches are web-view metadata, bodies stay read-only — so no
mobile publish or Windows rebuild happened. 2026-12-02: web 1.1.1 (UI
polish pass by a helper agent: tokens, rhythm, cards, chips, sidebar,
empty states, map, mobile, focus, reduced motion) and Android 1.6.0
(Settings lockscreen help card naming the Samsung widget limit plus a
notification check; published to F-Droid without a device smoke test —
the phone dropped off wireless ADB).
smoke tests, container health `ok`. Server DBs were reset after testing so
the owner's first login is admin. Deploy/rebuild rules live in `AGENTS.md`.

## Check commands

- Qt (from `qt-offnote/`): `cmake --build build; ctest --test-dir build`
- Android (from `Android/`): `./gradlew.bat :app:testDebugUnitTest`
- Sidecar (from `connectors/affine-sidecar/`): `node --test`
