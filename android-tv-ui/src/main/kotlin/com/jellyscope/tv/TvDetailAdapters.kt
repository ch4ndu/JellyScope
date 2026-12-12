// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModelStoreOwner
import com.jellyscope.core.domain.model.DownloadRecord
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.playback.SubtitleSelectionIntent
import com.jellyscope.tv.ui.focus.TvRouteEntryId
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.screen.detail.AdaptiveDetailScreen
import com.jellyscope.ui.screen.detail.AdaptiveSeasonScreen
import com.jellyscope.ui.screen.detail.AdaptiveSeriesScreen
import com.jellyscope.ui.screen.detail.DetailViewModel
import com.jellyscope.ui.screen.detail.SeriesViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun TvDetailAdapter(
    session: Session,
    itemId: String,
    onBack: () -> Unit,
    onPlay: (String, Long, String?, Int?, SubtitleSelectionIntent) -> Unit,
    onPlayWithSubtitleIntent: (String, Long, String?, Int?, SubtitleSelectionIntent) -> Unit,
    onRelatedItemSelected: (MediaCardUi) -> Unit,
    onPlayRelatedDirect: (MediaCardUi) -> Unit,
    onPersonSelected: (String) -> Unit,
    onOpenDownloads: () -> Unit,
    onPlayOffline: (DownloadRecord) -> Unit,
    entryId: TvRouteEntryId,
    viewModelStoreOwner: ViewModelStoreOwner,
) {
    AdaptiveDetailScreen(
        session = session,
        itemId = itemId,
        onBack = onBack,
        onPlay = onPlay,
        onPlayWithSubtitleIntent = onPlayWithSubtitleIntent,
        onRelatedItemSelected = onRelatedItemSelected,
        onPlayRelatedDirect = onPlayRelatedDirect,
        onPersonSelected = onPersonSelected,
        onOpenDownloads = onOpenDownloads,
        onPlayOffline = onPlayOffline,
        viewModel =
            tvRouteViewModel(
                viewModelStoreOwner = viewModelStoreOwner,
                key = tvDetailViewModelKey(session, entryId, itemId),
                parameters = { parametersOf(session, itemId) },
                demo = { DetailViewModel(it, itemId) },
            ),
    )
}

@Composable
internal fun TvSeriesSeasonAdapter(
    showingSeason: Boolean,
    session: Session,
    seriesId: String,
    initialSeasonId: String,
    onBackFromSeries: () -> Unit,
    onBackFromSeason: () -> Unit,
    onPlayFromSeries: (String, Long, String?, Int?, SubtitleSelectionIntent, List<String>) -> Unit,
    onPlayFromSeason: (String, Long, String?, Int?, SubtitleSelectionIntent, List<String>) -> Unit,
    onSeasonSelected: (String) -> Unit,
    onSeasonTabSelected: (String) -> Unit,
    onRelatedItemSelected: (MediaCardUi) -> Unit,
    onPlayRelatedDirect: (MediaCardUi) -> Unit,
    onPersonSelected: (String) -> Unit,
    viewModelStoreOwner: ViewModelStoreOwner,
) {
    val viewModel =
        tvRouteViewModel(
            viewModelStoreOwner = viewModelStoreOwner,
            key = tvSeriesSeasonViewModelKey(session, seriesId),
            parameters = { parametersOf(session, seriesId) },
            demo = { SeriesViewModel(it, seriesId) },
        )
    if (showingSeason) {
        AdaptiveSeasonScreen(
            session = session,
            seriesId = seriesId,
            initialSeasonId = initialSeasonId,
            onBack = onBackFromSeason,
            onPlay = onPlayFromSeason,
            onSeasonSelected = onSeasonTabSelected,
            onPersonSelected = onPersonSelected,
            viewModel = viewModel,
        )
    } else {
        AdaptiveSeriesScreen(
            session = session,
            seriesId = seriesId,
            onBack = onBackFromSeries,
            onPlay = onPlayFromSeries,
            onSeasonSelected = onSeasonSelected,
            onRelatedItemSelected = onRelatedItemSelected,
            onPlayRelatedDirect = onPlayRelatedDirect,
            onPersonSelected = onPersonSelected,
            viewModel = viewModel,
        )
    }
}
