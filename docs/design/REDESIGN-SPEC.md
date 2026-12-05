# Offnote redesign spec: "Pine & Marigold"

> **Superseded in part (2026-12-05):** the Android notes-list section of this spec (single-column day timeline with a status dot per card) is replaced by `ROADMAP.md` Phase A (Android 1.9.0): a Keep-style staggered grid with no delivery status on cards, and a separate Settings → Delivery log. The tokens, theme and other sections still apply.

Status: design spec, ready to implement. Mockup: `Android/design/mockups/offnote-redesign-mockup.html` (open in a browser; light and dark, phone and desktop).

Scope: the Android app (`Android/shared-ui` plus a few host edits in `Android/app`) and the web app (`web/`). The Qt desktop client is **out of scope**. shared-ui's `desktop` JVM target must still compile.

Reference points: memos (one timeline, composer card on top, quiet metadata, tags inline) and Google Keep ("Take a note…" box, soft white cards on a tinted page, hover-revealed actions, fast keyboard capture).

---

## 0. Hard constraints (repeat of the brief; a violation is a blocker)

- No Room schema change (`NoteDatabase` version 5 in `NoteStore.kt`; `Android/CLAUDE.md` saying 3 is stale). No web SQLite schema change. No sync contract change. No config key renames (`connections`, `routing`, and everything under them).
- Android gets **no** pin, archive, per-note color, delete, or edit in this pass. They need data changes and are **OUT OF SCOPE**.
- Allowed: anything derived at render time. That covers tag chips parsed from text, day grouping, in-memory search and filtering, and UI-model fields (`NoteListItem`) filled by the host from existing columns.
- Must keep: fast capture, blank-note handling, keyboard submit (`isSaveKey`, Ctrl/Cmd+Enter on web), status and retry visibility, accessibility labels, light and dark themes, and error feedback.
- shared-ui stays free of Android, Room and WorkManager imports.
- The web app runs self-hosted on a LAN. **It must not load anything from a CDN**, Google Fonts included.

---

## 1. Design principles (ADHD-informed)

| # | Principle | What it means on screen |
|---|---|---|
| P1 | **Capture in under 2 s, zero decisions** | The app opens with the cursor in the composer and the keyboard up. Nothing has to be picked before typing. Tags are optional and typed inline (`#work`). Voice and ink are one tap and never in the way. |
| P2 | **One primary action per screen** | Capture: **Save**. Notes: **New note** (FAB). Settings: **Save** (shown only when something changed). Web index: **Save** in the composer. Everything else is tonal, outlined or a text button. |
| P3 | **Low visual noise** | One accent hue (pine). Metadata in small muted type. No uppercase section shouting, no emoji glyphs as UI, and no border plus shadow plus fill on the same element. |
| P4 | **Visible but calm status** | Delivery state is a 8 dp dot plus one word ("Sent", "Waiting", "Not sent"). Problems become a single marigold banner with one button. They are never red per card. |
| P5 | **No shame states** | No red for undelivered notes, no counts of "failed", no "overdue". The copy says "Not sent yet, safe on this phone". Red (`error`) is reserved for invalid input and destructive confirmations. |
| P6 | **Forgiveness** | Drafts autosave (existing). Web archive shows **Undo** for 8 s. Settings back-navigation keeps the existing unsaved-changes dialog. Nothing destructive happens without a confirm or an undo. |
| P7 | **Reduced choice paralysis** | At most 6 filter chips are visible on Android. Secondary web filters (place, calendar, view density) sit behind one disclosure. Settings are ordered by how often they are used. |
| P8 | **Strong focus** | A 2 px pine focus ring with a 2 px offset on every interactive element. The focused composer lifts one elevation step. Focus is never removed (`outline: none` only with a visible replacement). |
| P9 | **Small dopamine confirmations** | After a save, a pill reading "✓ Saved" (or "✓ Saved, sending to #work") fades in for 1.8 s and is announced politely. Then the composer clears and refocuses, ready for the next thought. |
| P10 | **Gentle motion** | 150 to 220 ms, ease `cubic-bezier(.2,0,0,1)`, fades and 4 px lifts only. No bounce, no parallax. Web honors `prefers-reduced-motion`. Android Compose already scales with the system animator duration (Settings > Remove animations sets it to 0). |

---

## 2. Layout decision: single-column timeline (memos), Keep-style cards

**Decision: one chronological timeline grouped by day on both platforms. Not a Keep masonry board.**

Why:
1. Offnote is a chronological inbox of thoughts that sync in from devices. "When did I think that?" is the main retrieval cue, and day headers support it directly.
2. Every Android note carries a delivery status. A linear list lets the eye scan one status column. In masonry the status lands in a different place on every card.
3. Masonry with CSS `columns` scrambles reading order and tab order, which is bad for screen readers and keyboard users. Varying card heights add scanning load (P3).
4. Keep's main distinguishing feature, per-note color, needs a data field, which is out of scope.

What we take from Keep: white cards with soft corners on a tinted page, the collapsed "Take a note…" composer that expands on focus, actions that appear on hover or focus (always visible on touch), and the `c` / `/` keyboard shortcuts.

Web keeps its existing **Columns 1/2/3** and **Newest/Oldest** preferences (`POST /prefs`, stored settings). Multiple columns stay a CSS **grid** (row-major, tab order preserved). The default and recommended setting is 1 column at a 680 px measure.

---

## 3. Design tokens (identical on web and Android)

### 3.1 Color: complete M3 scheme

A calm pine-green primary, a warm marigold accent (tertiary) for "needs a look" and celebration, and neutral greige surfaces. **Every slot below must be set.** Any slot left out of `lightColorScheme()` / `darkColorScheme()` silently falls back to the M3 purple baseline.

