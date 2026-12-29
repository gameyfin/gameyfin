package org.gameyfin.app.core.plugins.dto

import org.gameyfin.pluginapi.core.config.PluginConfigValidationResult

data class PluginConfigDto(
    val config: Map<String, String?>,
    val validation: PluginConfigValidationResult
)
