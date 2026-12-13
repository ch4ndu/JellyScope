// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

data class PlayerStillWatchingState(
    val consecutiveAutoplayCount: Int = 0,
    val isPromptVisible: Boolean = false,
    val pendingQueueIndex: Int? = null,
) {
    /** Disabling the prompt resets the count without dismissing an existing prompt. */
    @OptIn(ExperimentalObjCRefinement::class)
    @HiddenFromObjC
    fun automaticAdvance(
        nextQueueIndex: Int,
        promptEnabled: Boolean,
    ): PlayerStillWatchingAutomaticAdvance =
        if (promptEnabled) {
            automaticAdvance(nextQueueIndex)
        } else {
            PlayerStillWatchingAutomaticAdvance.Allowed(resetForDisabledPreference())
        }

    fun automaticAdvance(nextQueueIndex: Int): PlayerStillWatchingAutomaticAdvance {
        if (isPromptVisible) {
            return PlayerStillWatchingAutomaticAdvance.PromptBlocked(
                copy(pendingQueueIndex = nextQueueIndex),
            )
        }

        val advanced = copy(consecutiveAutoplayCount = consecutiveAutoplayCount + 1)
        return if (advanced.consecutiveAutoplayCount >= PLAYER_STILL_WATCHING_AUTOPLAY_THRESHOLD) {
            PlayerStillWatchingAutomaticAdvance.PromptBlocked(
                advanced.copy(
                    isPromptVisible = true,
                    pendingQueueIndex = nextQueueIndex,
                ),
            )
        } else {
            PlayerStillWatchingAutomaticAdvance.Allowed(advanced)
        }
    }

    fun resetForManualNavigation(): PlayerStillWatchingState = PlayerStillWatchingState()

    fun confirm(): PlayerStillWatchingState = PlayerStillWatchingState()

    fun resetForDisabledPreference(): PlayerStillWatchingState = copy(consecutiveAutoplayCount = 0)
}

sealed interface PlayerStillWatchingAutomaticAdvance {
    val state: PlayerStillWatchingState

    data class Allowed(
        override val state: PlayerStillWatchingState,
    ) : PlayerStillWatchingAutomaticAdvance

    data class PromptBlocked(
        override val state: PlayerStillWatchingState,
    ) : PlayerStillWatchingAutomaticAdvance
}

private const val PLAYER_STILL_WATCHING_AUTOPLAY_THRESHOLD = 3
