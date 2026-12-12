// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import com.jellyscope.core.domain.model.PlaybackPreferences
import com.jellyscope.core.domain.model.SegmentSkipPolicy
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/**
 * [targetMs] holds the displayed position while [stopPositionMs] belongs to the outgoing stream.
 * [queuedTargetMs] survives a hold reset until the host consumes or discards it.
 */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
data class SeekReplacementState(
    val targetMs: Long? = null,
    val stopPositionMs: Long? = null,
    val queuedTargetMs: Long? = null,
) {
    /** During installation only a held seek accepts input. Null means ignore the command. */
    fun queueDuringInstallation(targetMs: Long): SeekReplacementState? {
        if (this.targetMs == null) return null
        return copy(targetMs = targetMs, queuedTargetMs = targetMs)
    }

    /**
     * After proposal cancellation, hold only if the host still requires recovery or a restarting
     * transcode cannot seek within its inclusive produced window. Repeated holds keep the first Stop.
     */
    fun forSeek(
        targetMs: Long,
        plan: PlaybackPlan?,
        playbackState: PlaybackState,
        transcodeSeekRestartsStream: Boolean,
        displacedRecovery: Boolean,
    ): SeekReplacementState {
        val outsideWindow =
            transcodeSeekRestartsStream &&
                plan?.streamMode == StreamMode.Transcode &&
                targetMs !in plan.startPositionMs..playbackState.bufferedPositionMs
        if (!outsideWindow && !displacedRecovery) return clearHold()
        return copy(
            targetMs = targetMs,
            stopPositionMs = if (this.targetMs == null) playbackState.positionMs else stopPositionMs,
        )
    }

    /** Keep the hold while the host replays the newest queued seek against the newly installed stream. */
    fun dequeueForInstalledStream(positionMs: Long): SeekReplacementState = copy(queuedTargetMs = null, stopPositionMs = positionMs)

    /** End the presentation hold without consuming a queued command. */
    fun clearHold(): SeekReplacementState = copy(targetMs = null, stopPositionMs = null)
}

/** Both recovery roots can coexist. Clearing only [isDisplacing] retains their exact completion identities. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
data class DisplacedRecoveryLineage(
    val isDisplacing: Boolean = false,
    val audioTarget: AudioActivationTarget? = null,
    val subtitleTarget: SubtitleActivationTarget? = null,
)

/** One host-owned history per item session. Segment identity includes type and both original tick bounds. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
class SegmentAutoSkip {
    private val skipped = mutableSetOf<MediaSegment>()

    /** A pending proposal or replacement can rewind a skip. Leave that segment eligible for a later Playing sample. */
    fun takeTargetMs(
        status: PlaybackStatus,
        segment: MediaSegment?,
        preferences: PlaybackPreferences,
        replacementPending: Boolean,
    ): Long? {
        if (status != PlaybackStatus.Playing || replacementPending || segment == null) return null
        if (preferences.policyFor(segment.type) != SegmentSkipPolicy.AutoSkip || !skipped.add(segment)) return null
        return segment.endMs
    }

    /** Reset on item start. Same-item replans retain consumed segments. */
    fun reset() {
        skipped.clear()
    }
}
