# Offnote engineering rules

Offnote is an Android note-taking app. Notes can be captured from the lock screen, saved to a durable local Room outbox, then routed by `#tag` to a destination (app-private markdown file, or an AFFiNE workspace through a self-hosted sidecar). Read `README.md` and the affected module before editing.

## Architecture

- `app/` is the Android app (`com.offnote.app`): Room outbox, WorkManager delivery, encrypted config, the lock-screen capture notification and its foreground service. All Android platform APIs stay here.
- `shared-ui/` is a Compose Multiplatform Material 3 module (Android and a `desktop` JVM target) holding every screen. Keep it free of Android framework, Room and WorkManager imports. `desktopApp/` is not in `settings.gradle.kts`; treat it as dead.
- Every capture entry point (main screen, lock-screen activity, notification RemoteInput reply) must go through `NoteRepository.save`: persist to Room first, then enqueue delivery. Never block capture on the network.
- Do not change the Room schema without a tested migration preserving queued and failed notes. The database is `offnote.db`, currently version 6 with schema export enabled and tested forward migrations (see `NoteStore.kt` and `MigrationTest`). Preserve queued notes, drafts and attachments and add a tested forward migration for future changes.
- Config is YAML (`connections`, `routing`) in `EncryptedSharedPreferences`. Its shape mirrors the desktop Offnote `config.yaml` so snippets paste across; do not rename fields.
- Sidecar credentials stay server-side. The app stores only sidecar URL, token, and connector name. Never log tokens or note contents, and never put note text in a notification, log line, or error message.

## Lock-screen capture

- The persistent notification must be backed by `CaptureForegroundService` (`specialUse`). A plain `setOngoing` notification is swipe-dismissible and not reliably shown on a secure lock screen.
- Notification channel importance is immutable once created: change the channel id (currently `offnote_capture_v2`) to alter it. Keep it `IMPORTANCE_DEFAULT`; LOW is hidden from the lock screen on some OEM skins.
- `QuickCaptureReceiver` runs headless via `goAsync()`. Keep it short and always call `finish()`.
- `QuickCaptureActivity` shows over the lock screen. Android may still require unlock for RemoteInput; that is an OS rule, not a bug to work around.
- `BootReceiver` restarts the service after reboot. Re-check foreground-service start restrictions whenever `targetSdk` or the service type changes.

## Quality

- Preserve fast capture, blank-note handling, queued/failed/retry visibility, accessibility labels (`contentDescription`), light/dark themes, and error feedback.
- Test pure logic (`TagRouter`, routing, timestamp/date handling) as JVM unit tests. Existing tests are under `app/src/test`; extend them when touching that logic.
- Run Gradle from the `Android/` directory with `gradlew.bat` (e.g. `:app:assembleDebug`, `:app:testDebugUnitTest`). An Android SDK is required; lock-screen, notification and OEM behavior need a real device or emulator. Do not claim a device or visual check you did not run.
- Use stubs for automated tests; contact a live sidecar only with user authorization. `app/src/debug/res/xml/network_security_config.xml` holds private hosts and must stay out of version control; verify `.gitignore` covers it before sharing the repo.
- Review changes for unrelated edits, generated files (`build/`), secrets, and migration gaps. Update `README.md` and `CHANGELOG.md` when setup or behavior changes.

## Model routing for delegated work (Claude)

For other providers, use available models with comparable cost and reasoning, following the root workspace guidance.

- Very small, mechanical tasks (one-line edits, renames, version bumps, lookups): delegate to **Haiku**.
- Smaller, well-scoped tasks (a single-file change, docs, tests for existing logic): delegate to **Sonnet**.
- Complex work (multi-module features, lock-screen/stylus/platform behavior, Room migrations, reviews): do it with **Opus**.

## Changelog

- `CHANGELOG.md` entries are a list of one-liners: one short line per change, no paragraphs, no nested detail.

## Publishing APKs (self-hosted F-Droid repo)

After building a signed release APK (`gradlew.bat :app:assembleRelease`), upload it with `fdroid-push`. Publishing is outward-facing: only upload when the user asks for that release.

1. One-time setup (Git Bash on Windows):
   - `curl -o ~/.local/bin/fdroid-push https://<fdroid-host>/client.sh && chmod +x ~/.local/bin/fdroid-push`
   - `printf 'FDROID_URL=https://<fdroid-host>\nFDROID_TOKEN=%s\n' "$(tr -d '\r\n' < upload_token)" > ~/.config/fdroid-push`
   - Use an https:// URL (a plain http:// URL sends the token unencrypted); inspect client.sh before running it. The token lives in `upload_token` in `Android/` (gitignored). Never print, log or commit it.
2. Upload: `bash ~/.local/bin/fdroid-push app/build/outputs/apk/release/Offnote-<version>.apk` (`bash` needed when `~/.local/bin` is not on PATH).
   - Name files `<App>-<version>.apk` (the build already names it `Offnote-<version>.apk`). Use `-f` only to replace a file with the same name.
   - The APK must be signed with the same release key as earlier versions, and `versionCode` must increase.
   - Response: 200 = published; 409 = name already exists; 422 = rejected (e.g. unsigned), the log is in the response.
- The old `apk-send/` flow is superseded by `fdroid-push`.
