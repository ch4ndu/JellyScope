// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.DownloadId
import com.jellyscope.core.domain.model.DownloadRecord
import com.jellyscope.core.domain.model.DownloadState
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.GetKidsCatalogueUseCase
import com.jellyscope.core.domain.usecase.GetOfflinePlaybackPlanUseCase
import com.jellyscope.core.domain.usecase.ObserveDownloadsUseCase
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.ui.component.MediaCardKind
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.toMediaCardUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Account- and session-bound recommendation state for a Kids watch session. */
class KidsWatchViewModel(
    private val session: Session,
    private val boundaryEpoch: Long,
    initialItemId: String,
    initialOfflineDownloadId: DownloadId?,
    private val getKidsCatalogueUseCase: GetKidsCatalogueUseCase,
    private val observeDownloadsUseCase: ObserveDownloadsUseCase,
    private val getOfflinePlaybackPlanUseCase: GetOfflinePlaybackPlanUseCase,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val accountIdentity: AccountIdentity = session.accountIdentity()
    private val _state = MutableStateFlow(KidsWatchUiState(selectedItemId = initialItemId))
    val state: StateFlow<KidsWatchUiState> = _state.asStateFlow()

    private var remoteOrder: List<KidsWatchItem> = emptyList()
    private val downloadQualifications = mutableMapOf<KidsDownloadAttempt, KidsDownloadQualification>()
    private val suppressedDownloadAttempts = mutableSetOf<KidsDownloadAttempt>()
    private var latestDownloadRecords: List<DownloadRecord> = emptyList()
    private var offlineOrderIds: List<String> = emptyList()
    private var offlinePool: List<KidsWatchItem> = emptyList()
    private var catalogueGeneration = 0L
    private var projectionGeneration = 0L
    private var offlineRefreshGeneration = 0L
    private var catalogueJob: Job? = null
    private var projectionJob: Job? = null
    private var downloadsJob: Job? = null
    private var offlineRefreshJob: Job? = null
    private val imageUrlBuilder = JellyfinImageUrlBuilder()

    // Downloaded playback recommends only qualified downloads and makes no remote catalogue requests.
    private var offlineMode = initialOfflineDownloadId != null

    fun accept(intent: KidsWatchIntent) {
        when (intent) {
            KidsWatchIntent.RetryCatalogue -> retryCatalogue()
            KidsWatchIntent.RetryOfflineQualification -> retryOfflineQualification()
            is KidsWatchIntent.ExternalLaunchAccepted -> acceptExternalLaunch(intent.itemId, intent.offlineDownloadId)
            is KidsWatchIntent.SelectionAccepted -> selectAccepted(intent.itemId)
            is KidsWatchIntent.RemoveOfflineTarget -> removeOfflineTarget(intent.downloadId)
        }
    }

    private fun reduce(change: KidsWatchChange) {
        _state.update { current -> reduceKidsWatch(current, change) }
    }

    init {
        if (session.enableContentDownloading) {
            observeDownloads()
        }
        if (!offlineMode) {
            loadCatalogue()
        } else {
            reduce(KidsWatchChange.CatalogueChanged(KidsCatalogueState.Empty))
        }
    }

    private fun retryCatalogue() {
        retryOfflineQualification()
        if (!offlineMode) {
            loadCatalogue()
        }
    }

    /** Applies a Play request the player accepted; same-mode launches keep the shuffled pool. */
    private fun acceptExternalLaunch(
        itemId: String,
        offlineDownloadId: DownloadId?,
    ) {
        if (itemId.isBlank()) return
        val offline = offlineDownloadId != null
        if (offline != offlineMode) {
            offlineMode = offline
            if (offline) {
                catalogueGeneration += 1L
                catalogueJob?.cancel()
                catalogueJob = null
                remoteOrder = emptyList()
                reduce(
                    KidsWatchChange.CatalogueChanged(if (offlinePool.isEmpty()) KidsCatalogueState.Empty else KidsCatalogueState.Content),
                )
            } else {
                loadCatalogue()
            }
        }
        selectAccepted(itemId)
    }

    private fun retryOfflineQualification() {
        offlineRefreshGeneration += 1L
        suppressedDownloadAttempts.clear()
        downloadQualifications.clear()
        reduce(KidsWatchChange.MissingArtifactsChanged(false))
        if (state.value.offlineState == KidsOfflineState.Error) {
            downloadsJob?.cancel()
            observeDownloads()
        }
        if (latestDownloadRecords.isNotEmpty()) {
            offlineRefreshJob?.cancel()
            val records = latestDownloadRecords
            offlineRefreshJob = viewModelScope.launch { updateOfflinePool(records) }
        }
    }

    private fun selectAccepted(itemId: String) {
        if (itemId.isBlank()) return
        reduce(KidsWatchChange.Selected(itemId))
        rebuildProjection()
    }

    private fun removeOfflineTarget(downloadId: DownloadId) {
        offlineRefreshGeneration += 1L
        offlineRefreshJob?.cancel()
        val attempts =
            latestDownloadRecords
                .asSequence()
                .filter { record -> record.downloadId == downloadId }
                .map { record -> KidsDownloadAttempt(record.downloadId, record.attemptGeneration) }
                .toSet()
        suppressedDownloadAttempts += attempts
        attempts.forEach { attempt -> downloadQualifications[attempt] = KidsDownloadQualification.Missing }
        offlinePool = offlinePool.filterNot { item -> item.offlineDownloadId == downloadId }
        reduce(KidsWatchChange.MissingArtifactsChanged(true))
        rebuildProjection()
    }

    private fun loadCatalogue() {
        val generation = ++catalogueGeneration
        catalogueJob?.cancel()
        reduce(KidsWatchChange.CatalogueChanged(KidsCatalogueState.Loading))
        catalogueJob =
            viewModelScope.launch {
                val result =
                    try {
                        getKidsCatalogueUseCase(accountIdentity, boundaryEpoch)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (exception: Throwable) {
                        playerViewModelLogger.w {
                            formatSafeFailureDiagnostic(
                                stage = "kids-catalogue",
                                event = "failed",
                                operation = DiagnosticOperation.GetKidsCatalogue,
                                throwable = exception,
                            )
                        }
                        null
                    }
                if (generation != catalogueGeneration) return@launch
                result?.fold(
                    onSuccess = { items ->
                        val mappedAndShuffled =
                            withContext(workDispatcher) {
                                val mapped =
                                    items.map { item ->
                                        KidsWatchItem(
                                            item.toMediaCardUi(session, imageUrlBuilder).copy(
                                                runtimeText =
                                                    item.runtime
                                                        ?.inWholeMilliseconds
                                                        ?.takeIf { it > 0L }
                                                        ?.let(::formatDuration),
                                            ),
                                        )
                                    }
                                mapped.shuffled()
                            }
                        if (generation != catalogueGeneration) return@fold
                        remoteOrder = mappedAndShuffled
                        reduce(
                            KidsWatchChange.CatalogueChanged(
                                if (remoteOrder.isEmpty()) KidsCatalogueState.Empty else KidsCatalogueState.Content,
                            ),
                        )
                        rebuildProjection()
                    },
                    onFailure = { exception ->
                        playerViewModelLogger.w {
                            formatSafeFailureDiagnostic(
                                stage = "kids-catalogue",
                                event = "failed",
                                operation = DiagnosticOperation.GetKidsCatalogue,
                                throwable = exception,
                            )
                        }
                        remoteOrder = emptyList()
                        reduce(KidsWatchChange.CatalogueChanged(KidsCatalogueState.Error))
                        rebuildProjection()
                    },
                ) ?: run {
                    if (generation != catalogueGeneration) return@launch
                    remoteOrder = emptyList()
                    reduce(KidsWatchChange.CatalogueChanged(KidsCatalogueState.Error))
                    rebuildProjection()
                }
            }
    }

    private fun observeDownloads() {
        downloadsJob =
            viewModelScope.launch {
                observeDownloadsUseCase(accountIdentity)
                    .catch { exception ->
                        if (exception is CancellationException) throw exception
                        offlineRefreshJob?.cancel()
                        playerViewModelLogger.w {
                            formatSafeFailureDiagnostic(
                                stage = "kids-download-observe",
                                event = "failed",
                                operation = DiagnosticOperation.DownloadObserve,
                                throwable = exception,
                            )
                        }
                        reduce(KidsWatchChange.OfflineFailed)
                    }.collect { records ->
                        latestDownloadRecords = records
                        offlineRefreshJob?.cancel()
                        offlineRefreshJob = viewModelScope.launch { updateOfflinePool(records) }
                    }
            }
    }

    private suspend fun updateOfflinePool(records: List<DownloadRecord>) {
        val refreshGeneration = ++offlineRefreshGeneration
        val refreshContext = currentCoroutineContext()

        fun isCurrentRefresh(): Boolean {
            refreshContext.ensureActive()
            return refreshGeneration == offlineRefreshGeneration && records === latestDownloadRecords
        }

        val suppressedAttempts = suppressedDownloadAttempts.toSet()
        val (completedAttempts, candidateRecords) =
            withContext(workDispatcher) {
                val completed = mutableSetOf<KidsDownloadAttempt>()
                val candidates = mutableListOf<DownloadRecord>()
                for (record in records) {
                    if (record.businessKey.accountIdentity != accountIdentity || record.state != DownloadState.Completed) continue
                    val kind = record.request.snapshot.itemKind
                    if (kind != MediaKind.Movie && kind != MediaKind.Episode) continue
                    val attempt = KidsDownloadAttempt(record.downloadId, record.attemptGeneration)
                    completed += attempt
                    if (attempt !in suppressedAttempts) candidates += record
                }
                candidates.sortByDescending { it.updatedAtEpochMs }
                completed to candidates
            }
        if (!isCurrentRefresh()) return
        downloadQualifications.keys.retainAll(completedAttempts)
        suppressedDownloadAttempts.retainAll(completedAttempts)

        // Keep completed checks across progress emissions, but never cache a superseded result.
        candidateRecords.forEach { record ->
            val key = KidsDownloadAttempt(record.downloadId, record.attemptGeneration)
            if (key !in downloadQualifications) {
                val qualification = qualifyOfflineDownload(record)
                if (!isCurrentRefresh()) return
                downloadQualifications[key] = qualification
            }
        }
        val qualificationSnapshot = downloadQualifications.toMap()
        val hasSuppressedAttempts = suppressedDownloadAttempts.isNotEmpty()
        val previousOrder = offlineOrderIds
        val projection =
            withContext(workDispatcher) {
                val newestValidByItemId = linkedMapOf<String, KidsWatchItem>()
                candidateRecords.forEach { record ->
                    val key = KidsDownloadAttempt(record.downloadId, record.attemptGeneration)
                    if (
                        qualificationSnapshot[key] == KidsDownloadQualification.Valid &&
                        record.businessKey.itemId !in newestValidByItemId
                    ) {
                        newestValidByItemId[record.businessKey.itemId] = record.toKidsWatchItem()
                    }
                }
                val retainedOrder = previousOrder.filter(newestValidByItemId::containsKey)
                val addedOrder = (newestValidByItemId.keys - retainedOrder.toSet()).shuffled()
                val order = retainedOrder + addedOrder
                KidsOfflineProjection(
                    orderIds = order,
                    items = order.mapNotNull(newestValidByItemId::get),
                    hasMissingArtifacts = hasSuppressedAttempts || KidsDownloadQualification.Missing in qualificationSnapshot.values,
                )
            }
        if (!isCurrentRefresh()) return
        offlineOrderIds = projection.orderIds
        offlinePool = projection.items
        reduce(KidsWatchChange.OfflineQualified(projection.hasMissingArtifacts))
        if (offlineMode) {
            reduce(KidsWatchChange.CatalogueChanged(if (offlinePool.isEmpty()) KidsCatalogueState.Empty else KidsCatalogueState.Content))
        }
        rebuildProjection()
    }

    private suspend fun qualifyOfflineDownload(record: DownloadRecord): KidsDownloadQualification =
        withContext(workDispatcher) {
            val qualified =
                try {
                    getOfflinePlaybackPlanUseCase(accountIdentity, record.downloadId)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (exception: Throwable) {
                    playerViewModelLogger.w {
                        formatSafeFailureDiagnostic(
                            stage = "kids-offline-qualification",
                            event = "failed",
                            operation = DiagnosticOperation.DownloadLoad,
                            throwable = exception,
                        )
                    }
                    null
                }
            if (
                qualified != null &&
                qualified.downloadId == record.downloadId &&
                qualified.businessKey == record.businessKey &&
                qualified.attemptGeneration == record.attemptGeneration
            ) {
                KidsDownloadQualification.Valid
            } else {
                KidsDownloadQualification.Missing
            }
        }

    private fun rebuildProjection() {
        projectionJob?.cancel()
        val generation = ++projectionGeneration
        val selectedId = state.value.selectedItemId
        val remoteOrderSnapshot = remoteOrder
        val offlineSnapshot = offlinePool
        val offlineModeSnapshot = offlineMode
        projectionJob =
            viewModelScope.launch {
                val projection =
                    withContext(workDispatcher) {
                        projectKidsWatchItems(
                            selectedId = selectedId,
                            remoteOrder = remoteOrderSnapshot,
                            offlinePool = offlineSnapshot,
                            offlineMode = offlineModeSnapshot,
                        )
                    }
                if (generation != projectionGeneration || selectedId != state.value.selectedItemId) return@launch
                reduce(KidsWatchChange.ProjectionLoaded(selectedId, projection.recommendations, projection.offlineFallback))
            }
    }

    override fun onCleared() {
        catalogueJob?.cancel()
        projectionJob?.cancel()
        downloadsJob?.cancel()
        offlineRefreshJob?.cancel()
        super.onCleared()
    }
}

private data class KidsDownloadAttempt(
    val downloadId: DownloadId,
    val attemptGeneration: Long,
)

private enum class KidsDownloadQualification {
    Valid,
    Missing,
}

private data class KidsOfflineProjection(
    val orderIds: List<String>,
    val items: List<KidsWatchItem>,
    val hasMissingArtifacts: Boolean,
)

private data class KidsWatchProjection(
    val recommendations: List<KidsWatchItem>,
    val offlineFallback: List<KidsWatchItem>,
)

private fun projectKidsWatchItems(
    selectedId: String,
    remoteOrder: List<KidsWatchItem>,
    offlinePool: List<KidsWatchItem>,
    offlineMode: Boolean,
): KidsWatchProjection {
    val recommendations =
        (if (offlineMode) offlinePool else remoteOrder)
            .filterNot { item -> item.card.id == selectedId }
    val offlineFallback = offlinePool.filterNot { item -> item.card.id == selectedId }
    return KidsWatchProjection(
        recommendations = recommendations,
        offlineFallback = offlineFallback,
    )
}

private fun DownloadRecord.toKidsWatchItem(): KidsWatchItem {
    val snapshot = request.snapshot
    val subtitle = listOfNotNull(snapshot.seriesName, snapshot.episodeLabel).joinToString(" ").ifBlank { null }
    val kind =
        when (snapshot.itemKind) {
            MediaKind.Movie -> MediaCardKind.Movie
            MediaKind.Episode -> MediaCardKind.Episode
            MediaKind.Series -> MediaCardKind.Series
            MediaKind.Other -> MediaCardKind.Other
        }
    return KidsWatchItem(
        card =
            MediaCardUi(
                id = businessKey.itemId,
                title = snapshot.title,
                subtitle = subtitle,
                progressFraction = null,
                watched = localWatched,
                unplayedCount = null,
                imageUrl = null,
                kind = kind,
                episodeLabel = snapshot.episodeLabel,
                seriesName = snapshot.seriesName,
            ),
        offlineDownloadId = downloadId,
    )
}
