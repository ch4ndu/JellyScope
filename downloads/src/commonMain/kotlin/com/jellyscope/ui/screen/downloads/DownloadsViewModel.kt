// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.coroutines.platformIoDispatcher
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
import com.jellyscope.core.domain.model.DownloadId
import com.jellyscope.core.domain.model.DownloadRecord
import com.jellyscope.core.domain.model.DownloadState
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.OfflineArtworkRole
import com.jellyscope.core.domain.model.OfflinePersonCreditType
import com.jellyscope.core.domain.model.OfflinePersonSnapshot
import com.jellyscope.core.domain.model.OfflineTrackKind
import com.jellyscope.core.domain.model.OfflineTrackSnapshot
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.GetDownloadSettingsUseCase
import com.jellyscope.core.domain.usecase.GetDownloadUsageUseCase
import com.jellyscope.core.domain.usecase.IsDownloadArtifactLeasedUseCase
import com.jellyscope.core.domain.usecase.ObserveDownloadsUseCase
import com.jellyscope.core.domain.usecase.ReadDownloadArtworkUseCase
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.ui.component.MediaCardKind
import com.jellyscope.ui.component.MediaCardUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.round

enum class DownloadsSectionKind {
    Completed,
    Active,
    Queued,
    Paused,
    Failed,
}

data class DownloadsSection(
    val kind: DownloadsSectionKind,
    val records: List<DownloadRecord>,
)

fun downloadSections(records: List<DownloadRecord>): List<DownloadsSection> = downloadSections(records, emptyList())

private fun downloadSections(
    records: List<DownloadRecord>,
    previous: List<DownloadsSection>,
): List<DownloadsSection> {
    val grouped =
        records.groupBy { record ->
            when (record.state) {
                DownloadState.Completed -> DownloadsSectionKind.Completed
                DownloadState.Downloading,
                DownloadState.Finalizing,
                -> DownloadsSectionKind.Active
                DownloadState.Queued -> DownloadsSectionKind.Queued
                DownloadState.Paused,
                DownloadState.BlockedByQuota,
                -> DownloadsSectionKind.Paused
                DownloadState.Failed -> DownloadsSectionKind.Failed
                DownloadState.NotDownloaded -> null
            }
        }
    return DownloadsSectionKind.entries.mapNotNull { kind ->
        val rows = grouped[kind] ?: return@mapNotNull null
        previous.firstOrNull { it.kind == kind && it.records == rows } ?: DownloadsSection(kind, rows)
    }
}

/** Presentation-ready local facts; the source row remains the only durable authority. */
data class DownloadDetailUi(
    val record: DownloadRecord,
    val card: MediaCardUi,
    val expectedBytes: Long,
    val progressFraction: Float?,
    val chapters: List<OfflineChapterUi>,
    val audioTracks: List<OfflineTrackSnapshot>,
    val subtitleTracks: List<OfflineTrackSnapshot>,
    val cast: List<OfflinePersonSnapshot>,
    val crew: List<OfflinePersonSnapshot>,
    val otherPeople: List<OfflinePersonSnapshot>,
    val backend: OfflineBackendUi,
)

data class OfflineChapterUi(
    val name: String,
    val startMs: Long,
)

data class OfflineBackendUi(
    val container: String?,
    val videoCodec: String?,
    val audioCodec: String?,
    val videoWidth: Int?,
    val videoHeight: Int?,
    val frameRateLabel: String?,
    val isHdrOrDolbyVision: Boolean,
)

fun DownloadsUiState.detailUi(downloadId: DownloadId): DownloadDetailUi? = detailsByDownloadId[downloadId]

fun DownloadsUiState.downloadGridSemanticIndex(downloadId: DownloadId): Int? {
    var offset = 0
    for (section in sections) {
        val index = section.records.indexOfFirst { it.downloadId == downloadId }
        if (index >= 0) return offset + index
        offset += section.records.size
    }
    return null
}

fun DownloadsUiState.downloadGridRestoreSlot(
    downloadId: DownloadId,
    fallbackSemanticIndex: Int?,
): Int? {
    var index = downloadGridSemanticIndex(downloadId) ?: fallbackSemanticIndex?.coerceAtLeast(0) ?: return null
    var slot = 1 // Storage card.
    if (records.any { record -> record.state == DownloadState.Paused }) slot += 1
    for (section in sections) {
        slot += 1 // Section heading.
        if (index < section.records.size) return slot + index
        index -= section.records.size
        slot += section.records.size
    }
    return if (sections.isEmpty()) null else slot - 1
}

