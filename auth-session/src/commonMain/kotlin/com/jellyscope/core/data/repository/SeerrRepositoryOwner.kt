// SPDX-License-Identifier: MPL-2.0

@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.jellyscope.core.data.repository

import com.jellyscope.core.data.local.SeerrSessionStore
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import kotlin.native.HiddenFromObjC

/** The credential store and identity policy selected together under the session boundary gate. */
@HiddenFromObjC
class SeerrRepositoryOwner private constructor(
    val owner: SeerrOwner,
    internal val store: SeerrSessionStore,
    internal val expectedJellyfinUserId: String?,
    internal val restricted: Boolean,
) {
    companion object {
        fun linked(
            state: SessionState.LoggedIn,
            store: SeerrSessionStore,
        ): SeerrRepositoryOwner =
            SeerrRepositoryOwner(
                SeerrOwner(state.session.accountIdentity(), state.boundaryEpoch),
                store,
                state.session.userId,
                state.session.maxParentalRating != null,
            )

        fun standalone(
            owner: SeerrOwner,
            store: SeerrSessionStore,
        ): SeerrRepositoryOwner = SeerrRepositoryOwner(owner, store, expectedJellyfinUserId = null, restricted = false)
    }
}
