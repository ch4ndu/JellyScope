// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.detail

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.jellyscope.ui.component.DesktopScrollOrientation
import com.jellyscope.ui.component.DetailText
import com.jellyscope.ui.component.DetailTitleStyle
import com.jellyscope.ui.component.desktopScrollInput
import com.jellyscope.ui.focus.rememberRestoreAwareBringIntoViewSpec
import kotlinx.coroutines.flow.first

private val LocalRibbonVisible = staticCompositionLocalOf<(() -> Boolean)?> { null }

@Composable
internal fun <T> FocusableRibbon(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    horizontalBringIntoViewSpec: BringIntoViewSpec,
    modifier: Modifier = Modifier,
    rowListState: LazyListState = rememberLazyListState(),
    rowModifier: Modifier = Modifier,
    contentPadding: PaddingValues = detailShelfPadding(),
    focusRequester: FocusRequester? = null,
    focusContainer: DetailFocusContainer? = null,
    focusFallback: () -> List<Any> = { items.firstOrNull()?.let { item -> listOf(key(item)) } ?: emptyList() },
    itemContent: @Composable (item: T, focusModifier: Modifier) -> Unit,
) {
    val ownedFocusContainer = rememberDetailFocusContainer()
    val activeFocusContainer = focusContainer ?: ownedFocusContainer
    val restoreRequest = activeFocusContainer.restoreRequest()
    val dpadMode = isDetailDpadMode()
    val restoreAwareSpec =
        rememberRestoreAwareBringIntoViewSpec(
            horizontalBringIntoViewSpec,
            activeFocusContainer.restoreHandoffActive,
        )

    val ribbonVisible = LocalRibbonVisible.current
    LaunchedEffect(restoreRequest, items, rowListState, ribbonVisible) {
        val request = restoreRequest ?: return@LaunchedEffect
        if (items.isEmpty() || !dpadMode) return@LaunchedEffect
        // Lazy prefetch can compose the child before its outer slot is visible.
        if (ribbonVisible != null) {
            snapshotFlow(ribbonVisible).first { it }
            if (activeFocusContainer.restoreRequest() != request) return@LaunchedEffect
        }
        val semanticKeys = items.map { item -> key(item).toString() }
        activeFocusContainer.restoreFocus(
            request = request,
            semanticKeys = semanticKeys,
            lazySlotIndex = { it },
            revealCentered = { index ->
                rowListState.scrollToItem(index)
                val itemInfo = rowListState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                if (itemInfo != null) {
                    val viewportCenter =
                        (rowListState.layoutInfo.viewportStartOffset + rowListState.layoutInfo.viewportEndOffset) / 2
                    rowListState.scrollToItem(index, -(viewportCenter - itemInfo.size / 2))
                }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth().then(modifier),
        verticalArrangement = Arrangement.spacedBy(DetailDimens.detailShelfTitleGap),
    ) {
        DetailText(
            text = title,
            modifier = Modifier.padding(horizontal = detailHorizontalInset()),
            style = DetailTitleStyle,
        )
        DetailBringIntoViewProvider(restoreAwareSpec) {
            LazyRow(
                state = rowListState,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(rowModifier)
                        .detailFocusRequester(focusRequester)
                        .detailFocusContainer(activeFocusContainer, focusFallback)
                        .then(
                            if (isDetailDpadMode()) {
                                Modifier
                            } else {
                                Modifier.desktopScrollInput(rowListState, DesktopScrollOrientation.Horizontal)
                            },
                        ),
                horizontalArrangement = Arrangement.spacedBy(DetailDimens.itemGap),
                contentPadding = contentPadding,
            ) {
                itemsIndexed(
                    items = items,
                    key = { _, item -> key(item) },
                ) { semanticIndex, item ->
                    val focusModifier = Modifier.detailFocusChild(activeFocusContainer, key(item), semanticIndex)
                    itemContent(item, focusModifier)
                }
            }
        }
    }
}

@Composable
internal fun detailListPadding(
    listState: LazyListState,
    centerRibbons: Boolean,
): PaddingValues {
    val bottom = DetailDimens.overscanVertical + DetailDimens.rowGap
    val reserve =
        if (centerRibbons) {
            val height by remember(listState) { derivedStateOf { listState.layoutInfo.viewportSize.height } }
            with(LocalDensity.current) { height.toDp() / 2 }
        } else {
            bottom
        }
    return PaddingValues(
        top = DetailDimens.overscanVertical + DetailDimens.heroTopInset,
        bottom = maxOf(bottom, reserve),
    )
}

// The row's own restore effect cannot run until the outer list composes it.
@Composable
internal fun RevealRibbonOnRestore(
    listState: LazyListState,
    index: Int,
    focus: DetailFocusContainer,
) {
    val request = focus.restoreRequest() ?: return
    LaunchedEffect(listState, index, focus, request) {
        val layout =
            snapshotFlow { listState.layoutInfo }
                .first { it.totalItemsCount > index && it.viewportSize.height > 0 }
        if (layout.visibleItemsInfo.none { it.index == index } && focus.restoreRequest() == request) {
            listState.scrollToItem(index, -(layout.viewportStartOffset + layout.viewportEndOffset) / 2)
        }
    }
}

internal fun LazyListScope.ribbonItem(
    key: String,
    listState: LazyListState,
    index: Int,
    content: @Composable (Modifier) -> Unit,
) {
    item(key = key) {
        if (isDetailDpadMode()) {
            val visible = remember(listState, key) { { listState.layoutInfo.visibleItemsInfo.any { it.key == key } } }
            CompositionLocalProvider(LocalRibbonVisible provides visible) {
                content(centeredRibbonModifier(listState, index))
            }
        } else {
            content(Modifier)
        }
    }
}

@Composable
private fun centeredRibbonModifier(
    listState: LazyListState,
    index: Int,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    var measuredHeight by remember { mutableIntStateOf(0) }
    LaunchedEffect(listState, index, focused) {
        if (!focused) return@LaunchedEffect
        val height = snapshotFlow { measuredHeight }.first { it > 0 }
        val layout = listState.layoutInfo
        val offset = (height - layout.viewportStartOffset - layout.viewportEndOffset) / 2
        // For oversized ribbons, sacrifice the title before clipping the cards below it.
        listState.animateScrollToItem(index, maxOf(offset, height - layout.viewportEndOffset))
    }
    return Modifier
        .onSizeChanged { measuredHeight = it.height }
        .onFocusChanged { focused = it.hasFocus }
        .focusGroup()
}
