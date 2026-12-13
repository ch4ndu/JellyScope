// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tvos.presenter

import com.jellyscope.core.domain.playback.AudioActivationState
import com.jellyscope.core.domain.playback.AutoPlaybackRecoveryDecision
import com.jellyscope.core.domain.playback.AutoPlaybackRecoveryTrigger
import com.jellyscope.core.domain.playback.PlaybackChangeResult
import com.jellyscope.core.domain.playback.PlaybackDiagnostic
import com.jellyscope.core.domain.playback.PlaybackDiagnosticEvent
import com.jellyscope.core.domain.playback.PlaybackDiagnosticPlatform
import com.jellyscope.core.domain.playback.PlaybackDiagnosticStage
import com.jellyscope.core.domain.playback.PlaybackError
import com.jellyscope.core.domain.playback.PlaybackHealthSignalKind
import com.jellyscope.core.domain.playback.PlaybackHealthSummary
import com.jellyscope.core.domain.playback.PlaybackRecoveryDecision
import com.jellyscope.core.domain.playback.PlaybackRuntimeDiagnostics
import com.jellyscope.core.domain.playback.PlaybackSessionRecoveryDecision
import com.jellyscope.core.domain.playback.PlaybackTerminalOutcome
import com.jellyscope.core.domain.playback.PlaybackTrackDiagnosticSnapshot
import com.jellyscope.core.domain.playback.PlaybackTrackDiagnostics
import com.jellyscope.core.domain.playback.PlaybackTransitionReason
import com.jellyscope.core.domain.playback.PlayerBackend
import com.jellyscope.core.domain.playback.PlayerOperation
import com.jellyscope.core.domain.playback.StreamMode
import com.jellyscope.core.domain.playback.SubtitleActivationState
import com.jellyscope.core.domain.playback.SubtitleRenderInfo
import com.jellyscope.core.domain.playback.diagnosticClass
import com.jellyscope.core.domain.playback.formatPlaybackDiagnostic
import com.jellyscope.core.domain.playback.playbackExceptionType
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger

internal class TvPlaybackDiagnosticContext(
    val backend: PlayerBackend,
    val sessionSequence: Long,
    val streamMode: StreamMode?,
    val runtime: PlaybackRuntimeDiagnostics,
)

internal class TvPlaybackDiagnosticsRecorder {
    private val logger = diagnosticLogger(DiagnosticTag.TvPlaybackSessionPresenter)
    private val tracks = PlaybackTrackDiagnostics()
    private var lastTerminalDiagnostic: TvTerminalDiagnosticSnapshot? = null

    fun recordAudio(
        context: TvPlaybackDiagnosticContext,
        requestedStreamIndex: Int?,
        confirmedStreamIndex: Int?,
        activation: AudioActivationState,
    ) {
        val snapshot =
            tracks.audioIfChanged(
                sessionSequence = context.sessionSequence,
                prepareSequence = context.runtime.prepareEpoch,
                requestedStreamIndex = requestedStreamIndex,
                confirmedStreamIndex = confirmedStreamIndex,
                activation = activation,
            ) ?: return
        recordTrackState(context, snapshot)
    }

    fun recordSubtitle(
        context: TvPlaybackDiagnosticContext,
        subtitleRequested: Boolean,
        requestedStreamIndex: Int?,
        confirmedStreamIndex: Int?,
        activation: SubtitleActivationState,
        renderInfo: SubtitleRenderInfo,
        styleable: Boolean,
    ) {
        val snapshot =
            tracks.subtitleIfChanged(
                sessionSequence = context.sessionSequence,
                prepareSequence = context.runtime.prepareEpoch,
                subtitleRequested = subtitleRequested,
                requestedStreamIndex = requestedStreamIndex,
                confirmedStreamIndex = confirmedStreamIndex,
                activation = activation,
                renderMode = renderInfo.mode,
                renderStatus = renderInfo.status,
                styleable = styleable,
            ) ?: return
        recordTrackState(context, snapshot)
    }

