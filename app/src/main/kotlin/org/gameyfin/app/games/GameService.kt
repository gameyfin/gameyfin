package org.gameyfin.app.games

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import me.xdrop.fuzzywuzzy.FuzzySearch
import org.apache.commons.io.FilenameUtils
import org.gameyfin.app.api.security.ApiPrincipal
import org.gameyfin.app.api.security.CredentialKind
import org.gameyfin.app.config.ConfigProperties
import org.gameyfin.app.config.ConfigService
import org.gameyfin.app.core.MediaValidation
import org.gameyfin.app.core.alphaNumeric
import org.gameyfin.app.core.filesystem.FilesystemService
import org.gameyfin.app.core.filterValuesNotNull
import org.gameyfin.app.core.plugins.PluginService
import org.gameyfin.app.core.plugins.dto.ExternalProviderIdDto
import org.gameyfin.app.core.plugins.management.GameyfinPluginDescriptor
import org.gameyfin.app.core.plugins.management.GameyfinPluginManager
import org.gameyfin.app.core.plugins.management.PluginManagementEntry
import org.gameyfin.app.core.removeMultiSpaces
import org.gameyfin.app.core.replaceRomanNumerals
import org.gameyfin.app.core.security.getCurrentAuth
import org.gameyfin.app.core.sync.EntityEventBroadcaster
import org.gameyfin.app.core.sync.SYNC_SAFETY_WINDOW
import org.gameyfin.app.core.tasks.logging.submitWithMdc
import org.gameyfin.app.games.dto.*
import org.gameyfin.app.games.entities.*
import org.gameyfin.app.games.extensions.*
import org.gameyfin.app.games.repositories.GameRepository
import org.gameyfin.app.libraries.entities.Library
import org.gameyfin.app.media.Image
import org.gameyfin.app.media.ImageService
import org.gameyfin.app.media.ImageType
import org.gameyfin.app.users.UserService
import org.gameyfin.app.users.entities.User
import org.gameyfin.pluginapi.gamemetadata.*
import org.springframework.data.repository.findByIdOrNull
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile
import reactor.core.publisher.Flux
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.seconds
import org.gameyfin.pluginapi.gamemetadata.GameMetadata as PluginApiMetadata

