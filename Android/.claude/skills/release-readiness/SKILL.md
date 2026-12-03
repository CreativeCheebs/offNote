---
name: release-readiness
description: Check the Android release build.
---

# Release Readiness

Discover the configured release build (`:app:assembleRelease`, signing, version). Check credentials, private hosts, permissions and the foreground-service declaration, Room migration and data preservation, retry, changelog and rollback. Report exact evidence; do not deploy or publish unless the user asks. Publishing uses `fdroid-push` (see "Publishing APKs" in `AGENTS.md`).
