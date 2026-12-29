# Changelog

## 1.13.0

- Add Paper, Sage and Night themes with adjustable note size, spacing, typeface and contrast.

## 1.12.0

- Add one-tap voice, text and stylus widgets alongside Quick note.
- Save recordings automatically using the chosen transcription settings.
- Keep quick captures when the capture screen closes.
- Remove saved notes from this phone through the Notes screen.

## 1.11.0 (included in 1.12.0)

- Write on an open page with highlighted tags and labeled Ink, Voice and Save buttons.
- Switch between a date-grouped grid and timeline, or tap a tag to filter notes.
- Save a quick thought directly from Notes.
- See recording length and progress during playback.
- Find phone and delivery preferences in separate Settings groups.

## 1.10.1

- Delivery errors now say in plain words when an address uses http:// (the phone only sends over https://) or cannot be reached.

## 1.10.0

- New note and Notes screens now have a bottom bar: Search, Notes, Settings, within thumb reach and above the keyboard.
- Search opens the notes list with the search box ready to type.
- Notes screen: Settings moved from the search box to the bottom bar; calmer empty-list message.
- Save button is a little taller (48dp) for easier tapping.

## 1.9.2

- Settings → More → Export notes saves all notes, recordings and drawings as one SQLite file.

## 1.9.1

- Fixed: the Notes list and Delivery log showed nothing after 1.9.0, though every note was still saved on the phone.
- Settings: a Test button in Voice to text checks the address, key and model with a short silent clip.

## 1.9.0

- Notes list is now a Keep-style grid of note cards with "Search your notes", drawing thumbnails and a New note button.
- Delivery status, failures and Try again moved to Settings → More → Delivery log.
- New "Open app to" setting: New note (default) or Notes.
- New theme setting: System, Light, Dark, or Wallpaper colours on Android 12+.
- Markdown folders are no longer added on the phone; existing ones stay, read-only, handled by your PC.
- Settings regrouped into collapsible sections with plain-language labels; QR sign-in moved to Account & sync.
- Scan the small sign-in code from the website or your PC to sign this phone in; no Save step.
- Old OFFNOTE2 QR codes now only import settings; sign in with the new code instead.
- An empty account gets this phone's settings only after you choose Share.
- Settings wording is plainer: Destinations, AFFiNE bridge address, Access key, Workspace name, Restore/Save settings file.
- Connections, tag rules and voice-to-text settings now sync with your account across web, desktop and phone.
- If settings changed on another device first, this phone takes those and says so.
- Voice notes (with their words) and drawings now sync; drawings always upload their picture.
- New "Sync audio recordings" switch (on by default); when off, the audio stays on this phone.
- Voice notes and drawings from other devices download when you open them.
- Notes database updated to version 6; existing notes, including waiting and failed ones, are kept.

## 1.8.0

- Redesign: Pine & Marigold theme, composer card, searchable notes timeline by day, calmer delivery status and regrouped Settings.

## 1.7.1

- Show recent changes alongside version and roadmap decisions in About.
- Protect sync pagination and keep the signed-in account bound after sign-out.

## 1.7.0

- Two-way sync with the web hub: sign in once (or scan the desktop code), notes upload and download; pulled notes never re-post.
- Settings gains a sync section plus a lockscreen section explaining capture without unlocking on each phone, with a notification check.

## 1.6.1

- New app icon: note card with the teal tag line, plus a themed-icon variant.

## 1.6.0

- Settings gains a lockscreen section: how to capture without unlocking on each device, plus a button that checks the capture notification.

## 1.5.0

- QR phone login marks scanned content as unsaved edits, so Save enables.
- Leaving Settings with edits asks Save, Discard, or Keep editing (top arrow and system back).
- Voice notes ask on stop: write words now, save audio for later, or audio only; Settings names the default.
- Adding a transcription service later starts writing down past recordings.
- Notes list shows transcription status; Retry also retries failed transcriptions.
- Recording quality setting: Compact, Standard, or High.
- Notes database v4 adds transcript columns; the migration preserves queued and failed notes.
- Notes with no matching route stay pending with a visible error instead of going nowhere; saving a default or tag rule plus Retry delivers them.
- Text notes use the desktop bullet format (`- HH:mm:ss`, indented continuation lines) on every destination.
- Release builds refuse plain http:// sidecars: if your tailnet sidecar uses http://, put TLS in front (for example `tailscale serve`) and switch the URL to https:// before updating; queued notes stay safe and retry.
- Sidecar deliveries send a stable `client_id`, so a retried note is not appended twice.
- Sidecar requests no longer follow redirects (the token is never forwarded); a redirect shows as an error.
- QR import confirmation also lists removed connections, a changed default, changed keys (never values), and warns that unsaved edits are replaced.

## 1.4.0 (released 2026-11-27)

- QR phone login: Settings scans the code shown by the desktop app (Phone login) to fill the config; press Save to apply.

## 1.3.0 (released 2026-11-20)

- Lock-screen capture is a full-screen app-style screen that stays below the status bar.
- Lock-screen capture offers text, voice and ink, and closes itself after saving.
- Capture notification gets **Voice** and **Ink** buttons that open straight into that mode.
- Ink and Voice mode buttons are now labeled pills with accessibility labels.
- Ink pens: Ballpoint (even line) and Fountain (calligraphic, pressure + nib angle).
- Ink pens: color choice (theme ink, blue, red, green, purple, orange) and a nib-width slider.
- Ink page scrolls only with two fingers; the view no longer follows the pen.
- Ink ignores a resting palm: it neither scrolls the page nor adds marks to the stroke.
- Stylus barrel-button erase fixed (gesture read a stale button state).
- Keyboard padding no longer stacks on the navigation-bar padding on the capture screen.

## 1.2.0 (released 2026-11-16)

- Ink notes: stylus-only full-screen canvas with a growing page, pressure, Undo and Clear; saved as PNG.
- Ink erase with the stylus barrel button or eraser tip.
- Voice notes: m4a recording with a live waveform, timer, Stop and Cancel; playable in Notes.
- Optional transcription via any OpenAI-compatible endpoint; keeps both transcript and audio.
- Transcription API key stored encrypted, https-only, never echoed in errors.
- Room schema v2 -> v3 (`kind` column) with a forward migration.
- Attachments deliver by file copy; AFFiNE connections record an error for attachments.
- 40 JVM unit tests (was 32).

## 1.1.0 (released 2026-11-15)

- Structured Settings screen: connections, routing, try-it preview, YAML import/export.
- Settings validation, dirty tracking, discard confirmation and an unreadable-config guard.
- Desktop routing semantics and desktop-parity YAML writer.
- Desktop delivery formats: daily markdown/obsidian files and logseq journal blocks; adds obsidian and logseq types.
- Draft auto-save of the capture editor when leaving the app; never auto-delivered.
- Room schema v1 -> v2 (`draft` column) with a tested migration.
- Material 3 redesign; Notes screen (was Outbox) with a Draft chip; Settings in the top bar.
- 1x1 "Quick note" widget and a "Quick note" quick-settings tile.
- Fixed a startup crash from starting the foreground service while in the background.

## 1.0.1

- Use the saved time for delivery timestamps and journal dates, including retries.
- Show the retry button only when a delivery has failed.
