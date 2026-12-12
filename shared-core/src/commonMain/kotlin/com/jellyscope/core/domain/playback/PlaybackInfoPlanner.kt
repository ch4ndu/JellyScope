// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import com.jellyscope.core.data.local.PlayerDeviceSettingsStore
import com.jellyscope.core.data.repository.MediaRepository
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.playback.PlaybackDiagnosticEvent.Resolved
import com.jellyscope.core.playback.PlaybackDiagnosticsContext
import com.jellyscope.core.playback.toDiagnosticsSourceDescriptor
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger

class PlaybackInfoPlanner(
    private val mediaRepository: MediaRepository,
    private val directPlayPlanner: DirectPlayPlanner,
    private val deviceProfileProvider: DeviceProfileProvider? = null,
    private val playbackDiagnosticsContext: PlaybackDiagnosticsContext? = null,
    private val playerDeviceSettingsStore: PlayerDeviceSettingsStore? = null,
) {
    suspend fun plan(
        session: Session,
        itemId: String,
        mediaSourceId: String,
        startPositionTicks: Long,
        audioStreamIndex: Int? = null,
        detailMediaStreams: List<PlaybackMediaStream> = emptyList(),
        subtitleSelection: SubtitleSelectionIntent = SubtitleSelectionIntent.Unspecified,
        localSubtitleAsset: SubtitleAsset.LocalFile? = null,
        maxStreamingBitrate: Long? = null,
        qualityPolicy: PlaybackQualityPolicy? = null,
        qualityCapOrigin: PlaybackQualityCapOrigin? = null,
        requestPolicy: PlaybackInfoRequestPolicy = PlaybackInfoRequestPolicy(),
        sourceContainer: String? = null,
    ): PlaybackPlan {
        val storedPlayerDeviceSettings = playerDeviceSettingsStore?.settings?.value
        val snapshottedUserResolutionCap =
            if (storedPlayerDeviceSettings != null) {
                storedPlayerDeviceSettings.maxVideoResolution.resolutionCap
            } else {
                requestPolicy.userVideoResolutionCap
            }
        val effectiveQualityPolicy =
            (
                qualityPolicy
                    ?: maxStreamingBitrate?.let { bitrate -> PlaybackQualityPolicy.fixed(bitrate) }
                    ?: PlaybackQualityPolicy.Auto
            ).normalized()
        val policyBitrateConstraint =
            requestPolicy.bitrateConstraint.takeUnless { constraint ->
                constraint == PlaybackBitrateConstraint.NoClientLimit
            } ?: effectiveQualityPolicy.toBitrateConstraint()
        val effectiveMaxStreamingBitrate =
            when (policyBitrateConstraint) {
                is PlaybackBitrateConstraint.ExactUserLimit,
                is PlaybackBitrateConstraint.AutoSessionLimit,
                -> policyBitrateConstraint.bitrateBps

                PlaybackBitrateConstraint.NoClientLimit,
                -> effectiveQualityPolicy.maxBitrateBps
            }
        // Without a settings store the default-settings policy stays local: it
        // must not become the authoritative snapshot the wire profile reuses.
        val playerDevicePolicy =
            deviceProfileProvider
                ?.capabilities(requestPolicy.backend)
                ?.let { capabilities ->
                    resolvePlayerDevicePolicy(
                        capabilities = capabilities,
                        settings = storedPlayerDeviceSettings ?: PlayerDeviceSettings(),
                    )
                }
        val planningRequestPolicy =
            requestPolicy.copy(
                bitrateConstraint = policyBitrateConstraint,
                userVideoResolutionCap = snapshottedUserResolutionCap,
                userVideoResolutionCapIsResolved = storedPlayerDeviceSettings != null || requestPolicy.userVideoResolutionCap != null,
                // Always replaced, never inherited: a caller's earlier snapshot
                // describes a previous plan's settings and route.
                effectivePlayerDevicePolicy = playerDevicePolicy.takeIf { storedPlayerDeviceSettings != null },
            )
        val deviceCapabilities = playerDevicePolicy?.capabilities
        // Capability facts are still sent in the device profile, but an initial
        // Auto/Original request must not turn a predictive VLC guess into a
        // hidden quality cap or forced stream change.
        val effectiveQualityCapOrigin = qualityCapOrigin.takeIf { effectiveMaxStreamingBitrate != null }
        val effectiveRequestPolicy =
            planningRequestPolicy.copy(
                qualityResolutionCap =
                    effectiveQualityCapOrigin
                        ?.takeIf(PlaybackQualityCapOrigin::isUserSelectedRung)
                        ?.let { qualityRungForBitrate(effectiveMaxStreamingBitrate)?.resolutionCap },
                qualityCapOrigin = effectiveQualityCapOrigin,
                clientTrigger = planningRequestPolicy.clientTrigger,
            )
        val playbackInfoSubtitleStreamIndex = subtitleSelection.wireIndexOrNull()
        val directPlan =
            directPlayPlanner
                .plan(
                    session = session,
                    itemId = itemId,
                    mediaSourceId = mediaSourceId,
                    startPositionTicks = startPositionTicks,
                    detailMediaStreams = detailMediaStreams,
                ).copy(
                    selectedAudioStreamIndex = audioStreamIndex,
                    embeddedSubtitleTracks =
                        fallbackEmbeddedSubtitleTracks(
                            streams = detailMediaStreams,
                            deviceCapabilities = deviceCapabilities,
                        ),
                    selectedSubtitleStreamIndex = subtitleSelection.selectedIndexOrNull(),
                    maxStreamingBitrate = effectiveMaxStreamingBitrate,
                    qualityCapOrigin = effectiveQualityCapOrigin,
                    resolutionPolicy =
                        resolutionPolicyFor(
                            videoStream = detailMediaStreams.firstVideoStreamOrNull(),
                            deviceCapabilities = deviceCapabilities,
                            qualityRungCeiling = effectiveRequestPolicy.qualityResolutionCap,
                            userResolutionCeiling = effectiveRequestPolicy.userVideoResolutionCap,
                        ),
                    clientTrigger = effectiveRequestPolicy.clientTrigger,
                    qualityPolicy = effectiveQualityPolicy,
                    bitrateConstraint = effectiveRequestPolicy.bitrateConstraint,
                    recoveryIntent = effectiveRequestPolicy.recoveryIntent,
                    videoExpected = detailMediaStreams.any { stream -> stream.type.equals("Video", ignoreCase = true) },
                )

        val planned =
            requestPlaybackInfo(
                itemId = itemId,
                mediaSourceId = mediaSourceId,
                startTimeTicks = startPositionTicks,
                audioStreamIndex = audioStreamIndex,
                subtitleStreamIndex = playbackInfoSubtitleStreamIndex,
                initialMaxStreamingBitrate = effectiveMaxStreamingBitrate,
                initialQualityCapOrigin = effectiveQualityCapOrigin,
                requestPolicy = effectiveRequestPolicy,
            ).fold(
                onSuccess = { attempt ->
                    val attemptedDirectPlan =
                        directPlan.copy(
                            maxStreamingBitrate = attempt.maxStreamingBitrate,
                            qualityCapOrigin = attempt.qualityCapOrigin,
                            qualityPolicy = effectiveQualityPolicy,
                            bitrateConstraint = attempt.requestPolicy.bitrateConstraint,
                            recoveryIntent = attempt.requestPolicy.recoveryIntent,
                        )
                    try {
                        decidePlan(
                            directPlan = attemptedDirectPlan,
                            playbackInfo = attempt.playbackInfo,
                            serverUrl = session.serverUrl,
                            subtitleSelection = subtitleSelection,
                            deviceCapabilities = deviceCapabilities,
                            detailMediaStreams = detailMediaStreams,
                            requestPolicy = attempt.requestPolicy,
                        )
                    } catch (exception: PlaybackPlanningException.SourceVideoCopyRejected) {
                        if (effectiveQualityPolicy.mode == PlaybackQualityMode.Original) {
                            throw PlaybackPlanningException.SourceVideoCopyUnsupported(
                                attemptedRequestPolicy = attempt.requestPolicy,
                                attemptedMaxStreamingBitrate = attempt.maxStreamingBitrate,
                                attemptedQualityCapOrigin = attempt.qualityCapOrigin,
                                attemptedQualityPolicy = effectiveQualityPolicy,
                                cause = exception,
                            )
                        }
                        recoverWithForcedTranscode(
                            directPlan = attemptedDirectPlan,
                            itemId = itemId,
                            mediaSourceId = mediaSourceId,
                            startPositionTicks = startPositionTicks,
                            audioStreamIndex = audioStreamIndex,
                            subtitleStreamIndex = playbackInfoSubtitleStreamIndex,
                            serverUrl = session.serverUrl,
                            subtitleSelection = subtitleSelection,
                            deviceCapabilities = deviceCapabilities,
                            detailMediaStreams = detailMediaStreams,
                            requestPolicy = attempt.requestPolicy,
                        )
                    } catch (_: PlaybackPlanningException.NoSupportedStream) {
                        throw PlaybackPlanningException.NoSupportedStream
                    }
                },
                onFailure = { throwable ->
                    // A failed request is not compatibility evidence: never
                    // admit an unverified local URL or a forced-transcode
                    // retry. The snapshot keeps the attempted backend and
                    // source context for the caller's existing failure report.
                    playbackDiagnosticsContext?.recordFailure(
                        backend = effectiveRequestPolicy.backend,
                        capabilities = deviceCapabilities,
                        source =
                            detailMediaStreams.toDiagnosticsSourceDescriptor(
                                container = sourceContainer,
                                selectedAudioStreamIndex = audioStreamIndex,
                            ),
                    )
                    throw throwable
                },
            )
        return if (
            planned.mediaSourceId == mediaSourceId &&
            subtitleSelection is SubtitleSelectionIntent.LocalAsset &&
            localSubtitleAsset?.assetId == subtitleSelection.assetId
        ) {
            planned.copy(
                selectedSubtitleStreamIndex = null,
                subtitleAsset = localSubtitleAsset,
                plannedSubtitle = PlannedSubtitle.LocalAsset(localSubtitleAsset.assetId, SubtitleKind.Text),
            )
        } else {
            planned
        }
    }

    private suspend fun requestPlaybackInfo(
        itemId: String,
        mediaSourceId: String,
        startTimeTicks: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        initialMaxStreamingBitrate: Long?,
        initialQualityCapOrigin: PlaybackQualityCapOrigin?,
        requestPolicy: PlaybackInfoRequestPolicy,
    ): Result<PlaybackInfoAttempt> {
        val playbackInfo =
            mediaRepository
                .getPlaybackInfo(
                    itemId = itemId,
                    mediaSourceId = mediaSourceId,
                    startTimeTicks = startTimeTicks,
                    audioStreamIndex = audioStreamIndex,
                    subtitleStreamIndex = subtitleStreamIndex,
                    maxStreamingBitrate = initialMaxStreamingBitrate,
                    requestPolicy = requestPolicy,
                ).getOrElse { throwable -> return Result.failure(throwable) }

        return Result.success(
            PlaybackInfoAttempt(
                playbackInfo = playbackInfo,
                maxStreamingBitrate = initialMaxStreamingBitrate,
                qualityCapOrigin = initialQualityCapOrigin,
                requestPolicy = requestPolicy,
            ),
        )
    }

    /**
     * One bounded retry for a source that cannot be handed to the decoder
     * unchanged. The policy retains the current backend while denying both
     * source-copy paths, so a server that ignores the request cannot slip a
     * DirectPlay or DirectStream response back through [decidePlan].
     */
    private suspend fun recoverWithForcedTranscode(
        directPlan: PlaybackPlan,
        itemId: String,
        mediaSourceId: String,
        startPositionTicks: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        serverUrl: String,
        subtitleSelection: SubtitleSelectionIntent,
        deviceCapabilities: DeviceDecodingCapabilities?,
        detailMediaStreams: List<PlaybackMediaStream>,
        requestPolicy: PlaybackInfoRequestPolicy,
    ): PlaybackPlan {
        // Attributed so the debug overlay and diagnostics can say WHY this session
        // transcodes: the server reports no TranscodeReason for a forced re-encode,
        // so this is the only visible cause. An already-present trigger (this
        // recovery can be reached from another fallback's replan) is preserved —
        // it names the earlier cause the user should see first.
        val userResolutionTrigger =
            PlaybackClientTrigger.UserResolutionLimit.takeIf {
                userResolutionIsSoleCopyCause(
                    videoStream = detailMediaStreams.firstVideoStreamOrNull(),
                    deviceCapabilities = deviceCapabilities,
                    qualityRungCeiling = requestPolicy.qualityResolutionCap,
                    userResolutionCeiling = requestPolicy.userVideoResolutionCap,
                )
            }
        val recoveryTrigger = requestPolicy.clientTrigger ?: userResolutionTrigger ?: PlaybackClientTrigger.DecodeCapabilityCap
        val transcodeOnlyPolicy =
            requestPolicy.copy(
                enableDirectPlay = false,
                enableDirectStream = false,
                clientTrigger = recoveryTrigger,
                recoveryIntent = PlaybackRecoveryIntent.Compatibility,
                // AllowVideoStreamCopy=false is what actually forces the video
                // re-encode: with it true a "transcode" can remux the oversize
                // video verbatim, invisibly (docs/engineering/data-playback.md).
                // This flag is also decidePlan's proof that the recovery response's
                // transcode is safe to accept for a copy-refused source.
                allowVideoStreamCopy = false,
                // This requests a bounded output for the server capability probe,
                // but the missing-source-rate path remains fail-closed until that
                // server behavior is recorded as verified.
                maxFramerate =
                    forcedTranscodeMaxFramerate(
                        effectivePlaybackCeiling(
                            videoStream = detailMediaStreams.firstVideoStreamOrNull(),
                            deviceCapabilities = deviceCapabilities,
                            qualityRungCeiling = requestPolicy.qualityResolutionCap,
                            userResolutionCeiling = requestPolicy.userVideoResolutionCap,
                        ),
                    ),
            )
        val recoveryPlaybackInfo =
            mediaRepository
                .getPlaybackInfo(
                    itemId = itemId,
                    mediaSourceId = mediaSourceId,
                    startTimeTicks = startPositionTicks,
                    audioStreamIndex = audioStreamIndex,
                    subtitleStreamIndex = subtitleStreamIndex,
                    maxStreamingBitrate = directPlan.maxStreamingBitrate,
                    requestPolicy = transcodeOnlyPolicy,
                ).getOrElse { throwable ->
                    throw PlaybackPlanningException.SourceVideoCopyUnsupported(
                        attemptedRequestPolicy = transcodeOnlyPolicy,
                        attemptedMaxStreamingBitrate = directPlan.maxStreamingBitrate,
                        attemptedQualityCapOrigin = directPlan.qualityCapOrigin,
                        attemptedQualityPolicy = directPlan.qualityPolicy,
                        cause = throwable,
                    )
                }
        return try {
            decidePlan(
                // The plan is what the overlay reads (decidePlan carries
                // resolvedPlan.clientTrigger forward), so the policy alone is not
                // enough — the trigger must be on the plan too.
                directPlan = directPlan.copy(clientTrigger = recoveryTrigger),
                playbackInfo = recoveryPlaybackInfo,
                serverUrl = serverUrl,
                subtitleSelection = subtitleSelection,
                deviceCapabilities = deviceCapabilities,
                detailMediaStreams = detailMediaStreams,
                requestPolicy = transcodeOnlyPolicy,
            )
        } catch (exception: PlaybackPlanningException.SourceVideoCopyRejected) {
            throw PlaybackPlanningException.SourceVideoCopyUnsupported(
                attemptedRequestPolicy = transcodeOnlyPolicy,
                attemptedMaxStreamingBitrate = directPlan.maxStreamingBitrate,
                attemptedQualityCapOrigin = directPlan.qualityCapOrigin,
                attemptedQualityPolicy = directPlan.qualityPolicy,
                cause = exception,
            )
        } catch (exception: PlaybackPlanningException.NoSupportedStream) {
            throw PlaybackPlanningException.SourceVideoCopyUnsupported(
                attemptedRequestPolicy = transcodeOnlyPolicy,
                attemptedMaxStreamingBitrate = directPlan.maxStreamingBitrate,
                attemptedQualityCapOrigin = directPlan.qualityCapOrigin,
                attemptedQualityPolicy = directPlan.qualityPolicy,
                cause = exception,
            )
        }
    }

    private fun fallbackEmbeddedSubtitleTracks(
        streams: List<PlaybackMediaStream>,
        deviceCapabilities: DeviceDecodingCapabilities?,
    ): List<PlannedEmbeddedTrack> =
        subtitleStreamIdentities(streams)
            .filter { identity ->
                val stream = identity.stream
                !stream.isExternalSubtitle() &&
                    deviceCapabilities
                        ?.subtitleProfiles
                        ?.firstOrNull { profile -> subtitleFormatsEquivalent(profile.format, stream.normalizedSubtitleFormat()) }
                        ?.deliveryMethods
                        ?.contains(SubtitleDeliveryMethod.Embed) == true
            }.mapIndexedNotNull { ordinal, identity ->
                identity.selectableIndex?.let { index ->
                    identity.stream.toPlannedEmbeddedTrack(
                        streamIndex = index,
                        filteredContainerOrdinal = ordinal,
                        trackKind = EmbeddedTrackKind.Subtitle,
                    )
                }
            }
}

