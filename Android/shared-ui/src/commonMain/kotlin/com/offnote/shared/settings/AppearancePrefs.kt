package com.offnote.shared.settings

/**
 * Device-only appearance choices (theme and what the launcher opens). They
 * live in plain device preferences on the host, never in config.yaml, so
 * they do not travel with an exported or scanned config.
 *
 * Pure Kotlin: no Android or Compose types, so it is unit-testable on the JVM.
 */
object AppearancePrefs {
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    /** Android 12+ "Material You" colours taken from the wallpaper. */
    const val THEME_WALLPAPER = "wallpaper"
    val THEMES = listOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK, THEME_WALLPAPER)

    const val OPEN_NEW_NOTE = "new_note"
    const val OPEN_NOTES = "notes"
    val OPEN_TARGETS = listOf(OPEN_NEW_NOTE, OPEN_NOTES)

    /** Wallpaper colours need Android 12 (API 31). */
    const val DYNAMIC_COLOR_MIN_SDK = 31

    fun dynamicColorAvailable(sdkInt: Int): Boolean = sdkInt >= DYNAMIC_COLOR_MIN_SDK

    /**
     * A stored theme value, or System when missing or unknown. Wallpaper
     * falls back to System on devices without dynamic colour (for example a
     * value restored onto an older phone).
     */
    fun parseTheme(raw: String?, sdkInt: Int): String = when (raw) {
        THEME_LIGHT, THEME_DARK -> raw
        THEME_WALLPAPER -> if (dynamicColorAvailable(sdkInt)) THEME_WALLPAPER else THEME_SYSTEM
        else -> THEME_SYSTEM
    }

    /** A stored "open app to" value, or New note (the original behaviour). */
    fun parseOpenAppTo(raw: String?): String = if (raw == OPEN_NOTES) OPEN_NOTES else OPEN_NEW_NOTE

    /** Dark or light: System and Wallpaper follow the device's dark mode. */
    fun resolveDark(theme: String, systemDark: Boolean): Boolean = when (theme) {
        THEME_LIGHT -> false
        THEME_DARK -> true
        else -> systemDark
    }

    /** Theme choices offered in Settings: Wallpaper only where it works. */
    fun themeOptions(sdkInt: Int): List<String> =
        if (dynamicColorAvailable(sdkInt)) THEMES else THEMES - THEME_WALLPAPER

    fun themeLabel(theme: String): String = when (theme) {
        THEME_LIGHT -> "Light"
        THEME_DARK -> "Dark"
        THEME_WALLPAPER -> "Wallpaper colours"
        else -> "System default"
    }

    fun openAppToLabel(target: String): String = if (target == OPEN_NOTES) "Notes" else "New note"

    /**
     * Whether a launch should go to the notes list instead of capture. Only a
     * fresh launcher tap with the Notes preference does; a restored screen,
     * a launch from Recents, or an explicit "new note" request always stays
     * on capture.
     */
    fun shouldOpenNotes(
        openAppTo: String,
        isLauncherIntent: Boolean,
        restoring: Boolean,
        fromHistory: Boolean,
        explicitCapture: Boolean,
    ): Boolean = openAppTo == OPEN_NOTES && isLauncherIntent && !restoring && !fromHistory && !explicitCapture
}
