# Offnote settings and configuration: reference for the Android port

Source of truth: the Qt desktop client (`qt-offnote/config.cpp`, `settingswindow.cpp`, `router.cpp`, `delivery.cpp`, `store.cpp`, `main.cpp`). Everything below is what the desktop app does today. Items marked **(desktop only)** have no direct Android meaning; a suggested Android equivalent is given where one exists.

## 1. Settings screen structure

The desktop Settings window has five sections, plus a footer with **Save** and **Close**.

| Section | Purpose | Port to Android? |
|---|---|---|
| Connections | Add, edit, remove, and test destinations | Yes |
| Routing | Default connection, tag rules, "Try it" preview | Yes |
| Shortcuts | Global hotkey and save key | No (see 6) |
| General | Autostart, data folder paths | Mostly no (see 7) |
| Outbox | Recent notes, delivery status, retry | Yes |

Footer behavior: Save is disabled until something changes. The title shows "(unsaved changes)" while dirty. Closing while dirty asks "Discard your unsaved changes?". Validation errors are listed in the footer and block saving. After a successful save the footer shows "Saved and applied." (or "Saved. <warning>").

## 2. Config file (`config.yaml`)

Same shape on both platforms. Keep field names exactly.

```yaml
shortcuts:
  toggle_note: "Alt+Space"
  save_note: "Alt+Enter"

connections:
  - name: personal
    type: markdown          # markdown | obsidian | logseq | affine
    path: "notes"           # file-based types only
  - name: wiki
    type: affine
    sidecar_url: "https://host:8787"
    sidecar_token: "..."
    sidecar_connector: "my-connector"

routing:
  tags:
    work: wiki              # tag (no #) -> connection name, order preserved
  default: personal
```

Rules the parser and writer follow:

- Top level must be a mapping. An empty file parses as defaults.
- Unknown keys are ignored. Non-mapping entries in `connections` are skipped.
- All scalars are read as strings. The writer double-quotes every value.
- Writer emits only relevant fields: `sidecar_*` for `affine`, `path` for the rest. Empty optional fields are omitted.
- `routing.tags` is always written, as `{}` when empty (never null).
- If `shortcuts` values are missing or empty, defaults apply (`Alt+Space`, `Alt+Enter`). The Android app should still round-trip these keys so the file stays compatible with desktop.
- Max file size 1 MB. A parse failure is reported without echoing values, so tokens never leak into messages.
- First run seeds one connection: `personal`, `markdown`, path `notes`, default `personal`.
- Writes are atomic (temp file, then rename). A one-time `config.yaml.bak-qt` backup is kept the first time desktop overwrites the file.
- **Never open the editor on an unreadable config.** Saving would replace it with an empty one. Show the parse error and stop.

## 3. Connections

Each connection is a named destination.

| Field | YAML key | Applies to | Notes |
|---|---|---|---|
| Name | `name` | all | Required, unique, no commas |
| Type | `type` | all | `markdown`, `obsidian`, `logseq`, `affine` |
| Folder / Vault / Graph | `path` | markdown, obsidian, logseq | Label changes by type. Required |
| Sidecar URL | `sidecar_url` | affine | Required, must start with `http://` or `https://` |
| Token | `sidecar_token` | affine | Required. Password field with a **Show** checkbox |
| Connector | `sidecar_connector` | affine | Required. A name from the sidecar's `connectors.json` |

Type labels in the UI: "Markdown folder", "Obsidian vault", "Logseq graph", "AFFiNE (via sidecar)". Switching type shows or hides the folder row versus the three sidecar rows.

### Validation (`validateConnection`)

Shown live: invalid list entries turn red, invalid fields get a red border, and one message appears for the open connection ("This connection needs a folder path.").

- Name empty, or contains `,`: "needs a name" / "name cannot contain a comma".
- File types: path empty is invalid.
- AFFiNE: URL, token, and connector all required. URL must start with `http://` or `https://`.
- Token must be visible ASCII only (0x21 to 0x7E): no spaces, line breaks, or non-ASCII. It goes into an HTTP header, so this prevents header injection.
- Unknown type is invalid.
- Duplicate names across connections are invalid.

