// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.jellyscope.core.domain.model.Session
import com.jellyscope.tv.ui.focus.TvFocusPath
import com.jellyscope.tv.ui.focus.TvFocusScopeNode
import com.jellyscope.tv.ui.focus.TvFocusTargetKind
import com.jellyscope.tv.ui.focus.rememberChildRequester
import com.jellyscope.tv.ui.focus.rememberTvFocusScopeNode
import com.jellyscope.tv.ui.focus.tvFocusScope
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.focus.rememberRestoreAwareBringIntoViewSpec
import com.jellyscope.ui.screen.find.FindResultTab
import com.jellyscope.ui.screen.find.FindUiState
import com.jellyscope.ui.screen.find.PersonUi
import com.jellyscope.ui.screen.find.findResultTabsInOrder
import com.jellyscope.ui.screen.find.hasActiveFindUi
import com.jellyscope.ui.theme.LocalJellyfinPalette
import com.jellyscope.ui.component.AdaptiveSpinner as TvSpinner
import com.jellyscope.ui.component.DetailBodyStyle as TvBodyStyle
import com.jellyscope.ui.component.DetailText as TvText
import com.jellyscope.ui.component.DetailTitleStyle as TvTitleStyle

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvFindChipSection(
    title: String,
    contentStartPadding: Dp,
    content: LazyListScope.() -> Unit,
) {
    val horizontalBringIntoViewSpec = rememberMarioBringIntoViewSpec()
    Column(verticalArrangement = Arrangement.spacedBy(TvDimens.findResultsHeaderGap)) {
        TvText(
            text = title,
            style = TvTitleStyle,
            maxLines = 1,
            modifier = Modifier.padding(start = contentStartPadding),
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalBringIntoViewSpec) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(TvDimens.browseControlsGap),
                contentPadding =
                    PaddingValues(
                        start = contentStartPadding + TvDimens.focusBorder,
                        top = TvDimens.focusBorder,
                        end = TvDimens.overscanHorizontal + TvDimens.rowGap,
                        bottom = TvDimens.focusBorder,
                    ),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun TvFindPersonSection(
    people: List<PersonUi>,
    contentStartPadding: Dp,
    onPersonSelected: (PersonUi) -> Unit,
) {
    TvFindChipSection(
        title = stringResource(R.string.tv_find_people),
        contentStartPadding = contentStartPadding,
    ) {
        items(
            items = people,
            key = { person -> person.id },
        ) { person ->
            TvFindChip(
                label = person.name,
                selected = false,
                onClick = { onPersonSelected(person) },
                modifier = Modifier.width(TvDimens.findPersonChipWidth),
            )
        }
    }
}

@Composable
private fun TvFindTabs(
    selected: FindResultTab,
    contentStartPadding: Dp,
    onResultTabSelected: (FindResultTab) -> Unit,
) {
    TvFindChipSection(
        title = stringResource(R.string.tv_find_results),
        contentStartPadding = contentStartPadding,
    ) {
        items(
            items = findResultTabsInOrder,
            key = { tab -> tab.name },
        ) { tab ->
            TvFindChip(
                label = findTabLabel(tab),
                selected = selected == tab,
                onClick = { onResultTabSelected(tab) },
            )
        }
    }
}

@Composable
private fun TvFindChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(percent = 50)
    val foreground =
        when {
            focused -> LocalJellyfinPalette.current.onFocusedLight
            selected -> LocalJellyfinPalette.current.cyan
            else -> LocalJellyfinPalette.current.textPrimary
        }

    Box(
        modifier =
            modifier
                .clip(shape)
                .background(if (focused) Color.White else LocalJellyfinPalette.current.surfaceRaised)
                .onFocusChanged { state -> focused = state.isFocused }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ).focusable()
                .semantics {
                    contentDescription = label
                    role = Role.Button
                }.padding(
                    horizontal = TvDimens.buttonHorizontalPadding,
                    vertical = TvDimens.buttonVerticalPadding,
                ),
        contentAlignment = Alignment.Center,
    ) {
        TvText(
            text = label,
            color = foreground,
            style = TvBodyStyle.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvFindResultRow(
    ribbon: FindRibbon,
    session: Session,
    targeted: Boolean,
    onCardFocused: (TvFocusPath) -> Unit,
    contentStartPadding: Dp,
    onItemSelected: (MediaCardUi) -> Unit,
    onItemPlayDirect: (MediaCardUi) -> Unit,
    onMediaFocused: (MediaCardUi) -> Unit,
) {
    val items = ribbon.items
    val rowScope = ribbon.scope
    val semanticKeys = remember(items) { items.map { item -> "item:${item.id}" } }
    val restoreAwareSpec = rememberRestoreAwareBringIntoViewSpec(rememberMarioBringIntoViewSpec(), targeted)
    Column(verticalArrangement = Arrangement.spacedBy(TvDimens.detailShelfTitleGap)) {
        TvText(
            text = findTabLabel(ribbon.tab),
            style = TvTitleStyle,
            maxLines = 1,
            modifier = Modifier.padding(start = contentStartPadding),
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides restoreAwareSpec) {
            LazyRow(
                state = ribbon.scroll,
                modifier =
                    Modifier
                        .focusProperties {
                            // A direct request already chose its child. Don't redirect to the remembered card.
                            if (targeted) onEnter = {}
                        }.tvFocusScope(rowScope) { semanticKeys },
                horizontalArrangement = Arrangement.spacedBy(TvDimens.itemGap),
                contentPadding =
                    PaddingValues(
                        start = contentStartPadding + TvDimens.focusBorder,
                        top = TvDimens.focusBorder,
                        end = TvDimens.overscanHorizontal + TvDimens.rowGap,
                        bottom = TvDimens.detailShelfBottomPadding,
                    ),
            ) {
                itemsIndexed(
                    items = items,
                    key = { _, item -> item.id },
                    contentType = { _, _ -> "find-result" },
                ) { index, item ->
                    val itemKey = semanticKeys[index]
                    val itemRequester = rowScope.rememberChildRequester(itemKey)
                    val onItemClick = remember(item, onItemSelected) { { onItemSelected(item) } }
                    val onItemPlay = remember(item, onItemPlayDirect) { { onItemPlayDirect(item) } }
                    TvMediaCard(
                        session = session,
                        item = item,
                        wide = false,
                        modifier = Modifier,
                        focusRequester = itemRequester,
                        onFocused = {
                            onCardFocused(rowScope.path(itemKey, TvFocusTargetKind.Item, index))
                            onMediaFocused(item)
                        },
                        onClick = onItemClick,
                        onPlayDirect = onItemPlay,
                    )
                }
            }
        }
    }
}

@Composable
private fun findTabLabel(tab: FindResultTab): String =
    when (tab) {
        FindResultTab.All -> stringResource(R.string.tv_find_tab_all)
        FindResultTab.Movies -> stringResource(R.string.tv_find_tab_movies)
        FindResultTab.Shows -> stringResource(R.string.tv_find_tab_shows)
        FindResultTab.Episodes -> stringResource(R.string.tv_find_tab_episodes)
    }

internal sealed interface FindSection {
    val key: String
}

private enum class FindBlock : FindSection {
    Recent,
    People,
    Loading,
    Error,
    Tabs,
    Empty,
    Prompt,
    ;

    override val key: String = name
}

internal class FindRibbon(
    val tab: FindResultTab,
    val items: List<MediaCardUi>,
    val scope: TvFocusScopeNode,
    val scroll: LazyListState,
) : FindSection {
    override val key: String = scope.scopeKey
}

@Composable
private fun rememberFindRibbon(
    tab: FindResultTab,
    items: List<MediaCardUi>,
): FindRibbon {
    val scope = rememberTvFocusScopeNode(listOf("find", "row:${tab.name.lowercase()}"))
    val scroll = rememberLazyListState()
    return remember(scope, items, scroll) { FindRibbon(tab, items, scope, scroll) }
}

@Composable
internal fun rememberFindSections(state: FindUiState): List<FindSection> {
    // Keep each horizontal position across vertical disposal and tab switches.
    val movies = rememberFindRibbon(FindResultTab.Movies, state.groupedResults.movies)
    val shows = rememberFindRibbon(FindResultTab.Shows, state.groupedResults.shows)
    val episodes = rememberFindRibbon(FindResultTab.Episodes, state.groupedResults.episodes)
    return remember(state, movies, shows, episodes) {
        buildList {
            if (state.queryText.isBlank() && state.recentSearches.isNotEmpty()) add(FindBlock.Recent)
            if (state.personSuggestions.isNotEmpty()) add(FindBlock.People)
            if (state.isSearching) add(FindBlock.Loading)
            if (state.error) add(FindBlock.Error)
            if (!state.groupedResults.isEmpty) {
                add(FindBlock.Tabs)
                for (row in listOf(movies, shows, episodes)) {
                    if (row.items.isNotEmpty() && (state.selectedResultTab == FindResultTab.All || state.selectedResultTab == row.tab)) {
                        add(row)
                    }
                }
            } else if (!state.isSearching && !state.error && state.hasActiveFindUi()) {
                add(FindBlock.Empty)
            } else if (state.queryText.isBlank() && state.recentSearches.isEmpty()) {
                add(FindBlock.Prompt)
            }
        }
    }
}

@Composable
internal fun TvFindResultsPane(
    session: Session,
    state: FindUiState,
    sections: List<FindSection>,
    scroll: LazyListState,
    target: FindRibbon?,
    contentStartPadding: Dp,
    onRecentSelected: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onPersonSelected: (PersonUi) -> Unit,
    onResultTabSelected: (FindResultTab) -> Unit,
    onRetry: () -> Unit,
    onItemSelected: (MediaCardUi) -> Unit,
    onItemPlayDirect: (MediaCardUi) -> Unit,
    onCardFocused: (TvFocusPath) -> Unit,
    onMediaFocused: (MediaCardUi) -> Unit,
) {
    val inset = Modifier.padding(start = contentStartPadding, end = TvDimens.overscanHorizontal)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(bottom = TvDimens.overscanVertical),
        verticalArrangement = Arrangement.spacedBy(TvDimens.rowGap),
    ) {
        items(sections, key = { it.key }, contentType = { if (it is FindRibbon) FindRibbon::class else it }) { section ->
            when (section) {
                FindBlock.Recent -> {
                    TvFindChipSection(stringResource(R.string.tv_find_recent_searches), contentStartPadding) {
                        items(state.recentSearches, key = { "find:history:query:$it" }) { search ->
                            TvFindChip(search, selected = false, onClick = { onRecentSelected(search) })
                        }
                        item(key = "find:history:control:clear") {
                            TvFindChip(
                                label = stringResource(R.string.tv_find_clear_recent_searches),
                                selected = false,
                                onClick = onClearRecentSearches,
                            )
                        }
                    }
                }
                FindBlock.People -> TvFindPersonSection(state.personSuggestions, contentStartPadding, onPersonSelected)
                FindBlock.Loading, FindBlock.Error -> {
                    Row(
                        modifier = inset,
                        horizontalArrangement = Arrangement.spacedBy(TvDimens.itemGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (section == FindBlock.Loading) {
                            TvSpinner(size = TvDimens.playerIconSize)
                            TvText(
                                text = stringResource(R.string.tv_find_loading),
                                color = LocalJellyfinPalette.current.textSecondary,
                            )
                        } else {
                            TvText(text = stringResource(R.string.tv_find_error), color = LocalJellyfinPalette.current.error)
                            TvButton(text = stringResource(R.string.tv_retry), onClick = onRetry)
                        }
                    }
                }
                FindBlock.Tabs -> TvFindTabs(state.selectedResultTab, contentStartPadding, onResultTabSelected)
                FindBlock.Empty, FindBlock.Prompt -> {
                    TvText(
                        text = stringResource(if (section == FindBlock.Empty) R.string.tv_find_empty else R.string.tv_find_prompt),
                        color = LocalJellyfinPalette.current.textSecondary,
                        modifier = inset,
                    )
                }
                is FindRibbon -> {
                    TvFindResultRow(
                        ribbon = section,
                        session = session,
                        targeted = section === target,
                        onCardFocused = onCardFocused,
                        contentStartPadding = contentStartPadding,
                        onItemSelected = onItemSelected,
                        onItemPlayDirect = onItemPlayDirect,
                        onMediaFocused = onMediaFocused,
                    )
                }
            }
        }
    }
}
