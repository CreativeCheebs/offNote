package com.offnote.shared.settings

/**
 * Platform-neutral settings domain, ported from the Qt desktop client
 * (config.cpp / settingswindow.cpp / router.cpp semantics) so the Android
 * settings UI behaves the same way and stays YAML-compatible with desktop.
 *
 * Pure Kotlin: no Android or Compose types, so it is unit-testable on the JVM.
 */

/** UI-facing copy of one `connections[]` entry. */
data class UiConnection(
    val name: String,
    val type: String, // markdown | obsidian | logseq | affine
    val path: String = "",
    val sidecarUrl: String = "",
    val sidecarToken: String = "",
    val sidecarConnector: String = "",
    /**
     * Keys of this connection that this app does not edit, as YAML block
     * text (unindented). Written back unchanged so newer or desktop-only
     * fields survive a save here.
     */
    val extraYaml: String = "",
)

/** One `routing.tags` rule: a tag (without #) and the connection it points to. */
data class UiRule(val tag: String, val target: String)

/** The whole editable settings model. */
data class SettingsState(
    val connections: List<UiConnection> = emptyList(),
    val rules: List<UiRule> = emptyList(),
    val default: String? = null,
    /** Round-tripped untouched so desktop config.yaml keeps working. */
    val shortcuts: Map<String, String> = emptyMap(),
    /** Voice-note transcription endpoint (Android-only; empty = disabled). */
    val transcription: UiTranscription = UiTranscription(),
    /** Top-level `version`, as written in the file; null when absent. */
    val configVersion: String? = null,
    /**
     * Unknown top-level sections (for example a future `reminders`), as YAML
     * block text. Round-tripped untouched.
     */
    val extraYaml: String = "",
    /** Unknown keys inside `routing`, as YAML block text. */
    val routingExtraYaml: String = "",
)

/**
 * Voice-note handling. The endpoint (base URL, key, model) is an optional
 * OpenAI-compatible speech-to-text service; all three empty = transcription
 * disabled (audio notes are kept as audio). The mode and quality always have
 * a value (dropdowns in Settings, defaults below) and are validated even
 * when the endpoint is empty, so a hand-edited typo can't slip through.
 */
enum class RecordingMode {
    NOW, LATER, NEVER;

    companion object {
        // Existing "ask" preferences used Later when the prompt was dismissed.
        fun fromName(name: String): RecordingMode = when (name) {
            "now" -> NOW
            "never" -> NEVER
            else -> LATER
        }
    }
}

data class UiTranscription(
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    /** What to do when a recording stops: "ask" | "now" | "later" | "never". */
    val defaultMode: String = "ask",
    /** Recording quality: "compact" | "standard" | "high". */
    val audioQuality: String = "standard",
) {
    val isBlank: Boolean
        get() = baseUrl.isBlank() && apiKey.isBlank() && model.isBlank() &&
            defaultMode == "ask" && audioQuality == "standard"

    companion object {
        val MODES = listOf("ask", "now", "later", "never")
        val QUALITIES = listOf("compact", "standard", "high")
    }
}

object ConnectionTypes {
    const val MARKDOWN = "markdown"
    const val OBSIDIAN = "obsidian"
    const val LOGSEQ = "logseq"
    const val AFFINE = "affine"
    val ALL = listOf(MARKDOWN, OBSIDIAN, LOGSEQ, AFFINE)

    fun label(type: String): String = when (type) {
        MARKDOWN -> "Markdown folder"
        OBSIDIAN -> "Obsidian vault"
        LOGSEQ -> "Logseq graph"
        AFFINE -> "AFFiNE (via sidecar)"
        else -> type
    }

    fun isFileBased(type: String): Boolean =
        type == MARKDOWN || type == OBSIDIAN || type == LOGSEQ

    /**
     * Types the phone's Settings can add. Folder types (markdown, obsidian,
     * logseq) are filed by the PC, so the phone only shows existing ones,
     * read-only. [ALL] stays complete so those entries still validate.
     */
    val ADDABLE = listOf(AFFINE)

