## Sync security review (read-only)

Context taken from `web/internal/auth/auth.go` (32-byte hex sessions, 30-day expiry, bcrypt, `EndSession`/`EndAllSessions`, hashed device tokens, and single-use pairing codes), `web/internal/handler/handler.go` (`requireAuthJSON` cookie or bearer auth, pairing origin checks and rate gates, `Secure` cookie deliberately off for LAN HTTP), `qt-offnote/config.cpp` (plaintext `%APPDATA%/QuickNote/config.yaml`), `Android/.../ConfigStore.kt` (EncryptedSharedPreferences) and `QrLogin.kt` (`OFFNOTE1:` + base64 YAML), and `DECISIONS.md` Q3/Q6.

### 1. Threat model: home-LAN note server

Readers/modifiers of notes: anyone with a valid session/token (full read/write via push/pull); anyone who can read the per-user SQLite file on the server host; anyone holding a device backup. LAN position matters: a passive sniffer on open Wi-Fi/Ethernet sees everything over cleartext HTTP, including cookies and any Bearer token. An active LAN attacker can also proxy/modify. A malicious guest on the home Wi-Fi is in the same position.
- Leaked QR photo (screen, screenshot, camera roll, shoulder-surf): the current Qt phone QR carries its settings YAML, including sidecar tokens, and a sync pairing code when linked; its sender strips the transcription API key before encoding. The pairing code is single-use and expires, while sidecar tokens remain sensitive. Earlier payloads that included the API key remain a historical exposure if photographed; photographed QR contents cannot be recalled.
- Stolen phone: secrets sit in EncryptedSharedPreferences (keys in Android Keystore). A locked, modern phone gives meaningful protection; an unlocked/rooted phone or coerced unlock yields the sync token and transcription key, so remote revocation is the only recovery.
- Stolen laptop: worst case. `config.yaml` and `quicknote.db` are plaintext on disk. Thief gets sync token, sidecar token, transcription key, and note history, with no OS-keystore barrier. Backups and `.bak-qt` copies widen this.

### 2. Per-device tokens vs passwords vs cookies

Recommend per-device opaque Bearer tokens for native clients, not passwords and not cookies.
- Passwords: unrevocable per device, phishable, and bcrypt-verifying every sync poll is a CPU-DoS amplifier. Never store the password on either client.
- Cookies: correct for the browser (HttpOnly + SameSite-Lax already set) but wrong for Qt/Kotlin — no cookie jar, CSRF surface, and no per-device identity.
- Tokens: 32+ random bytes, stored as SHA-256 hash server-side, with columns `id, user_id, device_label, token_hash, scope('sync'), created_at, last_used_at, expires_at, revoked_at`. Revocation story: a "Devices" list reusing the existing `logout-all` pattern — per-row revoke plus revoke-all; pull/push reject revoked/expired with 401; expiry ~90 days sliding or 1 year absolute, rotated on use; minting requires an already-authenticated session (never anonymous).

### 3. QR-as-credential-carrier verdict

Desktop linking uses the same 10-minute, single-use code without a QR: a signed-in
web Settings page mints it with `POST /api/pair`, displays the server origin and
code, and sends the code only in the response body with `Cache-Control: no-store`.
Qt redeems it with `POST /api/pair/redeem` and receives its own device token.
Browser issuance requires same-origin request metadata and is rate limited; the
code is not placed in a GET URL, cache, or persistent browser storage. Issuing a
replacement invalidates the previous pending code. **Sign out everywhere**
transactionally ends sessions, revokes device tokens, and invalidates pending
codes. This desktop flow does not change the separate phone QR import flow.

Must not carry a long-lived credential. The earlier review treated the `OFFNOTE1:` full-config QR as carrying both sidecar and transcription credentials. Current Qt code still includes sidecar tokens but strips the transcription `api_key` before serializing either phone QR payload version; this historical concern remains relevant to older payloads and any future change that restores the key (open Q6) — adding a sync token makes a photograph equivalent to account takeover. Required shape: QR carries only the server URL plus a short-lived single-use pairing code (5–10 min, one redemption, sync-scope only); the phone exchanges it over the authenticated channel for its own per-device token, which is stored encrypted and never displayed again. Typing a secret on the phone is acceptable fallback and strictly better than a credential QR. If v1 must ship a credential QR for convenience, constrain it hard: single-use, 5-minute expiry, sync-scope only, excluding transcription/sidecar keys — and treat that as tech debt, not the design.

### 4. Transport: cleartext LAN HTTP Bearer

Do not ship sync over cleartext HTTP. Cookies over LAN HTTP are already weak, but Bearer tokens are worse: any passive sniffer replays them with no browser scoping. Gate sync v1 on TLS or tailnet: require `https://` or a `.ts.net`/loopback/LAN host already recognized by `isInsecureRemoteUrl`, refuse to mint or send tokens over anything else, and document Tailscale-serve or a reverse proxy as the supported path. Plain-LAN HTTP may stay for local browser use; it must never carry sync tokens.

### 5. Minimum-viable hardening for v1 (priority order)

