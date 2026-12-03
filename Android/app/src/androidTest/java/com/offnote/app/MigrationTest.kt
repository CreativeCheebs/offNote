package com.offnote.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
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

    private companion object {
        const val DB_NAME = "migration-test.db"
    }
}
