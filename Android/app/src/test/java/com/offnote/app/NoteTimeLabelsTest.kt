package com.offnote.app

import org.junit.Assert.assertEquals
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Test

class NoteTimeLabelsTest {
    private val utc = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 2)
    private val en = Locale.US

    @Test
    fun shortDate_accompaniesOnlyRelativeHeadersInLocalTime() {
        val timestamp = "2026-12-01T23:30:00Z"
        assertEquals("1 Dec", NoteTimeLabels.shortDate(timestamp, today, utc, en))
        assertEquals("2 Dec", NoteTimeLabels.shortDate(timestamp, today, ZoneId.of("Europe/Berlin"), en))
        assertEquals("", NoteTimeLabels.shortDate("2026-11-21T09:30:00Z", today, utc, en))
        assertEquals("", NoteTimeLabels.shortDate("unknown", today, utc, en))
    }

    @Test
    fun dayLabel_todayYesterdayOlder() {
        assertEquals("Today", NoteTimeLabels.dayLabel("2026-12-02T09:30:00Z", today, utc, en))
        assertEquals("Yesterday", NoteTimeLabels.dayLabel("2026-12-01T23:59:59Z", today, utc, en))
        assertEquals("Fri 20 Nov", NoteTimeLabels.dayLabel("2026-11-20T10:00:00Z", today, utc, en))
    }

    @Test
    fun dayLabel_otherYearAppendsYear() {
        assertEquals("Wed 31 Dec 2025", NoteTimeLabels.dayLabel("2025-12-31T10:00:00Z", today, utc, en))
    }

    @Test
    fun dayLabel_usesLocalZone() {
        // 23:30 UTC on the 1st is already the 2nd in Berlin (UTC+1 in winter).
        assertEquals("Today", NoteTimeLabels.dayLabel("2026-12-01T23:30:00Z", today, ZoneId.of("Europe/Berlin"), en))
        assertEquals("Yesterday", NoteTimeLabels.dayLabel("2026-12-01T23:30:00Z", today, utc, en))
    }

    @Test
    fun dayLabel_acceptsOffsetAndRejectsGarbage() {
        assertEquals("Today", NoteTimeLabels.dayLabel("2026-12-02T09:30:00+00:00", today, utc, en))
        assertEquals("", NoteTimeLabels.dayLabel("not a date", today, utc, en))
        assertEquals("", NoteTimeLabels.dayLabel("", today, utc, en))
    }

    @Test
    fun timeLabel_24hAnd12h() {
        assertEquals("14:05", NoteTimeLabels.timeLabel("2026-12-02T14:05:09Z", utc, true, en))
        assertEquals("2:05 PM", NoteTimeLabels.timeLabel("2026-12-02T14:05:09Z", utc, false, en))
    }

    @Test
    fun timeLabel_unparseableKeepsRawString() {
        assertEquals("yesterday-ish", NoteTimeLabels.timeLabel("yesterday-ish", utc, true, en))
    }

    @Test
    fun statusWords() {
        assertEquals("Draft", NoteTimeLabels.statusWord(draft = true, failed = true, delivered = false))
        assertEquals("Not sent", NoteTimeLabels.statusWord(draft = false, failed = true, delivered = true))
        assertEquals("Sent", NoteTimeLabels.statusWord(draft = false, failed = false, delivered = true))
        assertEquals("Waiting", NoteTimeLabels.statusWord(draft = false, failed = false, delivered = false))
    }

    @Test
    fun statusDetails() {
        assertEquals("Draft, not sent", NoteTimeLabels.statusDetail(true, null, false, "work"))
        assertEquals("Not sent yet: timeout. Safe on this phone.", NoteTimeLabels.statusDetail(false, "timeout", false, "work"))
        assertEquals("Sent to work", NoteTimeLabels.statusDetail(false, null, true, "work"))
        assertEquals("Will send to work", NoteTimeLabels.statusDetail(false, null, false, "work"))
    }
}
