// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tvos.presenter

import com.jellyscope.core.domain.action.UpdateDownloadedPlaybackAction
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.DownloadId
import com.jellyscope.core.domain.model.DownloadRecord
import com.jellyscope.core.domain.model.DownloadSubtitleSelection
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.playback.AudioActivationState
import com.jellyscope.core.domain.playback.AudioActivationTarget
import com.jellyscope.core.domain.playback.EmbeddedAudioSelection
import com.jellyscope.core.domain.playback.EmbeddedSubtitleSelection
import com.jellyscope.core.domain.playback.LocalSubtitleKind
import com.jellyscope.core.domain.playback.OfflinePrepareResult
import com.jellyscope.core.domain.playback.PlannedSubtitle
import com.jellyscope.core.domain.playback.PlaybackDiagnostic
import com.jellyscope.core.domain.playback.PlaybackDiagnosticEvent
import com.jellyscope.core.domain.playback.PlaybackDiagnosticPlatform
import com.jellyscope.core.domain.playback.PlaybackDiagnosticStage
import com.jellyscope.core.domain.playback.PlaybackError
import com.jellyscope.core.domain.playback.PlaybackPlan
import com.jellyscope.core.domain.playback.PlaybackState
import com.jellyscope.core.domain.playback.PlaybackStatus
import com.jellyscope.core.domain.playback.PlayerBackend
import com.jellyscope.core.domain.playback.PlayerController
import com.jellyscope.core.domain.playback.PlayerControllerCandidate
import com.jellyscope.core.domain.playback.StreamMode
import com.jellyscope.core.domain.playback.SubtitleActivationIdentity
import com.jellyscope.core.domain.playback.SubtitleActivationState
import com.jellyscope.core.domain.playback.SubtitleDeliveryMethod
import com.jellyscope.core.domain.playback.SubtitleKind
import com.jellyscope.core.domain.playback.buildOfflinePlaybackPlan
import com.jellyscope.core.domain.playback.formatPlaybackDiagnostic
import com.jellyscope.core.domain.playback.jellyfinSubtitleTarget
import com.jellyscope.core.domain.playback.playbackExceptionType
import com.jellyscope.core.domain.playback.withSubtitleActivationTarget
import com.jellyscope.core.domain.usecase.GetOfflinePlaybackPlanUseCase
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.runCatchingCancellable
import com.jellyscope.tvos.bridge.WatchHandle
import com.jellyscope.tvos.bridge.watchIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Owns local-only VLCKit playback for one download. Swift sends controls on Main and
 * calls [close] to release the player while the final progress write drains independently.
 */