fun decidePlan(
    directPlan: PlaybackPlan,
    playbackInfo: PlaybackInfo,
    serverUrl: String,
    subtitleSelection: SubtitleSelectionIntent = SubtitleSelectionIntent.Unspecified,
    deviceCapabilities: DeviceDecodingCapabilities? = null,
    detailMediaStreams: List<PlaybackMediaStream> = emptyList(),
    requestPolicy: PlaybackInfoRequestPolicy = PlaybackInfoRequestPolicy(),
): PlaybackPlan {
    val mediaSource =
        playbackInfo.mediaSources.firstOrNull { source -> source.id == directPlan.mediaSourceId }
            ?: playbackInfo.mediaSources.firstOrNull()
            ?: throw PlaybackPlanningException.NoSupportedStream
    val selectedMediaSourceId = mediaSource.id ?: directPlan.mediaSourceId
    val sameSource = selectedMediaSourceId == directPlan.mediaSourceId
    val matchingDetailStreams = if (sameSource) detailMediaStreams else emptyList()
    val detailVideoStream = matchingDetailStreams.firstVideoStreamOrNull()
    val videoStream =
        mediaSource.mediaStreams
            .firstOrNull { stream -> stream.type.equals("Video", ignoreCase = true) }
            // The response and the item detail describe the same file but can
            // disagree on OPTIONAL metadata; a missing dimension or frame rate
            // fails closed, so borrow the field from detail rather than erroring
            // on a source whose metadata another endpoint already carries.
            //
            // ONLY when the resolved source IS the requested version: the
            // fallback above can select a different version when the requested
            // id is absent from the response, and the caller's detail streams
            // describe the REQUESTED version — borrowing across versions could
            // fill a 60fps file's missing rate with another file's 24fps and
            // permit an unsafe copy. A mismatched source keeps its own metadata
            // and fails closed on what it lacks.
            ?.withMetadataBorrowedFrom(detailVideoStream)
            ?: detailVideoStream
    val resolutionPolicy =
        resolutionPolicyFor(
            videoStream = videoStream,
            deviceCapabilities = deviceCapabilities,
            qualityRungCeiling = requestPolicy.qualityResolutionCap,
            userResolutionCeiling = requestPolicy.userVideoResolutionCap,
        )
    val effectiveBound =
        effectivePlaybackCeiling(
            videoStream = videoStream,
            deviceCapabilities = deviceCapabilities,
            qualityRungCeiling = requestPolicy.qualityResolutionCap,
            userResolutionCeiling = requestPolicy.userVideoResolutionCap,
        )
    val metadataInsufficient =
        (videoStream != null || directPlan.videoExpected) &&
            sourceVideoMetadataIsInsufficientForActiveCopyPolicy(
                videoStream = videoStream,
                deviceCapabilities = deviceCapabilities,
                requestPolicy = requestPolicy,
            )
    val sourceCopyPreflight =
        if (
            videoStream == null &&
            !directPlan.videoExpected
        ) {
            SourceVideoCopyPreflight(
                allowsSourceCopy = true,
                allowsUnverifiedTranscode = true,
                hasFiniteCapabilityCap = false,
            )
        } else {
            sourceVideoCopyPreflight(
                videoStream = videoStream,
                effectiveBound = effectiveBound,
                unsupportedRangeTypesByCodec =
                    deviceCapabilities?.unsupportedVideoRangeTypesByCodec.orEmpty(),
                metadataInsufficient = metadataInsufficient,
                resolutionPolicy = resolutionPolicy,
                finiteLimitSources =
                    finiteLimitSourcesFor(
                        videoStream = videoStream,
                        deviceCapabilities = deviceCapabilities,
                        resolutionPolicy = resolutionPolicy,
                    ),
            )
        }
    sourceCopyPreflight.rejectionDetail?.let { detail ->
        logSourceVideoCopyRejection(
            detail = detail,
            directPlan = directPlan,
            requestPolicy = requestPolicy,
        )
    }
    val sourceBitrate = mediaSource.bitrate ?: videoStream?.bitRate
    val selectedAudioIndex =
        mediaSource.defaultAudioStreamIndex?.takeIf { it >= 0 }
            ?: directPlan.selectedAudioStreamIndex.takeIf { sameSource }
    val sourceSubtitleSelection = if (sameSource) subtitleSelection else SubtitleSelectionIntent.Off
    val requestedSubtitleIndex = sourceSubtitleSelection.selectedIndexOrNull()
    // Keep collisions distinguishable from omissions: only an omission can borrow a detail descriptor.
    val responseSubtitles =
        subtitleStreamIdentities(mediaSource.mediaStreams).associateBy { identity ->
            identity.stream.index ?: identity.originalPosition
        }
    val responseTracks = responseEmbeddedSubtitleTracks(mediaSource.mediaStreams)
    val selectedIdentity = requestedSubtitleIndex?.let(responseSubtitles::get)
    val ambiguousSelection = selectedIdentity != null && selectedIdentity.selectableIndex == null
    if (!sameSource || ambiguousSelection) {
        playbackInfoPlannerLogger.i {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.Planner,
                    event = if (sameSource) PlaybackDiagnosticEvent.Rejected else PlaybackDiagnosticEvent.Fallback,
                    platform = PlaybackDiagnosticPlatform.Shared,
                    backend = requestPolicy.backend,
                    sessionSequence = requestPolicy.diagnosticSessionSequence,
                    trackKind = PlaybackDiagnosticTrackKind.Subtitle.takeIf { ambiguousSelection },
                    mappingReason = NativeTrackMappingReason.AmbiguousIdentity.takeIf { ambiguousSelection },
                ),
            )
        }
    }
    val plannedSubtitle =
        resolveResponseSubtitle(
            stream = selectedIdentity?.stream?.takeUnless { ambiguousSelection },
            selectedStreamIndex = requestedSubtitleIndex,
            embeddedTracks = responseTracks,
            detailMediaStreams = if (ambiguousSelection) emptyList() else matchingDetailStreams,
            serverUrl = serverUrl,
        )
    val subtitleAsset = (plannedSubtitle as? PlannedSubtitle.Track)?.externalResource
    val subtitleMethod =
        when (plannedSubtitle) {
            PlannedSubtitle.Off -> SubtitleDeliveryMethod.Drop
            is PlannedSubtitle.Track -> plannedSubtitle.deliveryMethod
            is PlannedSubtitle.LocalAsset -> SubtitleDeliveryMethod.Drop
            is PlannedSubtitle.OfflineSidecar -> SubtitleDeliveryMethod.Drop
            is PlannedSubtitle.Unavailable -> SubtitleDeliveryMethod.Drop
        }
    val directStreamSubtitleIndex =
        if (sourceSubtitleSelection == SubtitleSelectionIntent.Off || ambiguousSelection) {
            OFF_SUBTITLE_STREAM_INDEX
        } else {
            requestedSubtitleIndex
        }
    val deviceId = directPlan.streamUrl.substringAfter("deviceId=", "").substringBefore('&')
    val directStreamContainer = normalizedStreamContainer(mediaSource.transcodingContainer)
    // HLS participates in native ordering, but only Embed permits a later direct local switch.
    val retainedEmbeddedSubtitleTracks =
        responseTracks.filter { track ->
            responseSubtitles[track.jellyfinStreamIndex]?.stream?.deliveryMethod.equals("Embed", ignoreCase = true)
        } +
            directPlan.embeddedSubtitleTracks.filter { track ->
                val response = responseSubtitles[track.jellyfinStreamIndex]
                when {
                    !sameSource -> false
                    response == null -> true
                    response.selectableIndex == null || response.stream.isExternalSubtitle() -> false
                    else -> response.stream.deliveryMethod.equals("Drop", ignoreCase = true)
                }
            }

    val commonPlan =
        directPlan.copy(
            mediaSourceId = selectedMediaSourceId,
            playSessionId = playbackInfo.playSessionId,
            selectedAudioStreamIndex = selectedAudioIndex,
            embeddedAudioTracks =
                embeddedAudioTracks(
                    streams = mediaSource.mediaStreams,
                    // A standalone caller without a planner snapshot gets the
                    // default-settings policy for the capabilities it supplied.
                    effectivePolicy =
                        requestPolicy.effectivePlayerDevicePolicy
                            ?: deviceCapabilities?.let { capabilities ->
                                resolvePlayerDevicePolicy(
                                    capabilities = capabilities,
                                    settings = PlayerDeviceSettings(),
                                )
                            },
                    container = mediaSource.container,
                ),
            embeddedSubtitleTracks = retainedEmbeddedSubtitleTracks,
            audioSelectionAuthoritative = true,
            selectedSubtitleStreamIndex = requestedSubtitleIndex,
            subtitleAsset = subtitleAsset,
            plannedSubtitle = plannedSubtitle,
            resolutionPolicy = resolutionPolicy,
            sourceBitrateBps = sourceBitrate,
            videoStreamLabel = videoStream?.readableLabel(),
            videoPresentation =
                videoStream?.let { stream ->
                    PlannedVideoPresentation(
                        width = stream.width,
                        height = stream.height,
                        frameRate = stream.realFrameRate,
                        videoRangeType = stream.videoRangeType,
                        bitDepth = stream.bitDepth,
                    )
                },
            videoExpected = videoStream != null || directPlan.videoExpected,
            transcodeReasons = mediaSource.transcodeReasons,
            diagnosticSessionSequence = requestPolicy.diagnosticSessionSequence,
        )
    val transcodingUrl = mediaSource.transcodingUrl
    val resolvedPlan =
        when {
            mediaSource.supportsDirectPlay && requestPolicy.enableDirectPlay && sourceCopyPreflight.allowsSourceCopy ->
                commonPlan.copy(
                    streamUrl = directPlayStreamUrl(serverUrl, directPlan.itemId, selectedMediaSourceId, deviceId),
                    container = mediaSource.container,
                    streamMimeType = playbackStreamMimeType(mediaSource.container, null),
                )
            mediaSource.supportsDirectStream &&
                requestPolicy.enableDirectStream &&
                directStreamContainer != null &&
                sourceCopyPreflight.allowsSourceCopy ->
                commonPlan.copy(
                    streamMode = StreamMode.DirectStream,
                    streamUrl =
                        directStreamUrl(
                            serverUrl = serverUrl,
                            itemId = directPlan.itemId,
                            container = directStreamContainer,
                            mediaSourceId = selectedMediaSourceId,
                            deviceId = deviceId,
                            playSessionId = playbackInfo.playSessionId,
                            audioStreamIndex = selectedAudioIndex,
                            subtitleStreamIndex = directStreamSubtitleIndex,
                            subtitleMethod = subtitleMethod,
                        ),
                    container = directStreamContainer,
                    streamMimeType = playbackStreamMimeType(directStreamContainer, mediaSource.transcodingSubProtocol),
                )
            mediaSource.supportsTranscoding &&
                !transcodingUrl.isNullOrBlank() &&
                sourceCopyPreflight.allowsUnverifiedTranscode &&
                // A copy-refused source may only take a transcode whose request
                // provably forced a video re-encode: with AllowVideoStreamCopy
                // left true the server can remux the refused video verbatim and
                // nothing in the response reveals it (the TranscodeReasons stay
                // unchanged — server-behaviors item 12). The recovery re-request
                // sets the flag false, which is what makes its response safe.
                (sourceCopyPreflight.allowsSourceCopy || !requestPolicy.allowVideoStreamCopy) -> {
                val transcodeUrl =
                    resolveServerRelativeUrl(
                        serverUrl = serverUrl,
                        url = transcodingUrl,
                    )
                val cappedUrl =
                    transcodeResolutionCap(
                        transcodingUrl = transcodeUrl,
                        sourceWidth = videoStream?.width,
                        sourceHeight = videoStream?.height,
                        videoResolutionsByCodec = deviceCapabilities?.videoResolutionsByCodec.orEmpty(),
                        sourceFrameRate = videoStream?.realFrameRate,
                        qualityRungCeiling = requestPolicy.qualityResolutionCap,
                        userResolutionCeiling = requestPolicy.userVideoResolutionCap,
                        // Carried as a transcode-URL parameter: PlaybackInfoDto has
                        // no MaxFramerate member, so a request-body field would be
                        // silently ignored and unfalsifiable by the server probe.
                        maxFramerate = requestPolicy.maxFramerate,
                    )
                if (cappedUrl != null) {
                    val cappedWidth =
                        cappedUrl
                            .substringAfterLast("Width=", "")
                            .substringBefore('&')
                            .toIntOrNull()
                    val cappedHeight =
                        cappedUrl
                            .substringAfterLast("Height=", "")
                            .substringBefore('&')
                            .toIntOrNull()
                    // Log only the dimensions: the capped URL carries the ApiKey.
                    playbackInfoPlannerLogger.i {
                        formatPlaybackDiagnostic(
                            PlaybackDiagnostic(
                                stage = PlaybackDiagnosticStage.Planner,
                                event = PlaybackDiagnosticEvent.ResolutionCap,
                                platform = PlaybackDiagnosticPlatform.Shared,
                                sessionSequence = requestPolicy.diagnosticSessionSequence,
                                sourceWidth = videoStream?.width,
                                sourceHeight = videoStream?.height,
                                frameRate = videoStream?.realFrameRate,
                                cappedWidth = cappedWidth,
                                cappedHeight = cappedHeight,
                                resolutionPolicy = commonPlan.resolutionPolicy,
                            ),
                        )
                    }
                }
                val subtitleHonestUrl =
                    subtitleHonestTranscodingUrl(
                        transcodingUrl = cappedUrl ?: transcodeUrl,
                        selectedSubtitleStreamIndex = requestedSubtitleIndex.takeUnless { ambiguousSelection },
                    )
                val mismatchedAttachmentStripped = subtitleHonestUrl != (cappedUrl ?: transcodeUrl)
                if (mismatchedAttachmentStripped) {
                    playbackInfoPlannerLogger.i {
                        formatPlaybackDiagnostic(
                            PlaybackDiagnostic(
                                stage = PlaybackDiagnosticStage.Planner,
                                event = PlaybackDiagnosticEvent.Rejected,
                                platform = PlaybackDiagnosticPlatform.Shared,
                                sessionSequence = requestPolicy.diagnosticSessionSequence,
                                trackKind = PlaybackDiagnosticTrackKind.Subtitle,
                            ),
                        )
                    }
                }
                // An Encode-delivery track renders ONLY inside the transcode
                // video. When the server attached a DIFFERENT stream and the
                // strip removed it, nothing will burn the requested track —
                // publishing it as active would lie, so it demotes to
                // Unavailable and the existing forced-Encode fallback recovers
                // it. A URL that never carried subtitle params is left alone.
                val transcodePlannedSubtitle =
                    if (
                        mismatchedAttachmentStripped &&
                        plannedSubtitle is PlannedSubtitle.Track &&
                        plannedSubtitle.deliveryMethod == SubtitleDeliveryMethod.Encode
                    ) {
                        PlannedSubtitle.Unavailable(
                            streamIndex = plannedSubtitle.streamIndex,
                            kind = plannedSubtitle.kind,
                            normalizedFormat = plannedSubtitle.normalizedFormat,
                            reason = "Encode subtitle absent from transcode",
                            allowEncodeFallback = true,
                            activationTarget = plannedSubtitle.activationTarget,
                        )
                    } else {
                        plannedSubtitle
                    }
                commonPlan.copy(
                    streamMode = StreamMode.Transcode,
                    streamUrl = subtitleHonestUrl,
                    plannedSubtitle = transcodePlannedSubtitle,
                    container = mediaSource.transcodingContainer ?: mediaSource.container,
                    streamMimeType = playbackStreamMimeType(mediaSource.transcodingContainer, mediaSource.transcodingSubProtocol),
                    effectiveTranscodeMaxStreamingBitrate = commonPlan.maxStreamingBitrate,
                )
            }
            !sourceCopyPreflight.allowsSourceCopy ->
                throw PlaybackPlanningException.SourceVideoCopyRejected(
                    detail = sourceCopyPreflight.rejectionDetail ?: error("Rejected source copy requires diagnostic detail."),
                )
            else -> throw PlaybackPlanningException.NoSupportedStream
        }
    playbackInfoPlannerLogger.i {
        formatPlaybackDiagnostic(
            PlaybackDiagnostic(
                stage = PlaybackDiagnosticStage.Planner,
                event = Resolved,
                platform = PlaybackDiagnosticPlatform.Shared,
                backend = requestPolicy.backend,
                sessionSequence = requestPolicy.diagnosticSessionSequence,
                streamMode = resolvedPlan.streamMode,
                requestPolicy = requestPolicy.diagnosticClass(),
                deliveryMethod = subtitleMethod,
                clientTrigger = resolvedPlan.clientTrigger,
                qualityCapOrigin = resolvedPlan.qualityCapOrigin,
                capabilityResult = sourceCopyPreflight.diagnosticResult(),
                resolutionPolicy = resolvedPlan.resolutionPolicy,
                transcodeReasons = resolvedPlan.transcodeReasons,
                startPositionMs = resolvedPlan.startPositionMs,
                sourceWidth = videoStream?.width,
                sourceHeight = videoStream?.height,
                frameRate = videoStream?.realFrameRate,
                sourceBitDepth = videoStream?.bitDepth,
                sourceVideoRangeType = videoStream?.videoRangeType,
                sourceBitrateBps = resolvedPlan.sourceBitrateBps ?: videoStream?.bitRate,
                codec = videoStream?.codec,
                container = resolvedPlan.container,
                requestCapBitrateBps = resolvedPlan.maxStreamingBitrate,
                effectiveTranscodeCapBitrateBps = resolvedPlan.effectiveTranscodeMaxStreamingBitrate,
                qualityPolicyMode = resolvedPlan.qualityPolicy.mode,
                bitrateConstraint = resolvedPlan.bitrateConstraint.diagnosticName(),
                recoveryIntent = resolvedPlan.recoveryIntent,
            ),
        )
    }
    return resolvedPlan
}

