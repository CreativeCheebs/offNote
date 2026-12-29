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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.offnote.shared.ImportConfirmDialog
import com.offnote.shared.SettingsErrorScreen
import com.offnote.shared.SettingsScreen
import com.offnote.shared.ShareSettingsDialog
import com.offnote.shared.SignInConfirmDialog
import com.offnote.shared.UiAppearance
import com.offnote.shared.UiSync
import com.offnote.shared.settings.AppearancePrefs
import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.SettingsYaml
import com.offnote.shared.settings.UiConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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

    /** The scanned config came from an old OFFNOTE2 code (its pairing is ignored). */
    private var oldPairingQr = false

    /** A scanned small sign-in code waiting for "Sign in to <host>?". */
    private var pendingSignIn by mutableStateOf<QrLogin.Decode.SignIn?>(null)

    /** Bumped when account settings replaced the saved config (editor reloads). */
    private var reloadRevision by mutableStateOf(0)

    /** Account-settings revision the editor content is based on. */
    private var editorRevision = 0L

    /** Asks before this phone's settings fill an empty account. */
    private var askShare by mutableStateOf(false)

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

    private val exportNotes =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            uri ?: return@registerForActivityResult
            exportNotesTo(uri)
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
            unreadableError = "Your saved settings could not be read, so editing is turned off."
        } else {
            initialState = loaded.toSettingsState()
        }
        refreshSyncUi(if (DevicePrefs.takeStorageFullNotice(this)) "Your server's storage for recordings is full." else "")
        editorRevision = SyncStore.load(this).configRevision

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

        DevicePrefs.load(this)
        val failedCount = NoteDatabase.get(applicationContext).noteDao().failedCount()
        setContent {
            val failed by failedCount.collectAsState(initial = 0)
            OffnoteAppTheme {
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
                        onTestTranscription = { t, done ->
                            lifecycleScope.launch {
                                val msg = withContext(Dispatchers.IO) {
                                    Transcriber.testConnection(t.baseUrl, t.apiKey, t.model)
                                }
                                done(msg)
                            }
                        },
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
                        syncAudio = DevicePrefs.syncAudioState,
                        onSyncAudioChange = { on ->
                            DevicePrefs.setSyncAudio(this, on)
                            // Turning it on uploads recordings made while it was off.
                            if (on) SyncWorker.kick(this)
                        },
                        reloadRevision = reloadRevision,
                        onAbout = { startActivity(Intent(this, AboutActivity::class.java)) },
                        // Device preferences: saved at once, never in the config.
                        appearance = UiAppearance(
                            theme = DevicePrefs.theme,
                            openAppTo = DevicePrefs.openAppTo,
                            themeOptions = AppearancePrefs.themeOptions(Build.VERSION.SDK_INT),
                            readingOptions = DevicePrefs.readingOptions,
                        ),
                        onThemeChange = { DevicePrefs.setTheme(this, it) },
                        onReadingOptionsChange = { DevicePrefs.setReadingOptions(this, it) },
                        onOpenAppToChange = { DevicePrefs.setOpenAppTo(this, it) },
                        onDeliveryLog = { startActivity(Intent(this, DeliveryLogActivity::class.java)) },
                        onExportNotes = {
                            exportNotes.launch("offnote-export-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".sqlite")
                        },
                        deliveryLogHint = when (failed) {
                            0 -> ""
                            1 -> "1 note not sent yet."
                            else -> "$failed notes not sent yet."
                        },
                        // Release builds ship a network policy without cleartext.
                        cleartextBlocked = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0,
                    )
                    pendingSignIn?.let { code ->
                        SignInConfirmDialog(
                            origin = originOf(code.server),
                            onConfirm = {
                                pendingSignIn = null
                                signInWithCode(code.server, code.code)
                            },
                            onCancel = { pendingSignIn = null },
                        )
                    }
                    if (askShare) {
                        ShareSettingsDialog(
                            onShare = { askShare = false; shareWithAccount() },
                            onNotNow = {
                                askShare = false
                                refreshSyncUi("Signed in. This phone's settings stay on this phone for now.")
                            },
                        )
                    }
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
                                Toast.makeText(this, if (oldPairingQr) OLD_QR_MESSAGE else "Code scanned. Press Save to apply.", Toast.LENGTH_LONG).show()
                            },
                            onCancel = { pendingQr = null },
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
            if (SyncStore.load(this).signedIn) {
                shareSavedSettings()
            } else {
                Toast.makeText(this, "Saved and applied.", Toast.LENGTH_SHORT).show()
            }
        } catch (e: ConfigStore.UnsupportedVersionException) {
            // Version text only; no config values.
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            // Never echo values (tokens must not leak into messages).
            Toast.makeText(this, "The settings could not be saved.", Toast.LENGTH_LONG).show()
        }
    }

    /** Sends a Save to the account; a change made on another device wins. */
    private fun shareSavedSettings() {
        lifecycleScope.launch {
            when (AccountSettings.pushLocal(applicationContext, editorRevision)) {
                AccountSettings.SaveOutcome.Saved -> {
                    editorRevision = withContext(Dispatchers.IO) { SyncStore.load(applicationContext).configRevision }
                    Toast.makeText(this@SettingsActivity, "Saved and applied.", Toast.LENGTH_SHORT).show()
                }
                AccountSettings.SaveOutcome.Replaced -> {
                    reloadEditor()
                    Toast.makeText(
                        this@SettingsActivity,
                        "Settings were changed on another device, so this phone now uses those.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                AccountSettings.SaveOutcome.NeedsConsent -> {
                    Toast.makeText(this@SettingsActivity, "Saved and applied.", Toast.LENGTH_SHORT).show()
                    askShare = true
                }
                AccountSettings.SaveOutcome.Later -> Toast.makeText(
                    this@SettingsActivity,
                    "Saved on this phone. Your other devices get it at the next sync.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** Shows the saved config again after account settings replaced it. */
    private suspend fun reloadEditor() {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { ConfigStore.load(applicationContext).toSettingsState() }.getOrNull()
        } ?: return
        editorRevision = withContext(Dispatchers.IO) { SyncStore.load(applicationContext).configRevision }
        initialState = loaded
        testStatus = null
        reloadRevision++
    }

    /** Pulls the account's settings right after sign-in (or seeds an empty account). */
    private suspend fun linkAccountSettings(): AccountSettings.Link = try {
        AccountSettings.afterSignIn(applicationContext).also {
            if (it == AccountSettings.Link.ADOPTED) reloadEditor()
            else editorRevision = withContext(Dispatchers.IO) { SyncStore.load(applicationContext).configRevision }
        }
    } catch (e: Exception) {
        // Older server or offline: the next sync tries again.
        AccountSettings.Link.UNCHANGED
    }

    /** Status line after sign-in; an empty account asks before sharing. */
    private fun afterLink(link: AccountSettings.Link) {
        when (link) {
            AccountSettings.Link.ADOPTED -> refreshSyncUi("Signed in. This phone now uses your account's settings.")
            AccountSettings.Link.ACCOUNT_EMPTY -> { refreshSyncUi("Signed in. Syncing now."); askShare = true }
            AccountSettings.Link.UNCHANGED -> refreshSyncUi("Signed in. Syncing now.")
        }
    }

    /** Small QR code: redeem the single-use code, then take the account's settings. */
    private fun signInWithCode(server: String, code: String) {
        syncUi = syncUi.copy(status = "Signing in…")
        lifecycleScope.launch {
            try {
                val (username, token) = withContext(Dispatchers.IO) {
                    SyncRepository().redeem(server, code, "android")
                }
                try {
                    withContext(Dispatchers.IO) {
                        SyncStore.save(this@SettingsActivity, SyncAccount(server, username, token, ""))
                    }
                } catch (e: SyncStore.AccountMismatchException) {
                    refuseOtherAccount(server, token)
                    return@launch
                }
                refreshSyncUi("Signed in. Getting your settings…")
                afterLink(linkAccountSettings())
                SyncWorker.kick(this@SettingsActivity)
            } catch (e: SyncRepository.SyncAuthException) {
                refreshSyncUi("That code did not work. It may have been used or expired. Make a new one and scan again.")
            } catch (e: Exception) {
                refreshSyncUi("Could not reach the server. Check the connection and try again.")
            }
        }
    }

    /** scheme://host[:port] of a server address, shown before signing in. */
    private fun originOf(server: String): String = runCatching {
        val u = java.net.URI(server)
        u.scheme + "://" + u.host + (if (u.port >= 0) ":${u.port}" else "")
    }.getOrDefault(server)

    /** The person chose Share: fill the empty account with this phone's settings. */
    private fun shareWithAccount() {
        lifecycleScope.launch {
            when (AccountSettings.share(applicationContext)) {
                AccountSettings.SaveOutcome.Replaced -> {
                    reloadEditor()
                    refreshSyncUi("Settings were changed on another device, so this phone now uses those.")
                }
                AccountSettings.SaveOutcome.Later -> refreshSyncUi("Saved on this phone. Your account gets these settings at the next sync.")
                else -> {
                    editorRevision = withContext(Dispatchers.IO) { SyncStore.load(applicationContext).configRevision }
                    refreshSyncUi("Signed in. Your account now has this phone's settings.")
                }
            }
        }
    }

    /** Gives back a token that cannot be used here, then reports the mismatch. */
    private suspend fun refuseOtherAccount(server: String, token: String) {
        withContext(Dispatchers.IO) { SyncRepository().revokeSelf(server, token) }
        refreshSyncUi(MISMATCH_MESSAGE)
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
                try {
                    SyncStore.save(this@SettingsActivity, SyncAccount(server, username.trim(), token, ""))
                } catch (e: SyncStore.AccountMismatchException) {
                    refuseOtherAccount(server, token)
                    return@launch
                }
                refreshSyncUi("Signed in. Getting your settings…")
                afterLink(linkAccountSettings())
                SyncWorker.kick(this@SettingsActivity)
            } catch (e: SyncRepository.SyncAuthException) {
                refreshSyncUi("That did not work. Check the URL, name and password.")
            } catch (e: Exception) {
                refreshSyncUi("Could not reach the server. Check the URL and connection.")
            }
        }
    }

    private fun signOutOfSync() {
        SyncStore.clear(this)
        editorRevision = 0L
        // Recordings and drawings fetched from the account leave with it.
        File(cacheDir, "attachments").deleteRecursively()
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
            applyYamlBytes(bytes, "The settings could not be read.") { state ->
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
            is QrLogin.Decode.SignIn -> {
                if (SyncStore.load(this).signedIn) {
                    Toast.makeText(this, "This phone is already signed in. Sign out first to use another account.", Toast.LENGTH_LONG).show()
                } else {
                    pendingSignIn = decoded
                }
            }
            is QrLogin.Decode.Ok -> applyYamlBytes(
                decoded.yaml.toByteArray(Charsets.UTF_8),
                "The QR code could not be read.",
            ) { scanned ->
                lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { ConfigStore.load(applicationContext).toSettingsState() }.getOrNull()
                    } ?: SettingsState()
                    val changes = SettingsLogic.endpointChanges(saved, scanned, editorDirty).toMutableList()
                    // Old OFFNOTE2 codes: settings only. Their pairing code
                    // is ignored; signing in uses the new small code.
                    oldPairingQr = decoded.pairCode != null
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
                        return@withContext "That file is too large."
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
                Toast.makeText(this@SettingsActivity, "Settings saved to file.", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "The settings could not be saved to file.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun exportNotesTo(uri: Uri) {
        Toast.makeText(this, "Exporting notes…", Toast.LENGTH_SHORT).show()
        val app = applicationContext
        lifecycleScope.launch {
            val message = try {
                withContext(Dispatchers.IO) { NoteExporter.export(app, uri) }
            } catch (e: Exception) {
                // No note text or paths in the message.
                "The notes could not be exported."
            }
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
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

    private companion object {
        const val MISMATCH_MESSAGE = "This phone already has notes from a different account. Sign out first, or use that account."
        const val OLD_QR_MESSAGE = "Old QR: settings imported. To sign in, scan the new code from Settings > Sign in a phone."
    }
}
