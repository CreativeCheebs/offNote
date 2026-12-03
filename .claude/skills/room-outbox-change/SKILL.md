---
name: room-outbox-change
description: Change the Room outbox or config schema safely.
---

# Room Outbox Change

Read the Android scoped guidance first and resolve paths from `Android/`. The `notes` table (`NoteStore.kt`, `offnote.db`) and the YAML config (`ConfigStore.kt`) hold user data. Before changing either, read `NoteStore.kt`, `NoteRepository.kt`, `DeliveryWorker.kt` and `ConfigStore.kt`. Bump the database version with a forward `Migration` that preserves queued and failed notes, enable schema export so the migration is testable, and add a migration test. Keep config field names stable. Never test against a real device database or live sidecar.