    /** Folder connections are kept in the config but handled by the PC. */
    fun isPcOnly(type: String): Boolean = isFileBased(type)

    /** "<name> — Markdown folder (handled by your PC)" for folder types; the plain name otherwise. */
    fun choiceLabel(connection: UiConnection): String =
        if (isPcOnly(connection.type)) "${connection.name} — ${label(connection.type)} (handled by your PC)"
        else connection.name
}

object SettingsLogic {
    // ---------------------------------------------------------------- router

    /**
     * Desktop `extractTags` (router.cpp), ported exactly:
     * - a tag starts with `#` at the start of the text or right after whitespace;
     * - it runs until whitespace or another `#`;
     * - trailing characters that are not a letter, digit, `_`, `-`, or `/` are trimmed;
     * - an empty result is not a tag;
     * - Unicode letters and digits count;
     * - duplicates are dropped, order is kept.
     */
    fun extractTags(text: String): List<String> {
        val found = LinkedHashSet<String>()
        forEachTag(text) { start, end -> found.add(text.substring(start + 1, end)) }
        return found.toList()
    }

    /** Every occurrence, including repeats. The range includes # and excludes trailing punctuation. */
    fun forEachTag(text: String, onTag: (start: Int, endExclusive: Int) -> Unit) {
        var i = 0
        while (i < text.length) {
            val isTagStart = text[i] == '#' && (i == 0 || text[i - 1].isWhitespace())
            if (!isTagStart) {
                i++
                continue
            }
            var j = i + 1
            while (j < text.length && !text[j].isWhitespace() && text[j] != '#') j++
            var end = j
            while (end > i + 1) {
                val last = text[end - 1]
                if (last.isLetterOrDigit() || last == '_' || last == '-' || last == '/') break
                end--
            }
            if (end > i + 1) onTag(i, end)
            i = j
        }
    }

    /**
     * Desktop `resolveTargets`: for each tag in order, add the connection of
     * every rule with an exact, case-sensitive match (no duplicates); if
     * nothing matched, fall back to the default. A note can go to several
     * connections.
     */
    fun resolveTargets(rules: Map<String, String>, default: String?, tags: List<String>): List<String> {
        val targets = LinkedHashSet<String>()
        for (tag in tags) {
            rules[tag]?.let { targets.add(it) }
        }
        if (targets.isEmpty()) {
            default?.takeIf { it.isNotBlank() }?.let { targets.add(it) }
        }
        return targets.toList()
    }

    // ------------------------------------------------------- connection CRUD

    /** A new connection from the phone's "Add connection": always AFFiNE. */
    fun newConnection(existing: List<UiConnection>): UiConnection =
        UiConnection(nextConnectionName(existing.map { it.name }), ConnectionTypes.AFFINE)

    /** The connection the editor opens first: the first one the phone can edit, or null. */
    fun firstEditableIndex(connections: List<UiConnection>): Int? =
        connections.indexOfFirst { !ConnectionTypes.isPcOnly(it.type) }.takeIf { it >= 0 }

    /**
     * Label shown for a connection name in the default / tag-rule pickers;
     * a name with no matching connection is shown as is.
     */
    fun choiceLabel(connections: List<UiConnection>, name: String): String =
        connections.firstOrNull { it.name == name }?.let { ConnectionTypes.choiceLabel(it) } ?: name

    /** Desktop naming: `connection`, `connection2`, `connection3`... (first unused). */
    fun nextConnectionName(existing: List<String>): String {
        if ("connection" !in existing) return "connection"
        var n = 2
        while ("connection$n" in existing) n++
        return "connection$n"
    }

