package com.offnote.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Stylus ink (stylus-only) and voice-recording UI for the capture screen.
 * Platform-neutral: the ink strokes are handed to the host as [InkPage]
 * (the host renders them to a PNG), and the voice panel polls amplitude
 * from the host's recorder. Ink accepts only stylus pointers — fingers
 * never draw — and the stylus barrel button (passed in as
 * [InkCanvas]'s `stylusEraseDown`) or an eraser tip erases strokes.
 */

/** One pen stroke: per-point positions and widths (px), and its color. */
data class InkStroke(val points: List<Offset>, val widths: List<Float>, val colorArgb: Long)

/** A finished ink page handed to the host for rendering/saving. */
data class InkPage(
    val strokes: List<InkStroke>,
    val widthPx: Float,
    val heightPx: Float,
    val backgroundArgb: Long,
)

enum class PenStyle(val label: String) {
    /** Even line; pressure only nudges the width. */
    Ballpoint("Ballpoint"),

    /** Calligraphic: a slanted nib (thin/thick by direction) plus pressure. */
    Fountain("Fountain"),
}

/** One color choice in the pen panel. `argb == null` = the theme's ink color. */
data class PenColor(val name: String, val argb: Long?)

val PenColors = listOf(
    PenColor("Ink", null),
    PenColor("Blue", 0xFF1E5BD8),
    PenColor("Red", 0xFFD32F2F),
    PenColor("Green", 0xFF2E7D32),
    PenColor("Purple", 0xFF7E57C2),
    PenColor("Orange", 0xFFEF6C00),
)

/** Pen settings, hoisted by the capture screen so they survive leaving ink mode. */
data class PenSettings(
    val style: PenStyle = PenStyle.Ballpoint,
    val ballpointWidthDp: Float = 2f,
    val fountainWidthDp: Float = 4f,
    val color: PenColor = PenColors.first(),
) {
    val widthDp: Float get() = if (style == PenStyle.Ballpoint) ballpointWidthDp else fountainWidthDp
    fun withWidth(dp: Float): PenSettings =
        if (style == PenStyle.Ballpoint) copy(ballpointWidthDp = dp) else copy(fountainWidthDp = dp)
}

const val PEN_MIN_WIDTH_DP = 1f
const val PEN_MAX_WIDTH_DP = 12f

/**
 * Full-screen writing surface with a growing page: the page extends
 * downward as the pen approaches its bottom edge. Ink is **stylus-only**
 * (fingers never draw) and the view **never moves on its own**: the page
 * scrolls only with **two fingers**. A palm resting on the screen while
 * writing is ignored. Holding the stylus barrel button (or using an
 * eraser tip) erases strokes under the pen, including mid-stroke.
 */
// change.historical (batched stylus samples) is still marked experimental.
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun InkCanvas(
    onDone: (InkPage) -> Unit,
    stylusEraseDown: Boolean = false,
    pen: PenSettings = PenSettings(),
    onPenChange: (PenSettings) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val strokes = remember { mutableStateListOf<InkStroke>() }
    val current = remember { mutableStateOf<InkStroke?>(null) }
    // The gesture coroutine is long-lived: read the latest values through
    // rememberUpdatedState (a plain captured value would freeze).
    val stylusErase = rememberUpdatedState(stylusEraseDown)
    val themeInk = MaterialTheme.colorScheme.onSurface
    val background = MaterialTheme.colorScheme.surface
    val density = LocalDensity.current.density
    val penNow = rememberUpdatedState(pen)
    val themeInkNow = rememberUpdatedState(themeInk)
    var fingerHint by remember { mutableStateOf(false) }
    if (fingerHint) {
        LaunchedEffect(fingerHint) {
            delay(2200)
            fingerHint = false
        }
    }
    var penPanelOpen by remember { mutableStateOf(false) }
    // Content offset in px (manual scroll; the page is not a Scrollable).
    var scrollOffset by remember { mutableStateOf(0f) }
    val eraseRadiusPx = with(LocalDensity.current) { 18.dp.toPx() }
    // Page height in px; grows as the writing approaches the bottom edge.
    var pageHeightPx by remember { mutableStateOf(-1f) }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewportHeightPx = with(LocalDensity.current) { maxHeight.toPx() }
            val pageWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
            if (pageHeightPx < 0) pageHeightPx = viewportHeightPx

            Box(
                Modifier
                    .fillMaxSize()
                    .clip(MaterialTheme.shapes.large),
            ) {
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .height(with(LocalDensity.current) { pageHeightPx.toDp() })
                        // The canvas holds the full page; the window shows a
                        // scrollOffset slice of it (manual scroll).
                        .offset { IntOffset(0, -scrollOffset.roundToInt()) }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                fun isStylus(t: PointerType) = t == PointerType.Stylus || t == PointerType.Eraser
                                fun maxScroll(): Float = (pageHeightPx - viewportHeightPx).coerceAtLeast(0f)

                                // The active stylus pointer (null = none down).
                                var stylusId: PointerId? = null
                                var erasing = false
                                var usedStylus = false
                                var scrolled = false
                                val pts = mutableListOf<Offset>()
                                val ws = mutableListOf<Float>()
                                var strokeColor = 0L

                                fun commitStroke() {
                                    if (!erasing && pts.size >= 2) strokes.add(InkStroke(pts.toList(), ws.toList(), strokeColor))
                                    pts.clear()
                                    ws.clear()
                                    current.value = null
                                }

                                fun addPoint(pos: Offset, pressure: Float) {
                                    val p = penNow.value
                                    val base = p.widthDp * density
                                    val prev = pts.lastOrNull()
                                    val w = when (p.style) {
                                        PenStyle.Ballpoint -> base * (0.85f + 0.3f * pressure.coerceIn(0f, 1f))
                                        PenStyle.Fountain -> {
                                            val nib = if (prev == null) {
                                                0.6f
                                            } else {
                                                // Nib held at 45°: strokes along the nib are
                                                // thin, strokes across it are thick.
                                                val angle = atan2(pos.y - prev.y, pos.x - prev.x)
                                                0.3f + 0.9f * abs(sin(angle - (PI / 4).toFloat()))
                                            }
                                            val target = base * nib * (0.6f + 0.8f * pressure.coerceIn(0f, 1f))
                                            // Smooth so the width flows instead of flickering.
                                            ws.lastOrNull()?.let { it * 0.6f + target * 0.4f } ?: target
                                        }
                                    }
                                    pts.add(pos)
                                    ws.add(w.coerceAtLeast(0.5f))
                                }

                                fun handleStylus(change: PointerInputChange) {
                                    val pos = change.position
                                    // Barrel button or eraser tip at any point: erase,
                                    // dropping the stroke in progress.
                                    erasing = erasing || stylusErase.value || change.type == PointerType.Eraser
                                    if (erasing) {
                                        pts.clear()
                                        ws.clear()
                                        current.value = null
                                        eraseNear(strokes, pos, eraseRadiusPx)
                                        return
                                    }
                                    if (pts.isNotEmpty() && change.positionChange() == Offset.Zero) return
                                    for (h in change.historical) {
                                        if (pts.lastOrNull() != h.position) addPoint(h.position, change.pressure)
                                    }
                                    if (pts.lastOrNull() != pos) addPoint(pos, change.pressure)
                                    current.value = InkStroke(pts.toList(), ws.toList(), strokeColor)
                                    // Grow the page before the pen runs out of room.
                                    // The view itself never follows the pen: scrolling
                                    // is two-finger only.
                                    if (pos.y > pageHeightPx - 80f) pageHeightPx += viewportHeightPx / 2f
                                }

                                fun process(changes: List<PointerInputChange>) {
                                    val active = stylusId?.let { id -> changes.firstOrNull { it.id == id } }
                                    if (active != null) {
                                        if (active.pressed) {
                                            handleStylus(active)
                                        } else {
                                            commitStroke()
                                            stylusId = null
                                        }
                                    } else {
                                        val stylusDown = changes.firstOrNull { it.pressed && isStylus(it.type) }
                                        if (stylusDown != null) {
                                            // Stylus down (possibly after a palm/finger
                                            // landed first): start a new stroke.
                                            stylusId = stylusDown.id
                                            usedStylus = true
                                            erasing = false
                                            strokeColor = penNow.value.color.argb ?: themeInkNow.value.toArgbLong()
                                            handleStylus(stylusDown)
                                        } else {
                                            // No stylus: two or more fingers scroll the
                                            // page; a single finger (or palm) does nothing.
                                            val touches = changes.filter { it.pressed && it.type == PointerType.Touch }
                                            if (touches.size >= 2) {
                                                val dy = touches.map { it.positionChange().y }.average().toFloat()
                                                scrollOffset = (scrollOffset - dy).coerceIn(0f, maxScroll())
                                                scrolled = true
                                            }
                                        }
                                    }
                                    changes.forEach { it.consume() }
                                }

                                val down = awaitFirstDown()
                                process(listOf(down))
                                while (true) {
                                    val event = awaitPointerEvent()
                                    process(event.changes)
                                    if (event.changes.none { it.pressed }) break
                                }
                                commitStroke()
                                // A plain finger tap/drag: remind that ink needs a stylus.
                                if (!usedStylus && !scrolled && !isStylus(down.type)) fingerHint = true
                            }
                        },
                ) {
                    drawInk(strokes + listOfNotNull(current.value))
                }
            }

            // Pen controls: style chips + a color/width button that opens
            // the panel. Own row at the top; the bottom bar is full.
            Column(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier
                        .clip(MaterialTheme.shapes.extraLarge)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PenStyle.entries.forEach { style ->
                        FilterChip(
                            selected = pen.style == style,
                            onClick = { onPenChange(pen.copy(style = style)) },
                            label = { Text(style.label, maxLines = 1) },
                            modifier = Modifier.semantics { contentDescription = "${style.label} pen" },
                        )
                    }
                    val dotColor = pen.color.argb?.let { Color(it.toInt()) } ?: themeInk
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .semantics { contentDescription = "Pen color and width" }
                            .clickable { penPanelOpen = !penPanelOpen },
                        contentAlignment = Alignment.Center,
                    ) {
                        // The dot previews color and (roughly) width.
                        val dotSize = (6f + pen.widthDp * 1.6f).coerceAtMost(26f).dp
                        Box(Modifier.size(dotSize).clip(CircleShape).background(dotColor))
                    }
                }
                if (penPanelOpen) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 2.dp,
                        modifier = Modifier.widthIn(max = 320.dp),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PenColors.forEach { c ->
                                    val swatch = c.argb?.let { Color(it.toInt()) } ?: themeInk
                                    val selected = c == pen.color
                                    Box(
                                        Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(swatch)
                                            .border(
                                                if (selected) 3.dp else 1.dp,
                                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                                CircleShape,
                                            )
                                            .semantics {
                                                contentDescription = "Color: ${c.name}"
                                                this.selected = selected
                                            }
                                            .clickable { onPenChange(pen.copy(color = c)) },
                                    )
                                }
                            }
                            Text(
                                "${pen.style.label} width: ${(pen.widthDp * 10).roundToInt() / 10f} dp",
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Slider(
                                value = pen.widthDp,
                                onValueChange = { onPenChange(pen.withWidth(it)) },
                                valueRange = PEN_MIN_WIDTH_DP..PEN_MAX_WIDTH_DP,
                                modifier = Modifier.semantics { contentDescription = "Pen width" },
                            )
                        }
                    }
                }
            }

            // Finger-input hint: ink is stylus-only.
            if (fingerHint) {
                Surface(
                    Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ) {
                    Text(
                        "Ink notes need a stylus — scroll with two fingers.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }

            // Floating toolbar: undo / clear / (erasing) / done. Compact on
            // purpose: anything wider overflows the phone's width and the
            // Done button gets clipped.
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.TextButton(
                    onClick = { strokes.removeLastOrNull() },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                ) { Text("Undo", maxLines = 1) }
                androidx.compose.material3.TextButton(
                    onClick = { strokes.clear() },
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                ) { Text("Clear", maxLines = 1) }
                if (stylusEraseDown) {
                    // Barrel button held: this end of the gesture is erasing.
                    Text(
                        "Erasing",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                Spacer(Modifier.width(2.dp))
                androidx.compose.material3.Button(
                    onClick = {
                        if (strokes.isNotEmpty()) {
                            onDone(
                                InkPage(
                                    strokes = strokes.toList(),
                                    widthPx = pageWidthPx,
                                    heightPx = pageHeightPx,
                                    backgroundArgb = background.toArgbLong(),
                                ),
                            )
                        }
                    },
                    modifier = Modifier.widthIn(min = 76.dp),
                ) { Text("Done", maxLines = 1) }
            }
        }
    }
}

/** Removes every stroke whose body passes within [radiusPx] of [pos]. */
private fun eraseNear(strokes: MutableList<InkStroke>, pos: Offset, radiusPx: Float) {
    strokes.removeAll { stroke ->
        stroke.points.any { p -> (p - pos).getDistance() <= radiusPx }
    }
}

private fun DrawScope.drawInk(strokes: List<InkStroke>) {
    for (stroke in strokes) {
        val color = Color(stroke.colorArgb.toInt())
        val pts = stroke.points
        for (i in 0 until pts.size - 1) {
            drawLine(
                color = color,
                start = pts[i],
                end = pts[i + 1],
                strokeWidth = (stroke.widths[i] + stroke.widths[i + 1]) / 2f,
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun Color.toArgbLong(): Long = this.toArgb().toLong() and 0xFFFF_FFFFL

/**
 * What to do with a stopped recording, picked in [VoiceSaveChoiceDialog]
 * or skipped when Settings names a default. "later" and "now" both queue
 * the row as pending; "now" additionally kicks the transcriber right away.
 */
enum class VoiceSaveChoice { NOW, LATER, NEVER }

/**
 * After Stop: write the words down now, keep the audio and do it later, or
 * keep audio only. Dismissing (back, tap outside) keeps the audio queued for
 * later - a stopped recording is never dropped by accident.
 */
@Composable
fun VoiceSaveChoiceDialog(
    serviceConfigured: Boolean,
    onChoice: (VoiceSaveChoice) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onChoice(VoiceSaveChoice.LATER) },
        title = { Text("Recording stopped") },
        text = {
            Text(
                if (serviceConfigured) "Write down the words now, or keep the audio and do it later?"
                else "No transcription service is set up yet. Keeping the audio - the words can be written down once one is.",
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onChoice(VoiceSaveChoice.NOW) },
                enabled = serviceConfigured,
            ) { Text("Write words now") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onChoice(VoiceSaveChoice.NEVER) }) { Text("Audio only") }
                TextButton(onClick = { onChoice(VoiceSaveChoice.LATER) }) { Text("Save audio") }
            }
        },
    )
}

