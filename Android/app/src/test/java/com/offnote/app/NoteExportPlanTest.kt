package com.offnote.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteExportPlanTest {
    private val files = File("/data/files")
    private val cache = File("/data/cache")
    private val sha = "a".repeat(64)
    private val present = setOf(File(files, "audio/a.m4a"), File(files, "ink/b.png"), File(File(cache, "attachments"), sha))

    private fun select(vararg n: NoteExportPlan.NoteRef) =
        NoteExportPlan.select(n.toList(), files, cache) { it in present }

    @Test fun ownFilesIncludedAndMissingCounted() {
        val s = select(
            NoteExportPlan.NoteRef(1, "voice", "audio/a.m4a", null, null),
            NoteExportPlan.NoteRef(2, "ink", "ink/b.png", null, null),
            NoteExportPlan.NoteRef(3, "voice", "audio/gone.m4a", null, null),
            NoteExportPlan.NoteRef(4, "text", "hello", null, null),
        )
        assertEquals(listOf("audio/a.m4a", "ink/b.png"), s.entries.map { it.path })
        assertEquals("audio/mp4", s.entries[0].mime)
        assertEquals(1, s.missing)
    }

    @Test fun syncedCachedIncludedUncachedSkippedQuietly() {
        val s = select(
            NoteExportPlan.NoteRef(1, "voice", "", sha, "audio/mp4"),
            NoteExportPlan.NoteRef(2, "voice", "", "b".repeat(64), "audio/mp4"),
            NoteExportPlan.NoteRef(3, "voice", "", "../x", null),
        )
        assertEquals(listOf("attachments/$sha"), s.entries.map { it.path })
        assertEquals(0, s.missing)
    }

    @Test fun pathOutsideFilesDirIsMissing() {
        val s = select(NoteExportPlan.NoteRef(1, "voice", "../cache/x", null, null))
        assertEquals(0, s.entries.size)
        assertEquals(1, s.missing)
    }

    @Test fun summaryWording() {
        val e = { k: String -> NoteExportPlan.Entry("p$k", 1, k, "m", File("x")) }
        assertEquals("Exported 1 note.", NoteExportPlan.summary(1, emptyList(), 0))
        assertEquals("Exported 123 notes and 2 recordings.", NoteExportPlan.summary(123, listOf(e("voice"), e("voice")), 0))
        assertEquals(
            "Exported 5 notes, 1 recording and 1 drawing. 2 files were missing.",
            NoteExportPlan.summary(5, listOf(e("voice"), e("ink")), 2),
        )
    }
}
