// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import com.jellyscope.core.domain.model.Session
import com.jellyscope.hero.HeroAmbientBackground
import com.jellyscope.hero.HeroAmbientPresentation
import com.jellyscope.tv.rememberLauncherAmbient
import com.jellyscope.tv.ui.focus.LocalTvFocusCoordinator
import com.jellyscope.tv.ui.focus.rememberChildRequester
import com.jellyscope.tv.ui.focus.rememberTvFocusScopeNode
import com.jellyscope.tv.ui.focus.tvFocusScope
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.focus.rememberCenterPivotBringIntoViewSpec
import com.jellyscope.ui.focus.rememberNoAutoScrollSpec
import com.jellyscope.ui.focus.verticalScrollDurationMs
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.home.HomeRow
import com.jellyscope.ui.screen.home.HomeUiState
import com.jellyscope.ui.screen.home.RowState
import com.jellyscope.ui.theme.LocalAppBackgroundBrush
import com.jellyscope.ui.theme.LocalJellyfinPalette
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun Modifier.tvHomeAmbientBackground(
    presentation: TvHeroAmbientPresentation,
    overlay: Boolean = false,
    enabled: Boolean = true,
): Modifier =
    if (enabled) {
        HeroAmbientBackground(
            HeroAmbientPresentation(presentation.animationOwnerKey, presentation.color, presentation.clearWhenColorMissing),
            navy = LocalJellyfinPalette.current.navy,
            gradientBottom = LocalJellyfinPalette.current.gradientBottom,
            fallbackBrush = LocalAppBackgroundBrush.current,
            overlay = overlay,
        )
    } else {
        background(LocalAppBackgroundBrush.current)
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvHomeContent(
    session: Session,
    state: HomeUiState,
    focusedItem: MediaCardUi?,
    restoredFocusItemId: String?,
    restoredFocusRow: String?,
    restoredFocusIndex: Int,
    restoredFocusViewAll: Boolean,
    ambientPresentation: TvHeroAmbientPresentation,
    onRetry: (HomeRow) -> Unit,
    onFocusedItem: (MediaCardUi, HomeRow, Boolean) -> Unit,
    onItemFocusLost: (HomeRow, String) -> Unit,
    onNonCardFocused: () -> Unit,
    rescue: HomeFocusRescue?,
    onPosterLoaded: ((String, TvAmbientArtworkSample) -> Unit)?,
    onItemSelected: (MediaCardUi) -> Unit,
    onItemPlayDirect: (MediaCardUi) -> Unit,
    onViewAllSelected: (HomeRow) -> Unit,
    modifier: Modifier = Modifier,
    appsRow: (@Composable ((ImageBitmap?) -> Unit) -> Unit)? = null,
    onAmbientPresentationChanged: (TvHeroAmbientPresentation) -> Unit = {},
    onHeroSizeChanged: (IntSize) -> Unit = {},
    showHero: Boolean = true,
) {
    val continueWatchingTitle = stringResource(R.string.tv_continue_watching)
    val favoritesTitle = stringResource(R.string.tv_favorites)
    val nextUpTitle = stringResource(R.string.tv_next_up)
    val recentlyAddedTitle = stringResource(R.string.tv_recently_added)
    val rows =
        remember(
            state.continueWatching,
            state.favorites,
            state.nextUp,
            state.recentlyAdded,
            continueWatchingTitle,
            favoritesTitle,
            nextUpTitle,
            recentlyAddedTitle,
        ) {
            listOf(
                TvHomeRowSpec(
                    HomeRow.ContinueWatching,
                    continueWatchingTitle,
                    state.continueWatching,
                ),
                TvHomeRowSpec(HomeRow.Favorites, favoritesTitle, state.favorites),
                TvHomeRowSpec(
                    row = HomeRow.NextUp,
                    title = nextUpTitle,
                    rowState = state.nextUp,
                    wide = true,
                ),
                TvHomeRowSpec(
                    HomeRow.RecentlyAdded,
                    recentlyAddedTitle,
                    state.recentlyAdded,
                ),
            )
        }

    val visibleRows = remember(rows) { rows.filter { spec -> spec.rowState != RowState.Empty } }
    val restoreConsumed = remember { mutableStateOf(false) }

    // Expire restore when another card gains focus.
    val restoreExpired = remember { mutableStateOf(false) }

    fun TvHomeRowSpec.containsItem(itemId: String): Boolean =
        (rowState as? RowState.Content)?.items?.any { item -> item.id == itemId } == true

    fun TvHomeRowSpec.defaultFocusTarget(): TvHomeFocusTarget? =
        when (val state = rowState) {
            is RowState.Content ->
                state.items.firstOrNull()?.let { item -> TvHomeFocusTarget.Item(row, item.id) }
            RowState.Loading,
            RowState.Error,
            -> TvHomeFocusTarget.RowSlot(row)
            RowState.Empty -> null
        }

    fun focusableRowAfter(row: HomeRow): HomeRow? {
        val currentIndex = rows.indexOfFirst { spec -> spec.row == row }
        val candidates =
            if (currentIndex >= 0) {
                rows.drop(currentIndex + 1) + rows.take(currentIndex)
            } else {
                rows
            }
        return candidates.firstOrNull { spec -> spec.rowState != RowState.Empty }?.row
    }

    // Scope restore by row because an item can appear in multiple ribbons.
    val hostedRailController = LocalTvHostedRailController.current
    val hostedRail = hostedRailController.enabled
    val navigationVisible = hostedRailController.visible
    val contentAutofocusSuppressed = hostedRail && hostedRailController.contentAutofocusSuppressed
    val hostedRailContentRegistrationKey = remember { hostedRailController.contentRegistrationKey }
    val restoreExpiredValue = restoreExpired.value
    val focusTarget: TvHomeFocusTarget? =
        remember(
            rows,
            visibleRows,
            restoredFocusItemId,
            restoredFocusRow,
            restoredFocusIndex,
            restoredFocusViewAll,
            restoreExpiredValue,
            contentAutofocusSuppressed,
        ) {
            if (restoreConsumed.value || restoreExpiredValue || contentAutofocusSuppressed) {
                null
            } else {
                val restoredRow = HomeRow.entries.firstOrNull { row -> row.name == restoredFocusRow }
                val restoredViewAll =
                    restoredRow
                        ?.takeIf { restoredFocusViewAll }
                        ?.let { row ->
                            rows
                                .firstOrNull { spec -> spec.row == row && spec.rowState != RowState.Empty }
                                ?.let { TvHomeFocusTarget.ViewAll(row) }
                        }
                val restoredItem =
                    restoredFocusItemId
                        ?.takeUnless { restoredFocusViewAll }
                        ?.let { itemId ->
                            if (restoredRow != null) {
                                rows
                                    .firstOrNull { spec ->
                                        spec.row == restoredRow &&
                                            spec.rowState != RowState.Empty
                                    }?.let { spec ->
                                        when (val rowState = spec.rowState) {
                                            is RowState.Content ->
                                                homeRestoreItemIndex(
                                                    itemIds = rowState.items.map { item -> item.id },
                                                    targetItemId = itemId,
                                                    preferredIndex = restoredFocusIndex,
                                                )?.let { index ->
                                                    TvHomeFocusTarget.Item(spec.row, rowState.items[index].id)
                                                }
                                            RowState.Loading -> TvHomeFocusTarget.Item(spec.row, itemId)
                                            else -> null
                                        }
                                    }
                            } else {
                                rows
                                    .firstOrNull { spec -> spec.containsItem(itemId) }
                                    ?.let { spec -> TvHomeFocusTarget.Item(spec.row, itemId) }
                            }
                        }
                // If the item is gone, stay in its row before trying another row.
                val restoredRowFallback: TvHomeFocusTarget? =
                    restoredRow
                        ?.takeIf { restoredFocusItemId != null && !restoredFocusViewAll }
                        ?.let { row ->
                            rows.firstOrNull { spec -> spec.row == row }?.let { spec ->
                                val content = spec.rowState as? RowState.Content
                                content
                                    ?.items
                                    ?.getOrNull(restoredFocusIndex.coerceIn(0, content.items.lastIndex.coerceAtLeast(0)))
                                    ?.let { item -> TvHomeFocusTarget.Item(row, item.id) }
                                    ?: spec.defaultFocusTarget()
                            }
                                ?: focusableRowAfter(row)?.let { nextRow ->
                                    rows.firstOrNull { spec -> spec.row == nextRow }?.defaultFocusTarget()
                                }
                        }
                restoredViewAll
                    ?: restoredItem
                    ?: restoredRowFallback
                    ?: visibleRows.firstNotNullOfOrNull { spec -> spec.defaultFocusTarget() }.takeIf { appsRow == null }
            }
        }
    var focusedLoadingRow by remember { mutableStateOf<HomeRow?>(null) }
    var firstSlotTarget by remember { mutableStateOf<HomeRow?>(null) }
    var firstSlotTick by remember { mutableIntStateOf(0) }

    fun requestFirstSlot(row: HomeRow) {
        firstSlotTarget = row
        firstSlotTick++
    }

    LaunchedEffect(rows, focusedLoadingRow) {
        val row = focusedLoadingRow ?: return@LaunchedEffect
        if (rows.firstOrNull { spec -> spec.row == row }?.rowState == RowState.Empty) {
            focusedLoadingRow = null
            focusableRowAfter(row)?.let(::requestFirstSlot)
        }
    }
    val focusCoordinator = requireNotNull(LocalTvFocusCoordinator.current)
    val homeFocusScope = rememberTvFocusScopeNode(listOf("home"))
    val appsRequester = if (appsRow != null) homeFocusScope.rememberChildRequester("apps") else null
    var appsFocused by remember { mutableStateOf(false) }
    val shelfFocusRequester = homeFocusScope.entryRequester
    val railHasFocus = hostedRailController.railHasFocus
    var lastFocusedRow by remember { mutableStateOf<HomeRow?>(null) }
    var contentFocusEstablished by remember { mutableStateOf(false) }
    var focusFirstRibbonTick by remember { mutableIntStateOf(0) }
    var receivedInitialAppsFocus by remember { mutableStateOf(false) }
    LaunchedEffect(appsRequester, restoredFocusRow, railHasFocus, contentAutofocusSuppressed) {
        if (appsRequester != null &&
            restoredFocusRow == null &&
            !receivedInitialAppsFocus &&
            !railHasFocus &&
            !contentAutofocusSuppressed
        ) {
            requestTvFocusWithRetry {
                receivedInitialAppsFocus || appsFocused || lastFocusedRow != null || appsRequester.requestFocusSafely()
            }
        }
    }
    val firstVisibleRow =
        remember(visibleRows) {
            visibleRows.firstOrNull()?.row
        }
    val rescueRow =
        remember(rescue) {
            rescue?.let { request ->
                request.row.takeIf { state.rowState(it) != RowState.Empty } ?: firstVisibleRow
            }
        }
    if (rescue != null && (rescueRow == null || state.rowState(rescueRow) == RowState.Empty)) {
        SideEffect { rescue.consume() }
    }

    fun recordRowFocus(
        row: HomeRow,
        loading: Boolean = false,
    ) {
        if (appsRequester != null) {
            receivedInitialAppsFocus = true
            firstSlotTarget = null
        }
        focusedLoadingRow = if (loading) row else null
        lastFocusedRow = row
        contentFocusEstablished = true
    }

    LaunchedEffect(focusedItem) {
        if (focusedItem != null) {
            contentFocusEstablished = true
        }
    }

    val currentContentAutofocusSuppressed = rememberUpdatedState(contentAutofocusSuppressed)
    val currentContentFocusEstablished = rememberUpdatedState(contentFocusEstablished)
    val focusContent =
        remember(shelfFocusRequester) {
            {
                if (appsRequester != null) {
                    // Enter the remembered ribbon directly. Spatial entry into the whole
                    // column can select Apps even when a different row still owns focus.
                    val row = lastFocusedRow
                    if (row == null) {
                        appsRequester.requestFocusSafely()
                    } else {
                        homeFocusScope.requestChild("row:${row.name}") ?: appsRequester.requestFocusSafely()
                    }
                } else if (currentContentAutofocusSuppressed.value && !currentContentFocusEstablished.value) {
                    focusFirstRibbonTick++
                    true
                } else {
                    if (shelfFocusRequester.requestFocusSafely()) {
                        true
                    } else {
                        focusFirstRibbonTick++
                        true
                    }
                }
            }
        }

    LaunchedEffect(navigationVisible, hostedRailContentRegistrationKey, shelfFocusRequester, focusContent) {
        if (navigationVisible) {
            hostedRailController.setContentRightFocusRequester(
                hostedRailContentRegistrationKey,
                shelfFocusRequester,
            )
            hostedRailController.setContentRightFocusAction(
                hostedRailContentRegistrationKey,
                focusContent,
            )
        }
    }

    fun clearLoadingRowFocus() {
        if (focusedLoadingRow != null) {
            restoreExpired.value = true
        }
        focusedLoadingRow = null
    }

    LaunchedEffect(navigationVisible, railHasFocus) {
        if (navigationVisible && railHasFocus) {
            clearLoadingRowFocus()
            onNonCardFocused()
        }
    }

    fun requestRailFocus(): Boolean =
        if (hostedRail) {
            hostedRailController.requestRailFocus()
        } else {
            false
        }

    BackHandler(enabled = !railHasFocus) {
        if (appsRequester != null) {
            if (appsFocused) {
                requestRailFocus()
            } else {
                appsRequester.requestFocusSafely()
            }
        } else if (firstVisibleRow != null && lastFocusedRow != firstVisibleRow) {
            focusFirstRibbonTick++
        } else {
            requestRailFocus()
        }
    }

    var appArtwork by remember { mutableStateOf<ImageBitmap?>(null) }
    val launcher = appsRow != null
    val inApps = launcher && lastFocusedRow == null
    // A missing poster may keep the last media color, but never an app tile's tint.
    var hasMediaTint by remember(inApps) { mutableStateOf(false) }
    val ambient =
        when {
            inApps -> rememberLauncherAmbient(appArtwork)
            launcher && !hasMediaTint && ambientPresentation.color == null -> TvHeroAmbientPresentation.Empty
            else -> ambientPresentation
        }
    SideEffect {
        if (launcher && !inApps && ambient.color != null) hasMediaTint = true
        onAmbientPresentationChanged(ambient)
    }

    val scrollState = rememberScrollState()
    val scrollScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val rowPositions = remember { mutableStateMapOf<HomeRow, Int>() }
    val heroFraction = remember { Animatable(if (inApps) 0f else 1f) }
    if (launcher) {
        val target = lastFocusedRow?.let { rowPositions[it] } ?: 0
        // One cancellable transition moves the Apps ribbon and reveals the fixed-size
        // hero at the same rate. The first media row barely moves during the exchange.
        LaunchedEffect(target, inApps, showHero, density) {
            val duration = verticalScrollDurationMs((target - scrollState.value).toFloat(), density.density)
            launch {
                heroFraction.animateTo(if (inApps || !showHero) 0f else 1f, tween(duration, easing = FastOutSlowInEasing))
            }
            scrollState.animateScrollTo(target, tween(duration, easing = FastOutSlowInEasing))
        }
    }

    // Inset interactive content, not the full-bleed backdrop.
    val contentStartPadding =
        if (hostedRailController.visible) {
            TvDimens.drawerContentStartPadding
        } else {
            TvDimens.overscanHorizontal
        }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .tvHomeAmbientBackground(ambient, overlay = true, enabled = inApps || showHero),
    ) {
        if (showHero) {
            key(session.serverId, session.userId) {
                TvHeroBackdrop(
                    session = session,
                    item = focusedItem,
                    modifier =
                        Modifier.align(Alignment.TopEnd).then(
                            if (launcher) Modifier.graphicsLayer { alpha = heroFraction.value } else Modifier,
                        ),
                    onSizeChanged = onHeroSizeChanged,
                )
            }
        }
        TvClock(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = TvDimens.overscanVertical,
                        end = TvDimens.overscanHorizontal,
                    ),
        )
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(
                        top = TvDimens.overscanVertical,
                    ),
        ) {
            if (showHero) {
                TvHeroZone(
                    item = focusedItem,
                    modifier =
                        Modifier
                            .then(
                                if (launcher) {
                                    Modifier
                                        .graphicsLayer {
                                            alpha = heroFraction.value
                                            clip = true
                                        }.layout { measurable, constraints ->
                                            val hero = measurable.measure(constraints)
                                            val height = (hero.height * heroFraction.value).roundToInt()
                                            layout(hero.width, height) { hero.placeRelative(0, height - hero.height) }
                                        }
                                } else {
                                    Modifier
                                },
                            ).padding(
                                start = contentStartPadding,
                                end = TvDimens.overscanHorizontal,
                            ).fillMaxWidth()
                            .height(TvDimens.heroHeight),
                )
            }

            // Explicit vertical pinning coexists with each ribbon's horizontal scroll.
            val horizontalBringIntoViewSpec = rememberCenterPivotBringIntoViewSpec()
            val noAutoScrollSpec = rememberNoAutoScrollSpec()

            CompositionLocalProvider(LocalBringIntoViewSpec provides noAutoScrollSpec) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .tvFocusScope(homeFocusScope) {
                                if (launcher) {
                                    // A redirected child request can report false. Do not then try Apps
                                    // as a second destination while the remembered ribbon is attached.
                                    val row = lastFocusedRow
                                    listOf(if (row == null) "apps" else "row:${row.name}")
                                } else {
                                    visibleRows.map { row -> "row:${row.row.name}" }
                                }
                            }.verticalScroll(scrollState)
                            .then(
                                if (launcher) {
                                    // Even a single short shelf must leave room to scroll Apps offscreen.
                                    Modifier.layout { measurable, constraints ->
                                        val firstOffset = firstVisibleRow?.let { rowPositions[it] } ?: 0
                                        val content = measurable.measure(constraints.copy(minHeight = constraints.minHeight + firstOffset))
                                        layout(content.width, content.height) { content.placeRelative(0, 0) }
                                    }
                                } else {
                                    Modifier
                                },
                            ).padding(bottom = TvDimens.rowGap + TvDimens.overscanVertical),
                    verticalArrangement = Arrangement.spacedBy(TvDimens.rowGap),
                ) {
                    if (appsRow != null && appsRequester != null) {
                        Box(
                            Modifier
                                .focusRequester(appsRequester)
                                .onFocusChanged {
                                    appsFocused = it.hasFocus
                                    if (it.hasFocus) {
                                        onNonCardFocused()
                                        clearLoadingRowFocus()
                                        firstSlotTarget = null
                                        focusFirstRibbonTick = 0
                                        homeFocusScope.onChildFocused("apps", com.jellyscope.tv.ui.focus.TvFocusTargetKind.Action, 0)
                                        lastFocusedRow = null
                                        receivedInitialAppsFocus = true
                                        val pending = focusCoordinator.pendingRestore
                                        if (pending != null &&
                                            pending.routeEntryId == focusCoordinator.activeRouteEntryId &&
                                            pending.path.scopes.firstOrNull() == "home"
                                        ) {
                                            restoreExpired.value = true
                                            focusCoordinator.cancelPendingRestore()
                                        }
                                    }
                                }.focusGroup(),
                        ) { appsRow { appArtwork = it } }
                    }
                    visibleRows.forEach { rowSpec ->
                        val homeRow = rowSpec.row
                        key(homeRow) {
                            val loadingPlaceholderHadFocus = focusedLoadingRow == homeRow
                            val firstSlotRequested = firstSlotTarget == homeRow
                            TvHomeRow(
                                row = rowSpec,
                                session = session,
                                parentFocusScope = homeFocusScope,
                                focusTarget = focusTarget?.takeIf { target -> target.row == homeRow },
                                focusFirstSlotTick =
                                    (if (homeRow == firstVisibleRow) focusFirstRibbonTick else 0) +
                                        (if (firstSlotRequested) firstSlotTick else 0),
                                rescue = rescue.takeIf { homeRow == rescueRow },
                                loadingPlaceholderHadFocus = loadingPlaceholderHadFocus,
                                launcherFocusAllowed =
                                    if (appsRequester == null) {
                                        null
                                    } else {
                                        {
                                            !appsFocused &&
                                                !hostedRailController.railHasFocus &&
                                                (!loadingPlaceholderHadFocus || focusedLoadingRow == homeRow) &&
                                                (!firstSlotRequested || firstSlotTarget == homeRow)
                                        }
                                    },
                                contentStartPadding = contentStartPadding,
                                horizontalBringIntoViewSpec = horizontalBringIntoViewSpec,
                                onRowFocused = {
                                    if (!launcher) {
                                        scrollScope.launch {
                                            // Scale duration by distance for constant-speed row motion.
                                            val target = rowPositions[homeRow] ?: return@launch
                                            val distance = (target - scrollState.value).toFloat()
                                            if (distance != 0f) {
                                                scrollState.animateScrollTo(
                                                    value = target,
                                                    animationSpec =
                                                        tween(
                                                            durationMillis =
                                                                verticalScrollDurationMs(
                                                                    distancePx = distance,
                                                                    density = density.density,
                                                                ),
                                                            easing = FastOutSlowInEasing,
                                                        ),
                                                )
                                            }
                                        }
                                    }
                                },
                                onRetry = onRetry,
                                onFocusedItem = { item ->
                                    val target = focusTarget
                                    val focusedTarget = TvHomeFocusTarget.Item(homeRow, item.id)
                                    if (target == focusedTarget) {
                                        // Restore completes only when the target owns focus.
                                        restoreConsumed.value = true
                                    } else if (
                                        shouldExpireHomeRestore(
                                            target = target,
                                            focused = focusedTarget,
                                            restoreConsumed = restoreConsumed.value,
                                        )
                                    ) {
                                        restoreExpired.value = true
                                    }
                                    recordRowFocus(homeRow)
                                    onFocusedItem(item, homeRow, rowSpec.wide)
                                },
                                onItemFocusLost = onItemFocusLost,
                                onLoadingPlaceholderFocused = {
                                    val target = focusTarget
                                    if (target == null ||
                                        target.row != homeRow ||
                                        target is TvHomeFocusTarget.RowSlot
                                    ) {
                                        restoreExpired.value = true
                                    }
                                    onNonCardFocused()
                                    recordRowFocus(homeRow, loading = true)
                                },
                                onLoadingPlaceholderReplaced = {
                                    if (focusedLoadingRow == homeRow) {
                                        focusedLoadingRow = null
                                    }
                                },
                                onRetryFocused = {
                                    onNonCardFocused()
                                    recordRowFocus(homeRow)
                                },
                                onViewAllFocused = {
                                    onNonCardFocused()
                                    val target = focusTarget
                                    val focusedTarget = TvHomeFocusTarget.ViewAll(homeRow)
                                    if (target == focusedTarget) {
                                        restoreConsumed.value = true
                                    } else if (
                                        shouldExpireHomeRestore(
                                            target = target,
                                            focused = focusedTarget,
                                            restoreConsumed = restoreConsumed.value,
                                        )
                                    ) {
                                        restoreExpired.value = true
                                    }
                                    recordRowFocus(homeRow)
                                },
                                onPosterLoaded = onPosterLoaded,
                                onItemSelected = onItemSelected,
                                onItemPlayDirect = onItemPlayDirect,
                                onViewAllSelected = { onViewAllSelected(homeRow) },
                                modifier =
                                    Modifier.onGloballyPositioned { coords ->
                                        val position = coords.positionInParent().y.roundToInt()
                                        if (rowPositions[homeRow] != position) {
                                            rowPositions[homeRow] = position
                                        }
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}
