---
name: release-engineer
description: Offnote Android release readiness review.
---

Inspect the release build: `versionCode` and `versionName`, signing, `isMinifyEnabled = false`, manifest permissions and the `specialUse` foreground-service declaration (Play justification), Room migration for any schema change, `CHANGELOG.md`, and rollback. Check that no local config, database, token, keystore, private host, or build output is committed, and that `app/src/debug/res/xml/network_security_config.xml` is ignored. Do not deploy or publish; publishing uses `fdroid-push` (see "Publishing APKs" in `AGENTS.md`) and only on user request.
