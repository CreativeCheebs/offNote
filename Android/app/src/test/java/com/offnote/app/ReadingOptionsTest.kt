package com.offnote.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.offnote.shared.readingColorScheme
import com.offnote.shared.settings.AppearancePrefs
import com.offnote.shared.settings.NoteSize
import com.offnote.shared.settings.NoteSpacing
import com.offnote.shared.settings.NoteTypeface
import com.offnote.shared.settings.ReadingOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingOptionsTest {
    @Test
    fun missingOrUnknownPreferencesUseDefaults() {
        val defaults = ReadingOptions()
        assertEquals(18, defaults.size.sizeSp)
        assertEquals(1.7f, defaults.spacing.multiplier, 0f)
        assertEquals(NoteTypeface.SansSerif, defaults.typeface)
        assertFalse(defaults.strongerContrast)
        assertEquals(defaults, ReadingOptions.fromStored(null, null, null, false))
        assertEquals(defaults.copy(strongerContrast = true), ReadingOptions.fromStored("bad", "", "mono", true))
    }

    @Test
    fun valuesLoadIndependently() {
        val restored = ReadingOptions.fromStored("extra_large", "compact", "serif", true)
        assertEquals(ReadingOptions(NoteSize.ExtraLarge, NoteSpacing.Compact, NoteTypeface.Serif, true), restored)
        assertEquals(listOf(18, 21, 24), NoteSize.entries.map { it.sizeSp })
        assertEquals(listOf(1.4f, 1.7f, 2.0f), NoteSpacing.entries.map { it.multiplier })
    }

    @Test
    fun readingPalettesMeetTextAndControlContrast() {
        for (theme in AppearancePrefs.READING_THEMES) {
            val standard = checkNotNull(readingColorScheme(theme, strongerContrast = false))
            val enhanced = checkNotNull(readingColorScheme(theme, strongerContrast = true))
            for (scheme in listOf(standard, enhanced)) {
                for (background in listOf(scheme.background, scheme.surface, scheme.primaryContainer)) {
                    for (foreground in listOf(scheme.onSurface, scheme.onSurfaceVariant, scheme.primary, scheme.error, scheme.secondary, scheme.tertiary)) {
                        assertTrue("$theme text contrast", contrast(foreground, background) >= 4.5f)
                    }
                    assertTrue("$theme control outline contrast", contrast(scheme.outline, background) >= 3f)
                }
                assertTrue("$theme selected control contrast", contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
                assertTrue("$theme retry control contrast", contrast(scheme.onTertiary, scheme.tertiary) >= 4.5f)
                assertFalse("$theme waiting and sent should differ", scheme.tertiary == scheme.secondary)
                assertTrue("$theme error button contrast", contrast(scheme.onError, scheme.error) >= 4.5f)
                assertTrue("$theme inverse surface contrast", contrast(scheme.inverseOnSurface, scheme.inverseSurface) >= 4.5f)
            }
            assertTrue(contrast(enhanced.onSurface, enhanced.surface) > contrast(standard.onSurface, standard.surface))
            assertEquals(standard.surface, enhanced.surface)
        }
        assertNull(readingColorScheme(AppearancePrefs.THEME_SYSTEM, strongerContrast = true))
    }

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance() + .05f
        val b = second.luminance() + .05f
        return maxOf(a, b) / minOf(a, b)
    }
}
