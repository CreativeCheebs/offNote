# Offnote desktop client (Qt 6 Widgets)

The chosen desktop client for Windows. It sits in the system tray, opens a small
capture window from a global hotkey (`Alt+Space` by default), saves every note to
the shared durable SQLite outbox first, then routes it by `#tag` and delivers it in
the background. Start it with `launch-qt.bat` at the repository root.

It reads and writes `%APPDATA%\QuickNote\config.yaml` and `quicknote.db`, the same files the
earlier (now removed) Tauri and WinForms clients used, so existing notes and
config carry over and notes still queued by those clients are delivered by this one.

## Capture window

Drag the frameless window by its background. Press `Ctrl+Enter`
(or `Alt+Enter`, or the save shortcut from Settings) to save, `Esc` to hide. A
saved note shows a confirmation in the footer before the window closes. The
original Dark theme flashes green. The reading themes use a quiet border and
skip the fade. The footer hint follows the configured hotkey.
Unsaved text is kept in `%APPDATA%\QuickNote\draft.txt` (written atomically when the
window hides and about a second after typing stops), restored on the next launch with a
small "Draft from HH:mm" label, and removed once the note is saved or the box is emptied.
Recognized hashtags use the selected theme's highlight. Highlighting
uses the routing parser and does not change the plain text stored in the outbox.

Keep the text of the UI to ASCII (plus the middle dot already in the footer). A
single missing glyph, such as a check mark, makes Windows load fallback fonts and
pushed the process from about 50 MB to about 390 MB in an earlier experiment.

## Tray menu

New note, Delivery log (shows how many notes are waiting), Settings..., Retry pending now (when a delivery has failed),
Reload config, Quit. The tooltip also shows the number of waiting notes.

## Routing and delivery

Ported from the Tauri client (`src-tauri/src/lib.rs` in git history, commit 84e8caa), same rules:

- A tag is a `#` at the start of the text or after whitespace, followed by non-space
  characters; trailing punctuation is trimmed. `# heading` is not a tag.
- A note goes to every connection its tags map to (`routing.tags`), or to
  `routing.default` when no tag matches.
- Connection types: `markdown`, `obsidian` (daily file `YYYY-MM-DD.md`), `logseq`
  (`journals/YYYY_MM_DD.md`) and `affine` (authenticated `POST {sidecar_url}/append`
  to the sidecar; credentials stay in the sidecar).
- New entries use `- HH:mm:ss note text`, with continuation lines indented two
  spaces. AFFiNE's updated sidecar converts these into native bulleted list items.
  The daily date heading and destination filenames stay the same.
- Delivery runs on a worker thread right after each save and every 30 seconds. A
  note's remaining targets shrink as destinations succeed, so a retry never
  re-sends to a destination that already worked. HTTP uses WinHTTP, so there is no
  extra Qt module in memory.
- A note queued with no targets (for example while `config.yaml` was unreadable, or
  by an earlier build of this client) is routed from the current config at retry
  time. The Tauri client would mark such a note delivered without sending it.

## Settings window

Tray, Settings... (or "Sign in to your account..." for the Sync page):

- **Destinations** (connections in `config.yaml`): add, rename, remove; per-type fields
  (folder with Browse, or AFFiNE bridge address, masked access key and workspace name);
  live validation; "Send test note" delivers a test line straight to that destination
  without queueing it. A folder that arrived with the account's settings shows "New
  folder from your account. Save settings to allow Offnote to write here." until
  Settings is saved on this PC.
- **Routing**: default connection, tag rules, and a "Try it" box that shows where a
  sample note would go.
- **Shortcuts**: click a box and press the keys. The open shortcut is re-registered
  on Save and the previous one is kept if another program already owns the new one.
- **General**: start with Windows (a per-user `Run` entry named `OffnoteQt`), data
  folder paths.
- **Appearance** keeps Dark as the default. Choose Paper, Sage or Night and
  open **Reading options** to adjust note size, spacing, typeface and contrast.
  The sample and capture window update immediately, even with a draft open.
  Each theme has its own settings and reset. They stay on this PC in
  `%APPDATA%\QuickNote\appearance.ini`.
