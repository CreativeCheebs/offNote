# Changelog - Offnote desktop (Qt)

Tags use the `qt-v` prefix. Older entries are in the repository root `CHANGELOG.md`.

## 0.4.0

- Added Paper, Sage and Night with a live preview, adjustable note text and a quieter save confirmation.

## 0.3.1

- Fixed: signing in to the same account at a new address (such as HTTPS) no longer says the notes belong to another account.

## 0.3.0 - One account everywhere

- Share connections, routing and voice-to-text settings through your Offnote account; a save that loses to another device's newer change adopts it and says so.
- Sign in with your username and password only ("Create an account" opens the web page); the one-time code field is gone.
- The Phone page shows a small sign-in QR (server address and a 10-minute one-time code) instead of a QR holding all settings.
- File notes from your other devices into this PC's Markdown, Obsidian and Logseq folders when routing sends them there (notes made after this PC was linked; never to AFFiNE).
- Notes from other devices are written only into folders you approved by saving Settings on this PC; signing out removes downloaded recordings.
- Plainer names: Destinations, Delivery log, Sign in a phone; AFFiNE bridge address, access key and workspace name.
- Show voice notes with their transcript and whether the audio is on the server; optional "Download audio recordings" copies recordings next to filed notes.

## 0.2.0 - Windows desktop

- Open Settings on startup and when launching Offnote again.
- Highlight hashtags, make save confirmation more prominent, and show retry only for failed deliveries.
- Use the saved time for destination timestamps and journal dates, including retries.
