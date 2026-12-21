package com.offnote.app

import com.offnote.shared.settings.ConnectionTypes
import com.offnote.shared.settings.SettingsLogic
import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.SettingsYaml
import com.offnote.shared.settings.UiConnection
import com.offnote.shared.settings.UiRule
import com.offnote.shared.settings.UiTranscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ports the desktop reference expectations: router semantics
 * (extractTags / resolveTargets), validateConnection / validateConfig,
 * connection naming and rename propagation, and the YAML composer whose
 * output must re-parse through the real config parser with the exact keys.
 */
class SettingsLogicTest {
    // ---------------------------------------------------------- extractTags

    @Test
    fun tagHighlightsCoverEachOccurrenceAndPreserveRouting() {
        val note = "#work, call 🐝 ab#skip\n#über/1! #work. #a#b ##ignore"
        val highlights = mutableListOf<String>()
        SettingsLogic.forEachTag(note) { start, end -> highlights.add(note.substring(start, end)) }
        assertEquals(listOf("#work", "#über/1", "#work", "#a"), highlights)
        assertEquals(listOf("work", "über/1", "a"), SettingsLogic.extractTags(note))
    }

    @Test
    fun extractTags_basic() {
        assertEquals(listOf("home"), SettingsLogic.extractTags("Call the plumber #home"))
        assertEquals(listOf("work", "home"), SettingsLogic.extractTags("#work and #home"))
    }

    @Test
    fun extractTags_onlyAtStartOrAfterWhitespace() {
        // Mid-word # is not a tag start (desktop semantics).
        assertEquals(emptyList<String>(), SettingsLogic.extractTags("ab#work"))
        assertEquals(listOf("work"), SettingsLogic.extractTags("a #work"))
        assertEquals(listOf("work"), SettingsLogic.extractTags("#work"))
    }

    @Test
    fun extractTags_runsUntilWhitespaceOrHash() {
        // The tag runs until another #; the # after 'a' is not a tag start
        // (not preceded by whitespace), so "b" never becomes a tag.
        assertEquals(listOf("a"), SettingsLogic.extractTags("#a#b"))
        // The second # is right after a #, not whitespace - nothing starts.
        assertEquals(emptyList<String>(), SettingsLogic.extractTags("##work"))
    }

    @Test
    fun extractTags_trailingJunkTrimmed() {
        assertEquals(listOf("work"), SettingsLogic.extractTags("#work."))
        assertEquals(listOf("work"), SettingsLogic.extractTags("#work,"))
        assertEquals(listOf("a.b"), SettingsLogic.extractTags("#a.b")) // only trailing chars are trimmed
        assertEquals(listOf("-a-"), SettingsLogic.extractTags("#-a-")) // _ - / allowed
        assertEquals(listOf("a_b-c/d"), SettingsLogic.extractTags("#a_b-c/d"))
    }

    @Test
    fun extractTags_emptyResultIsNotATag() {
        assertEquals(emptyList<String>(), SettingsLogic.extractTags("#"))
        assertEquals(emptyList<String>(), SettingsLogic.extractTags("#."))
        assertEquals(emptyList<String>(), SettingsLogic.extractTags("no tags here"))
    }

    @Test
    fun extractTags_unicodeAndDedupeAndOrder() {
        assertEquals(listOf("über", "x1"), SettingsLogic.extractTags("#über #x1"))
        assertEquals(listOf("work", "home"), SettingsLogic.extractTags("#work #home #work"))
    }

    // ------------------------------------------------------ resolveTargets

    @Test
    fun resolveTargets_rulesThenDefaultFallback() {
        val rules = mapOf("work" to "wiki", "home" to "personal")
        assertEquals(listOf("wiki"), SettingsLogic.resolveTargets(rules, "personal", listOf("work")))
        assertEquals(listOf("wiki", "personal"), SettingsLogic.resolveTargets(rules, "spare", listOf("work", "home")))
        assertEquals(listOf("spare"), SettingsLogic.resolveTargets(rules, "spare", listOf("nothing")))
        assertEquals(emptyList<String>(), SettingsLogic.resolveTargets(rules, null, listOf("nothing")))
    }

