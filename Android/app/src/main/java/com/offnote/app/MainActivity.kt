package com.offnote.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.offnote.shared.CaptureScreen
import com.offnote.shared.InkPage
import com.offnote.shared.VoiceSaveChoice
import com.offnote.shared.VoiceSaveChoiceDialog
import com.offnote.shared.settings.AppearancePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    companion object {
        /** "New note" from the notes list: always show capture, never forward. */
        const val EXTRA_NEW_NOTE = "new_note"
    }

    private val notifPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) QuickCaptureNotification.refresh(applicationContext)
    }

    private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // The capture screen starts the pending recording once granted.
        micGranted = granted
    }

    // The editor's current text, hoisted so the auto-save in onStop() can
    // reach it without going through Compose state from the Activity side.
    private var editorText: String = ""
    private var draftId: Long? = null

    // Voice recording state (Compose-visible).
    private var micGranted by mutableStateOf(false)
    private var isRecording by mutableStateOf(false)
    private var recorder: VoiceRecorder? = null
    private var voiceStatus by mutableStateOf("")
    // A stopped recording waiting for the save choice (Settings "ask every
    // time", or the default while it loads). Dismissing the dialog keeps the
    // audio queued for later - never dropped.
    private var pendingVoiceFile by mutableStateOf<File?>(null)
    private var transcriptionReady by mutableStateOf(false)
    // Tags with a routing rule: the "Saved" pill names a tag only if it routes.
    private var routedTags by mutableStateOf(emptySet<String>())

    // True when this launch only forwarded to the notes list: nothing to save.
    private var forwarded = false
    // Bumped to refocus the editor (and raise the keyboard) on New note.
    private var focusToken by mutableStateOf(0)

    // Stylus barrel button held down → ink canvas erases instead of draws.
    private val stylusTracker = StylusButtonTracker()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureWindow()
        // Foreground activity: an FGS start is always allowed here. Restores
        // the lock-screen notification if the process was created in the
        // background earlier (tile binding / widget update) and the start was
        // refused there.
        CaptureForegroundService.start(this)
        SyncWorker.schedulePeriodic(this)

        // "Open app to: Notes": a launcher tap shows the notes list instead.
        // Widget, tile, notification and lock screen open QuickCaptureActivity
        // and are not affected.
        DevicePrefs.load(this)
        val launcher = intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        if (AppearancePrefs.shouldOpenNotes(
                openAppTo = DevicePrefs.openAppTo,
                isLauncherIntent = launcher,
                restoring = savedInstanceState != null,
                fromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0,
                explicitCapture = intent.getBooleanExtra(EXTRA_NEW_NOTE, false),
            )
        ) {
            forwarded = true
            startActivity(Intent(this, OutboxActivity::class.java).putExtra(OutboxActivity.EXTRA_AS_HOME, true))
            overridePendingTransition(0, 0)
            finish()
            return
        }
        requestNotificationPermissionIfNeeded()
        refreshMicPermission()

        // Restore the auto-saved draft (if any) before composition so the
        // editor opens with it. The query is tiny and app-private.
        val draft = runBlocking { withContext(Dispatchers.IO) { NoteRepository.latestDraft(applicationContext) } }
        draftId = draft?.id
        editorText = draft?.data.orEmpty()

        setContent {
            OffnoteAppTheme {
                CaptureScreen(
                    // Delivery status lives in Settings, Delivery log now.
                    focusToken = focusToken,
                    isTagRouted = { it in routedTags },
                    initialText = editorText,
                    onTextChange = { editorText = it },
                    onSave = { text ->
                        lifecycleScope.launch {
                            NoteRepository.save(applicationContext, text, source = "android_app")
                            // The draft (if any) was promoted to a real note.
                            draftId?.let { NoteRepository.clearDraft(applicationContext, it) }
                            draftId = null
                            editorText = ""
                        }
                        true
                    },
                    onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
                    onOutbox = {
                        // Opened from the list (Open app to: Notes): go back to
                        // it rather than stack another.
                        if (!isTaskRoot) finish()
                        else startActivity(Intent(this, OutboxActivity::class.java))
                    },
                    onSearch = {
                        startActivity(
                            Intent(this, OutboxActivity::class.java).putExtra(OutboxActivity.EXTRA_FOCUS_SEARCH, true),
                        )
                    },
                    status = voiceStatus,
                    // Voice mode
                    micPermissionGranted = micGranted,
                    onRequestMicPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else micGranted = true
                    },
                    onVoiceStart = { startRecording() },
                    onVoiceStop = { stopRecordingToPending() },
                    onVoiceCancel = {
                        lifecycleScope.launch(Dispatchers.IO) { recorder?.cancel() }
                        recorder = null
                        isRecording = false
                        voiceStatus = ""
                    },
                    isRecording = isRecording,
                    amplitudeProvider = {
                        val r = recorder
                        if (r != null) {
                            r.pollAmplitude()
                            r.amplitude
                        } else 0f
                    },
                    // Ink mode
                    onInkDone = { page -> saveInkNote(page) },
                    stylusEraseDown = stylusTracker.eraseDown,
                )
                pendingVoiceFile?.let { file ->
                    VoiceSaveChoiceDialog(
                        serviceConfigured = transcriptionReady,
                        onChoice = { choice ->
                            pendingVoiceFile = null
                            lifecycleScope.launch {
                                val config = withContext(Dispatchers.IO) {
                                    ConfigStore.load(applicationContext)
                                }
                                saveVoiceNote(file, config, choice)
                            }
                        },
                    )
                }
            }
        }
    }

    /** singleTask: New note from the list returns here with the list cleared above. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_NEW_NOTE, false)) focusToken++
    }

    override fun onResume() {
        super.onResume()
        if (forwarded) return
        lifecycleScope.launch {
            // EncryptedSharedPreferences decrypts on read: keep it off the main thread.
            routedTags = withContext(Dispatchers.IO) { ConfigStore.load(applicationContext).routing.tags.keys }
        }
    }

    // ------------------------------------------------------------- voice

    private fun refreshMicPermission() {
        micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun startRecording() {
        if (isRecording) return
        voiceStatus = ""
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val config = ConfigStore.load(applicationContext)
                val r = VoiceRecorder(applicationContext)
                r.start(AudioQuality.fromName(config.transcription.audioQuality))
                recorder = r
                isRecording = true
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    voiceStatus = "Recording could not start: ${e.message ?: "unknown error"}"
                }
            }
        }
    }

    /**
     * Stop, then save per the transcription mode: "now" and "later" queue
     * the audio row as pending (transcription happens in [TranscribeWorker],
     * immediately for "now"), "never" keeps audio only, and "ask" raises the
     * save-choice dialog. Nothing here touches the network - capture never
     * waits on it.
     */
    private fun stopRecordingToPending() {
        val r = recorder
        recorder = null
        isRecording = false
        if (r == null) return

        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { r.stop() }.getOrNull()
            }
            if (file == null || !file.exists()) {
                voiceStatus = "The recording could not be saved."
                return@launch
            }
            val config = withContext(Dispatchers.IO) { ConfigStore.load(applicationContext) }
            when (config.transcription.defaultMode) {
                "now" -> saveVoiceNote(file, config, VoiceSaveChoice.NOW)
                "later" -> saveVoiceNote(file, config, VoiceSaveChoice.LATER)
                "never" -> saveVoiceNote(file, config, VoiceSaveChoice.NEVER)
                else -> {
                    transcriptionReady = config.transcription.enabled
                    pendingVoiceFile = file
                }
            }
        }
    }

    private fun saveVoiceNote(file: File, config: AppConfig, choice: VoiceSaveChoice) {
        lifecycleScope.launch {
            val transcribe = choice != VoiceSaveChoice.NEVER
            withContext(Dispatchers.IO) {
                NoteRepository.saveAttachment(
                    applicationContext, "voice",
                    VoiceRecorder.relativePath(applicationContext, file),
                    source = "android_app",
                    transcribeState = if (transcribe) "pending" else "none",
                )
                if (choice == VoiceSaveChoice.NOW) TranscribeWorker.enqueue(applicationContext)
            }
            voiceStatus = ""
            val message = when {
                !transcribe -> "Voice note saved"
                !config.transcription.enabled ->
                    "Voice note saved. Set up transcription to write down words."
                choice == VoiceSaveChoice.NOW -> "Voice note saved. Writing down words..."
                else -> "Voice note saved. Words will be written down later."
            }
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * A stopped recording left without a choice (for example the activity is
     * torn down while the dialog is open) is kept as pending, never dropped.
     * Runs synchronously: after onDestroy returns the process can be killed,
     * and an async write could be lost. The insert is local and tiny, so the
     * brief main-thread block beats an ANR-safe but losable write.
     */
    fun salvagePendingVoiceFile(source: String) {
        val file = pendingVoiceFile ?: return
        pendingVoiceFile = null
        if (!file.exists()) return
        runBlocking {
            withContext(Dispatchers.IO) {
                NoteRepository.saveAttachment(
                    applicationContext, "voice",
                    VoiceRecorder.relativePath(applicationContext, file),
                    source = source,
                    transcribeState = "pending",
                )
            }
        }
    }

    // --------------------------------------------------------------- ink

    private fun saveInkNote(page: InkPage) {
        lifecycleScope.launch {
            val relativePath = withContext(Dispatchers.IO) { InkRenderer.render(applicationContext, page) }
            // Ink pages have no text; routing falls back to the default
            // connection (or stays phone-only without one).
            withContext(Dispatchers.IO) {
                NoteRepository.saveAttachment(applicationContext, "ink", relativePath, source = "ink")
            }
            Toast.makeText(applicationContext, "Ink note saved", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Auto-save: runs when the screen stops being visible - minimized, put in
     * the background, or the screen locks. Runs synchronously on IO so the
     * row is committed to Room before returning; after onStop the process can
     * be killed at any time and an async write could be lost.
     */
    override fun onStop() {
        super.onStop()
        if (forwarded) return
        val previous = draftId
        draftId = runBlocking { withContext(Dispatchers.IO) { NoteRepository.persistDraft(applicationContext, editorText, previous) } }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (forwarded) return
        // Never leave a recorder holding the microphone after teardown.
        if (isRecording) {
            val r = recorder
            recorder = null
            isRecording = false
            lifecycleScope.launch(Dispatchers.IO) { r?.cancel() }
        }
        salvagePendingVoiceFile("android_app")
    }

    /**
     * Tracks the stylus barrel button. Contact events flow through
     * dispatchTouchEvent; hover and button-press/release flow through
     * dispatchGenericMotionEvent. Only stylus-tool events with a stylus
     * button bit count — finger touches never match.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        stylusTracker.update(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        stylusTracker.update(ev)
        return super.dispatchGenericMotionEvent(ev)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
