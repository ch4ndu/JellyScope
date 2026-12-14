// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.jellyscope.tv.ui.focus.LocalTvFocusCoordinator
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
import kotlinx.coroutines.flow.collectLatest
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
            HomeRow.entries.any { row ->
                val rowState = state.rowState(row)
                rowState is RowState.Content && rowState.items.isNotEmpty()
            }
    val waitingForHero = appsRow != null && heroEnabled && !showHero && HomeRow.entries.any { state.rowState(it) == RowState.Loading }
    val accountKey = "${session.serverId}|${session.userId}"
    var lastFocus by remember(accountKey, viewModel) { mutableStateOf<HomeCardFocus?>(null) }
    var cardHasFocus by remember(accountKey, viewModel) { mutableStateOf(false) }
    // Snapshot entry restore targets so browsing does not recompose the tree.
    val initialFocusItemId = remember { restoredFocusItemId }
    val initialFocusRow = remember { restoredFocusRow }
    val initialFocusIndex = remember { restoredFocusIndex }
    val initialFocusViewAll = remember { restoredFocusViewAll }

    // View All has no card of its own. Resolve the last settled identity in the current catalog.
    var settledRow by rememberSaveable(accountKey) { mutableStateOf<HomeRow?>(null) }
    var settledId by rememberSaveable(accountKey) { mutableStateOf<String?>(null) }
    var liveHero by remember(accountKey, viewModel) { mutableStateOf<Pair<MediaCardUi, Boolean>?>(null) }
    val heroCard by remember(accountKey, viewModel) {
        derivedStateOf {
            if (!initialFocusViewAll || liveHero != null) return@derivedStateOf liveHero
            val row = settledRow ?: return@derivedStateOf null
            val content = state.rowState(row) as? RowState.Content
            content?.items?.firstOrNull { it.id == settledId }?.let { it to (row == HomeRow.NextUp) }
        }
    }
    val heroItem = heroCard?.first
    val ambientState =
        rememberTvHeroAmbientState(
            item = heroItem.takeIf { showHero },
            surface = TvHeroAmbientSurface.Home,
            wide = heroCard?.second == true,
            accountKey = accountKey,
        )
    DisposableEffect(Unit) {
        onDispose { onAmbientPresentationChanged(TvHeroAmbientPresentation.Empty) }
    }

    var heroSize by remember { mutableStateOf(IntSize.Zero) }
    val imageDecodeScale = LocalImageDecodeScale.current

    val coordinator = requireNotNull(LocalTvFocusCoordinator.current)
    val entry = remember(coordinator) { coordinator.activeRouteEntryId }
    val rail = LocalTvHostedRailController.current
    var rescue by remember(accountKey, viewModel) { mutableStateOf<HomeFocusRescue?>(null) }
    val currentCard by remember(accountKey, viewModel) {
        derivedStateOf {
            val focus = lastFocus ?: return@derivedStateOf null
            val row = state.rowState(focus.row) as? RowState.Content
            row?.items?.firstOrNull { it.id == focus.itemId }?.let { it to focus.wide }
        }
    }

    fun removedCard(): HomeCardFocus? = lastFocus?.takeIf { currentCard == null && state.rowState(it.row) != RowState.Loading }

    LaunchedEffect(accountKey, viewModel, coordinator, rail) {
        snapshotFlow { removedCard() }.collect { missing ->
            rescue =
                missing?.let { owner ->
                    val generation = rail.inputGeneration
                    HomeFocusRescue(
                        row = owner.row,
                        isCurrent = {
                            removedCard() === owner &&
                                coordinator.activeRouteEntryId == entry &&
                                !coordinator.focusTrapActive &&
                                generation == rail.inputGeneration &&
                                !rail.railHasFocus &&
                                !rail.contentAutofocusSuppressed
                        },
                        consume = {
                            if (lastFocus === owner && (!cardHasFocus || currentCard == null)) lastFocus = null
                        },
                    )
                }
        }
    }

    LaunchedEffect(accountKey, viewModel, showHero) {
        if (!showHero) return@LaunchedEffect
        snapshotFlow { if (cardHasFocus) currentCard else null }.collectLatest { target ->
            if (target == null) return@collectLatest
            if (heroCard != null) delay(HERO_SETTLE_MS)
            if (cardHasFocus && currentCard == target) {
                settledRow = lastFocus?.row
                settledId = target.first.id
                liveHero = target
            }
        }
    }

    if (showHero && LocalDemoPresentation.current == null) {
        val platformContext = LocalPlatformContext.current
        val imageAuthHeaderProvider = koinInject<ImageAuthHeaderProvider>()
        val reducedHeroSize = if (imageDecodeScale < 1f) heroSize else null
        LaunchedEffect(session, viewModel, platformContext, imageAuthHeaderProvider, reducedHeroSize, imageDecodeScale) {
            if (reducedHeroSize == IntSize.Zero) return@LaunchedEffect
            snapshotFlow { if (cardHasFocus) currentCard?.first?.backdropUrl else null }.collectLatest { backdropUrl ->
                if (backdropUrl == null) return@collectLatest
                delay(BACKDROP_PREFETCH_DEBOUNCE_MS)
                if (!cardHasFocus || currentCard?.first?.backdropUrl != backdropUrl) return@collectLatest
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
                SingletonImageLoader.get(platformContext).execute(request)
            }
        }
    }

    // Show cached rows immediately, then refresh in the background.
    OnResumeEffect {
        if (refreshOnResume?.invoke() != false) viewModel.accept(HomeIntent.RefreshSilently)
    }

    TvHomeContent(
        appsRow = appsRow,
        session = session,
        state = state,
        focusedItem = heroItem,
        showHero = showHero,
        waitingForHero = waitingForHero,
        restoredFocusItemId = initialFocusItemId,
        restoredFocusRow = initialFocusRow,
        restoredFocusIndex = initialFocusIndex,
        restoredFocusViewAll = initialFocusViewAll,
        ambientPresentation = ambientState.presentation,
        onAmbientPresentationChanged = onAmbientPresentationChanged,
        onRetry = { value -> viewModel.accept(HomeIntent.Retry(value)) },
        onFocusedItem = { item, row, wide ->
            lastFocus = HomeCardFocus(row, item.id, wide)
            cardHasFocus = true
        },
        onItemFocusLost = { row, id ->
            if (lastFocus?.row == row && lastFocus?.itemId == id) {
                cardHasFocus = false
                // Detaching a removed card can report focus loss before the removal observer runs.
                if (removedCard() == null) lastFocus = null
            }
        },
        onNonCardFocused = {
            cardHasFocus = false
            lastFocus = null
        },
        onPosterLoaded = if (showHero) ambientState.onPosterLoaded else null,
        onItemSelected = onItemSelected,
        onItemPlayDirect = onItemPlayDirect,
        onViewAllSelected = onViewAllSelected,
        rescue = rescue,
        onHeroSizeChanged = { heroSize = it },
        modifier = modifier,
    )
}

internal class HomeFocusRescue(
    val row: HomeRow,
    val isCurrent: () -> Boolean,
    val consume: () -> Unit,
)

private class HomeCardFocus(
    val row: HomeRow,
    val itemId: String,
    val wide: Boolean,
)
