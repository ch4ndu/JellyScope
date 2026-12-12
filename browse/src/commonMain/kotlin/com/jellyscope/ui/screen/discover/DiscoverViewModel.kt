// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.model.JellyfinImageType
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.LibraryFacet
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.MediaSuggestions
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.usecase.GetCollectionsUseCase
import com.jellyscope.core.domain.usecase.GetGenresUseCase
import com.jellyscope.core.domain.usecase.GetStudiosUseCase
import com.jellyscope.core.domain.usecase.GetSuggestionsUseCase
import com.jellyscope.core.domain.usecase.GetUpcomingEpisodesUseCase
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.toMediaCardUi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DiscoverViewModel(
    private val session: Session,
    private val getGenresUseCase: GetGenresUseCase,
    private val getStudiosUseCase: GetStudiosUseCase,
    private val getCollectionsUseCase: GetCollectionsUseCase,
    private val getSuggestionsUseCase: GetSuggestionsUseCase,
    private val getUpcomingEpisodesUseCase: GetUpcomingEpisodesUseCase,
    private val imageUrlBuilder: JellyfinImageUrlBuilder,
    private val parentId: String? = null,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    constructor(visit: DemoSession) :
        this(
            visit.presentationSession,
            GetGenresUseCase(visit.media),
            GetStudiosUseCase(visit.media),
            GetCollectionsUseCase(visit.media),
            GetSuggestionsUseCase(visit.media),
            GetUpcomingEpisodesUseCase(visit.media),
            JellyfinImageUrlBuilder(),
        )

    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state.asStateFlow()
    private val genres =
        SectionLoad(
            loading = DiscoverChange.Genres(DiscoverListState.Loading),
            error = DiscoverChange.Genres(DiscoverListState.Error()),
            fetch = { forceRefresh -> getGenresUseCase(parentId, forceRefresh) },
            onSuccess = { facets -> DiscoverChange.Genres(facets.toFacetState()) },
        )
    private val studios =
        SectionLoad(
            loading = DiscoverChange.Studios(DiscoverListState.Loading),
            error = DiscoverChange.Studios(DiscoverListState.Error()),
            fetch = { forceRefresh -> getStudiosUseCase(parentId, forceRefresh) },
            onSuccess = { facets -> DiscoverChange.Studios(facets.toFacetState()) },
        )
    private val collections =
        SectionLoad(
            loading = DiscoverChange.Collections(DiscoverListState.Loading),
            error = DiscoverChange.Collections(DiscoverListState.Error()),
            fetch = { forceRefresh -> getCollectionsUseCase(parentId, forceRefresh) },
            onSuccess = { items -> DiscoverChange.Collections(items.toMediaCardState()) },
        )
    private val suggestions =
        SectionLoad(
            loading = DiscoverChange.Suggestions(DiscoverSuggestionsState.Loading),
            error = DiscoverChange.Suggestions(DiscoverSuggestionsState.Error()),
            fetch = { forceRefresh -> getSuggestionsUseCase(forceRefresh) },
            onSuccess = { suggestions -> DiscoverChange.Suggestions(suggestions.toUiState()) },
        )
    private val upcoming =
        SectionLoad(
            loading = DiscoverChange.Upcoming(DiscoverListState.Loading),
            error = DiscoverChange.Upcoming(DiscoverListState.Error()),
            fetch = { forceRefresh -> getUpcomingEpisodesUseCase(forceRefresh) },
            onSuccess = { items -> DiscoverChange.Upcoming(items.toMediaCardState()) },
        )

    private fun reduce(change: DiscoverChange) {
        _state.update { current -> reduceDiscover(current, change) }
    }

    fun accept(intent: DiscoverIntent) {
        when (intent) {
            DiscoverIntent.Retry -> loadAll()
            DiscoverIntent.RefreshSilently -> loadAll(forceRefresh = true)
            DiscoverIntent.RetryGenres -> genres.load()
            DiscoverIntent.RetryStudios -> studios.load()
            DiscoverIntent.RetryCollections -> collections.load()
            DiscoverIntent.RetrySuggestions -> suggestions.load()
            DiscoverIntent.RetryUpcoming -> upcoming.load()
        }
    }

    init {
        loadAll()
    }

    private fun loadAll(forceRefresh: Boolean = false) {
        genres.load(forceRefresh)
        studios.load(forceRefresh)
        collections.load(forceRefresh)
        suggestions.load(forceRefresh)
        upcoming.load(forceRefresh)
    }

    private inner class SectionLoad<T>(
        private val loading: DiscoverChange,
        private val error: DiscoverChange,
        private val fetch: suspend (Boolean) -> Result<T>,
        private val onSuccess: (T) -> DiscoverChange,
    ) {
        private var isLoading = false
        private var refreshRequested = false

        fun load(forceRefresh: Boolean = false) {
            if (isLoading) {
                if (forceRefresh) refreshRequested = true
                return
            }
            isLoading = true
            refreshRequested = forceRefresh
            if (!forceRefresh) reduce(loading)
            viewModelScope.launch {
                try {
                    loadOnce(forceRefresh)
                    // The ordinary pass may have returned cached data. One fresh pass covers all overlapping resumes.
                    if (!forceRefresh && refreshRequested) loadOnce(forceRefresh = true)
                } finally {
                    isLoading = false
                }
            }
        }

        private suspend fun loadOnce(forceRefresh: Boolean) {
            val change =
                withContext(workDispatcher) {
                    val result = fetchWithRetry { fetch(forceRefresh) }
                    result.fold(
                        onSuccess = onSuccess,
                        onFailure = { if (forceRefresh) null else error },
                    )
                }
            change?.let(::reduce)
        }
    }

    // Discover fans out several requests at once on entry; a single transient
    // failure (a slow/blipped request) would otherwise strand the section on an
    // error the user must manually retry. Retry once after a short delay so a
    // blip self-heals; a persistent failure still surfaces the retryable error.
    private suspend fun <T> fetchWithRetry(block: suspend () -> Result<T>): Result<T> {
        val first = block()
        if (first.isSuccess) {
            return first
        }
        delay(DISCOVER_RETRY_DELAY_MS)
        return block()
    }

    private fun List<LibraryFacet>.toFacetState(): DiscoverListState<DiscoverFacetUi> {
        val items = map { facet -> facet.toUi() }
        return if (items.isEmpty()) {
            DiscoverListState.Empty
        } else {
            DiscoverListState.Content(items)
        }
    }

    private fun LibraryFacet.toUi(): DiscoverFacetUi =
        DiscoverFacetUi(
            id = id,
            name = name,
            imageUrl =
                id?.let { itemId ->
                    imageRefs.primaryTag?.let { tag ->
                        imageUrlBuilder.build(
                            serverUrl = session.serverUrl,
                            itemId = itemId,
                            type = JellyfinImageType.Primary,
                            tag = tag,
                            maxWidth = FACET_IMAGE_MAX_WIDTH,
                        )
                    }
                },
        )

    private fun List<MediaItem>.toMediaCardState(): DiscoverListState<MediaCardUi> {
        val items = map { item -> item.toMediaCardUi(session, imageUrlBuilder) }
        return if (items.isEmpty()) {
            DiscoverListState.Empty
        } else {
            DiscoverListState.Content(items)
        }
    }

    private fun MediaSuggestions.toUiState(): DiscoverSuggestionsState {
        val seed = seedItem?.toMediaCardUi(session, imageUrlBuilder)
        val cards = items.map { item -> item.toMediaCardUi(session, imageUrlBuilder) }
        return if (seed == null && cards.isEmpty()) {
            DiscoverSuggestionsState.Empty
        } else {
            DiscoverSuggestionsState.Content(
                seedItem = seed,
                items = cards,
            )
        }
    }
}

private const val FACET_IMAGE_MAX_WIDTH = 300
private const val DISCOVER_RETRY_DELAY_MS = 1200L
