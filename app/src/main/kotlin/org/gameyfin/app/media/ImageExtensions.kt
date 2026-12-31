package org.gameyfin.app.media

import org.gameyfin.app.core.MediaValidation
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType

// Legacy records can contain arbitrary multipart content types.
internal fun Image.rasterType(): MediaType? = MediaValidation.supportedImageType(mimeType)

internal fun HttpHeaders.secureImage() {
    set("Content-Security-Policy", "default-src 'none'; sandbox")
    set("X-Content-Type-Options", "nosniff")
}

fun Image.toDto(): ImageDto = ImageDto(
    id = this.id!!,
    type = this.type,
    blurhash = this.blurhash
)

fun ImageDto.toEntity(): Image = Image(
    id = this.id,
    type = this.type,
    blurhash = this.blurhash
)
