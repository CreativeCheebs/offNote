package com.offnote.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offnote.shared.settings.SettingsLogic
import kotlinx.coroutines.delay

/*
 * Material Design 3 theming: "Pine & Marigold", see docs/design/REDESIGN-SPEC.md.
 *
 * Every color slot is set explicitly: a slot left out would silently fall
 * back to the M3 purple baseline. The launcher icon and widget colors are not
 * part of this pass and may differ.
 */

private val OffnoteLightColors = lightColorScheme(
    primary = Color(0xFF2F6B5F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDE8DF),
    onPrimaryContainer = Color(0xFF0B2F28),
    secondary = Color(0xFF56625E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE5E1),
    onSecondaryContainer = Color(0xFF142420),
    tertiary = Color(0xFF7A5900),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCE7AE),
    onTertiaryContainer = Color(0xFF2A1D00),
    error = Color(0xFFB3412E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DCD5),
    onErrorContainer = Color(0xFF3F0E06),
    background = Color(0xFFF6F6F3),
    onBackground = Color(0xFF1C1F1E),
    surface = Color(0xFFF6F6F3),
    onSurface = Color(0xFF1C1F1E),
    surfaceVariant = Color(0xFFE2E5E1),
    onSurfaceVariant = Color(0xFF4E5552),
    outline = Color(0xFF7A817D),
    outlineVariant = Color(0xFFCDD2CE),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF2E3230),
    inverseOnSurface = Color(0xFFEFF1EE),
    inversePrimary = Color(0xFF93D3C2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F2EE),
    surfaceContainer = Color(0xFFECEDE9),
    surfaceContainerHigh = Color(0xFFE6E8E3),
    surfaceContainerHighest = Color(0xFFE0E3DE),
    surfaceDim = Color(0xFFD8DBD6),
    surfaceBright = Color(0xFFF6F6F3),
)

private val OffnoteDarkColors = darkColorScheme(
    primary = Color(0xFF93D3C2),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF1E4F45),
    onPrimaryContainer = Color(0xFFC9EDE3),
    secondary = Color(0xFFBAC9C3),
    onSecondary = Color(0xFF24332F),
    secondaryContainer = Color(0xFF34433F),
    onSecondaryContainer = Color(0xFFD6E5DF),
    tertiary = Color(0xFFEFC459),
    onTertiary = Color(0xFF402D00),
    tertiaryContainer = Color(0xFF4D3A06),
    onTertiaryContainer = Color(0xFFFCE7AE),
    error = Color(0xFFF4AB9C),
    onError = Color(0xFF5F1609),
    errorContainer = Color(0xFF6E2618),
    onErrorContainer = Color(0xFFFFDAD2),
    background = Color(0xFF121514),
    onBackground = Color(0xFFE2E4E1),
    surface = Color(0xFF121514),
    onSurface = Color(0xFFE2E4E1),
    surfaceVariant = Color(0xFF3F4744),
    onSurfaceVariant = Color(0xFFBEC6C2),
    outline = Color(0xFF89918D),
    outlineVariant = Color(0xFF3F4744),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFE2E4E1),
    inverseOnSurface = Color(0xFF2E3230),
    inversePrimary = Color(0xFF2F6B5F),
    surfaceContainerLowest = Color(0xFF0D100F),
    surfaceContainerLow = Color(0xFF1A1D1C),
    surfaceContainer = Color(0xFF1E2120),
    surfaceContainerHigh = Color(0xFF282C2A),
    surfaceContainerHighest = Color(0xFF333735),
    surfaceDim = Color(0xFF121514),
    surfaceBright = Color(0xFF383C3A),
)

/** Roles that M3 has no slot for: note card surface and the success trio. */
data class OffnoteExtras(
    val card: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
)

object OffnoteExtraColors {
    val light = OffnoteExtras(
        card = Color(0xFFFFFFFF),
        success = Color(0xFF2E7D4F),
        successContainer = Color(0xFFD4EEDC),
        onSuccessContainer = Color(0xFF0A2E17),
    )
    val dark = OffnoteExtras(
        card = Color(0xFF1A1D1C),
        success = Color(0xFF86D3A0),
        successContainer = Color(0xFF1D4A2E),
        onSuccessContainer = Color(0xFFC8F0D4),
    )
}

