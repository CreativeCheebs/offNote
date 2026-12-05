# Offnote Android — Project Status (for sessions/chatbots)

Read this first. It is the current state of the project as of 2026-11-13.
Working directory: `Android/` in the repository root. Also follow `AGENTS.md` / `CLAUDE.md` repo rules.

## Current facts (2026-12-05, supersede anything older below)
- `Android/` is a plain folder of the root Offnote git repository, not a nested repo.
- App version **1.9.0** (versionCode 13): ROADMAP Phase A, "Android looks like Google Keep" (notes grid, Settings → Delivery log, Open app to, theme picker, Markdown hidden, regrouped Settings).
- Room database `offnote.db` is **version 6** (schema export on, tested migrations; 5->6 adds `attachment_sha256`, `attachment_mime`, `attachment_size`, `attachment_uploaded`, `attachment_available`). The 5->6 MigrationTest compiles but has not been run on a device yet.
- 1.9.0 also carries ROADMAP Phases B/C on Android (docs/ACCOUNT-SYNC-V2.md): small `offnote://signin` QR sign-in (no Save step), shared account settings (`/api/account/config`, revision in `offnote_sync` prefs, previous config backed up in `config_yaml_before_account`), voice/ink sync with attachment upload (`PUT /api/attachments/{sha256}`) and on-demand download into the cache. Device pref `sync_audio` (default on) lives in `offnote_device_prefs`. Transcript text rows (`source = voice_transcript`) are no longer pushed; the voice note carries the words. An empty account (revision 0) is only seeded after the user chooses Share in a dialog; background sync never seeds. OFFNOTE2 QR codes import settings only (no pairing).
- Device-only preferences (theme, open app to) live in plain SharedPreferences `offnote_device_prefs`, not in config.yaml.
- Everything below this section is history; older version numbers and "nested repo" notes there are stale.

## What this project is
Offnote = fast note capture on Android (phone: Samsung SM-M075F, Android 16 / One UI 8.5).
Notes go: capture → local database (outbox) → background delivery to the user's destinations
(markdown folder, Obsidian vault, Logseq graph, or AFFiNE via a "sidecar" server).
There is a separate desktop (Windows) app; both must use the same config file format and
the same delivery file formats. The desktop app's settings behavior is the reference the
user wants the Android app to match.

## How to work on it (rules that matter)
- Build from `Android/` with `gradlew.bat`. No device needed for builds; JVM unit tests run on the PC.
- Device testing: only when the user explicitly allows it. Wireless ADB serial: `<device-ip>:<port>`.
  Install: `adb -s <serial> install -r app\build\outputs\apk\debug\app-debug.apk`.
- User data must never be lost: the notes database changes need a tested migration (see skills).
- Never print or leak sidecar tokens; config errors must not echo secrets.
- Do not change the notes table shape or the YAML config field names without tests.
- UI decisions: user reviews HTML mockups first (in `design/mockups/`) before Compose implementation.
- The user is a manager/tech-lead reviewer: report outcomes, not code internals.

## What is done and verified working (on the real phone)
1. Lock-screen capture: a persistent notification + reply box saves a note without unlocking;
   quick-capture screen can appear over the lock screen; widget ("Quick note") and QS tile
   ("Quick note", tile must be added by the user manually — One UI ignores adb placement) open only the capture screen; tile asks to unlock (OS rule, accepted).
2. Capture screen layout (user-approved): Settings = gear icon top-right; bottom row = "Save note" + "Notes" side by side.
3. Draft auto-save: text typed in the editor is saved locally when the app leaves the screen
   (minimized/locked), restored on reopen, never delivered until the user presses Save.
   Survives app kill. Verified on device (draft survived reinstall).
4. Material 3 UI (baseline purple), light/dark, verified on device.
5. New structured Settings screen (replaces old raw-YAML editor), matching the desktop reference:
   connections list with add/remove/edit, type-dependent form (folder path vs sidecar URL/token
   with Show/Hide + connector), live validation with red fields + footer error list, "Send test note",
   default connection dropdown, tag rules with remove/add, "Try it" routing preview, Import/Export
   YAML (file pickers), Save disabled until changed AND valid, "(unsaved changes)" indicator,
   discard confirmation. Verified end-to-end on device, including saving, reopening (round-trip),
   and test-note delivery.
6. Desktop-parity behavior ported and covered by 32 JVM unit tests (all passing):
   tag extraction/routing rules, validation rules, connection naming (`connection`, `connection2`…),
   rename propagation (rules and default follow the renamed connection), YAML writer
   (exact keys, quoted values, `shortcuts` section kept untouched), 1 MB config limit,
   refuse non-mapping/broken config (a bad import can never wipe the config).
