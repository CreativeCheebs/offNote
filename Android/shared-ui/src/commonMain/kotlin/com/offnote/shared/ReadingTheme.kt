package com.offnote.shared

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.offnote.shared.settings.AppearancePrefs
import com.offnote.shared.settings.NoteTypeface
import com.offnote.shared.settings.ReadingOptions

private data class ReadingPalette(
    val page: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val selected: Color,
    val onAccent: Color,
    val strongInk: Color,
    val outline: Color,
    val line: Color,
    val error: Color,
    val success: Color,
    val attention: Color,
)

private val Paper = ReadingPalette(
    page = Color(0xFFE9E2D4), surface = Color(0xFFF3EDDF),
    ink = Color(0xFF50483B), muted = Color(0xFF655B4A),
    accent = Color(0xFF76492E), selected = Color(0xFFE2D3B9), onAccent = Color(0xFFFFF9ED),
    strongInk = Color(0xFF281F16), outline = Color(0xFF80715B), line = Color(0xFFD1C5AE),
    error = Color(0xFF942C30), success = Color(0xFF365D3F), attention = Color(0xFF76521C),
)

private val Sage = ReadingPalette(
    page = Color(0xFFCDD3C7), surface = Color(0xFFDCDED3),
    ink = Color(0xFF384B42), muted = Color(0xFF44584D),
    accent = Color(0xFF25583E), selected = Color(0xFFC2D1BF), onAccent = Color(0xFFF3F8EF),
    strongInk = Color(0xFF14261E), outline = Color(0xFF607366), line = Color(0xFFB1BCAD),
    error = Color(0xFF892F2D), success = Color(0xFF24553A), attention = Color(0xFF714916),
)

private val Night = ReadingPalette(
    page = Color(0xFF1A1B1B), surface = Color(0xFF232526),
    ink = Color(0xFFD2D0CA), muted = Color(0xFFB3B3AD),
    accent = Color(0xFFE1BF90), selected = Color(0xFF383733), onAccent = Color(0xFF352712),
    strongInk = Color(0xFFFAF9F6), outline = Color(0xFF858780), line = Color(0xFF424543),
    error = Color(0xFFFFAAA2), success = Color(0xFF94D6AE), attention = Color(0xFFE1BF90),
)

fun readingColorScheme(theme: String, strongerContrast: Boolean): ColorScheme? {
    val palette = when (theme) {
        AppearancePrefs.THEME_PAPER -> Paper
        AppearancePrefs.THEME_SAGE -> Sage
        AppearancePrefs.THEME_NIGHT -> Night
        else -> return null
    }
    val ink = if (strongerContrast) palette.strongInk else palette.ink
    val muted = if (strongerContrast) palette.strongInk else palette.muted
    val base = if (theme == AppearancePrefs.THEME_NIGHT) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = palette.accent,
        onPrimary = palette.onAccent,
        primaryContainer = palette.selected,
        onPrimaryContainer = ink,
        inversePrimary = palette.surface,
        secondary = palette.success,
        onSecondary = palette.onAccent,
        secondaryContainer = palette.selected,
        onSecondaryContainer = ink,
        tertiary = palette.attention,
        onTertiary = palette.onAccent,
        tertiaryContainer = palette.selected,
        onTertiaryContainer = ink,
        error = palette.error,
        onError = palette.onAccent,
        errorContainer = palette.selected,
        onErrorContainer = palette.error,
        background = palette.page,
        onBackground = ink,
        surface = palette.surface,
        onSurface = ink,
        surfaceVariant = palette.page,
        onSurfaceVariant = muted,
        surfaceTint = palette.page,
        inverseSurface = ink,
        inverseOnSurface = palette.surface,
        outline = if (strongerContrast) muted else palette.outline,
        outlineVariant = palette.line,
        surfaceDim = palette.page,
        surfaceBright = palette.surface,
        surfaceContainerLowest = palette.surface,
        surfaceContainerLow = palette.surface,
        surfaceContainer = palette.page,
        surfaceContainerHigh = palette.page,
        surfaceContainerHighest = palette.selected,
    )
}

internal val LocalReadingOptions = staticCompositionLocalOf<ReadingOptions?> { null }

@Composable
internal fun noteTextStyle(default: TextStyle): TextStyle {
    val options = LocalReadingOptions.current ?: return default
    return default.copy(
        fontFamily = if (options.typeface == NoteTypeface.Serif) FontFamily.Serif else FontFamily.SansSerif,
        fontSize = options.size.sizeSp.sp,
        lineHeight = options.spacing.multiplier.em,
        letterSpacing = 0.sp,
    )
}

// Limit long lines on tablets. Keep the measure relative to the scaled font.
@Composable
internal fun Modifier.readingWidth(): Modifier {
    val size = LocalReadingOptions.current?.size ?: return this
    return widthIn(max = with(LocalDensity.current) { size.sizeSp.sp.toDp() * 32 })
}
