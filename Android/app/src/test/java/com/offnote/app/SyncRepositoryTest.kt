package com.offnote.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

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

    // ------------------------------------------------ voice and drawings

    private val abcSha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test
    fun pushJson_voiceCarriesTranscriptAndAttachment() {
        val voice = NoteEntity(
            id = 1, createdAt = "t", data = "audio/a.m4a", tags = "", targets = "", kind = "voice", uuid = "v",
            transcript = " hello there ", transcribeState = "done",
            attachmentSha256 = abcSha, attachmentMime = "audio/mp4", attachmentSize = 3,
        )
        val o = SyncRepository.pushJson(voice)!!
        assertEquals("voice", o.getString("kind"))
        assertEquals("hello there", o.getString("body"))
        val a = o.getJSONObject("attachment")
        assertEquals(abcSha, a.getString("sha256"))
        assertEquals("audio/mp4", a.getString("mime"))
        assertEquals(3L, a.getLong("size"))
    }

    @Test
    fun pushJson_inkHasEmptyBodyAndPng() {
        val ink = NoteEntity(
            id = 2, createdAt = "t", data = "ink/a.png", tags = "x", targets = "", kind = "ink", uuid = "i",
            attachmentSha256 = abcSha, attachmentMime = "image/png", attachmentSize = 3,
        )
        val o = SyncRepository.pushJson(ink)!!
        assertEquals("ink", o.getString("kind"))
        assertEquals("", o.getString("body"))
        assertEquals("image/png", o.getJSONObject("attachment").getString("mime"))
    }

    @Test
    fun pushJson_textHasNoKindOrAttachment() {
        val o = SyncRepository.pushJson(NoteEntity(createdAt = "t", data = "words", tags = "", targets = "", uuid = "t"))!!
        assertEquals("words", o.getString("body"))
        assertEquals(false, o.has("kind"))
        assertEquals(false, o.has("attachment"))
    }

    @Test
    fun pushJson_unusableFileFallsBackOrStaysLocal() {
        // No file info: a voice note with words goes up as text...
        val words = NoteEntity(createdAt = "t", data = "a.m4a", tags = "", targets = "", kind = "voice", uuid = "v", transcript = "hi")
        val o = SyncRepository.pushJson(words)!!
        assertEquals(false, o.has("kind"))
        assertEquals("hi", o.getString("body"))
        // ...one without words, or a drawing, stays local.
        assertEquals(null, SyncRepository.pushJson(words.copy(transcript = null)))
        assertEquals(null, SyncRepository.pushJson(words.copy(kind = "ink", transcript = null)))
        // A type the server refuses is never offered.
        val opus = words.copy(transcript = null, attachmentSha256 = abcSha, attachmentMime = "audio/opus", attachmentSize = 3)
        assertEquals(null, SyncRepository.pushJson(opus))
        val tooBig = words.copy(transcript = null, attachmentSha256 = abcSha, attachmentMime = "audio/mp4", attachmentSize = Attachments.MAX_SIZE + 1)
        assertEquals(null, SyncRepository.pushJson(tooBig))
    }

    @Test
    fun push_hashesOwnFilesAndSkipsUnshareable() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("offnote").toFile()
        try {
            File(dir, "audio").mkdirs()
            File(dir, "audio/a.m4a").writeText("abc")
            val rows = mutableListOf(
                NoteEntity(id = 1, createdAt = "t", data = "audio/a.m4a", tags = "", targets = "", kind = "voice", uuid = "v1"),
                NoteEntity(id = 2, createdAt = "t", data = "audio/missing.m4a", tags = "", targets = "", kind = "voice", uuid = "v2"),
            )
            val stored = mutableListOf<Triple<Long, String, Long>>()
            val marked = mutableListOf<Long>()
            val dao = object : NoteDao by NoDao() {
                override suspend fun unsynced(limit: Int): List<NoteEntity> = rows.filter { it.id !in marked }
                override suspend fun setAttachment(id: Long, sha256: String, mime: String, size: Long) {
                    stored.add(Triple(id, sha256, size))
                    assertEquals("audio/mp4", mime)
                }
                override suspend fun markSynced(ids: List<Long>) { marked.addAll(ids) }
            }
            val fake = FakeHttp(pushReply = """{"inserted":1,"duplicates":0}""")
            SyncRepository(fake).push("https://hub", "tok", dao, dir)
            assertEquals(listOf(Triple(1L, abcSha, 3L)), stored)
            // The missing file without words is kept local, never blocks the batch.
            assertEquals(setOf(1L, 2L), marked.toSet())
            val sent = JSONObject(fake.posts.single().second).getJSONArray("notes")
            assertEquals(1, sent.length())
            assertEquals(abcSha, sent.getJSONObject(0).getJSONObject("attachment").getString("sha256"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun push_rejectedNoteIsSetAsideAndRestRetried() = runBlocking {
        val rows = listOf(
            NoteEntity(id = 1, createdAt = "t", data = "ok", tags = "", targets = "", uuid = "good"),
            NoteEntity(id = 2, createdAt = "t", data = "bad", tags = "", targets = "", uuid = "bad"),
        )
        val marked = mutableListOf<Long>()
        val dao = object : NoteDao by NoDao() {
            override suspend fun unsynced(limit: Int): List<NoteEntity> = rows.filter { it.id !in marked }
            override suspend fun markSynced(ids: List<Long>) { marked.addAll(ids) }
        }
        val http = object : SyncRepository.SyncHttp {
            var calls = 0
            override fun post(url: String, token: String, body: String): String {
                calls++
                if (body.contains("\"bad\"")) throw SyncRepository.PushRejectedException("bad")
                return """{"inserted":1,"duplicates":0}"""
            }
            override fun get(url: String, token: String): String = fail("no pull") as String
        }
        val (inserted, _) = SyncRepository(http).push("https://hub", "tok", dao)
        assertEquals(1, inserted)
        assertEquals(2, http.calls)
        assertEquals(listOf(2L, 1L), marked)
    }

    @Test
    fun pull_keepsVoiceAndInkWithoutWords() = runBlocking {
        val inserted = mutableListOf<NoteEntity>()
        val dao = object : NoteDao by NoDao() {
            override suspend fun insertIgnore(note: NoteEntity): Long { inserted.add(note); return 1L }
        }
        val page = """{"next_cursor":"3","notes":[
            {"uuid":"v","body":"said this","created_at":"c","location":"","tags":[],"kind":"voice","attachment":{"sha256":"$abcSha","mime":"audio/mp4","size":3},"attachment_available":true},
            {"uuid":"i","body":"","created_at":"c","location":"","tags":[],"kind":"ink","attachment":{"sha256":"$abcSha","mime":"image/png","size":3},"attachment_available":false},
            {"uuid":"e","body":"","created_at":"c","location":"","tags":[],"kind":"voice","attachment":{"sha256":"$abcSha","mime":"audio/mp4","size":3},"attachment_available":false}
        ]}"""
        SyncRepository(FakeHttp(pullPages = listOf(page))).pull("https://hub", "tok", "id:0", dao)
        assertEquals(3, inserted.size)
        val voice = inserted[0]
        assertEquals("voice", voice.kind)
        assertEquals("", voice.data)
        assertEquals("said this", voice.transcript)
        assertEquals("done", voice.transcribeState)
        assertEquals(abcSha, voice.attachmentSha256)
        assertEquals(true, voice.attachmentAvailable)
        assertEquals(true, voice.attachmentUploaded)
        assertEquals(true, voice.processed)
        val ink = inserted[1]
        assertEquals("ink", ink.kind)
        assertEquals(false, ink.attachmentAvailable)
        assertEquals("none", ink.transcribeState)
        // Empty transcript: never queued for local transcription.
        assertEquals("none", inserted[2].transcribeState)
        assertEquals(null, inserted[2].transcript)
    }

    @Test
    fun upload_putsDrawingsAndHandlesStatuses() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("offnote").toFile()
        try {
            File(dir, "a.png").writeText("abc")
            File(dir, "b.png").writeText("abc")
            val rows = listOf(
                NoteEntity(id = 1, createdAt = "t", data = "a.png", tags = "", targets = "", kind = "ink", attachmentSha256 = abcSha, attachmentMime = "image/png"),
                NoteEntity(id = 2, createdAt = "t", data = "b.png", tags = "", targets = "", kind = "ink", attachmentSha256 = abcSha, attachmentMime = "image/png"),
                NoteEntity(id = 3, createdAt = "t", data = "gone.png", tags = "", targets = "", kind = "ink", attachmentSha256 = abcSha, attachmentMime = "image/png"),
            )
            var askedVoice: Boolean? = null
            val uploaded = mutableListOf<Long>()
            val dao = object : NoteDao by NoDao() {
                override suspend fun pendingUploads(includeVoice: Boolean, limit: Int): List<NoteEntity> { askedVoice = includeVoice; return rows }
                override suspend fun markUploaded(id: Long) { uploaded.add(id) }
            }
            val statuses = ArrayDeque(listOf(201, 415))
            val puts = mutableListOf<String>()
            val http = object : SyncRepository.SyncHttp {
                override fun post(url: String, token: String, body: String): String = fail() as String
                override fun get(url: String, token: String): String = fail() as String
                override fun putFile(url: String, token: String, file: File, mime: String): Int {
                    puts.add(url)
                    assertEquals("image/png", mime)
                    return statuses.removeFirst()
                }
            }
            val n = SyncRepository(http).uploadAttachments("https://hub", "tok", dao, dir, includeVoice = false)
            assertEquals(1, n)
            assertEquals(false, askedVoice)
            assertEquals(listOf("https://hub/api/attachments/$abcSha", "https://hub/api/attachments/$abcSha"), puts)
            // 201 stored; 415 is permanent so it is not offered again; missing file skipped.
            assertEquals(listOf(1L, 2L), uploaded)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun download_verifiesHash() {
        val dir = java.nio.file.Files.createTempDirectory("offnote").toFile()
        try {
            var bytes = "abc"
            val http = object : SyncRepository.SyncHttp {
                override fun post(url: String, token: String, body: String): String = fail() as String
                override fun get(url: String, token: String): String = fail() as String
                override fun getToFile(url: String, token: String, dest: File): Int {
                    if (bytes.isEmpty()) return 404
                    dest.writeText(bytes)
                    return 200
                }
            }
            val repo = SyncRepository(http)
            val dest = File(dir, abcSha)
            assertEquals(true, repo.downloadAttachment("https://hub", "tok", abcSha, dest))
            assertEquals("abc", dest.readText())
            dest.delete()
            bytes = "tampered"
            try {
                repo.downloadAttachment("https://hub", "tok", abcSha, dest)
                fail("a file with other bytes must be refused")
            } catch (_: RuntimeException) { }
            assertEquals(false, dest.exists())
            bytes = ""
            assertEquals(false, repo.downloadAttachment("https://hub", "tok", abcSha, dest))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun upload_busyOrFullServerTriesLater() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("offnote").toFile()
        try {
            File(dir, "a.png").writeText("abc")
            val row = NoteEntity(id = 1, createdAt = "t", data = "a.png", tags = "", targets = "", kind = "ink", attachmentSha256 = abcSha, attachmentMime = "image/png")
            val dao = object : NoteDao by NoDao() {
                override suspend fun pendingUploads(includeVoice: Boolean, limit: Int): List<NoteEntity> = listOf(row)
                override suspend fun markUploaded(id: Long) = fail("must stay waiting")
            }
            fun repo(status: Int) = SyncRepository(object : SyncRepository.SyncHttp {
                override fun post(url: String, token: String, body: String): String = fail() as String
                override fun get(url: String, token: String): String = fail() as String
                override fun putFile(url: String, token: String, file: File, mime: String): Int = status
            })
            try {
                repo(507).uploadAttachments("https://hub", "tok", dao, dir, includeVoice = true)
                fail("507 must stop uploads")
            } catch (_: SyncRepository.StorageFullException) { }
            for (status in listOf(429, 500, 503)) {
                try {
                    repo(status).uploadAttachments("https://hub", "tok", dao, dir, includeVoice = true)
                    fail("$status must be retried later")
                } catch (e: RuntimeException) {
                    assertTrue(e !is SyncRepository.StorageFullException)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun readCapped_refusesHugeReplies() {
        assertEquals("ok", SyncRepository.readCapped("ok".byteInputStream()))
        try {
            SyncRepository.readCapped(ByteArray(11).inputStream(), max = 10)
            fail("a reply over the cap must be refused")
        } catch (_: RuntimeException) { }
    }

    @Test
    fun revokeSelf_sendsDeleteAndNeverThrows() {
        val http = ConfigHttp(ArrayDeque())
        // Empty reply queue makes send throw: revoke must swallow it.
        SyncRepository(http).revokeSelf("https://hub", "tok")
        assertEquals(Triple("DELETE", "https://hub/api/device/self", null as String?), http.sent.single())
    }

    // ------------------------------------------------- account settings

    private class ConfigHttp(val replies: ArrayDeque<SyncRepository.HttpReply>) : SyncRepository.SyncHttp {
        val sent = mutableListOf<Triple<String, String, String?>>()
        override fun post(url: String, token: String, body: String): String = fail() as String
        override fun get(url: String, token: String): String = fail() as String
        override fun send(method: String, url: String, token: String, body: String?): SyncRepository.HttpReply {
            sent.add(Triple(method, url, body))
            return replies.removeFirst()
        }
    }

    @Test
    fun accountConfig_getKnownAnd204() {
        val http = ConfigHttp(ArrayDeque(listOf(
            SyncRepository.HttpReply(200, """{"revision":4,"updated_at":"x","yaml":"routing: {}\n"}"""),
            SyncRepository.HttpReply(204, ""),
        )))
        val repo = SyncRepository(http)
        assertEquals(SyncRepository.AccountConfig(4, "routing: {}\n"), repo.getAccountConfig("https://hub", "tok"))
        assertEquals(null, repo.getAccountConfig("https://hub", "tok", known = 4))
        assertEquals("https://hub/api/account/config?known=4", http.sent[1].second)
    }

    @Test
    fun accountConfig_putConflictReturnsServerCopy() {
        val http = ConfigHttp(ArrayDeque(listOf(
            SyncRepository.HttpReply(409, """{"revision":7,"updated_at":"x","yaml":"connections: []\n"}"""),
            SyncRepository.HttpReply(200, """{"revision":8,"updated_at":"x"}"""),
        )))
        val repo = SyncRepository(http)
        val conflict = repo.putAccountConfig("https://hub", "tok", 5, "routing: {}\n")
        assertEquals(SyncRepository.PutResult.Conflict(SyncRepository.AccountConfig(7, "connections: []\n")), conflict)
        val body = JSONObject(http.sent[0].third!!)
        assertEquals(5L, body.getLong("base_revision"))
        assertEquals("PUT", http.sent[0].first)
        assertEquals(SyncRepository.PutResult.Saved(8), repo.putAccountConfig("https://hub", "tok", 7, "routing: {}\n"))
    }

    @Test
    fun accountConfig_oldServerIsNotSupported() {
        val repo = SyncRepository(ConfigHttp(ArrayDeque(listOf(SyncRepository.HttpReply(404, "")))))
        try {
            repo.getAccountConfig("https://hub", "tok")
            fail("404 means an older server")
        } catch (_: SyncRepository.NotSupportedException) { }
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
        override suspend fun setAttachment(id: Long, sha256: String, mime: String, size: Long) = throw UnsupportedOperationException()
        override suspend fun pendingUploads(includeVoice: Boolean, limit: Int): List<NoteEntity> = throw UnsupportedOperationException()
        override suspend fun markUploaded(id: Long) = throw UnsupportedOperationException()
        override suspend fun markAvailable(id: Long) = throw UnsupportedOperationException()
        override suspend fun byId(id: Long): NoteEntity? = throw UnsupportedOperationException()
        override suspend fun removeLocally(id: Long) = throw UnsupportedOperationException()
        override suspend fun hasAttachmentReference(path: String): Boolean = throw UnsupportedOperationException()
    }
}
