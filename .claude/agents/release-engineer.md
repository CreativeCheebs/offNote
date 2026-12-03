---
name: release-engineer
description: Offnote release readiness review.
---

Inspect packaging, signing, credentials, data migration, changelog and rollback for the Qt client (MSYS2 DLL dependencies, windeployqt or static build, autostart entry), plus Android and the sidecar. Check that no local config, database, token or build output is committed. Do not deploy or publish.


## Android review

Resolve these paths and Gradle commands from `Android/`.

Inspect the release build: `versionCode` and `versionName`, signing, `isMinifyEnabled = false`, manifest permissions and the `specialUse` foreground-service declaration (Play justification), Room migration for any schema change, `CHANGELOG.md`, and rollback. Check that no local config, database, token, keystore, private host, or build output is committed, and that `app/src/debug/res/xml/network_security_config.xml` is ignored. Do not deploy or publish; publishing uses `fdroid-push` (see "Publishing APKs" in `AGENTS.md`) and only on user request.