/**
 * Voice recording panel: timer, live waveform (bars = real microphone
 * amplitude, polled ~10x/second), stop and cancel.
 */
@Composable
fun VoiceRecordingPanel(
    amplitudeProvider: () -> Float,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val amplitudes = remember { mutableStateListOf<Float>() }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    val errorColor = MaterialTheme.colorScheme.error
    val barColor = MaterialTheme.colorScheme.primary

    LaunchedEffect(Unit) {
        while (true) {
            amplitudes.add(amplitudeProvider())
            while (amplitudes.size > 48) amplitudes.removeAt(0)
            delay(100)
        }
    }
    // The panel composes the moment recording starts, so counting ticks
    // here tracks the recording length.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            elapsedSeconds++
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Blinking dot while recording.
                var bright by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(500)
                        bright = !bright
                    }
                }
                Box(
                    Modifier
                        .size(12.dp)
                        .background(if (bright) errorColor else errorColor.copy(alpha = 0.3f), androidx.compose.foundation.shape.CircleShape),
                )
                Text("Recording", style = MaterialTheme.typography.labelLarge, color = errorColor)
            }

            val mm = (elapsedSeconds / 60).toString().padStart(2, '0')
            val ss = (elapsedSeconds % 60).toString().padStart(2, '0')
            Text("$mm:$ss", style = MaterialTheme.typography.headlineMedium)

            // Live waveform: the last few seconds of microphone loudness.
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(72.dp),
            ) {
                val n = amplitudes.size
                if (n > 1) {
                    val barWidth = 5.dp.toPx()
                    val gap = 3.dp.toPx()
                    val count = minOf(n, (size.width / (barWidth + gap)).toInt())
                    val visible = amplitudes.takeLast(count)
                    val centerX = size.width / 2f
                    val midY = size.height / 2f
                    val maxBar = size.height * 0.9f
                    visible.forEachIndexed { i, a ->
                        val h = (maxBar * (0.08f + 0.92f * a)).coerceAtLeast(4.dp.toPx())
                        val x = centerX - (count * (barWidth + gap)) / 2f + i * (barWidth + gap)
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x, midY - h / 2f),
                            size = androidx.compose.ui.geometry.Size(barWidth, h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.OutlinedButton(
                    onClick = onCancel,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.height(48.dp),
                ) { Text("Cancel") }
                androidx.compose.material3.Button(
                    onClick = onStop,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = errorColor,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.height(56.dp),
                ) { Text("Stop") }
            }
        }
    }
}

