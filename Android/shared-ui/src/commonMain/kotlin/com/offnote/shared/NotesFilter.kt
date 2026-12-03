package com.offnote.shared

import com.offnote.shared.settings.SettingsLogic

/*
 * Pure, render-time helpers for the Notes screen: search, filter chips, tag
 * chips, day grouping and delivery state. Nothing here touches storage; it
 * only derives from [NoteListItem]. Kept public so the app's JVM unit tests
 * can reach it.
 */

/** Filter ids. A tag filter is `NotesFilter.tag("work")`. */
object NotesFilter {
    const val ALL = "all"
    const val UNSENT = "unsent"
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

/** Delivery state shown as a dot plus a word. */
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
 * Chips for the filter row: All, Not sent (n) when any failed, Voice and Ink
 * when present, then the most frequent tags, never more than
 * [NotesFilter.MAX_CHIPS] in total.
 */
fun filterOptions(items: List<NoteListItem>): List<FilterOption> {
    val options = mutableListOf(FilterOption(NotesFilter.ALL, "All"))
    val failedCount = items.count { it.failed }
    if (failedCount > 0) options += FilterOption(NotesFilter.UNSENT, "Not sent ($failedCount)")
    if (items.any { it.kind == "voice" }) options += FilterOption(NotesFilter.VOICE, "Voice")
    if (items.any { it.kind == "ink" }) options += FilterOption(NotesFilter.INK, "Ink")
    val room = minOf(NotesFilter.MAX_TAG_CHIPS, NotesFilter.MAX_CHIPS - options.size)
    if (room > 0) {
        val counts = LinkedHashMap<String, Int>()
        items.forEach { item -> noteTags(item).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        counts.entries
            .sortedByDescending { it.value } // stable: ties keep newest-first order
            .take(room)
            .forEach { options += FilterOption(NotesFilter.tag(it.key), "#${it.key}") }
    }
    return options
}

/**
 * Live in-memory search and single-select filter. The query is
 * case-insensitive over text and transcription; a blank query matches all.
 */
fun filterNotes(items: List<NoteListItem>, query: String, filter: String): List<NoteListItem> {
    val q = query.trim()
    return items.filter { item ->
        val matchesFilter = when (filter) {
            NotesFilter.UNSENT -> item.failed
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
