package com.offnote.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.offnote.shared.settings.SettingsLogic
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.Yaml

/**
 * A `connections[]` entry. This never
 * holds AFFiNE credentials - those live server-side in the sidecar's own
 * connectors.json. The phone only knows
 * where the sidecar is, how to authenticate to it, and which of its
 * server-side connectors to target by name.
 */
data class Connection(
    val name: String,
    val type: String, // "markdown" | "affine"
    val path: String? = null, // markdown only
    // affine only: the sidecar to call, and which
    // of its server-side connector entries (connectors.json) to use.
    val sidecarUrl: String? = null,
    val sidecarToken: String? = null,
    val sidecarConnector: String? = null,
    /** Keys this app does not use, as YAML block text; written back on save. */
    val extraYaml: String = "",
)

/** The `routing` section of the config: per-tag overrides plus a default target. */
data class RoutingConfig(
    val tags: Map<String, String> = emptyMap(),
    val default: String? = null,
    /** Unknown keys inside `routing`, as YAML block text. */
    val extraYaml: String = "",
)

/**
 * Optional OpenAI-compatible speech-to-text endpoint for voice notes, plus
 * how recordings are handled. `defaultMode` ("ask" | "now" | "later" |
 * "never") and `audioQuality` ("compact" | "standard" | "high") always have
 * a value; unknown YAML values are kept as-is so validation can flag them
 * instead of silently coercing.
 */
data class TranscriptionConfig(
    val baseUrl: String? = null,
    val apiKey: String? = null,
    val model: String? = null,
    val defaultMode: String = "ask",
    val audioQuality: String = "standard",
) {
    val enabled: Boolean
        get() = !baseUrl.isNullOrBlank() && !apiKey.isNullOrBlank() && !model.isNullOrBlank()
}

data class AppConfig(
    val connections: List<Connection> = emptyList(),
    val routing: RoutingConfig = RoutingConfig(),
    /** Desktop-only hotkeys; kept so the file stays compatible with desktop. */
    val shortcuts: Map<String, String> = emptyMap(),
    /** Android-only voice transcription; null fields mean disabled. */
    val transcription: TranscriptionConfig = TranscriptionConfig(),
    /** Optional top-level `version`; null when the file has none. */
    val version: String? = null,
    /** Unknown top-level sections (e.g. `reminders`), as YAML block text. */
    val extraYaml: String = "",
) {
    fun connection(name: String): Connection? = connections.find { it.name == name }
}

/**
 * Encrypted on-device config. Stored as YAML text with `connections` and
 * `routing` sections, the same shape as the desktop Offnote config.yaml so
 * snippets carry over.
 */
object ConfigStore {
    private const val PREFS_NAME = "offnote_config"
    private const val KEY_CONFIG = "config_yaml"
    private const val KEY_BACKUP_BEFORE_ACCOUNT = "config_yaml_before_account"

    private fun yaml(): Yaml {
        val options = DumperOptions().apply {
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
        }
        return Yaml(options)
    }

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        PREFS_NAME,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun rawYaml(context: Context): String =
        prefs(context).getString(KEY_CONFIG, null) ?: defaultYaml()

    fun saveRawYaml(context: Context, text: String) {
        val sanitized = sanitizeYamlText(text)
        // Desktop parity: refuse files over 1 MB instead of silently
        // persisting something huge.
        if (sanitized.length > MAX_CONFIG_BYTES) {
            throw IllegalArgumentException("Config is too large (limit 1 MB).")
        }
        // Validate before persisting so a typo doesn't brick the delivery worker.
        checkWritable(sanitized)
        prefs(context).edit().putString(KEY_CONFIG, sanitized).apply()
    }

    /**
     * Keeps the current config in `config_yaml_before_account` (same
     * encrypted prefs) before the account's settings replace it, so the
     * phone's own setup is never lost.
     */
    fun backupBeforeAccount(context: Context) {
        val p = prefs(context)
        p.edit().putString(KEY_BACKUP_BEFORE_ACCOUNT, p.getString(KEY_CONFIG, null) ?: defaultYaml()).commit()
    }

    /** Thrown when a config may be read but must not be written by this app. */
    class UnsupportedVersionException(message: String) : IllegalArgumentException(message)

    /**
     * Parses [text] and refuses configs whose `version` major is newer than
     * this app supports: those are loaded as far as possible, never saved.
     */
    internal fun checkWritable(text: String): AppConfig {
        val config = parse(text)
        SettingsLogic.configVersionError(config.version)?.let { throw UnsupportedVersionException(it) }
        return config
    }

    fun load(context: Context): AppConfig = parse(rawYaml(context))

