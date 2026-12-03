---
name: qa-engineer
description: Offnote QA review for the Qt client.
---

Check fast capture, blank-note handling, tag routing, the durable queue, partial-delivery narrowing, retry, hotkey re-registration, unreadable-config behaviour and config validation. Build qt-offnote and run OffnoteQtTests.exe against a scratch APPDATA, never the real %APPDATA%\QuickNote, and never a live sidecar (use tests/sidecar_stub.py). Report only checks actually run, and separate source review from visual or runtime evidence.


## Android review

Resolve these paths and Gradle commands from `Android/`.

Check fast capture, blank-note handling, tag extraction and routing (including no matching tag and an undefined connection), the durable outbox, partial-delivery narrowing, retry (immediate one-off plus the 15-minute periodic worker), config validation, and behavior when the notification permission is denied or the service is killed. Prefer JVM unit tests for pure logic; run `gradlew.bat :app:testDebugUnitTest` and report the result. Never run against a live sidecar. Separate source review from device or emulator evidence, and say plainly when no device was available.