- **Sync**: server address, username and password, then **Sign in** ("Create
  account on the website" opens the server's `/register` page in the browser). Web, desktop and phone
  all use the same account. Signed in, the page shows the account name and **Sign out
  of this PC**. The desktop device is named after your Windows computer in the web
  account. Signing in shares eligible unsynced notes already in this PC's outbox and
  future notes with that account; notes from the account arrive here. Sync runs after
  sign-in, after each save, at startup and every 30 seconds. The per-device token and
  its server/account binding are sealed with Windows DPAPI; passwords are never stored.
  Existing token files are migrated only when the local database's saved account
  binding matches the server URL. **Download audio recordings** (off by default) is
  described under "Notes from other devices".
- **Sign in a phone**: signed in, **Show sign-in QR** asks the server for a single-use pairing
  code (`POST /api/pair`) and draws `offnote://signin?server=<percent-encoded server
  address>&code=<code>`. The code works once and for 10 minutes; the QR counts down,
  then hides itself, and also hides on leaving the page or closing the window. Scanning
  it signs in the phone only; the phone then receives the account settings by sync.
  Signed out, the page asks you to sign in first and links to the Sync page. The
  desktop no longer makes the old `OFFNOTE1`/`OFFNOTE2` full-settings QRs.
- **Delivery log**: recent notes with Delivered / Queued / Retrying status and the last
  error as a tooltip; Retry pending now. Voice notes show their transcript and
  "Audio on server", "Audio downloaded" or "Audio not uploaded yet".
- **About**: version, license, privacy note and the open decisions from `DECISIONS.md`.

Sidecar URLs must be http:// or https://; tokens must be visible ASCII (no spaces or line breaks). Delivery never follows an https-to-http redirect and error messages carry only the HTTP status, never the response body. Plain http sends the token unencrypted, so use https or a private network such as Tailscale. Settings shows a non-blocking warning for an http:// URL whose host is not loopback, a private (RFC 1918) address or a tailnet (100.64.0.0/10, `*.ts.net`).

Save validates, then writes `config.yaml` atomically and refreshes `config.yaml.bak-qt`
with the previous file on every save. Keys this client does not know (top level, inside
`shortcuts`, `routing` and each connection, such as Android's `transcription:` block) are
written back unchanged, with quoted values kept quoted; comments are not preserved. The file
starts with `version: 1` (a missing version means 1). A config with a higher major version,
or one that is not a number, still loads, but Settings refuses to save over it.

## Account settings

When signed in, `connections`, `routing` and `transcription` (including the AFFiNE
sidecar token and the transcription API key) are the account's settings, shared by web,
desktop and phone (`docs/ACCOUNT-SYNC-V2.md`, section 1). Everything else in
`config.yaml` (`shortcuts`, `sync`, `version` and any other key) stays on this PC.

- Right after sign-in Offnote reads the account's settings. An account without settings
  gets this PC's (unless this PC has no connections, routing or transcription, so an
  empty PC never wipes the account for the next device); otherwise the account's replace this PC's shared sections.
- Each sync pass asks whether they changed (`GET /api/account/config?known=N`) and uses
  the new ones.
- Saving a change to those sections sends it with the revision the window started from.
  If another device saved in between, this PC takes the account's version and says
  "Settings were changed on another device, so this device now uses those."
- Taking the account's settings goes through the normal save, so the previous file is
  kept as `config.yaml.bak-qt` and unknown keys are kept.
- The last known revision, a pending save and the time this PC was linked live in the
  `sync_state` table of `quicknote.db`. An older server without the endpoint is skipped
  quietly.

## Notes from other devices

Pulled notes made before this PC was linked to the account are kept as delivered, as
before. Notes made after it are routed with this PC's routing: Markdown, Obsidian and
Logseq destinations get them through the normal delivery queue, and AFFiNE destinations
are skipped (the device that captured a note delivers it to AFFiNE).

Notes from other devices are written only into folders this PC's user approved: the
folder destinations present when Settings is saved on this PC, plus those this PC had
before it first took the account's settings (kept as `approved_folders` in
`sync_state`). A folder that arrives with the account's settings is not written to until
Settings is saved here. A folder path with a `..` segment is never written to this way.
Signing out of this PC deletes `%APPDATA%\QuickNote\attachments`. When the server
answers 429 (busy), the pass stops quietly and the next one carries on.

