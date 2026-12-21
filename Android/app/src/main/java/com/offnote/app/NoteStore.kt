package com.offnote.app

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Durable local outbox: every note lands here before any delivery is
 * attempted, and a failed delivery just leaves the row at processed = 0.
 */
@Entity(
    tableName = "notes",
    indices = [androidx.room.Index(value = ["uuid"], unique = true)],
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: String,
    val data: String,
    val tags: String,
    val targets: String,
    val processed: Boolean = false,
    @ColumnInfo(name = "processed_at") val processedAt: String? = null,
    val error: String? = null,
    val source: String = "android",
    // Editor auto-save: kept locally, never delivered, until the user saves it.
    @ColumnInfo(name = "draft") val draft: Boolean = false,
    // "text" | "voice" | "ink". Attachment notes keep the relative path of
    // the audio/picture file in `data` and are delivered by copying that
    // file into each destination folder.
    @ColumnInfo(name = "kind") val kind: String = "text",
    // Voice-note transcription: the written-down text once produced (shown in
    // the notes list), and where the note stands - "none" (audio only or a
    // non-voice row), "pending" (wants text), "done", or "failed" (retryable).
    // `transcribeError` carries the user-safe reason only, never key or body.
    @ColumnInfo(name = "transcript") val transcript: String? = null,
    @ColumnInfo(name = "transcribe_state") val transcribeState: String = "none",
    @ColumnInfo(name = "transcribe_error") val transcribeError: String? = null,
    // Sync identity: client-minted UUID shared with the web hub for
    // first-write-wins dedupe. `synced` marks rows the hub confirmed, so a
    // retry never re-pushes them and pulled rows never go back up.
    @ColumnInfo(name = "uuid") val uuid: String? = null,
    @ColumnInfo(name = "synced") val synced: Boolean = false,
    // Voice/ink file shared with the web hub, named by content hash. Own
    // rows fill these when first pushed; pulled rows arrive with them and
    // keep `data` empty (the file is fetched on demand into the cache).
    // `attachmentUploaded`: this phone's file is on the server.
    // `attachmentAvailable`: the server said it has the file (pulled rows).
    @ColumnInfo(name = "attachment_sha256") val attachmentSha256: String? = null,
    @ColumnInfo(name = "attachment_mime") val attachmentMime: String? = null,
    @ColumnInfo(name = "attachment_size") val attachmentSize: Long? = null,
    @ColumnInfo(name = "attachment_uploaded") val attachmentUploaded: Boolean = false,
    @ColumnInfo(name = "attachment_available") val attachmentAvailable: Boolean = false,
    // Keep the UUID of a removed note so syncing cannot bring it back.
    @ColumnInfo(name = "removed_locally", defaultValue = "0") val removedLocally: Boolean = false,
)

@Dao
interface NoteDao {
    @Insert
    suspend fun insert(note: NoteEntity): Long

    // Drafts are local-only editor state; delivery must never pick them up.
    @Query("SELECT * FROM notes WHERE processed = 0 AND draft = 0 AND removed_locally = 0")
    suspend fun pending(): List<NoteEntity>

    @Query("SELECT COUNT(*) FROM notes WHERE processed = 0 AND draft = 0 AND removed_locally = 0 AND error IS NOT NULL AND error != ''")
    fun failedCount(): Flow<Int>

    @Query("SELECT * FROM notes WHERE draft = 1 ORDER BY id DESC LIMIT 1")
    suspend fun latestDraft(): NoteEntity?

    @Query("UPDATE notes SET data = :data, tags = :tags WHERE id = :id AND draft = 1")
    suspend fun updateDraftText(id: Long, data: String, tags: String)

    @Query("DELETE FROM notes WHERE id = :id AND draft = 1")
    suspend fun deleteDraft(id: Long)

