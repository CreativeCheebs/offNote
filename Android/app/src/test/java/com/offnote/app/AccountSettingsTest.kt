package com.offnote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.yaml.snakeyaml.Yaml

/**
 * Shared account settings: only connections, routing and transcription
 * travel; every other key stays on the phone.
 */
class AccountSettingsTest {
    private val local = """
        version: 1
        shortcuts:
          toggle_note: "Alt+Space"
          save_note: "Alt+Enter"
        sync:
          interval: 5
        reminders:
          enabled: true
        transcription:
          base_url: "https://old.example/v1"
          api_key: "old-key"
          model: "whisper-1"
        connections:
          - name: "phone"
            type: "affine"
            sidecar_url: "https://side.example"
        routing:
          tags: {}
          default: "phone"
    """.trimIndent()

    private val server = """
        connections:
          - name: "pc-notes"
            type: "markdown"
            path: "C:/Notes"
          - name: "work"
            type: "affine"
            sidecar_url: "https://side.example"
            sidecar_token: "tok"
            sidecar_connector: "work"
            future_field: 3
        routing:
          tags:
            work: "work"
          default: "pc-notes"
    """.trimIndent()

    @Test
    fun shared_keepsOnlySharedSections() {
        val out = Yaml().load<Map<String, Any?>>(AccountSettings.shared(local))
        assertEquals(setOf("connections", "routing", "transcription"), out.keys)
    }

    @Test
    fun shared_emptyWhenNoSharedSections() {
        assertEquals("", AccountSettings.shared("shortcuts:\n  toggle_note: \"Alt+Space\"\n"))
    }

    @Test
    fun adopt_replacesSharedKeepsDeviceKeys() {
        val merged = AccountSettings.adopt(local, server)
        val root = Yaml().load<Map<String, Any?>>(merged)
        // Device keys kept as they were.
        assertEquals(1, root["version"])
        assertEquals(mapOf("toggle_note" to "Alt+Space", "save_note" to "Alt+Enter"), root["shortcuts"])
        assertEquals(mapOf("interval" to 5), root["sync"])
        assertEquals(mapOf("enabled" to true), root["reminders"])
        // The server sent no transcription: the section is removed.
        assertFalse(root.containsKey("transcription"))
        val config = ConfigStore.parse(merged)
        assertEquals(listOf("pc-notes", "work"), config.connections.map { it.name })
        // Markdown (PC-only) connections from the account are kept, with unknown fields.
        assertEquals("markdown", config.connections[0].type)
        assertEquals("C:/Notes", config.connections[0].path)
        assertTrue(config.connections[1].extraYaml.contains("future_field"))
        assertEquals("pc-notes", config.routing.default)
        assertEquals(mapOf("work" to "work"), config.routing.tags)
        assertEquals(null, config.transcription.apiKey)
    }

    @Test
    fun adopt_ignoresKeysTheServerMustNotSend() {
        val merged = AccountSettings.adopt(local, "shortcuts:\n  toggle_note: \"Ctrl+Q\"\nrouting:\n  tags: {}\n  default: \"\"\n")
        val config = ConfigStore.parse(merged)
        assertEquals("Alt+Space", config.shortcuts["toggle_note"])
        assertTrue(config.connections.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun adopt_refusesNonMapping() {
        AccountSettings.adopt(local, "- just\n- a list\n")
    }

    @Test
    fun hasShareable_falseForEmptyPhone() {
        assertFalse(AccountSettings.hasShareable("connections: []\nrouting:\n  tags: {}\n  default: \"\"\n"))
        assertFalse(AccountSettings.hasShareable(""))
        assertTrue(AccountSettings.hasShareable(local))
        assertTrue(AccountSettings.hasShareable("transcription:\n  default_mode: \"now\"\n"))
    }
}
