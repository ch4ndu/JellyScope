// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.detail

import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger

internal fun List<SeasonUi>.sortedForTabs(): List<SeasonUi> =
    sortedWith(
        compareBy<SeasonUi> { season -> season.indexNumber ?: Int.MAX_VALUE }
            .thenBy { season -> season.title },
    )

internal fun List<SeasonUi>.initialSeason(): SeasonUi? =
    firstOrNull { season -> (season.unplayedCount ?: 0) > 0 }
        ?: firstOrNull()

internal fun SeriesContentUi.seasonIndexFor(seasonId: String): Int? = seasons.firstOrNull { season -> season.id == seasonId }?.indexNumber

internal class EpisodeSources(
    val item: MediaItem,
    requestedSourceId: String?,
    strings: DetailFormatterStrings,
) {
    val versions = item.versions.toMediaVersionUis(strings)
    val selected = versions.selectedMediaVersion(requestedSourceId)
}

internal fun List<EpisodeSources>.sortedForStrip(): List<EpisodeSources> =
    sortedWith(
        compareBy<EpisodeSources> { it.item.parentIndexNumber ?: Int.MAX_VALUE }
            .thenBy { it.item.indexNumber ?: Int.MAX_VALUE }
            .thenBy { it.item.name },
    )

internal fun List<EpisodeUi>.toEpisodesState(): SeasonEpisodesUiState =
    if (isEmpty()) {
        SeasonEpisodesUiState.Empty
    } else {
        SeasonEpisodesUiState.Content(this)
    }

internal fun List<EpisodeUi>.nextPlayableEpisode(): EpisodeUi? =
    firstOrNull { episode -> !episode.isWatched && episode.playAction.startPositionTicks > 0L }
        ?: firstOrNull { episode -> !episode.isWatched }
        ?: firstOrNull()

internal data class EpisodeWatchedPresentation(
    val isWatched: Boolean,
    val timeLeftText: String?,
    val playLabel: DetailPlayLabel,
    val startPositionTicks: Long,
    val restartAction: DetailPlayAction?,
    val progressFraction: Float?,
) {
    constructor(episode: EpisodeUi) : this(
        isWatched = episode.isWatched,
        timeLeftText = episode.timeLeftText,
        playLabel = episode.playAction.label,
        startPositionTicks = episode.playAction.startPositionTicks,
        restartAction = episode.restartAction?.copy(mediaSourceId = null),
        progressFraction = episode.progressFraction,
    )

    fun toggled(): EpisodeWatchedPresentation {
        val played = !isWatched
        return copy(
            isWatched = played,
            timeLeftText = null,
            playLabel = if (played) DetailPlayLabel.StartOver else DetailPlayLabel.Start,
            startPositionTicks = 0L,
            restartAction = if (played) null else restartAction,
            progressFraction = if (played) null else progressFraction,
        )
    }
}

internal fun EpisodeUi.withWatchedPresentation(
    presentation: EpisodeWatchedPresentation,
    pending: Boolean,
): EpisodeUi =
    copy(
        timeLeftText = presentation.timeLeftText,
        playAction =
            playAction.copy(
                label = presentation.playLabel,
                startPositionTicks = presentation.startPositionTicks,
            ),
        restartAction = presentation.restartAction?.copy(mediaSourceId = selectedMediaSourceId),
        isWatched = presentation.isWatched,
        watchedToggleInFlight = pending,
        progressFraction = presentation.progressFraction,
    )

internal fun EpisodeUi.withFavoritePresentation(
    favorite: Boolean,
    pending: Boolean,
): EpisodeUi =
    copy(
        isFavorite = favorite,
        favoriteToggleInFlight = pending,
    )

internal fun EpisodeUi.withSelectedMediaVersion(version: MediaVersionUi): EpisodeUi =
    copy(
        selectedMediaSourceId = version.id,
        streamBadges = version.streamBadges,
        mediaInfo = version.mediaInfo,
        playAction = playAction.copy(mediaSourceId = version.id),
        restartAction = restartAction?.copy(mediaSourceId = version.id),
        trackSelection = version.trackSelection,
        versions = versions.map { candidate -> if (candidate.id == version.id) version else candidate },
    )

internal fun EpisodeUi.withSourceProjectionFrom(source: EpisodeUi): EpisodeUi =
    copy(
        selectedMediaSourceId = source.selectedMediaSourceId,
        streamBadges = source.streamBadges,
        mediaInfo = source.mediaInfo,
        playAction = playAction.copy(mediaSourceId = source.selectedMediaSourceId),
        restartAction = restartAction?.copy(mediaSourceId = source.selectedMediaSourceId),
        trackSelection = source.trackSelection,
        versions = source.versions,
    )

internal val seriesViewModelLogger = diagnosticLogger(DiagnosticTag.SeriesViewModel)
