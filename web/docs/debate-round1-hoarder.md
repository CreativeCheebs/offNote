The idea-hoarder does not have twenty notes. They have two thousand. Quotes, links, half-sentences, voice transcripts, reminders-to-self. Everything feels worth keeping, and almost nothing feels worth organizing in the moment. If capture takes more than five seconds, the thought is gone. If retrieval fails months later, trust in the whole system collapses.

The current web app is good at capture and listing. Center list plus composer, tag sidebar, keyword search, map counts. That serves the first hundred notes. It does not serve the next two thousand.

**1. Bulk triage is the missing workflow**

The hardest moment for a hoarder is facing 200 uncategorized notes. One-by-one editing drowns them.

What we need, ranked by value:

1. A dedicated uncategorized view: one inbox showing everything with no tags, newest or oldest first, with fast keyboard-driven triage. Tag, archive, or skip each item in seconds, then move to the next without losing place.
2. Multi-select bulk actions: select many notes, add or remove a tag, archive, or delete in one step. Without this, cleanup projects never happen.
3. Lightweight archive distinct from delete: archived notes leave the main list but stay searchable. Hoarders rarely want to delete; they want things out of the way but recoverable.
4. Suggested tags during triage, one tap to accept, easy to dismiss. Triage speed matters more than perfect taxonomy.

Success looks like: process 50 stale notes in ten minutes and feel relief, not fatigue.

**2. Tag-only organization breaks at scale**

Tags are wonderful until you have 300 of them. Then the sidebar becomes a second haystack. Multi-filter helps, but nobody remembers whether they used "book", "books", "reading", or "to-read" six months ago.

Complements we actually need, ranked:

1. Pins first: a tiny set of currently-active notes pinned to the top. Hoarders live in seasons; pins reflect this month, tags reflect everything.
2. Saved searches: let a useful filter combination be named and re-run with one click. Examples: untagged notes, links I never revisited, quotes from this year. This is more durable than remembering tag combinations.
3. Random resurfacing: a gentle "show me something old" that surfaces archived or forgotten notes. Reuse is the whole point of hoarding. Without resurfacing, the archive is a graveyard.
4. Collections or notebooks only if they stay optional: a small number of broad buckets for the few things with real boundaries, not a second tagging system.

Do not add folders, colors, nested hierarchies, or streaks. They add upkeep without retrieval payoff.

**3. Reminders: passive lists are not enough, but keep it minimal**

The web app is read-only and has no reminders yet. The honest question: does a read-only viewer need to nag you?

My position: yes, but minimal. A hoarder's "remind me of this quote before my talk" or "revisit this link on the weekend" dies in a passive list. Nobody scrolls 2,000 notes hoping to bump into the right one at the right time.

Minimal form that respects read-only design: reminders are annotations on existing notes, not new note types. A date plus an optional short nudge. On that day the note rises to a small "due" area. No snooze chains, no recurring schedules, no push-notification infrastructure in round one. Even a quiet in-app due strip changes behavior from "I hope I find it" to "it will find me."

If the team refuses reminders in web entirely, then at minimum support a saved search like "notes marked to-revisit" sorted by last-opened. But that is a workaround, not a solution.

**4. Auto-tag trust**

Automatic tags help only when they are visibly uncertain. A silent wrong tag pollutes search for years because nobody audits it.

Rule: auto-tags must look provisional, be one click to remove, and never rename or merge user tags on their own. Confidence matters less than reversibility. A hoarder will accept ten helpful suggestions and forgive two wrong ones if cleanup is instant. They will distrust the whole system if auto-tags silently rewrite their vocabulary.

Location is similar: useful as a memory cue, dangerous as an auto-organizer. "Where was I when I saved this" aids recall wonderfully. Auto-tagging every coffee shop into the tag list does not. Keep location as quiet context on the note, searchable but not shouting in the sidebar.

**5. Export and ownership of a 10-year hoard**

Nobody keeps capturing if they fear losing a decade of thinking. Export must be boring, complete, and portable: every note with text, tags, dates, and attachments or links, in a format another tool can read. One-click full backup beats pretty PDF export. State plainly what is included so the hoarder trusts it before they need it.

Ranked proposal summary: uncategorized inbox plus bulk triage first, pins and saved searches second, gentle resurfacing third, minimal due-dates fourth, provisional auto-tags and quiet location context fifth, trustworthy full export underneath everything.

Open disagreements for the other experts:

1. Should the web client gain minimal due-date reminders, or stay purely passive with saved searches doing that job?
2. Should we cap the tag system's role by adding pins plus saved searches, or keep tags as the single organization primitive and improve only filtering?
3. Should auto-tags be on by default with easy undo, or off by default until the user invites them?
4. Should location be stored and shown routinely as a memory cue, or omitted from web for simplicity and privacy?
5. Should resurfacing be automatic and proactive, or strictly user-invoked so the app never interrupts a collector's flow?