private fun resolveResponseSubtitle(
    stream: PlaybackMediaStream?,
    selectedStreamIndex: Int?,
    embeddedTracks: List<PlannedEmbeddedTrack>,
    detailMediaStreams: List<PlaybackMediaStream>,
    serverUrl: String,
): PlannedSubtitle {
    if (selectedStreamIndex == null) return PlannedSubtitle.Off
    if (stream == null) {
        val format =
            subtitleStreamIdentities(detailMediaStreams)
                .firstOrNull { identity -> identity.selectableIndex == selectedStreamIndex }
                ?.stream
                ?.normalizedSubtitleFormat()
        return PlannedSubtitle.Unavailable(
            streamIndex = selectedStreamIndex,
            kind = subtitleKind(format),
            normalizedFormat = format,
            reason = "Selected response stream missing",
            allowEncodeFallback = format != null,
        )
    }
    val format = stream.normalizedSubtitleFormat()
    val kind = subtitleKind(format)
    val delivery = stream.deliveryMethod.toSubtitleDeliveryMethod()
    if (delivery == SubtitleDeliveryMethod.Drop || delivery == SubtitleDeliveryMethod.Unavailable) {
        return PlannedSubtitle.Unavailable(
            selectedStreamIndex,
            kind,
            format,
            "Server did not approve subtitle delivery",
            allowEncodeFallback = format != null,
        )
    }
    val external = if (delivery == SubtitleDeliveryMethod.External) stream.toExternalSubtitle(serverUrl) else null
    if (delivery == SubtitleDeliveryMethod.External && external == null) {
        return PlannedSubtitle.Unavailable(
            selectedStreamIndex,
            kind,
            format,
            "External subtitle URL or MIME is unsupported",
            allowEncodeFallback = format != null,
        )
    }
    return PlannedSubtitle.Track(
        streamIndex = selectedStreamIndex,
        embeddedTrack = embeddedTracks.firstOrNull { descriptor -> descriptor.jellyfinStreamIndex == selectedStreamIndex },
        deliveryMethod = delivery,
        kind = kind,
        externalResource = external,
        normalizedFormat = format,
    )
}

