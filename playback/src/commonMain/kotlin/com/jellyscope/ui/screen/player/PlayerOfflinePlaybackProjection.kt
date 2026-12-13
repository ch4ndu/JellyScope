// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.DownloadArtifactKind
import com.jellyscope.core.domain.model.DownloadId
import com.jellyscope.core.domain.model.OfflineMediaSnapshot
import com.jellyscope.core.domain.model.OfflineTrackKind
import com.jellyscope.core.domain.model.OfflineTrackSnapshot
import com.jellyscope.core.domain.playback.Chapter
import com.jellyscope.core.domain.playback.EmbeddedSubtitleSelection
import com.jellyscope.core.domain.playback.PlannedEmbeddedTrack
import com.jellyscope.core.domain.playback.PlannedSubtitle
import com.jellyscope.core.domain.playback.PlaybackMediaStream
import com.jellyscope.core.domain.playback.PlaybackPlan
import com.jellyscope.core.domain.playback.StreamMode
import com.jellyscope.core.domain.playback.SubtitleActivationIdentity
import com.jellyscope.core.domain.playback.SubtitleActivationTarget
import com.jellyscope.core.domain.playback.SubtitleDeliveryMethod
import com.jellyscope.core.domain.playback.SubtitleSelectionIntent
import com.jellyscope.core.domain.playback.SubtitleStyle
import com.jellyscope.core.domain.playback.buildOfflinePlaybackPlan
import com.jellyscope.core.domain.playback.subtitleKind

internal data class OfflinePlaybackProjectionInput(
    val snapshot: OfflineMediaSnapshot,
    val itemId: String,
    val mediaSourceId: String,
    val downloadId: DownloadId,
    val attemptGeneration: Long,
    val artifactKind: DownloadArtifactKind,
    val accountIdentity: AccountIdentity,
    val startPositionTicks: Long,
    val localResumePositionMs: Long,
    val launchGeneration: Long,
    val subtitleActivationRequestId: Long,
    val requestedAudioStreamIndex: Int?,
    val requestedSubtitleSelection: SubtitleSelectionIntent,
    val retainedOfflineSidecarIdentity: SubtitleActivationIdentity.OfflineSidecar?,
)

internal data class OfflinePlaybackProjection(
    val metadata: PlayerMediaMetadata,
    val timelineFacts: ActivePlaybackTimelineFacts,
    val chapters: List<Chapter>,
    val sourceContainer: String?,
    val mediaStreams: List<PlaybackMediaStream>,
    val selectedSubtitleSelection: SubtitleSelectionIntent,
    val offlineSidecarOption: OfflineSidecarOption?,
    val offlinePlan: PlaybackPlan,
)

internal fun projectOfflinePlayback(input: OfflinePlaybackProjectionInput): OfflinePlaybackProjection {
    val snapshot = input.snapshot
    val artifactPlan =
        buildOfflinePlaybackPlan(
            snapshot = snapshot,
            itemId = input.itemId,
            mediaSourceId = input.mediaSourceId,
            downloadId = input.downloadId,
            attemptGeneration = input.attemptGeneration,
            artifactKind = input.artifactKind,
            accountIdentity = input.accountIdentity,
            startPositionTicks = input.startPositionTicks,
            localResumePositionMs = input.localResumePositionMs,
            subtitleActivationRequestId = input.subtitleActivationRequestId,
        )
    val offlinePlan = artifactPlan.withRetainedOfflineTracks(input)
    val offlineSidecarOption =
        (artifactPlan.plannedSubtitle as? PlannedSubtitle.OfflineSidecar)?.let { sidecar ->
            OfflineSidecarOption(
                identity = sidecar.identity,
                displayName = sidecar.label,
                language = sidecar.language,
            )
        }
    return OfflinePlaybackProjection(
        metadata =
            PlayerMediaMetadata(
                title = snapshot.title,
                seriesName = snapshot.seriesName,
                episodeLabel = snapshot.episodeLabel,
                runtimeMs = snapshot.durationMs,
                qualityBadge = snapshot.sourcePresentation?.takeIf { value -> value.isNotBlank() },
                imageUrl = null,
            ),
        timelineFacts =
            ActivePlaybackTimelineFacts(
                generation = input.launchGeneration,
                itemId = input.itemId,
                kind = snapshot.itemKind,
                isLive = false,
                itemRuntimeMs = snapshot.durationMs,
                sourcesById =
                    mapOf(
                        input.mediaSourceId to
                            ActivePlaybackTimelineSourceFacts(
                                runtimeMs = snapshot.durationMs,
                                isInfiniteStream = false,
                            ),
                    ),
            ),
        chapters = offlinePlan.chapters,
        sourceContainer = offlinePlan.container,
        // Metadata-only Subtitle slots have no identity and get no row; the plan keeps every
        // physical slot for native ordinals, so a missing-index fallback never invents a choice.
        mediaStreams =
            snapshot.embeddedTracks
                .filterNot { track -> track.kind == OfflineTrackKind.Subtitle && track.streamIndex == null }
                .map(OfflineTrackSnapshot::toPlaybackMediaStream),
        selectedSubtitleSelection = offlinePlan.offlineSubtitleSelection,
        offlineSidecarOption = offlineSidecarOption,
        offlinePlan = offlinePlan,
    )
}

