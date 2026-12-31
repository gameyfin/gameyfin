package org.gameyfin.app.media

import io.mockk.*
import jakarta.servlet.http.HttpServletRequest
import org.gameyfin.app.core.plugins.PluginService
import org.gameyfin.app.core.plugins.marketplace.PluginMarketplaceService
import org.gameyfin.app.core.security.getCurrentAuth
import org.gameyfin.app.users.UserService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.core.Authentication
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageEndpointTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var imageService: ImageService
    private lateinit var userService: UserService
    private lateinit var pluginService: PluginService
    private lateinit var pluginMarketplaceService: PluginMarketplaceService
    private lateinit var imageEndpoint: ImageEndpoint
    private lateinit var mockRequest: HttpServletRequest

    @BeforeEach
    fun setup() {
        imageService = mockk()
        userService = mockk()
        pluginService = mockk()
        pluginMarketplaceService = mockk()
        imageEndpoint = ImageEndpoint(imageService, userService, pluginService, pluginMarketplaceService)
        mockRequest = mockk {
            every { getHeader(HttpHeaders.IF_NONE_MATCH) } returns null
        }

        mockkStatic("org.gameyfin.app.core.security.SecurityUtilsKt")
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
        clearAllMocks()
    }

    private fun createTempFile(content: String = "image data"): Path {
        val file = Files.createTempFile(tempDir, "test-img-", ".tmp")
        Files.write(file, content.toByteArray())
        return file
    }

    @Test
    fun `getScreenshot should return image content when image exists`() {
        val imageId = 1L
        val image = Image(
            id = imageId,
            type = ImageType.SCREENSHOT,
            mimeType = "image/jpeg",
            contentLength = 1024L,
            contentId = "abc"
        )
        val filePath = createTempFile()

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getScreenshot(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(1024L, response.headers.contentLength)
        assertEquals("nosniff", response.headers.getFirst("X-Content-Type-Options"))
        assertEquals("default-src 'none'; sandbox", response.headers.getFirst("Content-Security-Policy"))
        assertEquals(MediaType.parseMediaType("image/jpeg"), response.headers.contentType)
        verify(exactly = 1) { imageService.getImage(imageId) }
        verify(exactly = 1) { imageService.getFilePath(image) }
    }

    @Test
    fun `getScreenshot should return not found when image does not exist`() {
        val imageId = 999L

        every { imageService.getImage(imageId) } returns null

        val response = imageEndpoint.getScreenshot(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 1) { imageService.getImage(imageId) }
        verify(exactly = 0) { imageService.getFilePath(any()) }
    }

    @Test
    fun `getScreenshot should return not found when file path is null`() {
        val imageId = 1L
        val image = Image(id = imageId, type = ImageType.SCREENSHOT, mimeType = "image/png")

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns null

        val response = imageEndpoint.getScreenshot(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 1) { imageService.getImage(imageId) }
        verify(exactly = 1) { imageService.getFilePath(image) }
    }

    @Test
    fun `getCover should return image content when image exists`() {
        val imageId = 2L
        val image = Image(
            id = imageId,
            type = ImageType.COVER,
            mimeType = "image/png",
            contentLength = 2048L,
            contentId = "def"
        )
        val filePath = createTempFile("cover data")

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getCover(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(2048L, response.headers.contentLength)
        assertEquals(MediaType.parseMediaType("image/png"), response.headers.contentType)
        verify(exactly = 1) { imageService.getImage(imageId) }
        verify(exactly = 1) { imageService.getFilePath(image) }
    }

    @Test
    fun `getCover should return not found when image does not exist`() {
        val imageId = 999L

        every { imageService.getImage(imageId) } returns null

        val response = imageEndpoint.getCover(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 1) { imageService.getImage(imageId) }
    }

    @Test
    fun `getHeader should return image content when image exists`() {
        val imageId = 3L
        val image = Image(
            id = imageId,
            type = ImageType.HEADER,
            mimeType = "image/webp",
            contentLength = 4096L,
            contentId = "ghi"
        )
        val filePath = createTempFile("header data")

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getHeader(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(4096L, response.headers.contentLength)
        assertEquals(MediaType.parseMediaType("image/webp"), response.headers.contentType)
        verify(exactly = 1) { imageService.getImage(imageId) }
        verify(exactly = 1) { imageService.getFilePath(image) }
    }

    @Test
    fun `getHeader should return not found when image does not exist`() {
        val imageId = 999L

        every { imageService.getImage(imageId) } returns null

        val response = imageEndpoint.getHeader(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 1) { imageService.getImage(imageId) }
    }

    @Test
    fun `getPluginLogo should return logo when plugin exists`() {
        val pluginId = "test-plugin"
        val logoBytes = "logo data".toByteArray()

        every { pluginService.getLogo(pluginId) } returns logoBytes

        val response = imageEndpoint.getPluginLogo(pluginId)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        verify(exactly = 1) { pluginService.getLogo(pluginId) }
    }

    @Test
    fun `getMarketplacePluginLogo should return not found when logo is not available`() {
        every { pluginMarketplaceService.getLogo("official", "test-plugin") } returns null

        val response = imageEndpoint.getMarketplacePluginLogo("official", "test-plugin")

        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 0) { pluginMarketplaceService.isSupportedLogoType(any()) }
    }

    @Test
    fun `getMarketplacePluginLogo should return not found for unsupported content types`() {
        val html = "<html><body><script>alert(1)</script></body></html>".toByteArray()
        every { pluginMarketplaceService.getLogo("official", "test-plugin") } returns html
        every { pluginMarketplaceService.isSupportedLogoType("text/html") } returns false

        val response = imageEndpoint.getMarketplacePluginLogo("official", "test-plugin")

        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        assertNull(response.body)
        verify(exactly = 1) { pluginMarketplaceService.isSupportedLogoType("text/html") }
    }

    @Test
    fun `getMarketplacePluginLogo should return logo with restrictive security headers`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)
        every { pluginMarketplaceService.getLogo("official", "test-plugin") } returns png
        every { pluginMarketplaceService.isSupportedLogoType("image/png") } returns true

        val response = imageEndpoint.getMarketplacePluginLogo("official", "test-plugin")

        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(MediaType.IMAGE_PNG, response.headers.contentType)
        assertEquals(png.size.toLong(), response.headers.contentLength)
        assertEquals(
            "default-src 'none'; style-src 'unsafe-inline'; sandbox",
            response.headers.getFirst("Content-Security-Policy")
        )
        assertEquals("nosniff", response.headers.getFirst("X-Content-Type-Options"))
        val cacheControl = response.headers.cacheControl
        assertNotNull(cacheControl)
        assertTrue(cacheControl.contains("private"))
        assertTrue(cacheControl.contains("max-age=3600"))
        assertTrue(png.contentEquals(response.body!!.byteArray))
    }

    @Test
    fun `getPluginLogo should return not found when plugin logo is null`() {
        val pluginId = "nonexistent-plugin"

        every { pluginService.getLogo(pluginId) } returns null

        val response = imageEndpoint.getPluginLogo(pluginId)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 1) { pluginService.getLogo(pluginId) }
    }

    @Test
    fun `avatar navigation cannot negotiate HTML for a legacy upload`() {
        val mvc = MockMvcBuilders.standaloneSetup(imageEndpoint).build()
        val path = createTempFile("<html>legacy content</html>")
        val avatar = Image(id = 1L, type = ImageType.AVATAR, mimeType = "text/html")
        every { userService.getAvatar("user") } returns avatar
        every { imageService.getImage(1L) } returns avatar
        every { imageService.getFilePath(avatar) } returns path

        fun navigate() = mvc.perform(
            MockMvcRequestBuilders.get("/images/avatar").param("username", "user").accept("text/html", "*/*")
        ).andReturn().response

        assertEquals(404, navigate().status)
        avatar.mimeType = "image/png"
        val response = navigate()
        assertEquals(200, response.status)
        assertEquals("image/png", response.contentType)
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"))
        assertEquals("default-src 'none'; sandbox", response.getHeader("Content-Security-Policy"))
    }

    @Test
    fun `getAvatarByUsername should return avatar when user has avatar`() {
        val username = "testuser"
        val avatar = Image(
            id = 1L,
            type = ImageType.AVATAR,
            mimeType = "image/jpeg",
            contentLength = 512L,
            contentId = "avatar-id"
        )
        val filePath = createTempFile("avatar data")

        every { userService.getAvatar(username) } returns avatar
        every { imageService.getImage(1L) } returns avatar
        every { imageService.getFilePath(avatar) } returns filePath

        val response = imageEndpoint.getAvatarByUsername(username, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(512L, response.headers.contentLength)
        assertEquals(MediaType.parseMediaType("image/jpeg"), response.headers.contentType)
        verify(exactly = 1) { userService.getAvatar(username) }
        verify(exactly = 1) { imageService.getImage(1L) }
        verify(exactly = 1) { imageService.getFilePath(avatar) }
    }

    @Test
    fun `getAvatarByUsername should return not found when user has no avatar`() {
        val username = "testuser"

        every { userService.getAvatar(username) } returns null

        val response = imageEndpoint.getAvatarByUsername(username, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 1) { userService.getAvatar(username) }
        verify(exactly = 0) { imageService.getImage(any()) }
    }

    @Test
    fun `getAvatarByUsername should return not found when avatar has no ID`() {
        val username = "testuser"
        val avatar = Image(type = ImageType.AVATAR)

        every { userService.getAvatar(username) } returns avatar

        val response = imageEndpoint.getAvatarByUsername(username, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_FOUND, response.statusCode)
        verify(exactly = 1) { userService.getAvatar(username) }
        verify(exactly = 0) { imageService.getImage(any()) }
    }

    @Test
    fun `uploadAvatar should create new avatar when user has no avatar`() {
        val auth = mockk<Authentication> {
            every { name } returns "testuser"
        }
        val file = MockMultipartFile("file", avatarBytes("png"))
        val newImage = Image(id = 1L, type = ImageType.AVATAR, mimeType = "image/png")

        every { getCurrentAuth() } returns auth
        every { userService.hasAvatar("testuser") } returns false
        every { imageService.createFromInputStream(ImageType.AVATAR, any(), "image/png") } returns newImage
        every { userService.updateAvatar("testuser", newImage) } just Runs

        imageEndpoint.uploadAvatar(file)

        verify(exactly = 1) { imageService.createFromInputStream(ImageType.AVATAR, any(), "image/png") }
        verify(exactly = 1) { userService.updateAvatar("testuser", newImage) }
        verify(exactly = 0) { imageService.updateFileContent(any(), any(), any()) }
    }

    @Test
    fun `uploadAvatar should replace image identity so live clients invalidate their cache`() {
        val auth = mockk<Authentication> {
            every { name } returns "testuser"
        }
        val file = MockMultipartFile("file", avatarBytes("jpeg"))
        val existingAvatar = Image(id = 1L, type = ImageType.AVATAR, mimeType = "image/png")
        val updatedImage = Image(id = 2L, type = ImageType.AVATAR, mimeType = "image/jpeg")

        every { getCurrentAuth() } returns auth
        every { userService.hasAvatar("testuser") } returns true
        every { userService.getAvatar("testuser") } returns existingAvatar
        every { imageService.createFromInputStream(ImageType.AVATAR, any(), "image/jpeg") } returns updatedImage
        every { userService.updateAvatar("testuser", updatedImage) } just Runs

        imageEndpoint.uploadAvatar(file)

        verify(exactly = 0) { imageService.updateFileContent(any(), any(), any()) }
        verify(exactly = 1) { userService.updateAvatar("testuser", updatedImage) }
        verify(exactly = 1) { imageService.createFromInputStream(ImageType.AVATAR, any(), "image/jpeg") }
    }

    @Test
    fun `uploadAvatar should throw exception when no authentication found`() {
        val file = mockk<MultipartFile>()

        every { getCurrentAuth() } returns null

        assertThrows(IllegalStateException::class.java) {
            imageEndpoint.uploadAvatar(file)
        }

        verify(exactly = 0) { userService.hasAvatar(any()) }
        verify(exactly = 0) { imageService.createFromInputStream(any(), any(), any()) }
    }

    @Test
    fun `deleteAvatar should delete avatar for authenticated user`() {
        val auth = mockk<Authentication> {
            every { name } returns "testuser"
        }

        every { getCurrentAuth() } returns auth
        every { userService.deleteAvatar("testuser") } just Runs

        imageEndpoint.deleteAvatar()

        verify(exactly = 1) { userService.deleteAvatar("testuser") }
    }

    @Test
    fun `deleteAvatar should throw exception when no authentication found`() {
        every { getCurrentAuth() } returns null

        assertThrows(IllegalStateException::class.java) {
            imageEndpoint.deleteAvatar()
        }

        verify(exactly = 0) { userService.deleteAvatar(any()) }
    }

    @Test
    fun `deleteAvatarByName should delete avatar for specified user`() {
        val username = "targetuser"

        every { userService.deleteAvatar(username) } just Runs

        imageEndpoint.deleteAvatarByName(username)

        verify(exactly = 1) { userService.deleteAvatar(username) }
    }

    @Test
    fun `getImageContent should handle image without content length`() {
        val imageId = 1L
        val image = Image(
            id = imageId,
            type = ImageType.SCREENSHOT,
            mimeType = "image/jpeg",
            contentId = "abc"
        )
        val filePath = createTempFile()

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getScreenshot(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(MediaType.parseMediaType("image/jpeg"), response.headers.contentType)
        verify(exactly = 1) { imageService.getImage(imageId) }
    }

    @Test
    fun `unsafe stored types are rejected even with a matching ETag`() {
        every { mockRequest.getHeader(HttpHeaders.IF_NONE_MATCH) } returns "\"abc\""
        for (mime in listOf(null, "text/html", "image/svg+xml", "image/png; charset=utf-8", "invalid")) {
            val image = Image(id = 1L, type = ImageType.AVATAR, mimeType = mime, contentId = "abc")
            every { imageService.getImage(1L) } returns image
            every { userService.getAvatar("user") } returns image
            assertEquals(HttpStatus.NOT_FOUND, imageEndpoint.getAvatarByUsername("user", mockRequest)?.statusCode)
            assertEquals(HttpStatus.NOT_FOUND, imageEndpoint.getScreenshot(1L, mockRequest)?.statusCode)
        }
        verify(exactly = 0) { imageService.getFilePath(any()) }
    }

    private fun avatarBytes(format: String, width: Int = 2): ByteArray {
        val output = ByteArrayOutputStream()
        check(ImageIO.write(BufferedImage(width, 2, BufferedImage.TYPE_INT_RGB), format, output))
        return output.toByteArray()
    }

    @Test
    fun `avatar rejects active or corrupt files before storage`() {
        val auth = mockk<Authentication>()
        every { getCurrentAuth() } returns auth
        val html = "<html>invalid</html>".toByteArray()
        for (file in listOf(
            MockMultipartFile("file", "x", "text/html", html),
            MockMultipartFile("file", "x", "image/png", html),
            MockMultipartFile("file", "<svg/>".toByteArray()),
            MockMultipartFile("file", avatarBytes("png").copyOf(12)),
            MockMultipartFile("file", byteArrayOf())
        )) {
            val error = assertThrows(ResponseStatusException::class.java) { imageEndpoint.uploadAvatar(file) }
            assertEquals(HttpStatus.BAD_REQUEST, error.statusCode)
        }
        val oversized = MockMultipartFile("file", avatarBytes("png", 4097))
        val error = assertThrows(ResponseStatusException::class.java) { imageEndpoint.uploadAvatar(oversized) }
        assertEquals(HttpStatus.BAD_REQUEST, error.statusCode)
        verify { listOf(imageService, userService) wasNot Called }
    }

    @Test
    fun `getScreenshot should handle large content length`() {
        val imageId = 1L
        val largeSize = Long.MAX_VALUE
        val image = Image(
            id = imageId,
            type = ImageType.SCREENSHOT,
            mimeType = "image/jpeg",
            contentLength = largeSize,
            contentId = "abc"
        )
        val filePath = createTempFile()

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getScreenshot(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(largeSize, response.headers.contentLength)
        verify(exactly = 1) { imageService.getImage(imageId) }
    }

    @Test
    fun `getCover should handle zero content length`() {
        val imageId = 1L
        val image =
            Image(id = imageId, type = ImageType.COVER, mimeType = "image/png", contentLength = 0L, contentId = "abc")
        val filePath = createTempFile("")

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getCover(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals(0L, response.headers.contentLength)
        verify(exactly = 1) { imageService.getImage(imageId) }
    }

    @Test
    fun `getAvatarByUsername should handle empty username`() {
        val username = ""
        val avatar = Image(
            id = 1L,
            type = ImageType.AVATAR,
            mimeType = "image/jpeg",
            contentLength = 512L,
            contentId = "avatar-id"
        )
        val filePath = createTempFile("avatar data")

        every { userService.getAvatar(username) } returns avatar
        every { imageService.getImage(1L) } returns avatar
        every { imageService.getFilePath(avatar) } returns filePath

        val response = imageEndpoint.getAvatarByUsername(username, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        verify(exactly = 1) { userService.getAvatar(username) }
    }

    @Test
    fun `getPluginLogo should handle empty plugin id`() {
        val pluginId = ""
        val logoBytes = "logo data".toByteArray()

        every { pluginService.getLogo(pluginId) } returns logoBytes

        val response = imageEndpoint.getPluginLogo(pluginId)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        verify(exactly = 1) { pluginService.getLogo(pluginId) }
    }

    @Test
    fun `deleteAvatarByName should handle empty name`() {
        val username = ""

        every { userService.deleteAvatar(username) } just Runs

        imageEndpoint.deleteAvatarByName(username)

        verify(exactly = 1) { userService.deleteAvatar(username) }
    }

    @Test
    fun `avatar preserves original bytes and uses detected type even when declared as HTML`() {
        val auth = mockk<Authentication> { every { name } returns "user" }
        every { getCurrentAuth() } returns auth
        val image = Image(id = 1L, type = ImageType.AVATAR)
        every { userService.updateAvatar("user", image) } just Runs
        val webp = Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA")
        for ((mime, original) in mapOf(
            "image/png" to avatarBytes("png"),
            "image/jpeg" to avatarBytes("jpeg"),
            "image/gif" to avatarBytes("gif"),
            "image/webp" to webp
        )) {
            val file = MockMultipartFile("file", "x.html", "text/html", original)
            every { imageService.createFromInputStream(ImageType.AVATAR, any(), mime) } answers {
                assertContentEquals(original, secondArg<java.io.InputStream>().readBytes())
                image
            }
            imageEndpoint.uploadAvatar(file)
            verify(exactly = 1) { imageService.createFromInputStream(ImageType.AVATAR, any(), mime) }
        }
        verify(exactly = 4) { userService.updateAvatar("user", image) }
    }

    @Test
    fun `should return 304 Not Modified when ETag matches If-None-Match`() {
        val imageId = 1L
        val contentId = "abc-123"
        val image = Image(
            id = imageId,
            type = ImageType.COVER,
            mimeType = "image/png",
            contentLength = 2048L,
            contentId = contentId
        )
        val requestWithEtag = mockk<HttpServletRequest> {
            every { getHeader(HttpHeaders.IF_NONE_MATCH) } returns "\"$contentId\""
        }

        every { imageService.getImage(imageId) } returns image

        val response = imageEndpoint.getCover(imageId, requestWithEtag)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_MODIFIED, response.statusCode)
        assertEquals("default-src 'none'; sandbox", response.headers.getFirst("Content-Security-Policy"))
        assertNull(response.body)
        verify(exactly = 1) { imageService.getImage(imageId) }
        verify(exactly = 0) { imageService.getFilePath(any()) }
    }

    @Test
    fun `should return 200 with ETag when If-None-Match does not match`() {
        val imageId = 1L
        val contentId = "abc-123"
        val image = Image(
            id = imageId,
            type = ImageType.COVER,
            mimeType = "image/png",
            contentLength = 2048L,
            contentId = contentId
        )
        val filePath = createTempFile("cover data")
        val requestWithOldEtag = mockk<HttpServletRequest> {
            every { getHeader(HttpHeaders.IF_NONE_MATCH) } returns "\"old-etag\""
        }

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getCover(imageId, requestWithOldEtag)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertNotNull(response.body)
        assertEquals("\"$contentId\"", response.headers.eTag)
        verify(exactly = 1) { imageService.getImage(imageId) }
        verify(exactly = 1) { imageService.getFilePath(image) }
    }

    @Test
    fun `should include ETag and Cache-Control headers in response`() {
        val imageId = 1L
        val contentId = "content-uuid-456"
        val image = Image(
            id = imageId,
            type = ImageType.COVER,
            mimeType = "image/jpeg",
            contentLength = 1024L,
            contentId = contentId
        )
        val filePath = createTempFile()

        every { imageService.getImage(imageId) } returns image
        every { imageService.getFilePath(image) } returns filePath

        val response = imageEndpoint.getCover(imageId, mockRequest)

        assertNotNull(response)
        assertEquals(HttpStatus.OK, response.statusCode)
        assertEquals("\"$contentId\"", response.headers.eTag)
        assertNotNull(response.headers.cacheControl)
    }

    @Test
    fun `should return 304 for weak ETag match`() {
        val imageId = 1L
        val contentId = "abc-123"
        val image = Image(
            id = imageId,
            type = ImageType.COVER,
            mimeType = "image/png",
            contentLength = 2048L,
            contentId = contentId
        )
        val requestWithWeakEtag = mockk<HttpServletRequest> {
            every { getHeader(HttpHeaders.IF_NONE_MATCH) } returns "W/\"$contentId\""
        }

        every { imageService.getImage(imageId) } returns image

        val response = imageEndpoint.getCover(imageId, requestWithWeakEtag)

        assertNotNull(response)
        assertEquals(HttpStatus.NOT_MODIFIED, response.statusCode)
        assertEquals("default-src 'none'; sandbox", response.headers.getFirst("Content-Security-Policy"))
        verify(exactly = 0) { imageService.getFilePath(any()) }
    }
}
