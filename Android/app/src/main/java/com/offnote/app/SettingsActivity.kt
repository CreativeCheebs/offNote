package com.offnote.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.offnote.shared.ImportConfirmDialog
import com.offnote.shared.OffnoteTheme
import com.offnote.shared.SettingsErrorScreen
import com.offnote.shared.SettingsScreen
import com.offnote.shared.UiSync
import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.SettingsYaml
import com.offnote.shared.settings.UiConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SettingsActivity : ComponentActivity() {

    private var initialState by mutableStateOf<SettingsState?>(null)
    private var unreadableError by mutableStateOf<String?>(null)
    private var testRunning by mutableStateOf(false)
    private var testStatus by mutableStateOf<String?>(null)
    private var editorDirty = false
    /**
     * Bumped whenever a QR scan or file import replaces the editor content
     * (so the new content counts as unsaved edits), and whenever the system
     * back button/gesture fires while dirty (so the shared screen raises
     * the discard dialog - system back can't be intercepted from shared UI).
     */
    private var importRevision by mutableStateOf(0)
    private var discardRequest by mutableStateOf(0)

    /** A scanned config waiting for the user to confirm its endpoint changes. */
    private var pendingQr by mutableStateOf<Pair<SettingsState, List<String>>?>(null)

    /** Sync account line shown in Settings; token itself never enters Compose state. */
    private var syncUi by mutableStateOf(UiSync())

    /** Pairing from a v2 QR code, redeemed when the import is confirmed. */
    private var pendingPair by mutableStateOf<Pair<String, String>?>(null)

    /** Redeems a confirmed QR pairing code for this phone's sync token. */
    private fun redeemPendingPairing() {
        val (url, code) = pendingPair ?: return
        pendingPair = null
        syncUi = syncUi.copy(status = "Pairing this phone…")
        lifecycleScope.launch {
            try {
                val (username, token) = withContext(Dispatchers.IO) {
                    SyncRepository().redeem(url, code, "android-" + Build.MODEL)
                }
                SyncStore.save(this@SettingsActivity, SyncAccount(url, username, token, ""))
                refreshSyncUi("Paired. Syncing now.")
                SyncWorker.kick(this@SettingsActivity)
            } catch (e: SyncStore.AccountMismatchException) {
                refreshSyncUi("These notes are already linked to another sync account.")
            } catch (e: Exception) {
                refreshSyncUi("Pairing failed: the code is used, expired, or unreachable.")
            }
        }
    }

    private val importConfig =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@registerForActivityResult
            importFrom(uri)
        }

    private val exportConfig =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/yaml")) { uri ->
            uri ?: return@registerForActivityResult
            exportTo(uri)
        }

    private val scanQr =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val text = result.data?.getStringExtra(QrScanActivity.EXTRA_TEXT)
                ?: return@registerForActivityResult
            applyQrText(text)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Shows tokens and keys: keep it out of Recents thumbnails.
        secureWindow()

        // Desktop rule: never open the editor on an unreadable config -
        // saving would replace it with an empty one. Show the parse error
        // and stop instead.
        val loaded = try {
            ConfigStore.load(this)
        } catch (e: Exception) {
            null
        }
        if (loaded == null) {
            unreadableError = "The stored config could not be read, so editing is disabled."
        } else {
            initialState = loaded.toSettingsState()
        }
        refreshSyncUi()

        // System back with unsaved edits asks first (same dialog as the
        // top-bar arrow); with a clean editor it just leaves.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (editorDirty) discardRequest++ else finish()
                }
            },
        )

        setContent {
            OffnoteTheme {
                val error = unreadableError
                if (error != null) {
                    SettingsErrorScreen(message = error, onClose = { finish() })
                } else {
                    SettingsScreen(
                        initial = initialState!!,
                        testStatus = testStatus,
                        testRunning = testRunning,
                        onSave = { state -> save(state) },
                        onTestNote = { connection -> sendTestNote(connection) },
                        onImportYaml = { importConfig.launch(arrayOf("*/*")) },
                        onExportYaml = { yaml -> exportConfig.launch("offnote-config.yaml") },
                        onScanQr = { scanQr.launch(Intent(this, QrScanActivity::class.java)) },
                        onBack = { finish() },
                        onDirtyChange = { editorDirty = it },
                        importRevision = importRevision,
                        discardRequest = discardRequest,
                        onLockscreenCheck = { checkCaptureNotification() },
                        sync = syncUi,
                        onSyncSignIn = { url, user, pass -> signInToSync(url, user, pass) },
                        onSyncSignOut = { signOutOfSync() },
                        onAbout = { startActivity(Intent(this, AboutActivity::class.java)) },
                        // Release builds ship a network policy without cleartext.
                        cleartextBlocked = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0,
                    )
                    pendingQr?.let { (scanned, changes) ->
                        ImportConfirmDialog(
                            changes = changes,
                            onConfirm = {
                                pendingQr = null
                                initialState = scanned
                                testStatus = null
                                // Marks the scanned content as unsaved edits
                                // so Save enables (see SettingsScreen).
                                importRevision++
                                redeemPendingPairing()
                                Toast.makeText(this, "Code scanned. Press Save to apply.", Toast.LENGTH_LONG).show()
                            },
                            onCancel = { pendingQr = null; pendingPair = null },
                        )
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------- save

    private fun save(state: SettingsState) {
        try {
            // The composer keeps field names exact and round-trips `shortcuts`,
            // so the file stays compatible with the desktop client.
            ConfigStore.saveRawYaml(this, SettingsYaml.compose(state))
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    // The endpoint may just have been fixed: failed rows go
                    // back to pending so the enqueue below retries them.
                    NoteDatabase.get(applicationContext).noteDao().resetFailedTranscriptions()
                }
                // A newly added transcription service starts writing down
                // past recordings; otherwise the worker no-ops.
                TranscribeWorker.enqueue(this@SettingsActivity)
            }
            Toast.makeText(this, "Saved and applied.", Toast.LENGTH_SHORT).show()
        } catch (e: ConfigStore.UnsupportedVersionException) {
            // Version text only; no config values.
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            // Never echo values (tokens must not leak into messages).
            Toast.makeText(this, "The config could not be saved.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Reports whether the lockscreen capture notification is up. Re-posts
     * it so a missing notification comes back; a disabled channel needs
     * the system settings instead.
     */
    private fun checkCaptureNotification(): String {
        val enabled = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        if (!enabled) {
            return "Notifications are turned off for Offnote, so the lockscreen capture is unavailable. Turn them on in the system settings."
        }
        QuickCaptureNotification.refresh(this)
        return "The capture notification is on. Pull down the shade on the lock screen and reply to it to save a note."
    }

    // ------------------------------------------------------------ sync

    private fun refreshSyncUi(status: String = "") {
        val account = SyncStore.load(this)
        syncUi = UiSync(
            serverUrl = account.serverUrl,
            username = account.username,
            signedIn = account.signedIn,
            status = status,
        )
    }

    private fun signInToSync(url: String, username: String, password: String) {
        val server = url.trim().trimEnd('/')
        if (server.isEmpty() || username.isBlank() || password.isEmpty()) return
        syncUi = syncUi.copy(status = "Signing in…")
        lifecycleScope.launch {
            try {
                val token = withContext(Dispatchers.IO) {
                    SyncRepository().signIn(server, username.trim(), password, "android-" + Build.MODEL)
                }
                SyncStore.save(this@SettingsActivity, SyncAccount(server, username.trim(), token, ""))
                refreshSyncUi("Signed in. Syncing now.")
                SyncWorker.kick(this@SettingsActivity)
            } catch (e: SyncStore.AccountMismatchException) {
                refreshSyncUi("These notes are already linked to another sync account.")
            } catch (e: SyncRepository.SyncAuthException) {
                refreshSyncUi("That did not work. Check the URL, name and password.")
            } catch (e: Exception) {
                refreshSyncUi("Could not reach the server. Check the URL and connection.")
            }
        }
    }

    private fun signOutOfSync() {
        SyncStore.clear(this)
        refreshSyncUi("Signed out. Notes already synced stay on the server.")
    }

    // ----------------------------------------------------- import/export

    private fun importFrom(uri: Uri) {
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } catch (e: Exception) {
                    null
                }
            }
            if (bytes == null) {
                Toast.makeText(this@SettingsActivity, "Nothing was selected.", Toast.LENGTH_LONG).show()
                return@launch
            }
            applyYamlBytes(bytes, "The config could not be read.") { state ->
                initialState = state
                testStatus = null
                // Marks the imported content as unsaved edits (see above).
                importRevision++
            }
        }
    }

    // QR phone login: unwrap the scanned code, then validate exactly like a
    // file import. A bad scan never becomes the active config; a good one
    // first shows which sidecar/transcription addresses it changes and needs
    // confirmation, and nothing is saved until the user presses Save.
    private fun applyQrText(text: String) {
        when (val decoded = QrLogin.decode(text)) {
            is QrLogin.Decode.Ok -> applyYamlBytes(
                decoded.yaml.toByteArray(Charsets.UTF_8),
                "The QR code could not be read.",
            ) { scanned ->
                lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { ConfigStore.load(applicationContext).toSettingsState() }.getOrNull()
                    } ?: SettingsState()
                    val changes = SettingsLogic.endpointChanges(saved, scanned, editorDirty).toMutableList()
                    if (decoded.pairUrl != null && decoded.pairCode != null) {
                        pendingPair = decoded.pairUrl to decoded.pairCode
                        changes.add("Pair this phone with the server at ${decoded.pairUrl} for sync.")
                    }
                    pendingQr = scanned to changes
                }
            }
            is QrLogin.Decode.Error -> Toast.makeText(
                this@SettingsActivity,
                decoded.message,
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun applyYamlBytes(bytes: ByteArray, failureMessage: String, onValid: (SettingsState) -> Unit) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    if (bytes.size > ConfigStore.MAX_CONFIG_BYTES) {
                        return@withContext "Config is too large (limit 1 MB)."
                    }
                    val text = ConfigStore.sanitize(bytes.decodeToString())
                    // Validate before touching the editor: a bad import must
                    // never become the active config.
                    val state = ConfigStore.parse(text).toSettingsState()
                    // The API key and audio go to this URL: refuse http on
                    // import, not only in the editor.
                    SettingsLogic.transcriptionUrlError(state.transcription.baseUrl)?.let { return@withContext it }
                    state
                } catch (e: Exception) {
                    null
                }
            }
            when (result) {
                is SettingsState -> onValid(result)
                is String -> Toast.makeText(this@SettingsActivity, result, Toast.LENGTH_LONG).show()
                else -> Toast.makeText(this@SettingsActivity, failureMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun exportTo(uri: Uri) {
        val yaml = SettingsYaml.compose(initialState ?: SettingsState())
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { it.write(yaml.toByteArray(Charsets.UTF_8)) }
                }
                Toast.makeText(this@SettingsActivity, "Config exported.", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "The config could not be exported.", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------------------------------------------------------- test note

    private fun sendTestNote(connection: UiConnection) {
        testRunning = true
        testStatus = "Sending…"
        lifecycleScope.launch {
            val failure = withContext(Dispatchers.IO) {
                val now = nowIso()
                // Desktop behavior: the real delivery runs, with the text
                // "testing - <UTC ISO time>".
                NoteDelivery.deliver(this@SettingsActivity, connection.toModel(), "testing - $now", now)
            }
            testRunning = false
            testStatus = if (failure == null) {
                "Sent a test note. Check the destination."
            } else {
                // Error text is the status/reason only - never a token.
                "Test note failed: ${failure.message ?: "unknown error"}"
            }
        }
    }

    private fun nowIso(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}
