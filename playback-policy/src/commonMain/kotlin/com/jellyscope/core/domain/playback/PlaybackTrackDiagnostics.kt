// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/** One instance per recorder. Each kind returns null only when its correlated snapshot is unchanged. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
class PlaybackTrackDiagnostics {
    private var lastAudio: PlaybackTrackDiagnosticSnapshot? = null
    private var lastSubtitle: PlaybackTrackDiagnosticSnapshot? = null

    fun audioIfChanged(
        sessionSequence: Long,
        prepareSequence: Long?,
        requestedStreamIndex: Int?,
        confirmedStreamIndex: Int?,
        activation: AudioActivationState,
    ): PlaybackTrackDiagnosticSnapshot? {
        val snapshot =
            PlaybackTrackDiagnosticSnapshot(
                sessionSequence = sessionSequence,
                prepareSequence = prepareSequence,
                kind = PlaybackDiagnosticTrackKind.Audio,
                requestedState = (requestedStreamIndex != null).toDiagnosticTrackState(),
                confirmedState = (confirmedStreamIndex != null).toDiagnosticTrackState(),
                matchesRequest = requestedStreamIndex == confirmedStreamIndex,
                activation =
                    when (activation) {
                        AudioActivationState.None -> PlaybackDiagnosticTrackActivation.None
                        is AudioActivationState.Pending -> PlaybackDiagnosticTrackActivation.Pending
                        is AudioActivationState.Active -> PlaybackDiagnosticTrackActivation.Active
                        is AudioActivationState.Unavailable -> PlaybackDiagnosticTrackActivation.Unavailable
                    },
            )
        if (snapshot == lastAudio) return null
        lastAudio = snapshot
        return snapshot
    }

    /** The host supplies [subtitleRequested] independently of the index to include local selections. */
    fun subtitleIfChanged(
        sessionSequence: Long,
        prepareSequence: Long?,
        subtitleRequested: Boolean,
        requestedStreamIndex: Int?,
        confirmedStreamIndex: Int?,
        activation: SubtitleActivationState,
        renderMode: SubtitleRenderMode,
        renderStatus: SubtitleRenderStatus,
        styleable: Boolean,
    ): PlaybackTrackDiagnosticSnapshot? {
        val rendering = renderStatus == SubtitleRenderStatus.Active
        val confirmed = confirmedStreamIndex != null || rendering
        val matchesRequest =
            when {
                !subtitleRequested -> !confirmed
                requestedStreamIndex != null && confirmedStreamIndex != null ->
                    requestedStreamIndex == confirmedStreamIndex

                else -> rendering
            }
        val snapshot =
            PlaybackTrackDiagnosticSnapshot(
                sessionSequence = sessionSequence,
                prepareSequence = prepareSequence,
                kind = PlaybackDiagnosticTrackKind.Subtitle,
                requestedState = subtitleRequested.toDiagnosticTrackState(),
                confirmedState = confirmed.toDiagnosticTrackState(),
                matchesRequest = matchesRequest,
                activation =
                    when (activation) {
                        SubtitleActivationState.None -> PlaybackDiagnosticTrackActivation.None
                        is SubtitleActivationState.Pending -> PlaybackDiagnosticTrackActivation.Pending
                        is SubtitleActivationState.Active -> PlaybackDiagnosticTrackActivation.Active
                        is SubtitleActivationState.Unavailable -> PlaybackDiagnosticTrackActivation.Unavailable
                    },
                subtitleRenderMode = renderMode,
                subtitleRenderStatus = renderStatus,
                subtitleStyleable = styleable,
            )
        if (snapshot == lastSubtitle) return null
        lastSubtitle = snapshot
        return snapshot
    }
}

@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
data class PlaybackTrackDiagnosticSnapshot(
    val sessionSequence: Long,
    val prepareSequence: Long?,
    val kind: PlaybackDiagnosticTrackKind,
    val requestedState: PlaybackDiagnosticTrackState,
    val confirmedState: PlaybackDiagnosticTrackState,
    val matchesRequest: Boolean,
    val activation: PlaybackDiagnosticTrackActivation,
    val subtitleRenderMode: SubtitleRenderMode? = null,
    val subtitleRenderStatus: SubtitleRenderStatus? = null,
    val subtitleStyleable: Boolean? = null,
)

private fun Boolean.toDiagnosticTrackState(): PlaybackDiagnosticTrackState =
    if (this) PlaybackDiagnosticTrackState.Selected else PlaybackDiagnosticTrackState.Off
