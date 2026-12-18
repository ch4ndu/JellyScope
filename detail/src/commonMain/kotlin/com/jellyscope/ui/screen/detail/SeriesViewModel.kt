// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.action.SetItemFavoriteAction
import com.jellyscope.core.domain.action.SetItemPlayedAction
import com.jellyscope.core.domain.model.JellyfinImageType
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.MediaItemDetail
import com.jellyscope.core.domain.model.MediaPerson
import com.jellyscope.core.domain.model.PlaybackPreferences
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.playback.PlaybackLaunchContext
import com.jellyscope.core.domain.playback.PlaybackLaunchReadOutcome
import com.jellyscope.core.domain.playback.ResumeDecision
import com.jellyscope.core.domain.playback.SubtitleSelectionIntent
import com.jellyscope.core.domain.playback.resumeDecision
import com.jellyscope.core.domain.usecase.GetItemDetailUseCase
import com.jellyscope.core.domain.usecase.GetNextUpUseCase
import com.jellyscope.core.domain.usecase.GetPlaybackLaunchContextUseCase
import com.jellyscope.core.domain.usecase.GetPlaybackSelectionsUseCase
import com.jellyscope.core.domain.usecase.GetRelatedItemsUseCase
import com.jellyscope.core.domain.usecase.GetSeasonEpisodesUseCase
import com.jellyscope.core.domain.usecase.GetSeriesSeasonsUseCase
import com.jellyscope.core.domain.usecase.GetSubtitleSelectionsUseCase
import com.jellyscope.core.domain.usecase.ObservePlaybackStopSettlementUseCase
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.core.util.runCatchingCancellable
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.toMediaCardUi
import com.jellyscope.ui.screen.player.PlaybackSelection
import com.jellyscope.ui.screen.player.PlaybackSelectionMemory
import com.jellyscope.ui.screen.player.PlaybackSelectionSnapshot
import com.jellyscope.ui.screen.player.resolveRememberedSelection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class SeriesEpisodeProjectionRequest(
    val seasonId: String,
    val mediaSourceSelectionGenerations: Map<String, Long>,
    val episodeMutationRevision: Long,
)

private data class EpisodeMutation<T>(
    val revision: Long,
    val value: T,
    val pending: Boolean,
) {
    fun appliesTo(request: SeriesEpisodeProjectionRequest): Boolean = pending || revision > request.episodeMutationRevision
}

