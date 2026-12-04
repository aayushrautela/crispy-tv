package com.crispy.tv.player

data class WatchHistoryRequest(
    val itemId: String? = null,
    val contentType: MetadataLabMediaType,
    val title: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val absoluteEpisodeNumber: Int? = null,
)

data class WatchHistoryResult(
    val statusMessage: String,
    val accepted: Boolean = false,
)

data class CanonicalContinueWatchingItem(
    val id: String,
    val titleItemId: String,
    val playbackItemId: String,
    val localKey: String = titleItemId,
    val itemType: String,
    val title: String,
    val imdbId: String? = null,
    val episodeTitle: String? = null,
    val season: Int?,
    val episode: Int?,
    val progressPercent: Double?,
    val lastUpdatedEpochMs: Long,
    val artworkUrl: String? = null,
    val logoUrl: String? = null,
    val stillUrl: String? = null,
    val addonId: String? = null,
    val subtitle: String? = null,
    val absoluteEpisodeNumber: Int? = null,
    val genre: String? = null,
    val artworkHighUrl: String? = null,
    val artworkLowUrl: String? = null,
) {
    val type: String
    get() = when (itemType.lowercase()) {
        "show", "tv", "series", "episode" -> MetadataLabMediaType.SERIES.label
        "anime" -> MetadataLabMediaType.ANIME.label
        else -> MetadataLabMediaType.MOVIE.label
    }

    val watchedAtEpochMs: Long
    get() = lastUpdatedEpochMs
}

data class CanonicalContinueWatchingResult(
    val statusMessage: String,
    val entries: List<CanonicalContinueWatchingItem> = emptyList(),
    val isError: Boolean = false,
)

data class CanonicalWatchStateSnapshot(
    val isWatched: Boolean,
    val watchedAtEpochMs: Long?,
    val isInWatchlist: Boolean,
    val liked: Boolean?,
    val playCount: Int = 0,
    val resumePositionSeconds: Double? = null,
    val durationSeconds: Double? = null,
    val progressPercent: Double? = null,
    val lastPlayedAtEpochMs: Long? = null,
)

enum class ProviderCommentScope {
    MOVIE,
    SHOW,
    SEASON,
    EPISODE
}

data class ProviderCommentQuery(
    val scope: ProviderCommentScope,
    val imdbId: String,
    val season: Int? = null,
    val episode: Int? = null,
    val page: Int = 1,
    val limit: Int = 10
)

data class ProviderComment(
    val id: String,
    val username: String,
    val text: String,
    val spoiler: Boolean,
    val createdAtEpochMs: Long,
    val likes: Int
)

data class ProviderCommentResult(
    val statusMessage: String,
    val comments: List<ProviderComment> = emptyList()
)


data class PlaybackIdentity(
    val itemId: String?,
    val seriesItemId: String? = null,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
    val contentType: MetadataLabMediaType,
    val season: Int? = null,
    val episode: Int? = null,
    val title: String,
    val year: Int? = null,
    val showTitle: String? = null,
    val showYear: Int? = null,
    val parentMediaType: String? = null,
    val absoluteEpisodeNumber: Int? = null,
)

data class WatchProgressSnapshot(
    val currentTimeSeconds: Double,
    val durationSeconds: Double,
    val lastUpdatedEpochMs: Long
) {
    val progressPercent: Double
        get() = if (durationSeconds <= 0.0) 0.0 else (currentTimeSeconds / durationSeconds) * 100.0
}

interface WatchHistoryService {
    suspend fun markWatched(request: WatchHistoryRequest): WatchHistoryResult

    suspend fun unmarkWatched(request: WatchHistoryRequest): WatchHistoryResult

    suspend fun setInWatchlist(
        request: WatchHistoryRequest,
        inWatchlist: Boolean,
    ): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Watchlist unavailable.")
    }

    suspend fun setLiked(
        request: WatchHistoryRequest,
        liked: Boolean?,
    ): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Rating unavailable.")
    }

    suspend fun removeFromPlayback(playbackId: String): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Playback removal unavailable.")
    }

    /**
     * `nowMs` has no default, and that is deliberate.
     *
     * It used to default to `System.currentTimeMillis()`, which is the only
     * platform-specific expression in this file and the reason
     * `compileKotlinLinuxX64` failed when this module became multiplatform. The
     * import-based purity gate passed it, because `System` is in `java.lang` and
     * needs no import on the JVM -- so it is invisible to any check that reads
     * import lines, and only a real Kotlin/Native compile catches it. That is the
     * whole argument for keeping the `linuxX64` target.
     *
     * Reading the clock inside a default argument also hides the read from
     * callers, which is the opposite of what the rest of this repository does: it
     * passes `nowMs` explicitly so behaviour is a function of the inputs.
     */
    suspend fun getCanonicalContinueWatching(
        limit: Int,
        nowMs: Long,
    ): CanonicalContinueWatchingResult {
        return CanonicalContinueWatchingResult(statusMessage = "Canonical continue watching unavailable.", isError = true)
    }

    suspend fun getCanonicalWatchState(identity: PlaybackIdentity): CanonicalWatchStateSnapshot? {
        return null
    }

    suspend fun getTitleWatchState(
        itemId: String,
        contentType: MetadataLabMediaType,
    ): CanonicalWatchStateSnapshot? {
        return null
    }

    suspend fun fetchProviderComments(query: ProviderCommentQuery): ProviderCommentResult {
        return ProviderCommentResult(statusMessage = "Provider comments unavailable.")
    }

    suspend fun getLocalWatchProgress(identity: PlaybackIdentity): WatchProgressSnapshot? {
        return null
    }

    suspend fun setTitleInWatchlist(
        itemId: String,
        inWatchlist: Boolean,
    ): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Watchlist unavailable.")
    }

    suspend fun setTitleLiked(
        itemId: String,
        liked: Boolean?,
    ): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Rating unavailable.")
    }

    suspend fun removeLocalWatchProgress(identity: PlaybackIdentity): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Local watch progress removal unavailable.")
    }

    suspend fun onPlaybackStarted(identity: PlaybackIdentity, positionMs: Long, durationMs: Long) {
    }

    suspend fun onPlaybackProgress(identity: PlaybackIdentity, positionMs: Long, durationMs: Long, isPlaying: Boolean) {
    }

    suspend fun onPlaybackStopped(identity: PlaybackIdentity, positionMs: Long, durationMs: Long) {
    }

}

object UnavailableWatchHistoryService : WatchHistoryService {
    override suspend fun markWatched(request: WatchHistoryRequest): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Watch history service unavailable.")
    }

    override suspend fun unmarkWatched(request: WatchHistoryRequest): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Watch history service unavailable.")
    }

    override suspend fun removeFromPlayback(playbackId: String): WatchHistoryResult {
        return WatchHistoryResult(statusMessage = "Watch history service unavailable.")
    }

    override suspend fun fetchProviderComments(query: ProviderCommentQuery): ProviderCommentResult {
        return ProviderCommentResult(statusMessage = "Watch history service unavailable.")
    }

}
