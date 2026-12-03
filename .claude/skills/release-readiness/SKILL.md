---
name: release-readiness
description: Discover and check Qt, Android and sidecar release builds.
---

# Release Readiness

Discover configured builds, including qt-offnote/build.bat. Check credentials, signing, packaging, data preservation, retry, changelog and rollback. Report exact evidence; do not deploy or publish.


## Android scope

Read `Android/AGENTS.md`, `Android/CLAUDE.md` and `Android/PROJECT-STATUS.md`. Resolve the following paths and commands from `Android/`:

# Release Readiness

Discover the configured release build (`:app:assembleRelease`, signing, version). Check credentials, private hosts, permissions and the foreground-service declaration, Room migration and data preservation, retry, changelog and rollback. Report exact evidence; do not deploy or publish unless the user asks. Publishing uses `fdroid-push` (see "Publishing APKs" in `AGENTS.md`).