private fun String?.toSubtitleDeliveryMethod(): SubtitleDeliveryMethod =
    when {
        equals("Drop", true) -> SubtitleDeliveryMethod.Drop
        equals("Embed", true) -> SubtitleDeliveryMethod.Embed
        equals("External", true) -> SubtitleDeliveryMethod.External
        equals("Hls", true) -> SubtitleDeliveryMethod.Hls
        equals("Encode", true) -> SubtitleDeliveryMethod.Encode
        else -> SubtitleDeliveryMethod.Unavailable
    }

private data class SourceVideoCopyPreflight(
    val allowsSourceCopy: Boolean,
    val allowsUnverifiedTranscode: Boolean,
    val hasFiniteCapabilityCap: Boolean,
    val rejectionDetail: SourceVideoCopyRejectionDetail? = null,
)

private fun sourceVideoMetadataIsInsufficientForActiveCopyPolicy(
    videoStream: PlaybackMediaStream?,
    deviceCapabilities: DeviceDecodingCapabilities?,
    requestPolicy: PlaybackInfoRequestPolicy,
): Boolean {
    val hasGlobalResolutionBound =
        requestPolicy.qualityResolutionCap.hasFiniteVideoBound() ||
            requestPolicy.userVideoResolutionCap.hasFiniteVideoBound()
    val hasFiniteDeviceBound =
        deviceCapabilities
            ?.videoResolutionsByCodec
            ?.values
            ?.any { bound -> bound.hasFiniteVideoBound() } == true

    if (videoStream == null) {
        return hasGlobalResolutionBound || hasFiniteDeviceBound
    }

    val codec = canonicalVideoCodec(videoStream.codec)
    if (codec == null) {
        return hasFiniteDeviceBound
    }

    return false
}

