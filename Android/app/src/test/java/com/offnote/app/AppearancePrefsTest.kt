package com.offnote.app

import com.offnote.shared.settings.AppearancePrefs
import com.offnote.shared.settings.AppearancePrefs.OPEN_NEW_NOTE
import com.offnote.shared.settings.AppearancePrefs.OPEN_NOTES
import com.offnote.shared.settings.AppearancePrefs.THEME_DARK
import com.offnote.shared.settings.AppearancePrefs.THEME_LIGHT
import com.offnote.shared.settings.AppearancePrefs.THEME_SYSTEM
import com.offnote.shared.settings.AppearancePrefs.THEME_WALLPAPER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearancePrefsTest {
    // ---------------------------------------------------------------- theme

    @Test
    fun parseTheme_defaultsToSystem() {
        assertEquals(THEME_SYSTEM, AppearancePrefs.parseTheme(null, 34))
        assertEquals(THEME_SYSTEM, AppearancePrefs.parseTheme("", 34))
        assertEquals(THEME_SYSTEM, AppearancePrefs.parseTheme("purple", 34))
        assertEquals(THEME_LIGHT, AppearancePrefs.parseTheme("light", 26))
        assertEquals(THEME_DARK, AppearancePrefs.parseTheme("dark", 26))
    }

    @Test
    fun parseTheme_wallpaperNeedsAndroid12() {
        assertEquals(THEME_WALLPAPER, AppearancePrefs.parseTheme("wallpaper", 31))
        assertEquals(THEME_WALLPAPER, AppearancePrefs.parseTheme("wallpaper", 36))
        assertEquals(THEME_SYSTEM, AppearancePrefs.parseTheme("wallpaper", 30))
    }

    @Test
    fun dynamicColorAvailable_bySdk() {
        assertFalse(AppearancePrefs.dynamicColorAvailable(26))
        assertFalse(AppearancePrefs.dynamicColorAvailable(30))
        assertTrue(AppearancePrefs.dynamicColorAvailable(31))
    }

    @Test
    fun themeOptions_offerWallpaperOnlyWhereItWorks() {
        val reading = listOf("paper", "sage", "night")
        assertEquals(listOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK) + reading, AppearancePrefs.themeOptions(30))
        assertEquals(listOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK, THEME_WALLPAPER) + reading, AppearancePrefs.themeOptions(31))
    }

    @Test
    fun resolveDark_followsChoiceOrSystem() {
        assertFalse(AppearancePrefs.resolveDark(THEME_LIGHT, systemDark = true))
        assertTrue(AppearancePrefs.resolveDark(THEME_DARK, systemDark = false))
        assertTrue(AppearancePrefs.resolveDark(THEME_SYSTEM, systemDark = true))
        assertFalse(AppearancePrefs.resolveDark(THEME_SYSTEM, systemDark = false))
        // Wallpaper colours follow the system's dark mode.
        assertTrue(AppearancePrefs.resolveDark(THEME_WALLPAPER, systemDark = true))
        assertFalse(AppearancePrefs.resolveDark(THEME_WALLPAPER, systemDark = false))
    }

    @Test
    fun readingThemes_haveFixedPolarityAndWorkOnOldAndroidVersions() {
        for (profile in listOf("paper", "sage", "night")) {
            assertEquals(profile, AppearancePrefs.parseTheme(profile, 26))
            assertEquals(profile == "night", AppearancePrefs.resolveDark(profile, systemDark = false))
            assertEquals(profile == "night", AppearancePrefs.resolveDark(profile, systemDark = true))
        }
    }

    // --------------------------------------------------------- open app to

    @Test
    fun parseOpenAppTo_defaultsToNewNote() {
        assertEquals(OPEN_NEW_NOTE, AppearancePrefs.parseOpenAppTo(null))
        assertEquals(OPEN_NEW_NOTE, AppearancePrefs.parseOpenAppTo("list"))
        assertEquals(OPEN_NOTES, AppearancePrefs.parseOpenAppTo("notes"))
    }

    private fun route(
        pref: String = OPEN_NOTES,
        launcher: Boolean = true,
        restoring: Boolean = false,
        fromHistory: Boolean = false,
        explicitCapture: Boolean = false,
    ) = AppearancePrefs.shouldOpenNotes(pref, launcher, restoring, fromHistory, explicitCapture)

    @Test
    fun shouldOpenNotes_onlyFreshLauncherTapWithNotesPref() {
        assertTrue(route())
        assertFalse(route(pref = OPEN_NEW_NOTE))
    }

    @Test
    fun shouldOpenNotes_otherEntryPointsStayOnCapture() {
        assertFalse(route(launcher = false)) // widget, tile, notification, in-app intents
        assertFalse(route(restoring = true)) // process death / rotation restore
        assertFalse(route(fromHistory = true)) // reopened from Recents
        assertFalse(route(explicitCapture = true)) // New note from the list
    }
}
