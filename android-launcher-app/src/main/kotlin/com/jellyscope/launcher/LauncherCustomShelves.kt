// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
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
internal fun LauncherCustomShelves(
    state: LauncherUiState,
    focus: LauncherFocus,
    model: LauncherViewModel,
    images: LauncherImageScope?,
    demoImages: ImageLoader?,
    modal: Boolean,
    onMedia: (String, String, String?) -> Unit,
    headerFocused: Boolean,
    onContentEntry: () -> Unit,
    onConnect: () -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visit = state.demoVisit
    val guest = visit != null
    val presentationKey = state.presentationKey
    val rows = state.rowsFor(LauncherTab.Jellyfin)
    val mediaRows = remember(rows) { rows.filter { it.cards.isNotEmpty() } }
    val actionKeys =
        remember(rows, visit?.status, state.selectedTab, state.restoring, state.cleanupPending, state.signedIn, state.busy) {
            state.homeActions(LauncherTab.Jellyfin)
        }
    val ids =
        remember(rows, actionKeys) {
            buildMap {
                if (actionKeys.isNotEmpty()) put("jellyfin-actions", actionKeys)
                if (mediaRows.isEmpty()) {
                    // Longer empty layouts still have to scroll on a remote.
                    rows.forEach { row -> put(row.focusKey, listOf(row.focusKey)) }
                } else {
                    mediaRows.forEach { row -> put(row.focusKey, row.cards.map { "${row.focusKey}:${it.id}" }) }
                }
            }
        }
    val rowKeys = ids.keys.toList()
    val allKeys = ids.values.flatten()
    val window = LocalWindowInfo.current
    val windowFocused = window.isWindowFocused
    val horizontalSpec = LocalBringIntoViewSpec.current
    val mediaHorizontalSpec = rememberCenterPivotBringIntoViewSpec()
    val noAutoScrollSpec = rememberNoAutoScrollSpec()
    val cinematic = state.preferences.heroEnabled == true && presentationKey != null && mediaRows.isNotEmpty()
    val heroHeight = launcherHeroHeight(LauncherTab.Jellyfin)

    fun fallback(): String? =
        focus.rowTarget(focus.homeRow, ids[focus.homeRow].orEmpty())
            ?: mediaRows.getOrNull(focus.homeRowIndex.coerceIn(0, (mediaRows.size - 1).coerceAtLeast(0)))?.let {
                focus.rowTarget(it.focusKey, ids[it.focusKey].orEmpty())
            }
            ?: actionKeys.firstOrNull() ?: allKeys.firstOrNull()

    SideEffect {
        if (!windowFocused || modal || headerFocused) focus.clearPending() else focus.retainPending(allKeys)
    }
    LaunchedEffect(focus, presentationKey, windowFocused, modal, headerFocused, allKeys) {
        if (windowFocused && !modal && !headerFocused && !focus.parentFocused && !focus.hasFocus && !focus.awaitingTarget(allKeys)) {
            val target = focus.current?.takeIf { it in allKeys } ?: fallback()
            target?.let(focus::request)
        }
    }

    fun direction(
        row: String,
        key: Key,
    ): Boolean {
        if (modal) return false
        if (key != Key.DirectionUp && key != Key.DirectionDown) return false
        val rowIndex = rowKeys.indexOf(row)
        if (rowIndex == 0 && key == Key.DirectionUp) return false
        val adjacent = rowKeys.getOrNull(rowIndex + if (key == Key.DirectionUp) -1 else 1)
        adjacent?.let { focus.rowTarget(it, ids[it].orEmpty()) }?.let(focus::request)
        return true
    }
    Box(modifier.fillMaxSize()) {
        LauncherHero(state, rememberLauncherHeroTarget(state, focus, modal), images, demoImages, false, Modifier.matchParentSize())
        val scroll = rememberScrollState()
        val density = LocalDensity.current
        val rowPositions = remember { mutableStateMapOf<String, Pair<Int, Int>>() }
        var viewportHeight by remember { mutableStateOf(0) }
        var viewportTop by remember { mutableStateOf(0f) }
        val focusedCard = focus.current
        val focusedRow = rowKeys.firstOrNull { key -> focusedCard in ids[key].orEmpty() }
        val selectedPosition = focusedRow?.let { rowPositions[it]?.first }
        val lastRow = rows.lastOrNull()?.focusKey
        val lastHeight = lastRow?.let { rowPositions[it]?.second } ?: 0
        val trailing = if (cinematic && lastHeight > 0) (viewportHeight - lastHeight).coerceAtLeast(0) else 0
        // Dwell and decoded artwork never schedule a second scroll movement.
        LaunchedEffect(
            focusedRow,
            focus.hasFocus,
            selectedPosition,
            cinematic,
            viewportHeight,
            lastHeight,
            scroll.maxValue,
            modal,
            windowFocused,
        ) {
            if (!cinematic || modal || !windowFocused || !focus.hasFocus || focus.parentFocused) return@LaunchedEffect
            val destination = selectedPosition ?: return@LaunchedEffect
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
        Column(
            Modifier.fillMaxSize().then(
                if (allKeys.isEmpty()) Modifier.focusable() else Modifier.launcherFocusScope(focus) { allKeys },
            ),
        ) {
            if (cinematic) Spacer(Modifier.height(heroHeight))
            CompositionLocalProvider(LocalBringIntoViewSpec provides if (cinematic) noAutoScrollSpec else horizontalSpec) {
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
                    if (rows.isEmpty()) {
                        val title =
                            when {
                                visit?.status == LauncherDemoStatus.Failed -> R.string.demo_load_failed
                                visit?.status == LauncherDemoStatus.Ready -> R.string.jellyfin_empty_title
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
                    }
                    if (actionKeys.isNotEmpty()) {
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
                                                it.type == KeyEventType.KeyDown && direction("jellyfin-actions", it.key)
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
                    rows.forEach { row ->
                        key(row.focusKey) {
                            val semanticRowIndex = mediaRows.indexOfFirst { it.id == row.id }
                            Column(
                                Modifier.onGloballyPositioned {
                                    val position = (it.positionInRoot().y - viewportTop + scroll.value).roundToInt() to it.size.height
                                    if (rowPositions[row.focusKey] != position) rowPositions[row.focusKey] = position
                                },
                                verticalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
                            ) {
                                val statusFocus =
                                    if (mediaRows.isEmpty()) {
                                        val focused = focus.hasFocus && focus.current == row.focusKey
                                        Modifier
                                            .launcherFocus(focus, row.focusKey, onContentEntry)
                                            .onPreviewKeyEvent { it.type == KeyEventType.KeyDown && direction(row.focusKey, it.key) }
                                            .border(1.dp, if (focused) LauncherStyle.focusOutline else LauncherStyle.clear)
                                            .focusable()
                                            .semantics(mergeDescendants = true) {}
                                    } else {
                                        Modifier
                                    }
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = LauncherStyle.inset).then(statusFocus),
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
                                val cardKeys = if (row.cards.isEmpty()) emptyList() else ids[row.focusKey].orEmpty()
                                val pending = focus.pendingIn(cardKeys)
                                var handoff by remember { mutableStateOf(false) }
                                LaunchedEffect(pending, presentationKey, modal, windowFocused, headerFocused, focus, cardKeys) {
                                    val target = pending ?: return@LaunchedEffect
                                    if (modal || headerFocused || focus.parentFocused || !window.isWindowFocused) return@LaunchedEffect
                                    val index = cardKeys.indexOf(target)
                                    if (index < 0) return@LaunchedEffect
                                    handoff = true
                                    try {
                                        ribbonState.scrollToCenteredItem(index)
                                        if (focus.pendingIn(cardKeys) != target || focus.parentFocused || !window.isWindowFocused) {
                                            return@LaunchedEffect
                                        }
                                        focus.retryPending()
                                        snapshotFlow { focus.pendingIn(cardKeys) }.first { it != target }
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
                                        val artwork = visit?.artworkById?.get(itemId)
                                        val art = if (row.layout.aspect == LauncherAspect.Landscape) artwork?.hero else artwork?.card
                                        val onFocused = {
                                            if (!modal) {
                                                onContentEntry()
                                                focus.rememberRow(row.focusKey, target, index, semanticRowIndex)
                                            }
                                        }
                                        LauncherTile(
                                            card.title,
                                            focus,
                                            target,
                                            onFocused,
                                            { direction(row.focusKey, it) },
                                            { onMedia(rowId, itemId, presentationKey) },
                                            row.layout.aspect,
                                        ) {
                                            if (demoImages != null) {
                                                LauncherDemoImage(art, card.title, demoImages, Modifier.fillMaxSize())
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
internal fun LauncherTile(
    title: String,
    focus: LauncherFocus,
    target: String,
    onFocused: () -> Unit,
    direction: (Key) -> Boolean,
    onClick: () -> Unit,
    aspect: LauncherAspect,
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

private fun LauncherRowStatus.statusResource(): Int? =
    when (this) {
        LauncherRowStatus.Loading -> R.string.loading
        LauncherRowStatus.Fresh -> null
        LauncherRowStatus.Cached -> R.string.cached
        LauncherRowStatus.Failed -> R.string.refresh_failed
        LauncherRowStatus.Denied -> R.string.access_denied
    }
