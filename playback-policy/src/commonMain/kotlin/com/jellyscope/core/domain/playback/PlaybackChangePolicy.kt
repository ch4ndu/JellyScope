// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/** A switch permits automatic audio substitution and requires an actual track for an explicit subtitle index. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun PlaybackPlan.preservesBackendSwitchIntent(
    itemId: String,
    mediaSourceId: String,
    explicitAudioStreamIndex: Int?,
    subtitleSelection: SubtitleSelectionIntent,
): Boolean {
    if (this.itemId != itemId || this.mediaSourceId != mediaSourceId) return false
    if (explicitAudioStreamIndex != null && selectedAudioStreamIndex != explicitAudioStreamIndex) return false
    return when (subtitleSelection) {
        SubtitleSelectionIntent.Unspecified -> true
        SubtitleSelectionIntent.Off -> plannedSubtitle is PlannedSubtitle.Off
        is SubtitleSelectionIntent.Track ->
            (plannedSubtitle as? PlannedSubtitle.Track)?.streamIndex == subtitleSelection.streamIndex
        is SubtitleSelectionIntent.LocalAsset ->
            (subtitleAsset as? SubtitleAsset.LocalFile)?.assetId == subtitleSelection.assetId
    }
}

/** Rollback is safe only while both the installed native and reporting owners remain healthy. */
fun canRejectPlaybackChange(
    currentOwner: Boolean,
    reportingIntact: Boolean,
    displacedRecovery: Boolean,
    failedPresentation: Boolean,
    nativeStatus: PlaybackStatus,
): Boolean =
    currentOwner &&
        reportingIntact &&
        !displacedRecovery &&
        !failedPresentation &&
        (
            nativeStatus == PlaybackStatus.Playing ||
                nativeStatus == PlaybackStatus.Paused ||
                nativeStatus == PlaybackStatus.Buffering
        )

/** A held target is presentation only; native progress and output evidence keep their real position. */
fun PlaybackState.withReplacementSeekTarget(targetMs: Long?): PlaybackState =
    when {
        targetMs == null -> this
        status == PlaybackStatus.Failed -> copy(positionMs = targetMs)
        else -> copy(positionMs = targetMs, status = PlaybackStatus.Loading)
    }