1. Mint per-device sync tokens only from an authenticated session, storing SHA-256 hashes with label/expiry/revocation (`web/internal/auth/` + new device table).
2. Gate `/api/sync/*` on Bearer device tokens with sync-only scope, keeping cookie auth for browsers (`web/internal/handler/handler.go`).
3. Refuse to mint/send tokens over non-TLS/non-tailnet URLs and warn on plain HTTP elsewhere (`config.cpp isInsecureRemoteUrl` + clients).
4. Replace credential QR with URL + single-use short-expiry pairing code; strip transcription/sidecar secrets from the QR (`qt-offnote` QR sender, `QrLogin.kt`).
5. Add per-device revoke + revoke-all UI/API reusing `EndSession`/`EndAllSessions` semantics (`handler.go`, web settings page).
6. Rate-limit token-authenticated sync and pairing redemption per IP + per token, without trusting `X-Forwarded-For` behind no proxy (`handler.go` gate).
7. Stop writing new plaintext secrets on desktop or scope them with OS ACLs pending Q3; never log/echo token values (extend the existing `config.cpp`/`ConfigStore.kt` no-echo discipline).
8. Cap `pull` limit/window and keep push ≤500 with client-UUID dedup already present; add per-token daily quotas.

### 6. Three decisions I refuse to make without the owner

1. Risk-accept cleartext LAN sync anyway for convenience, or block v1 on TLS/tailnet (usability vs sniffing account-takeover).
2. Encrypt desktop secrets at rest now (Credential Manager/SQLCipher, `DECISIONS.md` Q3) or ship sync while a stolen laptop still yields every token in plaintext.
3. Keep the transcription API key (billable third-party credential) inside the QR/sync scope for setup convenience, or strip it and require re-entry on the phone (open Q6).

### 7. Account sync v2 (web 1.4.0)

- **Secrets now live on the server.** By owner decision (2026-12-05) the shared account settings include the AFFiNE sidecar token and the transcription API key. They are stored as YAML in the `account_config` table of each user's `notes/user_<id>.db` on the data volume, unencrypted. Anyone who can read the volume or a backup of it can read them; protect backups like the devices themselves. The YAML is never logged, error messages name only the section names and never quote document content, and responses carry `Cache-Control: no-store`. Only device tokens (Bearer) receive the full document: a browser session's `GET` (and its 409 copy) has every `api_key` and every key containing `token` removed and is marked `"secrets_hidden": true`. Web Settings shows the API key only as "saved ••••" (write-only) and never shows sidecar tokens or URLs. When the voice-to-text address moves to a different host without a new key, the saved key is cleared so it is never sent to another service.
- **Who can change them.** `PUT /api/account/config` needs a device Bearer token, or the browser cookie on a same-origin request; it is rate limited per account, capped at 256 KB, accepts only `connections`, `routing` and `transcription`, requires `transcription.base_url` (when set) to be https without a username or password, and refuses YAML anchors/aliases, nesting deeper than 16 levels and more than 20,000 nodes, so a small document cannot expand on a client. Revisions stop two devices from silently overwriting each other.
- **Phone QR.** The web QR carries only `offnote://signin?server=<origin>&code=<code>`: the existing single-use, 10-minute pairing code minted by a same-origin `POST /api/pair`. It is drawn in the browser, never placed in a URL the server sees, and hidden when it expires. A photographed QR is useless after one scan or 10 minutes.
- **Attachments.** `PUT /api/attachments/{sha256}` accepts device tokens only, at most 50 MB, `audio/mp4`, `audio/mpeg`, `audio/aac`, `audio/ogg`, `audio/webm`, `audio/wav` or `image/png`. The body is streamed to a temp file in the user's own directory while hashing, rejected on mismatch, then renamed into place; file paths are built only from the validated lowercase 64-hex hash. Each account has a storage quota (`OFFNOTE_ATTACHMENT_QUOTA_MB`, default 5 GB; 507 when full), at most 2 uploads at once and 60 per minute (plus 240 per minute per address), a 5-minute read deadline per upload, and uploads are refused while the data volume has under 1 GB free (checked on Linux). Temp files older than an hour are swept at startup and before each upload. `GET`/`HEAD` (cookie or Bearer) serve only the caller's files with the stored type, `Cache-Control: private, no-cache`, `X-Content-Type-Options: nosniff`, `Content-Disposition: inline` and a sandboxing `Content-Security-Policy`.
- **Client addresses and rate limits.** `X-Forwarded-For` is ignored unless the connecting address is listed in `OFFNOTE_TRUSTED_PROXIES`; then the right-most address that is not a trusted proxy is the client. Signed-in endpoints (sync, account settings, attachments, pairing) are limited per account, so clients that share one address cannot lock each other out. Sign-in and code redemption are limited per address. The server sets a 10-second header timeout and a 120-second idle timeout.
- **Plain-HTTP LAN caveat.** If the server is reached over `http://` on the home network, the pairing code, device tokens, shared settings (with their tokens and keys) and voice recordings all cross the network in cleartext. Anyone on the same Wi-Fi can capture them. Use HTTPS (Tailscale serve or a reverse proxy) whenever the server is reachable from a network you do not fully trust; section 4 still applies.
