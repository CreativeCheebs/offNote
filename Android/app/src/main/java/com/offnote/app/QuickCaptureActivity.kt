package com.offnote.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.offnote.shared.CaptureScreen
import com.offnote.shared.InkPage
import com.offnote.shared.OffnoteTheme
import com.offnote.shared.VoiceSaveChoice
import com.offnote.shared.VoiceSaveChoiceDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lock-screen quick capture: the same capture surface as the app (text,
 * voice, ink) shown over the keyguard, full-screen and edge-to-edge. Ink
 * is stylus-only like in-app; voice asks for the microphone permission
 * the first time. There are no in-app-only affordances here (no Settings,
 * no Notes list) — after saving, the surface closes.
 */
class QuickCaptureActivity : ComponentActivity() {
    private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        voiceStatus = if (granted) "" else "Microphone permission is needed for voice notes."
    }

    private var micGranted by mutableStateOf(false)
    private var isRecording by mutableStateOf(false)
    private var recorder: VoiceRecorder? = null
    private var voiceStatus by mutableStateOf("")
    private var pendingVoiceFile by mutableStateOf<File?>(null)
    private var transcriptionReady by mutableStateOf(false)
    private val stylusTracker = StylusButtonTracker()

    /**
     * Status-bar height in px, read ignoring visibility: over the keyguard
     * the reported status-bar inset can be 0 while the bar is still drawn,
     * which put the top of the capture screen under the status bar.
     */
    private var statusBarTopPx by mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureWindow()
        // Foreground activity: an FGS start is always allowed here; keeps the
        // persistent notification alive when opened over the lock screen.
        CaptureForegroundService.start(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        // Full-screen and edge-to-edge: content draws under the system bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { v, insets ->
            val status = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars()).top
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout()).top
            val min = (24 * resources.displayMetrics.density).toInt()
            statusBarTopPx = maxOf(status, cutout, min)
            ViewCompat.onApplyWindowInsets(v, insets)
        }
        refreshMicPermission()
        // Notification "Voice" / "Ink" actions open straight in that mode.
        val startMode = intent?.getStringExtra(EXTRA_START_MODE) ?: "text"

        setContent {
            OffnoteTheme {
                CaptureScreen(
                    onSave = { text ->
                        lifecycleScope.launch {
                            NoteRepository.save(applicationContext, text, source = "android_lockscreen")
                            Toast.makeText(applicationContext, "Saved", Toast.LENGTH_SHORT).show()
                            finish()
                        }
                        true
                    },
                    onSettings = {},
                    onOutbox = {},
                    status = voiceStatus,
                    onDismiss = { cancelRecording(); finish() },
                    // Voice + ink are available here too.
                    micPermissionGranted = micGranted,
                    onRequestMicPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else micGranted = true
                    },
                    onVoiceStart = { startRecording() },
                    onVoiceStop = { stopRecordingToPending() },
                    onVoiceCancel = { cancelRecording() },
                    isRecording = isRecording,
                    amplitudeProvider = {
                        val r = recorder
                        if (r != null) {
                            r.pollAmplitude()
                            r.amplitude
                        } else 0f
                    },
                    onInkDone = { page -> saveInkNote(page) },
                    stylusEraseDown = stylusTracker.eraseDown,
                    // Lock screen: no Settings, no Notes list; a close button
                    // in text mode too; full screen is the default layout.
                    showSettings = false,
                    showNotesButton = false,
                    showCloseWhenText = true,
                    textTitle = "Quick note",
                    bottomHint = "Saving closes this. Unlock to see your notes.",
                    initialMode = startMode,
                    topInsetPx = statusBarTopPx,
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

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        stylusTracker.update(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        stylusTracker.update(ev)
        return super.dispatchGenericMotionEvent(ev)
    }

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

    private fun stopRecordingToPending() {
        val r = recorder
        recorder = null
        isRecording = false
        if (r == null) {
            finish()
            return
        }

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
                    source = "android_lockscreen",
                    transcribeState = if (transcribe) "pending" else "none",
                )
                if (choice == VoiceSaveChoice.NOW) TranscribeWorker.enqueue(applicationContext)
            }
            val message = when {
                !transcribe -> "Voice note saved"
                !config.transcription.enabled ->
                    "Voice note saved. Set up transcription to write down words."
                choice == VoiceSaveChoice.NOW -> "Voice note saved. Writing down words..."
                else -> "Voice note saved. Words will be written down later."
            }
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            // Quick capture: close the lock screen surface after saving.
            finish()
        }
    }

    private fun saveInkNote(page: InkPage) {
        lifecycleScope.launch {
            val relativePath = withContext(Dispatchers.IO) { InkRenderer.render(applicationContext, page) }
            withContext(Dispatchers.IO) {
                NoteRepository.saveAttachment(applicationContext, "ink", relativePath, source = "ink")
            }
            Toast.makeText(applicationContext, "Ink note saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun cancelRecording() {
        val r = recorder
        recorder = null
        isRecording = false
        voiceStatus = ""
        lifecycleScope.launch(Dispatchers.IO) { r?.cancel() }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isRecording) {
            val r = recorder
            recorder = null
            isRecording = false
            lifecycleScope.launch(Dispatchers.IO) { r?.cancel() }
        }
        // A stopped recording left without a choice is kept as pending.
        // Synchronous on purpose (see MainActivity): an async write could be
        // lost when the process dies right after onDestroy.
        val file = pendingVoiceFile
        pendingVoiceFile = null
        if (file != null && file.exists()) {
            runBlocking {
                withContext(Dispatchers.IO) {
                    NoteRepository.saveAttachment(
                        applicationContext, "voice",
                        VoiceRecorder.relativePath(applicationContext, file),
                        source = "android_lockscreen",
                        transcribeState = "pending",
                    )
                }
            }
        }
    }
}
