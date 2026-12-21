package com.offnote.app

import com.offnote.shared.FilterOption
import com.offnote.shared.NoteListItem
import com.offnote.shared.NoteState
import com.offnote.shared.NotesFilter
import com.offnote.shared.cardTimeLabel
import com.offnote.shared.filterNotes
import com.offnote.shared.filterOptions
import com.offnote.shared.groupByDay
import com.offnote.shared.noteState
import com.offnote.shared.noteTags
import com.offnote.shared.voiceDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesFilterTest {
    private fun note(
        id: Long,
        text: String,
        kind: String = "text",
        failed: Boolean = false,
        draft: Boolean = false,
        delivered: Boolean = false,
        transcription: String = "",
        dayLabel: String = "",
    ) = NoteListItem(
        id = id, createdAt = "", text = text, status = "", failed = failed, draft = draft, kind = kind,
        transcription = transcription, delivered = delivered, dayLabel = dayLabel,
    )

    private val sample = listOf(
        note(1, "Call the dentist #todo"),
        note(2, "Buy Milk #todo #home", failed = true),
        note(3, "Voice note", kind = "voice", transcription = "Words written down about Budget"),
        note(4, "Ink note", kind = "ink"),
        note(5, "plain thought"),
    )

    // ------------------------------------------------------------- search

    @Test
    fun blankQueryAndAll_returnsEverything() {
        assertEquals(sample, filterNotes(sample, "", NotesFilter.ALL))
        assertEquals(sample, filterNotes(sample, "   ", NotesFilter.ALL))
    }

    @Test
    fun query_isCaseInsensitiveOverText() {
        assertEquals(listOf(2L), filterNotes(sample, "milk", NotesFilter.ALL).map { it.id })
        assertEquals(listOf(2L), filterNotes(sample, "BUY", NotesFilter.ALL).map { it.id })
    }

    @Test
    fun query_matchesTranscription() {
        assertEquals(listOf(3L), filterNotes(sample, "budget", NotesFilter.ALL).map { it.id })
    }

    @Test
    fun query_noMatch_isEmpty() {
        assertTrue(filterNotes(sample, "zzz", NotesFilter.ALL).isEmpty())
    }

    // ------------------------------------------------------------ filters

    @Test
    fun noNotSentFilter_deliveryStateIsNotAFilter() {
        // Failed notes are ordinary notes in the list; the Delivery log shows their state.
        assertTrue(filterOptions(sample).none { it.label.startsWith("Not sent") })
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), filterNotes(sample, "", NotesFilter.ALL).map { it.id })
    }

    @Test
    fun kindFilters() {
        assertEquals(listOf(3L), filterNotes(sample, "", NotesFilter.VOICE).map { it.id })
        assertEquals(listOf(4L), filterNotes(sample, "", NotesFilter.INK).map { it.id })
    }

    @Test
    fun tagFilter_matchesExtractedTagsOnly() {
        assertEquals(listOf(1L, 2L), filterNotes(sample, "", NotesFilter.tag("todo")).map { it.id })
        assertEquals(listOf(2L), filterNotes(sample, "", NotesFilter.tag("home")).map { it.id })
        assertTrue(filterNotes(sample, "", NotesFilter.tag("nope")).isEmpty())
    }

    @Test
    fun filterAndQuery_combine() {
        assertEquals(listOf(1L), filterNotes(sample, "dentist", NotesFilter.tag("todo")).map { it.id })
        assertTrue(filterNotes(sample, "dentist", NotesFilter.VOICE).isEmpty())
    }

    // -------------------------------------------------------- tag chips

    @Test
    fun noteTags_textOnly_usesRoutingParser() {
        assertEquals(listOf("todo", "home"), noteTags(sample[1]))
        assertTrue(noteTags(sample[2]).isEmpty())
        assertTrue(noteTags(note(9, "not#atag")).isEmpty())
    }

    @Test
    fun filterOptions_allPlusPresentKindsAndFrequentTags() {
        val ids = filterOptions(sample).map { it.id }
        assertEquals(
            listOf(
                NotesFilter.ALL, NotesFilter.VOICE, NotesFilter.INK,
                NotesFilter.tag("todo"), NotesFilter.tag("home"),
            ),
            ids,
        )
        assertEquals(FilterOption(NotesFilter.INK, "Drawings"), filterOptions(sample)[2])
    }

    @Test
    fun filterOptions_hidesAbsentChips() {
        assertEquals(listOf(NotesFilter.ALL), filterOptions(listOf(note(1, "hello"))).map { it.id })
    }

    @Test
    fun filterOptions_neverMoreThanSix() {
        val many = listOf(
            note(1, "a #t1 #t2 #t3 #t4 #t5", failed = true),
            note(2, "v", kind = "voice"),
            note(3, "i", kind = "ink"),
        )
        val options = filterOptions(many)
        assertEquals(6, options.size)
        assertEquals(3, options.count { it.id.startsWith("tag:") }) // capped at MAX_TAG_CHIPS
    }

    @Test
    fun filterOptions_mostFrequentTagsFirst() {
        val items = listOf(note(1, "#a"), note(2, "#b"), note(3, "#b"))
        assertEquals(listOf("#b", "#a"), filterOptions(items).drop(1).map { it.label })
    }

    @Test
    fun tappingLessCommonTagKeepsItVisibleWithoutAddingMoreChips() {
        val items = sample + note(6, "#todo #home #work #travel")
        val tag = NotesFilter.tag("travel")
        assertTrue(filterOptions(items).none { it.id == tag })
        val selected = filterOptions(items, tag)
        assertEquals(6, selected.size)
        assertTrue(selected.any { it.id == tag })
        assertEquals(listOf(6L), filterNotes(items, "", tag).map { it.id })
        assertEquals(filterOptions(sample), filterOptions(sample, tag))
    }

    @Test
    fun durationUsesMinutesAndPaddedSeconds() {
        assertEquals("0:09", voiceDuration(9500))
        assertEquals("1:00", voiceDuration(60000))
        assertEquals("61:03", voiceDuration(3663000))
    }

    // --------------------------------------------------------- card time

    @Test
    fun cardTimeLabel_clockForToday_dayOtherwise() {
        fun item(day: String, time: String) = NoteListItem(
            id = 1, createdAt = "", text = "", status = "", failed = false, dayLabel = day, timeLabel = time,
        )
        assertEquals("14:05", cardTimeLabel(item("Today", "14:05")))
        assertEquals("Yesterday", cardTimeLabel(item("Yesterday", "09:00")))
        assertEquals("Mon 2 Jan", cardTimeLabel(item("Mon 2 Jan", "09:00")))
        assertEquals("09:00", cardTimeLabel(item("", "09:00")))
        assertEquals("", cardTimeLabel(item("", "")))
    }

    // -------------------------------------------------------------- state

    @Test
    fun noteState_precedence() {
        assertEquals(NoteState.Draft, noteState(note(1, "x", draft = true, failed = true)))
        assertEquals(NoteState.NotSent, noteState(note(1, "x", failed = true, delivered = true)))
        assertEquals(NoteState.Sent, noteState(note(1, "x", delivered = true)))
        assertEquals(NoteState.Waiting, noteState(note(1, "x")))
    }

    // ------------------------------------------------------- day grouping

    @Test
    fun groupByDay_groupsConsecutiveLabels() {
        val items = listOf(
            note(1, "a", dayLabel = "Today"),
            note(2, "b", dayLabel = "Today"),
            note(3, "c", dayLabel = "Yesterday"),
            note(4, "d", dayLabel = ""),
        )
        val groups = groupByDay(items)
        assertEquals(listOf("Today", "Yesterday", ""), groups.map { it.label })
        assertEquals(listOf(2, 1, 1), groups.map { it.items.size })
    }

    @Test
    fun groupByDay_empty() {
        assertTrue(groupByDay(emptyList()).isEmpty())
    }

    @Test
    fun groupByDay_sortsNewestFirstSoHeadersNeverRepeat() {
        val items = listOf(
            note(1, "a", dayLabel = "Today").copy(createdAt = "2026-12-02T08:00:00Z"),
            note(2, "b", dayLabel = "Yesterday").copy(createdAt = "2026-12-01T08:00:00Z"),
            note(3, "c", dayLabel = "Today").copy(createdAt = "2026-12-02T09:00:00Z"),
        )
        val groups = groupByDay(items)
        assertEquals(listOf("Today", "Yesterday"), groups.map { it.label })
        assertEquals(listOf(3L, 1L), groups[0].items.map { it.id })
    }
}