    /**
     * Mobile keyboards (Samsung's especially) apply "smart punctuation" that
     * silently swaps plain ASCII for lookalike Unicode - curly quotes,
     * en/em-dashes for hyphens, non-breaking spaces - even with autocorrect
     * suggestions disabled on the field. Those are invisible in the UI but
     * break YAML's block-sequence ("- ") and quoting syntax, producing
     * confusing parser errors. Normalize them back before parsing. Written
     * with \u escapes (not literal characters) so this fix can't itself fall
     * victim to the same kind of silent encoding mangling.
     */
    private fun sanitizeYamlText(text: String): String = text
        .replace('‘', '\'').replace('’', '\'')
        .replace('“', '"').replace('”', '"')
        .replace('–', '-').replace('—', '-')
        .replace(' ', ' ')

    /** Visible to SettingsActivity for normalizing imported/pasted YAML. */
    internal fun sanitize(text: String): String = sanitizeYamlText(text)

    private fun defaultYaml(): String = yaml().dump(
        mapOf(
            "connections" to emptyList<Any>(),
            "routing" to mapOf("tags" to emptyMap<String, String>(), "default" to null),
        ),
    )

    @Suppress("UNCHECKED_CAST")
    internal fun parse(text: String): AppConfig {
        val loaded = yaml().load<Any?>(text)
        // Top level must be a mapping (an empty file parses as defaults).
        // Refusing a non-mapping document prevents a bad import from being
        // "saved" as an empty config, which would wipe the user's data.
        if (loaded != null && loaded !is Map<*, *>) {
            throw IllegalArgumentException("Config must be a YAML mapping.")
        }
        val root = loaded as? Map<*, *> ?: emptyMap<String, Any?>()

        // Non-mapping entries in `connections` are skipped; all scalars are
        // read as strings. Error messages never quote values, so tokens
        // cannot leak into them.
        val connections = (root["connections"] as? List<*>)
            .orEmpty()
            .filterIsInstance<Map<*, *>>()
            .map { c ->
                Connection(
                    name = c["name"]?.toString() ?: error("connection missing 'name'"),
                    type = c["type"]?.toString() ?: error("connection missing 'type'"),
                    path = c["path"]?.toString(),
                    sidecarUrl = c["sidecar_url"]?.toString(),
                    sidecarToken = c["sidecar_token"]?.toString(),
                    sidecarConnector = c["sidecar_connector"]?.toString(),
                    extraYaml = extras(c, CONNECTION_KEYS),
                )
            }

        val routingMap = root["routing"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val tags = (routingMap["tags"] as? Map<*, *>).orEmpty()
            .mapNotNull { (key, value) -> (key as? String)?.let { it to value.toString() } }
            .toMap()
        // YAML `null` and an empty string both mean "no default".
        val default = routingMap["default"]?.toString()?.takeUnless { it.isBlank() || it == "null" }
        val shortcuts = (root["shortcuts"] as? Map<*, *>).orEmpty()
            .mapNotNull { (key, value) -> (key as? String)?.let { it to value.toString() } }
            .toMap()

        val transcriptionMap = root["transcription"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val transcription = TranscriptionConfig(
            baseUrl = transcriptionMap["base_url"]?.toString()?.takeUnless { it.isBlank() || it == "null" },
            apiKey = transcriptionMap["api_key"]?.toString()?.takeUnless { it.isBlank() || it == "null" },
            model = transcriptionMap["model"]?.toString()?.takeUnless { it.isBlank() || it == "null" },
            defaultMode = transcriptionMap["default_mode"]?.toString()?.takeUnless { it.isBlank() } ?: "ask",
            audioQuality = transcriptionMap["audio_quality"]?.toString()?.takeUnless { it.isBlank() } ?: "standard",
        )

        return AppConfig(
            connections = connections,
            routing = RoutingConfig(tags, default, extras(routingMap, ROUTING_KEYS)),
            shortcuts = shortcuts,
            transcription = transcription,
            version = root["version"]?.toString(),
            extraYaml = extras(root, TOP_LEVEL_KEYS),
        )
    }

    private val TOP_LEVEL_KEYS = setOf("version", "shortcuts", "transcription", "connections", "routing")
    private val CONNECTION_KEYS = setOf("name", "type", "path", "sidecar_url", "sidecar_token", "sidecar_connector")
    private val ROUTING_KEYS = setOf("tags", "default")

    /**
     * Keys of [map] not in [known], rendered as unindented YAML block text in
     * their original order, or "" when there are none. Desktop and future
     * clients may add keys; both clients must keep what they don't understand.
     */
    private fun extras(map: Map<*, *>, known: Set<String>): String {
        val rest = LinkedHashMap<Any?, Any?>()
        map.forEach { (k, v) -> if (k?.toString() !in known) rest[k] = v }
        if (rest.isEmpty()) return ""
        return yaml().dump(rest)
    }

    internal const val MAX_CONFIG_BYTES = 1_048_576
}
