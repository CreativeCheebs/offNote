package com.offnote.shared

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Outline icons from the Settings mockup. */
internal object SettingsIcons {
    val Back by lazy { outline("Back", "M4 12h16M11 5l-7 7 7 7", autoMirror = true) }
    val Down by lazy { outline("Down", "M7 10l5 5 5-5") }
    val Person by lazy { outline("Person", "M16 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0M4 20c0-7 16-7 16 0") }
    val Theme by lazy { outline("Theme", "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 3v18") }
    val Lock by lazy { outline("Lock", "M5 10h14v11H5ZM8 10V7a4 4 0 0 1 8 0v3M12 14v3") }
    val Send by lazy { outline("Send", "M3 3l18 9-18 9 3-9Z M6 12h15", autoMirror = true) }
    val More by lazy { outline("More", "M5 12h.5M12 12h.5M19 12h.5") }

    private fun outline(name: String, path: String, autoMirror: Boolean = false): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = autoMirror,
        ).addPath(
            pathData = addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}