private fun PlaybackPlan.withRetainedOfflineTracks(input: OfflinePlaybackProjectionInput): PlaybackPlan {
    val retainedAudio =
        input.requestedAudioStreamIndex?.takeIf { index ->
            embeddedAudioTracks.any { track -> track.jellyfinStreamIndex == index && track.directPlayAdmissible }
        }
    val subtitle =
        when (val selection = input.requestedSubtitleSelection) {
            is SubtitleSelectionIntent.Track ->
                embeddedSubtitleTracks
                    .firstOrNull { track -> track.jellyfinStreamIndex == selection.streamIndex }
                    ?.toOfflineSubtitle() ?: plannedSubtitle
            // Sidecars have no stream index. Only the exact retained package member overrides Off.
            SubtitleSelectionIntent.Off ->
                (plannedSubtitle as? PlannedSubtitle.OfflineSidecar)
                    ?.takeIf { sidecar -> sidecar.identity == input.retainedOfflineSidecarIdentity }
                    ?: PlannedSubtitle.Off
            SubtitleSelectionIntent.Unspecified,
            is SubtitleSelectionIntent.LocalAsset,
            -> plannedSubtitle
        }
    if (retainedAudio == null && subtitle === plannedSubtitle) return this
    return copy(
        selectedAudioStreamIndex = retainedAudio ?: selectedAudioStreamIndex,
        selectedSubtitleStreamIndex = (subtitle as? PlannedSubtitle.Track)?.streamIndex,
        plannedSubtitle = subtitle,
    )
}

internal val PlaybackPlan.offlineSubtitleSelection: SubtitleSelectionIntent
    get() =
        when (val subtitle = plannedSubtitle) {
            is PlannedSubtitle.Track -> SubtitleSelectionIntent.Track(subtitle.streamIndex)
            else -> SubtitleSelectionIntent.Off
        }

private fun PlannedEmbeddedTrack.toOfflineSubtitle(target: SubtitleActivationTarget? = null): PlannedSubtitle.Track =
    PlannedSubtitle.Track(
        streamIndex = jellyfinStreamIndex,
        embeddedTrack = this,
        deliveryMethod = SubtitleDeliveryMethod.Embed,
        kind = subtitleKind(codec),
        activationTarget = target,
        normalizedFormat = codec,
    )

internal fun PlaybackPlan.withOfflineEmbeddedSubtitle(selection: EmbeddedSubtitleSelection?): PlaybackPlan =
    copy(
        selectedSubtitleStreamIndex = selection?.descriptor?.jellyfinStreamIndex,
        subtitleAsset = null,
        subtitleActivationTarget = selection?.target,
        plannedSubtitle = selection?.let { it.descriptor.toOfflineSubtitle(it.target) } ?: PlannedSubtitle.Off,
    )

internal fun PlaybackPlan.withOfflineSidecar(
    option: OfflineSidecarOption,
    target: SubtitleActivationTarget,
): PlaybackPlan =
    copy(
        selectedSubtitleStreamIndex = null,
        subtitleAsset = null,
        subtitleActivationTarget = target,
        plannedSubtitle =
            PlannedSubtitle.OfflineSidecar(
                identity = option.identity,
                label = option.displayName,
                language = option.language,
                activationTarget = target,
            ),
    )

internal fun PlaybackPlan.forOfflineReprepare(
    currentPlan: PlaybackPlan?,
    playbackSpeed: Float,
    subtitleStyle: SubtitleStyle,
): PlaybackPlan {
    if (
        currentPlan?.streamMode != StreamMode.Offline ||
        currentPlan.itemId != itemId ||
        currentPlan.offlineArtifactRef != offlineArtifactRef
    ) {
        return this
    }
    return copy(
        selectedAudioStreamIndex = currentPlan.selectedAudioStreamIndex,
        audioActivationTarget = currentPlan.audioActivationTarget,
        playbackSpeed = playbackSpeed,
        subtitleStyle = subtitleStyle,
    )
}

private fun OfflineTrackSnapshot.toPlaybackMediaStream(): PlaybackMediaStream =
    PlaybackMediaStream(
        index = streamIndex,
        type = if (kind == OfflineTrackKind.Audio) "Audio" else "Subtitle",
        displayTitle = label,
        title = label,
        language = language,
        codec = codec,
        channelLayout = null,
        bitRate = null,
        height = null,
        isDefault = isDefault,
        isExternal = isExternal,
        deliveryMethod = if (isExternal) "External" else "Embedded",
        deliveryUrl = null,
    )
