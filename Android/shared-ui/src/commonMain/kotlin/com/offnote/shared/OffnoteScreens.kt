package com.offnote.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.ReadingOptions
import kotlinx.coroutines.delay

/** Warm paper surfaces with violet actions. Wallpaper colours can replace the scheme. */

private val OffnoteLightColors = lightColorScheme(
    primary = Color(0xFF5648BF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEEEAFD),
    onPrimaryContainer = Color(0xFF322867),
    secondary = Color(0xFF615E71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8E5F3),
    onSecondaryContainer = Color(0xFF262339),
    tertiary = Color(0xFF735500),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD061),
    onTertiaryContainer = Color(0xFF2A1D00),
    error = Color(0xFFB3412E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DCD5),
    onErrorContainer = Color(0xFF3F0E06),
    background = Color(0xFFF8F7F4),
    onBackground = Color(0xFF24242C),
    surface = Color(0xFFF8F7F4),
    onSurface = Color(0xFF24242C),
    surfaceVariant = Color(0xFFE9E7E4),
    onSurfaceVariant = Color(0xFF666572),
    outline = Color(0xFF797682),
    outlineVariant = Color(0xFFE4E2E0),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF33323B),
    inverseOnSurface = Color(0xFFF5F3F9),
    inversePrimary = Color(0xFFC3B7FF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F3EF),
    surfaceContainer = Color(0xFFF0EEEC),
    surfaceContainerHigh = Color(0xFFEAE8E6),
    surfaceContainerHighest = Color(0xFFE5E3E1),
    surfaceDim = Color(0xFFDCDBD8),
    surfaceBright = Color(0xFFF8F7F4),
)

private val OffnoteDarkColors = darkColorScheme(
    primary = Color(0xFFC3B7FF),
    onPrimary = Color(0xFF241664),
    primaryContainer = Color(0xFF393252),
    onPrimaryContainer = Color(0xFFE7DFFF),
    secondary = Color(0xFFCAC5D9),
    onSecondary = Color(0xFF302D3E),
    secondaryContainer = Color(0xFF423E52),
    onSecondaryContainer = Color(0xFFE8E3F4),
    tertiary = Color(0xFFF6C458),
    onTertiary = Color(0xFF402D00),
    tertiaryContainer = Color(0xFF5A410A),
    onTertiaryContainer = Color(0xFFFFE8AC),
    error = Color(0xFFF4AB9C),
    onError = Color(0xFF5F1609),
    errorContainer = Color(0xFF6E2618),
    onErrorContainer = Color(0xFFFFDAD2),
    background = Color(0xFF1B1B21),
    onBackground = Color(0xFFF6F3ED),
    surface = Color(0xFF1B1B21),
    onSurface = Color(0xFFF6F3ED),
    surfaceVariant = Color(0xFF393840),
    onSurfaceVariant = Color(0xFFB7B6BF),
    outline = Color(0xFF95939F),
    outlineVariant = Color(0xFF393840),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFF6F3ED),
    inverseOnSurface = Color(0xFF33323B),
    inversePrimary = Color(0xFF5648BF),
    surfaceContainerLowest = Color(0xFF25252E),
    surfaceContainerLow = Color(0xFF25252E),
    surfaceContainer = Color(0xFF292930),
    surfaceContainerHigh = Color(0xFF303038),
    surfaceContainerHighest = Color(0xFF393941),
    surfaceDim = Color(0xFF1B1B21),
    surfaceBright = Color(0xFF414149),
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
        card = Color(0xFF25252E),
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
fun offnoteExtras(): OffnoteExtras {
    if (LocalReadingOptions.current != null) {
        val colors = MaterialTheme.colorScheme
        return OffnoteExtras(
            card = colors.surface,
            success = colors.secondary,
            successContainer = colors.secondaryContainer,
            onSuccessContainer = colors.secondary,
        )
    }
    return if (LocalOffnoteDark.current) OffnoteExtraColors.dark else OffnoteExtraColors.light
}

