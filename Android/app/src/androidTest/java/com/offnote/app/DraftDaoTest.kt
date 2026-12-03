package com.offnote.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Draft semantics against an in-memory copy of the real schema:
 * drafts are visible in recent(), never in pending(), and blank text deletes.
 */
@RunWith(AndroidJUnit4::class)
class DraftDaoTest {
    private lateinit var db: NoteDatabase

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, NoteDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun draft_isExcludedFromDeliveryQueue() = runTest {
        val dao = db.noteDao()
        dao.insert(
            NoteEntity(createdAt = "2026-01-01T00:00:00Z", data = "real note", tags = "", targets = "markdown"),
        )
        val draftId = dao.insert(
            NoteEntity(createdAt = "2026-01-01T00:00:01Z", data = "draft text", tags = "", targets = "", draft = true),
        )

        assertEquals(1, dao.pending().size) // only the real note
        assertEquals(2, dao.recent(10).size) // drafts still visible in the list
        assertEquals(draftId, dao.latestDraft()?.id)
    }

    @Test
    fun updateDraftText_replacesExistingRow() = runTest {
        val dao = db.noteDao()
        val draftId = dao.insert(
            NoteEntity(createdAt = "2026-01-01T00:00:00Z", data = "old", tags = "", targets = "", draft = true),
        )
        dao.updateDraftText(draftId, "new text", "")
        assertEquals("new text", dao.latestDraft()?.data)
        assertEquals(draftId, dao.latestDraft()?.id) // updated in place, not duplicated
        assertEquals(1, dao.recent(10).size)
    }

    @Test
    fun deleteDraft_removesIt() = runTest {
        val dao = db.noteDao()
        val draftId = dao.insert(
            NoteEntity(createdAt = "2026-01-01T00:00:00Z", data = "draft", tags = "", targets = "", draft = true),
        )
        dao.deleteDraft(draftId)
        assertNull(dao.latestDraft())
        assertEquals(0, dao.recent(10).size)
    }
}
