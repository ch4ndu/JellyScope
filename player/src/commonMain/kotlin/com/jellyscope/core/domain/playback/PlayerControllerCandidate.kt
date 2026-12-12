// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC

/**
 * Allocate empty before dispatching construction. Call [acquire] inside the factory's work block
 * so cancellation on return to Main cannot lose the controller. Always call [releaseUntransferred]
 * in the enclosing finally. Construction, installation and cleanup must run in order, never concurrently.
 */
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
class PlayerControllerCandidate {
    private var controller: PlayerController? = null

    /** A failed factory leaves the slot empty for the host's fallback attempt. */
    fun acquire(candidate: PlayerController): PlayerController {
        check(controller == null) { "Controller candidate is already owned." }
        controller = candidate
        return candidate
    }

    /** The host owns the controller only after [block] returns successfully on Main. */
    fun transferTo(block: (PlayerController) -> Unit) {
        val candidate = checkNotNull(controller) { "Controller candidate is not owned." }
        block(candidate)
        controller = null
    }

    /** Clear first so repeated cleanup stays safe even if native release throws. */
    fun releaseUntransferred() {
        val candidate = controller ?: return
        controller = null
        candidate.release()
    }
}
