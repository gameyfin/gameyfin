package org.gameyfin.app.media

import com.vaadin.flow.server.auth.AnonymousAllowed
import jakarta.annotation.security.PermitAll
import jakarta.annotation.security.RolesAllowed
import jakarta.servlet.http.HttpServletRequest
import org.gameyfin.app.core.MediaValidation
import org.gameyfin.app.core.Role
import org.gameyfin.app.core.Utils
import org.gameyfin.app.core.annotations.DynamicPublicAccess
import org.gameyfin.app.core.plugins.PluginService
import org.gameyfin.app.core.plugins.marketplace.PluginMarketplaceService
import org.gameyfin.app.core.security.getCurrentAuth
import org.gameyfin.app.users.UserService
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.http.*
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

@RestController
@RequestMapping("/images")
@DynamicPublicAccess
@AnonymousAllowed
class ImageEndpoint(
    private val imageService: ImageService,
    private val userService: UserService,
    private val pluginService: PluginService,
    private val pluginMarketplaceService: PluginMarketplaceService
) {

    @GetMapping("/screenshot/{id}")
    fun getScreenshot(@PathVariable id: Long, request: HttpServletRequest): ResponseEntity<Resource>? {
        return getImageContent(id, request)
    }

    @GetMapping("/cover/{id}")
    fun getCover(@PathVariable id: Long, request: HttpServletRequest): ResponseEntity<Resource>? {
        return getImageContent(id, request)
    }

    @GetMapping("/header/{id}")
    fun getHeader(@PathVariable id: Long, request: HttpServletRequest): ResponseEntity<Resource>? {
        return getImageContent(id, request)
    }

    @GetMapping("/plugins/{pluginId}/logo")
    fun getPluginLogo(@PathVariable pluginId: String): ResponseEntity<ByteArrayResource>? {
        val logo = pluginService.getLogo(pluginId)
        return Utils.inputStreamToResponseEntity(logo)
    }

    /**
     * Proxies the logo of a plugin listed in a marketplace.
     * SVGs are served with a restrictive CSP, so embedded scripts can't be executed.
     */
    @RolesAllowed(Role.Names.ADMIN)
    @GetMapping("/marketplace/{marketplaceId}/{pluginId}/logo")
    fun getMarketplacePluginLogo(
        @PathVariable marketplaceId: String,
        @PathVariable pluginId: String
    ): ResponseEntity<ByteArrayResource> {
        val logo = pluginMarketplaceService.getLogo(marketplaceId, pluginId) ?: return ResponseEntity.notFound().build()
        val response = Utils.inputStreamToResponseEntity(logo)

        if (!pluginMarketplaceService.isSupportedLogoType(response.headers.contentType?.toString())) {
            return ResponseEntity.notFound().build()
        }

        return ResponseEntity.ok()
            .headers(response.headers)
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox")
            .header("X-Content-Type-Options", "nosniff")
            .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePrivate())
            .body(response.body)
    }

    @GetMapping("/avatar")
    fun getAvatarByUsername(@RequestParam username: String, request: HttpServletRequest): ResponseEntity<Resource>? {
        val avatar = userService.getAvatar(username) ?: return ResponseEntity.notFound().build()
        if (avatar.id == null) return ResponseEntity.notFound().build()
        return getImageContent(avatar.id!!, request)
    }

    @PermitAll
    @PostMapping("/avatar/upload")
    @org.springframework.transaction.annotation.Transactional
    fun uploadAvatar(@RequestParam("file") file: MultipartFile) {
        val auth = getCurrentAuth() ?: error("No authentication found")

        val mimeType = try {
            MediaValidation.upload(file, maxDimension = 4096)
        } catch (e: IllegalArgumentException) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, e.message, e)
        }

        // A new image identity triggers the user update and changes the browser cache key.
        // The existing user-update listener removes the previous image after commit.
        val image = imageService.createFromInputStream(ImageType.AVATAR, file.inputStream, mimeType)

        userService.updateAvatar(auth.name, image)
    }

    @PermitAll
    @PostMapping("/avatar/delete")
    fun deleteAvatar() {
        val auth = getCurrentAuth() ?: error("No authentication found")
        userService.deleteAvatar(auth.name)
    }

    @RolesAllowed(Role.Names.ADMIN)
    @PostMapping("/avatar/deleteByName")
    fun deleteAvatarByName(@RequestParam("name") name: String) {
        userService.deleteAvatar(name)
    }

    private fun getImageContent(id: Long, request: HttpServletRequest): ResponseEntity<Resource> {
        val image = imageService.getImage(id) ?: return ResponseEntity.notFound().build()

        val type = image.rasterType() ?: return ResponseEntity.notFound().build()

        // Use contentId as ETag — it changes whenever the file content changes
        val etag = image.contentId?.let { "\"$it\"" }

        // Check If-None-Match for conditional requests (304 Not Modified)
        if (etag != null) {
            val ifNoneMatch = request.getHeader(HttpHeaders.IF_NONE_MATCH)
            if (ifNoneMatch != null && (ifNoneMatch == etag || ifNoneMatch == "W/$etag")) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .headers { it.secureImage() }
                    .eTag(etag)
                    .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS))
                    .build()
            }
        }

        // Resolve the file path on disk for efficient zero-copy serving
        val filePath = imageService.getFilePath(image) ?: return ResponseEntity.notFound().build()

        val resource = FileSystemResource(filePath)

        val headers = HttpHeaders()
        image.contentLength?.let { headers.contentLength = it }
        headers.contentType = type
        headers.secureImage()
        headers.cacheControl = CacheControl.maxAge(7, TimeUnit.DAYS).headerValue
        etag?.let { headers.eTag = it }

        // Add Last-Modified from the file's modification time
        try {
            val lastModified = Files.getLastModifiedTime(filePath).toInstant()
            headers.lastModified = lastModified.toEpochMilli()
        } catch (_: Exception) {
            // Ignore — Last-Modified is optional
        }

        return ResponseEntity.ok()
            .headers(headers)
            .body(resource)
    }
}
