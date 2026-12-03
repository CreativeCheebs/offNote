package com.offnote.app

import com.offnote.shared.settings.SettingsState
import com.offnote.shared.settings.UiConnection
import com.offnote.shared.settings.UiRule
import com.offnote.shared.settings.UiTranscription

/**
 * Stored config <-> Settings editor model. Everything the editor does not
 * show (unknown keys, `version`, transcription) is carried through so a
 * save here never drops it.
 */
internal fun AppConfig.toSettingsState(): SettingsState = SettingsState(
    connections = connections.map {
        UiConnection(
            name = it.name,
            type = it.type,
            path = it.path.orEmpty(),
            sidecarUrl = it.sidecarUrl.orEmpty(),
            sidecarToken = it.sidecarToken.orEmpty(),
            sidecarConnector = it.sidecarConnector.orEmpty(),
            extraYaml = it.extraYaml,
        )
    },
    rules = routing.tags.map { UiRule(it.key, it.value) },
    default = routing.default,
    shortcuts = shortcuts,
    transcription = UiTranscription(
        baseUrl = transcription.baseUrl.orEmpty(),
        apiKey = transcription.apiKey.orEmpty(),
        model = transcription.model.orEmpty(),
        defaultMode = transcription.defaultMode,
        audioQuality = transcription.audioQuality,
    ),
    configVersion = version,
    extraYaml = extraYaml,
    routingExtraYaml = routing.extraYaml,
)

internal fun UiConnection.toModel(): Connection = Connection(
    name = name,
    type = type,
    path = path.ifBlank { null },
    sidecarUrl = sidecarUrl.ifBlank { null },
    sidecarToken = sidecarToken.ifBlank { null },
    sidecarConnector = sidecarConnector.ifBlank { null },
    extraYaml = extraYaml,
)
