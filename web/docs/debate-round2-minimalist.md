# Round 2 — Simplicity guardian dissent

The hoarder wants a triage workbench. The therapist warns it becomes a guilt machine. The UX expert wants chips, toggles, and Keep affordances. All three are right about the problem and wrong about how much UI it earns. One owner maintains this. Every widget is a promise to maintain it forever.

The single mechanism that covers 80%: **search + tag filters + semantic ranking, in the one box that already exists.** No new pages, no new primitives. A hoarder with 2,000 notes does not need more places to look — they need fewer dead ends in the one list they already open. Make keyword + tag + date + place compose visibly and rank by meaning when words fail, and pins, saved searches, and resurfacing mostly dissolve.

## What dies, and why

- **Bulk triage / multi-select / uncategorized inbox: killed.** Complexity cost: selection state, batch endpoints, undo, mobile behavior — a second app inside the list. ADHD-harm risk: facing "200 untagged" as a project is exactly the guilt queue the therapist vetoed. Maintenance: one owner cannot support a keyboard-driven triage mode. Triage happens in the capturing clients; web stays read-only, which is a feature — it protects users from fiddling loops.
- **Tag editing UI: killed.** Same reason. Read-only stays read-only. The moment web edits tags it owns taxonomy conflicts with Android/Qt routing vocabularies.
- **Due-date reminders: killed.** Therapist rule stands: a reminder that cannot pop on its own is false trust. An in-app "due strip" with no notifications trains users to stop trusting dates. No dates, no times, no overdue logic until system notifications exist.
- **Pins page / pinned section: killed as a primitive.** A pins page is a second inbox to curate and feel guilty about. Capped "pin for today" rots into overdue counters once pins pile up.
- **Saved searches page: killed.** Customization spiral: naming, storing, managing, and syncing searches is memos-style setup procrastination. The filter bar already expresses the combination; persisting it can wait until real usage proves which three searches matter.
- **Random resurfacing button: killed.** User-invoked randomness in a 2,000-note hoard surfaces noise, erodes trust in retrieval, and needs its own dismissal/loop-avoidance logic.
- **Auto-tag expansion: killed.** Current keyword auto-tag with visible provisional chips is the ceiling. Confidence scores, accept/reject queues, and silent vocabulary merges pollute search for years.
- **Density toggle, masonry/grid, copy variants, Keep affordances: killed.** Each is cheap alone and crushing together: a view-matrix multiplied across every future filter change. One chronological list, one Copy button. Compact-by-default through CSS, not a setting to maintain.
- **Archive as a separate workflow: killed as UI.** Archive already exists conceptually (leave the main list, stay searchable). It needs no page, no bulk action — just a tag convention when a client wants it.
- **Full export UI: deferred, not built this round.** Worthy, boring, and backend-shaped — one endpoint plus a settings button later, not five changes now.

## Concessions (2, smallest possible form)

1. **Active-filter chip bar** (concedes "saved searches" + "multi-filter confusion"): one line above the list rendering live constraints as removable chips plus Clear-all. No persistence, no naming. It kills the "empty list, did I lose my notes?" panic the UX expert named, for ~50 lines of template.
2. **Trustworthy empty states + quiet delivery line** (concedes "export trust" and "bulk confidence" partially): three named empty messages and plain-language sync status. Zero new state, all shame removed.

## The 5-item build list

1. Active-filter chip bar with Clear-all (existing filters only, nothing persisted).
2. Semantic ranking on by default with graceful keyword fallback + one-line explainer (fewer dead ends = less shame).
3. Empty states that name cause + next action; Clear always one click.
4. Card anatomy freeze: timestamp, text, tag pills, quiet status, one Copy button — hover on desktop, visible on mobile. No colors, no pins section.
5. Settings stays one boring page; add nothing except keeping embeddings setup and page size where they are.

## Forbidden

1. **No triage/tag-editing UI in web — read-only stays read-only.**
2. **No reminders, dates, or due strips until they pop on their own.**
3. **No pins page, no saved searches, no resurfacing widget this round.**

Build the box that finds, not the workbench that judges.