| Compose role | CSS variable | Light | Dark |
|---|---|---|---|
| primary | `--primary` | `#2F6B5F` | `#93D3C2` |
| onPrimary | `--on-primary` | `#FFFFFF` | `#00382F` |
| primaryContainer | `--primary-container` | `#CDE8DF` | `#1E4F45` |
| onPrimaryContainer | `--on-primary-container` | `#0B2F28` | `#C9EDE3` |
| secondary | `--secondary` | `#56625E` | `#BAC9C3` |
| onSecondary | `--on-secondary` | `#FFFFFF` | `#24332F` |
| secondaryContainer | `--secondary-container` | `#DCE5E1` | `#34433F` |
| onSecondaryContainer | `--on-secondary-container` | `#142420` | `#D6E5DF` |
| tertiary (marigold) | `--tertiary` | `#7A5900` | `#EFC459` |
| onTertiary | `--on-tertiary` | `#FFFFFF` | `#402D00` |
| tertiaryContainer | `--tertiary-container` | `#FCE7AE` | `#4D3A06` |
| onTertiaryContainer | `--on-tertiary-container` | `#2A1D00` | `#FCE7AE` |
| error | `--error` | `#B3412E` | `#F4AB9C` |
| onError | `--on-error` | `#FFFFFF` | `#5F1609` |
| errorContainer | `--error-container` | `#F9DCD5` | `#6E2618` |
| onErrorContainer | `--on-error-container` | `#3F0E06` | `#FFDAD2` |
| background | (same as `--surface`) | `#F6F6F3` | `#121514` |
| onBackground | (same as `--on-surface`) | `#1C1F1E` | `#E2E4E1` |
| surface | `--surface` | `#F6F6F3` | `#121514` |
| onSurface | `--on-surface` | `#1C1F1E` | `#E2E4E1` |
| surfaceVariant | `--surface-variant` | `#E2E5E1` | `#3F4744` |
| onSurfaceVariant | `--on-surface-variant` | `#4E5552` | `#BEC6C2` |
| outline | `--outline` | `#7A817D` | `#89918D` |
| outlineVariant | `--border` | `#CDD2CE` | `#3F4744` |
| inverseSurface | `--inverse-surface` | `#2E3230` | `#E2E4E1` |
| inverseOnSurface | `--inverse-on-surface` | `#EFF1EE` | `#2E3230` |
| inversePrimary | (none) | `#93D3C2` | `#2F6B5F` |
| surfaceContainerLowest | `--surface-lowest` | `#FFFFFF` | `#0D100F` |
| surfaceContainerLow | `--surface-container-low` | `#F1F2EE` | `#1A1D1C` |
| surfaceContainer | `--surface-container` | `#ECEDE9` | `#1E2120` |
| surfaceContainerHigh | `--surface-container-high` | `#E6E8E3` | `#282C2A` |
| surfaceContainerHighest | `--surface-container-highest` | `#E0E3DE` | `#333735` |
| surfaceDim | (none) | `#D8DBD6` | `#121514` |
| surfaceBright | (none) | `#F6F6F3` | `#383C3A` |
| scrim | (none) | `#000000` | `#000000` |

**Extra roles** (not in M3; web uses CSS vars, Android uses `object OffnoteExtraColors` in `OffnoteScreens.kt` with a `@Composable fun extras()` that picks by `isSystemInDarkTheme()`):

| Role | CSS variable | Light | Dark |
|---|---|---|---|
| card | `--card` | `#FFFFFF` | `#1A1D1C` |
| success | `--success` | `#2E7D4F` | `#86D3A0` |
| successContainer | `--success-container` | `#D4EEDC` | `#1D4A2E` |
| onSuccessContainer | `--on-success-container` | `#0A2E17` | `#C8F0D4` |

`card` equals `surfaceContainerLowest` in light and `surfaceContainerLow` in dark. Note cards and the composer use `card`, so they are white on a greige page in light mode and slightly lifted in dark mode.

**Status color mapping** (dot plus label; the label is always present, so color is never the only signal):

| State | Source (`NoteListItem`) | Dot | Label | Label color |
|---|---|---|---|---|
| Draft | `draft` | hollow ring, `outline` | "Draft" | onSurfaceVariant |
| Waiting | not draft, not failed, not delivered | filled `outline` | "Waiting" | onSurfaceVariant |
| Sent | `delivered` | filled `success` | "Sent" | onSurfaceVariant |
| Not sent | `failed` | filled `tertiary` (marigold) | "Not sent" | `tertiary` |

### 3.2 Typography

**Phase 1 (this pass): system families on both platforms.** That means Roboto or Google Sans on Android, and on the web the stack `system-ui, -apple-system, "Segoe UI", Roboto, sans-serif`. Personality comes from scale, weight, color and shape, not from a font download. **Phase 2 (OUT OF SCOPE, optional):** *Atkinson Hyperlegible Next* (OFL), chosen for character distinctness. It would be bundled as files: woff2 in `web/internal/handler/static/fonts/`, and on Android `compose.components.resources` plus ttf in `shared-ui/src/commonMain/composeResources/font/`. Never served from a CDN.

| Token | Compose slot | Size / line (sp = px) | Weight | Use |
|---|---|---|---|---|
| title | `titleLarge` | 22 / 28 | 600 | Screen titles, web `h1` (desktop 24/30) |
| section | `titleSmall` | 14 / 20 | 600, letter-spacing .1 | Settings group titles and day headers. Sentence case, color `primary` (settings) or `onSurfaceVariant` (day headers) |
| subtitle | `titleMedium` | 16 / 24 | 600 | Card titles, empty-state headings |
| note | `bodyLarge` | 16 / 24 | 400, letter-spacing .15 | Note body and composer input. **Web moves from 15 to 16 px.** |
| body | `bodyMedium` | 14 / 20 | 400 | Secondary text, banners |
| small | `bodySmall` | 12 / 16 | 400 | Hints |
| label | `labelLarge` | 14 / 20 | 600 | Buttons |
| meta | `labelMedium` | 12 / 16 | 500, tabular numerals | Time, status word, chips |

Reduce `bodyLarge` letter-spacing from the M3 0.5 to 0.15 (it reads too loose for notes). Add `titleSmall` and `bodySmall` to `OffnoteTypography`; both are used today but fall back to defaults.

### 3.3 Spacing, radius, elevation, motion

- **Spacing (4-pt):** 4 · 8 · 12 · 16 · 20 · 24 · 32 (CSS `--s1..--s8` already exist; keep them). Screen gutter is 16 on phones (Android changes from 20 to 16) and 24 on desktop. Gap between cards is 8 inside a day and 20 before a day header.
- **Radius:**

  | Token | Value | Compose | CSS |
  |---|---|---|---|
  | chip / extraSmall | 8 | `extraSmall` | `--r-xs` |
  | input / small | 12 | `small` | `--radius-sm` |
  | card / medium | 16 | `medium` | `--radius` |
  | composer, banner / large | 20 | `large` (**changes from 28 to 20**) | `--r-lg` |
  | sheet / extraLarge | 28 | `extraLarge` | `--r-xl` |
  | pill (buttons, search, FAB) | 999 | `CircleShape` / `RoundedCornerShape(50)` | `--r-pill` |

