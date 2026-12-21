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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.offnote.shared.CaptureScreen
import com.offnote.shared.InkPage
import com.offnote.shared.settings.AppearancePrefs
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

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
    private val voice by lazy { VoiceCapture(this, "android_app") }
    private var voiceBusy by mutableStateOf(false)
    private var voiceStatus by mutableStateOf("")
    private var inkPage: InkPage? = null
    private var inkRevision by mutableStateOf(0)
    private var inkWrite by mutableStateOf<Deferred<Result<Unit>>?>(null)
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
                val time by produceState(initialValue = "") {
                    while (true) {
                        val now = java.util.Date()
                        val day = java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale.getDefault()).format(now)
                        val clock = android.text.format.DateFormat.getTimeFormat(this@MainActivity).format(now)
                        value = "$day  ·  $clock"
                        delay(60_000L - now.time % 60_000L)
                    }
                }
                CaptureScreen(
                    dateLabel = time,
                    // Delivery status lives in Settings, Delivery log now.
                    focusToken = focusToken,
                    isTagRouted = { it in routedTags },
                    initialText = editorText,
                    onTextChange = { editorText = it },
                    onSave = ::saveText,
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
                    onVoiceStop = { stopRecording() },
                    isRecording = isRecording,
                    captureBusy = voiceBusy || inkWrite != null,
                    amplitudeProvider = voice::amplitude,
                    // Ink mode
                    onInkChange = { inkPage = it },
                    onInkDone = { page -> inkPage = page; saveInkNote() },
                    onInkClose = { saveInkNote() },
                    inkRevision = inkRevision,
                    stylusEraseDown = stylusTracker.eraseDown,
                )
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

    private fun saveText(text: String): Boolean {
        val previousDraft = draftId
        val result = runBlocking {
            withContext(Dispatchers.IO) {
                runCatching { NoteRepository.save(applicationContext, text, "android_app", previousDraft) }
            }
        }
        if (result.isFailure) {
            voiceStatus = "The note could not be saved."
            return false
        }
        draftId = null
        editorText = ""
        voiceStatus = ""
        return true
    }

    private fun refreshMicPermission() {
        micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun startRecording() {
        if (voice.active) return
        voiceStatus = ""
        voiceBusy = true
        lifecycleScope.launch {
            val result = voice.start()
            if (!voiceBusy || isFinishing) return@launch
            voiceBusy = false
            isRecording = result.isSuccess
            if (result.isFailure) voiceStatus = "Recording could not start. Check microphone access and try again."
        }
    }

    private fun stopRecording() {
        val write = voice.finish() ?: return
        isRecording = false
        voiceBusy = true
        lifecycleScope.launch { showVoiceResult(write, write.await()) }
    }

    private fun showVoiceResult(write: Deferred<*>, result: Result<*>) {
        if (!voice.reset(write)) return
        isRecording = false
        voiceBusy = false
        voiceStatus = if (result.isFailure) "Capture could not be saved." else ""
        val message = if (result.isSuccess) "Voice note saved" else voiceStatus
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    // --------------------------------------------------------------- ink

    private fun saveInkNote() {
        val write = beginInkSave() ?: return
        lifecycleScope.launch { completeInkSave(write, write.await()) }
    }

    private fun beginInkSave(): Deferred<Result<Unit>>? {
        inkWrite?.let { return it }
        val page = inkPage ?: return null
        val app = applicationContext
        return captureWrites.async { runCatching { saveInk(app, page) } }.also { inkWrite = it }
    }

    private fun completeInkSave(write: Deferred<Result<Unit>>, result: Result<Unit>) {
        if (inkWrite !== write) return
        inkWrite = null
        if (result.isSuccess) {
            inkPage = null
            inkRevision++
            Toast.makeText(applicationContext, "Ink note saved", Toast.LENGTH_SHORT).show()
        } else {
            voiceStatus = "Drawing could not be saved."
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
        beginInkSave()?.let { write -> completeInkSave(write, runBlocking { write.await() }) }
        voice.finish()?.let { write -> showVoiceResult(write, runBlocking { write.await() }) }
        val previous = draftId
        draftId = runBlocking { withContext(Dispatchers.IO) { NoteRepository.persistDraft(applicationContext, editorText, previous) } }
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