class SeriesViewModel(
    private val session: Session,
    private val seriesId: String,
    private val getItemDetailUseCase: GetItemDetailUseCase,
    private val getRelatedItemsUseCase: GetRelatedItemsUseCase,
    private val getNextUpUseCase: GetNextUpUseCase,
    private val getSeriesSeasonsUseCase: GetSeriesSeasonsUseCase,
    private val getSeasonEpisodesUseCase: GetSeasonEpisodesUseCase,
    private val observePlaybackStopSettlementUseCase: ObservePlaybackStopSettlementUseCase?,
    private val setItemFavoriteAction: SetItemFavoriteAction,
    private val setItemPlayedAction: SetItemPlayedAction?,
    private val imageUrlBuilder: JellyfinImageUrlBuilder,
    private val playbackSelectionMemory: PlaybackSelectionMemory,
    private val getPlaybackLaunchContextUseCase: GetPlaybackLaunchContextUseCase,
    private val getSubtitleSelectionsUseCase: GetSubtitleSelectionsUseCase? = null,
    private val getPlaybackSelectionsUseCase: GetPlaybackSelectionsUseCase? = null,
    private val formatterStringsProvider: suspend () -> DetailFormatterStrings = { detailFormatterStrings() },
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    constructor(visit: DemoSession, seriesId: String) :
        this(
            session = visit.presentationSession,
            seriesId = seriesId,
            getItemDetailUseCase = GetItemDetailUseCase(visit.media),
            getRelatedItemsUseCase = GetRelatedItemsUseCase(visit.media),
            getNextUpUseCase = GetNextUpUseCase(visit.media),
            getSeriesSeasonsUseCase = GetSeriesSeasonsUseCase(visit.media),
            getSeasonEpisodesUseCase = GetSeasonEpisodesUseCase(visit.media),
            observePlaybackStopSettlementUseCase = null,
            setItemFavoriteAction = SetItemFavoriteAction(visit.media),
            setItemPlayedAction = null,
            imageUrlBuilder = JellyfinImageUrlBuilder(),
            playbackSelectionMemory = PlaybackSelectionMemory(),
            getPlaybackLaunchContextUseCase = GetPlaybackLaunchContextUseCase(),
        )

    private val episodeCache = mutableMapOf<String, List<EpisodeUi>>()
    private val episodeCacheLocationsByItemId = mutableMapOf<String, MutableSet<String>>()
    private val selectedMediaSourceIdsByEpisode = mutableMapOf<String, String>()
    private val mediaSourceSelectionGenerations = mutableMapOf<String, Long>()
    private val mediaSourceSelectionJobs = mutableMapOf<String, Job>()
    private val mutationOwner = session.accountIdentity()
    private val watchedMutations = mutableMapOf<String, EpisodeMutation<EpisodeWatchedPresentation>>()
    private val favoriteMutations = mutableMapOf<String, EpisodeMutation<Boolean>>()
    private var episodeMutationRevision = 0L
    private val _state = MutableStateFlow<SeriesUiState>(SeriesUiState.Loading)
    val state: StateFlow<SeriesUiState> = _state.asStateFlow()
    private val _focusedEpisodeId = MutableStateFlow<String?>(null)
    val focusedEpisodeId: StateFlow<String?> = _focusedEpisodeId.asStateFlow()
    private val displayedEpisodeIds =
        state
            .map { state ->
                ((state as? SeriesUiState.Content)?.content?.episodesState as? SeasonEpisodesUiState.Content)
                    ?.episodes
            }.distinctUntilChanged { previous, current -> previous === current }
            .map { episodes -> episodes?.mapTo(mutableSetOf()) { it.itemId }.orEmpty() }
            .distinctUntilChanged()
    private var highestObservedSettlementSequence = 0L
    private var highestRequestedSettlementSequence = 0L
    private var activeEpisodeProjection: SeriesEpisodeProjectionRequest? = null
    private var activeEpisodesLoadJob: Job? = null
    private var topLevelLoadGeneration = 0L
    private var seriesLoadJob: Job? = null

    // Series and Season share the same read across navigation, including silent refreshes.
    internal val canRefreshEpisodesOnEntry: Boolean
        get() {
            val content = (_state.value as? SeriesUiState.Content)?.content ?: return false
            return content.selectedSeasonId != null &&
                content.episodesState != SeasonEpisodesUiState.Loading &&
                activeEpisodeProjection == null
        }

    private fun reduce(change: SeriesChange) {
        _state.update { current -> reduceSeries(current, change) }
    }

    fun accept(intent: SeriesIntent) {
        when (intent) {
            SeriesIntent.Retry -> retry()
            SeriesIntent.RetryEpisodes -> retryEpisodes()
            SeriesIntent.Refresh -> refresh()
            is SeriesIntent.SelectSeason -> selectSeason(intent.seasonId)
            is SeriesIntent.FocusEpisode -> focusEpisode(intent.itemId)
            is SeriesIntent.SelectEpisodeMediaVersion -> selectEpisodeMediaVersion(intent.itemId, intent.mediaSourceId)
            SeriesIntent.ToggleFocusedEpisodeWatched -> toggleFocusedEpisodeWatched()
            SeriesIntent.ToggleSeriesFavorite -> toggleSeriesFavorite()
            SeriesIntent.ToggleFavorite -> toggleFavorite()
            SeriesIntent.ToggleFocusedEpisodeFavorite -> toggleFocusedEpisodeFavorite()
        }
    }

    init {
        observePlaybackStopSettlements()
        load()
    }

    private fun retry() {
        load()
    }

    private fun retryEpisodes() {
        val content = (_state.value as? SeriesUiState.Content)?.content ?: return
        val seasonId = content.selectedSeasonId ?: return
        if (content.episodesState == SeasonEpisodesUiState.Error) {
            updateEpisodesState(seasonId, SeasonEpisodesUiState.Loading)
        }
        loadEpisodesForSeason(seasonId, content.seasonIndexFor(seasonId))
    }

    private fun refresh() {
        val content = (_state.value as? SeriesUiState.Content)?.content ?: return
        val seasonId = content.selectedSeasonId ?: return
        // Navigation can select the season before its destination resumes.
        if (content.episodesState == SeasonEpisodesUiState.Loading && activeEpisodeProjection?.seasonId == seasonId) return
        removeCachedSeason(seasonId)
        loadEpisodesForSeason(seasonId, content.seasonIndexFor(seasonId))
    }

    private fun observePlaybackStopSettlements() {
        if (observePlaybackStopSettlementUseCase == null) return
        viewModelScope.launch {
            combine(
                observePlaybackStopSettlementUseCase(session.serverId, session.userId),
                displayedEpisodeIds,
            ) { settlements, displayedIds ->
                settlements.filter { settlement -> settlement.key.itemId in displayedIds }
            }.flowOn(workDispatcher).collect { settlements ->
                settlements.forEach { settlement -> recordStopSettlement(settlement.sequence) }
            }
        }
    }

    private fun recordStopSettlement(sequence: Long) {
        if (sequence <= highestObservedSettlementSequence) {
            return
        }
        highestObservedSettlementSequence = sequence
        refreshAfterStopSettlement()
    }

    private fun refreshAfterStopSettlement() {
        if (highestRequestedSettlementSequence >= highestObservedSettlementSequence || activeEpisodeProjection != null) return
        val content = (_state.value as? SeriesUiState.Content)?.content ?: return
        if (content.episodesState is SeasonEpisodesUiState.Content) refresh()
    }

    private fun selectSeason(seasonId: String) {
        val content = (_state.value as? SeriesUiState.Content)?.content ?: return
        if (content.selectedSeasonId == seasonId) {
            return
        }

        cancelEpisodeProjection()
        val cached = episodeCache[seasonId]
        if (cached != null) {
            updateEpisodesState(seasonId, cached.toEpisodesState())
        } else {
            updateEpisodesState(seasonId, SeasonEpisodesUiState.Loading)
            loadEpisodesForSeason(seasonId, content.seasonIndexFor(seasonId))
        }
    }

    private fun focusEpisode(itemId: String) {
        val content = (_state.value as? SeriesUiState.Content)?.content ?: return
        val episodes = (content.episodesState as? SeasonEpisodesUiState.Content)?.episodes ?: return
        if (episodes.none { candidate -> candidate.itemId == itemId }) {
            return
        }
        _focusedEpisodeId.value = itemId
    }

    private fun selectEpisodeMediaVersion(
        itemId: String,
        mediaSourceId: String,
    ) {
        val episode = episodeForSelection(itemId) ?: return
        if (episode.versions.none { version -> version.id == mediaSourceId }) {
            return
        }

        selectedMediaSourceIdsByEpisode[itemId] = mediaSourceId
        val generation = (mediaSourceSelectionGenerations[itemId] ?: 0L) + 1L
        mediaSourceSelectionGenerations[itemId] = generation
        mediaSourceSelectionJobs.remove(itemId)?.cancel()
        if (episode.selectedMediaSourceId == mediaSourceId) {
            return
        }
        mediaSourceSelectionJobs[itemId] =
            viewModelScope.launch {
                val launchContext =
                    withContext(workDispatcher) {
                        getPlaybackLaunchContextUseCase(session, itemId, mediaSourceId)
                    }
                val rememberedSelection = rememberedSelectionFor(itemId, mediaSourceId, launchContext)
                val currentEpisode = episodeForSelection(itemId) ?: return@launch
                val currentVersion =
                    currentEpisode.versions.firstOrNull { version -> version.id == mediaSourceId }
                        ?: return@launch
                if (mediaSourceSelectionGenerations[itemId] != generation ||
                    selectedMediaSourceIdsByEpisode[itemId] != mediaSourceId
                ) {
                    return@launch
                }
                val selectedEpisode =
                    currentEpisode.withSelectedMediaVersion(
                        currentVersion.resolveLaunchDefaults(
                            playbackPreferences = launchContext.playbackPreferences,
                            rememberedSelection = rememberedSelection,
                            storedSubtitleSelection = launchContext.subtitleSelection,
                        ),
                    )
                applyEpisodeSourceProjection(selectedEpisode)
            }
    }

    private fun rememberedSelectionFor(
        itemId: String,
        mediaSourceId: String,
        launchContext: PlaybackLaunchContext,
    ): PlaybackSelection? =
        resolveRememberedSelection(
            durable = launchContext.playbackSelection,
            sourceMemory =
                playbackSelectionMemory.sourceSelectionFor(
                    session.accountIdentity(),
                    itemId,
                    mediaSourceId,
                ),
            legacyItemMemory = playbackSelectionMemory.selectionFor(session.accountIdentity(), itemId),
            durableStoreAvailable = launchContext.playbackSelectionOutcome != PlaybackLaunchReadOutcome.Unavailable,
        )

    private fun episodeForSelection(itemId: String): EpisodeUi? {
        val content = (_state.value as? SeriesUiState.Content)?.content
        return (content?.episodesState as? SeasonEpisodesUiState.Content)
            ?.episodes
            ?.firstOrNull { episode -> episode.itemId == itemId }
            ?: content?.focusedEpisode?.takeIf { episode -> episode.itemId == itemId }
            ?: content?.nextUpEpisode?.takeIf { episode -> episode.itemId == itemId }
            ?: content?.seriesPlayEpisode?.takeIf { episode -> episode.itemId == itemId }
            ?: episodeCacheLocationsByItemId[itemId]
                .orEmpty()
                .asSequence()
                .mapNotNull { seasonId -> episodeCache[seasonId]?.firstOrNull { episode -> episode.itemId == itemId } }
                .firstOrNull()
    }

    private fun applyEpisodeSourceProjection(selectedEpisode: EpisodeUi) {
        episodeCacheLocationsByItemId[selectedEpisode.itemId].orEmpty().toList().forEach { cachedSeasonId ->
            val cachedEpisodes = episodeCache[cachedSeasonId] ?: return@forEach
            cacheSeasonEpisodes(
                cachedSeasonId,
                cachedEpisodes.map { episode ->
                    if (episode.itemId == selectedEpisode.itemId) {
                        episode.withSourceProjectionFrom(selectedEpisode)
                    } else {
                        episode
                    }
                },
            )
        }
        reduce(SeriesChange.SourceProjected(selectedEpisode))
    }

    private fun toggleFocusedEpisodeWatched() {
        if (setItemPlayedAction == null) return
        val episode = currentFocusedEpisode() ?: return
        if (episode.watchedToggleInFlight) return
        val itemId = episode.itemId
        val previous = EpisodeWatchedPresentation(episode)
        val optimistic = previous.toggled()
        updateEpisodeMutation(
            itemId,
            watchedMutations,
            optimistic,
            pending = true,
            merge = EpisodeUi::withWatchedPresentation,
        )

        viewModelScope.launch {
            val result = setItemPlayedAction(mutationOwner, itemId = itemId, played = optimistic.isWatched)
            val settled = if (result.isSuccess) optimistic else previous
            updateEpisodeMutation(
                itemId,
                watchedMutations,
                settled,
                pending = false,
                merge = EpisodeUi::withWatchedPresentation,
            )
        }
    }

    private fun toggleSeriesFavorite() {
        val content = (_state.value as? SeriesUiState.Content)?.content ?: return
        val previous = content.series
        if (previous.favoriteToggleInFlight) return
        val favorite = !previous.isFavorite
        updateSeriesHeader(previous.itemId) { series ->
            series.copy(isFavorite = favorite, favoriteToggleInFlight = true)
        }

        viewModelScope.launch {
            val result = setItemFavoriteAction(mutationOwner, itemId = previous.itemId, favorite = favorite)
            if (result.isSuccess) {
                updateSeriesHeader(previous.itemId) { series -> series.copy(favoriteToggleInFlight = false) }
            } else {
                updateSeriesHeader(previous.itemId) { series ->
                    series.copy(
                        isFavorite = previous.isFavorite,
                        favoriteToggleInFlight = false,
                    )
                }
            }
        }
    }

    private fun toggleFavorite() {
        toggleSeriesFavorite()
    }

    private fun toggleFocusedEpisodeFavorite() {
        val episode = currentFocusedEpisode() ?: return
        if (episode.favoriteToggleInFlight) return
        val itemId = episode.itemId
        val previous = episode.isFavorite
        val favorite = !previous
        updateEpisodeMutation(
            itemId,
            favoriteMutations,
            favorite,
            pending = true,
            merge = EpisodeUi::withFavoritePresentation,
        )

        viewModelScope.launch {
            val result = setItemFavoriteAction(mutationOwner, itemId = itemId, favorite = favorite)
            val settled = if (result.isSuccess) favorite else previous
            updateEpisodeMutation(
                itemId,
                favoriteMutations,
                settled,
                pending = false,
                merge = EpisodeUi::withFavoritePresentation,
            )
        }
    }

    private fun load() {
        val generation = ++topLevelLoadGeneration
        seriesLoadJob?.cancel()
        cancelEpisodeProjection()
        _focusedEpisodeId.value = null
        reduce(SeriesChange.Loading)
        clearEpisodeCache()
        seriesLoadJob =
            viewModelScope.launch {
                val detailDeferred = async { getItemDetailUseCase(seriesId) }
                val seasonsDeferred = async { getSeriesSeasonsUseCase(seriesId) }
                val nextUpDeferred = async { getNextUpUseCase(seriesId) }
                val detail = detailDeferred.await().getOrNull()
                val related = detail?.let { async(workDispatcher) { loadRelated(it) } }
                val seasons = seasonsDeferred.await().getOrNull()
                val nextUpItem = nextUpDeferred.await().getOrNull()?.firstOrNull()
                if (generation != topLevelLoadGeneration) return@launch
                if (detail == null || seasons == null) {
                    related?.cancel()
                    reduce(SeriesChange.Loaded(SeriesUiState.Error()))
                    return@launch
                }

                val content = buildSeriesContent(detail, seasons, nextUpItem)
                if (generation != topLevelLoadGeneration) return@launch
                content.nextUpEpisode?.let { episode ->
                    episode.selectedMediaSourceId?.let { selectedMediaSourceIdsByEpisode[episode.itemId] = it }
                }
                reduce(SeriesChange.Loaded(SeriesUiState.Content(content)))
                content.selectedSeasonId?.let { seasonId ->
                    loadEpisodesForSeason(seasonId, content.seasonIndexFor(seasonId))
                }

                val cards = related?.await().orEmpty()
                if (generation == topLevelLoadGeneration && cards.isNotEmpty()) {
                    reduce(SeriesChange.RelatedLoaded(cards))
                }
            }
    }

    private suspend fun loadRelated(detail: MediaItemDetail): List<MediaCardUi> {
        val cards = mutableListOf<MediaCardUi>()
        runCatchingCancellable {
            getRelatedItemsUseCase(detail).collect { group ->
                group.items.mapTo(cards) { item -> item.toMediaCardUi(session, imageUrlBuilder) }
            }
        }.onFailure { throwable ->
            seriesViewModelLogger.w {
                formatSafeFailureDiagnostic(
                    stage = "related-items",
                    event = "failed",
                    throwable = throwable,
                )
            }
        }
        return cards
    }

    private suspend fun buildSeriesContent(
        detail: MediaItemDetail,
        seasons: List<MediaItem>,
        nextUpItem: MediaItem?,
    ): SeriesContentUi {
        val strings = formatterStringsProvider()
        val requestedSourceId = nextUpItem?.let { selectedMediaSourceIdsByEpisode[it.id] }
        val nextUp =
            nextUpItem?.let {
                withContext(workDispatcher) { EpisodeSources(it, requestedSourceId, strings) }
            }
        val sourceId = nextUp?.selected?.id
        val launchContext =
            if (nextUp != null && sourceId != null) {
                withContext(workDispatcher) { getPlaybackLaunchContextUseCase(session, nextUp.item.id, sourceId) }
            } else {
                null
            }
        val remembered =
            if (nextUp != null && sourceId != null && launchContext != null) {
                rememberedSelectionFor(nextUp.item.id, sourceId, launchContext)
            } else {
                null
            }
        return withContext(workDispatcher) {
            val seasonUi = seasons.map { it.toSeasonUi() }.sortedForTabs()
            val selectedSeasonId = seasonUi.initialSeason()?.id
            val nextUpEpisode =
                nextUp?.toEpisodeUi(
                    seriesTitle = detail.item.name,
                    playbackPreferences = launchContext?.playbackPreferences ?: PlaybackPreferences().normalized(),
                    formatterStrings = strings,
                    rememberedSelection = remembered,
                    storedSubtitleSelection = launchContext?.subtitleSelection,
                )
            SeriesContentUi(
                series = detail.toSeriesHeaderUi(strings),
                seasons = seasonUi,
                selectedSeasonId = selectedSeasonId,
                episodesState = if (selectedSeasonId == null) SeasonEpisodesUiState.Empty else SeasonEpisodesUiState.Loading,
                focusedEpisode = null,
                nextUpEpisode = nextUpEpisode,
                seriesPlayEpisode = nextUpEpisode,
                related = emptyList(),
            )
        }
    }

    private fun loadEpisodesForSeason(
        seasonId: String,
        seasonIndex: Int?,
    ) {
        episodeCache[seasonId]?.let { cached ->
            updateEpisodesState(seasonId, cached.toEpisodesState())
            return
        }

        cancelEpisodeProjection()
        val request =
            SeriesEpisodeProjectionRequest(
                seasonId = seasonId,
                mediaSourceSelectionGenerations = mediaSourceSelectionGenerations.toMap(),
                episodeMutationRevision = episodeMutationRevision,
            )
        activeEpisodeProjection = request
        // Only settlements newer than this read need a trailing refresh.
        highestRequestedSettlementSequence = highestObservedSettlementSequence
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    fetchSeasonEpisodes(request, seasonIndex)
                } finally {
                    if (activeEpisodeProjection === request) {
                        retireEpisodeProjection()
                        if (isActive) refreshAfterStopSettlement()
                    }
                }
            }
        activeEpisodesLoadJob = job
        job.start()
    }

    private suspend fun fetchSeasonEpisodes(
        request: SeriesEpisodeProjectionRequest,
        seasonIndex: Int?,
    ) {
        val seasonId = request.seasonId
        val result =
            withContext(workDispatcher) {
                getSeasonEpisodesUseCase(
                    seriesId = seriesId,
                    seasonId = seasonId,
                    seasonIndex = seasonIndex,
                )
            }
        if (!isCurrentEpisodeProjection(request)) return

        result.fold(
            onSuccess = { episodes ->
                val currentContent = (_state.value as? SeriesUiState.Content)?.content ?: return@fold
                val itemIds = episodes.map { it.id }
                val requestedSourceIds = itemIds.associateWith { selectedMediaSourceIdsByEpisode[it] }
                val memorySnapshot =
                    playbackSelectionMemory.snapshotFor(
                        accountIdentity = session.accountIdentity(),
                        itemIds = itemIds,
                    )
                val projection =
                    withContext(workDispatcher) {
                        projectEpisodes(
                            episodes = episodes,
                            itemIds = itemIds,
                            seriesTitle = currentContent.series.title.orEmpty(),
                            requestedSourceIds = requestedSourceIds,
                            memorySnapshot = memorySnapshot,
                        )
                    }
                if (isCurrentEpisodeProjection(request)) {
                    val committedEpisodes =
                        projection.map { projectedEpisode ->
                            mergeEpisodeProjection(request, projectedEpisode)
                        }
                    projection.forEach { episode ->
                        val itemId = episode.itemId
                        if (!isCurrentMediaSourceSelection(request, itemId)) return@forEach
                        val resolvedSourceId = episode.selectedMediaSourceId
                        if (resolvedSourceId == null) {
                            selectedMediaSourceIdsByEpisode.remove(itemId)
                        } else if (selectedMediaSourceIdsByEpisode[itemId] != resolvedSourceId) {
                            selectedMediaSourceIdsByEpisode[itemId] = resolvedSourceId
                        } else {
                            return@forEach
                        }
                        mediaSourceSelectionJobs.remove(itemId)?.cancel()
                        mediaSourceSelectionGenerations[itemId] = (mediaSourceSelectionGenerations[itemId] ?: 0L) + 1L
                    }
                    cacheSeasonEpisodes(seasonId, committedEpisodes)
                    updateEpisodesState(seasonId, committedEpisodes.toEpisodesState())
                }
            },
            onFailure = {
                val content = (_state.value as? SeriesUiState.Content)?.content
                // Invalidation removes the cache entry before a silent refresh.
                // The visible state still owns the last successful rows and focus.
                if (isCurrentEpisodeProjection(request) &&
                    content?.episodesState == SeasonEpisodesUiState.Loading
                ) {
                    updateEpisodesState(seasonId, SeasonEpisodesUiState.Error)
                }
            },
        )
    }

    private fun cancelEpisodeProjection() {
        val previous = activeEpisodesLoadJob ?: return
        retireEpisodeProjection()
        previous.cancel()
    }

    private fun retireEpisodeProjection() {
        activeEpisodeProjection = null
        activeEpisodesLoadJob = null
        // A new request captures the current revision. Only pending writes can outlive this request.
        watchedMutations.entries.removeAll { !it.value.pending }
        favoriteMutations.entries.removeAll { !it.value.pending }
    }

    private fun isCurrentEpisodeProjection(request: SeriesEpisodeProjectionRequest): Boolean =
        activeEpisodeProjection === request &&
            (_state.value as? SeriesUiState.Content)?.content?.selectedSeasonId == request.seasonId

    private fun isCurrentMediaSourceSelection(
        request: SeriesEpisodeProjectionRequest,
        itemId: String,
    ): Boolean = mediaSourceSelectionGenerations[itemId] == request.mediaSourceSelectionGenerations[itemId]

    private fun mergeEpisodeProjection(
        request: SeriesEpisodeProjectionRequest,
        projected: EpisodeUi,
    ): EpisodeUi {
        val itemId = projected.itemId
        var merged = projected
        if (!isCurrentMediaSourceSelection(request, itemId)) {
            episodeForSelection(itemId)?.let { source -> merged = merged.withSourceProjectionFrom(source) }
        }
        watchedMutations[itemId]?.takeIf { it.appliesTo(request) }?.let { watched ->
            merged = merged.withWatchedPresentation(watched.value, watched.pending)
        }
        favoriteMutations[itemId]?.takeIf { it.appliesTo(request) }?.let { favorite ->
            merged = merged.withFavoritePresentation(favorite.value, favorite.pending)
        }
        return merged
    }

    private suspend fun projectEpisodes(
        episodes: List<MediaItem>,
        itemIds: List<String>,
        seriesTitle: String,
        requestedSourceIds: Map<String, String?>,
        memorySnapshot: PlaybackSelectionSnapshot,
    ): List<EpisodeUi> {
        val strings = formatterStringsProvider()
        val context = currentCoroutineContext()
        val sources =
            episodes.map { item ->
                context.ensureActive()
                EpisodeSources(item, requestedSourceIds[item.id], strings)
            }
        val launchSource =
            sources.firstNotNullOfOrNull { episode ->
                episode.selected?.let { episode.item.id to it.id }
            }
        val playbackPreferences =
            launchSource?.let { (itemId, sourceId) ->
                getPlaybackLaunchContextUseCase(session, itemId, sourceId).playbackPreferences
            } ?: PlaybackPreferences().normalized()
        val storedSelections =
            runCatchingCancellable {
                getPlaybackSelectionsUseCase?.invoke(session.serverId, session.userId, itemIds)
            }.getOrNull() ?: emptyMap()
        val storedSubtitleSelections =
            runCatchingCancellable {
                getSubtitleSelectionsUseCase?.invoke(session.serverId, session.userId, itemIds)
            }.onFailure { exception ->
                seriesViewModelLogger.w {
                    formatSafeFailureDiagnostic(
                        stage = "subtitle-selection",
                        event = "unavailable",
                        operation = DiagnosticOperation.GetSubtitleSelections,
                        throwable = exception,
                    )
                }
            }.getOrNull() ?: emptyMap()

        return sources.sortedForStrip().map { episode ->
            context.ensureActive()
            val key = episode.selected?.let { episode.item.id to it.id }
            val rememberedSelection =
                key?.let {
                    resolveRememberedSelection(
                        durable = storedSelections[it],
                        sourceMemory = memorySnapshot.sourceSelections[it],
                        legacyItemMemory = memorySnapshot.itemSelections[episode.item.id],
                        durableStoreAvailable = getPlaybackSelectionsUseCase != null,
                    )
                }
            episode.toEpisodeUi(
                seriesTitle = seriesTitle,
                playbackPreferences = playbackPreferences,
                formatterStrings = strings,
                rememberedSelection = rememberedSelection,
                storedSubtitleSelection = key?.let(storedSubtitleSelections::get),
            )
        }
    }

    private fun clearEpisodeCache() {
        episodeCache.clear()
        episodeCacheLocationsByItemId.clear()
    }

    private fun removeCachedSeason(seasonId: String) {
        val removed = episodeCache.remove(seasonId) ?: return
        removed.forEach { episode ->
            episodeCacheLocationsByItemId[episode.itemId]?.let { locations ->
                locations.remove(seasonId)
                if (locations.isEmpty()) {
                    episodeCacheLocationsByItemId.remove(episode.itemId)
                }
            }
        }
    }

    private fun cacheSeasonEpisodes(
        seasonId: String,
        episodes: List<EpisodeUi>,
    ) {
        removeCachedSeason(seasonId)
        episodeCache[seasonId] = episodes
        episodes.forEach { episode ->
            episodeCacheLocationsByItemId
                .getOrPut(episode.itemId) { mutableSetOf() }
                .add(seasonId)
        }
    }

    private fun currentFocusedEpisode(): EpisodeUi? {
        val content = (_state.value as? SeriesUiState.Content)?.content ?: return null
        val episodes = (content.episodesState as? SeasonEpisodesUiState.Content)?.episodes.orEmpty()
        return _focusedEpisodeId.value
            ?.let { itemId -> episodes.firstOrNull { episode -> episode.itemId == itemId } }
            ?: content.focusedEpisode
    }

    private fun updateEpisodesState(
        seasonId: String,
        episodesState: SeasonEpisodesUiState,
    ) {
        val previousSeasonId = (_state.value as? SeriesUiState.Content)?.content?.selectedSeasonId
        if (previousSeasonId != seasonId) {
            _focusedEpisodeId.value = null
        }
        reduce(SeriesChange.EpisodesUpdated(seasonId, episodesState))
    }

    private fun <T> updateEpisodeMutation(
        episodeId: String,
        mutations: MutableMap<String, EpisodeMutation<T>>,
        value: T,
        pending: Boolean,
        merge: (EpisodeUi, T, Boolean) -> EpisodeUi,
    ) {
        val revision = ++episodeMutationRevision
        if (pending || activeEpisodeProjection != null) {
            mutations[episodeId] = EpisodeMutation(revision, value, pending)
        } else {
            mutations.remove(episodeId)
        }
        val transform = { current: EpisodeUi -> merge(current, value, pending) }
        episodeCacheLocationsByItemId[episodeId].orEmpty().toList().forEach { seasonId ->
            val episodes = episodeCache[seasonId] ?: return@forEach
            cacheSeasonEpisodes(
                seasonId,
                episodes.map { episode ->
                    if (episode.itemId == episodeId) transform(episode) else episode
                },
            )
        }
        reduce(SeriesChange.EpisodeUpdated(episodeId, transform))
    }

    private fun updateSeriesHeader(
        seriesId: String,
        transform: (SeriesHeaderUi) -> SeriesHeaderUi,
    ) {
        reduce(SeriesChange.HeaderUpdated(seriesId, transform))
    }

    private fun MediaItemDetail.toSeriesHeaderUi(strings: DetailFormatterStrings): SeriesHeaderUi =
        SeriesHeaderUi(
            itemId = item.id,
            title = item.name,
            metadataLine =
                listOfNotNull(
                    productionYear?.toString(),
                    episodeRuntimeText(item.runtime, strings),
                ).takeIf { parts -> parts.isNotEmpty() }?.joinToString(" · "),
            genresLine = genres.takeIf { values -> values.isNotEmpty() }?.joinToString(", "),
            officialRating = officialRating?.takeIf { value -> value.isNotBlank() },
            communityRating = communityRatingText(communityRating),
            criticRatingText = criticRatingText(criticRating),
            overview = overview,
            castAndCrew = castAndCrew(people).map { person -> person.toUi() },
            isFavorite = item.isFavorite,
            favoriteToggleInFlight = false,
            backdropUrl =
                imageUrl(
                    item = item,
                    type = JellyfinImageType.Backdrop,
                    tag = item.imageRefs.backdropTag,
                    maxWidth = 1280,
                ),
            posterUrl =
                imageUrl(
                    item = item,
                    type = JellyfinImageType.Primary,
                    tag = item.imageRefs.primaryTag,
                    maxWidth = 500,
                ),
        )

    private fun MediaItem.toSeasonUi(): SeasonUi =
        SeasonUi(
            id = id,
            title = name,
            indexNumber = indexNumber,
            unplayedCount = unplayedItemCount?.takeIf { count -> count > 0 },
            posterUrl =
                imageUrl(
                    item = this,
                    type = JellyfinImageType.Primary,
                    tag = imageRefs.primaryTag,
                    maxWidth = 300,
                ),
        )

    private fun EpisodeSources.toEpisodeUi(
        seriesTitle: String,
        playbackPreferences: PlaybackPreferences,
        formatterStrings: DetailFormatterStrings,
        rememberedSelection: PlaybackSelection?,
        storedSubtitleSelection: SubtitleSelectionIntent?,
    ): EpisodeUi {
        val decision =
            resumeDecision(
                playbackPositionTicks = item.playbackPositionTicks,
                runtime = item.runtime,
                played = item.played,
            )
        val startPositionTicks =
            when (decision) {
                ResumeDecision.Start, ResumeDecision.StartOver -> 0L
                is ResumeDecision.Resume -> item.playbackPositionTicks ?: 0L
            }
        val selectedVersion =
            selected?.resolveLaunchDefaults(
                playbackPreferences = playbackPreferences,
                rememberedSelection = rememberedSelection,
                storedSubtitleSelection = storedSubtitleSelection,
            )
        val mediaSourceId = selectedVersion?.id
        val episodeLabel =
            seasonEpisodeLabel(
                seasonNumber = item.parentIndexNumber,
                episodeNumber = item.indexNumber,
            )
        val airDate = airDateText(item.premiereDate, formatterStrings)
        val runtimeText = episodeRuntimeText(item.runtime, formatterStrings)

        return EpisodeUi(
            itemId = item.id,
            title = item.name,
            seriesTitle = seriesTitle.takeIf { title -> title.isNotBlank() } ?: item.seriesName.orEmpty(),
            episodeLabel = episodeLabel,
            episodeBadge = item.indexNumber?.let { number -> "E$number" },
            metadataLine =
                listOfNotNull(
                    episodeLabel,
                    airDate,
                    runtimeText,
                    item.officialRating,
                ).takeIf { parts -> parts.isNotEmpty() }?.joinToString(" · "),
            overview = item.overview,
            imageUrl =
                imageUrl(
                    item = item,
                    type = JellyfinImageType.Primary,
                    tag = item.imageRefs.primaryTag,
                    maxWidth = 360,
                ),
            streamBadges = selectedVersion?.streamBadges.orEmpty(),
            mediaInfo = selectedVersion?.mediaInfo,
            timeLeftText =
                if (decision is ResumeDecision.Resume) {
                    timeLeftText(
                        runtime = item.runtime,
                        playbackPositionTicks = item.playbackPositionTicks,
                        strings = formatterStrings,
                    )
                } else {
                    null
                },
            playAction =
                DetailPlayAction(
                    label = decision.toPlayLabel(),
                    startPositionTicks = startPositionTicks,
                    mediaSourceId = mediaSourceId,
                ),
            restartAction =
                if (decision is ResumeDecision.Resume) {
                    DetailPlayAction(
                        label = DetailPlayLabel.StartOver,
                        startPositionTicks = 0L,
                        mediaSourceId = mediaSourceId,
                    )
                } else {
                    null
                },
            isWatched = item.played,
            watchedToggleInFlight = false,
            isFavorite = item.isFavorite,
            favoriteToggleInFlight = false,
            progressFraction =
                item.playedPercentage
                    ?.toFloat()
                    ?.div(100f)
                    ?.coerceIn(0f, 1f)
                    ?.takeIf { progress -> progress > 0f && progress < 1f },
            trackSelection = selectedVersion?.trackSelection ?: DetailTrackSelectionUi(),
            versions = versions.map { version -> if (version.id == mediaSourceId) selectedVersion else version },
            selectedMediaSourceId = mediaSourceId,
        )
    }

    private fun ResumeDecision.toPlayLabel(): DetailPlayLabel =
        when (this) {
            ResumeDecision.Start -> DetailPlayLabel.Start
            is ResumeDecision.Resume -> DetailPlayLabel.Resume(position)
            ResumeDecision.StartOver -> DetailPlayLabel.StartOver
        }

    private fun MediaPerson.toUi(): CastAndCrewUi =
        CastAndCrewUi(
            id = id,
            name = name,
            role = role?.takeIf { value -> value.isNotBlank() },
            fallbackRoleType = type.takeIf { role.isNullOrBlank() },
            imageUrl =
                primaryImageTag?.let { tag ->
                    imageUrlBuilder.personPrimary(
                        serverUrl = session.serverUrl,
                        personId = id,
                        tag = tag,
                    )
                },
        )

    private fun imageUrl(
        item: MediaItem,
        type: JellyfinImageType,
        tag: String?,
        maxWidth: Int,
    ): String? =
        tag?.let {
            imageUrlBuilder.build(
                serverUrl = session.serverUrl,
                itemId = item.id,
                type = type,
                tag = it,
                maxWidth = maxWidth,
            )
        }
}
