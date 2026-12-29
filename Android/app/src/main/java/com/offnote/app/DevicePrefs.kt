package com.offnote.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import com.offnote.shared.OffnoteTheme
import com.offnote.shared.readingColorScheme
import com.offnote.shared.settings.AppearancePrefs
import com.offnote.shared.settings.ReadingOptions

/**
 * Device-only preferences: theme, what the launcher icon opens, and
 * whether voice recordings are uploaded to the sync server. Plain
 * SharedPreferences, never config.yaml, so they do not travel with an
 * exported or scanned config. Values are Compose state, so every open screen
 * follows a change made in Settings at once.
 */
object DevicePrefs {
    private const val FILE = "offnote_device_prefs"
    private const val KEY_THEME = "theme"
    private const val KEY_OPEN_APP_TO = "open_app_to"
    private const val KEY_TIMELINE = "notes_timeline"
    private const val KEY_SYNC_AUDIO = "sync_audio"
    private const val KEY_STORAGE_FULL = "storage_full_notice"

    var theme by mutableStateOf(AppearancePrefs.THEME_SYSTEM)
        private set
    private var readingOptionsByTheme by mutableStateOf<Map<String, ReadingOptions>>(emptyMap())
    val readingOptions: ReadingOptions?
        get() = readingOptionsByTheme[theme]
    var openAppTo by mutableStateOf(AppearancePrefs.OPEN_NEW_NOTE)
        private set
    var syncAudioState by mutableStateOf(true)
        private set
    var timeline by mutableStateOf(false)
        private set

    @Volatile
    private var loaded = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Reads the stored values once per process; cheap after that. */
    fun load(context: Context) {
        if (loaded) return
        val sp = prefs(context)
        theme = AppearancePrefs.parseTheme(sp.getString(KEY_THEME, null), Build.VERSION.SDK_INT)
        readingOptionsByTheme = AppearancePrefs.READING_THEMES.associateWith { profile ->
            ReadingOptions.fromStored(
                size = sp.getString("reading_${profile}_size", null),
                spacing = sp.getString("reading_${profile}_spacing", null),
                typeface = sp.getString("reading_${profile}_typeface", null),
                strongerContrast = sp.getBoolean("reading_${profile}_stronger_contrast", false),
            )
        }
        openAppTo = AppearancePrefs.parseOpenAppTo(sp.getString(KEY_OPEN_APP_TO, null))
        syncAudioState = sp.getBoolean(KEY_SYNC_AUDIO, true)
        timeline = sp.getBoolean(KEY_TIMELINE, false)
        loaded = true
    }

    fun setTheme(context: Context, value: String) {
        val parsed = AppearancePrefs.parseTheme(value, Build.VERSION.SDK_INT)
        prefs(context).edit().putString(KEY_THEME, parsed).apply()
        theme = parsed
    }

    fun setReadingOptions(context: Context, value: ReadingOptions) {
        val profile = theme
        if (profile !in AppearancePrefs.READING_THEMES) return
        prefs(context).edit()
            .putString("reading_${profile}_size", value.size.id)
            .putString("reading_${profile}_spacing", value.spacing.id)
            .putString("reading_${profile}_typeface", value.typeface.id)
            .putBoolean("reading_${profile}_stronger_contrast", value.strongerContrast)
            .apply()
        readingOptionsByTheme = readingOptionsByTheme + (profile to value)
    }

    fun setOpenAppTo(context: Context, value: String) {
        val parsed = AppearancePrefs.parseOpenAppTo(value)
        prefs(context).edit().putString(KEY_OPEN_APP_TO, parsed).apply()
        openAppTo = parsed
    }

    fun setTimeline(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_TIMELINE, value).apply()
        timeline = value
    }

    /** "Sync audio recordings" (default on). Read straight from storage: workers call it too. */
    fun syncAudio(context: Context): Boolean = prefs(context).getBoolean(KEY_SYNC_AUDIO, true)

    fun setSyncAudio(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SYNC_AUDIO, value).apply()
        syncAudioState = value
    }

    /** Set by sync when the server's storage for recordings is full; shown once in Settings. */
    fun noteStorageFull(context: Context) {
        prefs(context).edit().putBoolean(KEY_STORAGE_FULL, true).apply()
    }

    /** True once after [noteStorageFull]; reading clears it. */
    fun takeStorageFullNotice(context: Context): Boolean {
        val sp = prefs(context)
        if (!sp.getBoolean(KEY_STORAGE_FULL, false)) return false
        sp.edit().remove(KEY_STORAGE_FULL).apply()
        return true
    }

    /** Resolved dark flag for screens drawn without Compose (QR scanner, window bars). */
    fun isDark(context: Context): Boolean {
        load(context)
        val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return AppearancePrefs.resolveDark(theme, systemDark)
    }
}

/**
 * Apply the device's reading profile, built-in colours or Android 12+
 * wallpaper colours. Also keep the status and navigation bar
 * icons readable on the chosen background.
 */
@Composable
fun OffnoteAppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    DevicePrefs.load(context)
    val theme = DevicePrefs.theme
    val readingOptions = DevicePrefs.readingOptions
    val dark = AppearancePrefs.resolveDark(theme, isSystemInDarkTheme())
    val scheme = if (theme == AppearancePrefs.THEME_WALLPAPER && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else readingOptions?.let { readingColorScheme(theme, it.strongerContrast) }
    val view = LocalView.current
    // Android 15+ draws every screen edge to edge with see-through bars, so
    // the bar icons must follow the theme. Older versions keep their own
    // coloured bars and the system's icon colour.
    if (!view.isInEditMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        SideEffect {
            val window = (context as? Activity)?.window ?: return@SideEffect
            WindowInsetsControllerCompat(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    OffnoteTheme(darkTheme = dark, colorScheme = scheme, readingOptions = readingOptions, content = content)
}
