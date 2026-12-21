package com.offnote.app

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File

/**
 * Writes down the words for voice notes still waiting for text. Runs when
 * the service is set up and the network is up; rows are handled oldest
 * first, one at a time, and each failure is recorded on its own row so one
 * bad recording never stops the backlog.
 *
 * On success the transcript becomes a normal text note (so it is routed and
 * delivered like any other) and the voice row is marked done, keeping its
 * transcript for the notes list. The audio row itself keeps its original
 * routing - only the new text note follows the transcript's tags.
 */
class TranscribeWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val db = NoteDatabase.get(applicationContext)
        val dao = db.noteDao()
        val config = ConfigStore.load(applicationContext)
        // No service to talk to: stay queued. A later save of the settings
        // re-enqueues, which is also the backfill trigger.
        if (!config.transcription.enabled) return Result.success()

        for (note in dao.pendingTranscriptions()) {
            if (dao.byId(note.id) == null) continue
            val file = File(applicationContext.filesDir, note.data)
            if (!file.isFile) {
                dao.updateTranscription(
                    note.id, null, "failed",
                    "The recording file is missing.",
                )
                continue
            }
            try {
                val transcript = Transcriber.transcribe(config.transcription, file)
                val tags = TagRouter.extractTags(transcript)
                // One transaction: a kill between the transcript insert and
                // the state flip must not duplicate the text note on retry.
                db.withTransaction {
                    if (dao.byId(note.id) == null) return@withTransaction
                    NoteRepository.save(applicationContext, transcript, source = "voice_transcript")
                    dao.updateTargets(note.id, TagRouter.resolveTargets(config, tags).joinToString(","))
                    dao.updateTranscription(note.id, transcript, "done", null)
                }
            } catch (e: Exception) {
                // Transcriber messages are user-safe: a status/reason only,
                // never the key or the service body.
                dao.updateTranscription(
                    note.id, null, "failed",
                    e.message ?: "The transcription service failed.",
                )
            }
        }
        return Result.success()
    }

    companion object {
        /**
         * Single-flight FIFO: appended runs wait their turn instead of
         * transcribing the same backlog twice. Needs connectivity only -
         * recordings are small (~1 MB/min), so no wifi/charging gate that
         * would silently stall the backlog.
         */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<TranscribeWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("offnote-transcribe", ExistingWorkPolicy.APPEND, request)
        }
    }
}
