package com.crispy.tv.watchhistory

import com.crispy.tv.backend.BackendContext
import com.crispy.tv.backend.BackendContextResolver
import com.crispy.tv.backend.CrispyBackendClient
import com.crispy.tv.backend.ItemLookupInput
import com.crispy.tv.backend.PlaybackEventInput
import com.crispy.tv.backend.WatchMutationInput
import com.crispy.tv.player.CanonicalContinueWatchingItem
import com.crispy.tv.player.CanonicalContinueWatchingResult
import com.crispy.tv.player.CanonicalWatchStateSnapshot
import com.crispy.tv.player.EpisodeListProvider
import com.crispy.tv.player.MetadataLabMediaType
import com.crispy.tv.player.PlaybackIdentity
import com.crispy.tv.player.WatchHistoryRequest
import com.crispy.tv.player.WatchHistoryResult
import com.crispy.tv.player.WatchHistoryService
import com.crispy.tv.player.WatchProgressSnapshot
import com.crispy.tv.domain.watch.PlaybackProgressPolicy
import com.crispy.tv.domain.watch.formatIso8601Instant
import com.crispy.tv.domain.watch.parseIso8601InstantToEpochMillis
import com.crispy.tv.platform.AppLogger
import com.crispy.tv.platform.KeyValueStore
import com.crispy.tv.platform.MonotonicClock
import com.crispy.tv.platform.TimeSource
import com.crispy.tv.watchhistory.progress.WatchProgress
import com.crispy.tv.watchhistory.progress.WatchProgressStore
import com.crispy.tv.backend.ClientMediaCard
import com.crispy.tv.backend.WatchStateResponse

/**
 * The backend-backed [WatchHistoryService].
 *
 * Takes its collaborators as interfaces rather than a `Context`, so it holds no
 * Android type of its own; the platform wiring is the caller's. It still builds
 * the [WatchProgressStore] itself, because the store's *name* is this service's
 * private business: two callers passing a `WatchProgressStore` in would each have
 * to know the same preferences file name, and nothing would stop them disagreeing.
 */