private fun downloadDetailUi(
    record: DownloadRecord,
    previous: DownloadDetailUi?,
): DownloadDetailUi {
    if (previous != null && previous.record == record) return previous
    val expectedBytes =
        maxOf(
            record.request.expectedSourceBytes ?: 0L,
            record.reservationBytes,
            record.request.admissionEstimateBytes,
            record.physicalBytes,
        )
    val snapshot = record.request.snapshot
    val progress = expectedBytes.takeIf { it > 0L }?.let { (record.physicalBytes.toFloat() / it).coerceIn(0f, 1f) }
    val cardProgress =
        if (record.state == DownloadState.Completed) {
            snapshot.durationMs?.takeIf { record.localResumePositionMs > 0L }?.let { duration ->
                (record.localResumePositionMs.toFloat() / duration).coerceIn(0f, 1f)
            }
        } else {
            progress
        }
    if (previous != null &&
        previous.record.attemptGeneration == record.attemptGeneration &&
        previous.record.request.snapshot == snapshot
    ) {
        return previous.copy(
            record = record,
            card = previous.card.copy(progressFraction = cardProgress, watched = record.localWatched),
            expectedBytes = expectedBytes,
            progressFraction = progress,
        )
    }
    return DownloadDetailUi(
        record = record,
        card =
            MediaCardUi(
                id = record.downloadId.value,
                title = snapshot.title,
                subtitle = snapshot.seriesName ?: snapshot.detail?.productionYear?.toString(),
                progressFraction = cardProgress,
                watched = record.localWatched,
                unplayedCount = null,
                imageUrl = null,
                kind = if (snapshot.itemKind == MediaKind.Episode) MediaCardKind.Episode else MediaCardKind.Movie,
            ),
        expectedBytes = expectedBytes,
        progressFraction = progress,
        chapters =
            snapshot.chapters.map { chapter ->
                OfflineChapterUi(
                    name = chapter.name,
                    startMs = chapter.startTicks / TICKS_PER_MILLISECOND,
                )
            },
        audioTracks = snapshot.downloadTracks(OfflineTrackKind.Audio, snapshot.selectedAudioTrack),
        subtitleTracks = snapshot.downloadTracks(OfflineTrackKind.Subtitle, snapshot.selectedSubtitleTrack),
        cast =
            snapshot.detail
                ?.people
                .orEmpty()
                .filter { person -> person.creditType == OfflinePersonCreditType.Cast },
        crew =
            snapshot.detail
                ?.people
                .orEmpty()
                .filter { person -> person.creditType == OfflinePersonCreditType.Crew },
        otherPeople =
            snapshot.detail
                ?.people
                .orEmpty()
                .filter { person -> person.creditType == OfflinePersonCreditType.Other },
        backend =
            OfflineBackendUi(
                container = snapshot.backendSource.container,
                videoCodec = snapshot.backendSource.videoCodec,
                audioCodec = snapshot.backendSource.audioCodec,
                videoWidth = snapshot.backendSource.videoWidth,
                videoHeight = snapshot.backendSource.videoHeight,
                frameRateLabel = snapshot.backendSource.videoFrameRate.toDownloadFrameRateLabel(),
                isHdrOrDolbyVision = snapshot.backendSource.isHdrOrDolbyVision,
            ),
    )
}

private fun Double?.toDownloadFrameRateLabel(): String? =
    this
        ?.takeIf { rate -> rate.isFinite() && rate > 0.0 }
        ?.let { rate -> (round(rate * 1_000.0) / 1_000.0).toString() }

private fun com.jellyscope.core.domain.model.OfflineMediaSnapshot.downloadTracks(
    kind: OfflineTrackKind,
    selected: OfflineTrackSnapshot?,
): List<OfflineTrackSnapshot> =
    buildList {
        selected?.takeIf { track -> track.kind == kind }?.let(::add)
        embeddedTracks
            .asSequence()
            .filter { track -> track.kind == kind && track != selected }
            .forEach(::add)
    }

