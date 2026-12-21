package com.offnote.shared

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/*
 * Vector icons not in the core Material icon set. Path data comes from
 * Material Symbols / Material Icons (Apache License 2.0, Google). Drawn black;
 * Icon() tints them.
 */
object OffnoteIcons {
    val Tag by lazy {
        icon("Tag", "M9 3h2L8 21H6zM16 3h2l-3 18h-2zM4 8h17v2H4zM3 14h17v2H3z")
    }
    val Grid by lazy {
        icon("Grid", "M3 3h8v8H3zM5 5v4h4V5zM13 3h8v8h-8zM15 5v4h4V5z" +
            "M3 13h8v8H3zM5 15v4h4v-4zM13 13h8v8h-8zM15 15v4h4v-4z")
    }
    val Note by lazy {
        icon("Note", "M7 2h10q4 0 4 4v12q0 4-4 4H7q-4 0-4-4V6q0-4 4-4z" +
            "M7 4q-2 0-2 2v12q0 2 2 2h10q2 0 2-2V6q0-2-2-2zM8 7h8v2H8zM8 11h5v2H8zM8 15h8v2H8z")
    }

    private fun icon(name: String, path: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black)).build()

    val Mic: ImageVector by lazy {
        icon(
            "Mic",
            "M12,14c1.66,0 3,-1.34 3,-3V5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z" +
                "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11H5c0,3.41 2.72,6.23 6,6.72V21h2v-3.28" +
                "c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
        )
    }

    val Pen: ImageVector by lazy {
        icon(
            "Pen",
            "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25z" +
                "M20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0" +
                "l-1.83,1.83 3.75,3.75 1.83,-1.83z",
        )
    }

    val Pin: ImageVector by lazy {
        icon(
            "Pin",
            "M16,9V4l1,0c0.55,0 1,-0.45 1,-1v0c0,-0.55 -0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3v0" +
                "c0,0.55 0.45,1 1,1l1,0v5c0,1.66 -1.34,3 -3,3h0v2h5.97v7l1,1l1,-1v-7H19v-2h0" +
                "C17.34,12 16,10.66 16,9z",
        )
    }
}
