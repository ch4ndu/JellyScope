// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.find

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.action.AddRecentSearchAction
import com.jellyscope.core.domain.action.ClearRecentSearchesAction
import com.jellyscope.core.domain.model.FindQuery
import com.jellyscope.core.domain.model.FindResults
import com.jellyscope.core.domain.model.JellyfinImageType
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.Person
import com.jellyscope.core.domain.model.RuntimeBucket
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.WatchedFilter
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.model.parseFindYear
import com.jellyscope.core.domain.usecase.FindPersonsUseCase
import com.jellyscope.core.domain.usecase.GetRecentSearchesUseCase
import com.jellyscope.core.domain.usecase.SearchLibraryUseCase
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.core.util.runCatchingCancellable
import com.jellyscope.ui.component.toMediaCardUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class FindViewModel(
    private val session: Session,
    private val searchLibraryUseCase: SearchLibraryUseCase,
    private val findPersonsUseCase: FindPersonsUseCase,
    private val imageUrlBuilder: JellyfinImageUrlBuilder,
    private val getRecentSearchesUseCase: GetRecentSearchesUseCase? = null,
    private val addRecentSearchAction: AddRecentSearchAction? = null,
    private val clearRecentSearchesAction: ClearRecentSearchesAction? = null,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    constructor(visit: DemoSession) :
        this(
            visit.presentationSession,
            SearchLibraryUseCase(visit.media),
            FindPersonsUseCase(visit.media),
            JellyfinImageUrlBuilder(),
        )

    private val _state = MutableStateFlow(FindUiState())
    val state: StateFlow<FindUiState> = _state.asStateFlow()

    // Retained work must never adopt a later login epoch for the same account.
    private val recentSearchOwner = addRecentSearchAction?.capture(session.accountIdentity())
    private val recentSearchWriteMutex = Mutex()
    private var debounceJob: Job? = null
    private var searchJob: Job? = null
    private var recentSearchesJob: Job? = null
    private var personSuggestionsRefreshJob: Job? = null
    private var recentSearchesGeneration = 0L
    private var publishedRecentSearchesGeneration = 0L
    private var inMemoryClearGeneration = 0
    private var personSuggestionsRefreshGeneration = 0
    private var requestSequence = 0L

    init {
        loadRecentSearches()
    }

    fun accept(intent: FindIntent) {
        when (intent) {
            is FindIntent.QueryChanged -> onQueryTextChanged(intent.text)
            FindIntent.ClearQuery -> clearQuery()
            is FindIntent.ToggleGenre -> toggleGenre(intent.name)
            is FindIntent.SelectRuntime -> selectRuntimeBucket(intent.bucket)
            is FindIntent.SelectWatchedFilter -> selectWatchedFilter(intent.filter)
            is FindIntent.SelectPerson -> selectPerson(intent.person)
            is FindIntent.SelectResultTab -> reduce(FindChange.ResultTabSelected(intent.tab))
            FindIntent.ClearRecentSearches -> clearRecentSearches()
            FindIntent.CommitRecentSearch -> commitRecentSearch()
            FindIntent.Retry -> retry()
            FindIntent.Refresh -> refreshSilently()
            is FindIntent.Submission -> accept(intent)
        }
    }

    fun accept(intent: FindIntent.Submission): FindRequestToken =
        when (intent) {
            FindIntent.SubmitSearch -> submitSearch()
            is FindIntent.SelectRecentSearch -> {
                selectRecentSearchState(intent.search)
                executeSearch(addRecent = intent.search)
            }
        }

    private fun reduce(change: FindChange) {
        _state.update { current -> reduceFind(current, change) }
    }

    private fun onQueryTextChanged(text: String) {
        cancelActiveSearch()
        cancelSuggestionRefresh()
        reduce(FindChange.QueryChanged(text))
        scheduleSearch()
    }

    private fun clearQuery() {
        debounceJob?.cancel()
        cancelActiveSearch()
        cancelSuggestionRefresh()
        reduce(FindChange.QueryCleared)
        searchIfActive()
    }

    private fun toggleGenre(genreName: String) {
        reduce(FindChange.GenreToggled(genreName))
        searchIfActive()
    }

    private fun selectRuntimeBucket(bucket: RuntimeBucket) {
        reduce(FindChange.RuntimeSelected(bucket))
        searchIfActive()
    }

    private fun selectWatchedFilter(filter: WatchedFilter) {
        reduce(FindChange.WatchedFilterSelected(filter))
        searchIfActive()
    }

    private fun selectPerson(person: PersonUi) {
        debounceJob?.cancel()
        cancelSuggestionRefresh()
        reduce(FindChange.PersonSelected(person))
        executeSearch(addRecent = person.name)
    }

    private fun selectRecentSearchState(search: String) {
        debounceJob?.cancel()
        cancelSuggestionRefresh()
        reduce(FindChange.RecentSearchSelected(search))
    }

    private fun clearRecentSearches() {
        val clearRecentSearches = clearRecentSearchesAction
        if (clearRecentSearches == null) {
            inMemoryClearGeneration += 1
            reduce(FindChange.RecentSearchesCleared)
            return
        }
        val clear = clearRecentSearches.admit(recentSearchOwner) ?: return
        viewModelScope
            .launch {
                val cleared =
                    try {
                        withContext(workDispatcher) { clearRecentSearches(clear) }
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Throwable) {
                        logRecentSearchFailure(DiagnosticOperation.ClearRecentSearches, exception)
                        false
                    }
                if (cleared) {
                    addRecentSearchAction?.publishIfCurrent(clear.revision) {
                        reduce(FindChange.RecentSearchesCleared)
                    }
                }
            }.invokeOnCompletion { clear.settle() }
    }

    private fun retry() {
        debounceJob?.cancel()
        executeSearch(addRecent = state.value.recentLabel())
    }

    private fun submitSearch(): FindRequestToken {
        debounceJob?.cancel()
        return executeSearch(addRecent = null)
    }

    private fun commitRecentSearch() {
        val recentLabel = state.value.recentLabel() ?: return
        enqueueRecentSearch(recentLabel, captureHistory())
    }

    // Tab re-entry refreshes ancillary search data only. It never cancels or
    // restarts the debounce/search jobs, so an active query and its results
    // remain untouched.
    private fun refreshSilently() {
        loadRecentSearches(keepExistingOnFailure = true)
        refreshPersonSuggestions()
    }

    private fun scheduleSearch() {
        debounceJob?.cancel()
        debounceJob =
            viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MILLIS)
                searchIfActive()
            }
    }

    private fun searchIfActive() {
        if (state.value.hasActiveFindQuery()) {
            executeSearch(addRecent = null)
        } else {
            cancelActiveSearch()
            reduce(FindChange.SearchInactive)
        }
    }

    private fun executeSearch(addRecent: String?): FindRequestToken {
        val queryState = state.value
        val requestToken = FindRequestToken(++requestSequence)
        if (!queryState.hasActiveFindQuery()) {
            cancelActiveSearch()
            reduce(FindChange.EmptySearchSubmitted(requestToken))
            return requestToken
        }
        val query = queryState.toFindQuery()
        val history = addRecent?.let { captureHistory() }

        searchJob?.cancel()
        reduce(FindChange.SearchStarted(requestToken))
        searchJob =
            viewModelScope.launch {
                val suggestions =
                    if (query.text.isNotBlank()) {
                        async(workDispatcher) {
                            runCatchingCancellable { findPersonsUseCase(query.text).getOrThrow() }
                                .getOrDefault(emptyList())
                                .map { person -> person.toUi() }
                        }
                    } else {
                        null
                    }
                val searchResult =
                    withContext(workDispatcher) {
                        runCatchingCancellable { searchLibraryUseCase(query).getOrThrow() }.map { it.toUi() }
                    }
                val mappedSuggestions = suggestions?.await().orEmpty()
                if (state.value.activeRequestToken != requestToken) return@launch

                searchResult.fold(
                    onSuccess = { results ->
                        reduce(FindChange.SearchSucceeded(requestToken, mappedSuggestions, results))
                        if (addRecent != null && history != null) enqueueRecentSearch(addRecent, history)
                    },
                    onFailure = {
                        reduce(FindChange.SearchFailed(requestToken, mappedSuggestions))
                    },
                )
            }
        return requestToken
    }

    private fun cancelActiveSearch() {
        searchJob?.cancel()
        searchJob = null
    }

    private fun loadRecentSearches(keepExistingOnFailure: Boolean = false) {
        val getRecentSearches = getRecentSearchesUseCase ?: return
        if (recentSearchesJob?.isActive == true) return
        val history = captureHistory()
        recentSearchesJob =
            viewModelScope.launch {
                if (addRecentSearchAction != null) {
                    val revision = history.revision ?: return@launch
                    if (!addRecentSearchAction.awaitClear(revision)) return@launch
                }
                val generation = ++recentSearchesGeneration
                val searches = readRecentSearches(getRecentSearches)
                if (searches != null || !keepExistingOnFailure) {
                    publishHistory(history, generation) {
                        reduce(FindChange.RecentSearchesLoaded(searches ?: emptyList()))
                    }
                }
            }
    }

    private fun cancelSuggestionRefresh() {
        personSuggestionsRefreshGeneration += 1
        personSuggestionsRefreshJob?.cancel()
        personSuggestionsRefreshJob = null
    }

    private fun refreshPersonSuggestions() {
        val queryText = _state.value.queryText.takeIf { text -> text.isNotBlank() } ?: return
        if (_state.value.selectedPerson != null || personSuggestionsRefreshJob?.isActive == true) return
        val generation = ++personSuggestionsRefreshGeneration
        personSuggestionsRefreshJob =
            viewModelScope.launch {
                // Silent-refresh invariant: a failed refresh keeps the cached
                // suggestions visible instead of blanking them.
                val suggestions =
                    withContext(workDispatcher) {
                        findPersonsUseCase(queryText).getOrNull()?.map { person -> person.toUi() }
                    } ?: return@launch
                if (generation == personSuggestionsRefreshGeneration) {
                    reduce(FindChange.SuggestionsRefreshed(queryText, suggestions))
                }
            }
    }

    private data class HistorySnapshot(
        val inMemoryClearGeneration: Int,
        val revision: AddRecentSearchAction.HistoryRevision?,
    )

    private fun captureHistory(): HistorySnapshot =
        HistorySnapshot(inMemoryClearGeneration, addRecentSearchAction?.revisionFor(recentSearchOwner))

    private fun publishHistory(
        history: HistorySnapshot,
        generation: Long,
        publish: () -> Unit,
    ): Boolean {
        if (history.inMemoryClearGeneration != inMemoryClearGeneration) return false
        if (generation < publishedRecentSearchesGeneration) return false
        val publishCurrent = {
            publishedRecentSearchesGeneration = generation
            publish()
        }
        val addRecentSearch = addRecentSearchAction
        if (addRecentSearch == null) {
            publishCurrent()
            return true
        }
        val revision = history.revision ?: return false
        return addRecentSearch.publishIfCurrent(revision, publishCurrent)
    }

    private data class RecentSearchPublication(
        val generation: Long,
        val change: FindChange.RecentSearchCommitted,
    )

    private fun enqueueRecentSearch(
        search: String,
        history: HistorySnapshot,
    ) {
        viewModelScope.launch {
            val recent = persistRecent(search, history) ?: return@launch
            publishHistory(history, recent.generation) {
                reduce(recent.change)
            }
        }
    }

    private fun publishRecentLabel(
        history: HistorySnapshot,
        change: FindChange.RecentSearchCommitted,
    ): Long? {
        val generation = recentSearchesGeneration + 1
        val published =
            publishHistory(history, generation) {
                recentSearchesGeneration = generation
                reduce(change)
            }
        return generation.takeIf { published }
    }

    private suspend fun persistRecent(
        search: String,
        history: HistorySnapshot,
    ): RecentSearchPublication? {
        val label = search.trim().takeIf { it.isNotBlank() } ?: return null
        val fallback = FindChange.RecentSearchCommitted(label, persisted = null)
        val addRecentSearch = addRecentSearchAction
        val getRecentSearches = getRecentSearchesUseCase
        if (addRecentSearch == null || getRecentSearches == null) {
            return RecentSearchPublication(++recentSearchesGeneration, fallback)
        }
        val revision = history.revision ?: return null
        // Keep each write and its label publication ordered across the return to Main.
        val generation =
            recentSearchWriteMutex.withLock {
                try {
                    if (!withContext(workDispatcher) { addRecentSearch(revision, label) }) return null
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Throwable) {
                    logRecentSearchFailure(DiagnosticOperation.AddRecentSearch, exception)
                    publishRecentLabel(history, fallback)
                    return null
                }
                publishRecentLabel(history, fallback) ?: return null
            }

        // A slow reread must let later writes proceed. Its generation still guards replacement.
        val searches = readRecentSearches(getRecentSearches) ?: return null
        return RecentSearchPublication(generation, fallback.copy(persisted = searches))
    }

    private suspend fun readRecentSearches(getRecentSearches: GetRecentSearchesUseCase): List<String>? =
        try {
            withContext(workDispatcher) { getRecentSearches(session.serverId, session.userId) }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Throwable) {
            logRecentSearchFailure(DiagnosticOperation.GetRecentSearches, exception)
            null
        }

    private fun FindUiState.hasActiveFindQuery(): Boolean =
        queryText.isNotBlank() ||
            selectedPerson != null ||
            selectedGenreNames.isNotEmpty() ||
            runtimeBucket != RuntimeBucket.Any ||
            watchedFilter != WatchedFilter.Any

    private fun FindUiState.toFindQuery(): FindQuery =
        FindQuery(
            text = if (selectedPerson == null) queryText else "",
            year = if (selectedPerson == null) parseFindYear(queryText) else null,
            genreNames = selectedGenreNames,
            personId = selectedPerson?.id,
            watchedFilter = watchedFilter,
            runtimeBucket = runtimeBucket,
        )

    private fun FindUiState.recentLabel(): String? =
        selectedPerson?.name
            ?: queryText.trim().takeIf { it.isNotBlank() }

    private fun FindResults.toUi(): FindResultsUi =
        FindResultsUi(
            movies = movies.map { item -> item.toMediaCardUi(session, imageUrlBuilder) },
            shows = shows.map { item -> item.toMediaCardUi(session, imageUrlBuilder) },
            episodes = episodes.map { item -> item.toMediaCardUi(session, imageUrlBuilder) },
        )

    private fun Person.toUi(): PersonUi =
        PersonUi(
            id = id,
            name = name,
            imageUrl =
                imageRefs.primaryTag?.let { tag ->
                    imageUrlBuilder.build(
                        serverUrl = session.serverUrl,
                        itemId = id,
                        type = JellyfinImageType.Primary,
                        tag = tag,
                        maxWidth = 120,
                    )
                },
        )
}

private const val SEARCH_DEBOUNCE_MILLIS = 400L

private val findHistoryLogger = diagnosticLogger(DiagnosticTag.MediaRepository)

private fun logRecentSearchFailure(
    operation: DiagnosticOperation,
    exception: Throwable,
) {
    findHistoryLogger.w {
        formatSafeFailureDiagnostic(
            stage = "find-recent-searches",
            event = "failed",
            operation = operation,
            throwable = exception,
        )
    }
}
