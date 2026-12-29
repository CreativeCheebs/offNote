# Offnote web changelog

## 1.7.0

- Added Paper, Sage and Night with a note preview and separate size, spacing, typeface and contrast settings for each theme.

## 1.6.0

- Refreshed sign-in, notes, places and settings with light and dark themes and phone navigation.
- Switch layouts from Notes, open tags directly in the text and jump to sections in Settings.
- Fixed repeated pins, attachment previews on pinned notes and filters getting lost across views.

## 1.5.0

- Desktop polish: the capture box is clearer and focused on arrival, with Ctrl/Cmd+Enter to save and Esc to leave; `/` jumps to search and Esc clears it.
- New Search / Notes / Settings navigation matching the phone app: in the header on desktop, as a bottom bar on narrow screens; the current page is marked.
- Cards: readable times (for example "Dec 5, 2:03 PM"), voice player and drawings in a tidy tray, note actions always faintly visible.
- Clearer focus rings, calmer spacing and empty state, a bit more room on wide screens. Tag filters no longer use an inline script.

## 1.4.2

- Settings: Export notes downloads one SQLite file with your notes and voice recordings (no passwords, sessions or saved keys).

## 1.4.1

- Settings: a Test button next to Voice to text checks the address, model and key with a one-second silent clip.

## 1.4.0

- Simplify the timeline sidebar and account settings, and fix nested forms that interfered with filters and note actions.
- Shared account settings: `GET`/`PUT /api/account/config` keeps connections, routing and voice-to-text in step across devices, with revisions so one device cannot silently overwrite another.
- Settings → Sign in a phone shows a small one-time QR (server address + 10-minute code), drawn locally with a vendored QR generator.
- Settings shows Destinations (read-only) and Voice to text (address, model, write-only API key) from the shared settings.
- Voice notes and drawings sync: `PUT`/`GET`/`HEAD /api/attachments/{sha256}` (up to 50 MB, hash-checked); the timeline plays audio and shows drawings, or says "Audio not uploaded yet".
- About lists the feature decisions waiting for the owner.
- Hardening: per-account attachment quota (`OFFNOTE_ATTACHMENT_QUOTA_MB`, default 5 GB), upload limits and timeouts, per-account rate limits, `X-Forwarded-For` trusted only from `OFFNOTE_TRUSTED_PROXIES`, and browser sessions no longer receive tokens or API keys from `/api/account/config`.

## 1.3.0

- Link the desktop from signed-in web Settings with a short-lived one-time code; manage linked devices and revoke this device from Qt.
- Harden pairing responses against caching and cross-site requests; signing out everywhere also invalidates pending codes.

Semantic versioning: new features bump MINOR, fixes PATCH, breaking
formats bump MAJOR. The running version is shown on the About page and at
`GET /api/version`.

## 1.2.0

- Sync hub: devices push notes (deduplicated by client UUID) and pull what is newer.
- One search box over words and meanings: keyword matches first, then semantic neighbours.
- Memos-like sidebar: brand with collapse, Timeline view options (columns, order), mini month calendar, tags, saved searches.
- Theme selection: system, light or dark.
- Pins shelf, archive that stays searchable, untagged inbox, surprise-me resurfacing, saved filters, one-click JSON export.
- About page with version, changelog pointer and owner decisions as roadmap.

## 1.1.1

- Interface polish pass: spacing and type rhythm, card anatomy, chip bar, sidebar grouping, empty states, map, mobile layout, focus states, reduced motion.
- Fixed every page title showing "# — Offnote web".
- Sign-in page gains a proper Create account button.

## 1.1.0

- Meaning search over an OpenAI-compatible embeddings endpoint, with keyword fallback.
- Login rate limiting, first-user-admin transaction, session purge, sign out everywhere.
- FTS syntax sanitizing, tag URL escaping, LIKE escaping, embeddings URL guard.
- Batched tag loading, semantic candidate cap, container healthcheck and log rotation.

## 1.0.0

- First release: sign in, notes list with tag filters, date and place filters, keyword search, map counts, settings, copy buttons, per-user databases, Docker image.
