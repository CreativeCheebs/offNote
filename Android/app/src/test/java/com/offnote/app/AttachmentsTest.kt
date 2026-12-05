package com.offnote.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Attachment naming: SHA-256 of the bytes, server-accepted types only. */
class AttachmentsTest {
    private fun withDir(block: (File) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("offnote").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    @Test
    fun sha256OfKnownBytes() = withDir { dir ->
        val f = File(dir, "a.m4a").apply { writeText("abc") }
        // Expected values from `printf ... | sha256sum`.
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Attachments.sha256Hex(f))
        f.writeText("hello voice")
        assertEquals("7c1fb7f5d979509eb9505b6837438c2dea95086b49289daddbbf68839f60a51b", Attachments.sha256Hex(f))
    }

    @Test
    fun sha256OfLargeFileStreams() = withDir { dir ->
        // Larger than one read block, so the streaming loop is exercised.
        val f = File(dir, "big.m4a").apply { writeBytes(ByteArray(200_000) { 'a'.code.toByte() }) }
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(expected, Attachments.sha256Hex(f))
    }

    @Test
    fun describeChecksTypeKindAndSize() = withDir { dir ->
        val voice = File(dir, "v.m4a").apply { writeText("abc") }
        val info = Attachments.describe(voice, "voice")!!
        assertEquals("audio/mp4", info.mime)
        assertEquals(3L, info.size)
        assertNull(Attachments.describe(voice, "ink"))
        assertNull(Attachments.describe(File(dir, "x.3gp").apply { writeText("abc") }, "voice"))
        assertNull(Attachments.describe(File(dir, "e.m4a").apply { writeText("") }, "voice"))
        assertNull(Attachments.describe(File(dir, "missing.png"), "ink"))
        assertEquals("image/png", Attachments.describe(File(dir, "d.png").apply { writeText("abc") }, "ink")!!.mime)
    }

    @Test
    fun shaFormat() {
        assertEquals(true, Attachments.isSha256("a".repeat(64)))
        assertEquals(false, Attachments.isSha256("A".repeat(64)))
        assertEquals(false, Attachments.isSha256("a".repeat(63)))
        assertEquals(false, Attachments.isSha256("../" + "a".repeat(61)))
    }
}
