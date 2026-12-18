// SPDX-License-Identifier: MPL-2.0
@file:OptIn(ExperimentalFoundationApi::class)

package com.jellyscope.ui.screen.detail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.playback.SubtitleSelectionIntent
import com.jellyscope.ui.component.AdaptiveCenteredSpinner
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.image.LocalDemoPresentation
import com.jellyscope.ui.image.demoViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun AdaptiveSeriesScreen(
    session: Session,
    seriesId: String,
    onBack: () -> Unit,
    onPlay: (String, Long, String?, Int?, SubtitleSelectionIntent, List<String>) -> Unit,
    onSeasonSelected: (String) -> Unit,
    onRelatedItemSelected: (MediaCardUi) -> Unit,
    onPersonSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    onPlayRelatedDirect: ((MediaCardUi) -> Unit)? = null,
    viewModel: SeriesViewModel =
        demoViewModel(seriesId) { SeriesViewModel(it, seriesId) } ?: koinViewModel(
            parameters = { parametersOf(session, seriesId) },
        ),
    ambientColorExtractor: AmbientColorExtractor = koinInject(),
) {
    val guest = LocalDemoPresentation.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    DetailRefreshEffect(viewModel, refreshOnEntry = viewModel.canRefreshEpisodesOnEntry) {
        viewModel.accept(SeriesIntent.Refresh)
    }

    when (val seriesState = state) {
        SeriesUiState.Loading -> AdaptiveCenteredSpinner(modifier = modifier)
        is SeriesUiState.Error ->
            AdaptiveSeriesError(
                retryable = seriesState.retryable,
                onRetry = { viewModel.accept(SeriesIntent.Retry) },
                modifier = modifier,
            )
        is SeriesUiState.Content ->
            AdaptiveSeriesContent(
                session = session,
                content = seriesState.content,
                onBack = onBack,
                onPlay = if (guest == null) onPlay else { _, _, _, _, _, _ -> guest.unavailable() },
                onSeasonSelected = { seasonId ->
                    viewModel.accept(SeriesIntent.SelectSeason(seasonId))
                    onSeasonSelected(seasonId)
                },
                onToggleFavorite = { viewModel.accept(SeriesIntent.ToggleSeriesFavorite) },
                onSelectEpisodeMediaVersion = {
                    itemId,
                    mediaSourceId,
                    ->
                    viewModel.accept(SeriesIntent.SelectEpisodeMediaVersion(itemId, mediaSourceId))
                },
                onRelatedItemSelected = onRelatedItemSelected,
                onPersonSelected = onPersonSelected,
                modifier = modifier,
                onPlayRelatedDirect = if (guest == null) onPlayRelatedDirect else { _ -> guest.unavailable() },
                ambientColorExtractor = ambientColorExtractor,
            )
    }
}

@Composable
fun AdaptiveSeasonScreen(
    session: Session,
    seriesId: String,
    initialSeasonId: String,
    onBack: () -> Unit,
    onPlay: (String, Long, String?, Int?, SubtitleSelectionIntent, List<String>) -> Unit,
    onSeasonSelected: (String) -> Unit,
    onPersonSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SeriesViewModel =
        demoViewModel(seriesId) { SeriesViewModel(it, seriesId) } ?: koinViewModel(
            parameters = { parametersOf(session, seriesId) },
        ),
    ambientColorExtractor: AmbientColorExtractor = koinInject(),
) {
    val guest = LocalDemoPresentation.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selectedSeasonId = (state as? SeriesUiState.Content)?.content?.selectedSeasonId
    var desiredSeasonId by rememberSaveable(seriesId, initialSeasonId) { mutableStateOf(initialSeasonId) }
    val needsSelection = desiredSeasonId.isNotBlank() && selectedSeasonId != null && selectedSeasonId != desiredSeasonId

    LaunchedEffect(viewModel, desiredSeasonId, selectedSeasonId) {
        if (needsSelection) {
            viewModel.accept(SeriesIntent.SelectSeason(desiredSeasonId))
        }
    }

    DetailRefreshEffect(viewModel, refreshOnEntry = needsSelection || viewModel.canRefreshEpisodesOnEntry) {
        // A restored TV entry can resume before the season selection effect runs.
        if (needsSelection) viewModel.accept(SeriesIntent.SelectSeason(desiredSeasonId))
        viewModel.accept(SeriesIntent.Refresh)
    }

    when (val seriesState = state) {
        SeriesUiState.Loading -> AdaptiveCenteredSpinner(modifier = modifier)
        is SeriesUiState.Error ->
            AdaptiveSeriesError(
                retryable = seriesState.retryable,
                onRetry = { viewModel.accept(SeriesIntent.Retry) },
                modifier = modifier,
            )
        is SeriesUiState.Content ->
            AdaptiveSeasonContent(
                session = session,
                content = seriesState.content,
                focusedEpisodeId = viewModel.focusedEpisodeId,
                onBack = onBack,
                onPlayEpisode =
                    if (guest != null) {
                        { _, _, _ -> guest.unavailable() }
                    } else {
                        { episode, audioStreamIndex, subtitleSelection ->
                            onPlay(
                                episode.itemId,
                                episode.playAction.startPositionTicks,
                                episode.playAction.mediaSourceId,
                                audioStreamIndex,
                                subtitleSelection,
                                seriesState.content.episodeQueueFrom(episode.itemId),
                            )
                        }
                    },
                onRestartEpisode =
                    if (guest !=
                        null
                    ) {
                        { _, _, _ -> guest.unavailable() }
                    } else {
                        { episode, audioStreamIndex, subtitleSelection ->
                            episode.restartAction?.let { restart ->
                                onPlay(
                                    episode.itemId,
                                    restart.startPositionTicks,
                                    restart.mediaSourceId,
                                    audioStreamIndex,
                                    subtitleSelection,
                                    seriesState.content.episodeQueueFrom(episode.itemId),
                                )
                            }
                        }
                    },
                onToggleWatched = guest?.unavailable ?: { viewModel.accept(SeriesIntent.ToggleFocusedEpisodeWatched) },
                onToggleFavorite = { viewModel.accept(SeriesIntent.ToggleFocusedEpisodeFavorite) },
                onSeasonSelected = { seasonId ->
                    desiredSeasonId = seasonId
                    viewModel.accept(SeriesIntent.SelectSeason(seasonId))
                    onSeasonSelected(seasonId)
                },
                onFocusedEpisode = { itemId -> viewModel.accept(SeriesIntent.FocusEpisode(itemId)) },
                onSelectEpisodeMediaVersion = {
                    itemId,
                    mediaSourceId,
                    ->
                    viewModel.accept(SeriesIntent.SelectEpisodeMediaVersion(itemId, mediaSourceId))
                },
                onRetryEpisodes = { viewModel.accept(SeriesIntent.RetryEpisodes) },
                onPersonSelected = onPersonSelected,
                modifier = modifier,
                ambientColorExtractor = ambientColorExtractor,
            )
    }
}
