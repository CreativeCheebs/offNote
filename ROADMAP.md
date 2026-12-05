# Offnote roadmap (next work)

Handoff plan for the next agent. Settled and open decisions live in
`DECISIONS.md`; do not implement anything listed there as **Open** until the
owner answers it. Read `CLAUDE.md`, `AGENTS.md`, and for Android work
`Android/AGENTS.md` first.

## How to pick up

1. Run `git status --short` in the root and in `Android/` (a separate repo).
   Nothing from the 2026-11-29 session is committed yet. Do not commit or push
   unless the owner asks.
2. Take the first unchecked item below. Ship each feature in **both** clients
   (Qt and Android) unless the item says otherwise.
3. Run the checks for every part you touch:
   - Qt (from `qt-offnote/`): `export PATH=/c/msys64/mingw64/bin:$PATH; cmake --build build; ctest --test-dir build`
   - Android (from `Android/`): `./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
   - Sidecar (from `connectors/affine-sidecar/`): `node --test`
   - Format changes: update `spec/vectors/format.json`. Both clients' tests read it.
4. After any code change, build and start the app you changed so the owner can
   try it:
   - Qt: the owner launches the installed copy from the Start menu
     (`%LOCALAPPDATA%\Programs\Offnote\Offnote.exe`), not the build folder.
     Quit the running Offnote (it is single-instance), back up that exe, copy
     `qt-offnote/build/OffnoteQt.exe` over it as `Offnote.exe`, check that
     `ldd` finds every DLL in that folder, then start it.
   - Android: if `adb devices` lists a device or emulator, run
     `./gradlew.bat :app:installDebug`, then
     `adb shell am start -n com.offnote.app/.MainActivity`. If none is
     connected, say so; do not claim a device check.
5. Tick the item here, add one changelog line per component, and report which
   checks ran and which could not (device, GUI, installer).
6. Use sonnet or haiku subagents by default. Use opus only for hard
   architecture or security analysis.

## One account everywhere (owner request 2026-12-05) — do these first, in order

Goal: works like TickTick. Web, desktop and every phone sign in to the same
account on the owner's server and stay in sync. Owner decisions (2026-12-05):
edit/delete/pin is **later**; AFFiNE token and transcription key **are** stored
on the server and synced to signed-in devices; a phone note routed to a Markdown
folder is **filed by the PC** when it syncs.

**Status 2026-12-05:** A, B and C shipped. Web 1.4.0 deployed (server data backup in
`~/offnote-web/data-backups/`), Qt 0.3.0 installed, Android 1.9.0 published to the F-Droid repo
(Room 6 migration test passed on the owner's Pixel 8a). Still needed: on-device check after the owner
updates from F-Droid, a fresh Android screenshot for the product site, and find why `OffnoteQtTests` stalls while the installed Offnote is running (passes when it is closed). Owner questions: `OWNER-INPUTS.md`.

- [x] **A. Android looks like Google Keep (Android 1.9.0, no Room change).**
  Notes list is a staggered grid of plain note cards with "Search your notes"
  and a New-note FAB; no delivery status on cards. Delivery status, failures and
  Retry move to Settings → Delivery log. Setting "Open app to: New note / Notes".
  Theme picker: System / Light / Dark / Wallpaper colours (Android 12+). Markdown
  hidden from Android settings (existing YAML entries preserved). Settings
  regrouped and simplified. Supersedes the notes-list part of
  `docs/design/REDESIGN-SPEC.md`. Layout reference (patterns only, no code):
  KeepNotes for Nextcloud (Apache-2.0).
- [x] **B. One account, small QR.** Server stores account settings
  (connections, tag rules, transcription) via `GET/PUT /api/account/config`;
  every signed-in client pulls/pushes them. Web Settings and desktop show a
  fixed-size sign-in QR = server URL + short-lived single-use code only (no
  config). Remove every typed-code field. Desktop stops making OFFNOTE1/2 QRs
  (Android still reads them). Notes in UI: "Web, desktop and phone use the same
  account"; "Scanning this QR signs in the phone only, not this browser".
  Desktop files phone notes routed to Markdown when it pulls them (today Qt
  marks pulled notes processed — change that). Secrets path needs security review.
- [x] **C. Audio sync + web transcription.** Voice notes sync (today only
  `kind='text'`); audio files upload to the server `/data` volume with size
  limits; web plays them. Web always keeps audio; Android and desktop have a
  "Sync audio files" toggle (desktop = download recordings). Transcripts always
  sync as notes and show whether their audio is synced. Web Settings gets
  transcription URL / API key / model (shared with devices via B).
- [ ] **D. Edit, delete, pin everywhere** (owner: later). Needs Room v6
  migration, server edit/delete semantics and Qt handling.

## Offnote for Windows, no server needed (owner request 2026-12-05, next step)

Goal: one Windows installer for people without a hosted server. It installs the
Qt quick-capture app and the web app as a native-feeling desktop app.

- [ ] Build the Go web server as a Windows exe (it is pure Go: modernc sqlite, no
      CGO, so `GOOS=windows` works without Docker).
- [ ] A window instead of a browser tab: a small host app with WebView2 (built
      into Windows 10/11) pointing at the local server. Alternative: a
      Qt WebEngine window inside the Qt app (larger install).
- [ ] The local server also does sync and sign-in for phones (same API). The
      first run asks where to keep data; default `%LOCALAPPDATA%\Offnote\data`,
      changeable later in Settings (move the data with the app stopped).
- [ ] Phones on the same Wi-Fi or tailnet sign in with the same QR. Windows
      Firewall prompt on first run; listen on the LAN only when the owner turns
      "Let my phone sync with this PC" on (off = 127.0.0.1 only).
- [ ] Starts with Windows (tray icon: Open, Quit), single instance, logs without
      note text.
- [ ] Installer: extend the existing NSIS script (`makensis` must be installed)
      or WiX MSI; per-user install, Start menu, uninstall keeps data unless
      ticked. Code signing via SignPath later.
- [ ] Decide: when a hosted server exists, the desktop app signs in to it
      instead of running its own (one account = one server).

## Baseline (done 2026-11-29, verified)

Qt ctest 2/2 and stub sidecar test pass. Android: 66 unit tests, assemble and
lint pass. Sidecar: 21/21. This covers the data-loss fixes, config round-trip,
Qt migration runner and draft persistence, client_id idempotency, format
vectors, sidecar TLS, binding and auth hardening, ZXing in place of ML Kit,
FLAG_SECURE, QR reveal, About pages, LICENSE, SECURITY, CONTRIBUTING and CI.

**Still unverified:** ZXing scanning and the About screens on a device, Qt GUI
draft restore and QR auto-hide, the NSIS installer build (`makensis` is not
installed), the CI workflow (never run), and `install.sh` on the server.

## Sprint 3: quick ADHD wins (no schema change)

- [ ] Calm save confirmation for about 1.5 s with plain copy ("Saved. Sending
      to AFFiNE."). On Android, a snackbar replaces the "Queued" toast.
- [ ] Footer text at least 12 px, with a single hint. Plain-language status copy
      everywhere: "Saved on this device. We'll send it when we can." instead of
      "Failed". Use red only for real errors.
- [ ] Live route hint ("→ AFFiNE") while typing, plus `#` tag autocomplete
      from configured routes.
