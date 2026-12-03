# Offnote decisions

Settled decisions and the questions still open. The open list is also shown
in each app's **About** page so it stays visible.

## Settled (2026-11-29)

- **License:** Apache-2.0, with third-party notices (Qt is LGPL, linked dynamically).
- **Repository:** one public monorepo. Android history is imported only after
  secrets are purged from it.
- **Parity:** two native clients (Qt C++ and Android Kotlin) kept in step by
  shared golden test vectors in `spec/vectors/`. No shared core library.
- **Note format:** `- HH:mm:ss text`, continuation lines indented two spaces,
  on every destination and both clients.
- **Sidecar:** append-only. Retries are deduplicated by a client note id.
  TLS certificates are always verified unless a connector explicitly opts out.
- **Reminders:** opt-in per note with an `@time` suffix, fired locally on the
  device that captured the note. Notification text never contains the note.
- **Versioning:** independent SemVer per component (`qt-v`, `android-v`,
  `sidecar-v`, `config-v`). The Qt client becomes 1.0.0 at public launch.
- **Config:** `config.yaml` gains an optional `version: 1`. Changes are
  additive only, and both clients keep keys they do not understand.
- **Product scope:** a fast capture tool, not a task manager. No streaks,
  overdue counters or red badges. Not a medical device.

## Open — needs the owner

1. **Name.** An iOS app called "offnote" already exists. Keep the name, or
   rename before the first public store listing?
2. **Keeping delivered notes.** Delete delivered notes from the device after
   30 days by default (privacy), keep them longer such as 90 days (better
   Recent and search), or keep them until the user prunes?
3. **Encryption at rest.** Encrypt the local note database and tokens
   (Windows Credential Manager, SQLCipher) before public launch, or after?
4. **Voice transcription default.** Keep it off by default? Recommend a
   self-hosted Whisper server, a cloud provider, or neither?
5. **Reminders across time zones.** When you travel, should `@3pm` stay at
   3 pm local time, or at the original moment?
6. **Transcription key in the phone-login QR code.** The desktop now keeps
   the phone's `transcription:` settings when it saves, so the QR code also
   carries `transcription.api_key` (the on-screen warning says so). Keep it in
   the QR so the phone is fully set up, or strip it and re-enter it on the phone?

## Owner actions (cannot be done by an agent)

- Rotate the F-Droid upload token, then purge the old one from the nested
  Android git history (`refs/t3/*`).
- Back up the Android signing keystore and upload token offline.
- Decide whether Android 1.4.0 was released and commit it in `Android/`.
- Confirm AFFiNE and the sidecar require login and are reachable only inside
  your tailnet, since earlier public commits name those hosts.