class TvOfflinePlaybackPresenter(
    private val request: TvOfflinePlaybackRequest,
    val startWithPlaybackInfoOverlay: Boolean,
    val showsClock: Boolean = true,
    private val getOfflinePlaybackPlan: GetOfflinePlaybackPlanUseCase,
    private val updateDownloadedPlayback: UpdateDownloadedPlaybackAction,
    private val deviceProfileProvider: com.jellyscope.core.domain.playback.DeviceProfileProvider,
    private val playerControllerFactory: () -> PlayerController,
    private val dispatchers: TvosDispatchers,
) : TvPresenter(dispatchers) {
    private val tvPlaybackDiagnosticLogger = diagnosticLogger(DiagnosticTag.TvPlaybackSessionPresenter)
    private val accountIdentity = request.session.accountIdentity()
    private val _state = MutableStateFlow(TvOfflinePlaybackUiState())
    val state: StateFlow<TvOfflinePlaybackUiState> = _state.asStateFlow()

    internal val surfaceController: PlayerController?
        get() = installedController

    private val persistenceScope = CoroutineScope(SupervisorJob() + dispatchers.work)
    private val persistenceCommands = Channel<TvOfflinePersistenceCommand>(Channel.UNLIMITED)
    private var ownedController: TvOfflineOwnedController? = null
    private val installedController: PlayerController?
        get() = ownedController?.controller
    private var preparedSource: TvOfflinePreparedSource? = null
    private var plan: PlaybackPlan? = null
    private var startJob: Job? = null
    private var observeJob: Job? = null
    private var diagnosticsVisible = false
    private var diagnosticsJob: Job? = null
    private var reprepareJob: Job? = null
    private var started = false
    private var closed = false
    private var launchGeneration = 0L
    private var playerIdentity = 0L
    private var audioRequestId = 0L
    private var subtitleRequestId = 0L
    private var lastPersistedPositionMs = 0L
    private var completedPersisted = false
    private var initialOfflineSidecar: PlannedSubtitle.OfflineSidecar? = null
    private var subtitleReprepareGeneration = 0L
    private var reprepareIntent: TvOfflineReprepareIntent? = null
    private val awaitingReplacement: Boolean
        get() = reprepareIntent?.replacementMediaPrepared == false

    init {
        persistenceScope.launch {
            for (command in persistenceCommands) {
                when (command) {
                    is TvOfflinePersistenceCommand.Update ->
                        runCatching {
                            updateDownloadedPlayback(
                                accountIdentity = command.accountIdentity,
                                downloadId = command.downloadId,
                                expectedAttemptGeneration = command.attemptGeneration,
                                resumePositionMs = command.positionMs,
                                watched = command.watched,
                            )
                        }
                    TvOfflinePersistenceCommand.Close -> break
                }
            }
            persistenceCommands.close()
            persistenceScope.cancel()
        }
    }

    private fun reduce(change: TvOfflinePlaybackChange) = reduce { change }

    private fun reduce(change: () -> TvOfflinePlaybackChange) {
        _state.update { current -> reduceTvOfflinePlayback(current, change()) }
    }

    fun accept(intent: TvOfflinePlaybackIntent) {
        when (intent) {
            TvOfflinePlaybackIntent.Start -> start()
            TvOfflinePlaybackIntent.Retry -> retry()
            TvOfflinePlaybackIntent.Play -> play()
            TvOfflinePlaybackIntent.Pause -> pause()
            TvOfflinePlaybackIntent.TogglePlayPause -> togglePlayPause()
            is TvOfflinePlaybackIntent.SeekTo -> seekTo(intent.positionMs)
            is TvOfflinePlaybackIntent.SelectAudio -> selectAudio(intent.streamIndex)
            is TvOfflinePlaybackIntent.SelectSubtitle -> selectSubtitle(intent.streamIndex)
            is TvOfflinePlaybackIntent.SeekToChapter -> seekToChapter(intent.index)
            is TvOfflinePlaybackIntent.SetPlaybackSpeed -> setPlaybackSpeed(intent.speed)
            is TvOfflinePlaybackIntent.SetDiagnosticsVisible -> setDiagnosticsVisible(intent.visible)
        }
    }

    fun watchState(onChange: (TvOfflinePlaybackUiState) -> Unit): WatchHandle = state.watchIn(scope, onChange)

    fun watchControls(onChange: (TvOfflinePlaybackUiState) -> Unit): WatchHandle {
        var previous: TvOfflinePlaybackUiState? = null
        return state.watchIn(scope) { current ->
            if (previous?.copy(positionMs = current.positionMs, bufferedPositionMs = current.bufferedPositionMs) != current) {
                previous = current
                onChange(current)
            }
        }
    }

    private fun start() {
        if (started || closed) return
        started = true
        val expectedGeneration = ++launchGeneration
        startJob =
            scope.launch {
                val candidateOwner = PlayerControllerCandidate()
                try {
                    val downloadId = runCatching { DownloadId(request.downloadId) }.getOrNull()
                    val offlineRecord =
                        downloadId?.let { id ->
                            withContext(dispatchers.work) {
                                getOfflinePlaybackPlan(accountIdentity, id)
                            }
                        }
                    if (offlineRecord == null || offlineRecord.businessKey.accountIdentity != accountIdentity) {
                        publishFailure(PlaybackError.OfflineArtifactUnavailable)
                        return@launch
                    }
                    val requiredBackend =
                        withContext(dispatchers.work) {
                            deviceProfileProvider.requiredOfflineBackend to deviceProfileProvider.availableBackends
                        }
                    if (
                        requiredBackend.first != PlayerBackend.VlcKit ||
                        PlayerBackend.VlcKit !in requiredBackend.second
                    ) {
                        publishFailure(PlaybackError.OfflinePlayerUnavailable(PlayerBackend.VlcKit))
                        return@launch
                    }
                    val initialSubtitleRequestId = ++subtitleRequestId
                    val source =
                        withContext(dispatchers.work) {
                            prepareOfflineSource(
                                record = offlineRecord,
                                accountIdentity = accountIdentity,
                                restart = request.restart,
                                subtitleActivationRequestId = initialSubtitleRequestId,
                            )
                        }
                    // Retry must revalidate the package before restoring a failed replacement.
                    val retryIntent =
                        reprepareIntent?.takeIf { plan?.offlineArtifactRef == source.initialPlan.offlineArtifactRef }
                    val retryPlan = retryIntent?.let { plan?.copy(startPositionMs = it.positionMs) }
                    val offlinePlan = decorateOfflinePlan(retryPlan ?: source.initialPlan)
                    val candidate =
                        withContext(dispatchers.work) {
                            candidateOwner.acquire(playerControllerFactory())
                        }
                    if (candidate.activeBackend != PlayerBackend.VlcKit) {
                        publishFailure(PlaybackError.OfflinePlayerUnavailable(PlayerBackend.VlcKit))
                        return@launch
                    }
                    val result = candidate.prepareOffline(offlinePlan)
                    currentCoroutineContext().ensureActive()
                    if (result is OfflinePrepareResult.Unavailable) {
                        publishFailure(result.error)
                        return@launch
                    }
                    applyOfflineSelections(candidate, offlinePlan)
                    if (closed || expectedGeneration != launchGeneration) return@launch
                    candidateOwner.transferTo { controller ->
                        ownedController = TvOfflineOwnedController(controller)
                    }
                    preparedSource = source
                    plan = offlinePlan
                    reprepareIntent = retryIntent?.copy(replacementMediaPrepared = true)
                    initialOfflineSidecar = source.initialPlan.plannedSubtitle as? PlannedSubtitle.OfflineSidecar
                    lastPersistedPositionMs = offlinePlan.startPositionMs
                    playerIdentity += 1L
                    observeController()
                    bindDiagnostics()
                    if (reprepareIntent?.playWhenReady == false) installedController?.pause() else installedController?.play()
                    publish(installedController?.playbackState?.value ?: return@launch)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Throwable) {
                    if (!closed && expectedGeneration == launchGeneration) {
                        publishFailure(PlaybackError.OfflinePlayerUnavailable(PlayerBackend.VlcKit), exception)
                    }
                } finally {
                    candidateOwner.releaseUntransferred()
                }
            }
    }

    private fun retry() {
        if (closed) return
        startJob?.cancel()
        observeJob?.cancel()
        reprepareJob?.cancel()
        subtitleReprepareGeneration += 1L
        releaseController()
        preparedSource = null
        if (reprepareIntent == null) plan = null
        initialOfflineSidecar = null
        completedPersisted = false
        started = false
        reduce(TvOfflinePlaybackChange.Reset)
        start()
    }

    private fun play() {
        val controller = installedController ?: return
        reprepareIntent = reprepareIntent?.copy(playWhenReady = true)
        if (!awaitingReplacement) controller.play()
    }

    private fun pause() {
        val controller = installedController ?: return
        reprepareIntent = reprepareIntent?.copy(playWhenReady = false)
        if (!awaitingReplacement) controller.pause()
        val positionMs = reprepareIntent?.positionMs ?: controller.playbackState.value.positionMs
        persistProgress(positionMs)
    }

    private fun togglePlayPause() {
        reprepareIntent?.let { intent ->
            if (intent.playWhenReady) pause() else play()
            return
        }
        when (installedController?.playbackState?.value?.status) {
            PlaybackStatus.Playing, PlaybackStatus.Buffering -> pause()
            PlaybackStatus.Paused, PlaybackStatus.Loading -> play()
            else -> Unit
        }
    }

    private fun seekTo(positionMs: Long) {
        val controller = installedController ?: return
        val duration = controller.playbackState.value.durationMs ?: state.value.durationMs
        val target = positionMs.coerceAtLeast(0L).let { value -> duration?.let(value::coerceAtMost) ?: value }
        reprepareIntent = reprepareIntent?.copy(positionMs = target)
        if (awaitingReplacement) {
            publish(state.value.copy(positionMs = target))
        } else {
            controller.seekTo(target)
        }
        persistProgress(target)
    }

    private fun selectAudio(streamIndex: Int) {
        val controller = installedController ?: return
        val currentPlan = plan ?: return
        val descriptor =
            currentPlan.embeddedAudioTracks.firstOrNull { track -> track.jellyfinStreamIndex == streamIndex }
                ?: return
        val target = AudioActivationTarget(++audioRequestId, currentPlan.itemId, streamIndex)
        plan = currentPlan.copy(selectedAudioStreamIndex = streamIndex, audioActivationTarget = target)
        if (awaitingReplacement) return
        controller.selectEmbeddedAudio(EmbeddedAudioSelection(target, descriptor))
        publish(controller.playbackState.value)
    }

    private fun selectSubtitle(streamIndex: Int?) {
        val controller = installedController ?: return
        val currentPlan = plan ?: return
        val replacementRequired = reprepareIntent != null
        if (streamIndex == null) {
            val updatedPlan =
                currentPlan.copy(
                    selectedSubtitleStreamIndex = null,
                    subtitleActivationTarget = null,
                    plannedSubtitle = PlannedSubtitle.Off,
                )
            if (replacementRequired) {
                reprepareWithSubtitle(updatedPlan)
                return
            }
            plan = updatedPlan
            controller.selectEmbeddedSubtitle(null)
            publish(controller.playbackState.value)
            return
        }
        val sidecar = initialOfflineSidecar
        if (
            sidecar != null &&
            streamIndex == preparedSource?.offlineSidecarChoiceKey
        ) {
            reprepareWithSubtitle(
                currentPlan.copy(
                    selectedSubtitleStreamIndex = null,
                    subtitleActivationTarget = sidecar.activationTarget,
                    plannedSubtitle = sidecar,
                ),
            )
            return
        }
        val descriptor =
            currentPlan.embeddedSubtitleTracks.firstOrNull { track -> track.jellyfinStreamIndex == streamIndex }
                ?: return
        val target =
            jellyfinSubtitleTarget(
                requestId = ++subtitleRequestId,
                itemId = currentPlan.itemId,
                streamIndex = streamIndex,
                kind = LocalSubtitleKind.EmbeddedText,
            )
        val plannedSubtitle =
            PlannedSubtitle.Track(
                streamIndex = streamIndex,
                embeddedTrack = descriptor,
                deliveryMethod = SubtitleDeliveryMethod.Embed,
                kind = SubtitleKind.Text,
                activationTarget = target,
                normalizedFormat = descriptor.codec,
            )
        val updatedPlan =
            currentPlan.copy(
                selectedSubtitleStreamIndex = streamIndex,
                subtitleActivationTarget = target,
                plannedSubtitle = plannedSubtitle,
            )
        if (replacementRequired) {
            reprepareWithSubtitle(updatedPlan)
            return
        }
        plan = updatedPlan
        controller.selectEmbeddedSubtitle(EmbeddedSubtitleSelection(target, descriptor))
        publish(controller.playbackState.value)
    }

    private fun seekToChapter(index: Int) {
        val chapter = plan?.chapters?.getOrNull(index) ?: return
        seekTo(chapter.startMs)
    }

    private fun setPlaybackSpeed(speed: Float) {
        val controller = installedController ?: return
        if (!speed.isFinite() || speed !in tvPlaybackSpeedValues) return
        plan = plan?.copy(playbackSpeed = speed)
        if (awaitingReplacement) {
            val choices = preparedSource?.playbackSpeedChoicesBySpeed?.get(speed) ?: return
            publish(state.value.copy(playbackSpeed = speed, playbackSpeedChoices = choices))
            return
        }
        controller.setPlaybackSpeed(speed)
        publish(controller.playbackState.value.copy(playbackSpeed = speed))
    }

    private fun setDiagnosticsVisible(visible: Boolean) {
        diagnosticsVisible = visible
        bindDiagnostics()
    }

    private fun bindDiagnostics() {
        diagnosticsJob?.cancel()
        diagnosticsJob = null
        val controller = installedController
        if (closed || !diagnosticsVisible || controller == null) {
            if (state.value.diagnostics.isNotEmpty()) reduce(TvOfflinePlaybackChange.DiagnosticsHidden)
            return
        }
        diagnosticsJob =
            scope.launch {
                controller.runtimeDiagnostics.collect { runtime ->
                    if (closed || !diagnosticsVisible || installedController !== controller) return@collect
                    reduce {
                        TvOfflinePlaybackChange.DiagnosticsLoaded(
                            tvPlaybackDiagnosticRows(
                                backend = controller.activeBackend,
                                plan = plan,
                                playbackState = controller.playbackState.value,
                                runtime = runtime,
                            ),
                        )
                    }
                }
            }
    }

    override fun close() {
        if (closed) return
        closed = true
        launchGeneration += 1L
        startJob?.cancel()
        observeJob?.cancel()
        reprepareJob?.cancel()
        val currentState = installedController?.playbackState?.value
        if (!completedPersisted && currentState != null) {
            persistProgress(reprepareIntent?.positionMs ?: currentState.positionMs)
        }
        persistenceCommands.trySend(TvOfflinePersistenceCommand.Close)
        releaseController()
        super.close()
    }

    private fun observeController() {
        val controller = installedController ?: return
        val expectedPlayerIdentity = playerIdentity
        observeJob =
            scope.launch {
                controller.playbackState.collect { playbackState ->
                    // VLC stops the outgoing media before acquiring the replacement lease.
                    if (awaitingReplacement) return@collect
                    val source = preparedSource ?: return@collect
                    val currentPlan = plan ?: return@collect
                    val expectedReprepareGeneration = subtitleReprepareGeneration
                    val expectedReprepareIntent = reprepareIntent
                    val resumedFromReprepare = expectedReprepareIntent?.hasResumed(playbackState) == true
                    val contentPlaybackState = expectedReprepareIntent?.project(playbackState) ?: playbackState
                    val playerInstalled = ownedController != null
                    val backend = controller.activeBackend
                    val subtitleStyleSupported = controller.appliesSubtitleStyle
                    val projectedState =
                        withContext(dispatchers.work) {
                            source.project(
                                playbackState = contentPlaybackState,
                                plan = currentPlan,
                                playerInstalled = playerInstalled,
                                playerIdentity = expectedPlayerIdentity,
                                backend = backend,
                                subtitleStyleSupported = subtitleStyleSupported,
                            )
                        }
                    if (
                        closed ||
                        playerIdentity != expectedPlayerIdentity ||
                        installedController !== controller ||
                        preparedSource !== source ||
                        plan !== currentPlan ||
                        subtitleReprepareGeneration != expectedReprepareGeneration ||
                        reprepareIntent !== expectedReprepareIntent
                    ) {
                        return@collect
                    }
                    if (resumedFromReprepare) {
                        reprepareIntent = null
                    }
                    onPlaybackState(contentPlaybackState, projectedState)
                }
            }
    }

    private fun onPlaybackState(
        playbackState: PlaybackState,
        projectedState: TvOfflinePlaybackUiState,
    ) {
        if (playbackState.status == PlaybackStatus.Completed && !completedPersisted) {
            reprepareIntent = null
            completedPersisted = true
            persistProgress(positionMs = 0L, watched = true)
        } else if (
            playbackState.status == PlaybackStatus.Playing &&
            abs(playbackState.positionMs - lastPersistedPositionMs) >= OFFLINE_PROGRESS_INTERVAL_MS
        ) {
            persistProgress(playbackState.positionMs)
        } else if (playbackState.status == PlaybackStatus.Paused || playbackState.status == PlaybackStatus.Failed) {
            persistProgress(playbackState.positionMs)
        }
        publish(projectedState)
    }

    private fun reprepareWithSubtitle(updatedPlan: PlaybackPlan) {
        val controller = installedController ?: return
        val source = preparedSource ?: return
        val currentPlaybackState = controller.playbackState.value
        val desiredIntent =
            reprepareIntent
                ?: TvOfflineReprepareIntent(
                    positionMs = currentPlaybackState.positionMs,
                    playWhenReady = currentPlaybackState.status != PlaybackStatus.Paused,
                )
        val preparedPlan =
            decorateOfflinePlan(updatedPlan)
                .copy(startPositionMs = desiredIntent.positionMs)
        reprepareJob?.cancel()
        val expectedGeneration = ++subtitleReprepareGeneration
        // Controls update this plan while prepareOffline holds its immutable snapshot.
        plan = preparedPlan
        reprepareIntent = desiredIntent.copy(replacementMediaPrepared = false)
        reprepareJob =
            scope.launch {
                reduce(TvOfflinePlaybackChange.Loading)
                val result = runCatchingCancellable { controller.prepareOffline(preparedPlan) }
                currentCoroutineContext().ensureActive()
                if (
                    closed ||
                    expectedGeneration != subtitleReprepareGeneration ||
                    installedController !== controller ||
                    preparedSource !== source
                ) {
                    return@launch
                }
                val currentIntent = reprepareIntent ?: return@launch
                val prepared =
                    result.getOrElse {
                        OfflinePrepareResult.Unavailable(PlaybackError.OfflinePlayerUnavailable(PlayerBackend.VlcKit))
                    }
                if (prepared is OfflinePrepareResult.Unavailable) {
                    persistProgress(currentIntent.positionMs)
                    publishFailure(prepared.error, result.exceptionOrNull())
                    return@launch
                }
                val installedPlan = plan?.copy(startPositionMs = currentIntent.positionMs) ?: return@launch
                plan = installedPlan
                reprepareIntent = currentIntent.copy(replacementMediaPrepared = true)
                applyOfflineSelections(controller, installedPlan)
                if (installedPlan.playbackSpeed != preparedPlan.playbackSpeed) {
                    controller.setPlaybackSpeed(installedPlan.playbackSpeed)
                }
                controller.seekTo(currentIntent.positionMs)
                if (currentIntent.playWhenReady) controller.play() else controller.pause()
                publish(controller.playbackState.value)
            }
    }

    private fun decorateOfflinePlan(sourcePlan: PlaybackPlan): PlaybackPlan {
        val audioTarget =
            sourcePlan.selectedAudioStreamIndex
                ?.takeIf { streamIndex ->
                    sourcePlan.embeddedAudioTracks.any { track -> track.jellyfinStreamIndex == streamIndex }
                }?.let { streamIndex ->
                    AudioActivationTarget(
                        requestId = ++audioRequestId,
                        itemId = sourcePlan.itemId,
                        streamIndex = streamIndex,
                    )
                }
        val planWithAudio = sourcePlan.copy(audioActivationTarget = audioTarget)
        // Offline has no Encode recovery. Off and unavailable tracks consume no activation ID.
        return when (sourcePlan.plannedSubtitle) {
            PlannedSubtitle.Off, is PlannedSubtitle.Unavailable -> planWithAudio.copy(subtitleActivationTarget = null)
            else ->
                planWithAudio.withSubtitleActivationTarget(
                    requestId = ++subtitleRequestId,
                    itemId = sourcePlan.itemId,
                    selectedSubtitleIsExternal = false,
                    matchLocalFileToPlan = true,
                )
        }
    }

    private fun applyOfflineSelections(
        controller: PlayerController,
        playbackPlan: PlaybackPlan,
    ) {
        val audioTarget = playbackPlan.audioActivationTarget
        val audioDescriptor =
            playbackPlan.embeddedAudioTracks.firstOrNull { track ->
                track.jellyfinStreamIndex == playbackPlan.selectedAudioStreamIndex
            }
        if (audioTarget != null && audioDescriptor != null) {
            controller.selectEmbeddedAudio(EmbeddedAudioSelection(audioTarget, audioDescriptor))
        }
        when (val subtitle = playbackPlan.plannedSubtitle) {
            is PlannedSubtitle.Off -> controller.selectEmbeddedSubtitle(null)
            is PlannedSubtitle.Track -> {
                val target = subtitle.activationTarget
                val descriptor = subtitle.embeddedTrack
                if (
                    subtitle.deliveryMethod != SubtitleDeliveryMethod.External &&
                    target != null &&
                    descriptor != null
                ) {
                    controller.selectEmbeddedSubtitle(EmbeddedSubtitleSelection(target, descriptor))
                }
            }
            is PlannedSubtitle.LocalAsset,
            is PlannedSubtitle.OfflineSidecar,
            is PlannedSubtitle.Unavailable,
            -> Unit
        }
    }

    private fun persistProgress(
        positionMs: Long,
        watched: Boolean? = null,
    ) {
        val currentRecord = preparedSource?.record ?: return
        val normalizedPosition = positionMs.coerceAtLeast(0L)
        lastPersistedPositionMs = normalizedPosition
        persistenceCommands.trySend(
            TvOfflinePersistenceCommand.Update(
                accountIdentity = accountIdentity,
                downloadId = currentRecord.downloadId,
                attemptGeneration = currentRecord.attemptGeneration,
                positionMs = normalizedPosition,
                watched = watched,
            ),
        )
    }

    private fun publish(playbackState: PlaybackState) {
        val source = preparedSource
        val currentPlan = plan
        val controller = installedController
        if (source == null || currentPlan == null || controller == null) return
        val contentPlaybackState = reprepareIntent?.project(playbackState) ?: playbackState
        publish(
            source.project(
                playbackState = contentPlaybackState,
                plan = currentPlan,
                playerInstalled = ownedController != null,
                playerIdentity = playerIdentity,
                backend = controller.activeBackend,
                subtitleStyleSupported = controller.appliesSubtitleStyle,
            ),
        )
    }

    private fun publish(projectedState: TvOfflinePlaybackUiState) {
        reduce(TvOfflinePlaybackChange.Projected(projectedState))
    }

    private fun publishFailure(
        error: PlaybackError,
        exception: Throwable? = null,
    ) {
        tvPlaybackDiagnosticLogger.w {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.Prepare,
                    event = PlaybackDiagnosticEvent.Failed,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    requestedBackend = PlayerBackend.VlcKit,
                    streamMode = StreamMode.Offline,
                    errorCategory = error,
                    exceptionType = exception?.playbackExceptionType(),
                ),
            )
        }
        reduce { TvOfflinePlaybackChange.Failed(installedController != null, playerIdentity, error) }
    }

    private fun releaseController() {
        val owned = ownedController
        ownedController = null
        bindDiagnostics()
        val controller = owned?.controller ?: return
        controller.stop()
        controller.release()
    }
}