    /**
     * Desktop rename propagation: updating a connection's name also updates
     * every tag rule and the default that pointed at the old name.
     */
    fun renameConnection(state: SettingsState, oldName: String, newName: String): SettingsState =
        state.copy(
            connections = state.connections.map { if (it.name == oldName) it.copy(name = newName) else it },
            rules = state.rules.map { if (it.target == oldName) it.copy(target = newName) else it },
            default = if (state.default == oldName) newName else state.default,
        )

    // ------------------------------------------------------------ validation

    /** Which fields of the open connection are invalid (red border each). */
    data class FieldErrors(
        val name: Boolean = false,
        val type: Boolean = false,
        val path: Boolean = false,
        val sidecarUrl: Boolean = false,
        val sidecarToken: Boolean = false,
        val sidecarConnector: Boolean = false,
    ) {
        val any: Boolean
            get() = name || type || path || sidecarUrl || sidecarToken || sidecarConnector
    }

    data class ConnectionCheck(val fields: FieldErrors, val message: String? = null) {
        val valid: Boolean get() = !fields.any
    }

    /**
     * Desktop `validateConnection`: live per-field errors plus one message.
     * [otherNames] are the names of the other connections (duplicate check).
     */
    fun validateConnection(connection: UiConnection, otherNames: Set<String>): ConnectionCheck {
        var name = false; var type = false; var path = false
        var url = false; var token = false; var connector = false
        var message: String? = null
        fun fail(msg: String) { if (message == null) message = msg }

        when {
            connection.name.isBlank() -> { name = true; fail("This connection needs a name.") }
            ',' in connection.name -> { name = true; fail("The name cannot contain a comma.") }
            connection.name in otherNames -> { name = true; fail("The name \"${connection.name}\" is already used by another connection.") }
        }
        if (connection.type !in ConnectionTypes.ALL) { type = true; fail("Unknown connection type.") }

        when {
            ConnectionTypes.isFileBased(connection.type) -> if (connection.path.isBlank()) {
                path = true; fail("This connection needs a folder path.")
            }
            connection.type == ConnectionTypes.AFFINE -> {
                if (connection.sidecarUrl.isBlank()) { url = true; fail("Enter the bridge address (it starts with https://).") }
                else if (!connection.sidecarUrl.startsWith("http://") && !connection.sidecarUrl.startsWith("https://")) {
                    url = true; fail("Enter the bridge address (it starts with https://).")
                }
                if (connection.sidecarToken.isBlank()) { token = true; fail("Enter the access key.") }
                else if (!isTokenValid(connection.sidecarToken)) {
                    token = true; fail("The token must be visible ASCII only (no spaces, line breaks or non-ASCII).")
                }
                if (connection.sidecarConnector.isBlank()) { connector = true; fail("Enter the workspace name.") }
            }
        }
        return ConnectionCheck(FieldErrors(name, type, path, url, token, connector), message)
    }

    /**
     * Sidecar tokens go into an HTTP header: visible ASCII (0x21..0x7E) only,
     * so header injection via spaces, line breaks or non-ASCII is impossible.
     */
    fun isTokenValid(token: String): Boolean = token.all { it.code in 0x21..0x7E }

