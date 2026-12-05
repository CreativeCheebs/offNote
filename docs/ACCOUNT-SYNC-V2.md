# Account sync v2 contract (2026-12-05)

One account on the owner's Offnote web server; web, desktop (Qt) and every
Android phone sign in to it and stay in sync. This file is the contract all
three clients implement (ROADMAP phases B and C). Existing v1 endpoints
(`/api/sync/push`, `/api/sync/pull`, `/api/pair`, `/api/pair/redeem`,
`/api/login`, `/api/devices`) keep working; fields below are additive.

## 1. Shared account settings

What syncs: the config sections `connections`, `routing`, `transcription`
(including the AFFiNE sidecar token and the transcription API key — owner
decision 2026-12-05). What stays on each device: `shortcuts`, `sync`,
`version`, device UI prefs (theme, open-app-to, sync-audio toggle) and any
other top-level key.

- `GET /api/account/config` (cookie or Bearer) →
  `200 {"revision": N, "updated_at": "...", "yaml": "<sections as YAML>"}`.
  `revision` 0 and `yaml` "" mean the account has no settings yet.
  Optional `?known=N`: when N equals the current revision answer `204`.
- `PUT /api/account/config` (Bearer, or cookie + same-origin) body
  `{"base_revision": N, "yaml": "..."}` →
  `200 {"revision": N+1}` when `base_revision` equals the current revision,
  otherwise `409 {"revision": cur, "yaml": "..."}`.
- Server rules: body ≤ 256 KB; `yaml` must parse as a mapping whose top-level
  keys are a subset of `connections`, `routing`, `transcription` (reject others
  with 400). Stored in the per-user database (new table
  `account_config(id=1, revision, updated_at, yaml)` via a user_version step).
  Never log the YAML. Responses `Cache-Control: no-store`.
- Client rules:
  - After sign-in: GET. If revision is 0, PUT the device's own shared sections
    (first device seeds the account). Otherwise replace the local shared
    sections with the server's, keeping a local backup of the previous config
    (Qt: `config.yaml.bak-qt`; Android: a `config_yaml_before_account` pref).
  - Each sync pass: GET with `?known=`; on 200 adopt the server sections.
  - When the user saves settings: PUT with the last known revision. On 409
    adopt the server version and tell the user in plain words:
    "Settings were changed on another device, so this device now uses those."
  - Adopting server settings must never drop device-local keys.

## 2. Small sign-in QR

The QR carries only the server address and a single-use 10-minute pairing
code, so its size never grows:

    offnote://signin?server=<percent-encoded base URL>&code=<code>

- Shown by web Settings ("Sign in a phone", cookie + same-origin `POST /api/pair`)
  and by the signed-in desktop (Bearer `POST /api/pair`). The server URL shown
  is the one the browser/desktop uses to reach the server.
- The phone scans, calls `POST /api/pair/redeem {code,label}`, stores the token,
  then follows section 1 (pull settings). Everything else arrives by sync.
- Screen text next to every QR: "Web, desktop and phone all use the same
  account." and "Scanning this signs in the phone only. It does not sign in
  this browser or this PC."
- The desktop no longer makes `OFFNOTE1`/`OFFNOTE2` (full-config) QRs and has
  no typed-code field. When signed out its phone page says to sign in first.
  Android keeps reading `OFFNOTE1`/`OFFNOTE2` for old QRs.

## 3. Notes with audio and drawings

`SyncNote` gains optional fields (absent = text note, as in v1):

    "kind": "text" | "voice" | "ink",
    "attachment": {"sha256": "<hex>", "mime": "audio/mp4", "size": 12345}

- For voice notes `body` is the transcript (may be empty when transcription is
  off or failed). Clients push a voice note only once its transcription is
  finished, failed or not wanted, because push is still first-write-wins.
- Web notes table gains `kind`, `attachment_sha256`, `attachment_mime`,
  `attachment_size` (user_version step). Pull returns them plus
  `"attachment_available": true|false` (file present on the server).
- `PUT /api/attachments/{sha256}` (Bearer) raw body, `Content-Type` audio/*
  or image/png; ≤ 50 MB; server verifies the SHA-256 and stores
  `<data>/attachments/user_<id>/<sha256>` on the data volume. Idempotent.
- `GET /api/attachments/{sha256}` (cookie or Bearer) streams the file with
  its stored mime; 404 when absent. `HEAD` answers presence.
- Web always keeps uploaded files and plays audio with `<audio controls>`.
- Android setting "Sync audio recordings" (default on): when off, voice notes
  and transcripts still sync but the audio stays on the phone; the note shows
  "Audio on this phone only". Turning it on uploads the backlog. Drawings
  (small PNGs) always upload.
- Desktop setting "Download audio recordings" (default off): when on, the
  desktop downloads available audio into `%APPDATA%\QuickNote\attachments\`.
- Every client shows whether a voice note's audio is on the server.

## 4. Who delivers to destinations

A note is delivered to AFFiNE only by the device that captured it (unchanged).
The desktop files notes it pulls from other devices into its local Markdown /
Obsidian / Logseq connections when routing sends them there, for notes created
after this PC was linked to the account (no backlog dump). Pulled notes are
never sent to AFFiNE again.

## 5. Web transcription settings

Web Settings gets "Voice to text": API base URL (https), API key (write-only,
shown masked), model. They edit the `transcription` section of section 1, so
every device receives them.