- [ ] Android share target (`ACTION_SEND` text/plain) that opens capture,
      pre-filled.
- [ ] Recent peek: the last 3 notes in the capture window, and the last 24–72 h
      in the app. Keep it capped and show no counts.
- [ ] Outbox search plus a tag filter.
- [ ] Qt: Esc returns focus to the previous window. Respect reduce-motion and
      font scaling.

## Sprint 4: migrations and the return loop

Requires a tested migration that preserves queued and failed notes: the Qt
`user_version` runner v2 and Android Room 3→4 with an exported schema and a
migration test.

- [ ] New columns: `uuid`, `deliver_after`, `remind_at`, `remind_state`,
      `remind_updated_at`, `remote_ref`, `last_opened_at`.
- [ ] Undo: hold delivery about 5 s after save. Undo pulls the note back into
      the editor.
- [ ] `@time` reminders: a closed grammar (`@3pm`, `@tomorrow`, …) with DST
      test vectors in `spec/vectors/`. One local notification per note, with
      Snooze, Done and Let go actions, a daily cap and quiet hours. The note
      text never appears on the lock screen or in Action Center. Time-zone
      behaviour is open decision 5; ask before building that part.
- [ ] Reminder notes are written to AFFiNE as `- [ ]`.
- [ ] Brain-dump mode: each line becomes its own bullet.
- [ ] A local return-rate counter (counts only, never sent).
- [ ] Retention setting. The default is open decision 2.

## Release infrastructure (any time)

- [ ] Pin GitHub Actions to commit SHAs, then get `.github/workflows/ci.yml`
      green.
- [ ] Remove `Android/apk-send` (it named a private host).
- [ ] Per-component changelogs and tags: `qt-v`, `android-v`, `sidecar-v`,
      `config-v`.
- [ ] Reproducible Gradle build and fastlane metadata for F-Droid.
- [ ] Windows code signing through SignPath Foundation.
- [ ] Qt → 1.0.0 at public launch.

## Later / maybe (Phase 3)

Memos-compatible API on the web server so MoeMemos and other Memos apps can open Offnote notes (owner asked 2026-12-05; recommended over switching apps).

Weekly glance (7 notes or fewer, opt-in pull); a Qt light theme that follows
the OS; Atkinson Hyperlegible; Qt clipboard capture; Qt voice;
screenshot-to-note; remembered window size; an optional daily "here's one from
Tuesday" nudge (off by default).

## Will not build

Task statuses, streaks, XP, win counts, overdue counters, red badges,
escalating notifications, AI auto-sort, nested folders, social features,
mandatory onboarding, note text on the lock screen or in logs, and client-side
sidecar credentials.

## Owner-only (an agent cannot do these)

See `DECISIONS.md`: rotate the F-Droid token and purge `refs/t3/*` in
`Android/.git`, back up the keystore offline, settle the Android 1.4.0 release,
and confirm AFFiNE and the sidecar are reachable only inside the tailnet and
require auth.
