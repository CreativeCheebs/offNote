---
name: android-feature
description: Implement features in the Offnote Android app and shared Compose UI.
---

# Android Feature

Read `Android/AGENTS.md`, `Android/CLAUDE.md`, and `Android/PROJECT-STATUS.md` first. Resolve paths and commands from `Android/`. Implement features in `app/` and `shared-ui/`. Keep Android platform APIs (Room, WorkManager, notifications, foreground service, encrypted prefs) in `app/` and screens in `shared-ui/`. Route every capture through `NoteRepository.save`, preserving durable local save before delivery, tag routing, retry, and the YAML config shape. Add accessibility labels, support light and dark, and handle error states. Add JVM unit tests for pure logic, run `gradlew.bat :app:assembleDebug :app:testDebugUnitTest` from the `Android/` directory, and report checks actually run.