    /**
     * Desktop `validateConfig` over the whole model. Returns the footer error
     * list; saving is blocked while this is non-empty.
     */
    fun validateConfig(
        connections: List<UiConnection>,
        rules: List<UiRule>,
        default: String?,
        transcription: UiTranscription = UiTranscription(),
        configVersion: String? = null,
    ): List<String> {
        val errors = mutableListOf<String>()
        configVersionError(configVersion)?.let { errors.add(it) }
        connections.forEach { connection ->
            val others = connections.filter { it !== connection }.map { it.name }.toSet()
            val check = validateConnection(connection, others)
            if (!check.valid) {
                errors.add("${connection.name.ifBlank { "(unnamed)" }}: ${check.message ?: "invalid"}")
            }
        }
        if (connections.isNotEmpty()) {
            if (default.isNullOrBlank()) errors.add("Set a default connection.")
            else if (connections.none { it.name == default }) errors.add("The default connection \"$default\" does not exist.")
        }
        val seenTags = mutableSetOf<String>()
        rules.filter { it.tag.isNotBlank() }.forEach { rule ->
            if (!seenTags.add(rule.tag)) errors.add("The tag \"#${rule.tag}\" is listed more than once.")
            if (connections.none { it.name == rule.target }) {
                errors.add("Tag \"#${rule.tag}\" points to the missing connection \"${rule.target}\".")
            }
        }
        // Mode and quality always hold a value (dropdowns); a hand-edited typo
        // is an error even when transcription is otherwise off.
        if (transcription.defaultMode !in UiTranscription.MODES) {
            errors.add("Transcription mode must be one of: ask, now, later, never.")
        }
        if (transcription.audioQuality !in UiTranscription.QUALITIES) {
            errors.add("Recording quality must be one of: compact, standard, high.")
        }
        // The endpoint is either fully empty (disabled) or needs to be usable.
        val endpointBlank = transcription.baseUrl.isBlank() && transcription.apiKey.isBlank() && transcription.model.isBlank()
        if (!endpointBlank) {
            if (transcription.baseUrl.isBlank()) {
                errors.add("Transcription needs an API base URL (or clear the key to turn it off).")
            } else {
                transcriptionUrlError(transcription.baseUrl)?.let { errors.add(it) }
            }
            if (transcription.apiKey.isBlank()) {
                errors.add("Transcription needs an API key (or clear all fields to turn it off).")
            } else if (!isTokenValid(transcription.apiKey)) {
                errors.add("The transcription API key must be visible ASCII only (no spaces, line breaks or non-ASCII).")
            }
            if (transcription.model.isBlank()) errors.add("Transcription needs a model name (for example whisper-1).")
        }
        return errors
    }

    /** Highest config `version` major this app can write. */
    const val SUPPORTED_CONFIG_MAJOR = 1

    /**
     * `version` is optional. A missing version or major 1 is fine. A newer
     * major (or an unreadable value) is loaded as far as possible, but saving
     * is refused so this app never rewrites a format it does not know.
     */
    fun configVersionError(version: String?): String? {
        if (version == null) return null
        val major = version.trim().substringBefore('.').toIntOrNull()
        return when {
            major == SUPPORTED_CONFIG_MAJOR -> null
            major != null && major > SUPPORTED_CONFIG_MAJOR ->
                "This config is version $major, made by a newer Offnote. Update the app before saving; nothing was changed."
            else -> "This config has an unrecognised version, so it cannot be saved here."
        }
    }

    /** The transcription key and audio go to this URL, so only https is allowed. */
    fun transcriptionUrlError(baseUrl: String): String? =
        if (baseUrl.isNotBlank() && !baseUrl.trim().startsWith("https://")) {
            "The transcription URL must use https:// so the API key is sent encrypted."
        } else null

    /**
     * True for a plain `http://` URL to anything but this device. Release
     * builds refuse cleartext, so the UI shows a hint for such URLs.
     */
    fun isRemoteCleartext(url: String): Boolean {
        val u = url.trim()
        if (!u.startsWith("http://", ignoreCase = true)) return false
        val authority = u.substring(7).substringBefore('/').substringBefore('?').substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringAfter('[').substringBefore(']') else authority.substringBefore(':')
        return host.lowercase() !in setOf("localhost", "127.0.0.1", "::1")
    }