- **Elevation:** cards are flat. Light mode uses a 1 px `outlineVariant` border; dark mode has no border and gets its lift from the `card` color. The composer is level 1 (`--shadow-1`, Compose `tonalElevation 0, shadowElevation 1.dp`). The focused composer is level 2. The FAB is level 3 (M3 default). Shadows in light mode: `--shadow-1: 0 1px 2px rgba(28,31,30,.06), 0 1px 3px rgba(28,31,30,.10)` and `--shadow-2: 0 2px 4px rgba(28,31,30,.08), 0 8px 20px -6px rgba(28,31,30,.18)`. In dark mode, use the same values with rgba(0,0,0,.5/.6).
- **Motion:** `--ease: cubic-bezier(.2,0,0,1)`. Durations: 150 ms for hover and focus, 220 ms for the save pill and banner enter, 180 ms for card enter (opacity 0 to 1 plus 4 px translateY). Compose uses `tween(220, easing = CubicBezierEasing(.2f, 0f, 0f, 1f))`.

---

## 4. Components

### 4.1 Composer (memos top card + Keep "Take a note")
- A `card` surface with `large` radius, 1 px `outlineVariant` border in light mode, and `--shadow-1`. On focus it gets a `primary` border and `--shadow-2`.
- Inside: a **borderless** multi-line input (no outlined field inside a card), `note` type, placeholder "Take a note… #tags file it".
- A **live tag preview** sits under the input when the text contains tags. It shows chips for `SettingsLogic.extractTags(text)` (Android) and parses `#\w+` in `app.js` (web), prefixed by the muted label "Files to". Purely derived.
- A toolbar row at the bottom of the card: secondary tools on the left (Android: Ink, Voice icon buttons, 48 dp targets; web: "Add place" toggle), the shortcut hint "Ctrl+Enter" (web, desktop widths only), and the **Save** filled pill on the right. Save is disabled while the text is blank.
- Web collapsed state: when the page loads and the composer is not focused, it shows as a one-line field (`rows=1`, toolbar hidden). It expands on focus or when it holds text, via the CSS `.composer:focus-within, .composer.has-text`. On Android the composer is always expanded (the capture screen *is* the composer).
- Save success: the pill "✓ Saved" (successContainer / onSuccessContainer, pill radius) fades in at the top-right of the card for 1.8 s, announced through `aria-live="polite"` (web) or `liveRegion = Polite` (Compose). Then the input clears and keeps focus.

### 4.2 Note card
- `card` surface, `medium` radius, padding 16 (web 16/18), flat.
- Order inside the card:
  1. body (`note` type; Android shows at most 8 lines with a "Show more" text button; web shows the full text);
  2. tag chips;
  3. footer row: meta on the left (time, place on web, kind icon on Android), status on the right (Android only). On web, the actions follow in the same row, right-aligned.
- Time is shown as clock time only (`14:05`), because the day header carries the date. Archive and search views without headers show `2 Dec, 14:05`.
- Web actions (Copy, Pin/Unpin, Archive/Unarchive) are text buttons, 32 px tall, `onSurfaceVariant` turning `primary` on hover. Inside `@media (hover:hover)` they sit at `opacity:0` and go to `opacity:1` on `.note:hover, .note:focus-within`. They are always visible on touch.
- A pinned note (web) shows a small pin glyph plus "Pinned" in the meta row and a 3 px `primary` left inset (`box-shadow: inset 3px 0 0 var(--primary)`). The heavy border goes.
- Voice (Android) has a 40 dp tonal play/stop button on the left of the body. The transcription state shows as a `bodySmall` muted line under the body.
- Ink (Android) has a pen icon in the meta row. The body reads "Ink note".

### 4.3 Tag chip
- Height 24 (web 24 px, Android 28 dp tap area via padding), `extraSmall` radius, `secondaryContainer` / `onSecondaryContainer`, `meta` type, text `#tag`.
- Auto tags (web): transparent background, 1 px dashed `outline`, `onSurfaceVariant` text. Remove the "AUTO" `::before` pseudo text and use `title="Suggested automatically"` plus `aria-label="Suggested tag work"`.
- Filter chips (Android notes screen): M3 `FilterChip`. When selected they use `secondaryContainer` with a check icon.
- Active-filter chips (web chipbar): same style plus a ✕ button that is at least 24×24 with an `aria-label` (existing labels kept).

### 4.4 Status
- On a card: dot plus word (table 3.1). Android only; web notes have no delivery state.
- Problem banner (Android notes, shown when `hasFailed`): `tertiaryContainer` with `large` radius, padding 16.
  - Text, `body` type: **"Some notes haven't been sent yet. They're safe on this phone."**
  - Button, `FilledTonalButton` (onTertiaryContainer text): **"Try again"**. While a retry runs (local state, 1.5 s) the label becomes "Trying…" next to a 16 dp `CircularProgressIndicator`.
  - The host `status` string, if any, appears under the text in `bodySmall`.
  - **Do not add per-note retry.** Only the global WorkManager retry exists.
- Errors that need action (invalid input, sign-in failure) use `errorContainer` with `small` radius plus a warning icon and say what to do next.

### 4.5 Empty states
- Centered, no dashed box. A 48 dp icon in a `surfaceContainerHigh` circle, a heading (`subtitle`), one sentence (`body` muted), and one button.

  | Where | Heading | Sentence | Button |
  |---|---|---|---|
  | Android notes, none | "Nothing here yet" | "Notes you save show up here, newest first." | "Write a note" (onBack) |
  | Android notes, no match | "No notes match “q”" | "Try one word, or clear the filter." | "Clear" |
  | Web, none | "Your timeline is empty" | "Write your first note above. A #tag files it." | (none; the composer is the action) |
  | Web, no search match | "No match for “q”" | "Try fewer words, or clear filters." | "Clear filters" |
  | Web, filters | "Nothing matches these filters" | "Remove one above to widen it." | "Clear all" |

### 4.6 Search and filter bar
- **Android:** a pill `TextField` (height 48, `surfaceContainerHigh`, no border, leading Search icon, trailing Clear icon when non-empty) labeled "Search notes". It is case-insensitive over `text + transcription`, live, with no submit.
  - Under it is one horizontally scrolling `FilterChip` row, single-select: **All · Not sent (n)** (only when any failed) **· Voice** (only when present) **· Ink** (only when present), plus up to **3** most frequent tags. Never more than 6 chips.
