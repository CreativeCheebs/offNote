package com.offnote.app

import com.offnote.shared.settings.SettingsLogic

/**
 * Extracts `#tags` from a note and resolves them to connection names via the
 * routing config. Delegates to the shared settings logic so capture, delivery
 * and the Settings "Try it" preview all follow the exact desktop semantics.
 */
object TagRouter {
    fun extractTags(text: String): List<String> = SettingsLogic.extractTags(text)

    /** Resolve which connection names a note should be delivered to. */
    fun resolveTargets(config: AppConfig, tags: List<String>): List<String> =
        SettingsLogic.resolveTargets(config.routing.tags, config.routing.default, tags)
}
