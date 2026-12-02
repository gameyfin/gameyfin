package org.gameyfin.app.api.v1.dto

import io.swagger.v3.oas.annotations.media.Schema

data class GameMediaV1(
    val cover: ImageSelectionV1? = null, val header: ImageSelectionV1? = null,
    @field:Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    val images: List<ImageSelectionV1> = emptyList(),
    @field:Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    val videoUrls: List<String> = emptyList(),
    @field:Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    val mediaOrder: List<String> = emptyList()
) : StrictInputV1()