private val OffnoteTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = 0.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = 0.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.6).sp),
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
 * choice). [colorScheme] replaces the default colours when set, for
 * example with the Android 12+ wallpaper colours; it must match [darkTheme].
 */
@Composable
fun OffnoteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorScheme: ColorScheme? = null,
    readingOptions: ReadingOptions? = null,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalOffnoteDark provides darkTheme, LocalReadingOptions provides readingOptions) {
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
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun cardBorder() = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

@Composable
internal fun inputBorder() = if (LocalReadingOptions.current == null) cardBorder()
    else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(
    onSave: (String) -> Boolean,
    onSettings: () -> Unit,
    onOutbox: () -> Unit,
    /** Bottom bar Search: the host opens the notes list with the search field focused. */
    onSearch: () -> Unit = {},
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
    isRecording: Boolean = false,
    captureBusy: Boolean = false,
    amplitudeProvider: () -> Float = { 0f },
    onInkDone: (InkPage) -> Unit = {},
    onInkChange: (InkPage?) -> Unit = {},
    onInkClose: () -> Unit = {},
    inkRevision: Int = 0,
    quickCapture: Boolean = false,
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
    /** Optional instruction shown by the lock-screen host. */
    bottomHint: String? = null,
    dateLabel: String = "",
    /** True when a routing rule files this tag; the pill only names tags that route. */
    isTagRouted: (String) -> Boolean = { false },
) {
    val topBarInsets = topInsetPx?.let { WindowInsets(0, it, 0, 0) } ?: TopAppBarDefaults.windowInsets
    var note by remember { mutableStateOf(initialText) }
    val focusRequester = remember { FocusRequester() }
    var mode by remember { mutableStateOf(initialMode) }
    // "Saved" pill: label plus a counter so two identical saves still restart the timer.
    var savedLabel by remember { mutableStateOf("") }
    var savedVisible by remember { mutableStateOf(false) }
    var savedTick by remember { mutableStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current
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
        containerColor = if (LocalReadingOptions.current != null) MaterialTheme.colorScheme.surface
            else MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    if (mode == "text" && !showCloseWhenText) OffnoteTitle(textTitle)
                    else Text(
                        when (mode) {
                            "ink" -> "Ink note"
                            "voice" -> "Recording"
                            else -> textTitle
                        },
                    )
                },
                actions = {
                    SavedPill(savedVisible, savedLabel, Modifier.widthIn(max = 160.dp).padding(end = 8.dp))
                },
                navigationIcon = {
                    if (mode != "text" || showCloseWhenText) {
                        IconButton(onClick = {
                            when (mode) {
                                "voice" -> {
                                    if (quickCapture) onDismiss() else {
                                        if (isRecording) onVoiceStop()
                                        mode = "text"
                                    }
                                }
                                "ink" -> if (quickCapture) onDismiss() else {
                                    onInkClose()
                                    mode = "text"
                                }
                                else -> onDismiss()
                            }
                        }, enabled = !captureBusy) {
                            Icon(Icons.Filled.Close, contentDescription = if (quickCapture) "Save and close" else "Close")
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
        // The bottom bar is the last item of this column, so it rides directly
        // on top of the keyboard and the field above it shrinks to fit.
        val showBottomBar = mode == "text" && showNotesButton && showSettings
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                // Voice and permission errors stay visible above the editor.
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp)) }
            }
            when (mode) {
                "ink" -> {
                    key(inkRevision) {
                        InkCanvas(
                            onDone = { page ->
                                onInkDone(page)
                                if (!quickCapture) mode = "text"
                            },
                            onPageChange = onInkChange,
                            showClear = !quickCapture,
                            saving = captureBusy,
                            stylusEraseDown = stylusEraseDown,
                            pen = pen,
                            onPenChange = { pen = it },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                    Text(
                        "Write with a stylus; scroll with two fingers. Hold the pen's barrel button to erase. Done saves it as a picture note.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                "voice" -> {
                    Spacer(Modifier.weight(0.2f))
                    if (isRecording) {
                        val stop = {
                            onVoiceStop()
                            if (!quickCapture) mode = "text"
                        }
                        if (quickCapture) {
                            androidx.compose.ui.window.Dialog(
                                onDismissRequest = stop,
                                properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
                            ) { VoiceRecordingPanel(amplitudeProvider, stop) }
                        } else {
                            VoiceRecordingPanel(amplitudeProvider, stop)
                        }
                    } else if (!captureBusy) {
                        Button(onClick = {
                            if (micPermissionGranted) onVoiceStart()
                            else {
                                pendingVoice = true
                                onRequestMicPermission()
                            }
                        }) { Text("Start recording") }
                    } else {
                        CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                    }
                    Spacer(Modifier.weight(1f))
                }
                else -> {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        // Request focus in the same subcomposition as the attached field.
                        LaunchedEffect(focusToken) {
                            focusRequester.requestFocus()
                            if (focusToken > 0) keyboard?.show()
                        }
                        val showDate = dateLabel.isNotEmpty() && maxHeight >= 112.dp
                        Column(Modifier.align(Alignment.TopCenter).readingWidth().fillMaxSize().padding(horizontal = 6.dp)) {
                            if (showDate) {
                                Text(dateLabel, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 5.dp, bottom = 14.dp))
                            }
                            val writing = noteTextStyle(MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 20.sp, lineHeight = 31.sp, letterSpacing = (-0.2).sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            ))
                            BasicTextField(
                                value = note,
                                onValueChange = {
                                    note = it
                                    onTextChange(it)
                                },
                                textStyle = writing,
                                visualTransformation = tagTransformation(),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                modifier = Modifier.fillMaxWidth().weight(1f)
                                    .focusRequester(focusRequester)
                                    .semantics { contentDescription = "Note text" }
                                    .onPreviewKeyEvent { event ->
                                        when {
                                            event.type != KeyEventType.KeyDown -> false
                                            isSaveKey(event) -> { doSave(); true }
                                            isDismissKey(event) -> { onDismiss(); true }
                                            else -> false
                                        }
                                    },
                                readOnly = captureBusy,
                                decorationBox = { inner ->
                                    Box(Modifier.fillMaxSize()) {
                                        if (note.isEmpty()) {
                                            Text("What's on your mind?", style = writing,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                    }
                    if (bottomHint != null) {
                        Text(bottomHint, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val labels = maxWidth >= 280.dp * LocalDensity.current.fontScale
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            CaptureTool("Ink", OffnoteIcons.Pen, labels) { if (!captureBusy) mode = "ink" }
                            CaptureTool("Voice", OffnoteIcons.Mic, labels) {
                                if (captureBusy) return@CaptureTool
                                if (!micPermissionGranted) {
                                    mode = "voice"
                                    pendingVoice = true
                                    onRequestMicPermission()
                                } else {
                                    onVoiceStart()
                                    mode = "voice"
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = { doSave() },
                                enabled = note.isNotBlank() && !captureBusy,
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(7.dp))
                                Text("Save")
                            }
                        }
                    }
                }
            }
        }
        if (showBottomBar) {
            OffnoteBottomBar(
                onSearch = onSearch,
                onNotes = onOutbox,
                onSettings = onSettings,
                waitingCount = waitingCount,
                windowInsets = WindowInsets(0),
            )
        }
        }
    }
}

@Composable
private fun CaptureTool(label: String, icon: ImageVector, showLabel: Boolean, onClick: () -> Unit) {
    if (showLabel) {
        TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(label)
        }
    } else {
        IconButton(onClick = onClick) { Icon(icon, contentDescription = "$label note") }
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
    /** Short calendar date alongside Today or Yesterday. */
    val shortDate: String = "",
)
