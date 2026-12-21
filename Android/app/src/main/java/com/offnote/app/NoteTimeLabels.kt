package com.offnote.app

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Render-time labels for the Notes list, derived from the stored ISO
 * `createdAt` (UTC, "yyyy-MM-dd'T'HH:mm:ss'Z'"). Pure: no Android types, no
 * storage, so it is covered by JVM unit tests.
 */
object NoteTimeLabels {
    private val formatters = java.util.concurrent.ConcurrentHashMap<Pair<String, Locale>, DateTimeFormatter>()

    private fun formatter(pattern: String, locale: Locale): DateTimeFormatter =
        formatters.getOrPut(pattern to locale) { DateTimeFormatter.ofPattern(pattern, locale) }

    /** Parses stored timestamps; synced notes may carry an offset. null when unparseable. */
    fun parse(createdAt: String, zone: ZoneId): ZonedDateTime? {
        val s = createdAt.trim()
        val instant = runCatching { Instant.parse(s) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
            ?: return null
        return instant.atZone(zone)
    }

    /** "Today", "Yesterday", or "Mon 2 Jan" (plus the year when not the current one); "" if unparseable. */
    fun dayLabel(createdAt: String, today: LocalDate, zone: ZoneId, locale: Locale = Locale.getDefault()): String {
        val day = parse(createdAt, zone)?.toLocalDate() ?: return ""
        return when (day) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> {
                val pattern = if (day.year == today.year) "EEE d MMM" else "EEE d MMM yyyy"
                day.format(formatter(pattern, locale))
            }
        }
    }

    /** "14:05" or "2:05 PM" following the device's 12/24-hour setting; the raw string if unparseable. */
    fun timeLabel(createdAt: String, zone: ZoneId, is24Hour: Boolean, locale: Locale = Locale.getDefault()): String {
        val time = parse(createdAt, zone) ?: return createdAt
        return time.format(formatter(if (is24Hour) "HH:mm" else "h:mm a", locale))
    }

    fun shortDate(createdAt: String, today: LocalDate, zone: ZoneId, locale: Locale = Locale.getDefault()): String {
        val day = parse(createdAt, zone)?.toLocalDate() ?: return ""
        if (day != today && day != today.minusDays(1)) return ""
        return day.format(formatter("d MMM", locale))
    }

    /** Short status word, as in the spec: Draft / Sent / Not sent / Waiting. */
    fun statusWord(draft: Boolean, failed: Boolean, delivered: Boolean): String = when {
        draft -> "Draft"
        failed -> "Not sent"
        delivered -> "Sent"
        else -> "Waiting"
    }

    /** One plain sentence for the expanded card. Never includes note text. */
    fun statusDetail(draft: Boolean, error: String?, delivered: Boolean, targets: String): String = when {
        draft -> "Draft, not sent"
        error != null -> "Not sent yet: $error. Safe on this phone."
        delivered -> "Sent to $targets"
        else -> "Will send to $targets"
    }
}
