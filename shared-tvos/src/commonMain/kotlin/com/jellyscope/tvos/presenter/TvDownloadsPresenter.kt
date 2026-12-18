// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tvos.presenter

import com.jellyscope.core.domain.action.CancelDownloadAction
import com.jellyscope.core.domain.action.ConfigureDownloadQuotaAction
import com.jellyscope.core.domain.action.DeleteDownloadAction
import com.jellyscope.core.domain.action.PauseDownloadAction
import com.jellyscope.core.domain.action.ResumeDownloadAction
import com.jellyscope.core.domain.action.ResumePausedDownloadsAction
import com.jellyscope.core.domain.action.RetryDownloadAction
import com.jellyscope.core.domain.action.WakeDownloadsQueueAction
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.DownloadCommandResult
import com.jellyscope.core.domain.model.DownloadDeletionResult
import com.jellyscope.core.domain.model.DownloadRecord
import com.jellyscope.core.domain.model.DownloadState
import com.jellyscope.core.domain.model.OfflineArtifactRef
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.model.wholeGbDownloadQuotaBytes
import com.jellyscope.core.domain.usecase.GetDownloadSettingsUseCase
import com.jellyscope.core.domain.usecase.GetDownloadUsageUseCase
import com.jellyscope.core.domain.usecase.GetOfflinePlaybackPlanUseCase
import com.jellyscope.core.domain.usecase.IsDownloadArtifactLeasedUseCase
import com.jellyscope.core.domain.usecase.ObserveDownloadsUseCase
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.tvos.bridge.WatchHandle
import com.jellyscope.tvos.bridge.watchIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TvDownloadsPresenter(
    private val session: Session,
    private val observeDownloads: ObserveDownloadsUseCase,
    private val getDownloadUsage: GetDownloadUsageUseCase,
    private val getDownloadSettings: GetDownloadSettingsUseCase,
    private val getOfflinePlaybackPlan: GetOfflinePlaybackPlanUseCase,
    private val configureDownloadQuota: ConfigureDownloadQuotaAction,
    private val pauseDownload: PauseDownloadAction,
    private val resumeDownload: ResumeDownloadAction,
    private val resumePausedDownloads: ResumePausedDownloadsAction,
    private val retryDownload: RetryDownloadAction,
    private val wakeDownloadsQueue: WakeDownloadsQueueAction,
    private val cancelDownload: CancelDownloadAction,
    private val deleteDownload: DeleteDownloadAction,
    private val isDownloadArtifactLeased: IsDownloadArtifactLeasedUseCase,
    dispatchers: TvosDispatchers,
    private val storageOnly: Boolean = false,
) : TvPresenter(dispatchers) {
    private val accountIdentity: AccountIdentity = session.accountIdentity()
    private val _state = MutableStateFlow(TvDownloadsState(isLoading = !storageOnly))
    val state: StateFlow<TvDownloadsState> = _state.asStateFlow()

    private var records: List<DownloadRecord> = emptyList()
    private var completedHints = emptyMap<OfflineArtifactRef, CompletedHint>()
    private var completedLeaseRevision: Long? = null
    private var projectionGeneration = 0L
    private var storageGeneration = 0L
    private var observeJob: Job? = null
    private var projectionJob: Job? = null
    private var storageJob: Job? = null
    private var storagePending = false
    private var configuringQuota = false
    private var storageFailed = false
    private var sourceFailed = false

    init {
        if (!storageOnly) {
            scope.launch {
                isDownloadArtifactLeased.leaseRevision.collect { revision ->
                    if (sourceFailed || observeJob?.isCancelled == true || completedHints.isEmpty()) return@collect
                    if (revision != completedLeaseRevision) projectRows()
                }
            }
        }
        startObservation()
    }

    private fun reduce(change: TvDownloadsChange) {
        // Row projection and storage reads can finish in either order and share one error field.
        val loadFailed = storageFailed || sourceFailed
        _state.update { current ->
            val next = reduceTvDownloads(current, change)
            when {
                change !is TvDownloadsChange.StorageLoaded && change !is TvDownloadsChange.RowsLoaded -> next
                loadFailed && next.error == null -> next.copy(error = TvDownloadsError.LoadFailed)
                !loadFailed && next.error == TvDownloadsError.LoadFailed -> next.copy(error = null)
                else -> next
            }
        }
    }

    fun accept(intent: TvDownloadsIntent) {
        when (intent) {
            TvDownloadsIntent.Refresh -> refresh(includeRows = !storageOnly)
            TvDownloadsIntent.RefreshStorage -> refresh(includeRows = !storageOnly && sourceFailed)
            is TvDownloadsIntent.ConfigureQuota -> configureQuota(intent.wholeGb)
            is TvDownloadsIntent.Pause -> pause(intent.downloadId)
            is TvDownloadsIntent.Resume -> resume(intent.downloadId)
            is TvDownloadsIntent.Retry -> retry(intent.downloadId)
            TvDownloadsIntent.ResumeAll -> resumeAll()
            TvDownloadsIntent.ResumeQueuedDownloads -> resumeQueuedDownloads()
            is TvDownloadsIntent.Cancel -> cancel(intent.downloadId, intent.expectedAttemptGeneration)
            is TvDownloadsIntent.Delete -> delete(intent.downloadId, intent.expectedAttemptGeneration)
        }
    }

    fun watchState(onChange: (TvDownloadsState) -> Unit): WatchHandle = state.watchIn(scope, onChange)

    private fun refresh(includeRows: Boolean) {
        if (includeRows) {
            completedHints = emptyMap()
            completedLeaseRevision = null
            projectionJob?.cancel()
            projectionGeneration++
        }
        if (observeJob?.isActive != true) {
            startObservation()
        } else {
            if (includeRows) projectRows()
            refreshStorage()
        }
    }

    private fun configureQuota(wholeGb: Long) {
        val quotaBytes = wholeGbDownloadQuotaBytes(wholeGb)
        val maximum = state.value.storage?.maximumConfigurableQuotaBytes
        if (quotaBytes == null || (maximum != null && quotaBytes > maximum)) {
            reduce(TvDownloadsChange.QuotaRejected)
            return
        }
        if (state.value.isRefreshingStorage) return
        configuringQuota = true
        storageJob?.cancel()
        storageGeneration++
        reduce(TvDownloadsChange.QuotaStarted)
        scope.launch {
            val succeeded =
                try {
                    withContext(workDispatcher) { configureDownloadQuota(quotaBytes) }
                    true
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    logFailure("quota", DiagnosticOperation.DownloadQuota, error)
                    false
                }
            configuringQuota = false
            if (!succeeded) reduce(TvDownloadsChange.QuotaFailed)
            if (succeeded || storagePending) refreshStorage()
        }
    }

    private fun pause(downloadId: String) {
        val record = findRecord(downloadId) ?: return staleCommand()
        runCommand(record, DiagnosticOperation.DownloadPause) { pauseDownload(accountIdentity, it.downloadId) }
    }

    private fun resume(downloadId: String) {
        val record = findRecord(downloadId) ?: return staleCommand()
        runCommand(record, DiagnosticOperation.DownloadResume) { resumeDownload(accountIdentity, it.downloadId) }
    }

    private fun retry(downloadId: String) {
        val record = findRecord(downloadId) ?: return staleCommand()
        runCommand(record, DiagnosticOperation.DownloadRetry) { retryDownload(accountIdentity, it.downloadId) }
    }

    private fun resumeAll() {
        val current = state.value
        if (current.inFlightDownloadId != null || current.isBulkResumeInFlight || current.isQueueWakeInFlight) return
        val snapshot = records
        scope.launch {
            val ids =
                withContext(workDispatcher) {
                    snapshot.filter { record -> record.state == DownloadState.Paused }.map(DownloadRecord::downloadId)
                }
            if (
                ids.isEmpty() ||
                state.value.inFlightDownloadId != null ||
                state.value.isBulkResumeInFlight ||
                state.value.isQueueWakeInFlight
            ) {
                return@launch
            }
            reduce(TvDownloadsChange.ResumeAllStarted)
            val result =
                try {
                    withContext(workDispatcher) { resumePausedDownloads(accountIdentity, ids) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    logFailure("resume-all", DiagnosticOperation.DownloadResumeAll, error)
                    null
                }
            reduce(TvDownloadsChange.ResumeAllFinished(result))
            refreshStorage()
        }
    }

    private fun resumeQueuedDownloads() {
        val current = state.value
        if (
            !current.hasQueuedDownloads ||
            current.inFlightDownloadId != null ||
            current.isBulkResumeInFlight ||
            current.isQueueWakeInFlight
        ) {
            return
        }
        reduce(TvDownloadsChange.WakeStarted)
        scope.launch {
            val failure =
                try {
                    withContext(workDispatcher) { wakeDownloadsQueue().exceptionOrNull() }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    error
                }
            if (failure != null) {
                logFailure("scheduling-wake", DiagnosticOperation.DownloadSchedulingWake, failure)
            }
            reduce(TvDownloadsChange.WakeFinished(failure != null))
        }
    }

    private fun cancel(
        downloadId: String,
        expectedAttemptGeneration: Long,
    ) {
        val record = findRecord(downloadId, expectedAttemptGeneration) ?: return staleCommand()
        runDeletion(record, DiagnosticOperation.DownloadCancel) { cancelDownload(accountIdentity, it.downloadId) }
    }

    private fun delete(
        downloadId: String,
        expectedAttemptGeneration: Long,
    ) {
        val record = findRecord(downloadId, expectedAttemptGeneration) ?: return staleCommand()
        if (isProjectedAsLeased(downloadId)) {
            reduce(TvDownloadsChange.ArtifactInUse)
            return
        }
        runDeletion(record, DiagnosticOperation.DownloadDelete) { deleteDownload(accountIdentity, it.downloadId) }
    }

    private class CompletedHint(
        val playable: Boolean,
        val leased: Boolean,
    )

    private fun projectRows() {
        if (projectionJob?.isActive == true) return
        val generation = ++projectionGeneration
        projectionJob =
            scope.launch {
                var previous = completedHints
                var previousRevision = completedLeaseRevision
                while (generation == projectionGeneration) {
                    val snapshot = records
                    val revision = isDownloadArtifactLeased.leaseRevision.value
                    val (projection, hints) =
                        try {
                            withContext(workDispatcher) {
                                prepareRows(snapshot, previous, recheckLeases = revision != previousRevision)
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Throwable) {
                            logFailure("projection", DiagnosticOperation.DownloadObserve, error)
                            if (generation != projectionGeneration) return@launch
                            if (records !== snapshot || revision != isDownloadArtifactLeased.leaseRevision.value) continue
                            sourceFailed = true
                            reduce(TvDownloadsChange.LoadFailed)
                            return@launch
                        }
                    currentCoroutineContext().ensureActive()
                    if (generation != projectionGeneration) return@launch
                    // Deferred teardown can change leases without changing the records. Keep
                    // playability across retries, but recheck leases when the revision changes.
                    previous = hints
                    previousRevision = revision
                    if (records !== snapshot || revision != isDownloadArtifactLeased.leaseRevision.value) continue
                    completedHints = hints
                    completedLeaseRevision = revision
                    sourceFailed = false
                    reduce(TvDownloadsChange.RowsLoaded(projection))
                    return@launch
                }
            }
    }

    private suspend fun prepareRows(
        snapshot: List<DownloadRecord>,
        previous: Map<OfflineArtifactRef, CompletedHint>,
        recheckLeases: Boolean,
    ): Pair<TvDownloadsProjection, Map<OfflineArtifactRef, CompletedHint>> {
        val hints = mutableMapOf<OfflineArtifactRef, CompletedHint>()
        val playable = mutableSetOf<String>()
        val leased = mutableSetOf<String>()
        for (record in snapshot) {
            if (record.state != DownloadState.Completed || record.businessKey.accountIdentity != accountIdentity) continue
            currentCoroutineContext().ensureActive()
            val ref = OfflineArtifactRef(record.downloadId, record.attemptGeneration)
            val cached = previous[ref]
            val hint =
                if (cached != null && !recheckLeases) {
                    cached
                } else {
                    CompletedHint(cached?.playable ?: hasPlayableArtifact(record), hasActiveLease(record))
                }
            hints[ref] = hint
            if (hint.playable) playable.add(record.downloadId.value)
            if (hint.leased) leased.add(record.downloadId.value)
        }
        val projection =
            TvDownloadsProjection(
                sections = tvDownloadSections(snapshot, playable, leased),
                hasPausedDownloads = snapshot.any { record -> record.state == DownloadState.Paused },
                hasQueuedDownloads = snapshot.any { record -> record.state == DownloadState.Queued },
            )
        return projection to hints
    }

    private fun startObservation() {
        if (observeJob?.isActive == true) return
        observeJob =
            scope.launch {
                try {
                    if (storageOnly) {
                        observeDownloads.usageChanges(accountIdentity).collect {
                            sourceFailed = false
                            refreshStorage(fromObservation = true)
                        }
                    } else {
                        observeDownloads(accountIdentity).collect { observed ->
                            records = observed
                            projectRows()
                            refreshStorage(fromObservation = true)
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    logFailure("observe", DiagnosticOperation.DownloadObserve, error)
                    projectionJob?.cancel()
                    projectionGeneration++
                    sourceFailed = true
                    reduce(TvDownloadsChange.LoadFailed)
                    if (storageJob?.isActive != true) refreshStorage()
                }
            }
    }

    private fun refreshStorage(fromObservation: Boolean = false) {
        if (configuringQuota || (fromObservation && storageJob?.isActive == true)) {
            storagePending = true
            return
        }
        val generation = ++storageGeneration
        storageJob?.cancel()
        storageJob =
            scope.launch {
                do {
                    storagePending = false
                    reduce(TvDownloadsChange.StorageStarted)
                    val storage =
                        try {
                            withContext(workDispatcher) {
                                val settings = getDownloadSettings()
                                getDownloadUsage(accountIdentity).toTvDownloadStorageState(settings)
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Throwable) {
                            logFailure("storage", DiagnosticOperation.GetDownloadUsage, error)
                            null
                        }
                    if (generation != storageGeneration) return@launch
                    storageFailed = storage == null
                    if (storage == null) {
                        reduce(TvDownloadsChange.StorageFailed)
                    } else {
                        reduce(TvDownloadsChange.StorageLoaded(storage))
                    }
                    if (storagePending) delay(STORAGE_REFRESH_DELAY_MS)
                } while (storagePending && generation == storageGeneration)
            }
    }

    private fun runCommand(
        record: DownloadRecord,
        operation: DiagnosticOperation,
        command: suspend (DownloadRecord) -> DownloadCommandResult,
    ) {
        if (
            state.value.inFlightDownloadId != null ||
            state.value.isBulkResumeInFlight ||
            state.value.isQueueWakeInFlight
        ) {
            return
        }
        scope.launch {
            reduce(TvDownloadsChange.CommandStarted(record.downloadId.value))
            val result =
                try {
                    withContext(workDispatcher) { command(record) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    logFailure("command", operation, error)
                    null
                }
            reduce(TvDownloadsChange.CommandFinished(result))
            refreshStorage()
        }
    }

    private fun runDeletion(
        record: DownloadRecord,
        operation: DiagnosticOperation,
        command: suspend (DownloadRecord) -> DownloadDeletionResult,
    ) {
        if (
            state.value.inFlightDownloadId != null ||
            state.value.isBulkResumeInFlight ||
            state.value.isQueueWakeInFlight
        ) {
            return
        }
        scope.launch {
            reduce(TvDownloadsChange.CommandStarted(record.downloadId.value))
            val result =
                try {
                    withContext(workDispatcher) { command(record) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    logFailure("deletion", operation, error)
                    null
                }
            reduce(TvDownloadsChange.DeletionFinished(result))
            refreshStorage()
        }
    }

    private fun findRecord(
        downloadId: String,
        attemptGeneration: Long? = null,
    ): DownloadRecord? =
        records.firstOrNull { record ->
            record.downloadId.value == downloadId &&
                (attemptGeneration == null || record.attemptGeneration == attemptGeneration)
        }

    private fun isProjectedAsLeased(downloadId: String): Boolean {
        for (section in state.value.sections) {
            for (row in section.rows) {
                if (row.id == downloadId) return row.isLeased
            }
        }
        return false
    }

    private suspend fun hasPlayableArtifact(record: DownloadRecord): Boolean =
        try {
            getOfflinePlaybackPlan(accountIdentity, record.downloadId)?.attemptGeneration == record.attemptGeneration
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            logFailure("offline-artifact", DiagnosticOperation.DownloadLoad, error)
            false
        }

    private suspend fun hasActiveLease(record: DownloadRecord): Boolean =
        try {
            isDownloadArtifactLeased.forRecord(accountIdentity, record)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            logFailure("lease", DiagnosticOperation.DownloadLease, error)
            false
        }

    private fun staleCommand() {
        reduce(TvDownloadsChange.StaleConfirmation)
    }

    private fun logFailure(
        stage: String,
        operation: DiagnosticOperation,
        error: Throwable,
    ) {
        tvDownloadsLogger.w {
            formatSafeFailureDiagnostic(
                stage = stage,
                event = "failed",
                operation = operation,
                throwable = error,
            )
        }
    }
}

internal data class TvDownloadsProjection(
    val sections: List<TvDownloadSection>,
    val hasPausedDownloads: Boolean,
    val hasQueuedDownloads: Boolean,
)

private val tvDownloadsLogger = diagnosticLogger(DiagnosticTag.DownloadsViewModel)
private const val STORAGE_REFRESH_DELAY_MS = 500L
