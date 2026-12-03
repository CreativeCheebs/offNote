package com.offnote.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Sync protocol against a fake hub. No network, no device database.
 */
class SyncRepositoryTest {
    private class FakeHttp(
        var pushReply: String = """{"inserted":1,"duplicates":0}""",
        var pullPages: List<String> = emptyList(),
        var failWith: Int? = null,
    ) : SyncRepository.SyncHttp {
        val posts = mutableListOf<Pair<String, String>>()
        val gets = mutableListOf<String>()

        override fun post(url: String, token: String, body: String): String {
            posts.add(url to body)
            assertTrue("bearer token", token.isNotBlank())
            failWith?.let { throw RuntimeException("sync failed (HTTP $it)") }
            return pushReply
        }

        override fun get(url: String, token: String): String {
            gets.add(url)
            assertTrue("bearer token", token.isNotBlank())
            return pullPages.getOrElse(gets.size - 1) { """{"notes":[]}""" }
        }
    }

    @Test
    fun push_sendsTextNotesAndMarksSynced() = runBlocking {
        val sent = mutableListOf<NoteEntity>()
        val marked = mutableListOf<Long>()
        val dao = object : NoteDao by NoDao() {
            override suspend fun unsynced(limit: Int): List<NoteEntity> = sent
            override suspend fun markSynced(ids: List<Long>) {
                marked.addAll(ids)
            }
        }
        sent.add(NoteEntity(id = 1, createdAt = "2026-01-01T00:00:00Z", data = "hello", tags = "work", targets = "m", uuid = "u1"))
        sent.add(NoteEntity(id = 2, createdAt = "2026-01-01T00:00:01Z", data = "world", tags = "", targets = "m", uuid = "u2"))
        val fake = FakeHttp(pushReply = """{"inserted":1,"duplicates":1}""")
        val repo = SyncRepository(fake)
        val (inserted, dups) = repo.push("https://hub", "tok", dao)
        assertEquals(1, inserted)
        assertEquals(1, dups)
        assertEquals(listOf(1L, 2L), marked)
        val body = JSONObject(fake.posts.single().second)
        val notes = body.getJSONArray("notes")
        assertEquals(2, notes.length())
        assertEquals("u1", notes.getJSONObject(0).getString("uuid"))
        assertEquals(listOf("work"), notes.getJSONObject(0).let { o ->
            (0 until o.getJSONArray("tags").length()).map { o.getJSONArray("tags").getString(it) }
        })
    }

    @Test
    fun push_partialServerReplyLeavesRowsUnsynced() = runBlocking {
        val dao = object : NoteDao by NoDao() {
            override suspend fun unsynced(limit: Int): List<NoteEntity> =
                listOf(NoteEntity(id = 1, createdAt = "t", data = "x", tags = "", targets = "m", uuid = "u1"))
            override suspend fun markSynced(ids: List<Long>) = fail("must not mark on partial reply")
        }
        val repo = SyncRepository(FakeHttp(pushReply = """{"inserted":0,"duplicates":0}"""))
        try {
            repo.push("https://hub", "tok", dao)
            fail("partial acknowledgement must fail")
        } catch (_: RuntimeException) { }
    }

    @Test
    fun pull_insertsProcessedAndAdvancesWatermark() = runBlocking {
        val inserted = mutableListOf<NoteEntity>()
        val dao = object : NoteDao by NoDao() {
            override suspend fun insertIgnore(note: NoteEntity): Long {
                inserted.add(note)
                return 1L
            }
        }
        val fake = FakeHttp(
            pullPages = listOf(
                """{"next_cursor":"7","notes":[{"uuid":"a","body":"one","created_at":"2026-01-01T00:00:00Z","location":"","tags":["x"],"updated_at":"2026-01-01T00:00:01Z"}]}""",
                """{"notes":[]}""",
            ),
        )
        val repo = SyncRepository(fake)
        val watermark = repo.pull("https://hub", "tok", "", dao)
        assertEquals("id:7", watermark)
        assertEquals(1, inserted.size)
        val row = inserted.single()
        assertEquals(true, row.processed)
        assertEquals("", row.targets)
        assertEquals(true, row.synced)
        assertEquals("a", row.uuid)
        assertEquals("sync", row.source)
    }

    @Test
    fun pull_legacyWatermarkRestartsAndRequiresCursor() = runBlocking {
        val dao = object : NoteDao by NoDao() {
            override suspend fun insertIgnore(note: NoteEntity): Long = 1L
        }
        val fake = FakeHttp(pullPages = listOf("""{"notes":[]}"""))
        try {
            SyncRepository(fake).pull("https://hub", "tok", "2026-01-01T00:00:00Z", dao)
            fail("a server without cursors must not advance sync")
        } catch (_: RuntimeException) { }
        assertTrue(fake.gets.single().contains("cursor=0"))
    }

    /** Delegates every NoteDao method to throw; tests override only what they use. */
    private open class NoDao : NoteDao {
        override suspend fun insert(note: NoteEntity): Long = throw UnsupportedOperationException()
        override suspend fun pending(): List<NoteEntity> = throw UnsupportedOperationException()
        override fun failedCount(): kotlinx.coroutines.flow.Flow<Int> = throw UnsupportedOperationException()
        override suspend fun latestDraft(): NoteEntity? = throw UnsupportedOperationException()
        override suspend fun updateDraftText(id: Long, data: String, tags: String) = throw UnsupportedOperationException()
        override suspend fun deleteDraft(id: Long) = throw UnsupportedOperationException()
        override suspend fun recent(limit: Int): List<NoteEntity> = throw UnsupportedOperationException()
        override suspend fun markProcessed(id: Long, processedAt: String) = throw UnsupportedOperationException()
        override suspend fun markError(id: Long, error: String) = throw UnsupportedOperationException()
        override suspend fun updateTargets(id: Long, targets: String) = throw UnsupportedOperationException()
        override suspend fun pendingTranscriptions(): List<NoteEntity> = throw UnsupportedOperationException()
        override suspend fun updateTranscription(id: Long, transcript: String?, state: String, error: String?) = throw UnsupportedOperationException()
        override suspend fun resetFailedTranscriptions(): Int = throw UnsupportedOperationException()
        override suspend fun unsynced(limit: Int): List<NoteEntity> = throw UnsupportedOperationException()
        override suspend fun markSynced(ids: List<Long>) = throw UnsupportedOperationException()
        override suspend fun insertIgnore(note: NoteEntity): Long = throw UnsupportedOperationException()
    }
}
