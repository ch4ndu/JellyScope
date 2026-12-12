// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

import com.jellyscope.core.domain.model.LocalSubtitleAsset
import com.jellyscope.core.domain.playback.AudioActivationTarget
import com.jellyscope.core.domain.playback.PlannedSubtitle
import com.jellyscope.core.domain.playback.PlaybackMediaStream
import com.jellyscope.core.domain.playback.PlaybackPlan
import com.jellyscope.core.domain.playback.SubtitleActivationState
import com.jellyscope.core.domain.playback.SubtitleRenderInfo
import com.jellyscope.core.domain.playback.subtitleOptions
import com.jellyscope.core.domain.playback.subtitleRenderInfo

internal fun projectSubtitleRenderInfo(
    mediaStreams: List<PlaybackMediaStream>,
    plannedSubtitle: PlannedSubtitle,
    activationState: SubtitleActivationState,
    requestedLocalSubtitleAsset: LocalSubtitleAsset?,
): SubtitleRenderInfo {
    val info =
        subtitleRenderInfo(
            options = subtitleOptions(mediaStreams),
            plannedSubtitle = plannedSubtitle,
            activationState = activationState,
        )
    return if (requestedLocalSubtitleAsset != null && plannedSubtitle is PlannedSubtitle.LocalAsset) {
        info.copy(label = requestedLocalSubtitleAsset.label, language = requestedLocalSubtitleAsset.language)
    } else {
        info
    }
}

internal fun audioActivationTarget(
    requestId: Long,
    itemId: String,
    streamIndex: Int,
): AudioActivationTarget =
    AudioActivationTarget(
        requestId = requestId,
        itemId = itemId,
        streamIndex = streamIndex,
    )

internal fun PlaybackPlan.withAudioActivationTarget(target: AudioActivationTarget?): PlaybackPlan = copy(audioActivationTarget = target)