    /**
     * Human-readable list of what replacing [current] with [incoming] changes:
     * sidecar URLs (matched by connection name), the transcription URL, removed
     * connections (notes queued for them will fail), a changed default route,
     * and changed secrets ("key changed"). Secret values are never included.
     * [editorDirty] adds a warning that unsaved edits will be replaced.
     * Empty = nothing to confirm.
     */
    fun endpointChanges(current: SettingsState, incoming: SettingsState, editorDirty: Boolean = false): List<String> {
        val changes = mutableListOf<String>()
        if (editorDirty) changes.add("Warning: your unsaved edits in the settings editor will be replaced.")
        val old = current.connections.filter { it.type == ConnectionTypes.AFFINE }.associateBy { it.name }
        val new = incoming.connections.filter { it.type == ConnectionTypes.AFFINE }.associateBy { it.name }
        for ((name, c) in new) {
            val before = old[name]
            when {
                before == null -> changes.add("New sidecar \"$name\": ${c.sidecarUrl.ifBlank { "(no URL)" }}")
                before.sidecarUrl != c.sidecarUrl ->
                    changes.add("Sidecar \"$name\": ${before.sidecarUrl.ifBlank { "(no URL)" }} -> ${c.sidecarUrl.ifBlank { "(no URL)" }}")
            }
            if (before != null && before.sidecarToken != c.sidecarToken) {
                changes.add("Sidecar \"$name\": token key changed")
            }
        }
        val newNames = incoming.connections.map { it.name }.toSet()
        for (c in current.connections.filter { it.name !in newNames }) {
            if (c.type == ConnectionTypes.AFFINE) {
                changes.add("Sidecar \"${c.name}\" removed: ${c.sidecarUrl}. Notes still queued for it will fail.")
            } else {
                changes.add(
                    "Connection \"${c.name}\" (${ConnectionTypes.label(c.type)} on this phone) removed. " +
                        "Notes still queued for it will fail.",
                )
            }
        }
        val dOld = current.default.orEmpty()
        val dNew = incoming.default.orEmpty()
        if (dOld != dNew) {
            changes.add("Default connection: ${dOld.ifBlank { "(none)" }} -> ${dNew.ifBlank { "(none)" }}")
        }
        val tOld = current.transcription.baseUrl
        val tNew = incoming.transcription.baseUrl
        if (tOld != tNew) {
            changes.add("Transcription URL: ${tOld.ifBlank { "(off)" }} -> ${tNew.ifBlank { "(off)" }}")
        }
        if (current.transcription.apiKey != incoming.transcription.apiKey) {
            changes.add("Transcription: api key changed")
        }
        return changes
    }

    /** Rules as an ordered map for resolution and YAML writing; empty tags ignored. */
    fun rulesToMap(rules: List<UiRule>): Map<String, String> =
        linkedMapOf<String, String>().apply { rules.forEach { if (it.tag.isNotBlank()) putIfAbsent(it.tag, it.target) } }
}

/**
 * Desktop-parity YAML writer: same shape and rules as the Qt client
 * (config.cpp). Field names must stay exactly: `shortcuts`, `connections`
 * (`name`, `type`, `path`, `sidecar_url`, `sidecar_token`,
 * `sidecar_connector`), `routing` (`tags`, `default`).
 */
object SettingsYaml {
    private const val DEFAULT_TOGGLE_NOTE = "Alt+Space"

