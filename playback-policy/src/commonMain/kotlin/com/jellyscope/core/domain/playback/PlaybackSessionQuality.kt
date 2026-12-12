// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/**
 * Installed or proposed quality for one playback. A backend switch can clear [maximumBitrateBps]
 * while retaining [capOrigin]. The host owns the recovery budget and its runtime cap.
 */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
data class PlaybackSessionQuality(
    val policy: PlaybackQualityPolicy = PlaybackQualityPolicy.Auto,
    val maximumBitrateBps: Long? = policy.maxBitrateBps,
    val capOrigin: PlaybackQualityCapOrigin? = null,
    val isExplicitSessionChoice: Boolean = false,
) {
    val recoveryAuthorization: AutoPlaybackQualityRecoveryAuthorization
        get() =
            if (isExplicitSessionChoice && policy.mode == PlaybackQualityMode.Auto) {
                AutoPlaybackQualityRecoveryAuthorization.ExplicitSessionAuto
            } else {
                AutoPlaybackQualityRecoveryAuthorization.NotAuthorized
            }

    fun recoverWithAutoCap(maximumBitrateBps: Long): PlaybackSessionQuality =
        copy(
            policy = PlaybackQualityPolicy.Auto,
            maximumBitrateBps = maximumBitrateBps,
            capOrigin = PlaybackQualityCapOrigin.AutoSessionRecovery,
        )

    /** The host passes the runtime cap only when the replan retains it. */
    fun activeBitrateConstraint(runtimeQualityCapBps: Long?): PlaybackBitrateConstraint =
        if (policy.mode == PlaybackQualityMode.Auto) {
            runtimeQualityCapBps?.let(PlaybackBitrateConstraint.AutoSessionLimit::of)
                ?: PlaybackBitrateConstraint.NoClientLimit
        } else {
            policy.toBitrateConstraint()
        }

    companion object {
        fun inherited(policy: PlaybackQualityPolicy): PlaybackSessionQuality {
            val normalized = policy.normalized()
            return PlaybackSessionQuality(
                policy = normalized,
                capOrigin = PlaybackQualityCapOrigin.SettingsDefault.takeIf { normalized.maxBitrateBps != null },
            )
        }

        fun explicit(policy: PlaybackQualityPolicy): PlaybackSessionQuality {
            val normalized = policy.normalized()
            return PlaybackSessionQuality(
                policy = normalized,
                capOrigin = PlaybackQualityCapOrigin.ExplicitSessionChoice.takeIf { normalized.maxBitrateBps != null },
                isExplicitSessionChoice = true,
            )
        }

        /** Legacy bitrate commands record an explicit origin even if the supplied limit normalizes to Auto. */
        fun explicitFixed(maximumBitrateBps: Long): PlaybackSessionQuality =
            PlaybackSessionQuality(
                policy = PlaybackQualityPolicy.fixed(maximumBitrateBps),
                capOrigin = PlaybackQualityCapOrigin.ExplicitSessionChoice,
                isExplicitSessionChoice = true,
            )
    }
}

/**
 * Starts and ordinary switches leave the constraint to the planner. A finite caller limit takes
 * precedence over [defaultBitrateConstraint], including software recovery under Fixed quality.
 */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
fun playbackInfoRequestPolicy(
    backend: PlayerBackend,
    diagnosticSessionSequence: Long,
    overrides: PlaybackInfoRequestPolicy = PlaybackInfoRequestPolicy(),
    defaultBitrateConstraint: PlaybackBitrateConstraint = PlaybackBitrateConstraint.NoClientLimit,
): PlaybackInfoRequestPolicy =
    overrides.copy(
        backend = backend,
        diagnosticSessionSequence = diagnosticSessionSequence,
        bitrateConstraint =
            overrides.bitrateConstraint.takeUnless { it == PlaybackBitrateConstraint.NoClientLimit }
                ?: defaultBitrateConstraint,
    )
