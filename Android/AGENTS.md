# Offnote project guidance

Read `README.md`, `CLAUDE.md`, and the relevant build files before changing code. **Also read `PROJECT-STATUS.md` first — it is the current state of the project (what works, what's pending, device access, decisions made) and the handoff notes between sessions.** This repository is the Android client for Offnote: quick note capture, including from the lock screen, with a durable local outbox and tag-based delivery. This project now lives at `Android/` in the combined Offnote workspace. Also read `../AGENTS.md` and `../CLAUDE.md`; the Qt desktop client is at `../qt-offnote/`.

## Layout

- `app/`: Android app. Room outbox (`NoteStore.kt`), WorkManager delivery (`DeliveryWorker.kt`), encrypted YAML config (`ConfigStore.kt`), tag routing (`TagRouter.kt`), AFFiNE sidecar client, lock-screen notification, foreground service, boot receiver.
- `shared-ui/`: Compose Multiplatform Material 3 screens (capture, quick capture, settings, outbox).
- `desktopApp/`: leftover build output only; not part of the Gradle build.
- The AFFiNE sidecar (`connectors/affine-sidecar`) is at `../connectors/affine-sidecar/` in this workspace.

## Direction

Saving must persist to Room before any network delivery. Failed delivery stays retryable: `DeliveryWorker` narrows a note's targets to those still undelivered, so a target that succeeded is never re-posted. Keep the notification, foreground service, Room, WorkManager and encrypted config in `app/`; keep `shared-ui/` platform-neutral. Preserve routing semantics, sidecar authentication, and existing user data. **Always use semantic versioning for the app (new feature → MINOR bump, fix → PATCH, breaking compatibility → MAJOR).**

## Workflow

Repository skills live in `.agents/skills/` (mirrored in `.claude/skills/`); verify their instructions against actual files. Run Gradle from the `Android/` directory with `gradlew.bat`. Report exact checks and platform gaps (no SDK, no device, no emulator). Never print credentials or commit local config, databases, signing material, or build outputs. Preserve unrelated working-tree edits.

## Model routing for delegated work (Claude)

For other providers, use available models with comparable cost and reasoning, following the root workspace guidance.

- Very small, mechanical tasks (one-line edits, renames, version bumps, lookups): delegate to **Haiku**.
- Smaller, well-scoped tasks (a single-file change, docs, tests for existing logic): delegate to **Sonnet**.
- Complex work (multi-module features, lock-screen/stylus/platform behavior, Room migrations, reviews): do it with **Opus**.

## Changelog

- `CHANGELOG.md` entries are a list of one-liners: one short line per change, no paragraphs, no nested detail.

## Publishing APKs (self-hosted F-Droid repo)

Standing rule: after every finished task that changes the app, build it,
verify it, and publish it — do not wait to be asked. Run the full gate
(`:app:testDebugUnitTest :app:assembleRelease`, plus `:app:lintDebug` for
UI work and the instrumented tests when a device is connected), install and
smoke-test on a device when one is present (otherwise say so), then build
the signed release APK (`gradlew.bat :app:assembleRelease`) and upload it
with `fdroid-push` — publishing is the last step of a finished task, not a
separate request.
Publishing is outward-facing all the same: never overwrite a published file
with `-f`. If the version already exists on the repo, bump `versionCode`
(and `versionName` per the SemVer rule above), retitle the changelog section,
rebuild, and upload the new file instead.

1. One-time setup (Git Bash on Windows):
   - `curl -o ~/.local/bin/fdroid-push https://<fdroid-host>/client.sh && chmod +x ~/.local/bin/fdroid-push`
   - `printf 'FDROID_URL=https://<fdroid-host>\nFDROID_TOKEN=%s\n' "$(tr -d '\r\n' < upload_token)" > ~/.config/fdroid-push`
   - Use an https:// URL (a plain http:// URL sends the token unencrypted); inspect client.sh before running it. The token lives in `upload_token` in `Android/` (gitignored). Never print, log or commit it.
2. Upload: `bash ~/.local/bin/fdroid-push app/build/outputs/apk/release/Offnote-<version>.apk` (`bash` needed when `~/.local/bin` is not on PATH).
   - Name files `<App>-<version>.apk` (the build already names it `Offnote-<version>.apk`). Use `-f` only to replace a file with the same name.
   - The APK must be signed with the same release key as earlier versions, and `versionCode` must increase.
   - Response: 200 = published; 409 = name already exists; 422 = rejected (e.g. unsigned), the log is in the response.
- The old `apk-send/` flow is superseded by `fdroid-push`.
