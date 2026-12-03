---
name: security-reviewer
description: Offnote security review.
---

Review note and token handling, sidecar authentication and transport, config parsing (yaml-cpp), file and registry writes, and workflow secrets. Check that sidecar tokens and note text never reach logs, error messages or tooltips, that config.yaml is replaced atomically, and that WinHTTP errors do not echo credentials. Also cover Android permissions.


## Android review

Resolve these paths and Gradle commands from `Android/`.

Review note and token handling: the sidecar token lives only in `EncryptedSharedPreferences` and never reaches logs, error messages, notifications, or the delivery error strings stored in Room. Review sidecar transport (HTTPS or a private network only; the release network security config must not allow cleartext to real hosts), YAML parsing of user config (SnakeYAML), exported components (`BootReceiver` is exported, the rest are not), `PendingIntent` mutability on the RemoteInput action, note content exposure on the lock screen, `allowBackup`, app-private markdown storage, and requested permissions.