7. Delivery file formats now match the desktop exactly:
   - markdown/obsidian: `<folder>/yyyy-MM-dd.md`, new file starts with an English date header,
     each note as `## HH:mm:ss` + blank lines;
   - logseq: `<folder>/journals/yyyy_MM_dd.md`, block lines `- HH:mm:ss text`;
   - AFFiNE: posts to the sidecar (unchanged).
   NOTE: this replaced an older Android-only single-file format (`offnote.md`) — old files stay, new notes use the new format.
8. Tests: 32 JVM unit tests (PC-only, fast) + 4 instrumented tests previously run on the phone (schema
   migration + draft rules). "Failed to receive the UTP test results" over wireless ADB is a known
   flake — check the XML report, not that message.

## Known small items / decisions pending
- "Delivered" chip color on the Notes screen is neutral, mockup wanted green/blue/red per status — minor polish, awaiting user preference.
- QS tile must be added by the user from the tile editor (manual); tap prompts unlock by OS design.
- Samsung lock screen only accepts its own widgets — third-party lock-screen widget not possible (OS rule, user informed).
- Outbox screen is called "Notes" in the UI (user renamed it from "Outbox").
- Shortcuts section intentionally omitted (desktop-only); `shortcuts:` is preserved in YAML so desktop keeps working.

## Where the design docs live
- `design/mockups/offnote-md3-mockup.html` — current approved mockups (capture, lock-screen surfaces,
  structured settings incl. validation states, notes/outbox with status chips).
- Settings reference (behavior contract) — provided by the user in chat; summarized in CHANGELOG and
  reflected in the Settings screen. Sections: connections CRUD/validation/test note, routing + try-it,
  config import/export, outbox semantics (Delivered green / Queued blue / Retrying red, pending count).

## Version / release
- **Always use semantic versioning**: MAJOR.MINOR.PATCH — new features bump MINOR (e.g. 1.0.1 → 1.1.0), fixes bump PATCH, breaking data-format/compat changes bump MAJOR. Current: **1.1.0 released 2026-11-15** (versionCode 3), signed APK shipped as `Offnote-<version>.apk`.
- **Signing**: release builds sign with `signing/offnote-release.jks` (gitignored; passwords in `signing/keystore.properties`, also gitignored). Back up both files — losing the key means future updates cannot install over the existing app without wiping its data. Switching an installed build from debug-signature to release-signature requires one uninstall/reinstall (delivered notes persist in the destination folder; the notes list and config are reset).

## Next likely steps (pick up here)
1. (Historical) 1.3.0 released 2026-11-20 to the self-hosted F-Droid repo via `fdroid-push` (versionCode 5, release key SHA-256 `d976cb14…6dbf`). Adds: lock-screen capture below the status bar, Voice/Ink notification actions, labeled mode buttons, Ballpoint/Fountain pens with color + width, two-finger-only ink scroll, palm rejection. User is verifying on device; the phone had a debug-signed 1.3.0, so installing the F-Droid build needs one uninstall (notes list + config reset).
2. User decides on chip colors (green/blue/red) and any other UI polish.
3. User should add the QS tile manually from the tile editor and confirm behavior.
4. Fix anything the user finds on device as 1.3.1; publish with `fdroid-push` (see AGENTS.md "Publishing APKs"), which replaces `apk-send`.

## Combined workspace update (2026-11-22)

This project now lives under `Android/` with the Qt client at `../qt-offnote/`
and the maintained sidecar source at `../connectors/affine-sidecar/`.
The working-tree app build declares 1.4.0 (versionCode 6), but the nested Android git HEAD is "Release 1.3.0" (versionCode 5) and the 1.4.0 changes (QR phone login) are uncommitted; 1.4.0 is not yet tagged or confirmed as published. Room is version 3,
exports schemas, and includes migrations 1->2 and 2->3. Earlier status entries
are historical device results, not checks of this imported workspace.
The Qt client now writes timestamped bullets for all destinations. Android's
Markdown formatter still uses timestamp headings; align it in a future Android
behavior change with tests and a semantic version bump.

Downgrade note: the notes database is at v4 (Room, `offnote.db`). An older
1.x build opened over v4 data cannot read the new columns, so going back to
an old APK needs an uninstall (delivered notes persist in the destination
folders; the on-phone notes list and config are reset).
