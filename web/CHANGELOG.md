# Offnote web changelog

## Unreleased

- Simplify the timeline sidebar and account settings, and fix nested forms that interfered with filters and note actions.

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
