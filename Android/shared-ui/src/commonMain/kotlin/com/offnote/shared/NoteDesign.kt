package com.offnote.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.offnote.shared.settings.SettingsLogic

/** The two sheets on the capture and Notes screens also follow wallpaper colours. */
@Composable
internal fun OffnoteTitle(title: String) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Canvas(Modifier.size(30.dp)) {
            val sheet = Size(20.dp.toPx(), 26.dp.toPx())
            val corner = CornerRadius(5.dp.toPx())
            rotate(14f) { drawRoundRect(colors.tertiaryContainer, Offset(8.dp.toPx(), 1.dp.toPx()), sheet, corner) }
            rotate(-9f) {
                drawRoundRect(colors.primary, Offset(3.dp.toPx(), 3.dp.toPx()), sheet, corner)
                for (line in 0..2) {
                    val y = (11 + 5 * line).dp.toPx()
                    drawLine(colors.onPrimary, Offset(8.dp.toPx(), y),
                        Offset(if (line == 1) 15.dp.toPx() else 18.dp.toPx(), y), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() },
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Only style the existing text. Cursor offsets, selection and the stored note stay unchanged. */
internal fun highlightedNote(
    text: AnnotatedString,
    color: Color,
    onTag: ((String) -> Unit)? = null,
    underlineLinks: Boolean = false,
): AnnotatedString = buildAnnotatedString {
    append(text)
    val style = SpanStyle(
        color = color,
        fontWeight = FontWeight.Medium,
        textDecoration = if (underlineLinks && onTag != null) TextDecoration.Underline else null,
    )
    SettingsLogic.forEachTag(text.text) { start, end ->
        addStyle(style, start, end)
        if (onTag != null) {
            val tag = text.text.substring(start + 1, end)
            addLink(LinkAnnotation.Clickable(tag, linkInteractionListener = { onTag(tag) }), start, end)
        }
    }
}

@Composable
internal fun tagTransformation(): VisualTransformation {
    val color = MaterialTheme.colorScheme.primary
    return remember(color) {
        VisualTransformation { text -> TransformedText(highlightedNote(text, color), OffsetMapping.Identity) }
    }
}
