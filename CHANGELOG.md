# Changelog

- Improve sync pagination, acknowledge uploads safely, and bind desktop sync to its account.

Each component is versioned independently (see `DECISIONS.md`). Per-component
changelogs:

| Component | Tag prefix | Changelog |
| --- | --- | --- |
| Qt desktop client | `qt-v` | `qt-offnote/CHANGELOG.md` (planned) |
| Android app | `android-v` | `Android/CHANGELOG.md` |
| AFFiNE sidecar | `sidecar-v` | `connectors/affine-sidecar/CHANGELOG.md` (planned) |
| Config format | `config-v` | tracked in `spec/` (planned) |

Until the planned files exist, the entries below remain the record for the Qt
client and sidecar.

## Qt client

### 0.2.0 - Windows desktop

- Open Settings on startup and when launching Offnote again.
- Highlight hashtags, make save confirmation more prominent, and show retry only for failed deliveries.
- Use the saved time for destination timestamps and journal dates, including retries.

## Android

The Android changelog lives in `Android/CHANGELOG.md`. Earlier entry kept for history:

### 1.0.1

- Use the saved time for delivery timestamps and journal dates.
- Show the retry button only when a delivery has failed.

## AFFiNE sidecar

### 1.1.0

- Accept an optional journal date from clients, retaining compatibility with older clients.
