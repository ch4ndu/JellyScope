// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.usecase.GetContinueWatchingUseCase
import com.jellyscope.core.domain.usecase.GetFavoritesUseCase
import com.jellyscope.core.domain.usecase.GetNextUpUseCase
import com.jellyscope.core.domain.usecase.GetRecentlyAddedUseCase
import com.jellyscope.ui.component.toMediaCardUi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeViewModel(
    private val session: Session,
    private val getContinueWatchingUseCase: GetContinueWatchingUseCase,
    private val getNextUpUseCase: GetNextUpUseCase,
    private val getRecentlyAddedUseCase: GetRecentlyAddedUseCase,
    private val getFavoritesUseCase: GetFavoritesUseCase,
    private val imageUrlBuilder: JellyfinImageUrlBuilder,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val visit: DemoSession? = null,
) : ViewModel() {
    constructor(visit: DemoSession) :
        this(
            visit.presentationSession,
            GetContinueWatchingUseCase(visit.media),
            GetNextUpUseCase(visit.media),
            GetRecentlyAddedUseCase(visit.media),
            GetFavoritesUseCase(visit.media),
            JellyfinImageUrlBuilder(),
            visit = visit,
        )

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()
    private val rowGenerations = HomeRow.entries.associateWith { 0 }.toMutableMap()
    private val silentLoads = mutableMapOf<HomeRow, Job>()

    fun accept(intent: HomeIntent) {
        when (intent) {
            HomeIntent.Refresh -> refresh()
            HomeIntent.RefreshSilently -> refreshSilently()
            is HomeIntent.Retry -> retry(intent.row)
        }
    }

    init {
        refresh()
    }

    private fun refresh() {
        silentLoads.values.forEach { it.cancel() }
        silentLoads.clear()
        reduce(HomeChange.Reset)
        for (row in HomeRow.entries) {
            val generation = nextRowGeneration(row)
            viewModelScope.launch {
                loadRow(row, keepContentOnError = false, generation = generation)
            }
        }
    }

    private fun refreshSilently() {
        for (row in HomeRow.entries) {
            if (_state.value.rowState(row) == RowState.Loading) continue
            // Invalidate immediately. The active load drains only the latest pending generation.
            var generation = nextRowGeneration(row)
            if (silentLoads[row]?.isActive == true) continue
            val job =
                viewModelScope.launch(start = CoroutineStart.LAZY) {
                    while (isActive) {
                        loadRow(row, keepContentOnError = true, generation = generation)
                        val latest = rowGenerations.getValue(row)
                        if (generation == latest) break
                        generation = latest
                    }
                }
            silentLoads[row] = job
            job.start()
        }
    }

    private fun retry(row: HomeRow) {
        silentLoads.remove(row)?.cancel()
        val generation = nextRowGeneration(row)
        updateRow(row, RowState.Loading, generation)
        viewModelScope.launch {
            loadRow(row, keepContentOnError = false, generation = generation)
        }
    }

    private suspend fun loadRow(
        row: HomeRow,
        keepContentOnError: Boolean,
        generation: Int,
    ) {
        when (row) {
            HomeRow.ContinueWatching -> loadMedia(row, keepContentOnError, generation) { getContinueWatchingUseCase() }
            HomeRow.NextUp ->
                loadMedia(row, keepContentOnError, generation) {
                    getNextUpUseCase(includeResumable = false)
                }
            HomeRow.RecentlyAdded -> loadMedia(row, keepContentOnError, generation) { getRecentlyAddedUseCase() }
            HomeRow.Favorites -> loadMedia(row, keepContentOnError, generation) { getFavoritesUseCase() }
        }
    }

    private suspend fun loadMedia(
        row: HomeRow,
        keepContentOnError: Boolean = false,
        generation: Int,
        loader: suspend () -> Result<List<MediaItem>>,
    ) {
        loader().fold(
            onSuccess = { items ->
                if (rowGenerations[row] != generation) return
                val change =
                    withContext(workDispatcher) {
                        val featured =
                            if (row == HomeRow.RecentlyAdded) visit?.featuredItems(HOME_FEATURED_ITEM_LIMIT)?.toRowState() else null
                        HomeChange.RowUpdated(row, items.toRowState(), generation, featured)
                    }
                reduce(change)
            },
            onFailure = {
                if (!keepContentOnError) {
                    updateRow(row, RowState.Error, generation)
                }
            },
        )
    }

    private fun nextRowGeneration(row: HomeRow): Int {
        val next = (rowGenerations[row] ?: 0) + 1
        rowGenerations[row] = next
        return next
    }

    private fun updateRow(
        row: HomeRow,
        rowState: RowState,
        generation: Int,
    ) {
        reduce(HomeChange.RowUpdated(row, rowState, generation))
    }

    private fun reduce(change: HomeChange) {
        _state.update { current -> reduceHome(current, change, rowGenerations) }
    }

    private fun List<MediaItem>.toRowState(): RowState =
        if (isEmpty()) {
            RowState.Empty
        } else {
            RowState.Content(map { it.toMediaCardUi(session, imageUrlBuilder) })
        }
}
