package com.offnote.app

import android.media.MediaPlayer
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.offnote.shared.OffnoteTheme
import com.offnote.shared.NoteListItem
import com.offnote.shared.NotesScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class OutboxActivity : ComponentActivity() {
    private val rows = mutableStateListOf<NoteListItem>()
    private var mediaPlayer: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureWindow()
        val failedCount = NoteDatabase.get(applicationContext).noteDao().failedCount()
        setContent {
            val hasFailed by failedCount.collectAsState(initial = 0)
            var playingId by remember { mutableStateOf<Long?>(null) }
            OffnoteTheme {
                NotesScreen(
                    rows,
                    hasFailed = hasFailed > 0,
                    onRetry = {
                        WorkManager.getInstance(applicationContext).enqueue(OneTimeWorkRequestBuilder<DeliveryWorker>().build())
                        lifecycleScope.launch {
                            // Delivery retry also retries failed transcriptions.
                            withContext(Dispatchers.IO) {
                                NoteDatabase.get(applicationContext).noteDao().resetFailedTranscriptions()
                            }
                            TranscribeWorker.enqueue(applicationContext)
                            delay(1500)
                            loadRows()
                        }
                    },
                    onBack = { finish() },
                    playingId = playingId,
                    onTogglePlay = { id -> togglePlay(id) { playingId = it } },
                )
            }
        }
    }

    /** Plays a voice note; tapping again stops. Only one plays at a time. */
    private fun togglePlay(id: Long, onStateChange: (Long?) -> Unit) {
        if (mediaPlayer?.isPlaying == true) {
            mediaPlayer?.stop()
            mediaPlayer?.release()
            mediaPlayer = null
            onStateChange(null)
            return
        }
        val note = rows.find { it.id == id } ?: return
        val file = File(filesDir, note.payload) // voice rows carry the relative path in payload
        if (note.payload.isBlank() || !file.isFile) {
            Toast.makeText(this, "The recording file is missing.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    it.release()
                    onStateChange(null)
                    if (mediaPlayer === it) mediaPlayer = null
                }
                prepare()
                start()
            }
            mediaPlayer = player
            onStateChange(id)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not play the recording.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPause() {
        super.onPause()
        mediaPlayer?.release()
        mediaPlayer = null
    }

    override fun onResume() {
        super.onResume()
        // Cheap re-enqueue: the worker no-ops when nothing is pending, so
        // past recordings start transcribing as soon as the list is opened.
        TranscribeWorker.enqueue(applicationContext)
        lifecycleScope.launch { loadRows() }
    }

    /** First lines of a transcript for the notes list; never a wall of text. */
    private fun excerpt(transcript: String): String {
        val first = transcript.lineSequence().take(2).joinToString(" ").trim()
        return if (first.length > 140) first.take(137) + "..." else first.ifBlank { "Voice note" }
    }

    private suspend fun loadRows() {
        // EncryptedSharedPreferences decrypts on read: keep it off the main thread.
        val dao = withContext(Dispatchers.IO) { NoteDatabase.get(applicationContext).noteDao() }
        // A query argument, not a schema change: search covers more history.
        val notes = withContext(Dispatchers.IO) { dao.recent(500) }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val is24Hour = DateFormat.is24HourFormat(this)
        val transcriptionReady =
            withContext(Dispatchers.IO) { ConfigStore.load(applicationContext).transcription.enabled }
        // Map off the main thread; only the list swap happens on main.
        val mapped = withContext(Dispatchers.Default) {
            notes.map { note ->
                NoteListItem(
                    id = note.id,
                    createdAt = note.createdAt,
                    text = when (note.kind) {
                        // Attachment rows carry a file path in `data`; show a friendly label instead.
                        // A transcribed voice note shows its words (first lines) instead.
                        "voice" -> note.transcript?.takeIf { it.isNotBlank() }?.let { excerpt(it) } ?: "Voice note"
                        "ink" -> "Ink note"
                        else -> note.data
                    },
                    transcription = when {
                        note.kind != "voice" -> ""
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
                    timeLabel = NoteTimeLabels.timeLabel(note.createdAt, zone, is24Hour),
                    failed = note.error != null,
                    draft = note.draft,
                    kind = note.kind,
                    payload = if (note.kind == "voice") note.data else "",
                )
            }
        }
        rows.clear()
        rows.addAll(mapped)
    }
}
