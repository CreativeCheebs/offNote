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
import androidx.activity.compose.BackHandler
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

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
    private val voice by lazy { VoiceCapture(this, "android_lockscreen") }
    private var voiceStatus by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var editorText = ""
    private var inkPage: InkPage? = null
    private var closing: Deferred<CloseResult>? = null

    private class CloseResult(
        val text: Result<Unit>?,
        val ink: Result<Unit>?,
        val voice: Result<*>?,
    ) {
        val failed: Boolean get() = listOfNotNull(text, ink, voice).any { it.isFailure }
    }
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
        // Follows the in-app theme choice (System / Light / Dark), not only the system.
        val dark = DevicePrefs.isDark(this)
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
        val requestedMode = intent?.getStringExtra(EXTRA_START_MODE)
        val startMode = when (requestedMode) {
            "ink" -> "ink"
            "voice" -> if (savedInstanceState == null) "voice" else "text"
            else -> "text"
        }

        setContent {
            OffnoteAppTheme {
                BackHandler { closeCapture() }
                CaptureScreen(
                    onSave = {
                        closeCapture()
                        false // Show confirmation only after the local write.
                    },
                    onTextChange = { editorText = it },
                    onSettings = {},
                    onOutbox = {},
                    status = voiceStatus,
                    onDismiss = { closeCapture() },
                    micPermissionGranted = micGranted,
                    onRequestMicPermission = {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onVoiceStart = { startRecording() },
                    onVoiceStop = { closeCapture() },
                    isRecording = isRecording,
                    captureBusy = busy,
                    amplitudeProvider = voice::amplitude,
                    onInkDone = {
                        inkPage = it
                        closeCapture()
                    },
                    onInkChange = { inkPage = it },
                    stylusEraseDown = stylusTracker.eraseDown,
                    quickCapture = true,
                    showSettings = false,
                    showNotesButton = false,
                    showCloseWhenText = true,
                    textTitle = "Quick note",
                    bottomHint = "Your note is saved when you close. Unlock to see your notes.",
                    initialMode = startMode,
                    focusToken = if (requestedMode == "text") 1 else 0,
                    topInsetPx = statusBarTopPx,
                )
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
        if (voice.active || closing != null) return
        voiceStatus = ""
        busy = true
        lifecycleScope.launch {
            val result = voice.start()
            if (closing != null || isFinishing) return@launch
            busy = false
            isRecording = result.isSuccess
            if (result.isFailure) voiceStatus = "Recording could not start. Check microphone access and try again."
        }
    }

    private fun closeCapture() {
        val write = beginClose()
        if (write == null) {
            finish()
        } else {
            lifecycleScope.launch { completeClose(write, write.await()) }
        }
    }

    private fun beginClose(): Deferred<CloseResult>? {
        closing?.let { return it }
        val text = editorText.trim()
        val ink = inkPage
        val audio = voice.finish()
        if (text.isEmpty() && ink == null && audio == null) return null

        val app = applicationContext
        busy = true
        isRecording = false
        return captureWrites.async {
            val savedText = text.takeIf { it.isNotEmpty() }?.let {
                runCatching { NoteRepository.save(app, it, source = "android_lockscreen") }
            }
            val savedInk = ink?.let {
                runCatching { saveInk(app, it) }
            }
            val savedVoice = audio?.await()
            CloseResult(savedText, savedInk, savedVoice)
        }.also { closing = it }
    }

    private fun completeClose(write: Deferred<CloseResult>, result: CloseResult) {
        if (closing !== write) return
        voice.finish()?.let(voice::reset)
        if (result.text?.isSuccess == true) editorText = ""
        if (result.ink?.isSuccess == true) inkPage = null
        closing = null
        busy = false
        if (result.failed) {
            voiceStatus = "Capture could not be saved."
            Toast.makeText(applicationContext, voiceStatus, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(applicationContext, "Saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onStop() {
        super.onStop()
        val write = beginClose() ?: return
        // Commit locally before the background Activity can be reclaimed.
        completeClose(write, runBlocking { write.await() })
    }
}
