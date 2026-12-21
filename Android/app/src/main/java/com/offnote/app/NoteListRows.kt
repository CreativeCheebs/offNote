package com.offnote.app

import android.content.Context
import android.graphics.BitmapFactory
import android.text.format.DateFormat
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.offnote.shared.NoteListItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Builds the UI rows shared by the notes grid and the Delivery log. */
object NoteListRows {
    /** First lines of a transcript for the notes list; never a wall of text. */
    private fun excerpt(transcript: String): String {
        val first = transcript.lineSequence().take(2).joinToString(" ").trim()
        return if (first.length > 140) first.take(137) + "..." else first.ifBlank { "Voice note" }
    }

    /** Small, calm line about where a voice note's audio is; "" when nothing needs saying. */
    internal fun audioNote(note: NoteEntity, signedIn: Boolean, syncAudio: Boolean): String = when {
        note.kind != "voice" -> ""
        note.source == "sync" -> if (note.attachmentAvailable) "" else "Audio not uploaded yet"
        signedIn && !syncAudio && !note.attachmentUploaded -> "Audio on this phone only"
        else -> ""
    }

    suspend fun load(context: Context): List<NoteListItem> {
        val app = context.applicationContext
        // EncryptedSharedPreferences decrypts on read: keep it off the main thread.
        val dao = withContext(Dispatchers.IO) { NoteDatabase.get(app).noteDao() }
        // A query argument, not a schema change: search covers more history.
        val notes = withContext(Dispatchers.IO) { dao.recent(500) }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val is24Hour = DateFormat.is24HourFormat(app)
        val transcriptionReady =
            withContext(Dispatchers.IO) { runCatching { ConfigStore.load(app).transcription.enabled }.getOrDefault(false) }
        val signedIn = withContext(Dispatchers.IO) { runCatching { SyncStore.load(app).signedIn }.getOrDefault(false) }
        val syncAudio = DevicePrefs.syncAudio(app)
        // Map off the main thread; only the list swap happens on main.
        return withContext(Dispatchers.Default) {
            notes.map { note ->
                NoteListItem(
                    id = note.id,
                    createdAt = note.createdAt,
                    text = when (note.kind) {
                        // Attachment rows carry a file path in `data`; show a friendly label instead.
                        // A transcribed voice note shows its words (first lines) instead.
                        "voice" -> note.transcript?.takeIf { it.isNotBlank() }?.let { excerpt(it) } ?: "Voice note"
                        "ink" -> "Drawing"
                        else -> note.data
                    },
                    transcription = when {
                        note.kind != "voice" -> ""
                        note.source == "sync" -> ""
                        note.transcribeState == "done" -> "Words written down"
                        note.transcribeState == "failed" ->
                            "Could not write down words" + (note.transcribeError?.let { ": $it" } ?: "")
                        note.transcribeState == "pending" && transcriptionReady -> "Writing down words..."
                        note.transcribeState == "pending" -> "Audio saved - words will be written down later"
                        else -> "Audio saved"
                    },
                    status = NoteTimeLabels.statusWord(note.draft, note.error != null, note.processed),
                    statusDetail = NoteTimeLabels.statusDetail(note.draft, note.error, note.processed, note.targets),
                    delivered = note.processed,
                    dayLabel = NoteTimeLabels.dayLabel(note.createdAt, today, zone),
                    shortDate = NoteTimeLabels.shortDate(note.createdAt, today, zone),
                    timeLabel = NoteTimeLabels.timeLabel(note.createdAt, zone, is24Hour),
                    failed = note.error != null,
                    draft = note.draft,
                    kind = note.kind,
                    payload = if (note.kind == "voice" || note.kind == "ink") note.data else "",
                    attachmentSha = if (note.source == "sync") note.attachmentSha256.orEmpty() else "",
                    audioNote = audioNote(note, signedIn, syncAudio),
                )
            }
        }
    }

    /**
     * The local file for a voice/ink note from another device: fetched once
     * from the sync server into the cache and checked against its SHA-256.
     * Null when the server does not have it yet or cannot be reached.
     */
    suspend fun syncedAttachment(context: Context, noteId: Long, sha256: String): File? = withContext(Dispatchers.IO) {
        if (!Attachments.isSha256(sha256)) return@withContext null
        val app = context.applicationContext
        val dest = File(File(app.cacheDir, "attachments"), sha256)
        if (dest.isFile) return@withContext dest
        val account = SyncStore.load(app)
        if (!account.signedIn) return@withContext null
        val ok = runCatching { SyncRepository().downloadAttachment(account.serverUrl, account.token, sha256, dest) }.getOrDefault(false)
        if (!ok) return@withContext null
        NoteDatabase.get(app).noteDao().markAvailable(noteId)
        dest
    }

    /** Decodes a drawing from an absolute file. */
    suspend fun inkThumbnailFile(file: File, maxWidthPx: Int = 480): ImageBitmap? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxWidthPx) sample *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }.getOrNull()
    }

    /**
     * A small copy of a drawing for its card, decoded off the main thread;
     * null when the file is missing or unreadable (the card shows an icon).
     */
    suspend fun inkThumbnail(context: Context, relativePath: String, maxWidthPx: Int = 480): ImageBitmap? =
        if (relativePath.isBlank()) null else inkThumbnailFile(File(context.filesDir, relativePath), maxWidthPx)

    /**
     * Retry everything that failed: delivery, and failed transcriptions
     * (they go back to pending). Same as the old notes-list Retry.
     */
    suspend fun retryFailed(context: Context) {
        val app = context.applicationContext
        androidx.work.WorkManager.getInstance(app)
            .enqueue(androidx.work.OneTimeWorkRequestBuilder<DeliveryWorker>().build())
        withContext(Dispatchers.IO) { NoteDatabase.get(app).noteDao().resetFailedTranscriptions() }
        TranscribeWorker.enqueue(app)
    }
}
