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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.offnote.shared.settings.ConnectionTypes
import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.SettingsYaml
import com.offnote.shared.settings.UiConnection
import com.offnote.shared.settings.UiRule
import com.offnote.shared.settings.UiTranscription

/**
 * Structured settings screen per the desktop reference: Connections
 * (list + type-dependent form + test note), Routing (default, tag rules,
 * Try-it preview), Config import/export. All state is editable here; the
 * host validates/accepts via [onSave], runs the test note via [onTestNote]
 * and owns the YAML import/export pickers.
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
) {
    var state by remember(initial, importRevision) { mutableStateOf(initial) }
    // The baseline the editor is compared against: the last saved config
    // (updated on save), never the last import. Set once per editor
    // lifetime; imports must not touch it.
    var baseline by remember { mutableStateOf(initial) }
    var selectedIdx by remember(initial, importRevision) {
        mutableStateOf(initial.connections.indices.firstOrNull())
    }
    var showToken by remember(initial, importRevision) { mutableStateOf(false) }
    var showApiKey by remember(initial, importRevision) { mutableStateOf(false) }
    var tryText by remember(initial, importRevision) { mutableStateOf("") }
    var savedTick by remember(initial, importRevision) { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<UiConnection?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var lockscreenStatus by remember(initial, importRevision) { mutableStateOf("") }
    var syncUrl by remember(sync) { mutableStateOf(sync.serverUrl) }
    var syncUser by remember(sync) { mutableStateOf(sync.username) }
    var syncPass by remember(sync) { mutableStateOf("") }

    val dirty = state != baseline
    LaunchedEffect(dirty) { onDirtyChange(dirty) }
    LaunchedEffect(discardRequest) {
        if (discardRequest > 0 && dirty) confirmDiscard = true
    }
    val errors = SettingsLogic.validateConfig(state.connections, state.rules, state.default, state.transcription, state.configVersion)
    val selected = selectedIdx?.let { state.connections.getOrNull(it) }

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
                        Text("Settings")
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
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // ---------------------------------------------------- routing
                item { SectionLabel("Where notes go") }
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            DropdownField(
                                label = "Default connection",
                                value = state.default?.let { name ->
                                    if (state.connections.any { it.name == name }) name else "$name (missing)"
                                } ?: "None selected",
                                options = state.connections.map { it.name },
                                onSelect = { edit { s -> s.copy(default = it) } },
                            )
                            if (state.rules.isEmpty()) {
                                Text(
                                    "No tag rules. Every note goes to the default connection.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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
                                        value = rule.target.ifBlank { "Pick" },
                                        options = state.connections.map { it.name },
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
                                    s.copy(rules = s.rules + UiRule("", s.connections.firstOrNull()?.name.orEmpty()))
                                }
                            }) { Text("Add tag rule") }
                        }
                    }
                }
                item {
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Try it — type a sample note", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            OutlinedTextField(
                                value = tryText,
                                onValueChange = { tryText = it },
                                placeholder = { Text("Add #tags to see where it goes") },
                                singleLine = true,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val tags = SettingsLogic.extractTags(tryText)
                            val targets = SettingsLogic.resolveTargets(SettingsLogic.rulesToMap(state.rules), state.default, tags)
                            Text(
                                (if (tags.isEmpty()) "No tags found" else "Tags found: " + tags.joinToString(" ") { "#$it" }) +
                                    " · Goes to: " +
                                    (if (targets.isEmpty()) "nowhere (set a default connection)" else targets.joinToString(", ")),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // ------------------------------------------------ connections
                item { SectionLabel("Connections") }
                itemsIndexed(state.connections) { index, connection ->
                    val selectedHere = index == selectedIdx
                    val check = SettingsLogic.validateConnection(
                        connection,
                        state.connections.filter { it !== connection }.map { it.name }.toSet(),
                    )
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = if (selectedHere) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedIdx = index; showToken = false },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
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
                                Text(
                                    "invalid",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            if (state.default == connection.name) {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(start = 8.dp),
                                ) {
                                    Text(
                                        "Default",
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                selected?.let { connection ->
                    item {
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
                            testStatus = if (selectedIdx != null) testStatus else null,
                            cleartextBlocked = cleartextBlocked,
                        )
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            edit { s ->
                                s.copy(connections = s.connections + UiConnection(SettingsLogic.nextConnectionName(s.connections.map { it.name }), ConnectionTypes.MARKDOWN))
                            }
                            selectedIdx = state.connections.size - 1
                            showToken = false
                        },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = CircleShape,
                    ) { Text("Add connection") }
                }

                // -------------------------------------------------------- sync
                item { SectionLabel("Sync") }
                item {
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Sync finished notes with the web hub so every device shows " +
                                    "them. Sign in once per phone; the password is never stored, " +
                                    "only a per-device token in encrypted storage.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (sync.signedIn) {
                                Text(
                                    "Signed in as ${sync.username} on ${sync.serverUrl}.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                OutlinedButton(
                                    onClick = onSyncSignOut,
                                    modifier = Modifier.fillMaxWidth().height(44.dp),
                                    shape = CircleShape,
                                ) { Text("Sign out of sync") }
                            } else {
                                OutlinedTextField(
                                    value = syncUrl,
                                    onValueChange = { syncUrl = it.trim() },
                                    label = { Text("Server URL") },
                                    placeholder = { Text("http://192.168.0.8:8091") },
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
                                Button(
                                    onClick = { onSyncSignIn(syncUrl, syncUser, syncPass) },
                                    enabled = syncUrl.isNotBlank() && syncUser.isNotBlank() && syncPass.isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                    shape = CircleShape,
                                ) { Text("Sign in and sync", style = MaterialTheme.typography.labelLarge) }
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

                // ----------------------------------------------- lockscreen
                item { SectionLabel("Lock screen") }
                item {
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Capture without unlocking: on the lock screen, pull down the " +
                                    "notification shade and reply to the Offnote notification. " +
                                    "The home-screen widget and the Quick Settings tile open capture " +
                                    "in one tap. Samsung lock screens do not accept third-party " +
                                    "widgets, so the notification reply is the way there.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (onLockscreenCheck != null) {
                                OutlinedButton(
                                    onClick = { lockscreenStatus = onLockscreenCheck() },
                                    modifier = Modifier.fillMaxWidth().height(44.dp),
                                    shape = CircleShape,
                                ) { Text("Check capture notification") }
                                if (lockscreenStatus.isNotBlank()) {
                                    Text(
                                        lockscreenStatus,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // -------------------------------------------- transcription
                item { SectionLabel("Voice to text") }
                item {
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = state.transcription.baseUrl,
                                onValueChange = { raw ->
                                    edit { s -> s.copy(transcription = s.transcription.copy(baseUrl = raw.trim())) }
                                },
                                label = { Text("API base URL") },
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
                            DropdownField(
                                label = "When I stop a recording",
                                value = transcribeModeLabel(state.transcription.defaultMode),
                                options = transcribeModeOptions.map { it.second },
                                onSelect = { label ->
                                    val mode = transcribeModeOptions.first { it.second == label }.first
                                    edit { s -> s.copy(transcription = s.transcription.copy(defaultMode = mode)) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            DropdownField(
                                label = "Recording quality",
                                value = audioQualityLabel(state.transcription.audioQuality),
                                options = audioQualityOptions.map { it.second },
                                onSelect = { label ->
                                    val quality = audioQualityOptions.first { it.second == label }.first
                                    edit { s -> s.copy(transcription = s.transcription.copy(audioQuality = quality)) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "Compact is about 0.4 MB a minute, Standard 0.7, High 1. " +
                                    "Higher quality helps when the service mishears.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Any OpenAI-compatible speech-to-text service (OpenAI Whisper, Groq, " +
                                    "a self-hosted server). With one set, a recording's words are written " +
                                    "down into a normal note that is delivered, and the audio is kept " +
                                    "alongside it. Leave the service empty and recordings stay on this " +
                                    "phone; adding one later starts writing down past recordings. " +
                                    "The key is stored encrypted and never shown in errors.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // ----------------------------------------------------- config
                item { SectionLabel("Backup & import") }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = onImportYaml,
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = CircleShape,
                            ) { Text("Import YAML") }
                            OutlinedButton(
                                onClick = { onExportYaml(SettingsYaml.compose(state)) },
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = CircleShape,
                            ) { Text("Export") }
                        }
                        OutlinedButton(
                            onClick = onScanQr,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = CircleShape,
                        ) { Text("Scan QR from desktop") }
                        Text(
                            "Shows the desktop code in Offnote Settings, Phone login. " +
                                "Scanning fills this editor; press Save to apply.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // ------------------------------------------------------ about
                item { SectionLabel("About") }
                item {
                    OutlinedButton(
                        onClick = onAbout,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = CircleShape,
                    ) { Text("About Offnote") }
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
                    if (selected?.name == connection.name) selectedIdx = null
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
    "ask" to "Ask every time",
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

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

private fun subLine(connection: UiConnection): String = when {
    ConnectionTypes.isFileBased(connection.type) -> "${ConnectionTypes.label(connection.type)} · ${connection.path.ifBlank { "(no folder)" }}"
    else -> "${ConnectionTypes.label(connection.type)} · ${connection.sidecarUrl.ifBlank { "(no sidecar URL)" }}"
}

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

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            DropdownField(
                label = "Type",
                value = ConnectionTypes.label(connection.type),
                options = ConnectionTypes.ALL.map { ConnectionTypes.label(it) },
                onSelect = { label ->
                    onChange(connection.copy(type = ConnectionTypes.ALL.first { ConnectionTypes.label(it) == label }))
                },
            )
            if (check.fields.type) FieldError("Unknown connection type.")

            if (ConnectionTypes.isFileBased(connection.type)) {
                OutlinedTextField(
                    value = connection.path,
                    onValueChange = { onChange(connection.copy(path = it)) },
                    label = { Text("Folder path") },
                    isError = check.fields.path,
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (check.fields.path) FieldError("This connection needs a folder path.")
                Text(
                    "Resolved under this app's private storage on the phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (connection.type == ConnectionTypes.AFFINE) {
                OutlinedTextField(
                    value = connection.sidecarUrl,
                    onValueChange = { onChange(connection.copy(sidecarUrl = it.trim())) },
                    label = { Text("Sidecar URL") },
                    isError = check.fields.sidecarUrl,
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (check.fields.sidecarUrl) {
                    FieldError(if (connection.sidecarUrl.isBlank()) "This connection needs a sidecar URL." else "The sidecar URL must start with http:// or https://.")
                }
                // Cleartext HTTP sends the token unencrypted - warn per the README.
                // Release builds refuse cleartext outright, so say so plainly.
                if (connection.sidecarUrl.startsWith("http://") && !check.fields.sidecarUrl) {
                    val blocked = cleartextBlocked && SettingsLogic.isRemoteCleartext(connection.sidecarUrl)
                    Text(
                        if (blocked) {
                            "This app only connects over https://. Notes to this http:// address will fail; use an https:// sidecar URL (for plain-http servers, put TLS in front, e.g. tailscale serve)."
                        } else {
                            "http:// sends the token unencrypted. Prefer https:// on a trusted network."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                    )
                }
                OutlinedTextField(
                    value = connection.sidecarToken,
                    onValueChange = { onChange(connection.copy(sidecarToken = it)) },
                    label = { Text("Sidecar token") },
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
                    FieldError(if (connection.sidecarToken.isBlank()) "This connection needs a sidecar token." else "The token must be visible ASCII only (no spaces, line breaks or non-ASCII).")
                }
                OutlinedTextField(
                    value = connection.sidecarConnector,
                    onValueChange = { onChange(connection.copy(sidecarConnector = it.trim())) },
                    label = { Text("Connector") },
                    isError = check.fields.sidecarConnector,
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (check.fields.sidecarConnector) FieldError("This connection needs a sidecar connector name.")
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

/** Compact dropdown for type / default connection / rule targets. */
@Composable
private fun DropdownField(
    label: String?,
    value: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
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
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option) },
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