    private fun recordTrackState(
        context: TvPlaybackDiagnosticContext,
        snapshot: PlaybackTrackDiagnosticSnapshot,
    ) {
        logger.i {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.Render,
                    event = PlaybackDiagnosticEvent.TrackState,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = snapshot.prepareSequence,
                    sessionSequence = snapshot.sessionSequence,
                    streamMode = context.streamMode,
                    trackKind = snapshot.kind,
                    trackRequestedState = snapshot.requestedState,
                    trackConfirmedState = snapshot.confirmedState,
                    trackMatchesRequest = snapshot.matchesRequest,
                    trackActivation = snapshot.activation,
                    subtitleRenderMode = snapshot.subtitleRenderMode,
                    subtitleRenderStatus = snapshot.subtitleRenderStatus,
                    subtitleStyleable = snapshot.subtitleStyleable,
                ),
            )
        }
    }

    fun recordTerminalOutcome(
        context: TvPlaybackDiagnosticContext,
        outcome: PlaybackTerminalOutcome,
        error: PlaybackError?,
    ) {
        val runtime = context.runtime
        val snapshot = TvTerminalDiagnosticSnapshot(context.sessionSequence, runtime.prepareEpoch, outcome, error)
        if (lastTerminalDiagnostic == snapshot) return
        lastTerminalDiagnostic = snapshot
        logger.w(
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = PlaybackDiagnosticEvent.TerminalError,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    errorCategory = error,
                    terminalOutcome = outcome,
                    allocatedBufferBytes = runtime.allocatedBufferBytes,
                    bufferedAheadMs = runtime.bufferedAheadMs,
                    libVlcCachePercent = runtime.libVlcCachePercent,
                    // Apple backends expose no renderer-target evidence, so terminal records say Unknown.
                    outputColor = runtime.outputColor,
                ),
            ),
        )
    }

    fun recordFailure(
        context: TvPlaybackDiagnosticContext,
        stage: PlaybackDiagnosticStage,
        exception: Throwable,
    ) {
        logger.w(
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = stage,
                    event = PlaybackDiagnosticEvent.Failed,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = context.runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    exceptionType = exception.playbackExceptionType(),
                ),
            ),
        )
    }

    fun recordPrepare(
        context: TvPlaybackDiagnosticContext,
        event: PlaybackDiagnosticEvent,
    ) {
        logger.i(
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.Prepare,
                    event = event,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = context.runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                ),
            ),
        )
    }

    fun recordChangeRejected(
        context: TvPlaybackDiagnosticContext,
        operation: TvPlaybackChangeOperation,
        error: PlaybackError?,
    ) {
        logger.w {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.Planner,
                    event = PlaybackDiagnosticEvent.Rejected,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = context.runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    errorCategory = error,
                    operation = operation.diagnosticOperation(),
                    playbackChangeResult = PlaybackChangeResult.CurrentPlaybackKept,
                ),
            )
        }
    }

    fun recordTransition(
        context: TvPlaybackDiagnosticContext,
        reason: PlaybackTransitionReason,
        operation: PlayerOperation? = null,
    ) {
        logger.i {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.Planner,
                    event = PlaybackDiagnosticEvent.Ended,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = context.runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    reason = reason,
                    operation = operation,
                ),
            )
        }
    }

    fun recordSessionRecoveryDecision(
        context: TvPlaybackDiagnosticContext,
        decision: PlaybackSessionRecoveryDecision,
    ) {
        val requestPolicy =
            when (decision) {
                is PlaybackSessionRecoveryDecision.NetworkRetry -> decision.requestPolicy
                is PlaybackSessionRecoveryDecision.AudioActivationRecovery -> decision.requestPolicy
                is PlaybackSessionRecoveryDecision.SubtitleEncodeRecovery -> decision.requestPolicy
                PlaybackSessionRecoveryDecision.NoAction,
                PlaybackSessionRecoveryDecision.Deferred,
                is PlaybackSessionRecoveryDecision.AutomaticRecovery,
                is PlaybackSessionRecoveryDecision.SubtitleUnavailable,
                -> null
            }
        logger.i(
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = PlaybackDiagnosticEvent.RecoveryDecision,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = context.runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    requestPolicy = requestPolicy?.diagnosticClass(),
                    clientTrigger = requestPolicy?.clientTrigger,
                    recoveryIntent = requestPolicy?.recoveryIntent,
                    reason =
                        PlaybackTransitionReason.PendingAudioDeferred.takeIf {
                            decision == PlaybackSessionRecoveryDecision.Deferred
                        },
                ),
            ),
        )
    }

    fun recordAutomaticRecoveryDecision(
        context: TvPlaybackDiagnosticContext,
        trigger: AutoPlaybackRecoveryTrigger,
        decision: AutoPlaybackRecoveryDecision,
    ) {
        val recoveryDecision =
            when (decision) {
                AutoPlaybackRecoveryDecision.NoAction -> PlaybackRecoveryDecision.NoAction
                is AutoPlaybackRecoveryDecision.CompatibilityReplan -> PlaybackRecoveryDecision.CompatibilityReplan
                is AutoPlaybackRecoveryDecision.LowerTo -> PlaybackRecoveryDecision.LowerQuality
                is AutoPlaybackRecoveryDecision.PromptUser -> PlaybackRecoveryDecision.PromptUser
            }
        logger.i(
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = PlaybackDiagnosticEvent.RecoveryDecision,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = context.runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    autoRecoveryTrigger = trigger,
                    recoveryDecision = recoveryDecision,
                    recoveryPromptReason = (decision as? AutoPlaybackRecoveryDecision.PromptUser)?.reason,
                ),
            ),
        )
    }

    fun recordHealthSignal(
        context: TvPlaybackDiagnosticContext,
        signal: PlaybackHealthSignalKind,
    ) {
        val runtime = context.runtime
        logger.w {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = PlaybackDiagnosticEvent.HealthSignal,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    healthSignal = signal,
                    allocatedBufferBytes = runtime.allocatedBufferBytes,
                    bufferedAheadMs = runtime.bufferedAheadMs,
                    libVlcCachePercent = runtime.libVlcCachePercent,
                    outputColor = runtime.outputColor,
                ),
            )
        }
    }

    fun recordHealthSummary(
        context: TvPlaybackDiagnosticContext,
        summary: PlaybackHealthSummary,
    ) {
        val runtime = context.runtime
        logger.i {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = PlaybackDiagnosticEvent.HealthSummary,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    allocatedBufferBytes = runtime.allocatedBufferBytes,
                    bufferedAheadMs = runtime.bufferedAheadMs,
                    libVlcCachePercent = runtime.libVlcCachePercent,
                    nativePrepareToFirstFrameMs = runtime.nativePrepareToFirstFrameMs,
                    rebufferCount = runtime.rebufferCount,
                    totalRebufferMs = runtime.totalRebufferMs,
                    maxRebufferMs = runtime.maxRebufferMs,
                    audioUnderrunCount = runtime.audioUnderrunCount,
                    maxAudioFeedGapMs = runtime.maxAudioFeedGapMs,
                    healthFirstPlayingObserved = summary.firstPlayingObserved,
                    healthBufferingDurationMs = summary.bufferingDurationMs,
                    healthBufferingIntervalCount = summary.bufferingIntervalCount,
                    healthStallCount = summary.stallCount,
                    healthDroppedFrameDurationMs = summary.droppedFrameDurationMs,
                    healthDroppedFrameSampleCount = summary.droppedFrameSampleCount,
                    healthGuidancePolicy = summary.guidancePolicy,
                    healthGuidancePublishable = summary.guidancePublishable,
                    healthBufferingIntervalOpenedSinceEvidenceRestart =
                        summary.bufferingIntervalOpenedSinceEvidenceRestart,
                    backendDroppedVideoFrames = runtime.droppedVideoFrames,
                    backendDroppedVideoFramesPerSecond = runtime.droppedVideoFramesPerSecond,
                    decoderDroppedVideoFrames = runtime.decoderDroppedVideoFrames,
                    outputDroppedVideoFrames = runtime.outputDroppedVideoFrames,
                    healthEmittedSignalCount = summary.emittedSignals.size,
                    outputColor = runtime.outputColor,
                ),
            )
        }
    }

    fun recordVideoOutput(
        context: TvPlaybackDiagnosticContext,
        observed: Boolean,
    ) {
        logger.i {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = PlaybackDiagnosticEvent.VideoOutput,
                    platform = PlaybackDiagnosticPlatform.TvOs,
                    backend = context.backend,
                    prepareSequence = context.runtime.prepareEpoch,
                    sessionSequence = context.sessionSequence,
                    streamMode = context.streamMode,
                    firstVideoOutputAvailable = true,
                    firstVideoOutputObserved = observed,
                ),
            )
        }
    }
}

private data class TvTerminalDiagnosticSnapshot(
    val sessionSequence: Long,
    val prepareSequence: Long?,
    val outcome: PlaybackTerminalOutcome,
    val error: PlaybackError?,
)

private fun TvPlaybackChangeOperation.diagnosticOperation(): PlayerOperation =
    when (this) {
        TvPlaybackChangeOperation.Backend -> PlayerOperation.BackendSwitch
        TvPlaybackChangeOperation.Quality -> PlayerOperation.QualityChange
        TvPlaybackChangeOperation.Audio -> PlayerOperation.SelectEmbeddedAudio
        TvPlaybackChangeOperation.Subtitle -> PlayerOperation.SelectEmbeddedSubtitle
        TvPlaybackChangeOperation.LocalSubtitle -> PlayerOperation.SubtitleActivation
        TvPlaybackChangeOperation.Seek -> PlayerOperation.SeekTo
    }