private fun VideoCodecResolution?.hasFiniteVideoBound(): Boolean =
    this != null &&
        (maxWidth != null || maxHeight != null || maxFrameArea != null || maxFrameAreaPerSecond != null)

private fun sourceVideoCopyPreflight(
    videoStream: PlaybackMediaStream?,
    effectiveBound: VideoCodecResolution?,
    unsupportedRangeTypesByCodec: Map<String, Set<String>> = emptyMap(),
    metadataInsufficient: Boolean = false,
    resolutionPolicy: PlaybackResolutionPolicy = PlaybackResolutionPolicy.NoCap,
    finiteLimitSources: Set<CapabilityEvidenceSource> = emptySet(),
): SourceVideoCopyPreflight {
    val codec = canonicalVideoCodec(videoStream?.codec)

    fun rejected(
        reason: SourceVideoCopyRejectionReason,
        binding: SourceVideoCopyBinding,
        allowsUnverifiedTranscode: Boolean = true,
        sourceFrameArea: Long? = null,
        sourceFrameAreaPerSecond: Long? = null,
    ): SourceVideoCopyPreflight =
        SourceVideoCopyPreflight(
            allowsSourceCopy = false,
            allowsUnverifiedTranscode = allowsUnverifiedTranscode,
            hasFiniteCapabilityCap = true,
            rejectionDetail =
                SourceVideoCopyRejectionDetail(
                    reason = reason,
                    binding = binding,
                    codec = codec,
                    sourceWidth = videoStream?.width,
                    sourceHeight = videoStream?.height,
                    sourceFrameRate = videoStream?.realFrameRate,
                    sourceFrameArea = sourceFrameArea,
                    sourceFrameAreaPerSecond = sourceFrameAreaPerSecond,
                    effectiveBound = effectiveBound,
                    resolutionPolicy = resolutionPolicy,
                    finiteLimitSources = finiteLimitSources,
                ),
        )

    if (metadataInsufficient) {
        return if (videoStream == null) {
            rejected(SourceVideoCopyRejectionReason.MissingVideoMetadata, SourceVideoCopyBinding.VideoMetadata)
        } else {
            rejected(SourceVideoCopyRejectionReason.MissingCodecMetadata, SourceVideoCopyBinding.Codec)
        }
    }
    if (
        videoStream != null &&
        VideoRangeTypePolicy.isExplicitlyUnsupported(
            codec = videoStream.codec,
            rangeType = videoStream.videoRangeType,
            unsupportedRangeTypesByCodec = unsupportedRangeTypesByCodec,
        )
    ) {
        return rejected(
            reason = SourceVideoCopyRejectionReason.UnsupportedRange,
            binding = SourceVideoCopyBinding.Range,
        )
    }
    if (videoStream == null || effectiveBound == null) {
        return SourceVideoCopyPreflight(
            allowsSourceCopy = true,
            allowsUnverifiedTranscode = true,
            hasFiniteCapabilityCap = false,
        )
    }
    if (!effectiveBound.hasFiniteVideoBound()) {
        // An unknown bound is not evidence that this concrete source is
        // unsupported. The authoritative profile remains the server-facing
        // compatibility contract; only a measured finite bound rejects copy.
        return SourceVideoCopyPreflight(
            allowsSourceCopy = true,
            allowsUnverifiedTranscode = true,
            hasFiniteCapabilityCap = false,
        )
    }
    val width = videoStream.width
    val height = videoStream.height
    if (width == null || height == null || width <= 0 || height <= 0) {
        // Unknown source dimensions: unprovable for a copy, so never copy — but
        // the transcode stays available, because output dimensions ARE
        // expressible as profile conditions (the mechanism this plan adds). The
        // transcode-refusing fail-closed below is reserved for the frame-rate
        // case, which no profile condition can express.
        return rejected(
            reason = SourceVideoCopyRejectionReason.MissingDimensions,
            binding = SourceVideoCopyBinding.Dimensions,
        )
    }
    val frameArea = blockPaddedArea(width, height)
    val frameRate = videoStream.realFrameRate
    val maxWidth = effectiveBound.maxWidth
    val maxHeight = effectiveBound.maxHeight
    val maxFrameArea = effectiveBound.maxFrameArea
    val maxFrameAreaPerSecond = effectiveBound.maxFrameAreaPerSecond
    val hasFiniteThroughput = maxFrameAreaPerSecond != null
    if (hasFiniteThroughput && (frameRate == null || !frameRate.isFinite() || frameRate <= 0.0)) {
        // PlaybackInfo does not expose negotiated output rate. Until a pinned
        // MaxFramerate request is probe-verified, an unknown-rate recovery is
        // not provably safe and must fail closed after its one retry.
        return rejected(
            reason = SourceVideoCopyRejectionReason.MissingFrameRate,
            binding = SourceVideoCopyBinding.FrameRate,
            allowsUnverifiedTranscode = false,
            sourceFrameArea = frameArea,
        )
    }
    if (maxWidth != null && width > maxWidth) {
        return rejected(SourceVideoCopyRejectionReason.WidthExceeded, SourceVideoCopyBinding.Width, sourceFrameArea = frameArea)
    }
    if (maxHeight != null && height > maxHeight) {
        return rejected(SourceVideoCopyRejectionReason.HeightExceeded, SourceVideoCopyBinding.Height, sourceFrameArea = frameArea)
    }
    if (maxFrameArea != null && frameArea > maxFrameArea) {
        return rejected(
            SourceVideoCopyRejectionReason.FrameAreaExceeded,
            SourceVideoCopyBinding.FrameArea,
            sourceFrameArea = frameArea,
        )
    }
    val sourceFrameAreaPerSecondExact = frameRate?.let { rate -> frameArea.toDouble() * rate }
    val sourceFrameAreaPerSecond = sourceFrameAreaPerSecondExact?.toLong()
    if (
        sourceFrameAreaPerSecondExact != null &&
        maxFrameAreaPerSecond != null &&
        sourceFrameAreaPerSecondExact > maxFrameAreaPerSecond.toDouble()
    ) {
        return rejected(
            SourceVideoCopyRejectionReason.ThroughputExceeded,
            SourceVideoCopyBinding.Throughput,
            sourceFrameArea = frameArea,
            sourceFrameAreaPerSecond = sourceFrameAreaPerSecond,
        )
    }
    return SourceVideoCopyPreflight(
        allowsSourceCopy = true,
        allowsUnverifiedTranscode = true,
        hasFiniteCapabilityCap = true,
    )
}

