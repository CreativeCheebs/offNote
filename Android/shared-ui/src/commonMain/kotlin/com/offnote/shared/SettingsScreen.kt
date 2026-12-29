package com.offnote.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offnote.shared.settings.AppearancePrefs
import com.offnote.shared.settings.ConnectionTypes
import com.offnote.shared.settings.NoteSize
import com.offnote.shared.settings.NoteSpacing
import com.offnote.shared.settings.NoteTypeface
import com.offnote.shared.settings.ReadingOptions
import com.offnote.shared.settings.RecordingMode
import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.SettingsYaml
import com.offnote.shared.settings.UiConnection
import com.offnote.shared.settings.UiRule
import com.offnote.shared.settings.UiTranscription
import kotlinx.coroutines.delay

/**
 * Settings are grouped into Your phone and Capture & delivery. Config-backed
 * items (everything but Appearance) go through the Save/Discard flow; the
 * host validates/accepts via [onSave], runs the test note via [onTestNote]
 * and owns the YAML import/export pickers. Appearance is a device preference
 * the host saves at once through [onThemeChange] / [onOpenAppToChange].
 * Folder connections (markdown, obsidian, logseq) are filed by the PC, so
 * they are listed read-only and can only be removed here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    initial: SettingsState,
    testStatus: String?,
    testRunning: Boolean,
    onSave: (SettingsState) -> Unit,
    onTestNote: (UiConnection) -> Unit,
    onImportYaml: () -> Unit,
    onExportYaml: (String) -> Unit,
    onScanQr: () -> Unit,
    onBack: () -> Unit,
    onAbout: () -> Unit = {},
    /** True in builds whose network policy refuses plain http (release). */
    cleartextBlocked: Boolean = false,
    /** Reports whether the editor holds unsaved edits (used to warn before a QR import replaces them). */
    onDirtyChange: (Boolean) -> Unit = {},
    /**
     * Bumped by the host whenever a QR scan or file import replaces the
     * editor content. The editable state follows it, but the baseline stays
     * on the last saved config — so imported content always counts as
     * unsaved edits and Save enables. Without the split key, an import
     * would reset both and Save would stay grayed out.
     */
    importRevision: Int = 0,
    /**
     * Bumped by the host when the system back gesture/button fires while
     * there are unsaved edits. The screen raises the same discard dialog
     * as the top-bar arrow (system back can't be intercepted from shared
     * UI code, so the host forwards it here).
     */
    discardRequest: Int = 0,
    /**
     * Null when the host has no lockscreen capture to report on. Otherwise
     * tapping "Check capture notification" shows the returned line.
     */
    onLockscreenCheck: (() -> String)? = null,
    sync: UiSync = UiSync(),
    onSyncSignIn: (serverUrl: String, username: String, password: String) -> Unit = { _, _, _ -> },
    onSyncSignOut: () -> Unit = {},
    /** "Sync audio recordings" device preference; null hides it. */
    syncAudio: Boolean? = null,
    onSyncAudioChange: (Boolean) -> Unit = {},
    /**
     * Bumped by the host when the saved config was replaced from outside
     * the editor (account settings arrived). Resets both the editor and
     * its saved baseline, so the new settings do not count as edits.
     */
    reloadRevision: Int = 0,
    /** Null hides the Appearance group (hosts without device preferences). */
    appearance: UiAppearance? = null,
    onThemeChange: (String) -> Unit = {},
    onReadingOptionsChange: (ReadingOptions) -> Unit = {},
    onOpenAppToChange: (String) -> Unit = {},
    /** Null hides the Delivery log button. */
    onDeliveryLog: (() -> Unit)? = null,
    /** Null hides the Export notes button. The host opens the save-file picker. */
    onExportNotes: (() -> Unit)? = null,
    /** Short line under Delivery log, e.g. "2 notes not sent yet"; "" for the default. */
    deliveryLogHint: String = "",
    /**
     * Null hides the voice-to-text Test button. The host runs the check off
     * the main thread and calls back with one plain-language result line.
     */
    onTestTranscription: ((UiTranscription, (String) -> Unit) -> Unit)? = null,
) {
    var state by remember(initial, importRevision, reloadRevision) { mutableStateOf(initial) }
    // The baseline the editor is compared against: the last saved config
    // (updated on save), never the last import. Set once per editor
    // lifetime; imports must not touch it.
    var baseline by remember(reloadRevision) { mutableStateOf(initial) }
    var selectedIdx by remember(initial, importRevision) {
        mutableStateOf(SettingsLogic.firstEditableIndex(initial.connections))
    }
    var showToken by remember(initial, importRevision) { mutableStateOf(false) }
    var showApiKey by remember(initial, importRevision) { mutableStateOf(false) }
    var voiceTestRunning by remember { mutableStateOf(false) }
    var voiceTestResult by remember { mutableStateOf("") }
    var tryText by remember(initial, importRevision) { mutableStateOf("") }
    var savedTick by remember(initial, importRevision) { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<UiConnection?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var lockscreenStatus by remember(initial, importRevision) { mutableStateOf("") }
    var syncUrl by remember(sync) { mutableStateOf(sync.serverUrl) }
    var syncUser by remember(sync) { mutableStateOf(sync.username) }
    var syncPass by remember(sync) { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    // Open groups; collapsed by default so the page reads as a short list.
    var open by remember { mutableStateOf(emptySet<String>()) }
    fun toggle(id: String) { open = if (id in open) open - id else open + id }

    val dirty = state != baseline
    LaunchedEffect(dirty) { onDirtyChange(dirty) }
    LaunchedEffect(discardRequest) {
        if (discardRequest > 0 && dirty) confirmDiscard = true
    }
    val errors = SettingsLogic.validateConfig(state.connections, state.rules, state.default, state.transcription, state.configVersion)

    fun edit(transform: (SettingsState) -> SettingsState) {
        state = transform(state)
        savedTick = false
    }

    fun saveNow() {
        onSave(state)
        baseline = state
        savedTick = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "Settings",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (dirty) {
                            Text(
                                "Unsaved changes",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (dirty) confirmDiscard = true else onBack() }) {
                        Icon(SettingsIcons.Back, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                item(key = "your-phone") { SettingsGroup("Your phone") }

                item(key = "account") {
                    SettingsSection(
                        title = "Account & sync",
                        icon = SettingsIcons.Person,
                        helper = if (sync.signedIn) "Signed in as ${sync.username}" else "Sign in to sync across devices",
                        expanded = "account" in open,
                        onToggle = { toggle("account") },
                    ) {
                        if (sync.signedIn) {
                            Text(
                                "Signed in as ${sync.username} on ${sync.serverUrl}.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            HelperText("Web, desktop and phone all use the same account.")
                            if (syncAudio != null) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Sync audio recordings", style = MaterialTheme.typography.bodyMedium)
                                        HelperText(
                                            if (syncAudio) "Voice notes can be played on your other devices."
                                            else "Recordings stay on this phone. Their words still sync.",
                                        )
                                    }
                                    Switch(
                                        checked = syncAudio,
                                        onCheckedChange = onSyncAudioChange,
                                        modifier = Modifier.semantics { contentDescription = "Sync audio recordings" },
                                    )
                                }
                            }
                            if (sync.status.isNotBlank()) {
                                Text(
                                    sync.status,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = onSyncSignOut,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = CircleShape,
                            ) { Text("Sign out of this phone") }
                        } else {
                            Button(
                                onClick = onScanQr,
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = CircleShape,
                            ) { Text("Scan QR to sign in", style = MaterialTheme.typography.labelLarge) }
                            HelperText("On the website or your PC, open Settings and choose Sign in a phone, then scan the code.")
                            TextButton(
                                onClick = { showPassword = !showPassword },
                                modifier = Modifier.fillMaxWidth().semantics {
                                    stateDescription = if (showPassword) "expanded" else "collapsed"
                                },
                            ) {
                                Text("Use a password instead", modifier = Modifier.weight(1f))
                                Icon(
                                    if (showPassword) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = null,
                                )
                            }
                            if (showPassword) {
                                HelperText("Your password is used once and is not kept. The phone keeps only a key.")
                                OutlinedTextField(
                                    value = syncUrl,
                                    onValueChange = { syncUrl = it.trim() },
                                    label = { Text("Server address") },
                                    placeholder = { Text("https://notes.example.com") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = syncUser,
                                    onValueChange = { syncUser = it.trim() },
                                    label = { Text("Username") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = syncPass,
                                    onValueChange = { syncPass = it },
                                    label = { Text("Password") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedButton(
                                    onClick = { onSyncSignIn(syncUrl, syncUser, syncPass) },
                                    enabled = syncUrl.isNotBlank() && syncUser.isNotBlank() && syncPass.isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth().height(44.dp),
                                    shape = CircleShape,
                                ) { Text("Sign in") }
                            }
                            if (sync.status.isNotBlank()) {
                                Text(
                                    sync.status,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Saved on this phone straight away; not part of the config.
                if (appearance != null) {
                    item(key = "appearance") {
                        SettingsSection(
                            title = "Appearance",
                            icon = SettingsIcons.Theme,
                            helper = "${AppearancePrefs.themeLabel(appearance.theme)} theme · Opens to ${AppearancePrefs.openAppToLabel(appearance.openAppTo)}",
                            expanded = "appearance" in open,
                            onToggle = { toggle("appearance") },
                        ) {
                            DropdownField(
                                label = "Theme",
                                value = AppearancePrefs.themeLabel(appearance.theme),
                                options = appearance.themeOptions,
                                labelOf = { AppearancePrefs.themeLabel(it) },
                                onSelect = onThemeChange,
                            )
                            appearance.readingOptions?.let { options ->
                                ReadingPreferences(options, onReadingOptionsChange)
                            }
                            if (appearance.theme == AppearancePrefs.THEME_WALLPAPER) {
                                HelperText("Wallpaper colours take their tones from your phone's wallpaper.")
                            } else if (appearance.readingOptions == null) {
                                HelperText("Choose Paper, Sage or Night to adjust how your notes look.")
                            }
                            DropdownField(
                                label = "Open app to",
                                value = AppearancePrefs.openAppToLabel(appearance.openAppTo),
                                options = AppearancePrefs.OPEN_TARGETS,
                                labelOf = { AppearancePrefs.openAppToLabel(it) },
                                onSelect = onOpenAppToChange,
                            )
                            HelperText("What the app icon opens. The widget, tile and lock screen always open a new note.")
                        }
                    }
                }

                if (onLockscreenCheck != null) {
                    item(key = "lock") {
                        SettingsSection(
                            title = "Lock screen",
                            icon = SettingsIcons.Lock,
                            helper = "Capture without unlocking",
                            expanded = "lock" in open,
                            onToggle = { toggle("lock") },
                        ) {
                            HelperText("On the lock screen, pull down the notifications and reply to the Offnote one.")
                            OutlinedButton(
                                onClick = { lockscreenStatus = onLockscreenCheck() },
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = CircleShape,
                            ) { Text("Check it works") }
                            if (lockscreenStatus.isNotBlank()) HelperText(lockscreenStatus)
                        }
                    }
                }

                item(key = "capture-delivery") {
                    SettingsGroup("Capture & delivery", Modifier.padding(top = 10.dp))
                }

                item(key = "voice") {
                    SettingsSection(
                        title = "Voice to text",
                        icon = OffnoteIcons.Mic,
                        helper = if (state.transcription.baseUrl.isBlank()) {
                            "Off · Keep recordings as audio"
                        } else {
                            "On · Recordings can be transcribed"
                        },
                        expanded = "voice" in open,
                        onToggle = { toggle("voice") },
                    ) {
                        HelperText("Optional. Any OpenAI-compatible speech-to-text service. Leave empty to keep audio only.")
                        OutlinedTextField(
                            value = state.transcription.baseUrl,
                            onValueChange = { raw ->
                                edit { s -> s.copy(transcription = s.transcription.copy(baseUrl = raw.trim())) }
                            },
                            label = { Text("Service address") },
                            placeholder = { Text("https://api.openai.com/v1") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.transcription.apiKey,
                            onValueChange = { raw ->
                                edit { s -> s.copy(transcription = s.transcription.copy(apiKey = raw)) }
                            },
                            label = { Text("API key") },
                            isError = state.transcription.apiKey.isNotBlank() && !SettingsLogic.isTokenValid(state.transcription.apiKey),
                            singleLine = true,
                            visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showApiKey = !showApiKey }) {
                                    Text(if (showApiKey) "Hide" else "Show")
                                }
                            },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.transcription.model,
                            onValueChange = { raw ->
                                edit { s -> s.copy(transcription = s.transcription.copy(model = raw.trim())) }
                            },
                            label = { Text("Model") },
                            placeholder = { Text("whisper-1") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (onTestTranscription != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(
                                    enabled = !voiceTestRunning && state.transcription.baseUrl.isNotBlank(),
                                    onClick = {
                                        voiceTestRunning = true
                                        voiceTestResult = "Testing..."
                                        onTestTranscription(state.transcription) { msg ->
                                            voiceTestResult = msg
                                            voiceTestRunning = false
                                        }
                                    },
                                ) { Text("Test") }
                                if (voiceTestResult.isNotEmpty()) {
                                    Text(
                                        voiceTestResult,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            "Recording",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.semantics { heading() },
                        )
                        DropdownField(
                            label = "When I stop a recording",
                            value = transcribeModeLabel(RecordingMode.fromName(state.transcription.defaultMode).name.lowercase()),
                            options = transcribeModeOptions.map { it.first },
                            labelOf = { transcribeModeLabel(it) },
                            onSelect = { mode -> edit { s -> s.copy(transcription = s.transcription.copy(defaultMode = mode)) } },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        DropdownField(
                            label = "Recording quality",
                            value = audioQualityLabel(state.transcription.audioQuality),
                            options = audioQualityOptions.map { it.first },
                            labelOf = { audioQualityLabel(it) },
                            onSelect = { quality -> edit { s -> s.copy(transcription = s.transcription.copy(audioQuality = quality)) } },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        HelperText("Compact is about 0.4 MB a minute, Standard 0.7, High 1. Higher helps when words are misheard.")
                    }
                }

                item(key = "destinations") {
                    val affineCount = state.connections.count { it.type == ConnectionTypes.AFFINE }
                    SettingsSection(
                        title = "Destinations",
                        icon = SettingsIcons.Send,
                        helper = when (affineCount) {
                            0 -> "Not connected yet"
                            1 -> "1 connection"
                            else -> "$affineCount connections"
                        },
                        expanded = "affine" in open,
                        onToggle = { toggle("affine") },
                    ) {
                        HelperText("Where your notes are sent. Ask whoever set up your AFFiNE server for these details.")
                        state.connections.forEachIndexed { index, connection ->
                            if (ConnectionTypes.isPcOnly(connection.type)) {
                                // Folder connections are filed by the PC: shown, never edited here.
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        ConnectionTypes.choiceLabel(connection),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { confirmRemove = connection },
                                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    ) { Text("Remove") }
                                }
                            } else {
                                val selectedHere = index == selectedIdx
                                val check = SettingsLogic.validateConnection(
                                    connection,
                                    state.connections.filter { it !== connection }.map { it.name }.toSet(),
                                )
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = if (selectedHere) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedIdx = index; showToken = false },
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(connection.name.ifBlank { "(unnamed)" }, style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                subLine(connection),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (!check.valid) {
                                            Text("Needs a fix", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                                if (selectedHere) {
                                    ConnectionForm(
                                        connection = connection,
                                        showToken = showToken,
                                        onShowTokenChange = { showToken = it },
                                        onChange = { updated ->
                                            val oldName = connection.name
                                            edit { s ->
                                                val withConn = s.copy(
                                                    connections = s.connections.map { if (it.name == oldName) updated else it },
                                                )
                                                // Rename propagation per desktop: tag rules
                                                // and the default follow the new name.
                                                if (updated.name != oldName) {
                                                    SettingsLogic.renameConnection(withConn, oldName, updated.name)
                                                } else withConn
                                            }
                                        },
                                        onTestNote = { onTestNote(connection) },
                                        onRemove = { confirmRemove = connection },
                                        testRunning = testRunning,
                                        testStatus = testStatus,
                                        cleartextBlocked = cleartextBlocked,
                                    )
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                edit { s -> s.copy(connections = s.connections + SettingsLogic.newConnection(s.connections)) }
                                selectedIdx = state.connections.size - 1
                                showToken = false
                            },
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = CircleShape,
                        ) { Text("Add connection") }
                    }
                }

                item(key = "tags") {
                    val nameLabel = { name: String -> SettingsLogic.choiceLabel(state.connections, name) }
                    SettingsSection(
                        title = "Tags",
                        icon = OffnoteIcons.Tag,
                        helper = "Choose where tagged notes go",
                        expanded = "tags" in open,
                        onToggle = { toggle("tags") },
                    ) {
                        DropdownField(
                            label = "Notes without a tag rule go to",
                            value = state.default?.let { name ->
                                if (state.connections.any { it.name == name }) nameLabel(name) else "$name (missing)"
                            } ?: "Not chosen",
                            options = state.connections.map { it.name },
                            labelOf = nameLabel,
                            onSelect = { edit { s -> s.copy(default = it) } },
                        )
                        if (state.rules.isEmpty()) {
                            HelperText("No tag rules yet, so every note goes to the place above.")
                        }
                        state.rules.forEachIndexed { ruleIndex, rule ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                OutlinedTextField(
                                    value = rule.tag,
                                    onValueChange = { raw ->
                                        // A leading # typed in the tag box is stripped.
                                        val tag = raw.removePrefix("#").trim()
                                        edit { s ->
                                            s.copy(rules = s.rules.mapIndexed { i, r -> if (i == ruleIndex) r.copy(tag = tag) else r })
                                        }
                                    },
                                    label = { Text("Tag") },
                                    singleLine = true,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("→", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                DropdownField(
                                    label = null,
                                    value = rule.target.ifBlank { "Pick" }.let { if (rule.target.isBlank()) it else nameLabel(it) },
                                    options = state.connections.map { it.name },
                                    labelOf = nameLabel,
                                    onSelect = { edit { s -> s.copy(rules = s.rules.mapIndexed { i, r -> if (i == ruleIndex) r.copy(target = it) else r }) } },
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { edit { s -> s.copy(rules = s.rules.filterIndexed { i, _ -> i != ruleIndex }) } }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove tag rule")
                                }
                            }
                        }
                        TextButton(onClick = {
                            edit { s ->
                                val firstTarget = s.connections.firstOrNull { !ConnectionTypes.isPcOnly(it.type) } ?: s.connections.firstOrNull()
                                s.copy(rules = s.rules + UiRule("", firstTarget?.name.orEmpty()))
                            }
                        }) { Text("Add tag rule") }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text("Try it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = tryText,
                            onValueChange = { tryText = it },
                            placeholder = { Text("Type a sample note with #tags") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val tags = SettingsLogic.extractTags(tryText)
                        val targets = SettingsLogic.resolveTargets(SettingsLogic.rulesToMap(state.rules), state.default, tags)
                        HelperText(
                            (if (tags.isEmpty()) "No tags found" else "Tags found: " + tags.joinToString(" ") { "#$it" }) +
                                " · Goes to: " +
                                (if (targets.isEmpty()) "nowhere yet (choose a place above)" else targets.joinToString(", ") { nameLabel(it) }),
                        )
                    }
                }

                item(key = "more") {
                    SettingsSection(
                        title = "More",
                        icon = SettingsIcons.More,
                        helper = deliveryLogHint.ifBlank { "Delivery log, backup and about" },
                        expanded = "more" in open,
                        onToggle = { toggle("more") },
                    ) {
                        if (onDeliveryLog != null) {
                            OutlinedButton(
                                onClick = onDeliveryLog,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = CircleShape,
                            ) { Text("Delivery log") }
                            HelperText("See where each note was sent, and try again if one was not.")
                        }
                        if (onExportNotes != null) {
                            OutlinedButton(
                                onClick = onExportNotes,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = CircleShape,
                            ) { Text("Export notes") }
                            HelperText("Save all notes, recordings and drawings as one database file.")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = onImportYaml,
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = CircleShape,
                            ) { Text("Restore settings from file") }
                            OutlinedButton(
                                onClick = { onExportYaml(SettingsYaml.compose(state)) },
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = CircleShape,
                            ) { Text("Save settings to file") }
                        }
                        HelperText("A backup copy of your settings. Restoring fills this screen; press Save to apply.")
                        OutlinedButton(
                            onClick = onAbout,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = CircleShape,
                        ) { Text("About Offnote") }
                    }
                }
            }

            // -------------------------------------------------------- footer
            // Shown only while there is something to say or do.
            LaunchedEffect(savedTick) {
                if (savedTick) {
                    delay(2000)
                    savedTick = false
                }
            }
            AnimatedVisibility(
                visible = dirty || errors.isNotEmpty() || savedTick,
                enter = slideInVertically(tween(220, easing = CubicBezierEasing(.2f, 0f, 0f, 1f))) { it } + fadeIn(tween(220)),
                exit = slideOutVertically(tween(220, easing = CubicBezierEasing(.2f, 0f, 0f, 1f))) { it } + fadeOut(tween(220)),
            ) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        val footer = when {
                            errors.isNotEmpty() -> errors.take(3).joinToString("  ")
                            savedTick -> "Saved ✓"
                            dirty -> "Ready to save."
                            else -> ""
                        }
                        if (footer.isNotEmpty()) {
                            Text(
                                footer,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (errors.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        Button(
                            onClick = { saveNow() },
                            enabled = dirty && errors.isEmpty(),
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = CircleShape,
                        ) { Text("Save", style = MaterialTheme.typography.labelLarge) }
                    }
                }
            }
        }
    }

    // Remove confirmation, per desktop: Remove "<name>"?
    confirmRemove?.let { connection ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove \"${connection.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    edit { s -> s.copy(connections = s.connections.filter { it.name != connection.name }) }
                    // Indexes shift after a removal: close the form.
                    selectedIdx = null
                    confirmRemove = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }

    // Backing out with edits offers all three ways out: save them, drop
    // them, or stay. Tapping outside the dialog keeps editing.
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Unsaved changes") },
            text = { Text("Save them before going back, or discard them?") },
            confirmButton = {
                // Same gate as the footer Save: never persist an invalid config.
                TextButton(
                    onClick = { saveNow(); confirmDiscard = false; onBack() },
                    enabled = errors.isEmpty(),
                ) { Text("Save") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") }
                    TextButton(onClick = onBack) { Text("Discard") }
                }
            },
        )
    }
}

/** Value-to-label pairs for the "when I stop a recording" dropdown. */
private val transcribeModeOptions = listOf(
    "now" to "Write down words right away",
    "later" to "Save audio, write words later",
    "never" to "Audio only, never write words",
)

private fun transcribeModeLabel(mode: String): String =
    transcribeModeOptions.firstOrNull { it.first == mode }?.second ?: mode

/** Value-to-label pairs for the recording quality dropdown. */
private val audioQualityOptions = listOf(
    "compact" to "Compact",
    "standard" to "Standard",
    "high" to "High",
)

private fun audioQualityLabel(quality: String): String =
    audioQualityOptions.firstOrNull { it.first == quality }?.second ?: quality

/**
 * Sync account state. Credentials live only in the host's encrypted store;
 * this screen sees the server URL, the username, and whether a token exists.
 */
data class UiSync(
    val serverUrl: String = "",
    val username: String = "",
    val signedIn: Boolean = false,
    val status: String = "",
)

/** Device-only appearance choices shown in Settings (see AppearancePrefs). */
data class UiAppearance(
    val theme: String = AppearancePrefs.THEME_SYSTEM,
    val openAppTo: String = AppearancePrefs.OPEN_NEW_NOTE,
    /** Theme ids offered on this device; Wallpaper only where supported. */
    val themeOptions: List<String> = AppearancePrefs.THEMES - AppearancePrefs.THEME_WALLPAPER,
    val readingOptions: ReadingOptions? = null,
)

@Composable
private fun ReadingPreferences(options: ReadingOptions, onChange: (ReadingOptions) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = colors.surface,
        border = cardBorder(),
    ) {
        Text(
            highlightedNote(AnnotatedString("Take the long way home. #walk\nPick up bread at the corner shop."), colors.primary),
            modifier = Modifier.padding(12.dp),
            style = noteTextStyle(MaterialTheme.typography.bodyLarge),
        )
    }
    OutlinedButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().semantics {
            stateDescription = if (expanded) "expanded" else "collapsed"
        },
    ) {
        Text("Reading options", modifier = Modifier.weight(1f))
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
    }
    if (expanded) {
        DropdownField(
            label = "Note size", value = options.size.label, options = NoteSize.entries,
            labelOf = { it.label }, onSelect = { onChange(options.copy(size = it)) },
        )
        DropdownField(
            label = "Line spacing", value = options.spacing.label, options = NoteSpacing.entries,
            labelOf = { it.label }, onSelect = { onChange(options.copy(spacing = it)) },
        )
        DropdownField(
            label = "Typeface", value = options.typeface.label, options = NoteTypeface.entries,
            labelOf = { it.label }, onSelect = { onChange(options.copy(typeface = it)) },
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                value = options.strongerContrast,
                role = Role.Switch,
                onValueChange = { onChange(options.copy(strongerContrast = it)) },
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Stronger contrast", modifier = Modifier.weight(1f))
            Switch(checked = options.strongerContrast, onCheckedChange = null)
        }
        OutlinedButton(onClick = { onChange(ReadingOptions()) }, modifier = Modifier.fillMaxWidth()) {
            Text("Reset reading options")
        }
    }
}

@Composable
private fun SettingsGroup(title: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** One collapsible group: a title, one short helper line, and its content when open. */
@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    helper: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = cardBorder(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 76.dp)
                .clickable(onClickLabel = if (expanded) "Collapse" else "Expand", onClick = onToggle)
                .semantics(mergeDescendants = true) {
                    heading()
                    stateDescription = if (expanded) "expanded" else "collapsed"
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Box(Modifier.size(37.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    helper,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                SettingsIcons.Down,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp).rotate(if (expanded) 180f else 0f),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun HelperText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun subLine(connection: UiConnection): String =
    "${ConnectionTypes.label(connection.type)} · ${connection.sidecarUrl.ifBlank { "(no address yet)" }}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionForm(
    connection: UiConnection,
    showToken: Boolean,
    onShowTokenChange: (Boolean) -> Unit,
    onChange: (UiConnection) -> Unit,
    onTestNote: () -> Unit,
    onRemove: () -> Unit,
    testRunning: Boolean,
    testStatus: String?,
    cleartextBlocked: Boolean,
) {
    val check = SettingsLogic.validateConnection(connection, emptySet())

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = connection.name,
                onValueChange = { onChange(connection.copy(name = it)) },
                label = { Text("Name") },
                isError = check.fields.name,
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth(),
            )
            // The phone only adds AFFiNE connections, so there is no type picker.
            if (check.fields.type) FieldError("Unknown connection type.")

            if (connection.type == ConnectionTypes.AFFINE) {
                OutlinedTextField(
                    value = connection.sidecarUrl,
                    onValueChange = { onChange(connection.copy(sidecarUrl = it.trim())) },
                    label = { Text("AFFiNE bridge address") },
                    placeholder = { Text("Ask whoever set up your AFFiNE server") },
                    isError = check.fields.sidecarUrl,
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (check.fields.sidecarUrl) {
                    FieldError("Enter the bridge address (it starts with https://).")
                }
                // Cleartext HTTP sends the token unencrypted - warn per the README.
                // Release builds refuse cleartext outright, so say so plainly.
                if (connection.sidecarUrl.startsWith("http://") && !check.fields.sidecarUrl) {
                    val blocked = cleartextBlocked && SettingsLogic.isRemoteCleartext(connection.sidecarUrl)
                    Text(
                        if (blocked) {
                            "This app only connects over https://, so notes to this address will not arrive. Use an address that starts with https://."
                        } else {
                            "This address is not encrypted. Only use it on your home network."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                    )
                }
                OutlinedTextField(
                    value = connection.sidecarToken,
                    onValueChange = { onChange(connection.copy(sidecarToken = it)) },
                    label = { Text("Access key") },
                    placeholder = { Text("Ask whoever set up your AFFiNE server") },
                    isError = check.fields.sidecarToken,
                    singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        // Desktop parity: a Show checkbox next to the password field.
                        TextButton(onClick = { onShowTokenChange(!showToken) }) {
                            Text(if (showToken) "Hide" else "Show")
                        }
                    },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (check.fields.sidecarToken) {
                    FieldError(if (connection.sidecarToken.isBlank()) "Enter the access key." else "The token must be visible ASCII only (no spaces, line breaks or non-ASCII).")
                }
                OutlinedTextField(
                    value = connection.sidecarConnector,
                    onValueChange = { onChange(connection.copy(sidecarConnector = it.trim())) },
                    label = { Text("Workspace name") },
                    placeholder = { Text("Ask whoever set up your AFFiNE server") },
                    isError = check.fields.sidecarConnector,
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (check.fields.sidecarConnector) FieldError("Enter the workspace name.")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onTestNote,
                    enabled = !testRunning && !check.fields.any,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = CircleShape,
                ) { Text(if (testRunning) "Sending…" else "Send test note") }
                TextButton(
                    onClick = onRemove,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Remove") }
            }
            if (testStatus != null) {
                Text(
                    testStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Compact dropdown for theme / default connection / rule targets. */
@Composable
private fun <T> DropdownField(
    label: String?,
    value: String,
    options: List<T>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** Menu text for an option; [onSelect] always gets the option itself. */
    labelOf: (T) -> String = { it.toString() },
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier) {
        if (label != null) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
        }
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = options.isNotEmpty(),
                shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.fillMaxWidth().semantics {
                    if (label != null) contentDescription = "$label, $value"
                },
            ) {
                // One line: long labels (folder connections) are cut short here, shown in full in the menu.
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(labelOf(option)) },
                        onClick = {
                            expanded = false
                            onSelect(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FieldError(message: String) {
    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/** Shown instead of the editor when the stored config cannot be parsed. */
@Composable
fun SettingsErrorScreen(message: String, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(message, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        Button(onClick = onClose) { Text("Close") }
    }
}

/** Asks before a scanned sign-in code signs this phone in to [origin] (scheme://host:port). */
@Composable
fun SignInConfirmDialog(origin: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Sign in to $origin?") },
        text = {
            Text(
                "Only continue if this is your own Offnote server.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Sign in") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/**
 * The account has no shared settings yet: this phone's destinations and
 * voice-to-text key go to it only when the person says so.
 */
@Composable
fun ShareSettingsDialog(onShare: () -> Unit, onNotNow: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Share this phone's settings?") },
        text = {
            Text(
                "This account has no settings yet. Share this phone's destinations and voice-to-text key with it?",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { TextButton(onClick = onShare) { Text("Share") } },
        dismissButton = { TextButton(onClick = onNotNow) { Text("Not now") } },
    )
}