class BackendWatchHistoryService(
    progressStore: KeyValueStore,
    private val timeSource: TimeSource,
    monotonicClock: MonotonicClock,
    private val logger: AppLogger,
    private val backend: CrispyBackendClient,
    private val backendContextResolver: BackendContextResolver,
    private val episodeListProvider: EpisodeListProvider,
    private val config: WatchHistoryConfig = WatchHistoryConfig(),
) : WatchHistoryService {
    private val watchProgressStore =
        WatchProgressStore(
            store = progressStore,
            timeSource = timeSource,
            monotonicClock = monotonicClock,
            logger = logger,
        )
    private val appVersion = config.appVersion.trim().ifBlank { "dev" }

    override suspend fun markWatched(request: WatchHistoryRequest): WatchHistoryResult {
        return syncWatchedMutation(request, shouldMark = true)
    }

    override suspend fun unmarkWatched(request: WatchHistoryRequest): WatchHistoryResult {
        return syncWatchedMutation(request, shouldMark = false)
    }

    override suspend fun setInWatchlist(
        request: WatchHistoryRequest,
        inWatchlist: Boolean,
    ): WatchHistoryResult {
        val backendContext = getBackendContext()
            ?: return WatchHistoryResult(statusMessage = "Select a profile to update watchlist.")
        val itemId = request.itemId?.trim()?.ifBlank { null }
            ?: return WatchHistoryResult(statusMessage = "Watchlist update failed.")
        val action = try {
            if (inWatchlist) {
                backend.putWatchlist(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = itemId,
                )
            } else {
                backend.deleteWatchlist(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = itemId,
                )
            }
        } catch (error: Throwable) {
            return WatchHistoryResult(statusMessage = error.message ?: "Watchlist update failed.")
        }

        return WatchHistoryResult(
            statusMessage = if (action.accepted) "" else (action.reason ?: "Rating update failed."),
            accepted = action.accepted,
        )
    }

    override suspend fun setTitleInWatchlist(
        itemId: String,
        inWatchlist: Boolean,
    ): WatchHistoryResult {
        val backendContext = getBackendContext()
            ?: return WatchHistoryResult(statusMessage = "Select a profile to update watchlist.")
        val normalizedItemId = itemId.trim().ifBlank {
            return WatchHistoryResult(statusMessage = "Watchlist update failed.")
        }

        val action = try {
            if (inWatchlist) {
                backend.putWatchlist(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = normalizedItemId,
                )
            } else {
                backend.deleteWatchlist(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = normalizedItemId,
                )
            }
        } catch (error: Throwable) {
            return WatchHistoryResult(statusMessage = error.message ?: "Watchlist update failed.")
        }

        return WatchHistoryResult(
            statusMessage = if (action.accepted) "" else (action.reason ?: "Watchlist update failed."),
            accepted = action.accepted,
        )
    }

    override suspend fun setLiked(
        request: WatchHistoryRequest,
        liked: Boolean?,
    ): WatchHistoryResult {
        val backendContext = getBackendContext()
            ?: return WatchHistoryResult(statusMessage = "Select a profile to update ratings.")
        val itemId = request.itemId?.trim()?.ifBlank { null }
            ?: return WatchHistoryResult(statusMessage = "Rating update failed.")
        val action = try {
            if (liked == null) {
                backend.deleteRating(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = itemId,
                )
            } else {
                backend.setLiked(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = itemId,
                    liked = liked,
                )
            }
        } catch (error: Throwable) {
            return WatchHistoryResult(statusMessage = error.message ?: "Rating update failed.")
        }

        return WatchHistoryResult(
            statusMessage = if (action.accepted) {
                when (liked) {
                    true -> "Liked."
                    false -> "Disliked."
                    null -> "Vote removed."
                }
            } else {
                "Rating update failed."
            },
            accepted = action.accepted,
        )
    }

    override suspend fun setTitleLiked(
        itemId: String,
        liked: Boolean?,
    ): WatchHistoryResult {
        val backendContext = getBackendContext()
            ?: return WatchHistoryResult(statusMessage = "Select a profile to update ratings.")
        val normalizedItemId = itemId.trim().ifBlank {
            return WatchHistoryResult(statusMessage = "Rating update failed.")
        }

        val action = try {
            if (liked == null) {
                backend.deleteRating(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = normalizedItemId,
                )
            } else {
                backend.setLiked(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    itemId = normalizedItemId,
                    liked = liked,
                )
            }
        } catch (error: Throwable) {
            return WatchHistoryResult(statusMessage = error.message ?: "Rating update failed.")
        }

        return WatchHistoryResult(
            statusMessage = if (action.accepted) {
                when (liked) {
                    true -> "Liked."
                    false -> "Disliked."
                    null -> "Vote removed."
                }
            } else {
                "Rating update failed."
            },
            accepted = action.accepted,
        )
    }

    override suspend fun removeFromPlayback(playbackId: String): WatchHistoryResult {
        val trimmedId = playbackId.trim()
        if (trimmedId.isEmpty()) {
            return WatchHistoryResult(statusMessage = "Playback id missing.")
        }

        val backendContext = getBackendContext()
            ?: return WatchHistoryResult(statusMessage = "Select a profile to update continue watching.")

        val action = try {
            backend.dismissContinueWatching(
                accessToken = backendContext.accessToken,
                profileId = backendContext.profileId,
                itemId = trimmedId,
            )
        } catch (_: Throwable) {
            return WatchHistoryResult(statusMessage = "Continue watching removal failed.")
        }

        return WatchHistoryResult(
            statusMessage = if (action.accepted) "" else (action.reason ?: "Continue watching removal unavailable."),
            accepted = action.accepted,
        )
    }

    override suspend fun getCanonicalContinueWatching(
        limit: Int,
        nowMs: Long,
    ): CanonicalContinueWatchingResult {
        val targetLimit = limit.coerceAtLeast(1)
        return listCanonicalBackendContinueWatchingItems(targetLimit, nowMs)
    }

    override suspend fun getCanonicalWatchState(identity: PlaybackIdentity): CanonicalWatchStateSnapshot? {
        val backendContext = getBackendContext()
        val input = identity.toPlaybackLookupInput()
        val backendSnapshot =
            if (backendContext == null || input == null) {
                null
            } else {
                try {
                    val itemId =
                        backend.resolvePlayback(
                            accessToken = backendContext.accessToken,
                            input = input,
                        ).item.itemId.trim().takeIf { it.isNotBlank() } ?: return null
                    val envelope = backend.getWatchState(
                        accessToken = backendContext.accessToken,
                        profileId = backendContext.profileId,
                        itemId = itemId,
                    )
                    envelope.item.toCanonicalWatchStateSnapshot()
                } catch (_: Throwable) {
                    null
                }
        }
        return backendSnapshot
    }

    override suspend fun getTitleWatchState(
        itemId: String,
        contentType: MetadataLabMediaType,
    ): CanonicalWatchStateSnapshot? {
        val normalizedItemId = itemId.trim().ifBlank { return null }
        val backendContext = getBackendContext()
        val backendSnapshot =
            if (backendContext == null) {
                null
            } else {
                try {
                    backend.getWatchState(
                        accessToken = backendContext.accessToken,
                        profileId = backendContext.profileId,
                        itemId = normalizedItemId,
                    ).item.toCanonicalWatchStateSnapshot()
                } catch (_: Throwable) {
                    null
                }
            }
        return backendSnapshot
    }

    override suspend fun getLocalWatchProgress(identity: PlaybackIdentity): WatchProgressSnapshot? {
        val parts = progressKeyParts(identity) ?: return null
        val progress = watchProgressStore.getWatchProgress(
            id = parts.id,
            type = parts.type,
            episodeId = parts.episodeId,
        ) ?: return null
        return WatchProgressSnapshot(
            currentTimeSeconds = progress.currentTimeSeconds,
            durationSeconds = progress.durationSeconds,
            lastUpdatedEpochMs = progress.lastUpdatedEpochMs,
        )
    }

    override suspend fun removeLocalWatchProgress(identity: PlaybackIdentity): WatchHistoryResult {
        val parts = progressKeyParts(identity)
            ?: return WatchHistoryResult(statusMessage = "Missing playback identity.")

        watchProgressStore.removeAllWatchProgressForContent(
            id = parts.id,
            type = parts.type,
            addBaseTombstone = true,
        )
        watchProgressStore.addContinueWatchingRemoved(id = parts.id, type = parts.type)

        return WatchHistoryResult(statusMessage = "")
    }

    override suspend fun onPlaybackStarted(identity: PlaybackIdentity, positionMs: Long, durationMs: Long) {
        onPlaybackProgress(identity = identity, positionMs = positionMs, durationMs = durationMs, isPlaying = true)
    }

    override suspend fun onPlaybackProgress(identity: PlaybackIdentity, positionMs: Long, durationMs: Long, isPlaying: Boolean) {
        val parts = progressKeyParts(identity) ?: return

        // Pure gating/pinning lives in PlaybackProgressPolicy (contract-tested).
        val resolved = PlaybackProgressPolicy.resolveProgressWrite(positionMs = positionMs, durationMs = durationMs) ?: return

        // Server derives runtime from TMDB, so always report position even when the
        // player doesn't know the duration (torrent/addy sources). Client duration is
        // only a last-resort hint and is omitted when unknown.
        val durationSeconds = if (durationMs > 0L) durationMs.toDouble() / 1000.0 else 0.0
        if (durationSeconds > 0.0) {
            watchProgressStore.setContentDuration(
                id = parts.id,
                type = parts.type,
                durationSeconds = durationSeconds,
                episodeId = parts.episodeId,
            )
        }

        val existing = watchProgressStore.getWatchProgress(
            id = parts.id,
            type = parts.type,
            episodeId = parts.episodeId,
        )
        val storedDuration = if (durationSeconds > 0.0) durationSeconds else existing?.durationSeconds ?: 0.0
        val next =
            (existing ?: WatchProgress(currentTimeSeconds = 0.0, durationSeconds = storedDuration, lastUpdatedEpochMs = 0L))
                .copy(
                    currentTimeSeconds = resolved.storedPositionMs.toDouble() / 1000.0,
                    durationSeconds = storedDuration,
                )

        watchProgressStore.setWatchProgress(
            id = parts.id,
            type = parts.type,
            progress = next,
            episodeId = parts.episodeId,
        )

        sendPlaybackEvent(
            identity = identity,
            positionMs = resolved.eventPositionMs,
            durationMs = durationMs,
            eventType = if (isPlaying) "playback_progress" else "playback_progress_snapshot",
        )
    }

    override suspend fun onPlaybackStopped(identity: PlaybackIdentity, positionMs: Long, durationMs: Long) {
        val resolved = PlaybackProgressPolicy.resolveProgressWrite(positionMs = positionMs, durationMs = durationMs) ?: return
        onPlaybackProgress(identity = identity, positionMs = resolved.eventPositionMs, durationMs = durationMs, isPlaying = false)
        sendPlaybackEvent(
            identity = identity,
            positionMs = resolved.eventPositionMs,
            durationMs = durationMs,
            eventType = if (resolved.isCompleted) {
                "playback_completed"
            } else {
                "playback_progress_snapshot"
            },
        )
    }

    private suspend fun syncWatchedMutation(request: WatchHistoryRequest, shouldMark: Boolean): WatchHistoryResult {
        val backendContext = getBackendContext() ?: return WatchHistoryResult(statusMessage = "Select a profile to update watched state.")
        val mutationInput = buildWatchMutationInput(request)
            ?: return WatchHistoryResult(statusMessage = "Watched update failed.")

        val response = try {
            if (shouldMark) {
                backend.markWatched(backendContext.accessToken, backendContext.profileId, mutationInput)
            } else {
                backend.unmarkWatched(backendContext.accessToken, backendContext.profileId, mutationInput)
            }
        } catch (_: Throwable) {
            null
        } ?: return WatchHistoryResult(statusMessage = "Watched update failed.")

        return WatchHistoryResult(
            statusMessage = if (response.accepted) "" else (response.reason ?: "Watched update failed."),
            accepted = response.accepted,
        )
    }

    private suspend fun listCanonicalBackendContinueWatchingItems(
        limit: Int,
        nowMs: Long,
    ): CanonicalContinueWatchingResult {
        val backendContext = getBackendContext()
            ?: return CanonicalContinueWatchingResult(
                statusMessage = "Sign in and select a profile to load continue watching.",
                isError = true,
            )

        return try {
            val entries = backend
                .listContinueWatching(
                    accessToken = backendContext.accessToken,
                    profileId = backendContext.profileId,
                    limit = limit.coerceAtLeast(1),
                ).items
                .toCanonicalContinueWatchingItems(nowMs = nowMs, limit = limit)
            val status = if (entries.isNotEmpty()) "" else "No continue watching entries available."
            CanonicalContinueWatchingResult(statusMessage = status, entries = entries)
        } catch (_: Throwable) {
            CanonicalContinueWatchingResult(
                statusMessage = "Continue watching temporarily unavailable.",
                entries = emptyList(),
                isError = true,
            )
        }
    }

    private suspend fun sendPlaybackEvent(
        identity: PlaybackIdentity,
        positionMs: Long,
        durationMs: Long,
        eventType: String,
    ) {
        val backendContext = getBackendContext() ?: return
        val itemId = identity.itemId?.trim()?.takeIf { it.isNotBlank() } ?: return

        val playbackInput = PlaybackEventInput(
            clientEventId = buildClientEventId(identity, eventType),
            eventType = eventType,
            itemId = itemId,
            positionSeconds = positionMs.coerceAtLeast(0L).toDouble() / 1000.0,
            durationSeconds = if (durationMs > 0L) durationMs.toDouble() / 1000.0 else null,
            seasonNumber = identity.season,
            episodeNumber = identity.episode,
            occurredAt = formatIso8601Instant(timeSource.nowMs()),
            payload = mapOf(
                "source" to "android",
                "appVersion" to appVersion,
                "title" to identity.title,
                "showTitle" to identity.showTitle,
            ),
        )

        logger.debug(
            "WatchEvent",
            "sendPlaybackEvent: eventType=$eventType itemId=${identity.itemId} season=${identity.season} episode=${identity.episode} " +
                "posSec=${playbackInput.positionSeconds} durSec=${playbackInput.durationSeconds} payload=${playbackInput.payload}",
        )

        try {
            backend.sendWatchEvent(
                accessToken = backendContext.accessToken,
                profileId = backendContext.profileId,
                input = playbackInput,
            )
        } catch (error: Throwable) {
            logger.warn("WatchEvent", "Failed to send playback event ($eventType) for ${identity.itemId}", error)
        }
    }

    private fun buildClientEventId(identity: PlaybackIdentity, eventType: String): String {
        val suffix =
            listOfNotNull(
                identity.itemId?.trim()?.takeIf { it.isNotBlank() },
                identity.season?.toString(),
                identity.episode?.toString(),
                identity.absoluteEpisodeNumber?.toString(),
            ).filterNot { it.isBlank() }
                .joinToString(":")
                .ifBlank { identity.title.trim().replace(' ', '_') }
        return "$eventType:$suffix:${timeSource.nowMs()}"
    }

    private suspend fun getBackendContext(): BackendContext? {
        if (!backend.isConfigured()) {
            return null
        }
        return backendContextResolver.resolve()
    }

    private fun progressKeyParts(identity: PlaybackIdentity): ProgressKeyParts? {
        val type = when (identity.contentType) {
            MetadataLabMediaType.MOVIE -> "movie"
            MetadataLabMediaType.SERIES -> "show"
            MetadataLabMediaType.ANIME -> "anime"
        }

        val itemId = identity.itemId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val episodeId =
            if (identity.contentType != MetadataLabMediaType.MOVIE && identity.season != null && identity.episode != null) {
                "$itemId:${identity.season}:${identity.episode}"
            } else {
                null
            }

        return ProgressKeyParts(type = type, id = itemId, episodeId = episodeId)
    }

    private data class ProgressKeyParts(
        val type: String,
        val id: String,
        val episodeId: String?,
    )

    private fun PlaybackIdentity.toPlaybackLookupInput(): ItemLookupInput? {
        val itemId = itemId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return ItemLookupInput(itemId = itemId)
    }

    private fun WatchStateResponse.toCanonicalWatchStateSnapshot(): CanonicalWatchStateSnapshot {
        return CanonicalWatchStateSnapshot(
            isWatched = watched != null,
            watchedAtEpochMs = parseIsoToEpochMs(watched?.watchedAt),
            isInWatchlist = false,
            liked = liked,
            playCount = playCount,
            resumePositionSeconds = resumePositionSeconds,
            durationSeconds = durationSeconds,
            progressPercent = progressPercent,
            lastPlayedAtEpochMs = parseIsoToEpochMs(lastPlayedAt),
        )
    }

    private fun buildWatchMutationInput(request: WatchHistoryRequest): WatchMutationInput? {
        val itemId = request.itemId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        logger.debug(
            "WatchMutation",
            "buildWatchMutationInput: itemId=$itemId season=${request.season} episode=${request.episode} contentType=${request.contentType.label}",
        )
        return WatchMutationInput(
            itemId = itemId,
            occurredAt = formatIso8601Instant(timeSource.nowMs()),
            seasonNumber = request.season,
            episodeNumber = request.episode,
            payload = mapOf(
                "source" to "android",
                "appVersion" to appVersion,
                "contentType" to request.contentType.label,
                "title" to request.title,
                "season" to request.season,
                "episode" to request.episode,
                "absoluteEpisodeNumber" to request.absoluteEpisodeNumber,
            ),
        )
    }

    private fun List<ClientMediaCard>.toCanonicalContinueWatchingItems(
        nowMs: Long,
        limit: Int,
    ): List<CanonicalContinueWatchingItem> {
        return asSequence()
            .mapNotNull { item -> item.toCanonicalContinueWatchingItem(nowMs) }
            .sortedByDescending { entry -> entry.lastUpdatedEpochMs }
            .take(limit.coerceAtLeast(1))
            .toList()
    }

    private fun ClientMediaCard.toCanonicalContinueWatchingItem(nowMs: Long): CanonicalContinueWatchingItem? {
        val progress = progress
        if (progress == null) {
            logger.debug("CWParse", "drop(itemId=${itemId}, name=${title}): progress null")
            return null
        }
        val progressPercent = progress.percent
            ?: progressPercent(progress.positionSeconds?.toDouble(), progress.durationSeconds?.toDouble())
        if (progressPercent == null) {
            // A resume position (or last-played timestamp) means the item is still in
            // progress even when the server could not derive a percent (e.g. missing
            // metadata runtime). Keep it as "Continue" rather than dropping it.
            val positionSeconds = progress.positionSeconds
            val hasResume = (positionSeconds != null && positionSeconds > 0)
                || progress.lastPlayedAt != null
            if (!hasResume) {
                logger.debug("CWParse", "drop(itemId=${itemId}, name=${title}): progressPercent null and no resume (pos=${progress.positionSeconds}, dur=${progress.durationSeconds})")
                return null
            }
        } else if (progressPercent <= 0.0 || progressPercent >= CONTINUE_WATCHING_COMPLETION_PERCENT) {
            logger.debug("CWParse", "drop(itemId=${itemId}, name=${title}): percent=$progressPercent out of [0, $CONTINUE_WATCHING_COMPLETION_PERCENT]")
            return null
        }
        val parentData = parent
        val seasonNumber = parentData?.seasonNumber
        val episodeNumber = parentData?.episodeNumber
        val titleId = parentData?.seriesItemId?.trim()?.takeIf { it.isNotBlank() } ?: itemId.trim().takeIf { it.isNotBlank() } ?: return null
        val playbackId = itemId.trim().takeIf { it.isNotBlank() } ?: return null
        val type = mediaType.toMetadataLabMediaType()
        val updatedAt = parseIsoToEpochMs(progress.lastPlayedAt) ?: nowMs
        val seriesName = parentData?.seriesTitle?.trim()?.takeIf { it.isNotBlank() }
        return CanonicalContinueWatchingItem(
            id = playbackId,
            titleItemId = titleId,
            playbackItemId = playbackId,
            localKey = buildString {
                append(titleId)
                if (type != MetadataLabMediaType.MOVIE && seasonNumber != null && episodeNumber != null) {
                    append(':')
                    append(seasonNumber)
                    append(':')
                    append(episodeNumber)
                }
            },
            itemType = mediaType,
            title = seriesName ?: title,
            imdbId = providerIds?.imdb,
            episodeTitle = title.takeIf { type != MetadataLabMediaType.MOVIE },
            season = seasonNumber,
            episode = episodeNumber,
            progressPercent = progressPercent?.coerceIn(0.0, 100.0),
            lastUpdatedEpochMs = updatedAt,
            artworkUrl = images.artwork.medium,
            logoUrl = images.logo.high ?: images.logo.medium,
            stillUrl = images.still.high ?: images.still.medium,
            subtitle = buildContinueWatchingSubtitle(type, seasonNumber, episodeNumber),
            absoluteEpisodeNumber = null,
            genre = genres.firstOrNull(),
            artworkHighUrl = images.artwork.high,
            artworkLowUrl = images.artwork.low,
        )
    }

    private fun progressPercent(positionSeconds: Double?, durationSeconds: Double?): Double? {
        val duration = durationSeconds ?: return null
        if (duration <= 0.0) return null
        val position = positionSeconds ?: return null
        return ((position.coerceAtLeast(0.0) / duration) * 100.0).coerceIn(0.0, 100.0)
    }

    private fun buildContinueWatchingSubtitle(
        type: MetadataLabMediaType,
        season: Int?,
        episode: Int?,
    ): String? {
        if (type == MetadataLabMediaType.MOVIE) return null
        return when {
            season != null && episode != null -> "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"
            season != null -> "Season $season"
            else -> null
        }
    }

    private fun parseIsoToEpochMs(raw: String?): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isBlank()) return null
        return parseIso8601InstantToEpochMillis(value)
    }

    private fun String.toMetadataLabMediaType(): MetadataLabMediaType {
        return when (trim().lowercase()) {
            "show", "series", "tv", "episode" -> MetadataLabMediaType.SERIES
            "anime" -> MetadataLabMediaType.ANIME
            else -> MetadataLabMediaType.MOVIE
        }
    }

    private companion object {
        private const val CONTINUE_WATCHING_COMPLETION_PERCENT = 85.0
    }
}