/**
 * The dark flag OffnoteTheme was given. Everything that picks colours by
 * hand reads this instead of the system setting, so an in-app Light/Dark
 * choice applies everywhere.
 */
val LocalOffnoteDark = staticCompositionLocalOf { false }

@Composable
fun offnoteExtras(): OffnoteExtras = if (LocalOffnoteDark.current) OffnoteExtraColors.dark else OffnoteExtraColors.light

private val OffnoteTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = 0.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = 0.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 24.sp, lineHeight = 32.sp, letterSpacing = 0.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = 0.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
)

private val OffnoteShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * [darkTheme] is resolved by the host (system, or the user's Light/Dark
 * choice). [colorScheme] replaces the Pine & Marigold colours when set, for
 * example with the Android 12+ wallpaper colours; it must match [darkTheme].
 */
@Composable
fun OffnoteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorScheme: ColorScheme? = null,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalOffnoteDark provides darkTheme) {
        MaterialTheme(
            colorScheme = colorScheme ?: if (darkTheme) OffnoteDarkColors else OffnoteLightColors,
            typography = OffnoteTypography,
            shapes = OffnoteShapes,
            content = content,
        )
    }
}

/** Spec motion: 220 ms, ease (.2, 0, 0, 1). */
private val OffnoteEase = CubicBezierEasing(.2f, 0f, 0f, 1f)