    @Test
    fun resolveTargets_caseSensitiveAndNoDuplicates() {
        val rules = mapOf("work" to "wiki")
        assertEquals(listOf("spare"), SettingsLogic.resolveTargets(rules, "spare", listOf("WORK")))
        assertEquals(listOf("wiki"), SettingsLogic.resolveTargets(rules, "spare", listOf("work", "work")))
    }

    @Test
    fun resolveTargets_blankDefaultIgnored() {
        assertEquals(emptyList<String>(), SettingsLogic.resolveTargets(emptyMap(), "", listOf("x")))
    }

    // -------------------------------------------------- validateConnection

    private val validAffine = UiConnection(
        name = "wiki", type = "affine",
        sidecarUrl = "https://host:8787", sidecarToken = "tok", sidecarConnector = "c",
    )
    private val validMarkdown = UiConnection(name = "personal", type = "markdown", path = "notes")

    @Test
    fun validateConnection_nameRules() {
        assertFalse(SettingsLogic.validateConnection(validMarkdown.copy(name = ""), setOf()).valid)
        assertFalse(SettingsLogic.validateConnection(validMarkdown.copy(name = "a,b"), setOf()).valid)
        assertFalse(SettingsLogic.validateConnection(validMarkdown, setOf("personal")).valid) // duplicate
        assertTrue(SettingsLogic.validateConnection(validMarkdown, setOf("other")).valid)
    }

    @Test
    fun validateConnection_fileTypesNeedPath() {
        val check = SettingsLogic.validateConnection(validMarkdown.copy(path = ""), emptySet())
        assertTrue(check.fields.path)
        assertEquals("This connection needs a folder path.", check.message)
        assertTrue(SettingsLogic.validateConnection(validMarkdown.copy(path = "notes"), emptySet()).valid)
    }

    @Test
    fun validateConnection_affineNeedsAllThreeFields() {
        assertTrue(SettingsLogic.validateConnection(validAffine, emptySet()).valid)

        val noUrl = SettingsLogic.validateConnection(validAffine.copy(sidecarUrl = ""), emptySet())
        assertTrue(noUrl.fields.sidecarUrl)
        val badScheme = SettingsLogic.validateConnection(validAffine.copy(sidecarUrl = "ftp://host"), emptySet())
        assertTrue(badScheme.fields.sidecarUrl)
        // http is structurally valid (the UI shows a cleartext warning instead).
        assertTrue(SettingsLogic.validateConnection(validAffine.copy(sidecarUrl = "http://host"), emptySet()).valid)

        val noToken = SettingsLogic.validateConnection(validAffine.copy(sidecarToken = ""), emptySet())
        assertTrue(noToken.fields.sidecarToken)

        val noConnector = SettingsLogic.validateConnection(validAffine.copy(sidecarConnector = ""), emptySet())
        assertTrue(noConnector.fields.sidecarConnector)
    }

    @Test
    fun validateConnection_tokenMustBeVisibleAscii() {
        // Valid: printable ASCII 0x21..0x7E.
        val printable = (0x21..0x7E).map { it.toChar() }.joinToString("")
        assertTrue(SettingsLogic.isTokenValid(printable))
        assertFalse(SettingsLogic.isTokenValid("a b")) // space
        assertFalse(SettingsLogic.isTokenValid("a\nb")) // line break
        assertFalse(SettingsLogic.isTokenValid("tökën")) // non-ASCII
        assertFalse(SettingsLogic.validateConnection(validAffine.copy(sidecarToken = "a b"), emptySet()).valid)
    }

    @Test
    fun validateConnection_unknownType() {
        val check = SettingsLogic.validateConnection(validMarkdown.copy(type = "notion"), emptySet())
        assertTrue(check.fields.type)
    }

    @Test
    fun allConnectionTypesRecognized() {
        ConnectionTypes.ALL.forEach { type ->
            val conn = if (type == "affine") validAffine.copy(type = type) else validMarkdown.copy(type = type)
            assertTrue(type, SettingsLogic.validateConnection(conn, emptySet()).valid)
        }
    }

