// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/** Only a valid launch pick triggers a save. Existing durable intent survives a different requested track. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
data class PlaybackLaunchAudio(
    val explicitLaunchAudioStreamIndex: Int?,
    val explicitAudioStreamIndex: Int?,
    val requestedAudioStreamIndex: Int?,
)

/** Hosts qualify indices by source. A retained retry track takes priority only for this request. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun resolveLaunchAudioSelection(
    explicitLaunchAudioStreamIndex: Int?,
    durableAudioStreamIndex: Int?,
    rememberedAudioStreamIndex: Int?,
    audioTrackOptions: List<AudioTrackOption>,
    preferredAudioStreamIndex: Int?,
    retainedAudioStreamIndex: Int? = null,
    queueTrackNames: QueueTrackNames? = null,
): PlaybackLaunchAudio {
    queueTrackNames?.matchingAudio(audioTrackOptions)?.let { return it }

    fun validStreamIndex(streamIndex: Int?): Int? =
        streamIndex?.takeIf { candidate -> audioTrackOptions.any { option -> option.streamIndex == candidate } }

    val launchPick = validStreamIndex(explicitLaunchAudioStreamIndex)
    return PlaybackLaunchAudio(
        explicitLaunchAudioStreamIndex = launchPick,
        explicitAudioStreamIndex = launchPick ?: validStreamIndex(durableAudioStreamIndex),
        requestedAudioStreamIndex =
            validStreamIndex(retainedAudioStreamIndex)
                ?: launchPick
                ?: validStreamIndex(rememberedAudioStreamIndex)
                ?: validStreamIndex(preferredAudioStreamIndex)
                ?: audioTrackOptions.firstOrNull { option -> option.isDefault }?.streamIndex
                ?: audioTrackOptions.firstOrNull()?.streamIndex,
    )
}