private data class TvOfflineOwnedController(
    val controller: PlayerController,
)

private data class TvOfflineReprepareIntent(
    val positionMs: Long,
    val playWhenReady: Boolean,
    val replacementMediaPrepared: Boolean = false,
) {
    fun hasResumed(playbackState: PlaybackState): Boolean =
        replacementMediaPrepared &&
            playWhenReady &&
            playbackState.status == PlaybackStatus.Playing &&
            (positionMs == 0L || playbackState.positionMs >= positionMs)

    fun project(playbackState: PlaybackState): PlaybackState =
        if (playbackState.status == PlaybackStatus.Completed || hasResumed(playbackState)) {
            playbackState
        } else {
            playbackState.copy(
                positionMs = positionMs,
                bufferedPositionMs = maxOf(playbackState.bufferedPositionMs, positionMs),
            )
        }
}

private data class TvOfflinePreparedSource(
    val record: DownloadRecord,
    val initialPlan: PlaybackPlan,
    val baseState: TvOfflinePlaybackUiState,
    val audioTracksByStreamIndex: Map<Int?, List<TvTrackChoice>>,
    val subtitleTracksByChoiceKey: Map<Int?, List<TvTrackChoice>>,
    val offlineSidecarChoiceKey: Int?,
    val playbackSpeedChoicesBySpeed: Map<Float, List<TvPlaybackSpeedChoice>>,
) {
    fun project(
        playbackState: PlaybackState,
        plan: PlaybackPlan,
        playerInstalled: Boolean,
        playerIdentity: Long,
        backend: PlayerBackend,
        subtitleStyleSupported: Boolean,
    ): TvOfflinePlaybackUiState {
        val selectedAudio =
            (playbackState.audioActivation as? AudioActivationState.Active)
                ?.target
                ?.takeIf { target -> target == plan.audioActivationTarget && target.itemId == plan.itemId }
                ?.streamIndex
        val selectedSubtitleTarget =
            (playbackState.subtitleActivation as? SubtitleActivationState.Active)
                ?.target
                ?.takeIf { target -> target == plan.subtitleActivationTarget && target.itemId == plan.itemId }
        val selectedSubtitleChoiceKey =
            when (val identity = selectedSubtitleTarget?.identity) {
                is SubtitleActivationIdentity.JellyfinTrack -> identity.streamIndex
                is SubtitleActivationIdentity.OfflineSidecar ->
                    offlineSidecarChoiceKey.takeIf {
                        identity.artifactRef == plan.offlineArtifactRef &&
                            identity == (plan.plannedSubtitle as? PlannedSubtitle.OfflineSidecar)?.identity
                    }
                is SubtitleActivationIdentity.LocalAsset -> null
                null -> null
            }
        return baseState.copy(
            playerInstalled = playerInstalled,
            playerIdentity = playerIdentity,
            backend = backend,
            phase =
                when (playbackState.status) {
                    PlaybackStatus.Failed -> TvPlaybackPhase.Failed
                    PlaybackStatus.Completed -> TvPlaybackPhase.Completed
                    PlaybackStatus.Idle, PlaybackStatus.Loading -> TvPlaybackPhase.Loading
                    else -> TvPlaybackPhase.Active
                },
            status = playbackState.status,
            positionMs = playbackState.positionMs,
            durationMs = playbackState.durationMs ?: baseState.durationMs,
            bufferedPositionMs = playbackState.bufferedPositionMs,
            audioTracks = audioTracksByStreamIndex[selectedAudio] ?: audioTracksByStreamIndex[null].orEmpty(),
            subtitleTracks =
                subtitleTracksByChoiceKey[selectedSubtitleChoiceKey]
                    ?: subtitleTracksByChoiceKey[null].orEmpty(),
            playbackSpeed = playbackState.playbackSpeed,
            playbackSpeedChoices = playbackSpeedChoicesBySpeed[playbackState.playbackSpeed] ?: baseState.playbackSpeedChoices,
            subtitleStyle = playbackState.subtitleStyle,
            subtitleStyleSupported = subtitleStyleSupported,
            error = playbackState.error,
        )
    }
}

