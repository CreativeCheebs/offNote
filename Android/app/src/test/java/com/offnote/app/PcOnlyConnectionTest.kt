package com.offnote.app

import com.offnote.shared.settings.ConnectionTypes
import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.SettingsYaml
import com.offnote.shared.settings.UiConnection
import com.offnote.shared.settings.UiRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Markdown and other folder connections are hidden from editing on the phone but kept. */
class PcOnlyConnectionTest {
    private val markdown = UiConnection(name = "journal", type = "markdown", path = "notes")
    private val affine = UiConnection(
        name = "work", type = "affine", sidecarUrl = "https://sidecar.example", sidecarToken = "tok", sidecarConnector = "c",
    )

    @Test
    fun addConnection_alwaysCreatesAffine() {
        val added = SettingsLogic.newConnection(listOf(markdown))
        assertEquals(ConnectionTypes.AFFINE, added.type)
        assertEquals("connection", added.name)
        assertEquals("connection2", SettingsLogic.newConnection(listOf(UiConnection("connection", "affine"))).name)
        assertEquals(listOf(ConnectionTypes.AFFINE), ConnectionTypes.ADDABLE)
    }

    @Test
    fun folderTypes_areHandledByThePc() {
        assertTrue(ConnectionTypes.isPcOnly("markdown"))
        assertTrue(ConnectionTypes.isPcOnly("obsidian"))
        assertTrue(ConnectionTypes.isPcOnly("logseq"))
        assertFalse(ConnectionTypes.isPcOnly("affine"))
        // Still known types, so existing entries keep validating and saving.
        assertTrue("markdown" in ConnectionTypes.ALL)
        assertTrue(SettingsLogic.validateConnection(markdown, emptySet()).valid)
    }

    @Test
    fun choiceLabel_namesThePcForFolderConnections() {
        assertEquals("journal — Markdown folder (handled by your PC)", ConnectionTypes.choiceLabel(markdown))
        assertEquals("work", ConnectionTypes.choiceLabel(affine))
        val all = listOf(markdown, affine)
        assertEquals("journal — Markdown folder (handled by your PC)", SettingsLogic.choiceLabel(all, "journal"))
        assertEquals("work", SettingsLogic.choiceLabel(all, "work"))
        assertEquals("gone", SettingsLogic.choiceLabel(all, "gone"))
    }

    @Test
    fun firstEditableIndex_skipsFolderConnections() {
        assertEquals(1, SettingsLogic.firstEditableIndex(listOf(markdown, affine)))
        assertNull(SettingsLogic.firstEditableIndex(listOf(markdown)))
        assertNull(SettingsLogic.firstEditableIndex(emptyList()))
    }

    @Test
    fun folderConnectionAndRule_surviveASaveUnchanged() {
        val state = SettingsState(
            connections = listOf(markdown, affine),
            rules = listOf(UiRule("diary", "journal")),
            default = "work",
        )
        assertTrue(SettingsLogic.validateConfig(state.connections, state.rules, state.default).isEmpty())
        val yaml = SettingsYaml.compose(state)
        assertTrue(yaml.contains("type: \"markdown\""))
        assertTrue(yaml.contains("path: \"notes\""))
        assertTrue(yaml.contains("diary: \"journal\""))
    }
}
