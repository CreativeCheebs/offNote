package com.offnote.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.offnote.shared.NoteListItem
import com.offnote.shared.NotesScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The notes list: a grid of note cards with search and a New note button.
 * Delivery status lives in Settings, Delivery log ([DeliveryLogActivity]).
 */
class OutboxActivity : ComponentActivity() {
    companion object {
        /** Set when the launcher opened the list directly ("Open app to: Notes"). */
        const val EXTRA_AS_HOME = "as_home"

        /** Set by the bottom-bar Search button: open with the search field focused. */
        const val EXTRA_FOCUS_SEARCH = "focus_search"
    }

    private val rows = mutableStateListOf<NoteListItem>()
    private val thumbnails = mutableStateMapOf<Long, ImageBitmap>()
    private var mediaPlayer: MediaPlayer? = null
    private var playingId by mutableStateOf<Long?>(null)
    private var refresh: Job? = null

    private val notifPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) QuickCaptureNotification.refresh(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureWindow()
        // As the first screen, this is where the lock-screen notification
        // permission is asked for (capture asks when it opens first).
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_AS_HOME, false)) {
            requestNotificationPermissionIfNeeded()
        }
        val focusSearch = savedInstanceState == null && intent.getBooleanExtra(EXTRA_FOCUS_SEARCH, false)
        setContent {
            OffnoteAppTheme {
                val progress = remember { mutableFloatStateOf(0f) }
                LaunchedEffect(playingId) {
                    progress.floatValue = 0f
                    while (playingId != null) {
                        val player = mediaPlayer ?: break
                        val duration = player.duration
                        if (duration > 0) progress.floatValue = player.currentPosition.toFloat() / duration
                        delay(200)
                    }
                }
                NotesScreen(
                    rows,
                    onNewNote = {
                        startActivity(
                            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_NEW_NOTE, true),
                        )
                    },
                    onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
                    focusSearchOnStart = focusSearch,
                    playingId = playingId,
                    onTogglePlay = { id -> togglePlay(id) { playingId = it } },
                    inkThumbnail = { thumbnails[it.id] },
                    timeline = DevicePrefs.timeline,
                    onTimelineChange = { DevicePrefs.setTimeline(applicationContext, it) },
                    voicePreview = { item -> key(playingId == item.id) { voicePreview(item) } },
                    playbackFraction = { progress.floatValue },
                    onRemove = ::removeNote,
                    onQuickSave = { text ->
                        try {
                            withContext(Dispatchers.IO) {
                                NoteRepository.save(applicationContext, text, source = "android_app")
                            }
                            refreshNotes()
                            Toast.makeText(applicationContext, "Saved", Toast.LENGTH_SHORT).show()
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                    },
                )
            }
        }
    }

    private fun removeNote(id: Long) {
        lifecycleScope.launch {
            try {
                if (playingId == id) {
                    mediaPlayer?.release()
                    mediaPlayer = null
                    playingId = null
                }
                withContext(Dispatchers.IO) { NoteRepository.removeLocally(applicationContext, id) }
                thumbnails.remove(id)
                refreshNotes()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(applicationContext, "The note could not be removed.", Toast.LENGTH_SHORT).show()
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
        if (note.payload.isBlank() && note.attachmentSha.isNotBlank()) {
            // From another device: fetch the audio once, then play it.
            lifecycleScope.launch {
                val file = NoteListRows.syncedAttachment(applicationContext, id, note.attachmentSha)
                if (file == null) {
                    Toast.makeText(this@OutboxActivity, "Audio not uploaded yet.", Toast.LENGTH_SHORT).show()
                } else {
                    val i = rows.indexOfFirst { it.id == id }
                    if (i >= 0) rows[i] = rows[i].copy(audioNote = "")
                    play(id, file, onStateChange)
                }
            }
            return
        }
        val file = File(filesDir, note.payload) // voice rows carry the relative path in payload
        if (note.payload.isBlank() || !file.isFile) {
            Toast.makeText(this, "The recording file is missing.", Toast.LENGTH_SHORT).show()
            return
        }
        play(id, file, onStateChange)
    }

    private fun play(id: Long, file: File, onStateChange: (Long?) -> Unit) {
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
        playingId = null
        mediaPlayer?.release()
        mediaPlayer = null
    }

    override fun onResume() {
        super.onResume()
        // Cheap re-enqueue: the worker no-ops when nothing is pending, so
        // past recordings start transcribing as soon as the list is opened.
        TranscribeWorker.enqueue(applicationContext)
        refreshNotes()
    }

    private fun refreshNotes() {
        refresh?.cancel()
        refresh = lifecycleScope.launch {
            val loaded = NoteListRows.load(applicationContext)
            rows.clear()
            rows.addAll(loaded)
            // Drawings get a small picture once decoded; until then an icon shows.
            loaded.filter { it.kind == "ink" && it.id !in thumbnails }.forEach { item ->
                val bitmap = if (item.payload.isBlank() && item.attachmentSha.isNotBlank()) {
                    // From another device: fetched on demand into the cache.
                    NoteListRows.syncedAttachment(applicationContext, item.id, item.attachmentSha)
                        ?.let { NoteListRows.inkThumbnailFile(it) }
                } else {
                    NoteListRows.inkThumbnail(applicationContext, item.payload)
                }
                bitmap?.let { thumbnails[item.id] = it }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