- **Web:** keep `<form id="filters">` and its field names (`q`, `near`, `date`, `tag`). Restyle it as a single pill search field (the `q` input, leading magnifier via background SVG data URI) plus a "More" `<details>` that holds the `near` input and the Filter button. Pressing Enter submits. The active-filter chip bar stays below.

### 4.7 Settings grouping (Android; web has fewer settings)
- Each group is a `surfaceContainer` card with `large` radius and padding 16. The group title above the card uses `section` type in `primary`, sentence case (replacing the ALL-CAPS `SectionLabel`).
- New order, by frequency: **Where notes go** (Routing first, then Connections) → **Sync** → **Lock screen** → **Voice to text** → **Backup & import** (was CONFIG) → **About**.
- The footer bar appears only while `dirty || errors.isNotEmpty() || savedTick`. It slides up 220 ms. "Saved ✓" auto-hides after 2 s (local `LaunchedEffect(savedTick)`). Its Save button is the screen's single filled button. Other buttons inside groups are `OutlinedButton` or `TextButton` (Remove stays `TextButton` with `error` color plus the existing confirm dialog).

---

## 5. Screens

### 5.1 Android: Capture (`MainActivity` → `CaptureScreen`)
```
┌ TopAppBar (surface, no tint): "Offnote" titleLarge, start-aligned ┐
│                                 [Notes ●] [⚙]                      │
├────────────────────────────────────────────────────────────────────┤
│ ┌ composer card (card, r20, weight 1f) ─────────────────────────┐  │
│ │ [✓ Saved, sending to #work]  (pill, 1.8 s, top-right)         │  │
│ │ Take a note… #tags file it                                    │  │
│ │ (cursor, keyboard up)                                         │  │
│ │ Files to  #work  #idea                                        │  │
│ │ ───────────────────────────────────────────────────────────── │  │
│ │ [✒ Ink] [🎙 Voice]                          [   Save   ]      │  │
│ └────────────────────────────────────────────────────────────────┘ │
│ Draft kept on this phone   (bodySmall muted, only when text≠"")    │
└────────────────────────────────────────────────────────────────────┘
```
- Switch `CenterAlignedTopAppBar` to `TopAppBar` (start-aligned, like memos and Keep). Actions: **Notes** (`Icons.AutoMirrored.Filled.List`, cd "Notes"). It gets a 6 dp `tertiary` `Badge` dot when the new param `waitingCount > 0`, cd "Notes, some not sent yet". Then **Settings** (existing).
- The bottom "Notes" `OutlinedButton` and the full-width Save row go away. Save moves into the card toolbar as a `Button` with pill shape and height 44.
- The mode pills are replaced by `IconButton`s inside the card toolbar using **vector icons**, not emoji. Add a new `OffnoteIcons.kt` with `Mic` and `Pen` `ImageVector`s built from Material Symbols paths (Apache-2.0). contentDescription "Voice note" and "Ink note" (existing strings).
- Remove the `OutlinedTextField` label "Quick note". Use a `BasicTextField`/`TextField` with transparent container and indicator colors, so the card is the field. Keep `focusRequester`, `onPreviewKeyEvent` (`isSaveKey`, `isDismissKey`), `minLines`, capitalization, and `semantics { contentDescription = "Note text" }`.
- The `status` surface stays above the card using `errorContainer` (it carries voice and permission errors).
- Ink and Voice modes: unchanged in behavior. They only pick up new tokens. Their `Text` hints use `bodySmall`. Replace the `VoiceRecordingPanel` "RECORDING" all-caps with "Recording".
- Lock-screen host (`QuickCaptureActivity`, `showSettings=false`, `showNotesButton=false`, `showCloseWhenText=true`): the same card. The top bar shows only Close plus the title "Quick note". Because the activity finishes right after saving, the host keeps its Toast, but with the text **"Saved"** instead of "Queued". Under the card, the `bodySmall` hint reads "Saving closes this. Unlock to see your notes."

### 5.2 Android: Notes (`OutboxActivity` → `NotesScreen`)
```
┌ TopAppBar: [←] "Notes" ───────────────────────────────────────────┐
│ ( 🔍 Search notes                                         ✕ )     │
│ [All] [Not sent 2] [Voice] [#work] [#idea]   → scrolls            │
│ ┌ banner tertiaryContainer ─────────────────────────────────────┐ │
│ │ Some notes haven't been sent yet. They're safe on this phone. │ │
│ │                                             [ Try again ]     │ │
│ └───────────────────────────────────────────────────────────────┘ │
│ Today                                         (stickyHeader)      │
│ ┌ card ─────────────────────────────────────────────────────────┐ │
│ │ Call the dentist about Thursday                               │ │
│ │ #todo                                                         │ │
│ │ 14:05                                          ● Waiting      │ │
│ └───────────────────────────────────────────────────────────────┘ │
│ Yesterday                                                          │
│ ┌ card ─ [▶] "Voice note" / Words written down ── 21:40 ● Sent ─┐ │
│                                              [✎ New note] (FAB)   │
└────────────────────────────────────────────────────────────────────┘
```
- The top bar gets a back arrow (`Icons.AutoMirrored.Filled.ArrowBack`, cd "Back") calling `onBack`. **Remove the "Back" OutlinedButton.**
- `ExtendedFloatingActionButton` with the `Edit` icon and the text "New note" calls `onBack` (MainActivity is underneath and refocuses).
- `LazyColumn` with `stickyHeader` per `dayLabel`. Headers use `section` type in `onSurfaceVariant` with a `surface` background, so they stay legible while stuck. contentPadding bottom is 96 dp so the FAB never covers the last card.
- Tapping a card toggles `expanded`, which shows the full text (beyond the 8-line clamp) and the status detail line (`statusDetail`, `bodySmall` muted, for example "Sent to work" or "Reason: timeout"). Use the semantics `stateDescription` "expanded"/"collapsed" and `onClickLabel` "Show details".
- Search, filter and expansion state are local `remember`/`rememberSaveable` in `NotesScreen`.

### 5.3 Android: Settings (`SettingsScreen`)
Regroup as in 4.7. Field content, validation, dialogs, YAML import/export, QR and sync behavior stay **unchanged**. This is visual only. The top bar subtitle "unsaved changes" becomes "Unsaved changes" (sentence case).

