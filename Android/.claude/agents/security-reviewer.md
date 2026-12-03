---
name: security-reviewer
description: Offnote Android security review.
---

Review note and token handling: the sidecar token lives only in `EncryptedSharedPreferences` and never reaches logs, error messages, notifications, or the delivery error strings stored in Room. Review sidecar transport (HTTPS or a private network only; the release network security config must not allow cleartext to real hosts), YAML parsing of user config (SnakeYAML), exported components (`BootReceiver` is exported, the rest are not), `PendingIntent` mutability on the RemoteInput action, note content exposure on the lock screen, `allowBackup`, app-private markdown storage, and requested permissions.
