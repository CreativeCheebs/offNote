package com.offnote.app

import com.offnote.shared.settings.RecordingMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** Recording quality names map to encoder settings; typos fall back safely. */
class AudioQualityTest {
    @Test
    fun voiceSaveMode_keepsConfiguredModesAndMapsLegacyAskToLater() {
        assertEquals(RecordingMode.NOW, RecordingMode.fromName("now"))
        assertEquals(RecordingMode.LATER, RecordingMode.fromName("later"))
        assertEquals(RecordingMode.NEVER, RecordingMode.fromName("never"))
        assertEquals(RecordingMode.LATER, RecordingMode.fromName("ask"))
        assertEquals(RecordingMode.LATER, RecordingMode.fromName(""))
    }

    @Test
    fun fromName_mapsKnownQualities() {
        assertEquals(AudioQuality.COMPACT, AudioQuality.fromName("compact"))
        assertEquals(AudioQuality.STANDARD, AudioQuality.fromName("standard"))
        assertEquals(AudioQuality.HIGH, AudioQuality.fromName("high"))
        assertEquals(AudioQuality.STANDARD, AudioQuality.fromName("Standard"))
    }

    @Test
    fun fromName_unknownFallsBackToStandard() {
        assertEquals(AudioQuality.STANDARD, AudioQuality.fromName("ultra"))
        assertEquals(AudioQuality.STANDARD, AudioQuality.fromName(""))
    }

    @Test
    fun encoderSettings_areSane() {
        // Compact must stay the cheapest; high the clearest.
        assertEquals(48_000, AudioQuality.COMPACT.bitRate)
        assertEquals(32_000, AudioQuality.COMPACT.sampleRate)
        assertEquals(96_000, AudioQuality.STANDARD.bitRate)
        assertEquals(44_100, AudioQuality.STANDARD.sampleRate)
        assertEquals(128_000, AudioQuality.HIGH.bitRate)
    }
}