### 5.4 Android: About
Token pass only: no hard-coded colors, section titles use `section` type.

### 5.5 Web: Index / Timeline (`index.html` + `notes_partial.html`)
```
┌ topbar (surface, border-bottom) ─────────────────────────────────────────────┐
│ [o] Offnote    Notes  Map  Settings  About                user ▾  Sign out    │
├──────────────────────────────────────────────────────────────────────────────┤
│ ┌ sidebar 232px ─┐  ┌ main (max 680px) ───────────────────────────────────┐  │
│ │ Timeline  ●    │  │ ┌ composer ─────────────────────────────────────────┐│  │
│ │ Untagged       │  │ │ Take a note… #tags file it                        ││  │
│ │ Archive        │  │ │ Files to #work           Ctrl+Enter   [ Save ]    ││  │
│ │ ── Tags ─────  │  │ └───────────────────────────────────────────────────┘│  │
│ │ ☐ #work    12  │  │ ( 🔍 Search notes                 )  More ▾          │  │
│ │ ☐ #idea     4  │  │ [#work ✕] [“dentist” ✕]                 Clear all    │  │
│ │ ── Saved ────  │  │ Pinned                                               │  │
│ │ ▸ Calendar     │  │ ┌ card (inset pine edge) ──────────────────────────┐ │  │
│ │ ▸ View options │  │ Today                                                │  │
│ └────────────────┘  │ ┌ card ───────────────────────────────────────────┐ │  │
│                     │ │ body…  #chips   14:05 · 📍Home   Copy Pin Archive│ │  │
│                     │ Resurface a note ↻                                   │  │
└──────────────────────────────────────────────────────────────────────────────┘
```
- **Remove the duplicate brand** in `.sidebrand` (the topbar already has it).
- Sidebar order: Views (Timeline, Untagged, Archive; Calendar and Map stay as topbar or Map links), **Tags**, **Saved**, then `<details>` **Calendar** (existing mini-cal markup moved inside) and `<details>` **View options** (existing columns and order forms). Views use the `viewlinks` style with an active pill in `secondaryContainer`. Text glyphs (☰ ▦ ◉) are removed.
- `.timeline-title` stays as the `h1` but becomes visually smaller (title token). The "Surprise me" link becomes the quiet text link **"Resurface a note"** at the end of the list, not above it (no decisions before content). The surprise result card keeps its placement when active, with the eyebrow "From your past self" and a 1 px dashed `tertiary` border.
- Day headers: insert `<h2 class="dayhead">` when the day changes inside `range .Notes` (see W3). `position: sticky; top: 56px` with a `surface` background.
- The save-search form moves into the "More" `<details>` of the filter bar (it only matters once a filter exists). Show it only when a filter is active.
- Undo after archive: when the redirect carries `?archived=ID`, render the toast "Archived. **Undo**". Undo is a form POSTing to `/notes/ID/unarchive`. The toast sits at the bottom center as an `inverseSurface` pill and auto-hides after 8 s.
- Save confirmation: `?saved=1` renders the toast "✓ Saved" (same component, 2.4 s, `role="status"`).
- Phone top bar (≤ 480 px): brand on the left and a Settings icon button (`aria-label="Settings"`) on the right. Notes, Map and About move into the "Tags & filters" panel as links, and Sign out stays on the Settings page. This replaces today's wrapping third nav row.
- Below 860 px the sidebar collapses into a `<details class="sidepanel">` with the summary "Tags & filters", placed **under** the composer. Capture comes first.

### 5.6 Web: Tag (`tag.html`)
Same timeline component. The header becomes `h1` "#tag" with the muted count "12 notes", plus a back text link "← All notes". No composer here: a tag view opened in a new window is for reading.

### 5.7 Web: Settings (`settings.html`)
- Groups become cards titled with sentence-case `h2.section`: **Appearance** (theme as a 3-option segmented radio group System, Light, Dark, reusing the `.modeseg` CSS that already exists, plus Save), **Account** (signed-in line, Sign out, Sign out everywhere), **Your data** (Download all notes), and a `<details>` **Search setup** (existing advanced form unchanged).
- Every form field name and action stays the same.

### 5.8 Web: Login (`login.html`)
- A centered card (max 400 px) with the brand mark and "Offnote" above the title. Inputs are 48 px tall. The primary button is full width.
- Errors use the `errorContainer` box with copy that says what to do: "That username and password don't match. Check caps lock and try again." This is template copy only if the handler passes a generic error; **do not change the handler's auth error semantics.**
- The "First time here?" row stays.

### 5.9 Web: About and Map
- About: token pass. Section `h2` borders become 32 px spacing (no rules). The "Open questions" list stays.
- Map: bubbles use `primary-container` with a `primary` stroke (tokens). The place list becomes cards with tabular counts. The empty state follows 4.5.

---

## 6. Copy changes

| Where (file) | Old | New |
|---|---|---|
| Android capture placeholder (`OffnoteScreens.kt`) | "Jot it down… add #tags to route it" | "Take a note… #tags file it" |
| Android capture label | "Quick note" (field label) | (removed; the field is in the card) |
| Android draft hint | "Drafts are kept on this device when you leave the app." | "Draft kept on this phone" (only while text ≠ "") |
| Android save toast (`MainActivity.kt`) | Toast "Queued" | in-screen pill "✓ Saved" or "✓ Saved, sending to #tag1" (first tag); **remove the Toast** |
| Lock screen toast (`QuickCaptureActivity.kt`) | "Queued" | "Saved" |
| Android status (`OutboxActivity.kt`) | "Pending for X" / "Delivered to X" / "Failed: e" / "Draft" | label: Waiting / Sent / Not sent / Draft. `statusDetail`: "Will send to X" / "Sent to X" / "Not sent yet: e. Safe on this phone." / "Draft, not sent" |
| Android retry button | "Retry delivery" | "Try again" (inside the banner) |
| Android empty | "Nothing captured yet." / "Notes you save appear here until they're delivered." | see 4.5 |
| Android recording | "RECORDING" | "Recording" |
| Android settings sections | CONNECTIONS, ROUTING, TRANSCRIPTION (VOICE → TEXT), CONFIG, LOCK SCREEN, SYNC, ABOUT | Where notes go · Sync · Lock screen · Voice to text · Backup & import · About |
| Web composer placeholder | "Take a note…" | "Take a note… #tags file it" |
| Web save button | "Save note" | "Save" |
| Web location placeholder | "Location (optional)" | "Place" (behind the "Add place" toggle) |
| Web "Surprise me" | "Surprise me" | "Resurface a note" |
| Web surprise eyebrow | "From the archive of you:" | "From your past self" |
| Web paging | "Showing 20 of 340." | "20 of 340 notes" plus "Show 20 more" |
| Web filter button | "Filter" | "Search" (inside More) |
| Web empty (none) | "Nothing here yet." | see 4.5 |
| Web settings | "Save appearance" | "Save" |

