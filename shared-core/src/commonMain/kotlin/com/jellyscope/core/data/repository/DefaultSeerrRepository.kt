// SPDX-License-Identifier: MPL-2.0

@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.jellyscope.core.data.repository

import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.data.local.SeerrSessionStore
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.remote.SeerrApi
import com.jellyscope.core.domain.model.SessionState
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.native.HiddenFromObjC

/** Authenticated JellyScope entry point, including validated navigation back to its Jellyfin library. */
@HiddenFromObjC
class DefaultSeerrRepository(
    api: SeerrApi,
    store: SeerrSessionStore,
    sessions: SessionRepository,
    registry: ServerScopedStoreRegistry,
    mediaRepository: MediaRepository,
    workDispatcher: CoroutineDispatcher = platformIoDispatcher(),
) : SeerrServiceRepository(
        api = api,
        registry = registry,
        currentOwner = { (sessions.sessionState.value as? SessionState.LoggedIn)?.let { SeerrRepositoryOwner.linked(it, store) } },
        lookupLibraryItem = { id -> mediaRepository.getItemDetail(id).getOrNull() },
        workDispatcher = workDispatcher,
    )
