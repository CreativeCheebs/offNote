package com.offnote.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Folder paths may now arrive from the account: they must stay inside the app's storage. */
class DeliveryPathTest {
    private val base = java.nio.file.Files.createTempDirectory("offnote").toFile()

    private fun refused(path: String) = try {
        NoteDelivery.folderIn(base, path)
        false
    } catch (e: IllegalArgumentException) {
        true
    }

    @Test
    fun keepsNormalFoldersInside() {
        assertEquals(File(base, "notes"), NoteDelivery.folderIn(base, null))
        assertEquals(File(base, "notes"), NoteDelivery.folderIn(base, " "))
        assertEquals(File(base, "journal/daily"), NoteDelivery.folderIn(base, "journal/daily"))
        // A leading slash still lands inside the app's storage.
        assertTrue(NoteDelivery.folderIn(base, "/Notes").canonicalPath.startsWith(base.canonicalPath))
    }

    @Test
    fun refusesParentParts() {
        assertTrue(refused(".."))
        assertTrue(refused("../escape"))
        assertTrue(refused("notes/../../escape"))
        assertTrue(refused("notes\\..\\..\\escape"))
    }
}
