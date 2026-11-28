package org.gameyfin.pluginapi.gamemetadata

import java.net.URI
import java.time.Instant

/**
 * Represents metadata for a game, including identifiers, descriptive information, media, ratings, and categorization.
 *
 * @property originalId The unique identifier for the game from the original source.
 * @property title The title of the game.
 * @property description A description of the game, or null if not available.
 * @property coverUrls List of URIs to the game's cover images, or null if not available.
 * @property headerUrls List of URIs to the game's header images, or null if not available.
 * @property release The release date and time of the game, or null if not available.
 * @property userRating The user rating for the game, or null if not available.
 * @property criticRating The critic rating for the game, or null if not available.
 * @property developedBy The set of developer names, or null if not available.
 * @property publishedBy The set of publisher names, or null if not available.
 * @property genres The set of genres associated with the game, or null if not available.
 * @property themes The set of themes associated with the game, or null if not available.
 * @property keywords The set of keywords associated with the game, or null if not available.
 * @property screenshotUrls The set of URIs to screenshots, or null if not available.
 * @property videoUrls The set of URIs to videos, or null if not available.
 * @property features The set of features associated with the game, or null if not available.
 * @property series The official game series names, or null if not available.
 * @property perspectives The set of player perspectives, or null if not available.
 */
data class GameMetadata(
    val originalId: String,
    val title: String,
    val platforms: Set<Platform>? = null,
    val description: String? = null,
    val coverUrls: Set<URI>? = null,
    val headerUrls: Set<URI>? = null,
    val release: Instant? = null,
    val userRating: Int? = null,
    val criticRating: Int? = null,
    val developedBy: Set<String>? = null,
    val publishedBy: Set<String>? = null,
    val genres: Set<Genre>? = null,
    val themes: Set<Theme>? = null,
    val keywords: Set<String>? = null,
    val screenshotUrls: Set<URI>? = null,
    val videoUrls: Set<URI>? = null,
    val features: Set<GameFeature>? = null,
    val perspectives: Set<PlayerPerspective>? = null,
    val series: Set<String>?
) {
    // Preserve the constructor and default-argument entry point used by installed plugins.
    constructor(
        originalId: String,
        title: String,
        platforms: Set<Platform>? = null,
        description: String? = null,
        coverUrls: Set<URI>? = null,
        headerUrls: Set<URI>? = null,
        release: Instant? = null,
        userRating: Int? = null,
        criticRating: Int? = null,
        developedBy: Set<String>? = null,
        publishedBy: Set<String>? = null,
        genres: Set<Genre>? = null,
        themes: Set<Theme>? = null,
        keywords: Set<String>? = null,
        screenshotUrls: Set<URI>? = null,
        videoUrls: Set<URI>? = null,
        features: Set<GameFeature>? = null,
        perspectives: Set<PlayerPerspective>? = null
    ) : this(
        originalId, title, platforms, description, coverUrls, headerUrls, release, userRating, criticRating,
        developedBy, publishedBy, genres, themes, keywords, screenshotUrls, videoUrls, features, perspectives, series = null
    )

    // Preserve copy/copy$default for plugins compiled against the earlier metadata API.
    fun copy(
        originalId: String = this.originalId,
        title: String = this.title,
        platforms: Set<Platform>? = this.platforms,
        description: String? = this.description,
        coverUrls: Set<URI>? = this.coverUrls,
        headerUrls: Set<URI>? = this.headerUrls,
        release: Instant? = this.release,
        userRating: Int? = this.userRating,
        criticRating: Int? = this.criticRating,
        developedBy: Set<String>? = this.developedBy,
        publishedBy: Set<String>? = this.publishedBy,
        genres: Set<Genre>? = this.genres,
        themes: Set<Theme>? = this.themes,
        keywords: Set<String>? = this.keywords,
        screenshotUrls: Set<URI>? = this.screenshotUrls,
        videoUrls: Set<URI>? = this.videoUrls,
        features: Set<GameFeature>? = this.features,
        perspectives: Set<PlayerPerspective>? = this.perspectives
    ): GameMetadata = GameMetadata(
        originalId, title, platforms, description, coverUrls, headerUrls, release, userRating, criticRating,
        developedBy, publishedBy, genres, themes, keywords, screenshotUrls, videoUrls, features, perspectives, series = series
    )
}
