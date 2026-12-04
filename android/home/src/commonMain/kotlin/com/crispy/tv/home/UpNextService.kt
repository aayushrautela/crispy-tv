package com.crispy.tv.home

import com.crispy.tv.backend.BackendApi
import com.crispy.tv.backend.BackendContextResolver
import com.crispy.tv.player.CanonicalContinueWatchingItem
import com.crispy.tv.domain.watch.parseIso8601InstantToEpochMillis
import com.crispy.tv.platform.AppLogger
import com.crispy.tv.platform.TimeSource
import com.crispy.tv.backend.UpNextItem

class UpNextService constructor(
    private val backendClient: BackendApi,
    private val backendContextResolver: BackendContextResolver,
    private val timeSource: TimeSource,
    private val logger: AppLogger,
) {
    suspend fun loadUpNext(nowMs: Long): HomeWideRailSectionUi? {
        val backendContext = backendContextResolver.resolve()
            ?: throw IllegalStateException("Sign in and select a profile to load Up Next.")

        val result = try {
            backendClient.getUpNext(
                accessToken = backendContext.accessToken,
                profileId = backendContext.profileId,
                limit = UP_NEXT_LIMIT,
            )
        } catch (error: Exception) {
            logger.warn(TAG, "Failed to load up next", error)
            throw IllegalStateException("Unable to load Up Next right now.", error)
        }

        val items = result.items.mapNotNull { view -> toCanonicalContinueWatchingItem(view) }
        if (items.isEmpty()) return null

        val railItems = items.map { item -> item.toWideRailItem(nowMs) }
        return defaultWideRailSection(
            key = UP_NEXT_SECTION_KEY,
            title = "Up Next",
            kind = HomeWideRailSectionKind.UP_NEXT,
            items = railItems,
        )
    }

    private fun toCanonicalContinueWatchingItem(view: UpNextItem): CanonicalContinueWatchingItem? {
        val episode = view.nextEpisode ?: return null
        val seriesId = view.show?.itemId ?: return null
        return CanonicalContinueWatchingItem(
            id = episode.itemId,
            titleItemId = seriesId,
            playbackItemId = episode.itemId,
            itemType = "episode",
            title = view.show?.title ?: "",
            episodeTitle = episode.title,
            season = episode.parent?.seasonNumber,
            episode = episode.parent?.episodeNumber,
            progressPercent = 0.0,
            lastUpdatedEpochMs = parseUpNextDate(view.lastInteractedAt),
            artworkUrl = view.show?.images?.artwork?.medium,
            artworkHighUrl = view.show?.images?.artwork?.high,
            artworkLowUrl = view.show?.images?.artwork?.low,
        )
    }

    /**
     * A missing or unparseable timestamp becomes "now".
     *
     * The clock is injected rather than read inline, so a caller that already has a
     * reading for this load passes the same instant to `loadUpNext` and gets the same
     * fallback here. Reading `System.currentTimeMillis()` twice meant a row with no
     * timestamp could be sorted as newer than one that genuinely was.
     */
    private fun parseUpNextDate(raw: String?): Long {
        val value = raw?.trim().orEmpty()
        if (value.isBlank()) return timeSource.nowMs()
        return parseIso8601InstantToEpochMillis(value) ?: timeSource.nowMs()
    }

    companion object {
        private const val TAG = "UpNextService"
        private const val UP_NEXT_LIMIT = 20
    }
}
