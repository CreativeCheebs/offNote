---
name: project-quality
description: Inspect Gradle tasks before running checks.
---

# Project Quality

Inspect `settings.gradle.kts`, the module `build.gradle.kts` files and the actual Gradle tasks before running checks, from the repo root with `gradlew.bat`. Distinguish build, unit tests, device and visual checks. Do not contact a live sidecar or mutate user data without authorization. Report exact results and platform gaps (missing SDK, no device).
