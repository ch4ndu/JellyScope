// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import com.jellyscope.core.domain.model.MediaItemDetail
import com.jellyscope.core.domain.model.MediaVersion
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/** A fallback version does not authorize route choices for a different source. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun MediaItemDetail.selectedVersion(requestedMediaSourceId: String?): MediaVersion? =
    requestedMediaSourceId
        ?.takeIf { id -> id.isNotBlank() }
        ?.let { id -> versions.firstOrNull { version -> version.id == id } }
        ?: versions.firstOrNull { version -> version.id.isNotBlank() }

/** Hosts resolve local assets separately at each selection priority. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun SubtitleSelectionIntent?.isValidFor(options: List<SubtitleTrackOption>): Boolean =
    when (this) {
        SubtitleSelectionIntent.Off -> true
        is SubtitleSelectionIntent.Track -> options.any { option -> option.streamIndex == streamIndex }
        is SubtitleSelectionIntent.LocalAsset, SubtitleSelectionIntent.Unspecified, null -> false
    }

/** Apply only after the host has handled explicit and remembered choices. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun List<SubtitleTrackOption>.fallbackSubtitleSelection(preferredLanguage: String?): SubtitleSelectionIntent =
    (preferredSubtitleStreamIndex(preferredLanguage) ?: defaultSubtitleStreamIndex())
        ?.let(SubtitleSelectionIntent::Track)
        ?: SubtitleSelectionIntent.Off

/** Carry names across queue items. Stream indices and local assets belong to one source. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
class QueueTrackNames(
    streams: List<PlaybackMediaStream>,
    audioStreamIndex: Int?,
    explicitAudioStreamIndex: Int?,
    subtitleSelection: SubtitleSelectionIntent,
) {
    private val audio = audioOptions(streams).firstOrNull { it.streamIndex == audioStreamIndex }?.displayName
    private val audioWasExplicit = audioStreamIndex != null && audioStreamIndex == explicitAudioStreamIndex
    private val subtitle = subtitleOptions(streams).firstOrNull { it.streamIndex == subtitleSelection.selectedIndexOrNull() }?.displayName

    internal fun matchingAudio(options: List<AudioTrackOption>): PlaybackLaunchAudio? {
        val name = audio ?: return null
        val match = options.singleOrNull { it.displayName == name } ?: return null
        // Keep the session choice without saving it or pinning an automatic track during a backend switch.
        return PlaybackLaunchAudio(
            explicitLaunchAudioStreamIndex = null,
            explicitAudioStreamIndex = match.streamIndex.takeIf { audioWasExplicit },
            requestedAudioStreamIndex = match.streamIndex,
        )
    }

    fun matchingSubtitle(options: List<SubtitleTrackOption>): SubtitleSelectionIntent.Track? =
        subtitle?.let { name -> options.singleOrNull { it.displayName == name }?.streamIndex?.let(SubtitleSelectionIntent::Track) }
}

/** Only Compose applies embedded audio to Offline plans. Initial selection ignores switch eligibility. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun PlaybackPlan.initialEmbeddedAudioSelection(allowOffline: Boolean): EmbeddedAudioSelection? {
    val eligible = streamMode == StreamMode.DirectPlay || (allowOffline && streamMode == StreamMode.Offline)
    if (!eligible) return null
    val target = audioActivationTarget
    val descriptor = embeddedAudioTracks.firstOrNull { track -> track.jellyfinStreamIndex == selectedAudioStreamIndex }
    if (target == null || descriptor == null) return null
    return EmbeddedAudioSelection(target = target, descriptor = descriptor)
}

/** Clearing a previous embedded selection requires an explicit controller call. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
sealed interface InitialEmbeddedSubtitle {
    @HiddenFromObjC
    data object Clear : InitialEmbeddedSubtitle

    @HiddenFromObjC
    data object NoAction : InitialEmbeddedSubtitle

    @HiddenFromObjC
    data class Select(
        val selection: EmbeddedSubtitleSelection,
    ) : InitialEmbeddedSubtitle
}

/** Read the planned subtitle after the host has applied the initial audio selection. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun PlannedSubtitle.initialEmbeddedSubtitle(): InitialEmbeddedSubtitle {
    return when (this) {
        PlannedSubtitle.Off, is PlannedSubtitle.Unavailable -> InitialEmbeddedSubtitle.Clear
        is PlannedSubtitle.LocalAsset, is PlannedSubtitle.OfflineSidecar -> InitialEmbeddedSubtitle.NoAction
        is PlannedSubtitle.Track -> {
            if (deliveryMethod != SubtitleDeliveryMethod.Embed && deliveryMethod != SubtitleDeliveryMethod.Hls) {
                return InitialEmbeddedSubtitle.NoAction
            }
            val target = activationTarget ?: return InitialEmbeddedSubtitle.NoAction
            val descriptor = embeddedTrack ?: return InitialEmbeddedSubtitle.NoAction
            InitialEmbeddedSubtitle.Select(EmbeddedSubtitleSelection(target = target, descriptor = descriptor))
        }
    }
}
