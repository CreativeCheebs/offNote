# Offnote Web — UX Perspective (Round 1)

For a hoarder with thousands of notes, the job is: capture in under 5 seconds, find anything fast, never wonder why the list is empty. Everything else is decoration.

## Density wins, masonry loses

Google Keep's masonry grid looks delightful with 30 notes and becomes unusable with 3,000. Cards of uneven height destroy scanning; your eye cannot sweep a timeline that zig-zags. Memos is right: a single center-column chronological list is the correct default for a hoarder.

Keep masonry only as an optional view, never the default. List wins for triage, search results, and tag filtering. Masonry wins only for visual re-discovery — photos, places, color-coded browsing. So: list first, grid as a toggle on the map and archive pages, not the inbox.

Density should be medium, not cozy and not cramped. One note per row-block: first line for text (clamped to ~4 lines with expand), second line for metadata. Whitespace is for the composer and the empty states, not between 50 identical cards. Offer a compact toggle that hides previews and shrinks metadata to one line. Hoarders will live in compact.

Reject the worst of both: not Keep's endless colorful cards with hidden affordances, not memos' flat gray wall where everything looks equally important.

## Composer belongs at the top-center, always visible

The composer is the product. Put it pinned at the top of the center column, above the timeline — never in a modal, never at the bottom, never on a separate page. One inbox means one box.

Keep it small: a single auto-growing field, tag hints inline, save on Ctrl+Enter, and a visible "saved locally" state. Reject Keep's type-picker (list, drawing, image) — too many choices before writing. Reject memos' collapsible composer — capture should never require one extra click. Voice input button belongs here if we ever add it, nowhere else.

## Filters must compose visibly

Tags AND date AND keyword AND place. The sidebar holds tag checkboxes with counts, multi-select, and a clear button. Above the list, one single active-filter bar shows every live constraint as a removable chip: `tag:work × date:May × "invoice" × near:home`. Plus "Clear all."

This bar is non-negotiable. Without it the user stares at an empty list and thinks the app lost their notes. Search and semantic search share one field with a plain toggle, not two boxes. The date picker lives above the list, not buried in the sidebar — dates filter the timeline, they are not navigation.

Reject memos' pattern where filters hide in the URL or sidebar state. Reject Keep's label model where combining labels is obscure.

## Empty states must explain, not decorate

Three empty cases, three messages: no notes at all ("Capture your first thought above — it saves instantly"), no matches ("No notes match tag:work + May — remove one filter"), offline/sync-paused ("Saved on this device, will retry"). Each names the cause and the next action. Empty states are the cheapest trust-builder we have.

## Map page: bubbles first, real map second

A hoarder does not need a slippy map to find a note; they need "which places have the most notes." A bubble/count page — place names sized by count, click to filter — is faster, cheaper, and works offline. A real map is a lovely second tab for browsing, not the entry point. Reject a map-only page that forces panning and zooming to answer "where did I write about this?"

## Settings must be boring and findable

One gear icon, top-right, one page: storage location, database info, export, search options, about. No tabs, no clever grouping. Discoverability beats elegance here. Copy buttons belong on every card (copy text, copy with timestamp) because quick-logging notes are meant to leave the app.

## Card anatomy

Every card, same order: timestamp (relative + absolute on hover), text, then one metadata line: tags as clickable pills, place name if present, delivery status (saved / retrying — quiet, never alarming). Actions on hover on desktop, always visible on mobile: copy, open in new window, tag edit. Keep pins — one pinned section above the timeline, max a handful, visually distinct. Reject Keep's colors as primary organization — color is decoration, tags are structure. Reject memos' archive as a second-class citizen — archived notes must be searchable from the same box.

## Mobile: single column, filters become a sheet

On narrow screens the left sidebar disappears into a filter button that opens a bottom sheet with the same checkboxes and clear-all. Composer stays pinned at top. Timeline is full-width list, never masonry.

## Concrete layout

Top bar: search field (keyword/semantic toggle inside it), date control, settings gear. Left rail (desktop): Inbox, Map counts, Archive, Settings; below that tag checkboxes with counts and Clear. Center: pinned composer, active-filter chip bar, chronological list, pinned notes pinned above. Right: nothing — no third column. Map page: counts view default, real-map tab secondary. Settings: single scrolling page.

## Open disagreements for other experts

1. Should semantic search be a visible toggle or automatic fallback when keyword finds nothing? I favor an explicit toggle so results stay predictable — do we agree?
2. Should pinned notes live above the timeline or as a separate page? I favor above the timeline, capped small — will that scale for hoarders?
3. Should delivery/retry status appear on every card or only on failures? I favor quiet always-present status so "saved locally" is trusted — is that too noisy?
4. Should the map page default to count bubbles rather than a real map? I say yes for speed and offline — who disagrees?
5. Should compact density be a user toggle or automatic past a note threshold? I favor a manual toggle with a dense default — simpler or smarter?