---

## 7. Accessibility checklist (applies to every unit)

- [ ] Contrast: all text pairs in §7.1 meet WCAG AA (body text ≥ 4.5:1, large text and UI ≥ 3:1). Do not introduce new pairs without checking them.
- [ ] Visible focus on every interactive element: web `:focus-visible { outline: 2px solid var(--primary); outline-offset: 2px }`. Compose M3 defaults, plus no `indication = null` on clickable cards.
- [ ] Touch targets ≥ 48 dp on Android (icon buttons, chips via `minimumInteractiveComponentSize`), ≥ 32 px on web desktop and ≥ 44 px in `@media (pointer:coarse)`.
- [ ] Status is never color-only (dot plus word).
- [ ] Live announcements: save pill and toasts are `role="status"` / `aria-live="polite"` (web) and `liveRegion = LiveRegionMode.Polite` (Compose). The banner is announced once when it appears.
- [ ] Icon-only buttons have a contentDescription or `aria-label` (Notes, Settings, Voice note, Ink note, Play, Stop, Clear search, Back, Remove filter ✕).
- [ ] Keyboard: web `Ctrl/Cmd+Enter` saves, `c` focuses the composer, `/` focuses search (both ignored while typing in a field), `Esc` blurs the composer. Android `isSaveKey` and `isDismissKey` are kept.
- [ ] Reduced motion: the web `prefers-reduced-motion` block is kept and covers the new toast and pill. Compose uses `tween` (it obeys the system animator scale).
- [ ] Skip link kept (`.skip`). Headings stay in order (h1 per page, `h2.dayhead` per day).
- [ ] Hover-only actions are visible on `focus-within` and on touch devices.

### 7.1 Computed contrast (WCAG 2.1, from the token hexes)
See the table appended at the end of this document (§10), generated by script from the tokens.

---

## 8. Implementation checklist

Each unit fits one Sonnet executor pass. Units within a platform should run in the listed order (tokens first). Web and Android are independent.

### Web (run from `web/`; verification `go build ./... && go test ./...`)

**W1. Tokens and base CSS (`web/internal/handler/static/style.css`)**
- Replace the four duplicated color blocks with exactly three:
  1. `:root { …light… }`
  2. `@media (prefers-color-scheme: dark) { :root:not([data-theme="light"]) { …dark… } }`
  3. `:root[data-theme="dark"] { …dark… }`

  Use every variable in table 3.1, plus `--card`, `--success*`, `--r-xs`, `--r-lg`, `--r-xl`, `--r-pill`, `--ease`, and the new shadows.
- `--sans: system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif`. Body is 16px/1.5 on `var(--surface)`.
- Components restyled per §4: `.composer` (card, collapsed state, toolbar, `.savedpill`), `.note` (card, `.notefoot`, hover-reveal `.noteactions`, `.note.pinned` inset edge), `.chip`/`.chip.auto` (drop the `::before` "auto"), `.filterbar` (pill search, `.more` details), `.dayhead` (sticky, plus `grid-column: 1 / -1` so it spans every column under the Columns 2/3 preference), `.toast` (inverseSurface pill, fixed bottom center, enter animation), `.empty` (no dashed box, icon circle), sidebar `<details>` styles, settings `.group` cards, `.authcard`.
- Acceptance:
  - `grep -niE "6750a4|d0bcff|eaddff|21005d|4f378b|fef7ff|141218" web/internal/handler/static/style.css` returns 0 hits.
  - Exactly one `@media (prefers-color-scheme: dark)` block remains. The existing second block (`.chip a:hover` rgba override) is replaced by a token `--state-hover` (light `rgba(28,31,30,.08)`, dark `rgba(226,228,225,.12)`) defined in each theme block. This also fixes a current bug: an explicit light theme on a dark OS got the dark hover.
  - Every hex in table 3.1 appears.
  - Nothing scrolls horizontally at 360 px.
  - The `prefers-reduced-motion` block is retained.

**W2. Base, header and static templates (`templates/base.html`, `about.html`, `login.html`, `map.html`, `settings.html`, `tag.html`)**
- `base.html`: set the `theme-color` metas to `#F6F6F3` (light) and `#121514` (dark). Add `<div id="toast-region" class="toast-region" role="status" aria-live="polite"></div>` to `foot` before `</body>`.
- `settings.html`: the groups of 5.7. Theme becomes radio inputs `name="theme"` (same values) inside `.modeseg`. Do not rename fields or actions.
- `login.html`, `tag.html`, `map.html`, `about.html`: per 5.6, 5.8 and 5.9, plus copy from §6.
- Acceptance:
  - `grep -rn "6750a4" web/` returns 0 hits.
  - All form `name=`/`action=` attributes are unchanged (diff check).
  - Settings saving each theme still works (a manual POST round-trip, or the existing handler tests pass).

**W3. Timeline templates (`templates/index.html`, `templates/notes_partial.html`) and template funcs (`web/internal/handler/handler.go`)**
- Composer per 4.1: textarea `name="body"` with the `required` attribute kept, the location input `name="location"` inside a `<details class="addplace"><summary>Add place</summary>`, `<p class="tagpreview" aria-live="polite" hidden>`, `<span class="kbdhint">Ctrl+Enter</span>`, and `<button class="btn">Save</button>`.
- Sidebar per 5.5: remove `.sidebrand`, move the calendar and view options into `<details>`, and remove the glyph spans.
- Filter bar per 4.6. Keep `id="filters"` and all names. Move the save-search form into it and render it only when a filter is active.
- Day headers: add the template func `dayLabel(createdAt string) string` in `handler.go`'s FuncMap. It tries RFC3339 and `2006-01-02 15:04:05` (and `2006-01-02T15:04:05`), compares in server local time, and returns "Today", "Yesterday", or `Mon 2 Jan` (with the year appended when it isn't the current one). On a parse failure it returns "". Add `clock(createdAt) string` returning `15:04`, or the raw string on failure.
  - In `noteslist`: `{{$prev := ""}}{{range .Notes}}{{$d := dayLabel .CreatedAt}}{{if and $d (ne $d $prev)}}<h2 class="dayhead">{{$d}}</h2>{{end}}{{$prev = $d}}…`. Only render headers when `$.Filter.Mode` isn't "semantic" (that order isn't chronological). Inside `range`, use `$.` for page-level fields.
  - Each card uses `<time datetime="{{.CreatedAt}}">{{clock .CreatedAt}}</time>` when headers are shown, and the full `CreatedAt` otherwise.
