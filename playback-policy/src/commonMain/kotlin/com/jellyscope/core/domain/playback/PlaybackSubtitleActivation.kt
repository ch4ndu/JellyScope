// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/** Resolve the host's selection without dropping stream metadata or accepting an ambiguous index. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun resolveSelectedSubtitleMediaStream(
    mediaStreams: List<PlaybackMediaStream>,
    requestedSubtitleStreamIndex: Int?,
): PlaybackMediaStream? {
    val index = requestedSubtitleStreamIndex ?: return null
    val stream = subtitleStreamIdentities(mediaStreams).firstOrNull { it.selectableIndex == index }?.stream ?: return null
    return if (stream.index == index) stream else stream.copy(index = index)
}

/** Native delivery needs a target. Server-rendered and dropped tracks have no local activation. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun PlannedSubtitle.Track.localKind(): LocalSubtitleKind? =
    when (deliveryMethod) {
        SubtitleDeliveryMethod.External -> LocalSubtitleKind.ExternalText
        SubtitleDeliveryMethod.Hls -> LocalSubtitleKind.HlsText
        SubtitleDeliveryMethod.Embed -> kind.embeddedKind()
        else -> null
    }

private fun SubtitleKind.embeddedKind(): LocalSubtitleKind =
    if (this == SubtitleKind.Bitmap) LocalSubtitleKind.EmbeddedBitmap else LocalSubtitleKind.EmbeddedText

/** Use the host's request sequence for both immediate switches and planned Jellyfin tracks. */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun jellyfinSubtitleTarget(
    requestId: Long,
    itemId: String,
    streamIndex: Int,
    kind: LocalSubtitleKind,
): SubtitleActivationTarget =
    SubtitleActivationTarget(
        requestId = requestId,
        itemId = itemId,
        identity = SubtitleActivationIdentity.JellyfinTrack(streamIndex),
        kind = kind,
    )

/**
 * Bind the same target to the plan and its delivery. [selectedSubtitleIsExternal] is the host's
 * classification of the selected stream and applies only to an unavailable track eligible for Encode.
 * [matchLocalFileToPlan] binds local activation to the plan item and retains only its matching file.
 * Otherwise the requesting [itemId] and the planner's existing local asset remain authoritative.
 */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun PlaybackPlan.withSubtitleActivationTarget(
    requestId: Long,
    itemId: String,
    selectedSubtitleIsExternal: Boolean,
    matchLocalFileToPlan: Boolean,
): PlaybackPlan {
    fun bind(
        subtitle: PlannedSubtitle,
        target: SubtitleActivationTarget?,
        streamIndex: Int? = null,
        asset: SubtitleAsset? = null,
    ): PlaybackPlan =
        copy(
            selectedSubtitleStreamIndex = streamIndex,
            subtitleAsset = asset,
            subtitleActivationTarget = target,
            plannedSubtitle = subtitle,
        )

    return when (val subtitle = plannedSubtitle) {
        PlannedSubtitle.Off -> bind(subtitle, null)
        is PlannedSubtitle.Track -> {
            val target = subtitle.localKind()?.let { kind -> jellyfinSubtitleTarget(requestId, itemId, subtitle.streamIndex, kind) }
            bind(subtitle.copy(activationTarget = target), target, subtitle.streamIndex, subtitle.externalResource)
        }
        is PlannedSubtitle.Unavailable -> {
            val target =
                if (subtitle.allowEncodeFallback) {
                    val kind = if (selectedSubtitleIsExternal) LocalSubtitleKind.ExternalText else subtitle.kind.embeddedKind()
                    jellyfinSubtitleTarget(requestId, itemId, subtitle.streamIndex, kind)
                } else {
                    null
                }
            bind(subtitle.copy(activationTarget = target), target, subtitle.streamIndex)
        }
        is PlannedSubtitle.LocalAsset -> {
            val target =
                SubtitleActivationTarget(
                    requestId = requestId,
                    itemId = if (matchLocalFileToPlan) this.itemId else itemId,
                    identity = SubtitleActivationIdentity.LocalAsset(subtitle.assetId),
                    kind = LocalSubtitleKind.ExternalText,
                )
            val asset =
                if (matchLocalFileToPlan) {
                    (subtitleAsset as? SubtitleAsset.LocalFile)?.takeIf { it.assetId == subtitle.assetId }
                } else {
                    subtitleAsset
                }
            bind(subtitle.copy(activationTarget = target), target, asset = asset)
        }
        is PlannedSubtitle.OfflineSidecar -> {
            val target = subtitle.activationTarget.copy(requestId = requestId, itemId = itemId)
            bind(subtitle.copy(activationTarget = target), target)
        }
    }
}
