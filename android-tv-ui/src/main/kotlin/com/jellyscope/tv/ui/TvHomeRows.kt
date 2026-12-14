// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Icon
import com.jellyscope.core.domain.model.Session
import com.jellyscope.tv.ui.focus.TvFocusTargetKind
import com.jellyscope.tv.ui.focus.rememberChildRequester
import com.jellyscope.tv.ui.focus.rememberTvFocusScopeNode
import com.jellyscope.ui.adaptive.tileScaled
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.focus.CenteredLazyRibbon
import com.jellyscope.ui.focus.scrollToCenteredItem
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.home.HomeRow
import com.jellyscope.ui.screen.home.RowState
import com.jellyscope.ui.theme.LocalJellyfinPalette
import com.jellyscope.ui.component.AdaptiveSpinner as TvSpinner
import com.jellyscope.ui.component.DetailText as TvText
import com.jellyscope.ui.component.FocusableBox as TvFocusableBox

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvHomeRow(
    row: TvHomeRowSpec,
    session: Session,
    listState: LazyListState,
    command: HomeFocusCommand?,
    target: TvHomeFocusTarget?,
    canRequest: () -> Boolean,
    loadingPlaceholderHadFocus: Boolean,
    contentStartPadding: Dp,
    horizontalBringIntoViewSpec: BringIntoViewSpec,
    onFocused: (TvHomeFocusTarget, TvFocusTargetKind, Int) -> Unit,
    onRetry: (HomeRow) -> Unit,
    onFocusedItem: (MediaCardUi) -> Unit,
    onItemFocusLost: (HomeRow, String) -> Unit,
    onNonCardFocused: () -> Unit,
    onPosterLoaded: ((String, TvAmbientArtworkSample) -> Unit)?,
    onItemSelected: (MediaCardUi) -> Unit,
    onItemPlayDirect: (MediaCardUi) -> Unit,
    onViewAllSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowFocusScope = rememberTvFocusScopeNode(listOf("home", "row:${row.row.name}"))
    val state = row.rowState
    val contentItems = (state as? RowState.Content)?.items.orEmpty()
    val isLoading = state == RowState.Loading
    val showLoadingTile = isLoading || (loadingPlaceholderHadFocus && contentItems.isNotEmpty())
    val targetKey = target?.key
    LaunchedEffect(command, target, showLoadingTile, contentItems) {
        if (command == null || targetKey == null || contentItems.isEmpty() || !canRequest()) return@LaunchedEffect
        if (rowFocusScope.requestChild(targetKey) != null) return@LaunchedEffect
        val index =
            when (target) {
                is TvHomeFocusTarget.ViewAll -> contentItems.size
                is TvHomeFocusTarget.Item -> contentItems.indexOfFirst { it.id == target.itemId }
                else -> return@LaunchedEffect
            }
        if (index >= 0 && canRequest()) listState.scrollToCenteredItem(homeLazySlotIndex(index, showLoadingTile))
    }

    // A tile can already be placed when a command arrives, or attach after reveal.
    @Composable
    fun Modifier.focusTarget(
        key: String,
        requester: FocusRequester,
    ): Modifier {
        if (command == null || key != targetKey) return this
        var placed by remember(requester) { mutableStateOf(false) }
        LaunchedEffect(command, placed, requester) {
            if (placed && canRequest() && !requester.requestFocusSafely()) {
                requestTvFocusWithRetry { !canRequest() || requester.requestFocusSafely() }
            }
        }
        return onGloballyPositioned { placed = true }
    }

    Column(
        modifier = modifier.focusGroup(),
        verticalArrangement = Arrangement.spacedBy(TvDimens.cardTitleGap),
    ) {
        TvText(
            text = row.title,
            style = TvHomeRowTitleStyle,
            maxLines = 1,
            modifier = Modifier.padding(start = contentStartPadding),
        )
        when (state) {
            RowState.Empty -> {
            }
            RowState.Error ->
                Row(
                    modifier = Modifier.padding(start = contentStartPadding),
                    horizontalArrangement = Arrangement.spacedBy(TvDimens.itemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val retryRequester = rowFocusScope.rememberChildRequester("slot:retry")
                    TvText(
                        text = stringResource(R.string.tv_row_error),
                        color = LocalJellyfinPalette.current.error,
                    )
                    TvButton(
                        text = stringResource(R.string.tv_retry),
                        onClick = { onRetry(row.row) },
                        modifier =
                            Modifier
                                .width(TvDimens.retryButtonWidth)
                                .focusTarget("slot:retry", retryRequester)
                                .focusRequester(retryRequester)
                                .onFocusChanged { state ->
                                    if (state.isFocused) {
                                        onFocused(TvHomeFocusTarget.RowSlot(row.row, retry = true), TvFocusTargetKind.Retry, 0)
                                        onNonCardFocused()
                                    }
                                },
                    )
                }
            RowState.Loading, is RowState.Content -> {
                val hasContent = contentItems.isNotEmpty()
                CenteredLazyRibbon(
                    delegate = horizontalBringIntoViewSpec,
                    restorationHandoff = command?.token != null,
                    modifier = Modifier.focusRequester(rowFocusScope.entryRequester).focusGroup(),
                    state = listState,
                    horizontalArrangement = Arrangement.spacedBy(TvDimens.itemGap),
                    contentPadding =
                        PaddingValues(
                            start = contentStartPadding + TvDimens.ribbonStartPeek,
                            end = TvDimens.ribbonEndPeek + TvDimens.overscanHorizontal,
                            top = TvDimens.ribbonContentTopPadding,
                            bottom =
                                if (isLoading && !row.wide) {
                                    // The loading poster has no subtitle gap to borrow from.
                                    TvDimens.ribbonContentBottomPadding - (TvDimens.posterTitleGap - TvDimens.cardTitleGap)
                                } else {
                                    TvDimens.ribbonContentBottomPadding
                                },
                        ),
                ) {
                    if (showLoadingTile) {
                        item(
                            key = "loading-slot",
                            contentType = if (row.wide) "loading-wide" else "loading-poster",
                        ) {
                            val requester = rowFocusScope.rememberChildRequester("slot:loading")
                            TvLoadingPlaceholderCard(
                                wide = row.wide,
                                modifier = Modifier.focusTarget("slot:loading", requester),
                                focusRequester = requester,
                                onFocused = {
                                    onFocused(TvHomeFocusTarget.RowSlot(row.row), TvFocusTargetKind.Loading, 0)
                                    onNonCardFocused()
                                },
                            )
                        }
                    }
                    // Capture the indexed position outside focus callbacks.
                    itemsIndexed(
                        items = contentItems,
                        key = { _, item -> item.id },
                        contentType = { _, _ -> if (row.wide) "media-card-wide" else "media-card-poster" },
                    ) { index, item ->
                        val itemKey = "item:${item.id}"
                        val itemRequester = rowFocusScope.rememberChildRequester(itemKey)
                        val onItemClick = remember(item, onItemSelected) { { onItemSelected(item) } }
                        val onItemPlay = remember(item, onItemPlayDirect) { { onItemPlayDirect(item) } }
                        TvMediaCard(
                            session = session,
                            item = item,
                            wide = row.wide,
                            focusRequester = itemRequester,
                            focusChildModifier =
                                Modifier.focusTarget(itemKey, itemRequester).onFocusChanged { focus ->
                                    if (!focus.isFocused) onItemFocusLost(row.row, item.id)
                                },
                            onFocused = {
                                onFocused(TvHomeFocusTarget.Item(row.row, item.id), TvFocusTargetKind.Item, index)
                                onFocusedItem(item)
                            },
                            onPosterLoaded = onPosterLoaded,
                            onClick = onItemClick,
                            onPlayDirect = onItemPlay,
                        )
                    }
                    if (hasContent) {
                        item(
                            key = "view-all",
                            contentType = if (row.wide) "view-all-wide" else "view-all-poster",
                        ) {
                            val requester = rowFocusScope.rememberChildRequester("slot:view-all")
                            TvViewAllCard(
                                wide = row.wide,
                                modifier = Modifier.focusTarget("slot:view-all", requester),
                                focusRequester = requester,
                                onFocused = {
                                    onFocused(TvHomeFocusTarget.ViewAll(row.row), TvFocusTargetKind.ViewAll, contentItems.size)
                                    onNonCardFocused()
                                },
                                onClick = onViewAllSelected,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvLoadingPlaceholderCard(
    wide: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.tv_loading)
    Column(
        modifier =
            modifier.width(
                (if (wide) TvDimens.libraryWidth else TvDimens.posterWidth).tileScaled(),
            ),
        verticalArrangement = Arrangement.spacedBy(if (wide) TvDimens.cardTitleGap else TvDimens.posterTitleGap),
    ) {
        TvFocusableBox(
            onClick = {},
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height((if (wide) TvDimens.libraryHeight else TvDimens.posterHeight).tileScaled())
                    .focusRequester(focusRequester)
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            onFocused()
                        }
                    },
            backgroundColor = LocalJellyfinPalette.current.surfaceRaised,
            focusedBackgroundColor = LocalJellyfinPalette.current.surfaceRaised,
            contentDescription = label,
            contentAlignment = Alignment.Center,
        ) {
            TvSpinner(size = TvDimens.playerIconSize)
        }
        TvText(
            text = label,
            style = TvCardLabelStyle,
            maxLines = 1,
        )
    }
}

@Composable
private fun TvViewAllCard(
    wide: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.tv_view_all)
    Column(
        modifier =
            modifier.width(
                (if (wide) TvDimens.libraryWidth else TvDimens.posterWidth).tileScaled(),
            ),
        verticalArrangement = Arrangement.spacedBy(if (wide) TvDimens.cardTitleGap else TvDimens.posterTitleGap),
    ) {
        TvFocusableBox(
            onClick = onClick,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height((if (wide) TvDimens.libraryHeight else TvDimens.posterHeight).tileScaled())
                    .focusRequester(focusRequester)
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            onFocused()
                        }
                    },
            backgroundColor = LocalJellyfinPalette.current.surfaceRaised,
            focusedBackgroundColor = LocalJellyfinPalette.current.surfaceRaised,
            contentDescription = label,
            contentAlignment = Alignment.Center,
        ) { focused ->
            Icon(
                imageVector = TvIcons.ViewGrid,
                contentDescription = null,
                tint =
                    if (focused) {
                        LocalJellyfinPalette.current.textPrimary
                    } else {
                        LocalJellyfinPalette.current.textSecondary
                    },
                modifier = Modifier.size(TvDimens.viewAllIconSize.tileScaled()),
            )
        }
        TvText(
            text = label,
            style = TvCardLabelStyle,
            maxLines = 1,
        )
    }
}

@Immutable
internal data class TvHomeRowSpec(
    val row: HomeRow,
    val title: String,
    val rowState: RowState,
    val wide: Boolean = false,
)

internal class HomeFocusCommand(
    val row: HomeRow,
    val key: String?,
    private val index: Int,
    var input: Long,
    val drawer: Boolean,
    val token: Long?,
    val recovery: HomeFocusRescue?,
) {
    fun target(
        destination: HomeRow,
        state: RowState,
    ): TvHomeFocusTarget? =
        when (state) {
            RowState.Empty -> null
            RowState.Error -> TvHomeFocusTarget.RowSlot(destination, retry = true)
            RowState.Loading -> TvHomeFocusTarget.RowSlot(destination)
            is RowState.Content -> {
                val requested = key.takeIf { destination == row }
                if (requested == "slot:view-all") {
                    TvHomeFocusTarget.ViewAll(destination)
                } else {
                    val fallback = if (destination == row) index else 0
                    val itemIndex =
                        homeRestoreItemIndex(
                            state.items.map { it.id },
                            requested?.takeIf { it.startsWith("item:") }?.removePrefix("item:"),
                            fallback.coerceIn(0, state.items.lastIndex.coerceAtLeast(0)),
                        )
                    itemIndex?.let { TvHomeFocusTarget.Item(destination, state.items[it].id) }
                }
            }
        }
}

internal sealed interface TvHomeFocusTarget {
    val row: HomeRow
    val key: String
        get() =
            when (this) {
                is Item -> "item:$itemId"
                is ViewAll -> "slot:view-all"
                is RowSlot -> if (retry) "slot:retry" else "slot:loading"
            }

    data class Item(
        override val row: HomeRow,
        val itemId: String,
    ) : TvHomeFocusTarget

    data class ViewAll(
        override val row: HomeRow,
    ) : TvHomeFocusTarget

    data class RowSlot(
        override val row: HomeRow,
        val retry: Boolean = false,
    ) : TvHomeFocusTarget
}

internal fun shouldExpireHomeRestore(
    target: TvHomeFocusTarget?,
    focused: TvHomeFocusTarget,
    restoreConsumed: Boolean,
): Boolean = target == null || (restoreConsumed && target != focused)

internal fun homeRestoreItemIndex(
    itemIds: List<String>,
    targetItemId: String?,
    preferredIndex: Int,
): Int? {
    if (itemIds.isEmpty()) {
        return null
    }
    val exactIndex = targetItemId?.let(itemIds::indexOf) ?: -1
    return exactIndex.takeIf { index -> index >= 0 }
        ?: preferredIndex.takeIf { index -> index in itemIds.indices }
        ?: 0
}

internal fun homeLazySlotIndex(
    semanticIndex: Int,
    hasLeadingLoadingPlaceholder: Boolean,
): Int = semanticIndex + if (hasLeadingLoadingPlaceholder) 1 else 0