Voice and drawing notes arrive with their transcript and attachment details. With
**Download audio recordings** on (`sync.download_audio: true`, this PC only), available
recordings are downloaded (`GET /api/attachments/<sha256>`) into
`%APPDATA%\QuickNote\attachments\<sha256>.<ext>` and checked against their SHA-256;
files already there are not downloaded again. When such a note is filed to a folder
connection, the recording is copied next to the daily file as
`offnote-<yyyy-MM-dd-HHmmss>.<ext>` (the name the Android app uses) and the line reads
`transcript (audio: offnote-....m4a)`; without a download it reads
`transcript (audio on server)`.

If `config.yaml` cannot be parsed, Settings refuses to open (saving would replace the
file), notes are still saved, and the capture window says so.

## Note database versions

`quicknote.db` records its schema version in `PRAGMA user_version`. A database from before
versioning (version 0 with a `notes` table) is stamped as version 1 without other changes.
Future schema steps copy the database to `quicknote.db.bak-v<N>` first and run each step in
its own transaction. Version 2 added the sync columns and `sync_state`; version 3 added
`kind` (existing rows become `text`) and the attachment columns. A database from a newer Offnote is opened read-only: the outbox shows
it, but notes are neither saved nor delivered until Offnote is updated.

Launching Offnote opens Settings; launching it again brings Settings forward in the existing instance.

## Build and test

For a new installation, use the [UCRT64 build steps](../README.md#build-windows-from-source).
In the UCRT64 terminal, run `ctest --test-dir build-ucrt --output-on-failure`
from this folder to test the build.

Existing MINGW64 installations with Qt 6, yaml-cpp and SQLite can still use
`build.bat` and `launch-qt.bat`. Quit Offnote first so the linker can replace the executable.

`OffnoteAppearanceTests.exe` checks theme changes, contrast, preferences,
draft selection and undo with the offscreen Qt platform. `OffnoteHighlighterTests.exe`
checks tag highlighting. `OffnoteQtTests.exe` checks tag extraction, routing, shortcut
parsing, config round-trips (unknown keys, version, backup), the http warning, the
database version runner, draft storage, the sign-in QR link, account settings (shared
sections, device keys kept, seeding, 409 adoption against a fake server), pulled-note
routing and audio filing, the markdown and Logseq file
formats against the shared golden vectors in `../spec/vectors/format.json` (missing
vectors fail the run), and retry behaviour. Run `ctest --test-dir build` after `build.bat`. It runs against a scratch `%APPDATA%`, never the real one. To also check
the AFFiNE request, run `python tests/sidecar_stub.py 8799 out.json` and set
`OFFNOTE_TEST_SIDECAR=http://127.0.0.1:8799` before running the tests.

For a redistributable release, run `windeployqt` on the built app, include its
yaml-cpp, SQLite, and MinGW runtime DLL dependencies, then build the per-user
installer with `makensis qt-offnote\installer.nsi` from the repository root. The version
comes from `project(... VERSION ...)` in `CMakeLists.txt` (via the generated
`build\version.nsh`, so run `build.bat` first); `/DVERSION=x.y.z` still overrides it. The
same version is shown on the About page and embedded in the exe's file properties.
The installer never removes `%APPDATA%\QuickNote`.

## Running more than one client

Run only one desktop client at a time. Two clients both register `Alt+Space`, and
both would try to deliver the same pending notes. If the Tauri app is set to start
with Windows, disable that before relying on this client.
