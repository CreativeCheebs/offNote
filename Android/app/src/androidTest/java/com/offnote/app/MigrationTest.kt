package com.offnote.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Tests the v1 -> v2 migration (adds the `draft` column). Existing queued,
 * delivered and failed notes must be preserved bit-for-bit, with draft = 0.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        NoteDatabase::class.java,
    )

    @Test
    fun migrate6To7_keepsExistingNotesAndQueueState() {
        helper.createDatabase(DB_NAME, 6).use { db ->
            db.execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, source, kind, transcribe_state, " +
                    "uuid, attachment_uploaded, attachment_available, synced, draft) " +
                    "VALUES ('2026-01-01T00:00:00Z', 'audio/voice.m4a', '', 'journal', 0, 'android', " +
                    "'voice', 'pending', 'test-note', 0, 0, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(DB_NAME, 7, true, NoteDatabase.MIGRATION_6_7).use { db ->
            db.query("SELECT data, targets, processed, transcribe_state, uuid, removed_locally FROM notes").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals("audio/voice.m4a", row.getString(0))
                assertEquals("journal", row.getString(1))
                assertEquals(0, row.getInt(2))
                assertEquals("pending", row.getString(3))
                assertEquals("test-note", row.getString(4))
                assertEquals(0, row.getInt(5))
            }
        }
    }

    @Test
    fun migrate1To2_preservesAllNotes() {
        helper.createDatabase(DB_NAME, 1).apply {
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source) " +
                    "VALUES ('2026-01-01T00:00:00Z', 'queued note', 'a', 'markdown', 0, NULL, NULL, 'android')",
            )
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source) " +
                    "VALUES ('2026-01-01T00:00:01Z', 'delivered note', 'a', 'markdown', 1, '2026-01-01T00:00:02Z', NULL, 'android')",
            )
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source) " +
                    "VALUES ('2026-01-01T00:00:03Z', 'failed note', 'a', 'markdown', 0, NULL, 'sidecar down', 'android')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_NAME, 2, true, NoteDatabase.MIGRATION_1_2)
        db.query("SELECT data, processed, error, draft FROM notes ORDER BY id").use { cursor ->
            assertEquals(3, cursor.count)
            var drafts = 0
            while (cursor.moveToNext()) {
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("draft")))
                drafts++
            }
            assertEquals(3, drafts)
        }
        db.close()
    }

    /**
     * Tests the v3 -> v4 migration (adds the transcription columns). Existing
     * queued, delivered and failed notes are preserved bit-for-bit, and every
     * row reads as audio-only (`transcribe_state = 'none'`) with no
     * transcript - matching how those notes behaved before.
     */
    @Test
    fun migrate3To4_preservesAllNotes() {
        helper.createDatabase(DB_NAME, 3).apply {
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind) " +
                    "VALUES ('2026-01-01T00:00:00Z', 'queued voice', '', 'markdown', 0, NULL, NULL, 'android', 0, 'voice')",
            )
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind) " +
                    "VALUES ('2026-01-01T00:00:01Z', 'delivered text', 'a', 'markdown', 1, '2026-01-01T00:00:02Z', NULL, 'android', 0, 'text')",
            )
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind) " +
                    "VALUES ('2026-01-01T00:00:03Z', 'failed voice', '', 'markdown', 0, NULL, 'sidecar down', 'android', 0, 'voice')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME, 4, true,
            NoteDatabase.MIGRATION_1_2, NoteDatabase.MIGRATION_2_3, NoteDatabase.MIGRATION_3_4,
        )
        db.query("SELECT data, processed, error, kind, transcript, transcribe_state, transcribe_error FROM notes ORDER BY id").use { cursor ->
            assertEquals(3, cursor.count)
            while (cursor.moveToNext()) {
                assertEquals("none", cursor.getString(cursor.getColumnIndexOrThrow("transcribe_state")))
                assertEquals(true, cursor.isNull(cursor.getColumnIndexOrThrow("transcript")))
                assertEquals(true, cursor.isNull(cursor.getColumnIndexOrThrow("transcribe_error")))
            }
        }
        db.query("SELECT data FROM notes WHERE kind = 'voice' ORDER BY id").use { cursor ->
            assertEquals(2, cursor.count)
            cursor.moveToFirst()
            assertEquals("queued voice", cursor.getString(0))
            cursor.moveToNext()
            assertEquals("failed voice", cursor.getString(0))
        }
        db.close()
    }

    /**
     * Tests the v4 -> v5 migration (adds the sync `uuid` and `synced`
     * columns). Every existing row gets a unique UUID, stays unsynced so
     * the first sync uploads the whole history, and keeps its delivery,
     * draft and transcription state bit-for-bit.
     */
    @Test
    fun migrate4To5_backfillsUuidsPreservesState() {
        helper.createDatabase(DB_NAME, 4).apply {
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind, transcribe_state) " +
                    "VALUES ('2026-01-01T00:00:00Z', 'queued note', 'a', 'markdown', 0, NULL, NULL, 'android', 0, 'text', 'none')",
            )
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind, transcribe_state) " +
                    "VALUES ('2026-01-01T00:00:01Z', 'delivered voice', '', 'markdown', 1, '2026-01-01T00:00:02Z', NULL, 'voice', 0, 'voice', 'done')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME, 5, true,
            NoteDatabase.MIGRATION_1_2, NoteDatabase.MIGRATION_2_3,
            NoteDatabase.MIGRATION_3_4, NoteDatabase.MIGRATION_4_5,
        )
        db.query("SELECT data, processed, error, kind, transcribe_state, uuid, synced FROM notes ORDER BY id").use { cursor ->
            assertEquals(2, cursor.count)
            val uuids = mutableSetOf<String>()
            while (cursor.moveToNext()) {
                val uuid = cursor.getString(cursor.getColumnIndexOrThrow("uuid"))
                assertEquals(false, uuid.isNullOrEmpty())
                assertEquals(true, uuids.add(uuid))
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("synced")))
            }
        }
        db.query("SELECT data FROM notes WHERE processed = 0").use { cursor ->
            assertEquals(1, cursor.count)
        }
        db.close()
    }

    /**
     * Tests the v5 -> v6 migration (adds the attachment columns for syncing
     * voice notes and drawings). Queued, failed and delivered notes keep
     * their state bit-for-bit; every row starts with no attachment info,
     * not uploaded and not available.
     */
    @Test
    fun migrate5To6_preservesQueuedAndFailedNotes() {
        helper.createDatabase(DB_NAME, 5).apply {
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind, transcribe_state, uuid, synced) " +
                    "VALUES ('2026-01-01T00:00:00Z', 'queued note', 'a', 'markdown', 0, NULL, NULL, 'android', 0, 'text', 'none', 'u1', 0)",
            )
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind, transcribe_state, uuid, synced) " +
                    "VALUES ('2026-01-01T00:00:01Z', 'audio/a.m4a', '', 'affine', 0, NULL, 'sidecar down', 'android', 0, 'voice', 'failed', 'u2', 0)",
            )
            execSQL(
                "INSERT INTO notes (created_at, data, tags, targets, processed, processed_at, error, source, draft, kind, transcribe_state, uuid, synced) " +
                    "VALUES ('2026-01-01T00:00:02Z', 'ink/b.png', '', 'markdown', 1, '2026-01-01T00:00:03Z', NULL, 'android', 0, 'ink', 'none', 'u3', 1)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB_NAME, 6, true,
            NoteDatabase.MIGRATION_1_2, NoteDatabase.MIGRATION_2_3, NoteDatabase.MIGRATION_3_4,
            NoteDatabase.MIGRATION_4_5, NoteDatabase.MIGRATION_5_6,
        )
        db.query(
            "SELECT data, processed, error, kind, transcribe_state, uuid, synced, attachment_sha256, attachment_mime, " +
                "attachment_size, attachment_uploaded, attachment_available FROM notes ORDER BY id",
        ).use { c ->
            assertEquals(3, c.count)
            val expected = listOf(
                listOf("queued note", 0, null, "text", "none", "u1", 0),
                listOf("audio/a.m4a", 0, "sidecar down", "voice", "failed", "u2", 0),
                listOf("ink/b.png", 1, null, "ink", "none", "u3", 1),
            )
            for (row in expected) {
                c.moveToNext()
                assertEquals(row[0], c.getString(0))
                assertEquals(row[1], c.getInt(1))
                assertEquals(row[2], if (c.isNull(2)) null else c.getString(2))
                assertEquals(row[3], c.getString(3))
                assertEquals(row[4], c.getString(4))
                assertEquals(row[5], c.getString(5))
                assertEquals(row[6], c.getInt(6))
                assertTrue(c.isNull(7))
                assertTrue(c.isNull(8))
                assertTrue(c.isNull(9))
                assertEquals(0, c.getInt(10))
                assertEquals(0, c.getInt(11))
            }
        }
        db.close()
    }

    private companion object {
        const val DB_NAME = "migration-test.db"
    }
}