    // ------------------------------------------------------ validateConfig

    @Test
    fun validateConfig_happyPath() {
        val errors = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine),
            listOf(UiRule("work", "wiki")),
            "personal",
        )
        assertTrue(errors.isEmpty())
    }

    @Test
    fun validateConfig_defaultRequiredAndMustExist() {
        val missing = SettingsLogic.validateConfig(listOf(validMarkdown), emptyList(), null)
        assertTrue(missing.any { it.startsWith("Set a default") })

        val dangling = SettingsLogic.validateConfig(listOf(validMarkdown), emptyList(), "wiki")
        assertTrue(dangling.any { "wiki" in it })
    }

    @Test
    fun validateConfig_rulesPointToExistingConnections() {
        val errors = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine),
            listOf(UiRule("work", "ghost")),
            "personal",
        )
        assertTrue(errors.any { "ghost" in it })
    }

    @Test
    fun validateConfig_duplicateTagRejectedAndEmptyTagIgnored() {
        val dup = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine),
            listOf(UiRule("work", "wiki"), UiRule("work", "personal")),
            "personal",
        )
        assertTrue(dup.any { "more than once" in it })

        // Empty-tag rules are ignored entirely (no error, and no phantom rule).
        val empty = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine),
            listOf(UiRule("", "wiki")),
            "personal",
        )
        assertTrue(empty.isEmpty())
    }

    @Test
    fun validateConfig_invalidConnectionsListed() {
        val errors = SettingsLogic.validateConfig(
            listOf(validMarkdown.copy(path = ""), validAffine),
            emptyList(),
            "personal",
        )
        assertTrue(errors.any { it.contains("personal") && "folder path" in it })
    }

    // ------------------------------------------------- naming and renaming

    @Test
    fun nextConnectionName_picksFirstUnused() {
        assertEquals("connection", SettingsLogic.nextConnectionName(emptyList()))
        assertEquals("connection2", SettingsLogic.nextConnectionName(listOf("connection")))
        assertEquals("connection4", SettingsLogic.nextConnectionName(listOf("connection", "connection2", "connection3")))
        assertEquals("connection", SettingsLogic.nextConnectionName(listOf("personal")))
    }

    @Test
    fun renameConnection_propagatesToRulesAndDefault() {
        val state = SettingsState(
            connections = listOf(validMarkdown, validAffine),
            rules = listOf(UiRule("work", "wiki"), UiRule("home", "personal")),
            default = "wiki",
        )
        val renamed = SettingsLogic.renameConnection(state, "wiki", "newwiki")
        assertEquals("newwiki", renamed.connections[1].name)
        assertEquals("newwiki", renamed.rules[0].target)
        assertEquals("personal", renamed.rules[1].target)
        assertEquals("newwiki", renamed.default)
    }

    @Test
    fun rulesToMap_preservesOrderAndSkipsEmptyTags() {
        val map = SettingsLogic.rulesToMap(listOf(UiRule("b", "x"), UiRule("", "y"), UiRule("a", "z")))
        assertEquals(linkedMapOf("b" to "x", "a" to "z"), map)
    }

    // ------------------------------------------------------- YAML composer

    @Test
    fun yamlComposer_producesExactKeysAndRoundTrips() {
        val yaml = SettingsYaml.compose(
            connections = listOf(validMarkdown, validAffine),
            tags = linkedMapOf("work" to "wiki"),
            default = "personal",
            shortcuts = linkedMapOf("toggle_note" to "Alt+Space", "save_note" to "Alt+Enter"),
        )
        // Exact field names, desktop shape.
        assertContains(yaml, "shortcuts:")
        assertContains(yaml, "toggle_note: \"Alt+Space\"")
        assertContains(yaml, "connections:")
        assertContains(yaml, "- name: \"personal\"")
        assertContains(yaml, "type: \"markdown\"")
        assertContains(yaml, "path: \"notes\"")
        assertContains(yaml, "sidecar_url: \"https://host:8787\"")
        assertContains(yaml, "sidecar_token: \"tok\"")
        assertContains(yaml, "sidecar_connector: \"c\"")
        assertContains(yaml, "routing:")
        assertContains(yaml, "work: \"wiki\"")
        assertContains(yaml, "default: \"personal\"")

        // Re-parses through the real parser with the same content.
        val parsed = ConfigStore.parse(yaml)
        assertEquals(2, parsed.connections.size)
        assertEquals(Connection(name = "personal", type = "markdown", path = "notes"), parsed.connections[0])
        assertEquals(
            Connection(name = "wiki", type = "affine", sidecarUrl = "https://host:8787", sidecarToken = "tok", sidecarConnector = "c"),
            parsed.connections[1],
        )
        assertEquals(linkedMapOf("work" to "wiki"), parsed.routing.tags)
        assertEquals("personal", parsed.routing.default)
        assertEquals(mapOf("toggle_note" to "Alt+Space", "save_note" to "Alt+Enter"), parsed.shortcuts)
    }

    @Test
    fun yamlComposer_omitsEmptyOptionalsPerType() {
        val yaml = SettingsYaml.compose(
            connections = listOf(validMarkdown),
            tags = emptyMap(),
            default = null,
            shortcuts = emptyMap(),
        )
        assertFalse(yaml.contains("sidecar"))
        assertContains(yaml, "tags: {}") // always written, never null
        assertContains(yaml, "default: \"\"")
        // Defaults applied for missing shortcuts.
        assertContains(yaml, "toggle_note: \"Alt+Space\"")
        assertContains(yaml, "save_note: \"Alt+Enter\"")
    }

    @Test
    fun yamlComposer_escapesQuotesAndBackslashes() {
        val yaml = SettingsYaml.compose(
            connections = listOf(validMarkdown.copy(path = "a\\b\"c")),
            tags = emptyMap(),
            default = "personal",
            shortcuts = emptyMap(),
        )
        assertContains(yaml, "path: \"a\\\\b\\\"c\"")
        // And the escaped form re-parses back to the original value.
        assertEquals("a\\b\"c", ConfigStore.parse(yaml).connections[0].path)
    }

    @Test
    fun configParser_skipsNonMappingConnectionsAndCoercesScalars() {
        val yaml = """
            connections:
              - name: 123
                type: markdown
                path: notes
              - just a string
            routing:
              tags:
                work: wiki
              default: personal
        """.trimIndent()
        val parsed = ConfigStore.parse(yaml)
        // Scalars are read as strings; non-mapping entries are skipped.
        assertEquals(listOf(Connection(name = "123", type = "markdown", path = "notes")), parsed.connections)
        assertEquals("wiki", parsed.routing.tags["work"])
        assertEquals("personal", parsed.routing.default)
    }

    @Test
    fun configParser_rejectsNonMappingRoots() {        var threw = false
        try {
            ConfigStore.parse("- just\n- a list\n")
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        // A scalar document (even an oversize one) is refused, never silently
        // parsed as empty - that would let a bad import wipe the config.
        threw = false
        try {
            ConfigStore.parse("x".repeat(ConfigStore.MAX_CONFIG_BYTES + 1))
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    // ------------------------------------------------------- transcription

    @Test
    fun transcription_validationOnlyWhenConfigured() {
        // All empty = disabled, no errors.
        val errorsOff = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine), emptyList(), "personal", UiTranscription(),
        )
        assertTrue(errorsOff.isEmpty())

        // One field set = partially configured -> flagged.
        val partial = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine), emptyList(), "personal", UiTranscription(apiKey = "k"),
        )
        assertTrue(partial.any { "API base URL" in it })
        assertTrue(partial.any { "model name" in it })

        // Fully configured + valid = no errors.
        val full = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine), emptyList(), "personal",
            UiTranscription("https://api.openai.com/v1", "sk-key", "whisper-1"),
        )
        assertTrue(full.isEmpty())
    }

    @Test
    fun transcription_modeAndQualityAlwaysValidated() {
        // Non-default but legal values pass even with the endpoint empty.
        val good = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine), emptyList(), "personal",
            UiTranscription(defaultMode = "later", audioQuality = "compact"),
        )
        assertTrue(good.isEmpty())

        // A hand-edited typo is flagged, endpoint or not.
        val bad = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine), emptyList(), "personal",
            UiTranscription(defaultMode = "eventually", audioQuality = "ultra"),
        )
        assertTrue(bad.any { "Transcription mode" in it })
        assertTrue(bad.any { "Recording quality" in it })
    }

    @Test
    fun transcription_yamlWritesNonDefaultModeAndQuality() {
        // Defaults stay out of the file; the desktop never sees the section.
        val plain = SettingsYaml.compose(
            connections = listOf(validMarkdown), tags = emptyMap(), default = "personal",
            shortcuts = emptyMap(), transcription = UiTranscription(),
        )
        assertFalse(plain.contains("default_mode"))
        assertFalse(plain.contains("audio_quality"))

        // Non-defaults are written and survive a real parse.
        val custom = SettingsYaml.compose(
            connections = listOf(validMarkdown), tags = emptyMap(), default = "personal",
            shortcuts = emptyMap(),
            transcription = UiTranscription(defaultMode = "later", audioQuality = "compact"),
        )
        assertContains(custom, "default_mode: \"later\"")
        assertContains(custom, "audio_quality: \"compact\"")
        val parsed = ConfigStore.parse(custom).toSettingsState().transcription
        assertEquals("later", parsed.defaultMode)
        assertEquals("compact", parsed.audioQuality)

        // Garbage round-trips through parse so validation (not silent
        // coercion) is what flags it.
        val garbage = ConfigStore.parse("transcription:\n  default_mode: soon\n")
        assertEquals("soon", garbage.transcription.defaultMode)
        val errors = SettingsLogic.validateConfig(
            listOf(validMarkdown), emptyList(), "personal", garbage.toSettingsState().transcription,
        )
        assertTrue(errors.any { "Transcription mode" in it })
    }

    @Test
    fun transcription_urlMustBeHttpsAndKeyVisibleAscii() {
        val http = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine), emptyList(), "personal",
            UiTranscription("http://api.openai.com/v1", "sk-key", "whisper-1"),
        )
        assertTrue(http.any { "https://" in it })

        val badKey = SettingsLogic.validateConfig(
            listOf(validMarkdown, validAffine), emptyList(), "personal",
            UiTranscription("https://api.openai.com/v1", "bad key\n", "whisper-1"),
        )
        assertTrue(badKey.any { "API key" in it })
    }

    @Test
    fun transcription_yamlWrittenOnlyWhenConfiguredAndRoundTrips() {
        // Disabled -> no section at all (desktop never sees it).
        val off = SettingsYaml.compose(
            connections = listOf(validMarkdown), tags = emptyMap(), default = "personal",
            shortcuts = emptyMap(), transcription = UiTranscription(),
        )
        assertFalse(off.contains("transcription"))

        // Configured -> exact keys, and re-parses through the real parser.
        val on = SettingsYaml.compose(
            connections = listOf(validMarkdown), tags = emptyMap(), default = "personal",
            shortcuts = emptyMap(),
            transcription = UiTranscription("https://api.openai.com/v1", "sk-key", "whisper-1"),
        )
        assertContains(on, "transcription:")
        assertContains(on, "base_url: \"https://api.openai.com/v1\"")
        assertContains(on, "api_key: \"sk-key\"")
        assertContains(on, "model: \"whisper-1\"")

        val parsed = ConfigStore.parse(on)
        assertEquals("https://api.openai.com/v1", parsed.transcription.baseUrl)
        assertEquals("sk-key", parsed.transcription.apiKey)
        assertEquals("whisper-1", parsed.transcription.model)
        assertTrue(parsed.transcription.enabled)
    }

    @Test
    fun transcription_parseHandlesNullAndBlankAsDisabled() {
        val parsed = ConfigStore.parse("transcription:\n  api_key: null\n")
        assertTrue(parsed.transcription.apiKey == null)
        assertFalse(parsed.transcription.enabled)
    }

    private fun assertContains(haystack: String, needle: String) {
        assertTrue("Expected to contain: $needle\nActual: $haystack", haystack.contains(needle))
    }
}
