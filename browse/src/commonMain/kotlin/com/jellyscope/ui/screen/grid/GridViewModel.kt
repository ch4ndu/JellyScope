// SPDX-License-Identifier: MPL-2.0

@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.jellyscope.ui.screen.grid

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.action.SetGridSortAction
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.MediaRibbon
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.usecase.GetGridSortUseCase
import com.jellyscope.core.domain.usecase.GetRibbonItemsUseCase
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.core.util.runCatchingCancellable
import com.jellyscope.ui.component.toMediaCardUi
import com.jellyscope.ui.screen.home.HomeRow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicLong

class GridViewModel(
    private val session: Session,
    private val row: HomeRow,
    private val getRibbonItemsUseCase: GetRibbonItemsUseCase,
    private val imageUrlBuilder: JellyfinImageUrlBuilder,
    private val getGridSortUseCase: GetGridSortUseCase,
    private val setGridSortAction: SetGridSortAction,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = platformIoDispatcher(),
    private val visit: DemoSession? = null,
) : ViewModel() {
    constructor(visit: DemoSession, row: HomeRow) :
        this(
            visit.presentationSession,
            row,
            GetRibbonItemsUseCase(visit.media),
            JellyfinImageUrlBuilder(),
            GetGridSortUseCase(visit.browsePreferences.gridSort),
            SetGridSortAction(visit.browsePreferences.gridSort),
            visit = visit,
        )

    private val _state = MutableStateFlow<GridUiState>(GridUiState.Loading)
    val state: StateFlow<GridUiState> = _state.asStateFlow()

    // Persisted per server + row so the chosen sort survives app relaunch.
    private val sortKey = "${session.serverId}:${row.name}"

    // Two counters, deliberately. `generation` is bumped by BOTH setSort() and
    // load() and guards the state commit, because load() replaces the items a
    // sort derives from. `sortIntent` is bumped ONLY by setSort() and guards the
    // persisted value, because that records the user's choice and a reload does
    // not invalidate it — guarding the write on `generation` let any reload
    // racing a sort silently drop it.
    private val generation = AtomicLong(0L)
    private val sortIntent = AtomicLong(0L)

    // Serializes the persistence write. Without it the intent check and the write
    // are a check-then-act across dispatchers: an older coroutine can pass the
    // check, lose the thread to a newer sort that persists, then resume and
    // overwrite it with the older value.
    private val sortPersistenceMutex = Mutex()

    private var serverItems: List<MediaItem> = emptyList()
    private var loadJob: Job? = null
    private var currentSort =
        getGridSortUseCase(sortKey)
            ?.let { name -> GridSort.entries.firstOrNull { sort -> sort.name == name } }
            ?: GridSort.Default

    private fun reduce(change: GridChange) {
        _state.update { current -> reduceGrid(current, change, generation.load()) }
    }

    fun accept(intent: GridIntent) {
        when (intent) {
            GridIntent.Retry -> if ((_state.value as? GridUiState.Error)?.retryable == true) load()
            is GridIntent.SetSort -> setSort(intent.sort)
            GridIntent.BuildShuffleQueue -> {
                accept(GridIntent.BuildShuffleQueue)
            }
        }
    }

    init {
        if (visit == null) {
            load()
        } else {
            viewModelScope.launch {
                visit.favoriteIds.collect { load(keepContent = true) }
            }
        }
    }

    private fun setSort(sort: GridSort) {
        if (state.value !is GridUiState.Content) {
            return
        }
        val sortGeneration = generation.addAndFetch(1L)
        val intent = sortIntent.addAndFetch(1L)
        currentSort = sort
        viewModelScope.launch(ioDispatcher) {
            sortPersistenceMutex.withLock {
                // Re-checked INSIDE the mutex so the newest intent always writes
                // last; checking outside would let a descheduled older write win.
                if (sortIntent.load() == intent) {
                    runCatchingCancellable { setGridSortAction(sortKey, sort.name) }
                        .onFailure { failure ->
                            gridSortLogger.w {
                                formatSafeFailureDiagnostic(stage = "grid-sort-save", event = "failed", throwable = failure)
                            }
                        }
                }
            }
        }
        viewModelScope.launch {
            // Sorting + mapping up to 500 items is CPU work; keep it off the
            // main thread.
            val items =
                withContext(defaultDispatcher) {
                    serverItems.sortedForGrid(sort, visit?.addedOrder).map { item -> item.toMediaCardUi(session, imageUrlBuilder) }
                }
            reduce(GridChange.Sorted(sort, items, sortGeneration))
        }
    }

    fun accept(intent: GridIntent.BuildShuffleQueue): List<String> =
        if (visit ==
            null
        ) {
            serverItems.shuffled().map { it.id }
        } else {
            emptyList()
        }

    private fun load(keepContent: Boolean = false) {
        loadJob?.cancel()
        generation.addAndFetch(1L)
        val ribbon = row.toMediaRibbon()
        if (ribbon == null) {
            reduce(GridChange.Failed(retryable = false))
            return
        }

        if (!keepContent || state.value !is GridUiState.Content) reduce(GridChange.Loading)
        loadJob =
            viewModelScope.launch {
                getRibbonItemsUseCase(ribbon = ribbon).fold(
                    onSuccess = { items ->
                        serverItems = items
                        val sort = currentSort
                        val projection = generation.load()
                        val cards =
                            withContext(defaultDispatcher) {
                                items.sortedForGrid(sort, visit?.addedOrder).map { item ->
                                    item.toMediaCardUi(session, imageUrlBuilder)
                                }
                            }
                        if (generation.load() == projection) reduce(GridChange.Loaded(cards, sort, row))
                    },
                    onFailure = {
                        reduce(GridChange.Failed())
                    },
                )
            }
    }
}

private val gridSortLogger = diagnosticLogger(DiagnosticTag.MediaRepository)

internal fun HomeRow.toMediaRibbon(): MediaRibbon? =
    when (this) {
        HomeRow.ContinueWatching -> MediaRibbon.ContinueWatching
        HomeRow.Favorites -> MediaRibbon.Favorites
        HomeRow.NextUp -> MediaRibbon.NextUp
        HomeRow.RecentlyAdded -> MediaRibbon.RecentlyAdded
    }

internal fun List<MediaItem>.sortedForGrid(
    sort: GridSort,
    addedOrder: Map<String, Int>? = null,
): List<MediaItem> =
    when (sort) {
        GridSort.Default -> this
        GridSort.Title ->
            sortedWith(
                compareBy(String.CASE_INSENSITIVE_ORDER) { item -> item.name },
            )
        GridSort.DateAdded ->
            if (addedOrder ==
                null
            ) {
                sortedWith(nullsLastDescending { item -> item.dateCreated })
            } else {
                sortedBy { addedOrder[it.id] ?: Int.MAX_VALUE }
            }
        GridSort.ReleaseDate -> sortedWith(nullsLastDescending { item -> item.releaseYear() })
        GridSort.Runtime -> sortedWith(nullsLastDescending { item -> item.runtime })
    }

private fun MediaItem.releaseYear(): Int? =
    premiereDate
        ?.toString()
        ?.take(4)
        ?.toIntOrNull()
        ?: productionYear

private fun <T : Comparable<T>> nullsLastDescending(selector: (MediaItem) -> T?): Comparator<MediaItem> =
    Comparator { left, right ->
        val leftValue = selector(left)
        val rightValue = selector(right)
        when {
            leftValue == null && rightValue == null -> 0
            leftValue == null -> 1
            rightValue == null -> -1
            else -> rightValue.compareTo(leftValue)
        }
    }