- The notelist wrapper keeps the `cols-N` classes. The grid stays a grid (no CSS `columns`).
- Toast markup: `{{if .Saved}}…✓ Saved…{{end}}{{if .UndoID}}…Archived. <form action="/notes/{{.UndoID}}/unarchive" method="post"><button>Undo</button></form>{{end}}`.
- Add a unit test in `handler` for `dayLabel` and `clock` (table-driven: today, yesterday, older, other year, unparseable).
- Acceptance:
  - The `go test ./...` table test passes.
  - Posting a blank note still shows the existing error.
  - Tag checkboxes still submit `form="filters"`.
  - No horizontal scroll at 360 px.
  - No JS is needed to view or submit notes (progressive enhancement).

**W4. Behavior (`static/app.js`) and redirects (`handler.go`)**
- `createNote`: on success redirect to `/?saved=1`. `archiveNote`: redirect to `backTo(r)` with `archived=<id>` added to the query (use `url.Parse`, set the param, preserve the rest). `pageData` has no `Saved` field today (verified), so add `Saved bool` and `UndoID int64`. `listPageWith` reads `saved` and `archived` (validated as int64 > 0) into them. `unarchiveNote` must strip `archived` and `saved` from `backTo(r)` before redirecting. Otherwise, with JS off, the Referer still carries `?archived=ID` and the Undo toast reappears after undoing. Put the stripping in a helper `backToWithout(r, keys...)` and unit-test it.
- `app.js` (no dependencies; keep the existing copy and save-search code):
  1. Ctrl/Cmd+Enter in the composer textarea calls `form.requestSubmit()` if the trimmed value isn't empty.
  2. Keys `c` and `/` focus the composer or the search field when the event target isn't an input, textarea, select or contentEditable.
  3. Esc blurs the composer.
  4. Toggle `.has-text` on the composer and enable or disable Save on input.
  5. Live tag preview: show `#\w[\w-]*` matches (preceded by start or whitespace) as chips in `.tagpreview`.
  6. Toasts auto-hide (2.4 s saved, 8 s undo) and are removed from the DOM after the fade. Strip `saved` and `archived` from the address bar with `history.replaceState`, so a reload doesn't re-toast.
  7. Copy-button feedback reuses the toast ("Copied").
- Acceptance:
  - Manual check at 1280 px and 375 px in light and dark: save shows the toast; archive shows Undo, and Undo restores the note.
  - Ctrl+Enter submits; a blank note can't be submitted.
  - With JS disabled, save, archive and filters still work.
  - `go build ./...` and `go test ./...` are green.

### Android (run from `Android/`; verification `gradlew.bat :shared-ui:compileKotlinDesktop :app:assembleDebug :app:testDebugUnitTest`)

**A1. Theme tokens (`shared-ui/.../OffnoteScreens.kt`, lines ~38 to 148)**
- Replace `OffnoteLightColors` / `OffnoteDarkColors` with **every** slot in table 3.1 (including `scrim`, `surfaceDim`, `surfaceBright`, `inverse*`).
- Add `OffnoteExtraColors` (card, success, successContainer, onSuccessContainer for both modes) and `@Composable fun offnoteExtras()`.
- Typography per 3.2: add `titleSmall`, `bodySmall`, `labelSmall`; `bodyLarge` letterSpacing 0.15. Shapes: `large = 20.dp`, `extraLarge = 28.dp`.
- Update the header comment. Remove the "same purple as the launcher icon" claim and replace it with "Pine & Marigold, see docs/design/REDESIGN-SPEC.md".
- Acceptance:
  - `grep -rniE "6750A4|D0BCFF|EADDFF|21005D|4F378B|FEF7FF|141218" Android/shared-ui` returns 0 hits. (Verified before this pass: today every hit is in `OffnoteScreens.kt`, so no exceptions are needed.)
  - Desktop and Android targets compile.
  - Dark and light both render (manual).

**A2. Notes screen + UI model (`shared-ui/.../OffnoteScreens.kt` `NoteListItem`/`StatusChip`/`NotesScreen`; host `app/.../OutboxActivity.kt`)**
- `NoteListItem` gains fields, all defaulted so other call sites compile:
  - `delivered: Boolean = false`
  - `dayLabel: String = ""`
  - `timeLabel: String = ""`
  - `statusDetail: String = ""`

  `status` stays and now carries the short word.
