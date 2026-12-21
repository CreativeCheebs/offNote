package com.offnote.app

import android.content.Context
import androidx.room.withTransaction
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Shared "save" path for every capture entry point (main activity, lockscreen
 * quick-capture, RemoteInput reply): write to the durable Room outbox first,
 * then kick a background delivery attempt, never blocking the caller on
 * network delivery.
 */
object NoteRepository {
    private fun nowIso(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    suspend fun save(context: Context, text: String, source: String = "android", draftId: Long? = null) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        saveResolved(context, trimmed, source, TagRouter.extractTags(trimmed), draftId)
    }

    /**
     * Voice and ink notes: the row's `data` is the relative path of the
     * recorded/inked file (under the app's private storage). Delivery copies
     * the file into each target folder. Routing: the #tags of the transcript
     * when one was produced, otherwise the default connection - a picture or
     * a recording has no text of its own to route with. No default
     * connection -> empty targets -> [DeliveryWorker] keeps the note pending
     * with a "no destination configured" error until routing finds one.
     */
    suspend fun saveAttachment(
        context: Context,
        kind: String, // "voice" | "ink"
        relativePath: String,
        source: String = "android",
        tags: List<String> = emptyList(),
        // Voice rows only: "pending" (wants text) or "none" (audio only).
        transcribeState: String = "none",
    ) {
        val config = ConfigStore.load(context)
        val targets = TagRouter.resolveTargets(config, tags)
        val dao = NoteDatabase.get(context).noteDao()
        dao.insert(
            NoteEntity(
                createdAt = nowIso(),
                data = relativePath,
                tags = tags.joinToString(","),
                targets = targets.joinToString(","),
                source = source,
                kind = kind,
                transcribeState = transcribeState,
                uuid = newUuid(),
            ),
        )
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<DeliveryWorker>().build(),
        )
        SyncWorker.kick(context)
    }

    /** Shared text-save path once tags are known. */
    private suspend fun saveResolved(
        context: Context,
        trimmed: String,
        source: String,
        tags: List<String>,
        draftId: Long?,
    ) {
        val config = ConfigStore.load(context)
        val targets = TagRouter.resolveTargets(config, tags)

        val db = NoteDatabase.get(context)
        val dao = db.noteDao()
        val note = NoteEntity(
            createdAt = nowIso(),
            data = trimmed,
            tags = tags.joinToString(","),
            targets = targets.joinToString(","),
            source = source,
            uuid = newUuid(),
        )
        if (draftId == null) {
            dao.insert(note)
        } else {
            db.withTransaction {
                dao.insert(note)
                dao.deleteDraft(draftId)
            }
        }

        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<DeliveryWorker>().build(),
        )
        SyncWorker.kick(context)
    }

    /** Client-stable sync identity shared with the web hub. */
    fun newUuid(): String {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Auto-save path: writes the current editor text as a local draft. No
     * delivery is enqueued and the row is excluded from DeliveryWorker
     * queries; committing it via [save] afterwards is a separate action.
     *
     * Returns the draft row id, or null when the text is blank (any existing
     * draft is deleted instead - blank drafts are never kept).
     */
    suspend fun persistDraft(context: Context, text: String, draftId: Long?): Long? {
        val dao = NoteDatabase.get(context).noteDao()
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            draftId?.let { dao.deleteDraft(it) }
            return null
        }
        val tags = TagRouter.extractTags(trimmed).joinToString(",")
        return if (draftId != null) {
            dao.updateDraftText(draftId, trimmed, tags)
            draftId
        } else {
            dao.insert(
                NoteEntity(
                    createdAt = nowIso(),
                    data = trimmed,
                    tags = tags,
                    targets = "",
                    source = "android_draft",
                    draft = true,
                ),
            )
        }
    }

    /** The most recent draft to restore into the editor, if any. */
    suspend fun latestDraft(context: Context): NoteEntity? =
        NoteDatabase.get(context).noteDao().latestDraft()

    suspend fun removeLocally(context: Context, id: Long) {
        val db = NoteDatabase.get(context)
        val dao = db.noteDao()
        val orphan = db.withTransaction {
            val note = dao.byId(id) ?: return@withTransaction null
            if (note.draft) return@withTransaction null
            dao.removeLocally(id)
            val folder = when (note.kind) {
                "voice" -> "audio"
                "ink" -> "ink"
                else -> return@withTransaction null
            }
            if (note.data.isBlank() || dao.hasAttachmentReference(note.data)) return@withTransaction null
            val allowed = File(context.filesDir, folder).canonicalFile
            File(context.filesDir, note.data).canonicalFile.takeIf { it.parentFile == allowed }
        }
        orphan?.delete()
    }
}