private fun finiteLimitSourcesFor(
    videoStream: PlaybackMediaStream?,
    deviceCapabilities: DeviceDecodingCapabilities?,
    resolutionPolicy: PlaybackResolutionPolicy,
): Set<CapabilityEvidenceSource> {
    val hasDeviceBound =
        when (resolutionPolicy) {
            PlaybackResolutionPolicy.VerifiedDeviceCap,
            PlaybackResolutionPolicy.VerifiedDeviceAndQualityRung,
            PlaybackResolutionPolicy.VerifiedDeviceAndUserSetting,
            PlaybackResolutionPolicy.VerifiedDeviceQualityRungAndUserSetting,
            -> true

            PlaybackResolutionPolicy.NoCap,
            PlaybackResolutionPolicy.QualityRung,
            PlaybackResolutionPolicy.UserSetting,
            PlaybackResolutionPolicy.QualityRungAndUserSetting,
            -> false
        }
    if (!hasDeviceBound) return emptySet()
    val evidence = deviceCapabilities?.videoCodecEvidence.orEmpty()
    val codec = canonicalVideoCodec(videoStream?.codec)
    val sources =
        if (codec != null) {
            evidence[codec]?.finiteLimitSources.orEmpty()
        } else {
            evidence.values.flatMapTo(mutableSetOf()) { value -> value.finiteLimitSources }
        }
    return sources.ifEmpty { setOf(CapabilityEvidenceSource.Unknown) }
}