private fun prepareOfflineSource(
    record: DownloadRecord,
    accountIdentity: AccountIdentity,
    restart: Boolean,
    subtitleActivationRequestId: Long,
): TvOfflinePreparedSource {
    val snapshot = record.request.snapshot
    val plan =
        buildOfflinePlaybackPlan(
            snapshot = snapshot,
            itemId = record.businessKey.itemId,
            mediaSourceId = record.businessKey.mediaSourceId,
            downloadId = record.downloadId,
            attemptGeneration = record.attemptGeneration,
            artifactKind = record.request.artifactKind,
            accountIdentity = accountIdentity,
            startPositionTicks = 0L,
            localResumePositionMs = if (restart) 0L else record.localResumePositionMs,
            subtitleActivationRequestId = subtitleActivationRequestId,
        )
    val offlineSidecarChoiceKey =
        if (plan.plannedSubtitle is PlannedSubtitle.OfflineSidecar) {
            when (val selection = record.request.subtitleSelection) {
                is DownloadSubtitleSelection.ExternalTextSidecar -> OFFLINE_LOCAL_SUBTITLE_CHOICE_KEY
                is DownloadSubtitleSelection.ExternalServerTextSidecar -> selection.streamIndex
                is DownloadSubtitleSelection.Embedded,
                DownloadSubtitleSelection.Off,
                -> null
            }
        } else {
            null
        }
    val audioStreamIndices = snapshot.offlineAudioChoices(null).map(TvTrackChoice::streamIndex)
    val subtitleChoiceKeys =
        snapshot
            .offlineSubtitleChoices(
                selectedChoiceKey = null,
                localSubtitleChoiceKey = offlineSidecarChoiceKey,
            ).map(TvTrackChoice::streamIndex)
    val audioTracksByStreamIndex =
        (listOf<Int?>(null) + audioStreamIndices).associateWith { streamIndex ->
            snapshot.offlineAudioChoices(streamIndex)
        }
    val subtitleTracksByChoiceKey =
        (listOf<Int?>(null) + subtitleChoiceKeys).associateWith { choiceKey ->
            snapshot.offlineSubtitleChoices(
                selectedChoiceKey = choiceKey,
                localSubtitleChoiceKey = offlineSidecarChoiceKey,
            )
        }
    val playbackSpeedChoicesBySpeed =
        tvPlaybackSpeedValues.associateWith { speed -> tvPlaybackSpeedChoices(speed) }
    val baseState =
        TvOfflinePlaybackUiState(
            itemId = plan.itemId,
            mediaSourceId = plan.mediaSourceId,
            title = snapshot.title,
            seriesName = snapshot.seriesName,
            episodeLabel = snapshot.episodeLabel,
            positionMs = plan.startPositionMs,
            durationMs = snapshot.durationMs,
            chapters = plan.chapters.map { chapter -> TvChapter(chapter.name, chapter.startMs) },
            audioTracks =
                audioTracksByStreamIndex[null].orEmpty(),
            subtitleTracks =
                subtitleTracksByChoiceKey[null].orEmpty(),
            playbackSpeed = plan.playbackSpeed,
            playbackSpeedChoices =
                playbackSpeedChoicesBySpeed[plan.playbackSpeed] ?: tvPlaybackSpeedChoices(plan.playbackSpeed),
        )
    return TvOfflinePreparedSource(
        record = record,
        initialPlan = plan,
        baseState = baseState,
        audioTracksByStreamIndex = audioTracksByStreamIndex,
        subtitleTracksByChoiceKey = subtitleTracksByChoiceKey,
        offlineSidecarChoiceKey = offlineSidecarChoiceKey,
        playbackSpeedChoicesBySpeed = playbackSpeedChoicesBySpeed,
    )
}

private sealed interface TvOfflinePersistenceCommand {
    data class Update(
        val accountIdentity: AccountIdentity,
        val downloadId: DownloadId,
        val attemptGeneration: Long,
        val positionMs: Long,
        val watched: Boolean?,
    ) : TvOfflinePersistenceCommand

    data object Close : TvOfflinePersistenceCommand
}

private const val OFFLINE_PROGRESS_INTERVAL_MS = 5_000L
private const val OFFLINE_LOCAL_SUBTITLE_CHOICE_KEY = -1
