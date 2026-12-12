// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.jellyscope.core.domain.model.LibraryCollectionType
import com.jellyscope.core.domain.model.LibraryFilterSelection
import com.jellyscope.core.domain.model.LibrarySortBy
import com.jellyscope.core.domain.model.LibrarySortOrder
import com.jellyscope.core.domain.model.Session
import com.jellyscope.ui.component.AppTopBar
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.OnResumeEffect
import com.jellyscope.ui.component.appNavigationBarContentPadding
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.library_shuffle_empty
import com.jellyscope.ui.generated.resources.library_shuffle_unavailable
import com.jellyscope.ui.generated.resources.library_title
import com.jellyscope.ui.image.LocalDemoPresentation
import com.jellyscope.ui.image.browsePlayAction
import com.jellyscope.ui.image.demoViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun LibraryScreen(
    session: Session,
    parentId: String,
    title: String?,
    onBack: () -> Unit,
    onItemSelected: (MediaCardUi) -> Unit,
    onPlayItem: (String, Long) -> Unit,
    onShuffleQueue: (List<String>) -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    initialFilters: LibraryFilterSelection? = null,
    initialFilterLabel: String? = null,
    collectionType: LibraryCollectionType = LibraryCollectionType.Other,
    viewModel: LibraryBrowseViewModel =
        demoViewModel(parentId) { LibraryBrowseViewModel(it, parentId.takeIf(String::isNotBlank), collectionType) } ?: koinViewModel(
            parameters = { parametersOf(session, parentId.takeIf { id -> id.isNotBlank() }, collectionType) },
        ),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    OnResumeEffect { viewModel.accept(LibraryBrowseIntent.Refresh) }

    LaunchedEffect(viewModel, initialFilters) {
        initialFilters?.let { filters -> viewModel.accept(LibraryBrowseIntent.SetFilters(filters)) }
    }

    LibraryContent(
        session = session,
        title = title ?: initialFilterLabel ?: stringResource(Res.string.library_title),
        state = state,
        onBack = onBack,
        onRetry = { viewModel.accept(LibraryBrowseIntent.Retry) },
        onLoadMore = { viewModel.accept(LibraryBrowseIntent.LoadMore) },
        onSetSort = { sortBy, sortOrder -> viewModel.accept(LibraryBrowseIntent.SetSort(sortBy, sortOrder)) },
        onSetFilters = { viewModel.accept(LibraryBrowseIntent.SetFilters(it)) },
        onShuffleAll =
            rememberLibraryShuffleAction(
                viewModel = viewModel,
                filters = state.filters,
                onShuffleQueue = onShuffleQueue,
                onShuffleMessage = { snackbarHostState.showSnackbar(it) },
            ),
        onItemSelected = onItemSelected,
        onPlayItem = browsePlayAction(onPlayItem),
        onSettingsClick = onSettingsClick,
        modifier = modifier,
        snackbarHostState = snackbarHostState,
    )
}

/**
 * Binds shuffle to the resumed library view, which may leave before its ViewModel.
 * [isCurrent] checks selection changes that have not yet disposed the outgoing view.
 */
@Composable
fun rememberLibraryShuffleAction(
    viewModel: LibraryBrowseViewModel,
    filters: LibraryFilterSelection,
    onShuffleQueue: (List<String>) -> Unit,
    onShuffleMessage: suspend (String) -> Unit,
    isCurrent: () -> Boolean = { true },
    emptyMessage: String = stringResource(Res.string.library_shuffle_empty),
    unavailableMessage: String = stringResource(Res.string.library_shuffle_unavailable),
): () -> Unit {
    LocalDemoPresentation.current?.let { return it.unavailable }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentSelection by rememberUpdatedState(isCurrent)
    val currentOnEvent by rememberUpdatedState<suspend (LibraryBrowseEvent) -> Unit> { event ->
        when (event) {
            is LibraryBrowseEvent.LaunchShuffle -> onShuffleQueue(event.itemIds)
            LibraryBrowseEvent.ShuffleEmpty -> onShuffleMessage(emptyMessage)
            LibraryBrowseEvent.ShuffleUnavailable -> onShuffleMessage(unavailableMessage)
        }
    }

    LifecycleResumeEffect(viewModel) {
        onPauseOrDispose { viewModel.accept(LibraryBrowseIntent.CancelShuffle) }
    }
    // A filter change also dismisses any suspended snackbar for the previous selection.
    LaunchedEffect(viewModel, lifecycle, filters) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.events.collect { event ->
                if (currentSelection()) currentOnEvent(event)
            }
        }
    }
    return {
        if (lifecycle.currentState == Lifecycle.State.RESUMED && currentSelection()) {
            viewModel.accept(LibraryBrowseIntent.ShuffleAll)
        }
    }
}

@Composable
private fun LibraryContent(
    session: Session,
    title: String,
    state: LibraryBrowseUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onSetSort: (LibrarySortBy, LibrarySortOrder) -> Unit,
    onSetFilters: (LibraryFilterSelection) -> Unit,
    onShuffleAll: () -> Unit,
    onItemSelected: (MediaCardUi) -> Unit,
    onPlayItem: (String, Long) -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState,
) {
    var listMode by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val topBarContent: @Composable (@Composable RowScope.() -> Unit) -> Unit = { actions ->
        AppTopBar(
            title = title,
            visible = true,
            onBack = onBack,
            onSettingsClick = onSettingsClick,
            actions = actions,
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (listMode) {
            LibraryListModeContent(
                session = session,
                state = state,
                listState = listState,
                onRetry = onRetry,
                onLoadMore = onLoadMore,
                onSetSort = onSetSort,
                onSetFilters = onSetFilters,
                onShuffleAll = onShuffleAll,
                onToggleMode = { listMode = false },
                onItemSelected = onItemSelected,
                onPlayItem = onPlayItem,
                topBarContent = topBarContent,
                bottomContentPadding = appNavigationBarContentPadding(),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LibraryBrowseGridContent(
                session = session,
                state = state,
                gridState = gridState,
                onRetry = onRetry,
                onLoadMore = onLoadMore,
                onSetSort = onSetSort,
                onSetFilters = onSetFilters,
                onShuffleAll = onShuffleAll,
                onItemSelected = onItemSelected,
                onPlayItem = onPlayItem,
                trailingControls = {
                    LibraryViewModeButton(
                        listMode = false,
                        onToggleMode = { listMode = true },
                    )
                },
                topBarContent = topBarContent,
                bottomContentPadding = appNavigationBarContentPadding(),
                modifier = Modifier.fillMaxSize(),
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
        )
    }
}