- Tags are derived in shared-ui with `com.offnote.shared.settings.SettingsLogic.extractTags(item.text)` for `kind == "text"`. It is the same parser routing uses, so chips can't drift.
- Replace `StatusChip` with `StatusDot(label, kind)` per table 3.1 and a `KindIcon` (vector icons from A3's `OffnoteIcons`).
- `NotesScreen` per 5.2:
  - top bar back arrow;
  - search field;
  - filter chips (max 6; logic in a **public** (not `internal`; the `app` test module must see it) pure function `filterNotes(items, query, filter): List<NoteListItem>` in a new `shared-ui/.../NotesFilter.kt`, so it can be unit-tested);
  - banner with "Try again" / "Trying…";
  - `stickyHeader` by `dayLabel`;
  - expandable cards;
  - FAB "New note" → `onBack`;
  - empty states.

  The signature keeps all existing params; add nothing required.
- Host `OutboxActivity.loadRows()`:
  - set `delivered = note.processed`, `dayLabel` and `timeLabel` (parse `note.createdAt` ISO with `java.time`, local zone: Today / Yesterday / `EEE d MMM`, plus `yyyy` when not the current year; time `HH:mm`, respecting `DateFormat.is24HourFormat`);
  - `status` gets the word and `statusDetail` the sentence from §6.
  - Raise `dao.recent(50)` to `dao.recent(500)`. This is a query argument, not a schema change, so search covers more history. If the list stutters on device, report it rather than paginating in this pass.
- shared-ui has no test source set, so put `NotesFilterTest` under `app/src/test/java/com/offnote/app/`, importing from shared-ui. It covers query matching (case, transcription), the Not-sent filter, tag filter and the empty result.
- Acceptance:
  - `:app:testDebugUnitTest` green with the new test.
  - The failed banner shows only when `hasFailed`, and Try again still triggers the existing `onRetry`.
  - Voice play and stop still work.
  - TalkBack reads "Call the dentist…, Waiting, 14:05" per card.
  - No `contentDescription` lost.

**A3. Capture screen (`shared-ui/.../OffnoteScreens.kt` `CaptureScreen`/`ModeButton`; new `shared-ui/.../OffnoteIcons.kt`; small edits in `CaptureModes.kt`; hosts `app/.../MainActivity.kt`, `QuickCaptureActivity.kt`)**
- Per 5.1: start-aligned top bar, Notes icon with badge, the composer card, borderless field, tag preview (`SettingsLogic.extractTags`), card toolbar (Ink and Voice icon buttons, Save pill), draft hint, and the saved pill.
- The saved pill is internal state: when `onSave(...)` returns true, set `savedLabel = if (tags.isNotEmpty()) "Saved, sending to #${tags.first()}" else "Saved"` and clear after 1800 ms.
- New optional param `waitingCount: Int = 0`. MainActivity collects `noteDao().failedCount()` the same way OutboxActivity does and passes it.
- Remove the Toast in `MainActivity.onSave`. Change `QuickCaptureActivity` to `"Saved"`.
- `OffnoteIcons.kt`: `Mic`, `Pen`, `Pin` as `ImageVector.Builder` paths (Material Symbols, Apache-2.0, attribution comment).
- `CaptureModes.kt`: "RECORDING" becomes "Recording"; any hard-coded colors move to scheme roles (check with `grep -n "Color(0x" CaptureModes.kt`; ink pen palette colors are content and may stay).
- Acceptance:
  - Blank text keeps Save disabled, and the hardware save key on blank does nothing.
  - The keyboard save key still saves.
  - Focus returns to the field after a save.
  - Voice and ink entry and exit are unchanged.
  - Lock-screen capture still saves and closes.
  - No emoji glyphs remain as UI icons in `OffnoteScreens.kt` (`grep -n "🎙\|✒" ` returns 0).

**A4. Settings and About visual pass (`shared-ui/.../SettingsScreen.kt`, `AboutScreen.kt`)**
- `SectionLabel` uses `titleSmall` in `primary`, sentence case. Wrap each group's items in a `surfaceContainer` `Surface(shape = large)` card. Reorder the groups per 4.7 by moving whole `item {}` blocks; don't change their content.
- The footer only shows when `dirty || errors.isNotEmpty() || savedTick` (`AnimatedVisibility`, slide and fade). `savedTick` auto-clears after 2 s.
- About: replace hard-coded colors and caps headings with tokens.
- Acceptance:
  - Every existing field label, validation message, dialog and callback is untouched (diff shows moves and wrappers only).
  - `grep -n "\"CONNECTIONS\"\|\"CONFIG\"" SettingsScreen.kt` returns 0.
  - Compiles on both targets.

**A5. Mockup kept in sync.** If the implementation deviates, update `Android/design/mockups/offnote-redesign-mockup.html` in the same change (Android rule: UI decisions go through mockups).

---

## 9. Out of scope (needs data, contract or platform work)

- Android pin, archive, delete, edit, per-note color: Room schema change.
- Web per-note color or labels beyond tags: web SQLite schema change.
- Per-note retry on Android: needs a worker input contract change. The global retry stays.
- Merging Android capture and notes into a single memos-style screen: an Activity/navigation restructure. This pass keeps two screens that feel continuous (FAB "New note" ↔ Notes icon).
- New launcher icon or widget colors (`app/src/main/res/drawable/ic_launcher_*.xml`, `widget_quick_capture_*.xml`): the brand-icon refresh is a separate pass. The theme comment must stop claiming they match.
- The bundled Atkinson Hyperlegible Next font (Phase 2, §3.2).
- The Qt desktop client.
- Undo for an Android save (would need delete-before-delivery semantics).

---

## 10. Computed contrast ratios

Generated by a WCAG 2.1 relative-luminance script from the hexes in §3.1. All pairs pass; there are no FAIL entries.

| Pair | Use | Light | Dark | Needs |
|---|---|---|---|---|
| onSurface on card | note text on card | 16.61 | 13.28 | 4.5:1 |
| onSurface on surface | text on page | 15.34 | 14.36 | 4.5:1 |
| onSurfaceVariant on card | meta on card | 7.65 | 9.74 | 4.5:1 |
| onSurfaceVariant on surface | day header on page | 7.07 | 10.54 | 4.5:1 |
| onSurfaceVariant on surfaceContainer | settings text in group | 6.50 | 9.31 | 4.5:1 |
| primary on card | link / text button on card | 6.20 | 9.98 | 4.5:1 |
| primary on surface | link on page | 5.72 | 10.79 | 4.5:1 |
| onPrimary on primary | Save button label | 6.20 | 7.68 | 4.5:1 |
| onPrimaryContainer on primaryContainer | active nav pill | 11.16 | 7.39 | 4.5:1 |
| onSecondaryContainer on secondaryContainer | tag chip | 12.54 | 7.98 | 4.5:1 |
| tertiary on card | "Not sent" label | 6.45 | 10.28 | 4.5:1 |
| onTertiaryContainer on tertiaryContainer | banner text | 13.48 | 8.93 | 4.5:1 |
| onErrorContainer on errorContainer | error box | 12.71 | 8.30 | 4.5:1 |
| error on card | field error text | 5.66 | 9.02 | 4.5:1 |
| onSuccessContainer on successContainer | saved pill | 12.05 | 8.15 | 4.5:1 |
| inverseOnSurface on inverseSurface | toast | 11.45 | 10.17 | 4.5:1 |
| onSurfaceVariant on surfaceContainerHigh | search field text | 6.20 | 8.12 | 4.5:1 |
| success on card | Sent dot (UI) | 5.05 | 9.58 | 3:1 |
| tertiary on card | Not-sent dot (UI) | 6.45 | 10.28 | 3:1 |
| outline on card | Waiting dot / input border (UI) | 3.99 | 5.26 | 3:1 |
| primary on card | focus ring (UI) | 6.20 | 9.98 | 3:1 |
