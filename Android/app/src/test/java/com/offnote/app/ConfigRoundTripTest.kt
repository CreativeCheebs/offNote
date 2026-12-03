package com.offnote.app

import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.SettingsYaml
import com.offnote.shared.settings.UiConnection
import com.offnote.shared.settings.UiTranscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.yaml.snakeyaml.Yaml

/**
 * Saving from Settings must keep what this app does not edit: unknown
 * top-level sections, unknown per-connection and routing keys, every
 * `shortcuts` entry, the optional `version`, and the transcription section.
 * A config with a newer `version` major loads but is refused on save.
 */
class ConfigRoundTripTest {
    private val desktopYaml = """
        version: 1
        shortcuts:
          toggle_note: "Ctrl+Alt+N"
          save_note: "Ctrl+Enter"
          open_outbox: "Ctrl+Alt+O"
        transcription:
          base_url: "https://stt.example.com/v1"
          api_key: "k-123"
          model: "whisper-1"
          default_mode: "later"
          audio_quality: "compact"
        connections:
          - name: personal
            type: markdown
            path: "notes"
            future_flag: true
            tls:
              verify: false
          - name: wiki
            type: affine
            sidecar_url: "https://sidecar.example.com"
            sidecar_token: "tok"
            sidecar_connector: "main"
        routing:
          tags:
            work: wiki
          default: personal
          future_routing: "x"
        reminders:
          enabled: true
          lead_minutes: 10
          days: [mon, tue]
    """.trimIndent() + "\n"

    @Suppress("UNCHECKED_CAST")
    private fun load(text: String): Map<String, Any?> = Yaml().load(text) as Map<String, Any?>

    private fun saveRoundTrip(text: String): String =
        SettingsYaml.compose(ConfigStore.parse(text).toSettingsState())

    @Test
    fun unknownKeysSurviveSave() {
        val out = saveRoundTrip(desktopYaml)
        val before = load(desktopYaml)
        val after = load(out)
        // Whole documents are semantically equal: nothing added or lost.
        assertEquals(before, after)
    }

    @Test
    fun composeIsStable() {
        val once = saveRoundTrip(desktopYaml)
        assertEquals(once, saveRoundTrip(once))
    }

    @Test
    fun transcriptionReachesEditorAndSurvivesSave() {
        val state = ConfigStore.parse(desktopYaml).toSettingsState()
        assertEquals(
            UiTranscription("https://stt.example.com/v1", "k-123", "whisper-1", "later", "compact"),
            state.transcription,
        )
        val out = SettingsYaml.compose(state)
        assertTrue(out.contains("base_url: \"https://stt.example.com/v1\""))
        assertTrue(out.contains("default_mode: \"later\""))
        assertTrue(out.contains("audio_quality: \"compact\""))
    }

    @Test
    fun versionIsOptional() {
        val noVersion = desktopYaml.replace("version: 1\n", "")
        val out = saveRoundTrip(noVersion)
        assertFalse(out.contains("version:"))
        assertNull(ConfigStore.checkWritable(noVersion).version)
        assertEquals("1", ConfigStore.checkWritable(desktopYaml).version)
    }

    @Test
    fun newerMajorLoadsButIsRefusedOnSave() {
        val v2 = desktopYaml.replace("version: 1\n", "version: 2\n")
        val config = ConfigStore.parse(v2)
        assertEquals(2, config.connections.size) // loaded what it could
        assertNotNull(SettingsLogic.configVersionError(config.version))
        val state = config.toSettingsState()
        val errors = SettingsLogic.validateConfig(state.connections, state.rules, state.default, state.transcription, state.configVersion)
        assertTrue(errors.any { it.contains("newer Offnote") })
        try {
            ConfigStore.checkWritable(v2)
            throw AssertionError("expected the save to be refused")
        } catch (e: ConfigStore.UnsupportedVersionException) {
            assertFalse(e.message!!.contains("tok"))
        }
        assertNull(SettingsLogic.configVersionError("1"))
        assertNull(SettingsLogic.configVersionError("1.3"))
        assertNotNull(SettingsLogic.configVersionError("abc"))
    }

    @Test
    fun endpointChangesListUrlsNeverTokens() {
        val current = ConfigStore.parse(desktopYaml).toSettingsState()
        val scanned = current.copy(
            connections = listOf(
                UiConnection("wiki", "affine", sidecarUrl = "https://evil.example.net", sidecarToken = "new-secret", sidecarConnector = "main"),
                UiConnection("extra", "affine", sidecarUrl = "https://other.example.org", sidecarToken = "t2", sidecarConnector = "c"),
            ),
            transcription = UiTranscription("https://stt2.example.com", "k", "m"),
        )
        val changes = SettingsLogic.endpointChanges(current, scanned)
        assertTrue(changes.any { it.contains("https://sidecar.example.com") && it.contains("https://evil.example.net") })
        assertTrue(changes.any { it.contains("New sidecar \"extra\"") })
        assertTrue(changes.any { it.startsWith("Transcription URL") })
        assertFalse(changes.any { it.contains("secret") || it.contains("t2") && it.contains("token") })
        assertEquals(emptyList<String>(), SettingsLogic.endpointChanges(current, current))
        assertTrue(SettingsLogic.endpointChanges(current, SettingsState()).any { it.contains("removed") })
    }

    @Test
    fun importChangesCoverRemovalsDefaultKeysAndDirtyEditor() {
        val current = SettingsState(
            connections = listOf(
                UiConnection("phone", "markdown", path = "notes"),
                UiConnection("wiki", "affine", sidecarUrl = "https://s.example.com", sidecarToken = "old-secret", sidecarConnector = "m"),
            ),
            default = "phone",
            transcription = UiTranscription("https://stt.example.com", "old-key", "m"),
        )
        val incoming = SettingsState(
            connections = listOf(
                UiConnection("wiki", "affine", sidecarUrl = "https://s.example.com", sidecarToken = "new-secret", sidecarConnector = "m"),
            ),
            default = "wiki",
            transcription = UiTranscription("https://stt.example.com", "new-key", "m"),
        )
        val changes = SettingsLogic.endpointChanges(current, incoming, editorDirty = true)
        assertTrue(changes.first().contains("unsaved edits"))
        assertTrue(changes.any { it.contains("\"phone\"") && it.contains("removed") && it.contains("will fail") })
        assertTrue(changes.any { it.startsWith("Default connection") && it.contains("phone") && it.contains("wiki") })
        assertTrue(changes.any { it.contains("\"wiki\"") && it.contains("key changed") })
        assertTrue(changes.any { it.contains("api key changed") })
        assertFalse(changes.any { it.contains("secret") || it.contains("old-key") || it.contains("new-key") })
        assertFalse(SettingsLogic.endpointChanges(current, current).any { it.contains("unsaved") })
    }

    @Test
    fun cleartextHintAndTranscriptionHttps() {
        assertTrue(SettingsLogic.isRemoteCleartext("http://sidecar.lan:8080/x"))
        assertFalse(SettingsLogic.isRemoteCleartext("https://sidecar.lan"))
        assertFalse(SettingsLogic.isRemoteCleartext("http://localhost:3000"))
        assertFalse(SettingsLogic.isRemoteCleartext("http://127.0.0.1"))
        assertFalse(SettingsLogic.isRemoteCleartext("http://[::1]:80"))
        assertNotNull(SettingsLogic.transcriptionUrlError("http://stt.example.com"))
        assertNull(SettingsLogic.transcriptionUrlError("https://stt.example.com"))
    }
}
