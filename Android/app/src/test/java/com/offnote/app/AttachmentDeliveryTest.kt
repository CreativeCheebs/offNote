package com.offnote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Attachment notes (voice recordings, ink pages): the file is copied into
 * each destination folder as `offnote-<yyyy-MM-dd-HHmmss>.<ext>`, and
 * non-folder (AFFiNE) connections record an error instead of a copy.
 */
class AttachmentDeliveryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val createdAt = "2026-11-16T10:30:45Z"

    private fun expectedStamp(): String =
        java.time.Instant.parse(createdAt).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))

    @Test
    fun audioFileCopiedIntoMarkdownFolder() {
        val filesDir = temp.newFolder("files")
        val audio = File(filesDir, "audio/offnote-20261116-103045.m4a").apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val connection = Connection(name = "personal", type = "markdown", path = "notes")

        val failure = NoteDelivery.deliverAttachment(connection, filesDir, audio, createdAt)

        assertNull(failure)
        val copied = filesDir.resolve("notes").resolve("offnote-${expectedStamp()}.m4a")
        assertTrue(copied.isFile)
        assertEquals(4, copied.length())
    }

    @Test
    fun inkPngCopiedAndOverwritesSameSecond() {
        val filesDir = temp.newFolder("files")
        val png = File(filesDir, "ink/offnote-x.png").apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(9, 8, 7))
        }
        val connection = Connection(name = "wiki", type = "obsidian", path = "vault")

        assertNull(NoteDelivery.deliverAttachment(connection, filesDir, png, createdAt))
        // Same note delivered again (retry) must not fail with a collision.
        assertNull(NoteDelivery.deliverAttachment(connection, filesDir, png, createdAt))
        assertEquals(1, filesDir.resolve("vault").list()!!.size)
    }

    @Test
    fun affineConnectionsRejectAttachments() {
        val filesDir = temp.newFolder("files")
        val audio = File(filesDir, "audio/x.m4a").apply { parentFile.mkdirs(); writeText("x") }
        val connection = Connection(
            name = "affine", type = "affine",
            sidecarUrl = "https://host:8787", sidecarToken = "tok", sidecarConnector = "c",
        )

        val failure = NoteDelivery.deliverAttachment(connection, filesDir, audio, createdAt)
        assertNotNull(failure)
        assertTrue("folder connections" in (failure?.message ?: ""))
        // Nothing was copied: only the test's own input folder exists.
        assertTrue(filesDir.listFiles()!!.none { it.name.startsWith("offnote") })
    }

    @Test
    fun missingPathFallsBackToNotesFolder() {
        val filesDir = temp.newFolder("files")
        val audio = File(filesDir, "audio/y.m4a").apply { parentFile.mkdirs(); writeText("y") }
        val connection = Connection(name = "p", type = "logseq", path = null)

        assertNull(NoteDelivery.deliverAttachment(connection, filesDir, audio, createdAt))
        assertTrue(filesDir.resolve("notes").resolve("offnote-${expectedStamp()}.m4a").isFile)
    }
}
