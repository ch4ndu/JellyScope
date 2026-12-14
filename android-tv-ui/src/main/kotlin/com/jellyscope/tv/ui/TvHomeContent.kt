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
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import com.jellyscope.core.domain.model.Session
import com.jellyscope.hero.HeroAmbientBackground
import com.jellyscope.hero.HeroAmbientPresentation
import com.jellyscope.tv.rememberLauncherAmbient
import com.jellyscope.tv.ui.focus.LocalTvFocusCoordinator
import com.jellyscope.tv.ui.focus.TvFocusPath
import com.jellyscope.tv.ui.focus.TvFocusTargetKind
import com.jellyscope.tv.ui.focus.rememberChildRequester
import com.jellyscope.tv.ui.focus.rememberTvFocusScopeNode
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
import kotlinx.coroutines.flow.first
import kotlin.math.abs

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
    waitingForHero: Boolean = false,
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
    val firstRow = visibleRows.firstOrNull()?.row
    val rail = LocalTvHostedRailController.current
    val registration = remember { rail.contentRegistrationKey }
    val coordinator = requireNotNull(LocalTvFocusCoordinator.current)
    val entry = remember(coordinator) { coordinator.activeRouteEntryId }
    val home = rememberTvFocusScopeNode(listOf("home"))
    val appsRequester = if (appsRow != null) home.rememberChildRequester("apps") else null
    val launcher = appsRequester != null
    val vertical = rememberLazyListState()
    val ribbons = HomeRow.entries.associateWith { row -> key(row) { rememberLazyListState() } }
    var appsPlaced by remember { mutableStateOf(false) }
    var appsFocused by remember { mutableStateOf(false) }
    var appsEntryInput by remember { mutableStateOf<Long?>(null) }
    var lastFocusedRow by remember { mutableStateOf<HomeRow?>(null) }
    var focusedSlot by remember { mutableStateOf<RowState?>(null) }
    val restoredRow = remember { HomeRow.entries.firstOrNull { it.name == restoredFocusRow } }
    val initialToken = remember { coordinator.pendingRestore?.takeIf { it.routeEntryId == entry }?.token }
    var initial by remember { mutableStateOf(!rail.contentAutofocusSuppressed) }
    var command by remember { mutableStateOf<HomeFocusCommand?>(null) }
    val window = LocalWindowInfo.current
    val active = coordinator.activeRouteEntryId == entry && !coordinator.focusTrapActive && window.isWindowFocused
    val railHasFocus = rail.railHasFocus
    val suppressed = rail.contentAutofocusSuppressed
    val ready = coordinator.readyRestore?.takeIf { it.routeEntryId == entry }
    val pending = coordinator.pendingRestore?.takeIf { it.routeEntryId == entry }
    val restoreWaiting = initial && pending != null && ready == null
    val restoreCancelled = initialToken != null && pending?.token != initialToken

    fun nextRow(row: HomeRow): HomeRow? =
        rows.drop(rows.indexOfFirst { it.row == row } + 1).firstOrNull { it.rowState != RowState.Empty }?.row ?: firstRow

    fun requestRow(
        row: HomeRow,
        first: Boolean = false,
        drawer: Boolean = false,
        restore: Boolean = false,
        recovery: HomeFocusRescue? = null,
    ) {
        initial = false
        appsEntryInput = null
        if (!first && !drawer && !restore && row == lastFocusedRow) {
            command = null
            return
        }
        val key =
            when {
                first -> null
                restore && restoredFocusViewAll -> "slot:view-all"
                restore && restoredFocusItemId != null -> "item:$restoredFocusItemId"
                else -> coordinator.activeMemory.childFor("home/row:${row.name}")
            }
        command =
            HomeFocusCommand(
                row,
                key,
                if (restore) restoredFocusIndex else 0,
                rail.inputGeneration,
                drawer,
                if (restore) initialToken else null,
                recovery,
            )
    }

    fun requestApps(): Boolean {
        val requester = appsRequester ?: return false
        initial = false
        command = null
        val accepted = requester.requestFocusSafely() || appsFocused
        // Drawer Right already has a generation-checked retry in the host.
        appsEntryInput = if (!accepted && !rail.railHasFocus) rail.inputGeneration else null
        return accepted
    }

    LaunchedEffect(appsEntryInput) {
        val input = appsEntryInput ?: return@LaunchedEffect
        val requester = appsRequester ?: return@LaunchedEffect
        requestTvFocusWithRetry {
            appsEntryInput != input ||
                rail.inputGeneration != input ||
                coordinator.activeRouteEntryId != entry ||
                coordinator.focusTrapActive ||
                !window.isWindowFocused ||
                rail.railHasFocus ||
                rail.contentAutofocusSuppressed ||
                appsFocused ||
                requester.requestFocusSafely()
        }
        if (appsEntryInput == input) appsEntryInput = null
    }

    val current = command

    fun isCurrent(request: HomeFocusCommand): Boolean =
        command === request &&
            coordinator.activeRouteEntryId == entry &&
            window.isWindowFocused &&
            !coordinator.focusTrapActive &&
            (request.drawer || (!rail.railHasFocus && !rail.contentAutofocusSuppressed)) &&
            (if (request.token != null) coordinator.readyRestore?.token == request.token else rail.inputGeneration == request.input) &&
            request.recovery?.isCurrent() != false

    val allowed = current != null && isCurrent(current)
    LaunchedEffect(current, allowed, pending?.token) {
        if (current?.token != null && pending?.token == current.token) return@LaunchedEffect
        if (current != null && !allowed && command === current) {
            command = null
            current.recovery?.consume?.invoke()
        }
    }
    LaunchedEffect(active, railHasFocus, suppressed, initial, pending, firstRow, appsPlaced) {
        if (railHasFocus) {
            onNonCardFocused()
            focusedSlot = null
        }
        if (!active || railHasFocus || suppressed || restoreWaiting) return@LaunchedEffect
        if (launcher && !appsPlaced) return@LaunchedEffect
        if (firstRow == null && launcher) {
            if (pending != null) coordinator.cancelPendingRestore()
            if (!appsFocused) requestApps()
        } else if (initial) {
            when {
                restoredRow != null && !restoreCancelled -> requestRow(restoredRow, restore = true)
                launcher -> requestApps()
                firstRow != null -> requestRow(firstRow, first = true)
            }
        }
    }
    LaunchedEffect(rescue) {
        if (rescue != null) {
            if (rescue.isCurrent() && firstRow != null && pending == null) {
                requestRow(rescue.row, first = true, recovery = rescue)
            } else {
                rescue.consume()
            }
        }
    }

    val focusedState = lastFocusedRow?.let { state.rowState(it) }
    LaunchedEffect(focusedState, focusedSlot, lastFocusedRow, current, active, railHasFocus, suppressed) {
        val row = lastFocusedRow ?: return@LaunchedEffect
        if (!active || railHasFocus || suppressed || current != null || initial || firstRow == null) return@LaunchedEffect
        if ((focusedSlot != null && focusedState != focusedSlot) || (focusedState == RowState.Loading && focusedSlot == null)) {
            requestRow(row, first = true)
        } else if (focusedState == RowState.Empty && coordinator.activePath?.targetKind == TvFocusTargetKind.ViewAll) {
            requestRow(nextRow(row) ?: return@LaunchedEffect, first = true)
        }
    }

    fun destination(row: HomeRow): HomeRow? = if (state.rowState(row) == RowState.Empty) nextRow(row) else row

    val targetRow = current?.takeIf { allowed }?.let { destination(it.row) }
    val targetState = targetRow?.let(state::rowState)
    val target =
        remember(current, targetRow, targetState) {
            if (targetRow != null && targetState != null) current.target(targetRow, targetState) else null
        }
    val pin = targetRow ?: lastFocusedRow ?: firstRow.takeUnless { initial && restoredRow != null }
    val density = LocalDensity.current
    var revealed by remember(pin) { mutableStateOf<HomeRow?>(null) }
    val order = remember(visibleRows) { visibleRows.map { it.row } }
    val anchored = showHero || waitingForHero
    // Show the returning shelf's header before its focus target attaches.
    val restoringMedia =
        restoredRow != null &&
            firstRow != null &&
            !restoreCancelled &&
            (initial || pending != null || (allowed && current.row == restoredRow && !current.drawer))
    val inApps = launcher && ((appsFocused && pending == null) || (lastFocusedRow == null && !restoringMedia))
    // A disposed row has no pixel offset. Reveal its current index before starting
    // the horizontal transaction, then use measured placement for the pin.
    val pinEnabled = active && (!railHasFocus || (allowed && current.drawer))
    LaunchedEffect(pin, order, pinEnabled, anchored || inApps, density) {
        if (pin == null) return@LaunchedEffect
        val index = order.indexOf(pin)
        if (!pinEnabled || index < 0) return@LaunchedEffect

        fun ownsPin(): Boolean {
            val request = command
            if (request != null) return isCurrent(request) && destination(request.row) == pin
            return coordinator.activeRouteEntryId == entry &&
                !coordinator.focusTrapActive &&
                window.isWindowFocused &&
                !rail.railHasFocus &&
                (lastFocusedRow ?: firstRow) == pin
        }

        fun offset() =
            vertical.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key == pin.name }
                ?.offset

        snapshotFlow { vertical.layoutInfo.totalItemsCount }.first { it == order.size }
        if (!ownsPin()) return@LaunchedEffect
        if (offset() == null) {
            revealed = null
            val from = lastFocusedRow?.let(order::indexOf) ?: -1
            if (from >= 0 && abs(index - from) == 1 && command?.token == null) {
                vertical.animateScrollToItem(index)
            } else {
                vertical.scrollToItem(index)
            }
            if (!ownsPin()) return@LaunchedEffect
        }
        val distance = offset()?.toFloat() ?: return@LaunchedEffect
        revealed = pin
        if (distance != 0f && (distance < 0 || vertical.canScrollForward)) {
            vertical.animateScrollBy(distance, tween(verticalScrollDurationMs(distance, density.density), easing = FastOutSlowInEasing))
        }
    }

    LaunchedEffect(rail, rail.visible, visibleRows) {
        if (rail.visible) {
            rail.setContentRightFocusRequester(registration, home.entryRequester)
            rail.setContentRightFocusAction(registration) {
                if (coordinator.activeRouteEntryId != entry || coordinator.focusTrapActive || !window.isWindowFocused) {
                    return@setContentRightFocusAction false
                }
                val row = if (firstRow == null) null else lastFocusedRow ?: firstRow.takeUnless { launcher }
                if (row == null) {
                    requestApps()
                } else {
                    requestRow(row, drawer = true)
                    true
                }
            }
        }
    }

    BackHandler(enabled = !railHasFocus && active) {
        initial = false
        if (coordinator.pendingRestore?.routeEntryId == entry) coordinator.cancelPendingRestore()
        when {
            launcher && !appsFocused -> requestApps()
            !launcher && firstRow != null && lastFocusedRow != firstRow -> requestRow(firstRow, first = true)
            else -> {
                command = null
                appsEntryInput = null
                rail.requestRailFocus()
            }
        }
    }

    fun recordRowFocus(
        row: HomeRow,
        focused: TvHomeFocusTarget,
        kind: TvFocusTargetKind,
        index: Int,
    ) {
        if (coordinator.activeRouteEntryId != entry) return
        val request = command
        val restore = coordinator.pendingRestore
        val live = request != null && isCurrent(request)
        if (restore != null && (!live || request.token != restore.token)) return
        if (live && (request !== current || target == null)) return
        if (target != focused && !shouldExpireHomeRestore(target, focused, restoreConsumed = !live)) return
        val slot = state.rowState(row)
        val loading = kind == TvFocusTargetKind.Loading
        val path = TvFocusPath(listOf("home", "row:${row.name}"), kind, focused.key, index)
        if (restore != null) {
            if (!loading && !coordinator.resolveRestore(restore.token, path)) return
        } else {
            coordinator.recordFocused(path)
        }
        // Parking on Loading must retain the semantic item until data arrives.
        if (!loading || (request?.key == null && request?.token == null)) {
            request?.recovery?.consume?.invoke()
            command = null
        }
        initial = false
        appsEntryInput = null
        focusedSlot = if (loading) RowState.Loading else slot.takeIf { it == RowState.Error }
        lastFocusedRow = row
    }

    var appArtwork by remember { mutableStateOf<ImageBitmap?>(null) }
    val showApps = inApps || waitingForHero
    val hero =
        if (launcher && !inApps && showHero && focusedItem == null && focusedSlot != null) {
            visibleRows.firstNotNullOfOrNull { (it.rowState as? RowState.Content)?.items?.firstOrNull() }
        } else {
            focusedItem
        }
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

    val heroTarget = if (launcher && (inApps || !showHero)) 0f else 1f
    val heroFraction = remember { Animatable(heroTarget) }
    if (launcher) {
        LaunchedEffect(heroTarget) {
            heroFraction.animateTo(heroTarget, tween(240, easing = FastOutSlowInEasing))
        }
    }

    // Inset interactive content, not the full-bleed backdrop.
    val contentStartPadding =
        if (rail.visible) {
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
                TvHomeHeroBackdrop(
                    session = session,
                    item = hero,
                    reveal = { if (launcher) heroFraction.value else 1f },
                    dismissing = inApps,
                    modifier = Modifier.align(Alignment.TopEnd),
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
            Box(
                Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val header = measurable.measure(constraints)
                        val height = if (anchored || inApps) header.height else 0
                        layout(header.width, height) { header.placeRelative(0, 0) }
                    },
            ) {
                if (anchored) {
                    TvHeroZone(
                        item = hero,
                        modifier =
                            Modifier
                                .then(if (showApps) Modifier.clearAndSetSemantics { } else Modifier)
                                .graphicsLayer { alpha = heroFraction.value }
                                .padding(start = contentStartPadding, end = TvDimens.overscanHorizontal)
                                .fillMaxWidth()
                                .height(TvDimens.heroHeight),
                    )
                }
                if (appsRow != null && appsRequester != null) {
                    Box(
                        Modifier
                            .graphicsLayer {
                                alpha =
                                    when {
                                        anchored -> 1f - heroFraction.value
                                        inApps -> 1f
                                        else -> 0f
                                    }
                            }.then(if (showApps) Modifier else Modifier.hiddenApps())
                            .padding(bottom = TvDimens.rowGap)
                            .onGloballyPositioned { appsPlaced = true }
                            .focusRequester(appsRequester)
                            .onFocusChanged {
                                appsFocused = it.hasFocus
                                val restore = coordinator.pendingRestore
                                if (it.hasFocus &&
                                    coordinator.activeRouteEntryId == entry &&
                                    (restore == null || restore.path.targetKey == "apps")
                                ) {
                                    initial = false
                                    appsEntryInput = null
                                    command = null
                                    focusedSlot = null
                                    lastFocusedRow = null
                                    onNonCardFocused()
                                    home.onChildFocused("apps", TvFocusTargetKind.Action, 0)
                                }
                            }.onKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && firstRow != null) {
                                    requestRow(firstRow)
                                    true
                                } else {
                                    false
                                }
                            }.focusGroup(),
                    ) { appsRow { appArtwork = it } }
                }
            }

            val horizontalSpec = rememberCenterPivotBringIntoViewSpec()
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberNoAutoScrollSpec()) {
                LazyColumn(
                    state = vertical,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .focusRequester(home.entryRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val step =
                                    when (event.key) {
                                        Key.DirectionUp -> -1
                                        Key.DirectionDown -> 1
                                        else -> return@onPreviewKeyEvent false
                                    }
                                val moving = command?.takeIf { it.row != lastFocusedRow && it.token == null && it.recovery == null }
                                val index = (moving?.row ?: lastFocusedRow)?.let(order::indexOf) ?: -1
                                val next = order.getOrNull(index + step)
                                when {
                                    next != null -> requestRow(next)
                                    // Renew the in-flight move without restarting either scroll.
                                    moving != null && index >= 0 -> moving.input = rail.inputGeneration
                                    step < 0 && launcher -> requestApps()
                                }
                                true
                            }.focusGroup(),
                    contentPadding = PaddingValues(bottom = TvDimens.rowGap + TvDimens.overscanVertical),
                    verticalArrangement = Arrangement.spacedBy(TvDimens.rowGap),
                ) {
                    items(visibleRows, key = { it.row.name }, contentType = { it.wide }) { spec ->
                        val row = spec.row
                        TvHomeRow(
                            row = spec,
                            session = session,
                            listState = ribbons.getValue(row),
                            command = current.takeIf { row == targetRow && revealed == row },
                            target = target.takeIf { row == targetRow && revealed == row },
                            canRequest = { current != null && isCurrent(current) },
                            loadingPlaceholderHadFocus = focusedSlot == RowState.Loading && lastFocusedRow == row,
                            contentStartPadding = contentStartPadding,
                            horizontalBringIntoViewSpec = horizontalSpec,
                            onRetry = onRetry,
                            onFocused = { focused, kind, index -> recordRowFocus(row, focused, kind, index) },
                            onFocusedItem = { onFocusedItem(it, row, spec.wide) },
                            onNonCardFocused = onNonCardFocused,
                            onItemFocusLost = onItemFocusLost,
                            onPosterLoaded = onPosterLoaded,
                            onItemSelected = onItemSelected,
                            onItemPlayDirect = onItemPlayDirect,
                            onViewAllSelected = { onViewAllSelected(row) },
                        )
                    }
                }
            }
        }
    }
}

// Keep direct requester entry available even when Apps occupies no layout height.
private fun Modifier.hiddenApps(): Modifier =
    clearAndSetSemantics { }
        .focusProperties {
            onEnter = { if (requestedFocusDirection != FocusDirection.Enter) cancelFocusChange() }
        }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        }