private fun logSourceVideoCopyRejection(
    detail: SourceVideoCopyRejectionDetail,
    directPlan: PlaybackPlan,
    requestPolicy: PlaybackInfoRequestPolicy,
) {
    val bound = detail.effectiveBound
    playbackInfoPlannerLogger.i {
        formatPlaybackDiagnostic(
            PlaybackDiagnostic(
                stage = PlaybackDiagnosticStage.Planner,
                event = PlaybackDiagnosticEvent.Rejected,
                platform = PlaybackDiagnosticPlatform.Shared,
                backend = requestPolicy.backend,
                sessionSequence = requestPolicy.diagnosticSessionSequence,
                requestPolicy = requestPolicy.diagnosticClass(),
                clientTrigger = requestPolicy.clientTrigger,
                qualityCapOrigin = directPlan.qualityCapOrigin,
                requestCapBitrateBps = directPlan.maxStreamingBitrate,
                resolutionPolicy = detail.resolutionPolicy,
                startPositionMs = directPlan.startPositionMs,
                sourceWidth = detail.sourceWidth,
                sourceHeight = detail.sourceHeight,
                frameRate = detail.sourceFrameRate,
                codec = detail.codec,
                reason = detail.reason,
                sourceFrameArea = detail.sourceFrameArea,
                sourceFrameAreaPerSecond = detail.sourceFrameAreaPerSecond,
                effectiveMaxWidth = bound?.maxWidth,
                effectiveMaxHeight = bound?.maxHeight,
                effectiveMaxFrameArea = bound?.maxFrameArea,
                effectiveMaxFrameAreaPerSecond = bound?.maxFrameAreaPerSecond,
                sourceCopyBinding = detail.binding,
                finiteLimitSources = detail.finiteLimitSources,
                qualityPolicyMode = directPlan.qualityPolicy.mode,
                bitrateConstraint = directPlan.bitrateConstraint.diagnosticName(),
                recoveryIntent = requestPolicy.recoveryIntent,
            ),
        )
    }
}

