package com.offnote.shared

import com.offnote.shared.settings.SettingsLogic

/*
 * Pure, render-time helpers for the Notes screen and the Delivery log:
 * search, filter chips, tag chips, card time, day grouping and delivery state. Nothing here touches storage; it
 * only derives from [NoteListItem]. Kept public so the app's JVM unit tests
 * can reach it.
 */

/** Filter ids. A tag filter is `NotesFilter.tag("work")`. */
object NotesFilter {
    const val ALL = "all"
    const val VOICE = "voice"
    const val INK = "ink"
    private const val TAG_PREFIX = "tag:"

    fun tag(tag: String): String = TAG_PREFIX + tag
    fun tagOf(filter: String): String? = if (filter.startsWith(TAG_PREFIX)) filter.removePrefix(TAG_PREFIX) else null

    /** The chip row never shows more than this many chips. */
    const val MAX_CHIPS = 6
    const val MAX_TAG_CHIPS = 3
}

data class FilterOption(val id: String, val label: String)

/** Delivery state, shown as a dot plus a word in the Delivery log. */
enum class NoteState { Draft, Waiting, Sent, NotSent }

fun noteState(item: NoteListItem): NoteState = when {
    item.draft -> NoteState.Draft
    item.failed -> NoteState.NotSent
    item.delivered -> NoteState.Sent
    else -> NoteState.Waiting
}

/** Tags found in a text note; the same parser routing uses, so chips cannot drift. */
fun noteTags(item: NoteListItem): List<String> =
    if (item.kind == "text") SettingsLogic.extractTags(item.text) else emptyList()

/**
 * Chips for the filter row: All, Voice and Drawings when present, then the
 * most frequent tags, never more than [NotesFilter.MAX_CHIPS] in total.
 * Delivery state is not a filter here; it lives in the Delivery log.
 */
fun filterOptions(items: List<NoteListItem>, selected: String = NotesFilter.ALL): List<FilterOption> {
    val options = mutableListOf(FilterOption(NotesFilter.ALL, "All"))
    if (items.any { it.kind == "voice" }) options += FilterOption(NotesFilter.VOICE, "Voice")
    if (items.any { it.kind == "ink" }) options += FilterOption(NotesFilter.INK, "Drawings")
    val room = minOf(NotesFilter.MAX_TAG_CHIPS, NotesFilter.MAX_CHIPS - options.size)
    if (room > 0) {
        val counts = LinkedHashMap<String, Int>()
        items.forEach { item -> noteTags(item).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        // A tag tapped inline can be less frequent than the three normally shown.
        val active = NotesFilter.tagOf(selected)
        counts.entries
            .sortedByDescending { if (it.key == active) Int.MAX_VALUE else it.value }
            .take(room)
            .forEach { options += FilterOption(NotesFilter.tag(it.key), "#${it.key}") }
    }
    return options
}

fun voiceDuration(millis: Long): String {
    val seconds = (millis / 1000).coerceAtLeast(0)
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/**
 * Live in-memory search and single-select filter. The query is
 * case-insensitive over text and transcription; a blank query matches all.
 */
fun filterNotes(items: List<NoteListItem>, query: String, filter: String): List<NoteListItem> {
    val q = query.trim()
    return items.filter { item ->
        val matchesFilter = when (filter) {
            NotesFilter.VOICE -> item.kind == "voice"
            NotesFilter.INK -> item.kind == "ink"
            NotesFilter.ALL -> true
            else -> NotesFilter.tagOf(filter)?.let { tag -> noteTags(item).any { it == tag } } ?: true
        }
        matchesFilter && (q.isEmpty() ||
            item.text.contains(q, ignoreCase = true) ||
            item.transcription.contains(q, ignoreCase = true))
    }
}

/**
 * The small muted time on a note card: the clock time for today's notes,
 * otherwise the day ("Yesterday", "Mon 2 Jan"). Falls back to whichever
 * label exists.
 */
fun cardTimeLabel(item: NoteListItem): String = when {
    item.dayLabel.isEmpty() -> item.timeLabel
    item.dayLabel == "Today" && item.timeLabel.isNotEmpty() -> item.timeLabel
    else -> item.dayLabel
}

/** Consecutive notes sharing a day label; an empty label means no header. */
data class DayGroup(val label: String, val items: List<NoteListItem>)

fun groupByDay(items: List<NoteListItem>): List<DayGroup> {
    val groups = mutableListOf<DayGroup>()
    // Newest first (stable, so ties keep their order); keeps each day's header unique.
    for (item in items.sortedByDescending { it.createdAt }) {
        val last = groups.lastOrNull()
        if (last != null && last.label == item.dayLabel) {
            groups[groups.lastIndex] = last.copy(items = last.items + item)
        } else {
            groups += DayGroup(item.dayLabel, listOf(item))
        }
    }
    return groups
}
