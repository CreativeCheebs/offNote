# Round 2 synthesis: converge the three experts

## (A) Settled — at least two experts agree; build rules

1. Center-column chronological list stays the default; no masonry default. All three accept list-first; grid only ever as an opt-in view.
2. Composer pinned top-center, always visible, one box ("Take a note…"). Never a modal, plus-button, or separate page. Enter/Ctrl+Enter saves.
3. No decisions at capture: no required tag, date, color, or type-picker before typing. Tags in the sidebar are filters only.
4. No shame mechanics, ever: no streaks, badges, done-counts, contribution graphs, or red overdue counters. Pending sync says "Waiting to send — safe here"; caught-up says nothing.
5. No folders, colors-as-structure, or nested hierarchies. Tags stay the single organization primitive; color at most one highlight, later.
6. Active filters must be visible as removable chips plus one Clear-all. Current filterbar + sidebar Clear stay and grow, never shrink.
7. Empty states explain cause and next action (no notes vs no matches vs offline). Keep the current three-way pattern; sharpen wording.
8. Map page defaults to count bubbles ("which places have the most notes"), links each place to a filtered list. Real slippy map is a later second tab, not the entry point.
9. Pins exist and stay tiny: one pinned section above the timeline, capped to a handful, visually distinct. This is the agreed resurfacing primitive.
10. Archive is distinct from delete, leaves the main list, but stays searchable from the same box. Hoarder and UX agree; read-only bodies are unaffected.
11. Location stays quiet context on the note (memory cue, searchable via Near), never auto-promoted into the tag sidebar.
12. Auto-tags must look provisional and be instantly reversible; they never rename or merge user tags. Current `chip auto` styling is the right direction.

## (B) Contested — one-line sides plus tiebreaker verdict

1. Semantic search default-on (therapist: fewer dead ends, less shame) vs explicit Words/Meaning toggle (UX: predictability). **Verdict: keep the explicit toggle with keyword fallback + plain notice.** Trust beats magic when no endpoint is configured; the fallback line already answers the shame concern.
2. Minimal due-date reminders as annotations with a due strip (hoarder) vs no date-reminders, pin-for-today only (therapist). **Verdict: no date-based reminders this round.** A reminder that cannot pop on its own creates false trust; pins plus saved "to-revisit" searches cover the need until real notification infra exists.
3. Automatic proactive resurfacing (hoarder) vs strictly user-invoked, never interrupting (therapist) vs silent on the question (UX). **Verdict: user-invoked "surprise me" random-note plus pins.** One click, no nagging, no scheduling; satisfies reuse without guilt queues.
4. Pins plus saved searches as second primitives (hoarder, UX) vs tags-only purity (nobody defends it). **Verdict: add saved searches; defer collections/notebooks.** Saved searches are cheap, durable, and fix the 300-tag problem; buckets wait until tags provably fail.
5. Auto-tags on-by-default with easy undo (hoarder) vs off until invited (open question) vs current default-on. **Verdict: keep default-on, provisional-styled.** Reversibility matters more than the default; add one-click dismiss on the chip when triage lands.
6. Post-sync body editing: read-only protects against fiddling loops (therapist leans yes) vs triage needs tag/archive actions (hoarder). **Verdict: bodies stay read-only this round; tag/archive/pin are metadata ops, not edits.** Preserves sync trust and the README contract while unlocking triage.
7. Delivery status on every card (UX) vs quiet except failures (therapist). **Verdict: quiet except pending/failure.** "Saved locally" trust comes from the composer state and empty states, not per-card noise.
8. Compact density toggle now (UX) vs unaddressed. **Verdict: defer; ship medium density, add the toggle only if the list feels loose in testing.** One knob fewer at capture.

## (C) Non-goals this round, with reasons

- Real slippy map: bubbles answer the question faster and offline.
- Masonry default, colors, folders, hierarchies: decision fatigue with zero retrieval payoff.
- Streaks, badges, graphs: convert bad weeks into evidence of failure.
- Date/time reminders, snooze chains, push infra: false trust without pop-on-its-own delivery.
- Body editing, custom fields, query builders, calendar heatmaps: setup spirals and sync-trust risk.
- Transcription/voice capture: needs a provider decision first (see D).

## (D) Owner-only questions (go on the About page)

1. Should reminders ever cross devices (web + Android + Qt), or stay per-device? (Needs provider + delivery decision.)
2. Which transcription and embedding providers are acceptable, and who pays/runs them? (Affects Meaning search defaults and voice input.)
3. Data retention: keep everything forever, or offer auto-archive/delete ages for a 10-year hoard?
4. Export format promise: what exactly is included (tags, dates, places, attachments), and is one-click full backup the contract?
5. Note on read-only: README says read-only, but the app has a working composer — is web capture official, and do tag/pin/archive actions violate the contract?

## (E) Sequenced build list (one line each, files touched)

1. Sharpen empty states to name cause + next action — `notes_partial.html`, `index.html`.
2. Add active-filter chip bar above the list mirroring sidebar/date/search/near — `index.html`, `handler.go` (filterFrom), `static/style.css`.
3. Add pins: pin/unpin metadata op, capped pinned section above timeline — `notes_partial.html`, `index.html`, `handler.go`, notes store.
4. Add lightweight archive distinct from delete, searchable from the same box — `notes_partial.html`, `index.html`, `tag.html`, `handler.go`, notes store.
5. Add uncategorized inbox view (no tags, oldest/newest first) reusing the list — `handler.go`, `index.html` or new template, `base.html` nav.
6. Add multi-select bulk triage (tag, archive, pin) on list and inbox — `notes_partial.html`, `static/app.js`, `handler.go`.
7. Add saved searches (name + rerun + delete for a filter combo) — `handler.go`, `index.html`, `base.html`, notes store.
8. Add user-invoked random-note resurfacing ("surprise me") — `handler.go`, `index.html`.
9. Make auto-tag chips one-click dismissible without touching user tags — `notes_partial.html`, `static/app.js`, `handler.go`.
10. Add About page hosting the section-D owner questions + export-includes statement — new template, `handler.go`, `base.html` nav; export itself is a later round.