/** "Saved" confirmation pill: fades in for 1.8 s and is announced politely. */
@Composable
private fun SavedPill(visible: Boolean, label: String, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220, easing = OffnoteEase)),
        exit = fadeOut(tween(220, easing = OffnoteEase)),
        modifier = modifier,
    ) {
        val extras = offnoteExtras()
        Surface(
            shape = CircleShape,
            color = extras.successContainer,
            contentColor = extras.onSuccessContainer,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Light mode cards carry a 1 px outline; dark mode gets its lift from the card color. */
@Composable
internal fun cardBorder(): BorderStroke? =
    if (LocalOffnoteDark.current) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/** `#tag` chip (derived from note text at render time). */
@Composable
internal fun TagChip(tag: String) {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text("#$tag", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(
    onSave: (String) -> Boolean,
    onSettings: () -> Unit,
    onOutbox: () -> Unit,
    status: String = "",
    isSaveKey: (KeyEvent) -> Boolean = { false },
    isDismissKey: (KeyEvent) -> Boolean = { false },
    onDismiss: () -> Unit = {},
    focusToken: Int = 0,
    initialText: String = "",
    onTextChange: (String) -> Unit = {},
    // Voice mode: the host owns the recorder + permission flow.
    micPermissionGranted: Boolean = false,
    onRequestMicPermission: () -> Unit = {},
    onVoiceStart: () -> Unit = {},
    onVoiceStop: () -> Unit = {},
    onVoiceCancel: () -> Unit = {},
    isRecording: Boolean = false,
    amplitudeProvider: () -> Float = { 0f },
    onInkDone: (InkPage) -> Unit = {},
    /** Host reports the stylus barrel button being held (erase mode). */
    stylusEraseDown: Boolean = false,
    // Lock-screen host: hide the in-app-only affordances; show a close
    // button in text mode too; override the text-mode title.
    showSettings: Boolean = true,
    showNotesButton: Boolean = true,
    showCloseWhenText: Boolean = false,
    textTitle: String = "Offnote",
    /** Mode to open in: "text", "ink" or "voice" (e.g. from a notification action). */
    initialMode: String = "text",
    /**
     * Status-bar height in px reported by the host (lock screen: read
     * ignoring visibility). null = the default top-bar insets.
     */
    topInsetPx: Int? = null,
    /** Notes not sent yet; above zero the Notes icon gets a marigold dot. */
    waitingCount: Int = 0,
    /** Replaces the "Draft kept on this phone" line under the card when set. */
    bottomHint: String? = null,
    /** True when a routing rule files this tag; the pill only names tags that route. */
    isTagRouted: (String) -> Boolean = { false },
) {
    val topBarInsets = topInsetPx?.let { WindowInsets(0, it, 0, 0) } ?: TopAppBarDefaults.windowInsets
    var note by remember { mutableStateOf(initialText) }
    val focusRequester = remember { FocusRequester() }
    var mode by remember { mutableStateOf(if (initialMode == "ink") "ink" else "text") } // text | ink | voice
    var focused by remember { mutableStateOf(false) }
    // "Saved" pill: label plus a counter so two identical saves still restart the timer.
    var savedLabel by remember { mutableStateOf("") }
    var savedVisible by remember { mutableStateOf(false) }
    var savedTick by remember { mutableStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusToken) {
        withFrameNanos { }
        if (mode == "text") {
            focusRequester.requestFocus()
            // A later bump (New note from the list) also brings the keyboard back.
            if (focusToken > 0) keyboard?.show()
        }
    }
    LaunchedEffect(savedTick) {
        if (savedTick > 0) {
            // Focus returns to the field, ready for the next thought.
            runCatching { focusRequester.requestFocus() }
            delay(1800)
            savedVisible = false
        }
    }
    // Pen choice survives leaving and re-entering ink mode.
    var pen by remember { mutableStateOf(PenSettings()) }
    // Voice asked for before the mic permission was granted: start as soon
    // as it is.
    var pendingVoice by remember { mutableStateOf(initialMode == "voice") }
    LaunchedEffect(Unit) { if (pendingVoice && !micPermissionGranted) onRequestMicPermission() }
    LaunchedEffect(micPermissionGranted) {
        if (pendingVoice && micPermissionGranted && !isRecording) {
            pendingVoice = false
            onVoiceStart()
            mode = "voice"
        }
    }

    /** Blank notes never save. The host persists to Room before anything else. */
    fun doSave() {
        val text = note.trim()
        if (text.isEmpty()) return
        val tags = SettingsLogic.extractTags(text)
        if (onSave(text)) {
            note = ""
            val routed = tags.firstOrNull(isTagRouted)
            savedLabel = if (routed != null) "Saved, sending to #$routed" else "Saved"
            savedVisible = true
            savedTick++
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (mode) {
                            "ink" -> "Ink note"
                            "voice" -> "Recording"
                            else -> textTitle
                        },
                    )
                },
                navigationIcon = {
                    if (mode != "text" || showCloseWhenText) {
                        IconButton(onClick = {
                            when (mode) {
                                "voice" -> { onVoiceCancel(); mode = "text" }
                                "ink" -> mode = "text"
                                else -> onDismiss()
                            }
                        }) {
                            Icon(Icons.Filled.Close, contentDescription = "Close")
                        }
                    }
                },
                actions = {
                    if (mode == "text" && showNotesButton) {
                        IconButton(onClick = onOutbox) {
                            BadgedBox(
                                badge = {
                                    if (waitingCount > 0) {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.tertiary,
                                            modifier = Modifier.size(6.dp),
                                        )
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.List,
                                    contentDescription = if (waitingCount > 0) "Notes, some not sent yet" else "Notes",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (mode == "text" && showSettings) {
                        // Gear icon (not text): the standard M3 settings affordance.
                        IconButton(onClick = onSettings) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Settings",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                ),
                windowInsets = topBarInsets,
            )
        },
    ) { padding ->
        // imePadding keeps the whole content (typing area + buttons) above
        // the on-screen keyboard; the field's weight() shrinks to fit.
        // consumeWindowInsets: the keyboard inset must not stack on the
        // Scaffold's own bottom (navigation bar) inset.
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                // Carries voice and permission errors; stays above the card.
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp)) }
            }
            when (mode) {
                "ink" -> {
                    InkCanvas(
                        onDone = { page ->
                            onInkDone(page)
                            mode = "text"
                        },
                        stylusEraseDown = stylusEraseDown,
                        pen = pen,
                        onPenChange = { pen = it },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                    Text(
                        "Write with a stylus; scroll with two fingers. Hold the pen's barrel button to erase. Done saves it as a picture note.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                "voice" -> {
                    Spacer(Modifier.weight(0.2f))
                    VoiceRecordingPanel(
                        amplitudeProvider = amplitudeProvider,
                        onStop = {
                            onVoiceStop()
                            mode = "text"
                        },
                        onCancel = {
                            onVoiceCancel()
                            mode = "text"
                        },
                    )
                    Spacer(Modifier.weight(1f))
                }
                else -> {
                    val tags = remember(note) { SettingsLogic.extractTags(note) }
                    // The card is the field: no outlined input inside a card.
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = offnoteExtras().card,
                        shadowElevation = if (focused) 3.dp else 1.dp,
                        border = if (focused) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else cardBorder(),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) {
                        Box {
                            Column(Modifier.fillMaxSize()) {
                                BasicTextField(
                                    value = note,
                                    onValueChange = {
                                        note = it
                                        onTextChange(it)
                                    },
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Sentences,
                                        keyboardType = KeyboardType.Text,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(start = 16.dp, end = 16.dp, top = 16.dp)
                                        .focusRequester(focusRequester)
                                        .onFocusChanged { focused = it.isFocused }
                                        .semantics { contentDescription = "Note text" }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) false
                                            else if (isSaveKey(event)) {
                                                doSave()
                                                true
                                            } else if (isDismissKey(event)) {
                                                onDismiss()
                                                true
                                            } else false
                                        },
                                    decorationBox = { inner ->
                                        Box(Modifier.fillMaxSize()) {
                                            if (note.isEmpty()) {
                                                Text(
                                                    "Take a note… #tags file it",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            inner()
                                        }
                                    },
                                )
                                if (tags.isNotEmpty()) {
                                    // Live preview of where the note will be filed.
                                    Row(
                                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text("Files to", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        tags.forEach { TagChip(it) }
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(onClick = { mode = "ink" }) {
                                        Icon(OffnoteIcons.Pen, contentDescription = "Ink note", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = {
                                        if (isRecording) {
                                            onVoiceStop()
                                            mode = "voice"
                                        } else if (!micPermissionGranted) {
                                            pendingVoice = true
                                            onRequestMicPermission()
                                        } else {
                                            onVoiceStart()
                                            mode = "voice"
                                        }
                                    }) {
                                        Icon(OffnoteIcons.Mic, contentDescription = "Voice note", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Button(
                                        onClick = { doSave() },
                                        enabled = note.isNotBlank(),
                                        modifier = Modifier.height(44.dp),
                                        shape = CircleShape,
                                    ) { Text("Save", style = MaterialTheme.typography.labelLarge) }
                                }
                            }
                            // "Saved" confirmation, top-right of the card; announced politely.
                            SavedPill(
                                visible = savedVisible,
                                label = savedLabel,
                                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                            )
                        }
                    }
                    val hint = bottomHint ?: if (note.isNotEmpty()) "Draft kept on this phone" else null
                    if (hint != null) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

data class NoteListItem(
    val id: Long,
    val createdAt: String,
    val text: String,
    /** Short delivery word: Draft, Waiting, Sent or Not sent. */
    val status: String,
    val failed: Boolean,
    val draft: Boolean = false,
    val kind: String = "text", // text | voice | ink
    /** Voice rows: the recording's file path, kept apart from the display text. */
    val payload: String = "",
    /** Voice rows: where transcription stands, in plain words ("" = none). */
    val transcription: String = "",
    val delivered: Boolean = false,
    /** Day header text ("Today", "Yesterday", "Mon 2 Jan"); "" = no header. */
    val dayLabel: String = "",
    /** Clock time shown in the card footer, e.g. "14:05". */
    val timeLabel: String = "",
    /** One plain sentence about delivery, shown when the card is expanded. */
    val statusDetail: String = "",
    /** Voice/ink from another device: the file's SHA-256 on the server ("" = own file). */
    val attachmentSha: String = "",
    /** Voice rows: one small line about where the audio is ("" = nothing to say). */
    val audioNote: String = "",
)