    @Query("SELECT * FROM notes WHERE removed_locally = 0 ORDER BY id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<NoteEntity>

    @Query("UPDATE notes SET processed = 1, processed_at = :processedAt, error = NULL WHERE id = :id")
    suspend fun markProcessed(id: Long, processedAt: String)

    @Query("UPDATE notes SET targets = :targets WHERE id = :id")
    suspend fun updateTargets(id: Long, targets: String)

    @Query("UPDATE notes SET error = :error WHERE id = :id")
    suspend fun markError(id: Long, error: String)

    // Sync: finished notes this device made but the hub hasn't confirmed.
    // Voice rows wait until transcription is settled (push is
    // first-write-wins, so the transcript must be final). Transcript text
    // rows stay local: the voice note itself carries the words.
    @Query(
        "SELECT * FROM notes WHERE draft = 0 AND synced = 0 AND uuid IS NOT NULL " +
            "AND removed_locally = 0 AND source != 'voice_transcript' AND source != 'sync' " +
            "AND (kind = 'text' OR kind = 'ink' OR (kind = 'voice' AND transcribe_state != 'pending')) " +
            "ORDER BY id LIMIT :limit",
    )
    suspend fun unsynced(limit: Int): List<NoteEntity>

    @Query("UPDATE notes SET attachment_sha256 = :sha256, attachment_mime = :mime, attachment_size = :size WHERE id = :id")
    suspend fun setAttachment(id: Long, sha256: String, mime: String, size: Long)

    // Own voice/ink files still to upload. Voice only when the phone shares audio.
    @Query(
        "SELECT * FROM notes WHERE attachment_sha256 IS NOT NULL AND attachment_uploaded = 0 " +
            "AND removed_locally = 0 AND source != 'sync' AND data != '' " +
            "AND (kind = 'ink' OR (kind = 'voice' AND :includeVoice)) ORDER BY id LIMIT :limit",
    )
    suspend fun pendingUploads(includeVoice: Boolean, limit: Int): List<NoteEntity>

    @Query("UPDATE notes SET attachment_uploaded = 1 WHERE id = :id")
    suspend fun markUploaded(id: Long)

    @Query("UPDATE notes SET attachment_available = 1 WHERE id = :id")
    suspend fun markAvailable(id: Long)

    @Query("SELECT * FROM notes WHERE id = :id AND removed_locally = 0")
    suspend fun byId(id: Long): NoteEntity?

    @Query(
        "UPDATE notes SET removed_locally = 1, data = '', tags = '', targets = '', transcript = NULL, " +
            "attachment_sha256 = NULL, attachment_mime = NULL, attachment_size = NULL " +
            "WHERE id = :id AND draft = 0",
    )
    suspend fun removeLocally(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE kind IN ('voice', 'ink') AND data = :path AND removed_locally = 0)")
    suspend fun hasAttachmentReference(path: String): Boolean

    @Query("UPDATE notes SET synced = 1 WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<Long>)

    /** Pulled rows land processed with no targets: delivered-to-server counts as done. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(note: NoteEntity): Long

    // Transcription queue: voice rows still waiting for their text, oldest first.
    @Query("SELECT * FROM notes WHERE kind = 'voice' AND transcribe_state = 'pending' AND removed_locally = 0 ORDER BY id")
    suspend fun pendingTranscriptions(): List<NoteEntity>

    @Query("UPDATE notes SET transcript = :transcript, transcribe_state = :state, transcribe_error = :error WHERE id = :id")
    suspend fun updateTranscription(id: Long, transcript: String?, state: String, error: String?)

    /** Failed transcriptions go back to pending so the next trigger retries them. */
    @Query("UPDATE notes SET transcribe_state = 'pending', transcribe_error = NULL WHERE transcribe_state = 'failed' AND removed_locally = 0")
    suspend fun resetFailedTranscriptions(): Int
}

@Database(entities = [NoteEntity::class], version = 7, exportSchema = true)
abstract class NoteDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao

    companion object {
        /**
         * v1 -> v2: adds the draft column. Existing queued and failed notes
         * must keep their state, so the default (0 = not a draft) preserves
         * every pre-existing row exactly as it was.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN draft INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v2 -> v3: adds the note kind column ("text" | "voice" | "ink").
         * Existing rows default to "text" so every pre-existing note is
         * preserved exactly as it was.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN kind TEXT NOT NULL DEFAULT 'text'")
            }
        }

        /**
         * v3 -> v4: adds the voice-note transcription columns. Every existing
         * row reads as `transcribe_state = 'none'` with no transcript - exactly
         * today's behavior (text/ink rows need no text; old voice rows were
         * transcribed at save time or kept as audio).
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN transcript TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN transcribe_state TEXT NOT NULL DEFAULT 'none'")
                db.execSQL("ALTER TABLE notes ADD COLUMN transcribe_error TEXT")
            }
        }

        /**
         * v4 -> v5: adds the sync identity (`uuid`, unique) and the `synced`
         * marker. Every existing row gets a random UUID so the whole history
         * uploads once on the first sync; delivery, draft and transcription
         * state are untouched.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN uuid TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN synced INTEGER NOT NULL DEFAULT 0")
                val cursor = db.query("SELECT id FROM notes WHERE uuid IS NULL")
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    db.execSQL(
                        "UPDATE notes SET uuid = ? WHERE id = ?",
                        arrayOf(lowerHexRandom(), id),
                    )
                }
                cursor.close()
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_notes_uuid ON notes(uuid)")
            }

            private fun lowerHexRandom(): String {
                val bytes = ByteArray(16)
                java.security.SecureRandom().nextBytes(bytes)
                return bytes.joinToString("") { "%02x".format(it) }
            }
        }

        /**
         * v5 -> v6: attachment identity for syncing voice notes and
         * drawings. All new columns are empty/0, so every existing row -
         * queued, failed, delivered or draft - keeps its state; own files
         * get hashed on their first push.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN attachment_sha256 TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN attachment_mime TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN attachment_size INTEGER")
                db.execSQL("ALTER TABLE notes ADD COLUMN attachment_uploaded INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notes ADD COLUMN attachment_available INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN removed_locally INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile private var instance: NoteDatabase? = null

        fun get(context: Context): NoteDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NoteDatabase::class.java,
                    "offnote.db",
                ).addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                ).build().also { instance = it }
            }
    }
}