sealed interface DownloadsUiError {
    data object LoadFailed : DownloadsUiError

    data object CommandRejected : DownloadsUiError

    data object QuotaRejected : DownloadsUiError

    data object ArtifactInUse : DownloadsUiError
}

/** The shared detail route can borrow the list owner without keeping storage totals live. */
enum class DownloadUsageScope {
    ViewModel,
    ResumedList,
}

/** Durable, account-scoped download state behind UseCases and Actions. */
class DownloadsViewModel(
    private val session: Session,
    private val observeDownloadsUseCase: ObserveDownloadsUseCase,
    private val getDownloadUsageUseCase: GetDownloadUsageUseCase,
    private val getDownloadSettingsUseCase: GetDownloadSettingsUseCase,
    private val configureDownloadQuotaAction: ConfigureDownloadQuotaAction,
    private val pauseDownloadAction: PauseDownloadAction,
    private val resumeDownloadAction: ResumeDownloadAction,
    private val resumePausedDownloadsAction: ResumePausedDownloadsAction,
    private val retryDownloadAction: RetryDownloadAction,
    private val wakeDownloadsQueueAction: WakeDownloadsQueueAction,
    private val cancelDownloadAction: CancelDownloadAction,
    private val deleteDownloadAction: DeleteDownloadAction,
    private val isDownloadArtifactLeasedUseCase: IsDownloadArtifactLeasedUseCase? = null,
    private val readDownloadArtworkUseCase: ReadDownloadArtworkUseCase? = null,
    private val workDispatcher: CoroutineDispatcher = platformIoDispatcher(),
    usageScope: DownloadUsageScope = DownloadUsageScope.ViewModel,
) : ViewModel() {
    private val accountIdentity: AccountIdentity = session.accountIdentity()
    private val _state = MutableStateFlow(DownloadsUiState())
    val state: StateFlow<DownloadsUiState> = _state.asStateFlow()
    private val usageRefreshRequests = Channel<Unit>(Channel.CONFLATED)
    private var usageConsumers = if (usageScope == DownloadUsageScope.ViewModel) 1 else 0
    private var quotaRefreshPending = false
    private var leaseRefreshJob: Job? = null

    private val needsUsageRefresh: Boolean
        get() = usageConsumers > 0 || quotaRefreshPending

    /**
     * Call on Main when the list resumes, before [DownloadsIntent.Refresh].
     * Invoke the returned function exactly once on Main when the list pauses or leaves composition.
     */
    fun observeUsage(): () -> Unit {
        usageConsumers++
        return { usageConsumers-- }
    }

    fun accept(intent: DownloadsIntent) {
        when (intent) {
            DownloadsIntent.Refresh -> refresh()
            DownloadsIntent.WakeQueueOnScreenResume -> wakeQueueOnScreenResume()
            is DownloadsIntent.ConfigureQuota -> configureQuota(intent.quotaBytes)
            is DownloadsIntent.Pause -> pause(intent.downloadId)
            is DownloadsIntent.Resume -> resume(intent.downloadId)
            DownloadsIntent.ResumePausedDownloads -> resumePausedDownloads()
            is DownloadsIntent.Retry -> retry(intent.downloadId)
            is DownloadsIntent.Cancel -> cancel(intent.downloadId)
            is DownloadsIntent.Delete -> delete(intent.downloadId)
        }
    }

    private fun reduce(change: DownloadsChange) {
        _state.update { current -> reduceDownloads(current, change) }
    }

    init {
        viewModelScope.launch {
            for (request in usageRefreshRequests) {
                if (!needsUsageRefresh) continue
                quotaRefreshPending = false
                refreshUsageNow()
                delay(USAGE_REFRESH_COOLDOWN_MS)
            }
        }
        // Overlay playback and deferred teardown can change leases without a screen resume or record update.
        isDownloadArtifactLeasedUseCase?.let { leaseUseCase ->
            viewModelScope.launch {
                leaseUseCase.leaseRevision.collect { requestLeaseRefresh() }
            }
        }
        observeRecords()
        requestUsageRefresh()
    }

    private fun observeRecords() {
        reduce(DownloadsChange.RecordsLoading)
        viewModelScope.launch {
            flow { emitAll(observeDownloadsUseCase(accountIdentity)) }
                .catch { exception ->
                    if (exception is CancellationException) throw exception
                    downloadsViewModelLogger.w {
                        formatSafeFailureDiagnostic(
                            stage = "observe",
                            event = "failed",
                            operation = DiagnosticOperation.DownloadObserve,
                            throwable = exception,
                        )
                    }
                    reduce(DownloadsChange.RecordsFailed)
                }.collect { records ->
                    val previous = _state.value
                    val projection = withContext(workDispatcher) { projectRecords(records, previous) }
                    _state.update { current -> projection.applyTo(current) }
                    requestUsageRefresh()
                    if (projection.completedArtifactsChanged) requestLeaseRefresh()
                }
        }
    }

    private fun refresh() {
        if (_state.value.recordsStatus == DownloadRecordsStatus.Failed) observeRecords()
        requestUsageRefresh()
        requestLeaseRefresh()
    }

    private fun wakeQueueOnScreenResume() {
        viewModelScope.launch {
            val failure =
                try {
                    withContext(workDispatcher) { wakeDownloadsQueueAction().exceptionOrNull() }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (exception: Throwable) {
                    exception
                }
            failure?.let { exception ->
                downloadsViewModelLogger.w {
                    formatSafeFailureDiagnostic(
                        stage = "scheduling-wake",
                        event = "failed",
                        operation = DiagnosticOperation.DownloadSchedulingWake,
                        throwable = exception,
                    )
                }
            }
        }
    }

    private fun configureQuota(quotaBytes: Long?) {
        viewModelScope.launch {
            reduce(DownloadsChange.QuotaStarted)
            try {
                withContext(workDispatcher) { configureDownloadQuotaAction(quotaBytes) }
                quotaRefreshPending = true
                requestUsageRefresh()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (exception: Throwable) {
                downloadsViewModelLogger.w {
                    formatSafeFailureDiagnostic(
                        stage = "quota",
                        event = "failed",
                        operation = DiagnosticOperation.DownloadQuota,
                        throwable = exception,
                    )
                }
                reduce(DownloadsChange.QuotaFailed)
            }
        }
    }

    private fun pause(downloadId: String) {
        findRecord(downloadId)?.let { record ->
            runCommand(downloadId, DiagnosticOperation.DownloadPause) {
                pauseDownloadAction(accountIdentity, record.downloadId)
            }
        }
    }

    private fun resume(downloadId: String) {
        findRecord(downloadId)?.let { record ->
            runCommand(downloadId, DiagnosticOperation.DownloadResume) {
                resumeDownloadAction(accountIdentity, record.downloadId)
            }
        }
    }

    private fun resumePausedDownloads() {
        if (_state.value.inFlightDownloadId != null || _state.value.isBulkResumeInFlight) return
        val pausedDownloadIds =
            _state.value.records
                .filter { record -> record.state == DownloadState.Paused }
                .map(DownloadRecord::downloadId)
        if (pausedDownloadIds.isEmpty()) return

        viewModelScope.launch {
            reduce(DownloadsChange.BulkResumeStarted)
            val result =
                try {
                    withContext(workDispatcher) { resumePausedDownloadsAction(accountIdentity, pausedDownloadIds) }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (exception: Throwable) {
                    downloadsViewModelLogger.w {
                        formatSafeFailureDiagnostic(
                            stage = "bulk-resume",
                            event = "failed",
                            operation = DiagnosticOperation.DownloadResumeAll,
                            throwable = exception,
                        )
                    }
                    null
                }
            if (result != null && result != DownloadCommandResult.Applied) {
                downloadsViewModelLogger.w {
                    "stage=bulk-resume event=rejected operation=${DiagnosticOperation.DownloadResumeAll.wireValue} " +
                        "result=${result.diagnosticValue()}"
                }
            }
            reduce(DownloadsChange.BulkResumeFinished(result))
            requestUsageRefresh()
        }
    }

    private fun retry(downloadId: String) {
        findRecord(downloadId)?.let { record ->
            runCommand(downloadId, DiagnosticOperation.DownloadRetry) {
                retryDownloadAction(accountIdentity, record.downloadId)
            }
        }
    }

    private fun cancel(downloadId: String) {
        findRecord(downloadId)?.let { record ->
            runDeletion(downloadId, DiagnosticOperation.DownloadCancel) {
                cancelDownloadAction(accountIdentity, record.downloadId)
            }
        }
    }

    private fun delete(downloadId: String) {
        findRecord(downloadId)?.let { record ->
            runDeletion(downloadId, DiagnosticOperation.DownloadDelete) {
                deleteDownloadAction(accountIdentity, record.downloadId)
            }
        }
    }

    /**
     * Loads one local presentation image for a currently rendered card or detail view. The
     * composable owns the call lifecycle, so changing account, item, generation, or role cancels
     * the old read before it can update the newly rendered image.
     */
    suspend fun readArtwork(
        downloadId: DownloadId,
        role: OfflineArtworkRole,
    ): ByteArray? {
        val reader = readDownloadArtworkUseCase ?: return null
        return try {
            withContext(workDispatcher) { reader(accountIdentity, downloadId, role) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (exception: Throwable) {
            downloadsViewModelLogger.w {
                formatSafeFailureDiagnostic(
                    stage = "presentation-read",
                    event = "failed",
                    operation = DiagnosticOperation.DownloadLoad,
                    throwable = exception,
                )
            }
            null
        }
    }

    private fun findRecord(downloadId: String): DownloadRecord? =
        _state.value.records.firstOrNull { record -> record.downloadId.value == downloadId }

    private fun runCommand(
        downloadId: String,
        operation: DiagnosticOperation,
        command: suspend () -> DownloadCommandResult,
    ) {
        if (_state.value.inFlightDownloadId != null || _state.value.isBulkResumeInFlight) {
            return
        }
        viewModelScope.launch {
            reduce(DownloadsChange.CommandStarted(downloadId))
            val result =
                try {
                    withContext(workDispatcher) { command() }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (exception: Throwable) {
                    downloadsViewModelLogger.w {
                        formatSafeFailureDiagnostic(
                            stage = "command",
                            event = "failed",
                            operation = operation,
                            throwable = exception,
                        )
                    }
                    null
                }
            reduce(DownloadsChange.CommandFinished(result))
            requestUsageRefresh()
        }
    }

    private fun runDeletion(
        downloadId: String,
        operation: DiagnosticOperation,
        command: suspend () -> DownloadDeletionResult,
    ) {
        if (_state.value.inFlightDownloadId != null || _state.value.isBulkResumeInFlight) {
            return
        }
        viewModelScope.launch {
            reduce(DownloadsChange.CommandStarted(downloadId))
            val result =
                try {
                    withContext(workDispatcher) { command() }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (exception: Throwable) {
                    downloadsViewModelLogger.w {
                        formatSafeFailureDiagnostic(
                            stage = "deletion",
                            event = "failed",
                            operation = operation,
                            throwable = exception,
                        )
                    }
                    null
                }
            reduce(DownloadsChange.DeletionFinished(result))
            requestUsageRefresh()
        }
    }

    private fun requestUsageRefresh() {
        if (needsUsageRefresh) usageRefreshRequests.trySend(Unit)
    }

    private fun requestLeaseRefresh() {
        val leaseUseCase = isDownloadArtifactLeasedUseCase ?: return
        leaseRefreshJob?.cancel()
        val completed = _state.value.sections.completedRecords()
        if (completed.isEmpty()) return
        val revision = leaseUseCase.leaseRevision.value
        leaseRefreshJob =
            viewModelScope.launch {
                val leased =
                    withContext(workDispatcher) {
                        buildSet<String> {
                            for (record in completed) {
                                ensureActive()
                                if (record.businessKey.accountIdentity != accountIdentity) continue
                                if (leaseUseCase.isLeased(record)) add(record.downloadId.value)
                            }
                        }
                    }
                ensureActive()
                _state.update { current ->
                    if (leaseUseCase.leaseRevision.value != revision) return@update current
                    reduceDownloads(current, DownloadsChange.LeasesUpdated(leased))
                }
            }
    }

    private suspend fun IsDownloadArtifactLeasedUseCase.isLeased(record: DownloadRecord): Boolean =
        try {
            forRecord(accountIdentity, record)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (exception: Throwable) {
            downloadsViewModelLogger.w {
                formatSafeFailureDiagnostic(
                    stage = "lease",
                    event = "failed",
                    operation = DiagnosticOperation.DownloadLease,
                    throwable = exception,
                )
            }
            false
        }

    private suspend fun refreshUsageNow() {
        reduce(DownloadsChange.UsageStarted)
        val usage =
            try {
                withContext(workDispatcher) { getDownloadUsageUseCase(accountIdentity) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (exception: Throwable) {
                downloadsViewModelLogger.w {
                    formatSafeFailureDiagnostic(
                        stage = "usage",
                        event = "failed",
                        operation = DiagnosticOperation.GetDownloadUsage,
                        throwable = exception,
                    )
                }
                reduce(DownloadsChange.UsageFailed)
                return
            }
        val settings =
            try {
                withContext(workDispatcher) { getDownloadSettingsUseCase() }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (exception: Throwable) {
                downloadsViewModelLogger.w {
                    formatSafeFailureDiagnostic(
                        stage = "settings",
                        event = "failed",
                        operation = DiagnosticOperation.GetDownloadSettings,
                        throwable = exception,
                    )
                }
                reduce(DownloadsChange.UsageFailed)
                return
            }
        reduce(DownloadsChange.UsageUpdated(usage, settings))
    }
}

private const val USAGE_REFRESH_COOLDOWN_MS = 500L
private const val TICKS_PER_MILLISECOND = 10_000L

private data class DownloadRecordsProjection(
    val update: DownloadsChange.RecordsUpdated,
    val completedArtifactsChanged: Boolean,
) {
    fun applyTo(current: DownloadsUiState): DownloadsUiState {
        val next = reduceDownloads(current, update)
        if (!completedArtifactsChanged || current.leasedDownloadIds.isEmpty()) return next

        // A hint belongs to one generation, even when its download ID survives replacement.
        val retained =
            current.leasedDownloadIds.filterTo(mutableSetOf()) { id ->
                val downloadId = DownloadId(id)
                current.detailUi(downloadId)?.record.sameCompletedArtifact(next.detailUi(downloadId)?.record)
            }
        if (retained.size == current.leasedDownloadIds.size) return next
        return reduceDownloads(next, DownloadsChange.LeasesUpdated(retained))
    }
}

private fun projectRecords(
    records: List<DownloadRecord>,
    previous: DownloadsUiState,
): DownloadRecordsProjection {
    val sections = downloadSections(records, previous.sections)
    val completed = sections.completedRecords()
    val oldCompleted = previous.sections.completedRecords()
    val completedArtifactsChanged =
        when {
            completed === oldCompleted -> false
            completed.size != oldCompleted.size -> true
            else -> completed.any { record -> !record.sameCompletedArtifact(previous.detailUi(record.downloadId)?.record) }
        }
    return DownloadRecordsProjection(
        update =
            DownloadsChange.RecordsUpdated(
                records = records,
                sections = sections,
                detailsByDownloadId =
                    records.associateBy(DownloadRecord::downloadId) { record ->
                        downloadDetailUi(record, previous.detailUi(record.downloadId))
                    },
            ),
        completedArtifactsChanged = completedArtifactsChanged,
    )
}

private fun List<DownloadsSection>.completedRecords(): List<DownloadRecord> =
    firstOrNull { it.kind == DownloadsSectionKind.Completed }?.records.orEmpty()

private fun DownloadRecord?.sameCompletedArtifact(other: DownloadRecord?): Boolean =
    this?.state == DownloadState.Completed &&
        other?.state == DownloadState.Completed &&
        downloadId == other.downloadId &&
        businessKey.accountIdentity == other.businessKey.accountIdentity &&
        attemptGeneration == other.attemptGeneration

private fun DownloadCommandResult.diagnosticValue(): String =
    when (this) {
        DownloadCommandResult.Applied -> "Applied"
        DownloadCommandResult.NotFound -> "NotFound"
        DownloadCommandResult.AccountNotOwned -> "AccountNotOwned"
        DownloadCommandResult.RemovalInProgress -> "RemovalInProgress"
        DownloadCommandResult.ActiveAttemptUnavailable -> "ActiveAttemptUnavailable"
        DownloadCommandResult.SchedulingRejected -> "SchedulingRejected"
        DownloadCommandResult.InvalidState -> "InvalidState"
    }

private val downloadsViewModelLogger = diagnosticLogger(DiagnosticTag.DownloadsViewModel)
