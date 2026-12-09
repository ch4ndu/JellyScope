// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.util.Log
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jellyscope.ui.focus.CenteredLazyRibbon
import com.jellyscope.ui.focus.rememberCenterPivotBringIntoViewSpec
import com.jellyscope.ui.focus.rememberNoAutoScrollSpec
import com.jellyscope.ui.focus.scrollToCenteredItem
import com.jellyscope.ui.focus.verticalScrollDurationMs
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LauncherHomeScreen(
    state: LauncherUiState,
    focus: LauncherFocus,
    model: LauncherViewModel,
    images: LauncherImageScope?,
    demoImages: ImageLoader?,
    heroTarget: LauncherHeroTarget?,
    modal: Boolean,
    onApp: (String) -> Unit,
    onMedia: (String, String, String?) -> Unit,
    onCredits: (String, String, String?) -> Unit,
    pages: SaveableStateHolder,
    onContentEntry: () -> Unit,
    onConnect: () -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showApps = state.selectedTab == LauncherTab.Essentials
    val appKeys =
        remember(showApps, state.apps.catalog) {
            if (showApps) state.apps.catalog.map { "apps:${it.componentKey}" } else emptyList()
        }
    val visit = state.demoVisit
    val guest = visit != null
    val presentationKey = state.presentationKey
    val rows = state.homeRows
    val mediaRows = remember(rows) { rows.filter { it.cards.isNotEmpty() } }
    val actionKeys =
        remember(rows, visit?.status, state.selectedTab, state.restoring, state.cleanupPending, state.signedIn, state.busy) {
            state.homeActions(state.selectedTab)
        }
    val rowKeys =
        remember(appKeys, mediaRows, actionKeys) {
            (if (appKeys.isNotEmpty()) listOf("apps") else emptyList()) + mediaRows.map { it.focusKey } +
                if (actionKeys.isNotEmpty()) listOf("jellyfin-actions") else emptyList()
        }
    val ids =
        remember(showApps, appKeys, mediaRows, actionKeys) {
            buildMap {
                if (showApps) put("apps", appKeys)
                mediaRows.forEach { row -> put(row.focusKey, row.cards.map { "${row.focusKey}:${it.id}" }) }
                if (actionKeys.isNotEmpty()) put("jellyfin-actions", actionKeys)
            }
        }
    val allKeys = remember(ids, guest) { ids.values.flatten().withDemoCreditKeys(guest) }
    val moving = state.appEdit as? LauncherAppEdit.Moving
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val request = state.appFocusTarget
    val horizontalSpec = LocalBringIntoViewSpec.current
    val mediaHorizontalSpec = rememberCenterPivotBringIntoViewSpec()
    val noAutoScrollSpec = rememberNoAutoScrollSpec()
    val cinematic = state.preferences.heroEnabled == true && presentationKey != null && mediaRows.isNotEmpty()
    // The guest byline may wrap below its tile. Let focus reveal the entire credit control.
    val pinRibbons = cinematic && !guest
    val heroHeight = launcherHeroHeight(state.selectedTab)

    fun fallback(): String? =
        focus.rowTarget(focus.homeRow, ids[focus.homeRow].orEmpty())
            ?: mediaRows.getOrNull(focus.homeRowIndex.coerceIn(0, (mediaRows.size - 1).coerceAtLeast(0)))?.let {
                focus.rowTarget(it.focusKey, ids[it.focusKey].orEmpty())
            }
            ?: if (showApps) focus.rowTarget("apps", appKeys) else actionKeys.firstOrNull()
    val removedFocus = focus.current != null && !focus.isParentTarget(focus.current) && focus.current !in allKeys
    // The generation owns this one-shot request. Consuming it must not rerun the
    // effect and replace a request whose tile is still waiting to attach.
    LaunchedEffect(state.focusGeneration, focus, modal, state.apps.loaded, windowFocused) {
        if (!modal && windowFocused) {
            // Consume invalidation only when we can apply its semantic fallback.
            // This precedes ordinary header restoration after window re-entry.
            if (request == null && !state.homeTabActivation && focus.retainPending(allKeys) != null) {
                focus.request(fallback() ?: state.selectedTab.focusKey)
                return@LaunchedEffect
            }
            if (request == null && focus.awaitingTarget(allKeys)) {
                focus.retryPending()
                return@LaunchedEffect
            }
            val target =
                when (request) {
                    is LauncherAppFocusTarget.App ->
                        request.key.takeIf { it in appKeys }
                            ?: focus.rowTarget("apps", appKeys)
                    is LauncherAppFocusTarget.HomeContent -> if (request.appsOnly) focus.rowTarget("apps", appKeys) else fallback()
                    is LauncherAppFocusTarget.Header -> request.key
                    is LauncherAppFocusTarget.Content -> request.key.takeIf { it in allKeys } ?: fallback()
                    null ->
                        if (state.homeTabActivation) {
                            state.selectedTab.focusKey
                        } else {
                            focus.current?.takeIf { focus.isParentTarget(it) || it in allKeys }
                                ?: state.homeInvoker.takeIf { it in allKeys }
                                ?: state.homeInvoker.takeIf(focus::isParentTarget)
                                ?: fallback()
                        }
                }
            if (request is LauncherAppFocusTarget.Content) {
                Log.i("Launcher", "stage=focus-return event=dispatch exact=${target == request.key} window=$windowFocused")
            }
            focus.request(target ?: state.selectedTab.focusKey)
            if (request !is LauncherAppFocusTarget.HomeContent || !request.appsOnly || state.apps.loaded) {
                request?.let({ target -> model.accept(LauncherIntent.AppFocusHandled(target)) })
            }
        }
    }
    // Content removal also rescues focus using the previous semantic index.
    LaunchedEffect(allKeys, focus, modal, windowFocused, state.focusGeneration) {
        if (modal) {
            focus.clearPending()
        } else if (windowFocused && request == null && !state.homeTabActivation) {
            val invalidatedPending = focus.retainPending(allKeys)
            if (invalidatedPending != null || (!focus.awaitingTarget(allKeys) && removedFocus)) {
                focus.request(fallback() ?: state.selectedTab.focusKey)
            }
        }
    }
    LaunchedEffect(rowKeys, focus, modal) {
        if (modal) return@LaunchedEffect
        val index = mediaRows.indexOfFirst { it.focusKey == focus.homeRow }
        if (index >= 0) focus.homeRowIndex = index
        focus.retainRows(
            rows
                .map { it.focusKey }
                .toSet() + listOf("apps", "jellyfin-actions"),
        )
    }

    fun direction(
        row: String,
        index: Int,
        key: Key,
        credits: Boolean = false,
    ): Boolean {
        if (modal) return false
        val keys = ids[row].orEmpty()
        if (guest && row.startsWith("row:")) {
            val tile = keys.getOrNull(index) ?: return false
            if (credits && key == Key.DirectionUp) {
                focus.request(tile)
                return true
            }
            if (!credits && key == Key.DirectionDown) {
                focus.request(tile + DEMO_CREDITS_SUFFIX)
                return true
            }
            if (credits && (key == Key.DirectionLeft || key == Key.DirectionRight)) {
                val neighbor = index + if (key == Key.DirectionLeft) -1 else 1
                keys.getOrNull(neighbor)?.let { focus.request(it + DEMO_CREDITS_SUFFIX) }
                return true
            }
        }
        if (row != "apps" && (key == Key.DirectionLeft || key == Key.DirectionRight)) return false
        val rowIndex = rowKeys.indexOf(row)
        val target =
            when (key) {
                Key.DirectionLeft -> keys.getOrNull((index - 1).coerceAtLeast(0))
                Key.DirectionRight -> keys.getOrNull((index + 1).coerceAtMost(keys.lastIndex))
                Key.DirectionUp ->
                    if (rowIndex ==
                        0
                    ) {
                        state.selectedTab.focusKey
                    } else {
                        rowKeys.getOrNull(rowIndex - 1)?.let { focus.rowTarget(it, ids[it].orEmpty()) }
                    }
                Key.DirectionDown -> rowKeys.getOrNull(rowIndex + 1)?.let { focus.rowTarget(it, ids[it].orEmpty()) }
                else -> return false
            }
        target?.let(focus::request)
        return true
    }
    pages.SaveableStateProvider("$presentationKey:${state.homeResetGeneration}:${state.selectedTab.name}") {
        val scroll = rememberScrollState()
        val density = LocalDensity.current
        val rowPositions = remember { mutableStateMapOf<String, Pair<Int, Int>>() }
        var viewportHeight by remember { mutableStateOf(0) }
        var viewportTop by remember { mutableStateOf(0f) }
        val focusedCard = focus.current?.removeSuffix(DEMO_CREDITS_SUFFIX)
        val focusedRow = rowKeys.firstOrNull { key -> focusedCard in ids[key].orEmpty() }
        val contentHasFocus = focus.hasFocus && !focus.parentFocused
        var mediaOwnsHero by remember { mutableStateOf(false) }
        LaunchedEffect(focusedRow, cinematic, modal, windowFocused) {
            if (!cinematic) {
                mediaOwnsHero = false
            } else if (!modal && windowFocused && focusedRow != null) {
                mediaOwnsHero = focusedRow != "apps"
            }
        }
        val appsHidden = cinematic && mediaOwnsHero
        val appsAlpha by animateFloatAsState(
            if (appsHidden) 0f else 1f,
            tween(LauncherStyle.HERO_CONTENT_FADE_MILLIS),
            label = "launcher-apps",
        )
        val selectedPosition = focusedRow?.let { rowPositions[it]?.first }
        val lastRow = rows.lastOrNull()?.focusKey
        val lastHeight = lastRow?.let { rowPositions[it]?.second } ?: 0
        val trailing = if (pinRibbons && lastHeight > 0) (viewportHeight - lastHeight).coerceAtLeast(0) else 0
        // Dwell and decoded artwork never schedule a second scroll movement.
        LaunchedEffect(
            focusedRow,
            contentHasFocus,
            selectedPosition,
            pinRibbons,
            viewportHeight,
            lastHeight,
            scroll.maxValue,
            modal,
            windowFocused,
        ) {
            if (!pinRibbons || modal || !windowFocused || !focus.hasFocus || focus.parentFocused) return@LaunchedEffect
            val destination = if (focusedRow == "apps") 0 else selectedPosition ?: return@LaunchedEffect
            // Wait for the measured trailing fill before beginning the one alignment.
            if (viewportHeight == 0 ||
                lastHeight == 0 ||
                scroll.maxValue == Int.MAX_VALUE ||
                scroll.maxValue < destination
            ) {
                return@LaunchedEffect
            }
            val clamped = destination.coerceIn(0, scroll.maxValue)
            if (clamped != scroll.value) {
                scroll.animateScrollTo(clamped, tween(verticalScrollDurationMs((clamped - scroll.value).toFloat(), density.density)))
            }
        }
        val appsContent: @Composable () -> Unit = {
            Column(
                Modifier
                    .graphicsLayer { alpha = appsAlpha }
                    .then(
                        if (appsHidden) {
                            Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(
                                            androidx.compose.ui.input.pointer.PointerEventPass.Initial,
                                        ).changes.forEach { it.consume() }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
            ) {
                Text(
                    stringResource(R.string.apps),
                    Modifier.padding(horizontal = LauncherStyle.inset),
                    style = LauncherStyle.section,
                )
                CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalSpec) {
                    Row(
                        Modifier
                            .horizontalScroll(
                                rememberScrollState(),
                            ).padding(horizontal = LauncherStyle.inset, vertical = LauncherStyle.appRowPadding)
                            .focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
                    ) {
                        state.apps.catalog.forEachIndexed { index, app ->
                            key(app.componentKey) {
                                LauncherAppTile(
                                    app,
                                    app.label,
                                    focus,
                                    appKeys[index],
                                    index,
                                    state.appEditEpoch,
                                    clickLabel = stringResource(if (moving != null) R.string.finish_move else R.string.open_app),
                                    onFocused = {
                                        if (!modal) {
                                            onContentEntry()
                                            focus.rememberRow("apps", appKeys[index], index)
                                        }
                                    },
                                    direction = {
                                        if (moving != null) {
                                            when (it) {
                                                Key.DirectionLeft -> {
                                                    model.accept(LauncherIntent.MoveApp(-1))
                                                    true
                                                }
                                                Key.DirectionRight -> {
                                                    model.accept(LauncherIntent.MoveApp(1))
                                                    true
                                                }
                                                Key.DirectionUp, Key.DirectionDown -> true
                                                else -> false
                                            }
                                        } else {
                                            direction("apps", index, it)
                                        }
                                    },
                                    onClick = {
                                        if (moving !=
                                            null
                                        ) {
                                            model.accept(LauncherIntent.FinishMoving)
                                        } else {
                                            onApp(app.componentKey)
                                        }
                                    },
                                    onLongClick =
                                        if (moving == null) {
                                            { anchor -> model.accept(LauncherIntent.ShowAppMenu(app.componentKey, anchor)) }
                                        } else {
                                            null
                                        },
                                    moving = moving?.componentKey == app.componentKey,
                                    selected = (state.appEdit as? LauncherAppEdit.Menu)?.target?.componentKey == app.componentKey,
                                )
                            }
                        }
                    }
                }
                if (moving !=
                    null
                ) {
                    Text(
                        stringResource(R.string.moving_app, state.editedApp?.label.orEmpty()),
                        Modifier.padding(horizontal = LauncherStyle.inset),
                        color = LauncherStyle.text,
                        style = LauncherStyle.body,
                    )
                    Text(
                        stringResource(if (state.orderWriting) R.string.saving_app_order else R.string.move_instructions),
                        Modifier.padding(horizontal = LauncherStyle.inset),
                        color = LauncherStyle.muted,
                        style = LauncherStyle.body,
                    )
                }
                if (state.orderWriting && moving == null) {
                    Text(
                        stringResource(R.string.saving_app_order),
                        Modifier.padding(horizontal = LauncherStyle.inset),
                        style = LauncherStyle.body,
                    )
                }
                if (state.apps.loaded && state.apps.catalog.isEmpty()) {
                    Text(
                        stringResource(R.string.apps_empty),
                        Modifier.padding(horizontal = LauncherStyle.inset),
                        style = LauncherStyle.body,
                    )
                }
                if (!state.apps.durable) {
                    Text(
                        stringResource(R.string.app_order_unsaved),
                        Modifier.padding(horizontal = LauncherStyle.inset),
                        style = LauncherStyle.body,
                    )
                }
            }
        }
        Column(modifier.fillMaxWidth()) {
            if (cinematic) {
                val heroZone = if (guest) Modifier.heightIn(min = heroHeight) else Modifier.height(heroHeight)
                Box(Modifier.fillMaxWidth().then(heroZone).clipToBounds()) {
                    if (showApps) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .height(
                                    heroHeight,
                                ).verticalScroll(rememberScrollState())
                                .padding(top = LauncherStyle.contentTop),
                        ) {
                            appsContent()
                        }
                    }
                    if (heroTarget != null && demoImages != null && (!showApps || appsHidden)) {
                        val art = visit?.artworkById?.get(heroTarget.card.id)?.hero
                        if (art != null) LauncherDemoHero(heroTarget.card, art, demoImages)
                    }
                }
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides if (pinRibbons) noAutoScrollSpec else horizontalSpec) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .onSizeChanged { if (viewportHeight != it.height) viewportHeight = it.height }
                        .onGloballyPositioned {
                            val top = it.positionInRoot().y
                            if (viewportTop != top) viewportTop = top
                        }.verticalScroll(scroll)
                        .padding(top = if (cinematic) 0.dp else LauncherStyle.contentTop),
                    verticalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
                ) {
                    if (!cinematic && showApps) appsContent()
                    if (mediaRows.isEmpty() && (!showApps || guest)) {
                        val title =
                            when {
                                visit?.status == LauncherDemoStatus.Failed -> R.string.demo_load_failed
                                guest -> R.string.demo_loading
                                state.restoring -> R.string.restoring
                                state.cleanupPending -> R.string.connection_cleanup_title
                                !state.signedIn && state.busy -> R.string.connection_busy
                                !state.signedIn -> R.string.connect_jellyfin
                                state.media.refreshing -> R.string.loading
                                else -> R.string.jellyfin_empty_title
                            }
                        val description =
                            when {
                                guest -> null
                                state.restoring -> null
                                state.cleanupPending -> R.string.cleanup_failed_message
                                !state.signedIn && state.busy -> R.string.connection_busy_message
                                !state.signedIn -> R.string.connect_jellyfin_message
                                rows.any { it.status == LauncherRowStatus.Failed || it.status == LauncherRowStatus.Denied } ->
                                    R.string.jellyfin_load_failed
                                else -> R.string.jellyfin_empty_message
                            }
                        Text(stringResource(title), Modifier.padding(horizontal = LauncherStyle.inset), style = LauncherStyle.heading)
                        description?.let {
                            Text(
                                stringResource(it),
                                Modifier.padding(horizontal = LauncherStyle.inset),
                                color = LauncherStyle.muted,
                            )
                        }
                        Row(
                            Modifier.padding(horizontal = LauncherStyle.inset),
                            horizontalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
                        ) {
                            actionKeys.forEachIndexed { index, target ->
                                Button(
                                    onClick = {
                                        focus.request(target)
                                        when (target) {
                                            DEMO_RETRY -> model.accept(LauncherIntent.RetryDemo)
                                            DEMO_EXIT -> model.accept(LauncherIntent.ExitDemo)
                                            JELLYFIN_CONNECT -> onConnect()
                                            JELLYFIN_REFRESH -> onRefresh()
                                            else -> onSettings()
                                        }
                                    },
                                    modifier =
                                        Modifier
                                            .launcherFocus(focus, target) {
                                                if (!modal) {
                                                    onContentEntry()
                                                    focus.rememberRow("jellyfin-actions", target, index)
                                                }
                                            }.onPreviewKeyEvent {
                                                it.type == KeyEventType.KeyDown && direction("jellyfin-actions", index, it.key)
                                            },
                                ) {
                                    Text(
                                        stringResource(
                                            when (target) {
                                                DEMO_RETRY -> R.string.demo_retry
                                                DEMO_EXIT -> R.string.exit_demo
                                                JELLYFIN_CONNECT -> R.string.connect_server
                                                JELLYFIN_REFRESH -> R.string.refresh
                                                else -> R.string.launcher_settings
                                            },
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    (if (!showApps && mediaRows.isEmpty()) emptyList() else rows).forEach { row ->
                        key(row.focusKey) {
                            val semanticRowIndex = mediaRows.indexOfFirst { it.id == row.id }
                            Column(
                                Modifier.onGloballyPositioned {
                                    val position = (it.positionInRoot().y - viewportTop + scroll.value).roundToInt() to it.size.height
                                    if (rowPositions[row.focusKey] != position) rowPositions[row.focusKey] = position
                                },
                                verticalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = LauncherStyle.inset),
                                    horizontalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
                                ) {
                                    Text(
                                        row.localTitleResource?.let { stringResource(it) } ?: row.layout.title,
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    row.status.statusResource()?.let {
                                        Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                if (row.cards.isEmpty()) {
                                    Text(
                                        stringResource(
                                            if (row.status ==
                                                LauncherRowStatus.Loading
                                            ) {
                                                R.string.loading
                                            } else {
                                                R.string.no_items
                                            },
                                        ),
                                        Modifier.padding(horizontal = LauncherStyle.inset),
                                    )
                                }
                                val ribbonState = rememberLazyListState()
                                val cardKeys = ids[row.focusKey].orEmpty()
                                val ribbonKeys = remember(cardKeys, guest) { cardKeys.withDemoCreditKeys(guest) }
                                val pending = focus.pendingIn(ribbonKeys)
                                var handoff by remember { mutableStateOf(false) }
                                LaunchedEffect(pending, modal, windowFocused, focus, ribbonKeys) {
                                    val target = pending ?: return@LaunchedEffect
                                    if (modal || !windowFocused) return@LaunchedEffect
                                    val index = cardKeys.indexOf(target.removeSuffix(DEMO_CREDITS_SUFFIX))
                                    if (index < 0) return@LaunchedEffect
                                    handoff = true
                                    try {
                                        ribbonState.scrollToCenteredItem(index)
                                        focus.retryPending()
                                        snapshotFlow { focus.pendingIn(ribbonKeys) }.first { it != target }
                                    } finally {
                                        handoff = false
                                    }
                                }
                                CenteredLazyRibbon(
                                    state = ribbonState,
                                    delegate = mediaHorizontalSpec,
                                    restorationHandoff = handoff || pending != null,
                                    modifier = Modifier.focusGroup(),
                                    contentPadding =
                                        PaddingValues(
                                            horizontal = LauncherStyle.inset,
                                            vertical = LauncherStyle.appRowPadding,
                                        ),
                                    horizontalArrangement = Arrangement.spacedBy(LauncherStyle.mediaGap),
                                ) {
                                    itemsIndexed(
                                        items = row.cards,
                                        key = { _, card -> "${row.focusKey}:${card.id}" },
                                        contentType = { _, _ -> row.layout.aspect },
                                    ) { index, card ->
                                        val rowId = row.id
                                        val itemId = card.id
                                        val target = "${row.focusKey}:$itemId"
                                        val art = visit?.artworkById?.get(itemId)?.card
                                        val onFocused = {
                                            if (!modal) {
                                                onContentEntry()
                                                focus.rememberRow(row.focusKey, target, index, semanticRowIndex)
                                            }
                                        }
                                        Column(Modifier.width(row.layout.aspect.width.dp)) {
                                            LauncherTile(
                                                card.title,
                                                focus,
                                                target,
                                                onFocused,
                                                { direction(row.focusKey, index, it) },
                                                { onMedia(rowId, itemId, presentationKey) },
                                                row.layout.aspect,
                                            ) {
                                                if (demoImages != null) {
                                                    LauncherDemoImage(art, card.title, demoImages, Modifier.fillMaxSize().padding(5.dp))
                                                } else {
                                                    LauncherLiveTileImage(card, row.layout.aspect, images)
                                                }
                                                card.progress?.let { progress ->
                                                    Box(
                                                        Modifier
                                                            .align(Alignment.BottomStart)
                                                            .fillMaxWidth(progress)
                                                            .height(LauncherStyle.mediaProgressHeight)
                                                            .background(MaterialTheme.colorScheme.primary),
                                                    )
                                                }
                                            }
                                            if (art != null) {
                                                LauncherDemoCreditAction(
                                                    art,
                                                    focus,
                                                    target + DEMO_CREDITS_SUFFIX,
                                                    onFocused,
                                                    { direction(row.focusKey, index, it, credits = true) },
                                                    { onCredits(rowId, itemId, presentationKey) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (trailing > 0) Spacer(Modifier.height(with(density) { trailing.toDp() }))
                }
            }
        }
    }
}

@Composable
private fun LauncherLiveTileImage(
    card: LauncherCard,
    aspect: LauncherAspect,
    images: LauncherImageScope?,
) {
    val context = LocalContext.current
    val request = remember(images, card, aspect) { images?.request(context, card, aspect) }
    if (request != null && images != null) {
        AsyncImage(request, null, images.loader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun LauncherTile(
    title: String,
    focus: LauncherFocus,
    target: String,
    onFocused: () -> Unit,
    direction: (Key) -> Boolean,
    onClick: () -> Unit,
    aspect: LauncherAspect = LauncherAspect.Landscape,
    image: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val scale by animateFloatAsState(
        if (focused) LauncherStyle.MEDIA_FOCUS_SCALE else 1f,
        tween(LauncherStyle.FOCUS_MILLIS),
        label = "launcher-card",
    )
    Column(
        Modifier
            .width(aspect.width.dp)
            .launcherFocus(focus, target, onFocused)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { it.type == KeyEventType.KeyDown && direction(it.key) }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Box(
            Modifier
                .size(aspect.width.dp, aspect.height.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.border(
                    if (focused) LauncherStyle.focusBorder else LauncherStyle.noBorder,
                    if (focused) LauncherStyle.text else LauncherStyle.clear,
                    RoundedCornerShape(LauncherStyle.radius),
                ).clip(RoundedCornerShape(LauncherStyle.radius))
                .background(MaterialTheme.colorScheme.surface),
            content = image,
        )
        Text(
            title,
            Modifier.padding(top = LauncherStyle.mediaLabelGap),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

internal fun LauncherRowStatus.statusResource(): Int? =
    when (this) {
        LauncherRowStatus.Loading -> R.string.loading
        LauncherRowStatus.Fresh -> null
        LauncherRowStatus.Cached -> R.string.cached
        LauncherRowStatus.Failed -> R.string.refresh_failed
        LauncherRowStatus.Denied -> R.string.access_denied
    }
