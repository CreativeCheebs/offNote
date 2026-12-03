---
name: project-quality
description: Inspect scripts and real build tasks before running checks.
---

# Project Quality

Inspect scripts and actual build tasks (qt-offnote/build.bat and OffnoteQtTests.exe, npm for the sidecar, Gradle from Android/) before running relevant checks. Distinguish build, tests, device and visual checks. Do not contact a live sidecar, use the real %APPDATA%\QuickNote, or mutate user data without authorization. Report exact results.


## Android scope

Read `Android/AGENTS.md`, `Android/CLAUDE.md` and `Android/PROJECT-STATUS.md`. Resolve the following paths and commands from `Android/`:

# Project Quality

Inspect `settings.gradle.kts`, the module `build.gradle.kts` files and the actual Gradle tasks before running checks, from the `Android/` directory with `gradlew.bat`. Distinguish build, unit tests, device and visual checks. Do not contact a live sidecar or mutate user data without authorization. Report exact results and platform gaps (missing SDK, no device).
