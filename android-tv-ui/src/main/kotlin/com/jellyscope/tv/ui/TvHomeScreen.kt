// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import com.jellyscope.core.data.remote.ImageAuthHeaderProvider
import com.jellyscope.core.domain.model.Session
import com.jellyscope.tv.TvUiPreferencesStore
import com.jellyscope.tv.tvRouteViewModel
import com.jellyscope.ui.component.ImageDecode
import com.jellyscope.ui.component.LocalImageDecodeScale
import com.jellyscope.ui.component.MeasuredImageRequestKey
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.OnResumeEffect
import com.jellyscope.ui.component.buildAuthenticatedImageRequest
import com.jellyscope.ui.component.limitedTo
import com.jellyscope.ui.component.scaledImageSize
import com.jellyscope.ui.image.LocalDemoPresentation
import com.jellyscope.ui.screen.home.HomeIntent
import com.jellyscope.ui.screen.home.HomeRow
import com.jellyscope.ui.screen.home.HomeViewModel
import com.jellyscope.ui.screen.home.RowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

@Composable
internal fun TvHomeScreen(
    session: Session,
    restoredFocusItemId: String?,
    restoredFocusRow: String?,
    restoredFocusIndex: Int,
    restoredFocusViewAll: Boolean,
    onItemSelected: (MediaCardUi) -> Unit,
    onItemPlayDirect: (MediaCardUi) -> Unit,
    onViewAllSelected: (HomeRow) -> Unit,
    modifier: Modifier = Modifier,
    appsRow: (@Composable ((ImageBitmap?) -> Unit) -> Unit)? = null,
    refreshOnResume: (() -> Boolean)? = null,
    onAmbientPresentationChanged: (TvHeroAmbientPresentation) -> Unit = {},
    viewModel: HomeViewModel =
        tvRouteViewModel(
            parameters = { parametersOf(session) },
            demo = { HomeViewModel(it) },
        ),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val preferences = koinInject<TvUiPreferencesStore>()
    val heroEnabled by preferences.showLibraryGridHero.collectAsStateWithLifecycle()
    val showHero =
        heroEnabled &&
            listOf(state.continueWatching, state.favorites, state.nextUp, state.recentlyAdded)
                .any { it is RowState.Content && it.items.isNotEmpty() }
    var focusedCard by remember { mutableStateOf<Pair<MediaCardUi, Boolean>?>(null) }
    val focusedItem = focusedCard?.first
    var focusedRow by remember { mutableStateOf<HomeRow?>(null) }
    var heroCard by remember { mutableStateOf<Pair<MediaCardUi, Boolean>?>(null) }
    val heroItem = heroCard?.first
    val ambientState =
        rememberTvHeroAmbientState(
            item = heroItem.takeIf { showHero },
            surface = TvHeroAmbientSurface.Home,
            wide = heroCard?.second == true,
            accountKey = "${session.serverId}|${session.userId}",
        )
    DisposableEffect(Unit) {
        onDispose { onAmbientPresentationChanged(TvHeroAmbientPresentation.Empty) }
    }

    var heroSize by remember { mutableStateOf(IntSize.Zero) }
    val imageDecodeScale = LocalImageDecodeScale.current

    if (LocalDemoPresentation.current == null) {
        // Debounce backdrop prefetch so fast focus movement does no decode work.
        val platformContext = LocalPlatformContext.current
        val imageAuthHeaderProvider = koinInject<ImageAuthHeaderProvider>()
        val reducedHeroSize = if (imageDecodeScale < 1f) heroSize else null
        LaunchedEffect(focusedItem, reducedHeroSize, imageDecodeScale, showHero) {
            if (!showHero) return@LaunchedEffect
            if (reducedHeroSize == IntSize.Zero) return@LaunchedEffect
            val backdropUrl = focusedItem?.backdropUrl ?: return@LaunchedEffect
            delay(BACKDROP_PREFETCH_DEBOUNCE_MS)
            val highRequest =
                buildAuthenticatedImageRequest(
                    context = platformContext,
                    imageUrl = backdropUrl,
                    session = session,
                    imageAuthHeaderProvider = imageAuthHeaderProvider,
                    decode = ImageDecode.Backdrop,
                )
            val request =
                if (reducedHeroSize == null) {
                    highRequest
                } else {
                    val reducedSize = scaledImageSize(reducedHeroSize, imageDecodeScale).limitedTo(highRequest.sizeResolver.size())
                    highRequest
                        .newBuilder()
                        .size(reducedSize)
                        .apply { extras[MeasuredImageRequestKey] = true }
                        .build()
                }
            SingletonImageLoader.get(platformContext).enqueue(request)
        }
    }

    // Settle hero artwork after focus stops to avoid per-keypress decode work.
    LaunchedEffect(focusedCard) {
        val target = focusedCard ?: return@LaunchedEffect
        if (heroItem != null) {
            delay(HERO_SETTLE_MS)
        }
        heroCard = target
    }

    fun updateFocusedItem(
        item: MediaCardUi,
        row: HomeRow,
        wide: Boolean,
    ) {
        focusedCard = item to wide
        focusedRow = row
    }

    // Snapshot entry restore targets so browsing does not recompose the tree.
    val initialFocusItemId = remember { restoredFocusItemId }
    val initialFocusRow = remember { restoredFocusRow }
    val initialFocusIndex = remember { restoredFocusIndex }
    val initialFocusViewAll = remember { restoredFocusViewAll }

    // Show cached rows immediately, then refresh in the background.
    OnResumeEffect {
        if (refreshOnResume?.invoke() != false) viewModel.accept(HomeIntent.RefreshSilently)
    }

    // If refresh removes the focused card from its row, rescue within that row.
    var focusRescueTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        snapshotFlow {
            val currentId = focusedCard?.first?.id ?: return@snapshotFlow null to null
            val row = focusedRow ?: return@snapshotFlow currentId to null
            when (val rowState = state.rowState(row)) {
                // Loading may repopulate the row.
                is RowState.Loading -> currentId to null
                is RowState.Content -> currentId to rowState.items.any { item -> item.id == currentId }
                // Empty and error states remove the focused card.
                else -> currentId to false
            }
        }.distinctUntilChanged()
            .collect { (_, present) ->
                if (present == false) {
                    focusRescueTick++
                }
            }
    }

    TvHomeContent(
        appsRow = appsRow,
        session = session,
        state = state,
        focusedItem = heroItem,
        showHero = showHero,
        restoredFocusItemId = initialFocusItemId,
        restoredFocusRow = initialFocusRow,
        restoredFocusIndex = initialFocusIndex,
        restoredFocusViewAll = initialFocusViewAll,
        ambientPresentation = ambientState.presentation,
        onAmbientPresentationChanged = onAmbientPresentationChanged,
        onRetry = { value -> viewModel.accept(HomeIntent.Retry(value)) },
        onFocusedItem = ::updateFocusedItem,
        onPosterLoaded = if (showHero) ambientState.onPosterLoaded else null,
        onItemSelected = onItemSelected,
        onItemPlayDirect = onItemPlayDirect,
        onViewAllSelected = onViewAllSelected,
        focusRescueTick = focusRescueTick,
        onHeroSizeChanged = { heroSize = it },
        modifier = modifier,
    )
}