### Actions

- **Add connection**: creates `connection`, `connection2`, `connection3`... (first unused), selects it, focuses the name field. New connections default to type `markdown` with an empty path, so they start invalid.
- **Remove**: confirmation "Remove "<name>"?".
- **Rename**: updates every tag rule and the default that pointed at the old name.
- **Browse...** (folder picker): on Android use the Storage Access Framework (see 8).
- **Send test note**: runs the real delivery to that connection with the text `current time testing - <UTC ISO time>`. Disabled while a test is running or the connection is invalid. Result: "Sending...", then "Sent a test note. Check the destination." or the error. Runs off the UI thread.

## 4. Routing

- **Default connection**: a dropdown of connection names. A default that no longer exists shows as "<name> (missing)" and the field is marked invalid. If none is selected and connections exist, the first is picked automatically.
- **Tag rules**: list of rows `# [tag] goes to [connection] [Remove]`. A leading `#` typed in the tag box is stripped. Empty state: "No tag rules. Every note goes to the default connection." **Add tag rule** defaults to the first connection.
- **Try it** preview: type a sample note, see "Tags found: #a, #b. Goes to: x, y". With no tags it says "No tags found." and shows the default. With nothing to route to it says "nowhere (set a default connection)".

### Validation (`validateConfig`)

- Every connection valid and names unique.
- Default connection set, and it matches a connection.
- Each non-empty tag rule points to an existing connection.
- A tag listed twice is an error. Rules with an empty tag are ignored.

### Routing algorithm (`router.cpp`), port this exactly

`extractTags(text)`:

- A tag starts with `#` at the start of the text or right after whitespace.
- It runs until whitespace or another `#`.
- Trailing characters that are not a letter, digit, `_`, `-`, or `/` are trimmed.
- An empty result is not a tag.
- Unicode letters and digits count. Duplicates are dropped, order is kept.

`resolveTargets(config, tags)`:

- For each tag in order, add the connection of every rule with an exact, case-sensitive match. No duplicate connections.
- If nothing matched, use `routing.default` (if set).
- A note can go to several connections.

## 5. Capture and delivery behavior that settings drive

- Save trims the note. Blank means "Write a note first." and nothing is saved.
- The note is inserted into the local outbox first (status `queued`, with tags, resolved targets, and `source`). Delivery happens in the background, so saving never waits on the network.
- If config is unreadable at save time, the note is still saved with no targets. The retry pass routes it later.
- If no targets resolve, the note is still saved. Feedback: "Saved locally, but no default connection is set: open Settings".
- Retry sweep runs every 30 seconds and on demand. One sweep at a time. Per pending note, for each target:
  - Connection missing: error "routing points to connection '<name>' which is not defined".
  - Delivered targets are dropped from the note's target list. Only failed targets stay and are retried. When none remain the note is marked processed.
  - Errors are stored per note as `name: reason; ...`.
- Delivery writes use the note's **original saved time**, including after retries.

### Destination formats

| Type | Output |
|---|---|
| markdown / obsidian | `<path>/yyyy-MM-dd.md`. New file starts with `# dddd, MMMM d yyyy` (English). Each note appends `## HH:mm:ss`, blank line, text, blank line |
| logseq | `<path>/journals/yyyy_MM_dd.md`. Appends `- HH:mm:ss <text>`; newlines in text become `\n  ` so continuation stays inside one block |
| affine | `POST <sidecar_url>/append` (trailing `/` stripped). Header `Authorization: Bearer <token>`. JSON `{"connector", "texts": ["<yyyy-MM-dd HH:mm:ss>\n<text>"], "date": "yyyy-MM-dd"}`. Success is any 2xx |

Sidecar HTTP rules: 10 s connect/send timeouts, 30 s receive. Never follow an https to http redirect. Error text is the status code only (a response body could echo the note or token).

## 6. Shortcuts (desktop only)

Two settings, both stored in `config.yaml`: `toggle_note` (global open/hide hotkey) and `save_note` (save inside the note window), each with a Reset button. Both need a modifier. `Ctrl+Enter` and `Alt+Enter` always save regardless of the setting; `Esc` hides the window.

