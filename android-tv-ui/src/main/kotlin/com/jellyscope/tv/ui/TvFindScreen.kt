// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jellyscope.core.domain.model.Session
import com.jellyscope.tv.tvRouteViewModel
import com.jellyscope.tv.ui.focus.LocalTvFocusCoordinator
import com.jellyscope.tv.ui.focus.TvFocusPath
import com.jellyscope.tv.ui.focus.TvFocusTargetKind
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.OnResumeEffect
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.find.FindIntent
import com.jellyscope.ui.screen.find.FindRequestToken
import com.jellyscope.ui.screen.find.FindResultTab
import com.jellyscope.ui.screen.find.FindUiState
import com.jellyscope.ui.screen.find.FindViewModel
import com.jellyscope.ui.screen.find.PersonUi
import com.jellyscope.ui.screen.find.hasActiveFindUi
import org.koin.core.parameter.parametersOf

@Composable
internal fun TvFindScreen(
    session: Session,
    onBack: () -> Unit,
    onItemSelected: (MediaCardUi) -> Unit,
    onItemPlayDirect: (MediaCardUi) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FindViewModel =
        tvRouteViewModel(
            parameters = { parametersOf(session) },
            demo = { FindViewModel(it) },
        ),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    OnResumeEffect {
        viewModel.accept(FindIntent.Refresh)
    }

    TvFindContent(
        session = session,
        state = state,
        onBack = onBack,
        onQueryTextChanged = { viewModel.accept(FindIntent.QueryChanged(it)) },
        onClearQuery = { viewModel.accept(FindIntent.ClearQuery) },
        onRecentSelected = { viewModel.accept(FindIntent.SelectRecentSearch(it)) },
        onClearRecentSearches = { viewModel.accept(FindIntent.ClearRecentSearches) },
        onPersonSelected = { viewModel.accept(FindIntent.SelectPerson(it)) },
        onResultTabSelected = { viewModel.accept(FindIntent.SelectResultTab(it)) },
        onRetry = { viewModel.accept(FindIntent.Retry) },
        onSubmitSearch = { viewModel.accept(FindIntent.SubmitSearch) },
        onSearchCommitted = { viewModel.accept(FindIntent.CommitRecentSearch) },
        onItemSelected = onItemSelected,
        onItemPlayDirect = onItemPlayDirect,
        modifier = modifier,
    )
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun TvFindContent(
    session: Session,
    state: FindUiState,
    onBack: () -> Unit,
    onQueryTextChanged: (String) -> Unit,
    onClearQuery: () -> Unit,
    onRecentSelected: (String) -> FindRequestToken,
    onClearRecentSearches: () -> Unit,
    onPersonSelected: (PersonUi) -> Unit,
    onResultTabSelected: (FindResultTab) -> Unit,
    onRetry: () -> Unit,
    onSubmitSearch: () -> FindRequestToken,
    onSearchCommitted: () -> Unit,
    onItemSelected: (MediaCardUi) -> Unit,
    onItemPlayDirect: (MediaCardUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val heroEntry = "find:${state.completedRequestToken}:${state.selectedResultTab}"
    var focusedMedia by remember(session.serverId, session.userId, heroEntry, state.groupedResults) {
        mutableStateOf<MediaCardUi?>(null)
    }
    val hero = rememberTvBrowseHero(session, focusedMedia, TvHeroAmbientSurface.Find, heroEntry)
    // Loading and failure keep the previous cards. Only a successful replacement resets their positions.
    var lastSuccess by rememberSaveable { mutableStateOf<Long?>(null) }
    val resultGeneration = state.completedRequestToken?.value?.takeUnless { state.error } ?: lastSuccess
    SideEffect { lastSuccess = resultGeneration }
    val sections = key(resultGeneration) { rememberFindSections(state) }
    val resultScrollState = key(resultGeneration) { rememberLazyListState() }
    val ribbons = remember(sections) { sections.filterIsInstance<FindRibbon>() }
    val firstRibbon = ribbons.firstOrNull()
    val heroVisible = hero.enabled && firstRibbon != null
    val searchFieldRequester = remember { FocusRequester() }
    val hostedRailController = LocalTvHostedRailController.current
    val navigationVisible = hostedRailController.visible
    val hostedRailContentRegistrationKey = remember { hostedRailController.contentRegistrationKey }
    val verticalBringIntoViewSpec = rememberRowAwareMarioBringIntoViewSpec()
    var submission by remember { mutableStateOf<FindSubmission?>(null) }
    var searchFieldEditing by remember { mutableStateOf(false) }
    val railHasFocus = hostedRailController.railHasFocus
    val contentStartPadding =
        if (hostedRailController.visible) {
            TvDimens.drawerContentStartPadding
        } else {
            TvDimens.overscanHorizontal
        }

    fun focusSearchField(): Boolean = searchFieldRequester.requestFocusSafely()

    val focusContent =
        remember(searchFieldRequester) {
            { searchFieldRequester.requestFocusSafely() }
        }

    LaunchedEffect(navigationVisible, hostedRailContentRegistrationKey, searchFieldRequester, focusContent) {
        if (navigationVisible) {
            hostedRailController.setContentRightFocusRequester(
                hostedRailContentRegistrationKey,
                searchFieldRequester,
            )
            hostedRailController.setContentRightFocusAction(
                hostedRailContentRegistrationKey,
                focusContent,
            )
        }
    }

    val coordinator = requireNotNull(LocalTvFocusCoordinator.current)
    val entry = remember(coordinator) { coordinator.activeRouteEntryId }
    val window = LocalWindowInfo.current

    fun ownsContent(): Boolean =
        coordinator.activeRouteEntryId == entry &&
            !coordinator.focusTrapActive &&
            window.isWindowFocused &&
            !hostedRailController.railHasFocus &&
            !hostedRailController.contentAutofocusSuppressed

    val active = ownsContent()
    val initialInput =
        remember {
            hostedRailController.inputGeneration.takeIf {
                coordinator.pendingRestore == null && !hostedRailController.contentAutofocusSuppressed
            }
        }
    var initial by remember { mutableStateOf(initialInput != null) }
    LaunchedEffect(active, initial) {
        if (!initial || !active) return@LaunchedEffect
        requestTvFocusWithRetry {
            !ownsContent() ||
                initialInput != hostedRailController.inputGeneration ||
                coordinator.pendingRestore != null ||
                submission != null ||
                focusSearchField()
        }
        initial = false
    }

    val request = submission
    val ready = coordinator.readyRestore?.takeIf { it.routeEntryId == entry && it.path.scopes.firstOrNull() == "find" }
    val restoreRibbon = ribbons.firstOrNull { it.scope.scopes == ready?.path?.scopes }
    val input = request?.let { hostedRailController.inputGeneration }
    LaunchedEffect(request, active, input, state.activeRequestToken, state.completedRequestToken, sections) {
        request ?: return@LaunchedEffect

        fun current(): Boolean =
            submission == request &&
                request.input == hostedRailController.inputGeneration &&
                coordinator.pendingRestore == null &&
                ownsContent()

        // The synchronous submission can precede collection of its SearchStarted state.
        val observed = state.activeRequestToken ?: state.completedRequestToken
        if (current() && (observed == null || observed.value < request.token.value || state.activeRequestToken == request.token)) {
            return@LaunchedEffect
        }
        if (current() && state.completedRequestToken == request.token && !state.error && firstRibbon != null) {
            firstRibbon.focusCard(resultScrollState, sections.indexOf(firstRibbon), null, ::current)
        }
        if (submission == request) submission = null
    }

    // A replacement keeps the old shelves visible, including during the debounce interval.
    val terminal =
        !state.isSearching && (state.completedRequestToken != null || (!state.hasActiveFindUi() && state.groupedResults.isEmpty))
    LaunchedEffect(ready, active, terminal, sections) {
        if (ready == null || !active || !terminal) return@LaunchedEffect

        fun current(): Boolean = ownsContent() && coordinator.readyRestore?.token == ready.token

        val focused =
            if (restoreRibbon != null) {
                restoreRibbon.focusCard(resultScrollState, sections.indexOf(restoreRibbon), ready.path, ::current)
            } else if (requestTvFocusWithRetry { !current() || focusSearchField() } && current()) {
                TvFocusPath(listOf("find"), TvFocusTargetKind.Action, "search")
            } else {
                null
            }
        // Automatic child acceptance also matches the old ordinal, even if the exact key moved.
        if (focused != null && current()) coordinator.resolveRestore(ready.token, focused)
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .tvHomeAmbientBackground(hero.ambient.presentation, overlay = true, enabled = heroVisible)
                .onPreviewKeyEvent { event ->
                    event.type == KeyEventType.KeyDown &&
                        event.key == Key.Back &&
                        run {
                            if (searchFieldEditing) {
                                false
                            } else if (!railHasFocus) {
                                if (!hostedRailController.requestRailFocus()) {
                                    onBack()
                                }
                                true
                            } else {
                                false
                            }
                        }
                },
    ) {
        if (heroVisible) {
            TvHeroBackdrop(
                session,
                hero.item,
                Modifier.align(androidx.compose.ui.Alignment.TopEnd),
                onArtworkLoaded = hero.ambient.onArtworkLoaded,
            )
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(TvDimens.rowGap),
        ) {
            TvFindHeader(
                queryText = state.queryText,
                onQueryTextChanged = { text ->
                    submission = null
                    onQueryTextChanged(text)
                },
                onClearQuery = {
                    submission = null
                    focusSearchField()
                    onClearQuery()
                },
                searchFieldRequester = searchFieldRequester,
                onSearchFieldEditingChange = { editing -> searchFieldEditing = editing },
                onImeSearch = {
                    submission = FindSubmission(onSubmitSearch(), hostedRailController.inputGeneration)
                },
                onEditingCommitted = onSearchCommitted,
                modifier =
                    Modifier.padding(
                        start = contentStartPadding,
                        top = TvDimens.overscanVertical,
                        end = TvDimens.overscanHorizontal,
                    ),
            )
            if (heroVisible) {
                TvLibraryGridHero(
                    session,
                    hero.item,
                    contentStartPadding = contentStartPadding,
                    showBackdrop = false,
                    reserveGridViewport = true,
                )
            }
            CompositionLocalProvider(LocalBringIntoViewSpec provides verticalBringIntoViewSpec) {
                TvFindResultsPane(
                    session = session,
                    state = state,
                    sections = sections,
                    scroll = resultScrollState,
                    target = restoreRibbon ?: firstRibbon?.takeIf { request != null && state.completedRequestToken == request.token },
                    onCardFocused = { path ->
                        if (coordinator.activeRouteEntryId == entry && coordinator.pendingRestore == null) {
                            coordinator.recordFocused(path)
                        }
                    },
                    contentStartPadding = contentStartPadding,
                    onRecentSelected = { search ->
                        focusSearchField()
                        submission = FindSubmission(onRecentSelected(search), hostedRailController.inputGeneration)
                    },
                    onClearRecentSearches = {
                        submission = null
                        focusSearchField()
                        onClearRecentSearches()
                    },
                    onPersonSelected = { person ->
                        submission = null
                        onPersonSelected(person)
                    },
                    onResultTabSelected = { tab ->
                        submission = null
                        onResultTabSelected(tab)
                    },
                    onRetry = {
                        submission = null
                        onRetry()
                    },
                    onItemSelected = onItemSelected,
                    onItemPlayDirect = onItemPlayDirect,
                    onMediaFocused = { focusedMedia = it },
                )
            }
        }
    }
}

private data class FindSubmission(
    val token: FindRequestToken,
    val input: Long,
)

private suspend fun FindRibbon.focusCard(
    vertical: LazyListState,
    sectionIndex: Int,
    saved: TvFocusPath?,
    current: () -> Boolean,
): TvFocusPath? {
    val index =
        if (saved == null) {
            0
        } else {
            val exact = items.indexOfFirst { "item:${it.id}" == saved.targetKey }
            if (exact >= 0) exact else saved.fallbackIndex.coerceIn(items.indices)
        }
    val itemKey = "item:${items[index].id}"
    val path = scope.path(itemKey, TvFocusTargetKind.Item, index)
    if (!current()) return null
    if (vertical.layoutInfo.visibleItemsInfo.none { it.key == key }) {
        vertical.scrollToItem(sectionIndex)
    }
    if (!current()) return null
    val attached = saved?.let { scope.requestChild(itemKey) }
    if (attached == true) return path
    if (attached == null) {
        scroll.scrollToItem(index)
        if (!current()) return null
        if (saved != null) {
            val layout = scroll.layoutInfo
            val card = layout.visibleItemsInfo.firstOrNull { it.index == index }
            if (card != null) {
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                scroll.scrollToItem(index, card.size / 2 - center)
            }
        }
    }
    val focused = requestTvFocusWithRetry { !current() || scope.requestChild(itemKey) == true }
    return path.takeIf { focused && current() }
}