private fun SourceVideoCopyPreflight.diagnosticResult(): PlaybackCapabilityResult =
    when {
        !allowsSourceCopy -> PlaybackCapabilityResult.SourceCopyRejected
        hasFiniteCapabilityCap -> PlaybackCapabilityResult.SourceCopyAllowed
        else -> PlaybackCapabilityResult.NoFiniteCapabilityCap
    }

private fun effectivePlaybackCeiling(
    videoStream: PlaybackMediaStream?,
    deviceCapabilities: DeviceDecodingCapabilities?,
    qualityRungCeiling: VideoCodecResolution?,
    userResolutionCeiling: VideoCodecResolution?,
): VideoCodecResolution? =
    reconcileVideoResolutionBounds(
        deviceCeiling = deviceResolutionCeiling(videoStream, deviceCapabilities),
        qualityRungCeiling = qualityRungCeiling,
        userResolutionCeiling = userResolutionCeiling,
    )

private fun deviceResolutionCeiling(
    videoStream: PlaybackMediaStream?,
    deviceCapabilities: DeviceDecodingCapabilities?,
): VideoCodecResolution? {
    val capabilities = deviceCapabilities ?: return null
    if (capabilities.videoResolutionsByCodec.isEmpty()) return null
    val codec = videoStream?.codec?.let(::canonicalVideoCodec)
    // A populated map without this codec is unknown evidence, not an
    // unsupported-codec claim. Only an actual finite entry can cap copy.
    return codec?.let(capabilities.videoResolutionsByCodec::get)
}

private fun resolutionPolicyFor(
    videoStream: PlaybackMediaStream?,
    deviceCapabilities: DeviceDecodingCapabilities?,
    qualityRungCeiling: VideoCodecResolution?,
    userResolutionCeiling: VideoCodecResolution?,
): PlaybackResolutionPolicy =
    playbackResolutionPolicy(
        deviceCeiling = deviceResolutionCeiling(videoStream, deviceCapabilities),
        qualityRungCeiling = qualityRungCeiling,
        userResolutionCeiling = userResolutionCeiling,
    )

private fun userResolutionIsSoleCopyCause(
    videoStream: PlaybackMediaStream?,
    deviceCapabilities: DeviceDecodingCapabilities?,
    qualityRungCeiling: VideoCodecResolution?,
    userResolutionCeiling: VideoCodecResolution?,
): Boolean {
    if (userResolutionCeiling == null) return false
    val withUserBound =
        sourceVideoCopyPreflight(
            videoStream = videoStream,
            effectiveBound =
                effectivePlaybackCeiling(
                    videoStream = videoStream,
                    deviceCapabilities = deviceCapabilities,
                    qualityRungCeiling = qualityRungCeiling,
                    userResolutionCeiling = userResolutionCeiling,
                ),
            unsupportedRangeTypesByCodec =
                deviceCapabilities?.unsupportedVideoRangeTypesByCodec.orEmpty(),
        )
    if (withUserBound.allowsSourceCopy) return false
    val withoutUserBound =
        sourceVideoCopyPreflight(
            videoStream = videoStream,
            effectiveBound =
                effectivePlaybackCeiling(
                    videoStream = videoStream,
                    deviceCapabilities = deviceCapabilities,
                    qualityRungCeiling = qualityRungCeiling,
                    userResolutionCeiling = null,
                ),
            unsupportedRangeTypesByCodec =
                deviceCapabilities?.unsupportedVideoRangeTypesByCodec.orEmpty(),
        )
    return withoutUserBound.allowsSourceCopy
}

private fun forcedTranscodeMaxFramerate(effectiveBound: VideoCodecResolution?): Int {
    val throughput = effectiveBound?.maxFrameAreaPerSecond ?: return DEFAULT_FORCED_TRANSCODE_MAX_FRAMERATE
    val frameArea =
        effectiveBound.maxFrameArea
            ?: effectiveBound.maxWidth
                ?.let { width ->
                    effectiveBound.maxHeight?.let { height -> blockPaddedArea(width, height) }
                }
            ?: return DEFAULT_FORCED_TRANSCODE_MAX_FRAMERATE
    return (throughput / frameArea).coerceIn(1L, MAX_FORCED_TRANSCODE_MAX_FRAMERATE.toLong()).toInt()
}

private fun PlaybackMediaStream.withMetadataBorrowedFrom(detailStream: PlaybackMediaStream?): PlaybackMediaStream =
    if (detailStream == null) {
        this
    } else {
        copy(
            codec = codec?.takeIf(String::isNotBlank) ?: detailStream.codec,
            width = width ?: detailStream.width,
            height = height ?: detailStream.height,
            realFrameRate = realFrameRate ?: detailStream.realFrameRate,
            videoRangeType = videoRangeType?.takeIf(String::isNotBlank) ?: detailStream.videoRangeType,
        )
    }

private fun List<PlaybackMediaStream>.firstVideoStreamOrNull(): PlaybackMediaStream? =
    firstOrNull { stream -> stream.type.equals("Video", ignoreCase = true) }

private fun PlaybackQualityCapOrigin.isUserSelectedRung(): Boolean =
    this == PlaybackQualityCapOrigin.ExplicitSessionChoice ||
        this == PlaybackQualityCapOrigin.SettingsDefault ||
        this == PlaybackQualityCapOrigin.AutoSessionRecovery

private const val DEFAULT_FORCED_TRANSCODE_MAX_FRAMERATE = 30
private const val MAX_FORCED_TRANSCODE_MAX_FRAMERATE = 120

private val playbackInfoPlannerLogger = diagnosticLogger(DiagnosticTag.PlaybackInfoPlanner)