Android has no global hotkey. Suggested: omit the UI, but keep `shortcuts:` in the YAML untouched on save so desktop still works. If you want a hardware-keyboard equivalent, a "send on Ctrl+Enter" behavior is the only reasonable match.

## 7. General (desktop only, mostly)

- **Start with Windows** (registry Run key): Android equivalent is a boot-receiver / persistent-notification toggle, if wanted.
- **Data folder, config file, note outbox paths**, plus **Open data folder**: Android could show the app storage location and a share/export action for `config.yaml`.
- Desktop note: other clients share the same data folder, so run only one client at a time to avoid double delivery.

## 8. Outbox

Header: "Every saved note and whether it has been delivered. Pending notes are retried every 30 seconds."

- Shows the latest 200 notes, newest first. Columns: Saved (`yyyy-MM-dd HH:mm`, local time), Status, Destination (targets comma-joined, "-" if none), Note (first line; tooltip shows first 600 chars).
- Status: **Delivered** (green), **Queued** (blue, no error yet), **Retrying** (red, has an error; the error is shown on hover, trimmed to 300 chars).
- Summary line: "N note(s) waiting for delivery", "Everything delivered. Showing the latest N.", or "No notes yet. Saved notes appear here."
- **Refresh** and **Retry pending now**. Retry is only visible when at least one pending note has an error.
- Tray tooltip, outbox menu label, and retry visibility show the pending/failed count; on Android this maps to the notification or in-app badge.

### Note table schema (keep compatible)

```sql
CREATE TABLE IF NOT EXISTS notes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  created_at TEXT NOT NULL,   -- UTC ISO-8601
  data TEXT NOT NULL,
  tags TEXT,                  -- comma-joined
  targets TEXT,               -- comma-joined connection names still to deliver
  processed INTEGER NOT NULL DEFAULT 0,
  processed_at TEXT,
  error TEXT,
  source TEXT                 -- "qt" on desktop
);
```

Android uses Room with the same logical shape. Per `CLAUDE.md`, do not change this without a tested migration that preserves queued and failed notes.

## 9. Other tray actions that need an equivalent

- **Reload config**: re-reads `config.yaml` and reports "Config reloaded." or the problem. Android equivalent: re-parse after paste/import.
- **Settings...** and **Outbox**: entry points to the screens above.

## 10. Android-specific notes

- **Config entry**: the README says Android currently takes a pasted config. A real settings UI should edit the same model and also keep a paste/import and export option, so a desktop `config.yaml` can be copied across.
- **Token storage**: encrypted preferences (already required by `CLAUDE.md`). Clients store only sidecar URL, token, and connector name. Never log tokens or note contents.
- **File-based connections**: desktop treats a relative `path` as under the app data folder and an absolute path as-is. Android should resolve relative paths under app-private storage, and use SAF (`ACTION_OPEN_DOCUMENT_TREE` plus a persisted URI permission) for user-chosen folders, since raw absolute paths from desktop config will not work. Decide how to represent a SAF URI in `path` without breaking desktop reading the file.
- **Cleartext HTTP**: an `http://` sidecar sends the token unencrypted. Warn the user, or require HTTPS or a private network, as the README advises.
- **Accessibility**: desktop sets accessible names on every control (e.g. "Connection name", "Sidecar token", "Show sidecar token", "Default connection", "Connection for this tag"). Match with content descriptions.
- **Themes**: desktop is dark only in Settings; Android must support light and dark per `CLAUDE.md`.

## 11. Checklist of what to build

1. Connections: list, add, remove (with confirm), rename propagation, type-dependent form, live validation, show/hide token, test note.
2. Routing: default picker, tag rules add/remove/edit, live preview, validation.
3. Outbox: list with status, error detail, refresh, retry (conditional), pending count.
4. Config: YAML read/write with the exact keys above, atomic save, backup, 1 MB limit, refuse to edit unreadable config, import/export.
5. Dirty tracking, validate-then-save, discard confirmation, saved/error feedback.
6. Shared logic to port with unit tests: `validateConnection`, `validateConfig`, `extractTags`, `resolveTargets`, and the three destination formats.