    private fun quote(value: String): String = buildString {
        append('"')
        for (c in value) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(c)
        }
        append('"')
    }

    private fun key(value: String): String =
        if (value.isNotEmpty() && value.all { it.isLetterOrDigit() || it == '_' || it == '-' }) value else quote(value)

    fun compose(state: SettingsState): String =
        compose(
            state.connections,
            SettingsLogic.rulesToMap(state.rules),
            state.default,
            state.shortcuts,
            state.transcription,
            state.configVersion,
            state.extraYaml,
            state.routingExtraYaml,
        )

    /** Appends pre-rendered YAML block text, each line indented by [indent]. */
    private fun StringBuilder.appendBlock(yaml: String, indent: String) {
        yaml.trimEnd('\n').split('\n').forEach { line ->
            if (line.isEmpty()) append("\n") else append(indent).append(line).append("\n")
        }
    }

    private val PLAIN_VERSION = Regex("^[0-9]+(\\.[0-9]+)*$")

    fun compose(
        connections: List<UiConnection>,
        tags: Map<String, String>,
        default: String?,
        shortcuts: Map<String, String>,
        transcription: UiTranscription = UiTranscription(),
        configVersion: String? = null,
        extraYaml: String = "",
        routingExtraYaml: String = "",
    ): String = buildString {
        // `version` is written only when the file had one (optional, additive).
        if (configVersion != null) {
            append("version: ")
            append(if (PLAIN_VERSION.matches(configVersion)) configVersion else quote(configVersion))
            append("\n\n")
        }
        // Round-trip `shortcuts` (desktop only, but the file must stay
        // compatible): every entry is kept; missing/empty values of the two
        // desktop keys fall back to the desktop defaults.
        val toggle = shortcuts["toggle_note"]?.takeUnless { it.isBlank() } ?: DEFAULT_TOGGLE_NOTE
        val save = shortcuts["save_note"]?.takeUnless { it.isBlank() } ?: "Alt+Enter"
        append("shortcuts:\n  toggle_note: ").append(quote(toggle))
        append("\n  save_note: ").append(quote(save)).append("\n")
        shortcuts.forEach { (k, v) ->
            if (k != "toggle_note" && k != "save_note") append("  ").append(key(k)).append(": ").append(quote(v)).append("\n")
        }
        append("\n")

        // Transcription is written when the endpoint is set or a non-default
        // mode/quality was chosen; the section is Android-only and desktop
        // clients ignore unknown top-level keys. Non-default values are
        // written even with no endpoint so the choice survives.
        if (!transcription.isBlank) {
            append("transcription:\n")
            if (transcription.baseUrl.isNotBlank()) append("  base_url: ").append(quote(transcription.baseUrl)).append("\n")
            if (transcription.apiKey.isNotBlank()) append("  api_key: ").append(quote(transcription.apiKey)).append("\n")
            if (transcription.model.isNotBlank()) append("  model: ").append(quote(transcription.model)).append("\n")
            if (transcription.defaultMode != "ask") append("  default_mode: ").append(quote(transcription.defaultMode)).append("\n")
            if (transcription.audioQuality != "standard") append("  audio_quality: ").append(quote(transcription.audioQuality)).append("\n")
            append("\n")
        }

        append("connections:")
        if (connections.isEmpty()) {
            append(" []\n")
        } else {
            append("\n")
            connections.forEach { c ->
                append("  - name: ").append(quote(c.name))
                append("\n    type: ").append(quote(c.type))
                // Writer emits only relevant fields; empty optionals are omitted.
                if (ConnectionTypes.isFileBased(c.type)) {
                    if (c.path.isNotBlank()) append("\n    path: ").append(quote(c.path))
                } else if (c.type == ConnectionTypes.AFFINE) {
                    if (c.sidecarUrl.isNotBlank()) append("\n    sidecar_url: ").append(quote(c.sidecarUrl))
                    if (c.sidecarToken.isNotBlank()) append("\n    sidecar_token: ").append(quote(c.sidecarToken))
                    if (c.sidecarConnector.isNotBlank()) append("\n    sidecar_connector: ").append(quote(c.sidecarConnector))
                }
                append("\n")
                if (c.extraYaml.isNotBlank()) appendBlock(c.extraYaml, "    ")
            }
        }

        append("\nrouting:\n  tags:")
        if (tags.isEmpty()) {
            // `routing.tags` is always written, as {} when empty (never null).
            append(" {}\n")
        } else {
            append("\n")
            tags.forEach { (tag, target) -> append("    ").append(key(tag)).append(": ").append(quote(target)).append("\n") }
        }
        append("  default: ").append(if (default.isNullOrBlank()) "\"\"" else quote(default)).append("\n")
        if (routingExtraYaml.isNotBlank()) appendBlock(routingExtraYaml, "  ")

        // Unknown top-level sections (desktop-only or newer features) last,
        // with the values they had in the loaded file.
        if (extraYaml.isNotBlank()) {
            append("\n")
            appendBlock(extraYaml, "")
        }
    }
}
