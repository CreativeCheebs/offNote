package com.offnote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Desktop-parity destination formats (`delivery.cpp`, `spec/vectors`):
 * - markdown/obsidian: `<path>/yyyy-MM-dd.md`, new files start with
 *   `# <English "dddd, MMMM d yyyy">` and a blank line, notes append
 *   `- HH:mm:ss text`;
 * - logseq: `<path>/journals/yyyy_MM_dd.md`, appends `- HH:mm:ss <text>`;
 * - continuation lines are indented two spaces on every destination.
 *
 * Uses the note's original saved time. No device or emulator involved.
 */
class DestinationFormatTest {
    @get:Rule
    val temp = TemporaryFolder()

    // Local timezone of the machine running the tests, so expectations track
    // the formatter's zone rather than a hardcoded date.
    private val saved: java.time.ZonedDateTime =
        java.time.Instant.parse("2026-11-13T09:12:32Z").atZone(java.time.ZoneId.systemDefault())
    private val createdAt = "2026-11-13T09:12:32Z"

    @Test
    fun markdown_newFileStartsWithHeaderThenSections() {
        val root = temp.newFolder("notes")
        NoteDelivery.appendFileBased(root, logseq = false, data = "first note", createdAt = createdAt)

        val file = root.resolve(saved.toLocalDate().toString() + ".md")
        assertTrue(file.exists())
        val header = saved.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d yyyy", java.util.Locale.ENGLISH))
        assertEquals(
            "# $header\n\n- ${time()} first note\n",
            file.readText(),
        )

        // A second note appends in the same file, keeping the original header.
        NoteDelivery.appendFileBased(root, logseq = false, data = "second note", createdAt = createdAt)
        assertTrue(file.readText().contains("second note"))
        assertEquals(1, root.listFiles()!!.size)
    }

    @Test
    fun obsidian_usesSameFormatAsMarkdown() {
        val root = temp.newFolder("vault")
        NoteDelivery.appendFileBased(root, logseq = false, data = "hello", createdAt = createdAt)
        assertTrue(root.resolve(saved.toLocalDate().toString() + ".md").readText().contains("- ${time()} hello\n"))
    }

    @Test
    fun logseq_journalsBlockFormat() {
        val root = temp.newFolder("graph")
        NoteDelivery.appendFileBased(root, logseq = true, data = "line1\nline2", createdAt = createdAt)

        val file = root.resolve("journals").resolve(saved.toLocalDate().toString().replace('-', '_') + ".md")
        assertTrue(file.exists())
        // Continuation lines are indented two spaces, staying in one block.
        assertEquals("- ${time()} line1\n  line2\n", file.readText())
    }

    @Test
    fun eachNoteGoesToTheFileNamedByItsOwnSavedDate() {
        val root = temp.newFolder("notes")
        NoteDelivery.appendFileBased(root, logseq = false, data = "old note", createdAt = createdAt)
        // A note saved on a different day (this may or may not be the next
        // local day depending on the machine's timezone) must land in the
        // file named after ITS original saved date - never in "today's" file.
        val second = java.time.Instant.parse("2026-11-14T23:00:00Z").atZone(java.time.ZoneId.systemDefault())
        NoteDelivery.appendFileBased(root, logseq = false, data = "retried", createdAt = "2026-11-14T23:00:00Z")

        assertEquals(2, root.listFiles()!!.size)
        assertTrue(root.resolve(saved.toLocalDate().toString() + ".md").readText().contains("old note"))
        assertTrue(root.resolve(second.toLocalDate().toString() + ".md").readText().contains("retried"))
    }

    private fun time(): String =
        saved.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
}