@Service
class GameService(
    private val gameRepository: GameRepository,
    private val pluginManager: GameyfinPluginManager,
    private val pluginService: PluginService,
    private val config: ConfigService,
    private val companyService: CompanyService,
    private val userService: UserService,
    private val imageService: ImageService,
    private val filesystemService: FilesystemService
) {
    companion object {
        private val log = KotlinLogging.logger {}
        private const val PLUGIN_QUERY_TIMEOUT_SECONDS = 120L

        /* Websockets */
        private val userEvents = EntityEventBroadcaster<GameEvent>("gameUserEvents", 1.seconds)
        private val adminEvents = EntityEventBroadcaster<GameEvent>("gameAdminEvents", 1.seconds)

        fun subscribeUser(): Flux<List<GameEvent>> = userEvents.subscribe()

        fun subscribeAdmin(): Flux<List<GameEvent>> = adminEvents.subscribe()

        fun emitUser(event: GameEvent) = userEvents.emit(event)

        fun emitAdmin(event: GameEvent) = adminEvents.emit(event)

        private val executor = Executors.newVirtualThreadPerTaskExecutor()
    }

    private val metadataPlugins: List<GameMetadataProvider>
        get() = pluginManager.getExtensions(GameMetadataProvider::class.java)


    /**
     * Returns the game summaries that changed since the given timestamp, or all game summaries if [since] is `null`.
     * Clients have to remove all games that are not contained in [GameSyncDto.allIds] (delta sync only).
     */
    @Transactional(readOnly = true)
    fun sync(since: Instant?, admin: Boolean): GameSyncDto {
        val serverTime = Instant.now()

        if (since == null) {
            return GameSyncDto(
                serverTime = serverTime,
                full = true,
                games = gameRepository.findAll().map { it.toSummaryDto(admin) },
                allIds = emptyList()
            )
        }

        return GameSyncDto(
            serverTime = serverTime,
            full = false,
            games = gameRepository.findAllByUpdatedAtAfter(since.minus(SYNC_SAFETY_WINDOW))
                .map { it.toSummaryDto(admin) },
            allIds = gameRepository.findAllIds()
        )
    }

    @Transactional
    fun getDtoById(id: Long): GameDto? = gameRepository.findByIdOrNull(id)?.also(::backfillDirectoryType)?.toDto()

    private fun backfillDirectoryType(game: Game) {
        if (game.metadata.isDirectory == null) {
            game.metadata.isDirectory = filesystemService.gameDirectoryType(game.metadata.path, game.library)
        }
    }

    @Transactional(readOnly = true)
    fun getDownloadFolder(id: Long): Path {
        val game = getById(id)
        val root = filesystemService.validateGamePath(game.metadata.path, game.library)
        require(Files.isDirectory(root)) { "Game is not stored in a folder" }
        return root
    }

    @Transactional
    fun getDtosByIds(ids: Collection<Long>): List<GameDto> {
        if (ids.isEmpty()) return emptyList()
        return gameRepository.findAllById(ids.distinct()).onEach(::backfillDirectoryType).toDtos()
    }

    private fun create(game: Game): Game {
        game.publishers = game.publishers.map { companyService.createOrGet(it) }.toMutableList()
        game.developers = game.developers.map { companyService.createOrGet(it) }.toMutableList()

        try {
            game.coverImage?.let {
                imageService.downloadIfNew(it)
            }

            game.headerImage?.let {
                imageService.downloadIfNew(it)
            }

            game.images.forEach {
                imageService.downloadIfNew(it)
            }
        } catch (e: Exception) {
            log.error { "Error downloading images for game '${game.title}' (${game.id}): ${e.message}" }
            log.debug(e) {}
        }

        backfillDirectoryType(game)
        game.metadata.fileSize = filesystemService.calculateFileSize(game.metadata.path, game.library)

        return gameRepository.save(game)
    }

    @Transactional
    fun create(games: List<Game>): List<Game> {
        val gamesToBePersisted = games.filter { it.id == null }

        gamesToBePersisted.forEach { game ->
            backfillDirectoryType(game)
            game.publishers = game.publishers.map { companyService.createOrGet(it) }.toMutableList()
            game.developers = game.developers.map { companyService.createOrGet(it) }.toMutableList()
            game.coverImage?.let { game.coverImage = imageService.createOrGet(it) }
            game.headerImage?.let { game.headerImage = imageService.createOrGet(it) }
            game.images = game.images.map { imageService.createOrGet(it) }.toMutableList()
        }

        return gameRepository.saveAll(gamesToBePersisted)
    }

    @Transactional
    fun createManually(title: String, path: String, library: Library): Game {
        require(title.isNotBlank()) { "Title is required" }
        require(path.isNotBlank()) { "Path is required" }
        val normalizedPath = filesystemService.validateGamePath(path, library)
        require(!gameRepository.existsByMetadataPath(normalizedPath.toString())) { "A game already exists at this path" }

        val game = Game(normalizedPath, library)
        game.title = title.trim()
        game.platforms = library.platforms.toMutableList()
        game.metadata.matchConfirmed = true
        return create(game)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun edit(gameUpdateDto: GameUpdateDto, uploads: Map<String, MultipartFile> = emptyMap()) {
        val existingGame = gameRepository.findByIdOrNull(gameUpdateDto.id)
            ?: throw IllegalArgumentException("Game with ID $gameUpdateDto.id not found")

        val mediaUpdate = validateMediaUpdate(gameUpdateDto, existingGame, uploads)
        val previousImages = imagesBeforeEdit(gameUpdateDto, existingGame)
        val newEditingSource = editingSourceFactory()

        applyMediaUpdate(gameUpdateDto, existingGame, uploads, mediaUpdate, newEditingSource)
        applyFieldUpdates(gameUpdateDto, existingGame, newEditingSource)

        gameRepository.save(existingGame)
        deleteRemovedImagesAfterCommit(existingGame, previousImages)
    }

    private data class ValidatedMediaUpdate(
        val uploadTypes: Map<String, String>,
        val videoUrls: List<URI>?
    )

    private fun validateImageSelection(selection: GameImageSelectionDto, allowedIds: Set<Long>, uploadKeys: Set<String>) {
        require(selection.pluginId == null || selection.url != null) { "Plugin attribution requires an image URL" }
        require(listOf(selection.id, selection.url, selection.uploadKey).count { it != null } == 1) {
            "Select exactly one image ID, URL, or upload"
        }
        selection.id?.let { require(it in allowedIds) { "Image does not belong to this game and media role" } }
        selection.url?.let { MediaValidation.httpUrl(it) }
        selection.uploadKey?.let { require(it in uploadKeys) { "Missing uploaded image: $it" } }
    }

    private fun validateMediaUpdate(
        gameUpdateDto: GameUpdateDto,
        existingGame: Game,
        uploads: Map<String, MultipartFile>
    ): ValidatedMediaUpdate {
        require(gameUpdateDto.cover == null || gameUpdateDto.coverUrl == null) { "Conflicting cover selections" }
        require(gameUpdateDto.header == null || gameUpdateDto.headerUrl == null) { "Conflicting banner selections" }
        val selections = listOfNotNull(gameUpdateDto.cover, gameUpdateDto.header) + gameUpdateDto.images.orEmpty()
        val uploadKeys = selections.mapNotNull { it.uploadKey }
        require(uploadKeys.size == uploadKeys.distinct().size && uploadKeys.toSet() == uploads.keys) {
            "Uploaded images must each be referenced exactly once"
        }
        gameUpdateDto.cover?.let {
            validateImageSelection(it, setOfNotNull(existingGame.coverImage?.id), uploads.keys)
        }
        gameUpdateDto.header?.let {
            validateImageSelection(it, setOfNotNull(existingGame.headerImage?.id), uploads.keys)
        }
        gameUpdateDto.images?.let { images ->
            require(images.distinct().size == images.size) { "Screenshots must be unique" }
            val allowedIds = existingGame.images.mapNotNull { it.id }.toSet()
            images.forEach { validateImageSelection(it, allowedIds, uploads.keys) }
        }
        gameUpdateDto.coverUrl?.let { MediaValidation.httpUrl(it) }
        gameUpdateDto.headerUrl?.let { MediaValidation.httpUrl(it) }
        val videoUrls = gameUpdateDto.videoUrls?.map { MediaValidation.httpUrl(it) }
        validateMediaOrder(gameUpdateDto, existingGame)
        require(uploads.values.sumOf { it.size } <= MediaValidation.MAX_REQUEST_SIZE) { "Uploads exceed 100 MiB" }
        return ValidatedMediaUpdate(uploads.mapValues { MediaValidation.upload(it.value) }, videoUrls)
    }

    private fun validateMediaOrder(gameUpdateDto: GameUpdateDto, existingGame: Game) {
        gameUpdateDto.mediaOrder?.let { order ->
            require(order.all { it == "image" || it == "video" } &&
                    order.count { it == "image" } == (gameUpdateDto.images?.size ?: existingGame.images.size) &&
                    order.count { it == "video" } == (gameUpdateDto.videoUrls?.size ?: existingGame.videoUrls.size)) {
                "Media order must include every screenshot and video exactly once"
            }
        }
    }

    private fun imagesBeforeEdit(gameUpdateDto: GameUpdateDto, existingGame: Game): List<Image> {
        // Snapshot before replacing collections; Hibernate's dirty state can share collection instances.
        return if (gameUpdateDto.cover != null || gameUpdateDto.header != null || gameUpdateDto.images != null ||
            gameUpdateDto.coverUrl != null || gameUpdateDto.headerUrl != null
        ) {
            listOfNotNull(existingGame.coverImage, existingGame.headerImage) + existingGame.images.toList()
        } else emptyList()
    }

    private fun selectedImageSources(
        gameUpdateDto: GameUpdateDto,
        existingGame: Game,
        newEditingSource: () -> GameFieldSource
    ): List<GameFieldMetadata?>? {
        val previousImageSources = if (gameUpdateDto.images != null) existingGame.images.map { it.id }
            .zip(existingGame.mediaSources("images", existingGame.images.size)).toMap() else emptyMap()
        return gameUpdateDto.images?.map { selection ->
            when {
                selection.id != null -> previousImageSources[selection.id]
                selection.pluginId != null -> GameFieldMetadata(
                    source = GameFieldPluginSource(pluginService.getPluginManagementEntry(selection.pluginId))
                )

                else -> GameFieldMetadata(source = newEditingSource())
            }
        }
    }

    private fun selectedVideoSources(
        videoUrls: List<URI>?,
        existingGame: Game,
        newEditingSource: () -> GameFieldSource
    ): List<GameFieldMetadata?>? {
        val previousVideoSources = if (videoUrls != null) existingGame.videoUrls
            .zip(existingGame.mediaSources("videoUrls", existingGame.videoUrls.size))
            .groupBy({ it.first }, { it.second }).mapValues { it.value.toMutableList() } else emptyMap()
        return videoUrls?.map { url ->
            val retained = previousVideoSources[url]
            if (!retained.isNullOrEmpty()) retained.removeAt(0) else GameFieldMetadata(source = newEditingSource())
        }
    }

    private fun markFieldEdited(existingGame: Game, field: String, newEditingSource: () -> GameFieldSource) {
        val metadata = existingGame.metadata.fields[field]
        if (metadata == null) {
            existingGame.metadata.fields[field] = GameFieldMetadata(source = newEditingSource())
        } else {
            metadata.source = newEditingSource()
        }
    }

    private fun applyMediaUpdate(
        gameUpdateDto: GameUpdateDto,
        existingGame: Game,
        uploads: Map<String, MultipartFile>,
        mediaUpdate: ValidatedMediaUpdate,
        newEditingSource: () -> GameFieldSource
    ) {
        val (uploadTypes, videoUrls) = mediaUpdate
        val selectedImageSources = selectedImageSources(gameUpdateDto, existingGame, newEditingSource)
        val selectedVideoSources = selectedVideoSources(videoUrls, existingGame, newEditingSource)

        // Resolve every new image before modifying game associations.
        val cover = gameUpdateDto.cover?.let { resolveImage(it, ImageType.COVER, existingGame, uploads, uploadTypes) }
        val header =
            gameUpdateDto.header?.let { resolveImage(it, ImageType.HEADER, existingGame, uploads, uploadTypes) }
        val images =
            gameUpdateDto.images?.map { resolveImage(it, ImageType.SCREENSHOT, existingGame, uploads, uploadTypes) }
        require(images == null || images.map { it.id }.distinct().size == images.size) { "Screenshots must be unique" }
        cover?.let { existingGame.coverImage = it; markFieldEdited(existingGame, "coverImage", newEditingSource) }
        header?.let { existingGame.headerImage = it; markFieldEdited(existingGame, "headerImage", newEditingSource) }
        images?.let {
            existingGame.replaceMediaSources(
                "images", selectedImageSources!!, GameFieldMetadata(source = newEditingSource())
            )
            existingGame.images = it.toMutableList()
            markFieldEdited(existingGame, "images", newEditingSource)
        }
        videoUrls?.let {
            existingGame.replaceMediaSources(
                "videoUrls", selectedVideoSources!!, GameFieldMetadata(source = newEditingSource())
            )
            existingGame.videoUrls = it
            markFieldEdited(existingGame, "videoUrls", newEditingSource)
        }
        gameUpdateDto.mediaOrder?.let { existingGame.mediaOrder = it }
    }

    private fun applyFieldUpdates(
        gameUpdateDto: GameUpdateDto,
        existingGame: Game,
        newEditingSource: () -> GameFieldSource
    ) {
        // Update only non-null fields
        gameUpdateDto.title?.let {
            existingGame.title = it
            existingGame.metadata.fields["title"]?.source = newEditingSource()
        }
        gameUpdateDto.platforms?.let {
            existingGame.platforms = it.toMutableList()
            existingGame.metadata.fields["platforms"]?.source = newEditingSource()
        }
        gameUpdateDto.release?.let {
            existingGame.release = it.atStartOfDay(ZoneOffset.UTC).toInstant()
            existingGame.metadata.fields["release"]?.source = newEditingSource()
        }
        gameUpdateDto.coverUrl?.let {
            val newCoverImage = imageService.createOrGet(
                Image(originalUrl = it, type = ImageType.COVER)
            )
            imageService.downloadIfNew(newCoverImage)

            existingGame.coverImage = newCoverImage
            markFieldEdited(existingGame, "coverImage", newEditingSource)
        }
        gameUpdateDto.headerUrl?.let {
            val newHeaderImage = imageService.createOrGet(
                Image(originalUrl = it, type = ImageType.HEADER)
            )
            imageService.downloadIfNew(newHeaderImage)

            existingGame.headerImage = newHeaderImage
            markFieldEdited(existingGame, "headerImage", newEditingSource)
        }
        gameUpdateDto.comment?.let {
            existingGame.comment = it
            existingGame.metadata.fields["comment"]?.source = newEditingSource()
        }
        gameUpdateDto.summary?.let {
            existingGame.summary = it
            existingGame.metadata.fields["summary"]?.source = newEditingSource()
        }
        gameUpdateDto.developers?.let {
            existingGame.developers =
                it.map { name -> companyService.createOrGet(Company(name = name, type = CompanyType.DEVELOPER)) }
                    .toMutableList()
            existingGame.metadata.fields["developers"]?.source = newEditingSource()
        }
        gameUpdateDto.publishers?.let {
            existingGame.publishers =
                it.map { name -> companyService.createOrGet(Company(name = name, type = CompanyType.PUBLISHER)) }
                    .toMutableList()
            existingGame.metadata.fields["publishers"]?.source = newEditingSource()
        }
        gameUpdateDto.genres?.let {
            existingGame.genres = it.toMutableList()
            existingGame.metadata.fields["genres"]?.source = newEditingSource()
        }
        gameUpdateDto.themes?.let {
            existingGame.themes = it.toMutableList()
            existingGame.metadata.fields["themes"]?.source = newEditingSource()
        }
        gameUpdateDto.keywords?.let {
            existingGame.keywords = it
            existingGame.metadata.fields["keywords"]?.source = newEditingSource()
        }
        gameUpdateDto.series?.let {
            require(it.all { name -> name.isNotBlank() && name.length <= 255 }) { "Invalid series name" }
            existingGame.series = it.map(String::trim).distinct().toMutableList()
            markFieldEdited(existingGame, "series", newEditingSource)
        }
        gameUpdateDto.features?.let {
            existingGame.features = it.toMutableList()
            existingGame.metadata.fields["features"]?.source = newEditingSource()
        }
        gameUpdateDto.perspectives?.let {
            existingGame.perspectives = it.toMutableList()
            existingGame.metadata.fields["perspectives"]?.source = newEditingSource()
        }
        gameUpdateDto.metadata?.let { metadata ->
            metadata.matchConfirmed?.let { existingGame.metadata.matchConfirmed = it }
        }
    }

    private fun deleteRemovedImagesAfterCommit(existingGame: Game, previousImages: List<Image>) {
        if (previousImages.isNotEmpty() && TransactionSynchronizationManager.isSynchronizationActive()) {
            val retainedIds = (listOfNotNull(existingGame.coverImage, existingGame.headerImage) + existingGame.images)
                .map { it.id }.toSet()
            val removed = previousImages.filter { it.id !in retainedIds }.distinctBy { it.id }
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCompletion(status: Int) {
                    if (status == TransactionSynchronization.STATUS_COMMITTED) {
                        removed.forEach { imageService.deleteImageIfUnused(it) }
                    }
                }
            })
        }
    }

    @Transactional
    fun clearArtwork(id: Long, cover: Boolean, header: Boolean) {
        val game = gameRepository.findByIdOrNull(id) ?: throw NoSuchElementException("Game not found")
        val previousImages = listOfNotNull(game.coverImage, game.headerImage)
        val source = editingSourceFactory()
        if (cover) {
            game.coverImage = null; game.metadata.fields["coverImage"] = GameFieldMetadata(source = source())
        }
        if (header) {
            game.headerImage = null; game.metadata.fields["headerImage"] = GameFieldMetadata(source = source())
        }
        deleteRemovedImagesAfterCommit(game, previousImages)
    }

    fun editingSourceFactory(): () -> GameFieldSource {
        val principal = getCurrentAuth()?.principal as? ApiPrincipal
        if (principal?.kind == CredentialKind.SERVICE) {
            return { GameFieldApiSource(principal.credentialId, principal.credentialName) }
        }
        val user = getEditingUser()
        return { GameFieldUserSource(user) }
    }

    private fun getEditingUser(): User = when (val userDetails = getCurrentAuth()?.principal) {
        is ApiPrincipal -> userService.getByUsernameNonNull(userDetails.name)
        is UserDetails -> userService.getByUsernameNonNull(userDetails.username)
        is OidcUser -> {
            val subject = userDetails.subject ?: error("OidcUser has no subject claim")
            val issuer = requireNotNull(userDetails.idToken.getClaimAsString("iss"))
            userService.findByOidcIssuerAndOidcProviderId(issuer, subject)
                ?: throw UsernameNotFoundException("Unknown OIDC user with provider ID '$subject'")
        }

        else -> error("Unknown user type: ${userDetails?.javaClass?.name}")
    }

    private fun resolveImage(
        selection: GameImageSelectionDto,
        type: ImageType,
        existingGame: Game,
        uploads: Map<String, MultipartFile>,
        uploadTypes: Map<String, String>
    ): Image {
        selection.id?.let { id ->
            return when (type) {
                ImageType.COVER -> existingGame.coverImage!!
                ImageType.HEADER -> existingGame.headerImage!!
                else -> existingGame.images.first { it.id == id }
            }
        }
        selection.uploadKey?.let { key ->
            return imageService.createFromInputStream(
                type,
                uploads.getValue(key).inputStream,
                uploadTypes.getValue(key)
            )
        }
        return imageService.createOrGet(Image(originalUrl = selection.url!!, type = type)).also {
            imageService.downloadIfNew(it)
        }
    }

    @Transactional
    fun updateMetadata(game: Game): Game? {
        var wasGameUpdated = false

        val game = getById(game.id!!)

        val originalIds: Map<String, ExternalProviderIdDto> = game.metadata.originalIds
            .mapNotNull { (provider, originalId) ->
                val providerId = pluginManager.getExtensions(provider.pluginId)
                    .filterIsInstance<GameMetadataProvider>().firstOrNull()?.javaClass?.name
                if (providerId == null) {
                    log.debug { "Skipping unavailable metadata provider ${provider.pluginId} for game ${game.id}" }
                    return@mapNotNull null
                }
                val pluginId = provider.pluginId
                val originalId = originalId
                providerId to ExternalProviderIdDto(pluginId, originalId)
            }
            .toMap()

        if (originalIds.isEmpty()) return null

        val updatedGame = matchByOriginalIds(
            originalIds = originalIds,
            path = Path.of(game.metadata.path),
            library = game.library,
            replaceGameId = game.id,
            persist = false,
            refreshGame = game
        ) ?: return null


        fun <T> updateField(
            fieldName: String,
            originalValue: T?,
            updatedValue: T?,
            setValue: (T?) -> Unit,
            updatedFieldMetadata: GameFieldMetadata?
        ) {
            // Hibernate collections are of type "PersistentBag" which does not implement equals() properly when comparing with ArrayList
            fun areEqual(a: Any?, b: Any?): Boolean {
                return when {
                    a is Collection<*> && b is Collection<*> -> a.toSet() == b.toSet()
                    else -> a == b
                }
            }

            val fieldSource = game.metadata.fields[fieldName]?.source
            if (updatedValue != null &&
                fieldSource !is GameFieldUserSource && fieldSource !is GameFieldApiSource &&
                !areEqual(originalValue, updatedValue) &&
                updatedFieldMetadata != null
            ) {
                setValue(updatedValue)
                game.metadata.fields[fieldName] = updatedFieldMetadata
                wasGameUpdated = true
            }
        }

        // Platforms
        updateField(
            "platforms",
            game.platforms,
            updatedGame.platforms,
            { game.platforms = it ?: mutableListOf() },
            updatedGame.metadata.fields["platforms"]
        )

        // Title
        updateField(
            "title",
            game.title,
            updatedGame.title,
            { game.title = it },
            updatedGame.metadata.fields["title"]
        )

        // Summary
        updateField(
            "summary",
            game.summary,
            updatedGame.summary,
            { game.summary = it },
            updatedGame.metadata.fields["summary"]
        )

        // Release
        updateField(
            "release",
            game.release,
            updatedGame.release,
            { game.release = it },
            updatedGame.metadata.fields["release"]
        )

        // User Rating
        updateField(
            "userRating",
            game.userRating,
            updatedGame.userRating,
            { game.userRating = it },
            updatedGame.metadata.fields["userRating"]
        )

        // Critic Rating
        updateField(
            "criticRating",
            game.criticRating,
            updatedGame.criticRating,
            { game.criticRating = it },
            updatedGame.metadata.fields["criticRating"]
        )

        // Cover Image
        updateField(
            "coverImage",
            game.coverImage,
            updatedGame.coverImage,
            { game.coverImage = it },
            updatedGame.metadata.fields["coverImage"]
        )

        // Header Image
        updateField(
            "headerImage",
            game.headerImage,
            updatedGame.headerImage,
            { game.headerImage = it },
            updatedGame.metadata.fields["headerImage"]
        )

        // Publishers
        updateField(
            "publishers",
            game.publishers,
            updatedGame.publishers,
            { game.publishers = (it ?: emptyList()).map { c -> companyService.createOrGet(c) }.toMutableList() },
            updatedGame.metadata.fields["publishers"]
        )

        // Developers
        updateField(
            "developers",
            game.developers,
            updatedGame.developers,
            { game.developers = (it ?: emptyList()).map { c -> companyService.createOrGet(c) }.toMutableList() },
            updatedGame.metadata.fields["developers"]
        )

        // Genres
        updateField(
            "genres",
            game.genres,
            updatedGame.genres,
            { game.genres = it ?: emptyList() },
            updatedGame.metadata.fields["genres"]
        )

        // Themes
        updateField(
            "themes",
            game.themes,
            updatedGame.themes,
            { game.themes = it ?: emptyList() },
            updatedGame.metadata.fields["themes"]
        )

        // Keywords
        updateField(
            "keywords",
            game.keywords,
            updatedGame.keywords,
            { game.keywords = it ?: emptyList() },
            updatedGame.metadata.fields["keywords"]
        )

        // Series
        updateField(
            "series",
            game.series,
            updatedGame.series,
            { game.series = it ?: emptyList() },
            updatedGame.metadata.fields["series"]
        )

        // Features
        updateField(
            "features",
            game.features,
            updatedGame.features,
            { game.features = it ?: emptyList() },
            updatedGame.metadata.fields["features"]
        )

        // Perspectives
        updateField(
            "perspectives",
            game.perspectives,
            updatedGame.perspectives,
            { game.perspectives = it ?: emptyList() },
            updatedGame.metadata.fields["perspectives"]
        )

        // Images
        updateField(
            "images",
            game.images,
            updatedGame.images,
            {
                game.replaceMediaSources(
                    "images", updatedGame.mediaSources("images", updatedGame.images.size),
                    updatedGame.metadata.fields.getValue("images")
                )
                game.images = it ?: mutableListOf()
            },
            updatedGame.metadata.fields["images"]
        )

        // Video URLs
        updateField(
            "videoUrls",
            game.videoUrls,
            updatedGame.videoUrls,
            {
                game.replaceMediaSources(
                    "videoUrls", updatedGame.mediaSources("videoUrls", updatedGame.videoUrls.size),
                    updatedGame.metadata.fields.getValue("videoUrls")
                )
                game.videoUrls = it ?: emptyList()
            },
            updatedGame.metadata.fields["videoUrls"]
        )

        return if (wasGameUpdated) game else null
    }

    fun update(game: Game): Game {
        game.updatedAt = Instant.now()
        return gameRepository.save(game)
    }

    fun delete(gameId: Long) {
        gameRepository.deleteById(gameId)
    }

    fun getPotentialMatches(searchTerm: String, platformFilter: Set<Platform>): List<GameSearchResultDto> {
        // 1. Query all plugins for up to 10 results each
        val futures: List<Future<List<Pair<GameMetadataProvider, PluginApiMetadata>>>> = metadataPlugins.map { plugin ->
            executor.submitWithMdc {
                try {
                    plugin.fetchByTitle(searchTerm, platformFilter, 10).map { plugin to it }
                } catch (e: Exception) {
                    val pluginWrapper = pluginManager.getPluginForExtension(plugin::class)
                    log.warn { "Error fetching metadata for searchterm '$searchTerm' with plugin '${(pluginWrapper?.descriptor as GameyfinPluginDescriptor?)?.pluginName ?: pluginWrapper?.pluginId ?: plugin.javaClass.name}': ${e.message}" }
                    log.debug(e) {}
                    emptyList()
                }
            }
        }
        val results = futures.flatMap { it.get() }

        // Filter by platforms (in case some plugins did not respect the platform filter)
        val filteredResults = results
            .mapNotNull { (provider, metadata) ->
                // If no platform filter is provided, keep all games
                if (platformFilter.isEmpty()) return@mapNotNull provider to metadata

                // If metadata has no platforms, keep it (plugins that don't specify platforms)
                val metadataPlatforms = metadata.platforms ?: return@mapNotNull provider to metadata

                // Keep only platforms that match the filter
                val matchingPlatforms = metadataPlatforms.intersect(platformFilter)

                // If no platforms match, exclude this game
                if (matchingPlatforms.isEmpty()) return@mapNotNull null

                // Return game with filtered platforms
                provider to metadata.copy(platforms = matchingPlatforms)
            }

        val providerToManagementEntry =
            filteredResults.toMap().entries.associate { it.key to pluginService.getPluginManagementEntry(it.key.javaClass) }


        // 2. Group by title and release year (if available)
        // (NOTE: This _could_ lead to problems if multiple games have the (almost) same title - see Battlefront 2)
        data class GroupKey(val title: String, val year: Int?)

        fun PluginApiMetadata.groupKey(): GroupKey =
            GroupKey(
                title = this.title.normalizeGameTitle(),
                year = this.release?.atZone(ZoneId.systemDefault())?.year
            )

        val grouped = filteredResults.groupBy { (_, metadata) -> metadata.groupKey() }

        // 3. Merge each group into one GameSearchResultDto using plugin priorities

        fun pluginPriority(plugin: GameMetadataProvider) = providerToManagementEntry[plugin]?.priority ?: 0

        fun mergeGroup(group: List<Pair<GameMetadataProvider, PluginApiMetadata>>): GameSearchResultDto {
            val sorted = group.sortedByDescending { (provider, _) -> pluginPriority(provider) }

            fun <T> pick(selector: (PluginApiMetadata) -> T?): T? = sorted.firstNotNullOfOrNull { selector(it.second) }
            fun <T> pickList(selector: (PluginApiMetadata) -> List<T>?): List<T>? =
                sorted.mapNotNull { selector(it.second) }.firstOrNull { it.isNotEmpty() }

            // Collect originalIds for this group
            val originalIds: Map<String, ExternalProviderIdDto> = group
                .mapNotNull { (provider, metadata) ->
                    val providerId = provider.javaClass.name
                    val pluginId = providerToManagementEntry[provider]?.pluginId ?: return@mapNotNull null
                    val originalId = metadata.originalId
                    if (providerId != null) providerId to ExternalProviderIdDto(pluginId, originalId) else null
                }
                .toMap()

            // Merge and deduplicate coverUrls and headerUrls
            val coverUrls = group.flatMap {
                it.second.coverUrls?.mapNotNull { url ->
                    val pluginId = providerToManagementEntry[it.first]?.pluginId ?: return@mapNotNull null
                    UrlWithSourceDto(url = url.toString(), pluginId = pluginId)
                } ?: emptyList()
            }.distinct()

            val headerUrls = group.flatMap {
                it.second.headerUrls?.mapNotNull { url ->
                    val pluginId = providerToManagementEntry[it.first]?.pluginId ?: return@mapNotNull null
                    UrlWithSourceDto(url = url.toString(), pluginId = pluginId)
                } ?: emptyList()
            }.distinct()

            return GameSearchResultDto(
                title = pick { it.title }!!,
                platforms = pickList { it.platforms?.toList() }?.toSet(),
                coverUrls = coverUrls.ifEmpty { null },
                headerUrls = headerUrls.ifEmpty { null },
                release = pick { it.release },
                publishers = pickList { it.publishedBy?.toList() },
                developers = pickList { it.developedBy?.toList() },
                originalIds = originalIds,
                screenshotUrls = group.flatMap { (provider, metadata) ->
                    val pluginId = providerToManagementEntry[provider]?.pluginId
                    metadata.screenshotUrls.orEmpty().mapNotNull { url ->
                        pluginId?.let { UrlWithSourceDto(url.toString(), it) }
                    }
                }.distinctBy { it.url }.ifEmpty { null }
            )
        }

        // 4. Merge the results
        val mergedResults = grouped.values.map { mergeGroup(it) }

        // 5. Sort the results by fuzzy match ratio and then by release year (newer first)
        val sortedResults = mergedResults
            .map { result ->
                val ratio = FuzzySearch.ratio(searchTerm.normalizeGameTitle(), result.title.normalizeGameTitle())
                result to ratio
            }
            .sortedWith(
                compareByDescending<Pair<GameSearchResultDto, Int>> { it.second }
                    .thenComparator { a, b ->
                        val yearA = a.first.release?.atZone(ZoneId.systemDefault())?.year
                        val yearB = b.first.release?.atZone(ZoneId.systemDefault())?.year
                        when {
                            yearA == yearB -> 0
                            yearA == null -> 1 // nulls last
                            yearB == null -> -1
                            else -> yearB.compareTo(yearA) // newer first
                        }
                    }
            )
            .map { it.first }

        return sortedResults
    }

    fun matchManually(
        originalIds: Map<String, ExternalProviderIdDto>,
        path: Path,
        library: Library,
        replaceGameId: Long? = null,
        persist: Boolean = true
    ): Game? = matchByOriginalIds(originalIds, path, library, replaceGameId, persist)

    /** Provider results are retained for publication; preparing a form must not create database records. */
    class PreparedMetadata internal constructor(
        internal val results: Map<GameMetadataProvider, PluginApiMetadata?>,
        val draft: Game,
        internal val providers: Map<GameMetadataProvider, PluginManagementEntry?> = emptyMap()
    )

    fun prepareMetadata(
        originalIds: Map<String, ExternalProviderIdDto>,
        path: Path,
        library: Library
    ): PreparedMetadata {
        val results = fetchMetadataByOriginalIds(originalIds, null).filterValuesNotNull()
        require(originalIds.isEmpty() || results.isNotEmpty()) { "No metadata returned. Choose another result or enter metadata manually." }
        // Uploads can take hours. Keep the exact provider priorities and sources shown in the form.
        val providers = results.keys.associateWith { pluginService.getPluginManagementEntry(it.javaClass).copy() }
        val draft = mergeResults(results, path, library, persistReferences = false, providers = providers)
        if (originalIds.isEmpty()) {
            draft.title = path.fileName.toString()
            draft.platforms = library.platforms.toMutableList()
        } else {
            draft.platforms = library.platforms.intersect(draft.platforms.toSet()).toMutableList()
        }
        return PreparedMetadata(results, draft, providers)
    }

    @Transactional
    fun createPrepared(prepared: PreparedMetadata, path: Path, library: Library): Game {
        val normalized = filesystemService.validateGamePath(path.toString(), library)
        require(!gameRepository.existsByMetadataPath(normalized.toString())) { "A game already exists at this path" }
        val game = mergeResults(prepared.results, normalized, library, providers = prepared.providers)
        game.title = prepared.draft.title
        game.platforms = prepared.draft.platforms.toMutableList()
        game.metadata.matchConfirmed = true
        return create(game)
    }

    private fun matchByOriginalIds(
        originalIds: Map<String, ExternalProviderIdDto>,
        path: Path,
        library: Library,
        replaceGameId: Long?,
        persist: Boolean,
        refreshGame: Game? = null
    ): Game? {
        val validResults = fetchMetadataByOriginalIds(originalIds, refreshGame).filterValuesNotNull()
        if (validResults.isEmpty()) return handleMissingMetadata(originalIds, refreshGame)

        val mergedGame = mergeResults(validResults, path, library)
        mergedGame.platforms = library.platforms.intersect(mergedGame.platforms.toSet()).toMutableList()

        replaceGame(replaceGameId, mergedGame)
        mergedGame.metadata.matchConfirmed = true

        return if (persist) create(mergedGame) else mergedGame
    }

    private fun fetchMetadataByOriginalIds(
        originalIds: Map<String, ExternalProviderIdDto>,
        refreshGame: Game?
    ): Map<GameMetadataProvider, PluginApiMetadata?> = runBlocking {
        coroutineScope {
            metadataPlugins.associateWith { plugin ->
                async {
                    fetchMetadata(plugin, originalIds[plugin.javaClass.name]?.externalProviderId, refreshGame)
                }.await()
            }
        }
    }

    private fun fetchMetadata(
        plugin: GameMetadataProvider,
        originalId: String?,
        refreshGame: Game?
    ): PluginApiMetadata? {
        if (originalId == null) return null

        return try {
            val metadata = plugin.fetchById(originalId)
            if (metadata != null || refreshGame == null) return metadata

            val title = refreshGame.title?.takeIf { it.isNotBlank() } ?: return null
            val recovered = plugin.fetchByTitle(title, refreshGame.platforms.toSet(), 10)
                .firstOrNull { it.originalId == originalId }
            if (recovered != null) {
                log.debug { "Recovered metadata for game ${refreshGame.id} by title with original ID $originalId" }
            }
            recovered
        } catch (e: Exception) {
            val pluginWrapper = pluginManager.getPluginForExtension(plugin::class)
            log.warn { "Error fetching metadata for game [id: $originalId] with plugin '${(pluginWrapper?.descriptor as GameyfinPluginDescriptor?)?.pluginName ?: pluginWrapper?.pluginId ?: plugin.javaClass.name}': ${e.message}" }
            log.debug(e) {}
            null
        }
    }

    private fun handleMissingMetadata(
        originalIds: Map<String, ExternalProviderIdDto>,
        refreshGame: Game?
    ): Game? {
        if (refreshGame != null) {
            log.warn { "No metadata returned for game ${refreshGame.id} from its saved providers; keeping existing metadata" }
        } else {
            log.error { "No results found for originalIds: $originalIds" }
        }
        return null
    }

    private fun replaceGame(replaceGameId: Long?, mergedGame: Game) {
        if (replaceGameId == null) return

        val existingGame = getById(replaceGameId)
        mergedGame.id = existingGame.id
        mergedGame.createdAt = existingGame.createdAt
        mergedGame.metadata.downloadCount = existingGame.metadata.downloadCount
    }


    fun matchFromFile(path: Path, library: Library): Game? {
        var query = FilenameUtils.removeExtension(path.fileName.toString())

        // (Optional) Step 0: Extract title from filename using regex
        if (config.get(ConfigProperties.Libraries.Scan.ExtractTitleUsingRegex) == true) {
            val regexString = config.get(ConfigProperties.Libraries.Scan.TitleExtractionRegex)
            if (!regexString.isNullOrEmpty()) {
                try {
                    val regex = Regex(regexString)
                    val originalQuery = query
                    query = regex.find(query)?.value?.trim() ?: query.also {
                        log.warn { "No match found for regex '$regexString' in filename '$query'. Using full filename." }
                    }
                    log.debug { "Extracted title '$query' from filename '$originalQuery'" }
                } catch (_: Exception) {
                    log.error { "Title extraction regex ($regexString) is invalid, using fill filename." }
                }
            } else {
                log.warn { "No regex configured for title extraction, using full filename '$query'" }
            }
        }

        // Step 1: Query all metadata plugins for metadata on the provided game title and filter the results
        //         so that only valid results (non-empty) and valid platforms remain
        val metadataResults = queryPlugins(query, library.platforms.toSet())
            .filterValuesNotNull()
            .mapNotNull { (provider, metadata) ->
                val platformFilter = library.platforms.toSet()

                // If the library is not platform specific, keep all games
                if (platformFilter.isEmpty()) return@mapNotNull provider to metadata

                // If metadata has no platforms, keep it (plugins that don't specify platforms)
                val metadataPlatforms = metadata.platforms ?: return@mapNotNull provider to metadata

                // Keep only platforms that match the filter
                val matchingPlatforms = metadataPlatforms.intersect(platformFilter.toSet())

                // If no platforms match, exclude this game
                if (matchingPlatforms.isEmpty()) return@mapNotNull null

                // Return game with filtered platforms
                provider to metadata.copy(platforms = matchingPlatforms)
            }
            .toMap()

        if (metadataResults.isEmpty()) {
            log.debug { "Could not identify game at path '$path'" }
            return null
        }

        // Step 2: Filter results to find the best matching title
        val filteredResults = filterResults(query, metadataResults)

        // Step 3: Merge results into a single Game entity
        val mergedGame = mergeResults(filteredResults, path, library)

        // Step 4: Save the new game
        return mergedGame
    }

    fun getById(id: Long): Game {
        return gameRepository.findByIdOrNull(id) ?: throw IllegalArgumentException("Game with id $id not found")
    }

    fun incrementDownloadCount(game: Game) {
        game.metadata.downloadCount++
        gameRepository.save(game)
    }

    fun getEnumPropertyValues(): GameEnumPropertyValuesDto {
        return GameEnumPropertyValuesDto(
            genres = Genre.entries,
            themes = Theme.entries,
            features = GameFeature.entries,
            perspectives = PlayerPerspective.entries
        )
    }

    /**
     * Queries all (matching) metadata plugins for metadata on the provided game title
     * Runs the queries concurrently and asynchronously
     * @return A map of metadata plugins and their respective results
     */
    private fun queryPlugins(
        gameTitle: String,
        platforms: Set<Platform>
    ): Map<GameMetadataProvider, PluginApiMetadata?> {
        /*
            * Filter plugins by platform support
            * If no platforms are specified, use all plugins
            * If platforms are specified, only use plugins that support at least one of the specified platforms
            * Plugins that do not specify any supported platforms are considered to support all platforms
         */
        val pluginsWithPlatformSupport: List<GameMetadataProvider> = if (platforms.isEmpty()) {
            metadataPlugins
        } else {
            metadataPlugins.filter { plugin ->
                val supportedPlatforms = plugin.supportedPlatforms
                supportedPlatforms.isEmpty() || platforms.any { it in supportedPlatforms }
            }
        }

        val futures = pluginsWithPlatformSupport.associateWith { plugin ->
            executor.submitWithMdc<PluginApiMetadata?> {
                try {
                    plugin.fetchByTitle(gameTitle, platforms).firstOrNull()
                } catch (e: Exception) {
                    val pluginWrapper = pluginManager.getPluginForExtension(plugin::class)
                    log.warn { "Error fetching metadata for game title '$gameTitle' with plugin '${(pluginWrapper?.descriptor as GameyfinPluginDescriptor?)?.pluginName ?: pluginWrapper?.pluginId ?: plugin.javaClass.name}': ${e.message}" }
                    log.debug(e) {}
                    null
                }
            }
        }
        return futures.mapValues { (plugin, future) ->
            try {
                future.get(PLUGIN_QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (_: TimeoutException) {
                future.cancel(true)
                log.warn { "Metadata plugin '${plugin.javaClass.name}' did not respond within ${PLUGIN_QUERY_TIMEOUT_SECONDS}s for title '$gameTitle'" }
                null
            }
        }
    }

    /**
     * Determines the closest matching title from the results
     * Filters the results to only include the best matching title (using an alphanumeric comparison)
     */
    private fun filterResults(
        originalQuery: String,
        results: Map<GameMetadataProvider, PluginApiMetadata>
    ): Map<GameMetadataProvider, PluginApiMetadata> {
        val providerToTitle = results.entries.associate {
            pluginManager.whichPlugin(it.key.javaClass).pluginId to it.value.title
        }

        val bestMatchingTitle = FuzzySearch.extractOne(originalQuery, providerToTitle.values).string

        log.debug {
            "Best matching title: '$bestMatchingTitle' (${
                providerToTitle.count { it.value.fuzzyMatchTitle(bestMatchingTitle) }
            }/${providerToTitle.size} matches) for '$originalQuery' determined from $providerToTitle"
        }

        return results.filter { it.value.title.fuzzyMatchTitle(bestMatchingTitle) }
    }

    /**
     * Merges the results from the metadata plugins into a single Game entity
     * The merging is done by taking the first non-null value for each field
     * The plugin with the highest possible priority is used as the source for each field
     */
    private fun mergeResults(
        results: Map<GameMetadataProvider, PluginApiMetadata?>,
        path: Path,
        library: Library,
        persistReferences: Boolean = true,
        providers: Map<GameMetadataProvider, PluginManagementEntry?> =
            results.keys.associateWith { pluginService.getPluginManagementEntry(it.javaClass) }
    ): Game {
        val mergedGame = Game(path = path, library = library)
        val metadataMap = mutableMapOf<String, GameFieldMetadata>()
        val originalIdsMap = mutableMapOf<PluginManagementEntry, String>()

        // Sort results by plugin priority
        val sortedResults = results.entries.sortedByDescending {
            providers[it.key]?.priority
        }

        sortedResults.forEach { (provider, metadata) ->
            val sourcePlugin = providers[provider] ?: return@forEach
            if (metadata == null) return@forEach

            originalIdsMap[sourcePlugin] = metadata.originalId
            applyMetadataFields(metadata, sourcePlugin, mergedGame, metadataMap, persistReferences)
        }

        mergedGame.metadata.fields = metadataMap
        mergedGame.metadata.originalIds = originalIdsMap

        return mergedGame
    }

    /**
     * Sets a field on the merged game if it has not already been set by a higher-priority plugin.
     */
    private fun <T> setFieldIfAbsent(
        fieldName: String,
        value: T?,
        metadataMap: MutableMap<String, GameFieldMetadata>,
        sourcePlugin: PluginManagementEntry,
        setter: (T) -> Unit
    ) {
        if (value != null && !metadataMap.containsKey(fieldName)) {
            setter(value)
            metadataMap[fieldName] = GameFieldMetadata(source = GameFieldPluginSource(plugin = sourcePlugin))
        }
    }

    /**
     * Applies all metadata fields from a single plugin result onto the merged game,
     * respecting the first-write-wins rule via [setFieldIfAbsent].
     */
    private fun applyMetadataFields(
        metadata: PluginApiMetadata,
        sourcePlugin: PluginManagementEntry,
        mergedGame: Game,
        metadataMap: MutableMap<String, GameFieldMetadata>,
        persistReferences: Boolean = true
    ) {
        fun image(url: String, type: ImageType): Image = Image(originalUrl = url, type = type).let {
            if (persistReferences) imageService.createOrGet(it) else it
        }

        fun company(name: String, type: CompanyType): Company = Company(name = name, type = type).let {
            if (persistReferences) companyService.createOrGet(it) else it
        }
        setFieldIfAbsent("platforms", metadata.platforms?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.platforms = it.toMutableList()
        }
        setFieldIfAbsent("title", metadata.title.takeIf { it.isNotBlank() }, metadataMap, sourcePlugin) {
            mergedGame.title = it
        }
        setFieldIfAbsent("summary", metadata.description?.takeIf { it.isNotBlank() }, metadataMap, sourcePlugin) {
            mergedGame.summary = it
        }
        setFieldIfAbsent("coverImage", metadata.coverUrls?.firstOrNull(), metadataMap, sourcePlugin) {
            mergedGame.coverImage = image(it.toString(), ImageType.COVER)
        }
        setFieldIfAbsent("headerImage", metadata.headerUrls?.firstOrNull(), metadataMap, sourcePlugin) {
            mergedGame.headerImage = image(it.toString(), ImageType.HEADER)
        }
        setFieldIfAbsent("release", metadata.release, metadataMap, sourcePlugin) {
            mergedGame.release = it
        }
        setFieldIfAbsent("userRating", metadata.userRating, metadataMap, sourcePlugin) {
            mergedGame.userRating = it
        }
        setFieldIfAbsent("criticRating", metadata.criticRating, metadataMap, sourcePlugin) {
            mergedGame.criticRating = it
        }
        setFieldIfAbsent("publishers", metadata.publishedBy?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.publishers =
                it.map { name -> company(name, CompanyType.PUBLISHER) }.toMutableList()
        }
        setFieldIfAbsent("developers", metadata.developedBy?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.developers =
                it.map { name -> company(name, CompanyType.DEVELOPER) }.toMutableList()
        }
        setFieldIfAbsent("genres", metadata.genres?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.genres = it.toList()
        }
        setFieldIfAbsent("themes", metadata.themes?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.themes = it.toList()
        }
        setFieldIfAbsent("keywords", metadata.keywords?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.keywords = it.toList()
        }
        val series = metadata.series?.map(String::trim)?.filter { it.isNotEmpty() && it.length <= 255 }?.distinct()
        setFieldIfAbsent("series", series?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.series = it
        }
        setFieldIfAbsent("features", metadata.features?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.features = it.toList()
        }
        setFieldIfAbsent("perspectives", metadata.perspectives?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.perspectives = it.toList()
        }
        setFieldIfAbsent(
            "images",
            metadata.screenshotUrls?.takeIf { it.isNotEmpty() },
            metadataMap,
            sourcePlugin
        ) { screenshotUrls ->
            mergedGame.images = screenshotUrls.map {
                image(it.toString(), ImageType.SCREENSHOT)
            }.toMutableList()
        }
        setFieldIfAbsent("videoUrls", metadata.videoUrls?.takeIf { it.isNotEmpty() }, metadataMap, sourcePlugin) {
            mergedGame.videoUrls = it.toList()
        }
    }

    private fun String.fuzzyMatchTitle(other: String): Boolean {
        val minRatio = config.get(ConfigProperties.Libraries.Scan.TitleMatchMinRatio)!!
        return FuzzySearch.ratio(this.normalizeGameTitle(), other.normalizeGameTitle()) > minRatio
    }

    fun String.normalizeGameTitle(): String = this.alphaNumeric().replaceRomanNumerals().removeMultiSpaces()
}
