// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.os.SystemClock
import com.jellyscope.core.data.local.AccountWorkLease
import com.jellyscope.core.data.local.BoundaryMutation
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.remote.AuthenticatedRequestContext
import com.jellyscope.core.data.remote.BaseItemDto
import com.jellyscope.core.data.remote.ItemFilter
import com.jellyscope.core.data.remote.ItemsQuery
import com.jellyscope.core.data.remote.JellyfinApi
import com.jellyscope.core.data.remote.JellyfinApiException
import com.jellyscope.core.data.remote.UserPolicyDto
import com.jellyscope.core.data.repository.ParentalRatingUpdateResult
import com.jellyscope.core.data.repository.SessionBoundaryParticipant
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.model.isUserLibrary
import com.jellyscope.core.domain.model.toDomainLibrary
import com.jellyscope.core.domain.model.toDomainMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock

internal enum class LauncherRefreshOutcome { Success, Retry, NoSession, BoundaryChanged, Invalid }

internal class LauncherMediaRepository(
    private val api: JellyfinApi,
    private val sessions: SessionRepository,
    private val registry: ServerScopedStoreRegistry,
    private val snapshots: LauncherSnapshotStore,
    private val images: LauncherImages,
    private val configurations: LauncherConfigurationRepository,
    private val downloads: SessionBoundaryParticipant,
    private val scope: CoroutineScope,
) {
    val state = snapshots.state
    private val rejected = MutableStateFlow<LauncherBoundary?>(null)
    val rejectedSession = rejected.asStateFlow()

    // Read and written only under the registry's mutation gate.
    private var cleanedRejection: LauncherBoundary? = null

    fun isRejected(owner: SessionState.LoggedIn): Boolean =
        owner.session.onlineAccessRejected || rejected.value == LauncherBoundary(owner.session.accountIdentity(), owner.boundaryEpoch)

    // Coordination stays on Main; IO returns per-run outcomes instead of mutating these fields.
    private var active: LauncherBoundary? = null
    private val ready = MutableStateFlow<Pair<LauncherBoundary, LauncherRefreshOutcome>?>(null)
    private var flight: RefreshFlight? = null
    private var lastSuccessElapsed = 0L

    init {
        scope.launch {
            sessions.sessionState.collectLatest { sessionState ->
                val loggedIn = sessionState as? SessionState.LoggedIn
                val boundary = loggedIn?.let { LauncherBoundary(it.session.accountIdentity(), it.boundaryEpoch) }
                val sameBoundary = boundary != null && active == boundary
                if (loggedIn != null && sameBoundary) {
                    if (isRejected(loggedIn)) return@collectLatest
                    if (state.value.maxParentalRating == loggedIn.session.maxParentalRating) {
                        refresh(manual = true)
                        return@collectLatest
                    }
                    // Another policy reader can change the rating without changing the account epoch.
                    launcherLogger.i { "stage=launcher-policy event=invalidated reason=session-changed" }
                }
                active = null
                ready.value = null
                val previous = flight
                previous?.followUpRequested = false
                previous?.completion?.complete(
                    when {
                        sessionState is SessionState.LoggedOut -> LauncherRefreshOutcome.NoSession
                        sameBoundary -> LauncherRefreshOutcome.Retry
                        else -> LauncherRefreshOutcome.BoundaryChanged
                    },
                )
                previous?.job?.cancelAndJoin()
                lastSuccessElapsed = 0L
                if (boundary != rejected.value) rejected.value = null
                try {
                    registry.withBoundaryMutation {
                        if (cleanedRejection != boundary) cleanedRejection = null
                        snapshots.hide()
                    }
                    if (loggedIn != null && boundary != null) {
                        val session = loggedIn.session
                        val lease = registry.acquireWorkLease(boundary.account, boundary.epoch)
                        if (lease == null) {
                            ready.value = boundary to LauncherRefreshOutcome.BoundaryChanged
                            return@collectLatest
                        }
                        if (session.onlineAccessRejected) {
                            val outcome = finishRejection(session, boundary, lease)
                            if (outcome == LauncherRefreshOutcome.Invalid || outcome == LauncherRefreshOutcome.Retry) active = boundary
                            ready.value = boundary to outcome
                            return@collectLatest
                        }
                        if (snapshots.activate(boundary, session.snapshotSource(), session.maxParentalRating, lease) == null) {
                            ready.value = boundary to LauncherRefreshOutcome.BoundaryChanged
                            return@collectLatest
                        }
                        if (state.value.rows.any { it.cards.isNotEmpty() }) {
                            prepareImages(session, boundary, lease, reset = sameBoundary)
                        } else if (sameBoundary) {
                            invalidateArtwork(boundary, lease)
                        }
                        active = boundary
                        ready.value = boundary to LauncherRefreshOutcome.Success
                        if (sameBoundary) refresh(manual = true)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    launcherFailure("media-activate", failure)
                    if (boundary != null) ready.value = boundary to LauncherRefreshOutcome.Retry
                }
            }
        }
    }

    fun refresh(
        manual: Boolean = false,
        fresh: Boolean = false,
    ) {
        scope.launch {
            val expected = currentBoundary() ?: return@launch
            requestRefresh(expected, foreground = true, fresh = manual || fresh, followUp = manual)
        }
    }

    suspend fun refreshAndAwait(expected: LauncherBoundary): LauncherRefreshOutcome =
        withContext(Dispatchers.Main.immediate) {
            requestRefresh(expected, foreground = false, fresh = false, followUp = false)
        }

    private suspend fun requestRefresh(
        expected: LauncherBoundary,
        foreground: Boolean,
        fresh: Boolean,
        followUp: Boolean,
    ): LauncherRefreshOutcome {
        val available =
            withTimeoutOrNull(10_000L) {
                combine(sessions.sessionState, ready) { sessionState, activated ->
                    when {
                        sessionState == SessionState.Restoring -> null
                        sessionState !is SessionState.LoggedIn -> LauncherRefreshOutcome.NoSession
                        LauncherBoundary(sessionState.session.accountIdentity(), sessionState.boundaryEpoch) != expected ->
                            LauncherRefreshOutcome.BoundaryChanged
                        else -> activated?.takeIf { it.first == expected }?.second
                    }
                }.filterNotNull().first()
            } ?: return LauncherRefreshOutcome.Retry
        while (true) {
            val current = sessions.sessionState.value as? SessionState.LoggedIn ?: return boundaryOutcome()
            if (LauncherBoundary(current.session.accountIdentity(), current.boundaryEpoch) != expected) {
                return boundaryOutcome()
            }
            if (isRejected(current)) {
                val lease = registry.acquireWorkLease(expected.account, expected.epoch) ?: return boundaryOutcome()
                val outcome = finishRejection(current.session, expected, lease)
                if (outcome == LauncherRefreshOutcome.Invalid && currentBoundary() == expected) ready.value = expected to outcome
                return outcome
            }
            if (available != LauncherRefreshOutcome.Success) return available
            if (active != expected) return boundaryOutcome()
            val previous = flight
            if (previous != null && !previous.job.isActive) {
                previous.job.join()
                continue
            }
            if (previous == null && !fresh && lastSuccessElapsed != 0L && SystemClock.elapsedRealtime() - lastSuccessElapsed < 30_000L) {
                return LauncherRefreshOutcome.Success
            }
            val run = previous ?: startRefresh(current.session, expected, foreground)
            run.foregroundAttached = run.foregroundAttached || foreground
            if (followUp && previous != null) run.followUpRequested = true
            if (foreground) return run.completion.await()
            run.workerWaiters += 1
            try {
                return run.completion.await()
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    run.workerWaiters -= 1
                    if (run.workerWaiters == 0 && !run.foregroundAttached && !run.completion.isCompleted && flight === run) {
                        launcherLogger.i { "stage=media-refresh event=cancelled reason=worker-detached" }
                        run.job.cancel()
                    }
                }
            }
        }
    }

    private fun startRefresh(
        session: Session,
        boundary: LauncherBoundary,
        foreground: Boolean,
    ): RefreshFlight {
        val run = RefreshFlight(foreground)
        flight = run
        run.job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val outcome = performRefresh(session, boundary)
                    currentCoroutineContext().ensureActive()
                    launcherLogger.i { "stage=media-refresh event=completed result=${outcome.name}" }
                    run.completion.complete(outcome)
                } catch (cancelled: CancellationException) {
                    run.completion.cancel(cancelled)
                    throw cancelled
                } catch (failure: Exception) {
                    launcherFailure("media-refresh", failure)
                    run.completion.complete(if (currentBoundary() == boundary) LauncherRefreshOutcome.Retry else boundaryOutcome())
                } finally {
                    if (flight === run) flight = null
                    if (run.followUpRequested && currentBoundary() == boundary && currentCoroutineContext().isActive) {
                        refresh(manual = true)
                    }
                }
            }
        run.job.start()
        return run
    }

    private suspend fun performRefresh(
        session: Session,
        boundary: LauncherBoundary,
    ): LauncherRefreshOutcome {
        val lease = registry.acquireWorkLease(boundary.account, boundary.epoch) ?: return boundaryOutcome()
        // Once a pending marker is established, retain its generation even if the Worker stops.
        val request = withContext(NonCancellable) { snapshots.beginRefresh(boundary, lease) }
        var outcome = LauncherRefreshOutcome.Retry
        var durable = false
        if (request != null) {
            try {
                outcome = withContext(Dispatchers.IO) { refreshRows(session, boundary, lease, request) }
            } catch (cancelled: CancellationException) {
                launcherLogger.i { "stage=media-refresh event=cancelled generation=$request" }
                throw cancelled
            } catch (failure: Exception) {
                launcherFailure("media-refresh", failure)
            } finally {
                withContext(NonCancellable) {
                    try {
                        durable = snapshots.finish(boundary, lease, request, outcome == LauncherRefreshOutcome.Success)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        launcherFailure("media-finish", failure)
                    }
                }
            }
        }
        val current = sessions.sessionState.value as? SessionState.LoggedIn ?: return boundaryOutcome()
        if (current.boundaryEpoch != boundary.epoch || current.session.accountIdentity() != boundary.account) return boundaryOutcome()
        if (isRejected(current)) {
            return if (outcome == LauncherRefreshOutcome.Invalid) outcome else LauncherRefreshOutcome.Retry
        }
        if (active != boundary || registry.withGuardedLease(lease) { true } != true) {
            return boundaryOutcome()
        }
        if (outcome == LauncherRefreshOutcome.Success) {
            if (!durable) return LauncherRefreshOutcome.Retry
            lastSuccessElapsed = SystemClock.elapsedRealtime()
        }
        return outcome
    }

    private fun currentBoundary(): LauncherBoundary? =
        (sessions.sessionState.value as? SessionState.LoggedIn)?.let { LauncherBoundary(it.session.accountIdentity(), it.boundaryEpoch) }

    private fun boundaryOutcome(): LauncherRefreshOutcome =
        if (
            sessions.sessionState.value is SessionState.LoggedOut
        ) {
            LauncherRefreshOutcome.NoSession
        } else {
            LauncherRefreshOutcome.BoundaryChanged
        }

    private suspend fun refreshRows(
        session: Session,
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
        request: Long,
    ): LauncherRefreshOutcome {
        val context = session.requestContext()
        val releasedCutoff = Clock.System.now()
        val configuration = configurations.fetch(session)
        val user =
            try {
                api.getCurrentUser(context).also { if (it.id != session.userId) throw JellyfinApiException.Unauthorized }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure.isDenied()) {
                    val rejection = confirmRejection(session, boundary, lease, request)
                    if (rejection != null) return rejection
                }
                snapshots.failRefresh(boundary, lease, request, configuration)
                launcherFailure("policy-refresh", failure)
                return LauncherRefreshOutcome.Retry
            }
        val effectiveSession = applyUserPolicy(session, user.policy, boundary, lease, request) ?: return LauncherRefreshOutcome.Retry
        val views =
            try {
                api.getUserViews(context).items
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!failure.isDenied()) {
                    snapshots.failRefresh(boundary, lease, request, configuration)
                    launcherFailure("library-refresh", failure)
                    return LauncherRefreshOutcome.Retry
                }
                val rejection = confirmRejection(effectiveSession, boundary, lease, request)
                if (rejection != null) return rejection
                emptyList()
            }
        val navigationLibraries = views.mapNotNull { it.toDomainLibrary() }.filter { it.collectionType.isUserLibrary }
        val libraryIds = views.mapNotNull { it.id?.let(::canonicalLauncherLibraryId) }.distinct().sorted()
        val policy = launcherHash("${effectiveSession.maxParentalRating}:${libraryIds.joinToString { "${it.length}:$it" }}")
        val layout =
            try {
                snapshots.adoptLayout(boundary, lease, request, policy, libraryIds.toSet(), configuration, navigationLibraries)
                    ?: return LauncherRefreshOutcome.BoundaryChanged
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                invalidateArtwork(boundary, lease)
                throw failure
            }
        prepareImages(effectiveSession, boundary, lease, reset = layout.invalidateArtwork)
        val permits = Semaphore(2)
        return supervisorScope {
            layout.work
                .map { row ->
                    async {
                        permits.withPermit {
                            // Policy revocation also stops queued rows. performRefresh checks the account boundary separately.
                            if (!snapshots.isCurrent(boundary, lease, row)) return@withPermit LauncherRefreshOutcome.Retry
                            try {
                                val released = row.layout.query.isReleased
                                val items =
                                    when (row.layout.query) {
                                        LauncherQuery.Resume ->
                                            api.getResumeItems(context, limit = row.layout.limit, parentId = row.layout.libraryId).items
                                        LauncherQuery.NextUp ->
                                            api
                                                .getNextUp(
                                                    context,
                                                    limit = row.layout.limit,
                                                    parentId = row.layout.libraryId,
                                                    includeResumable = false,
                                                ).items
                                        LauncherQuery.Latest ->
                                            api.getLatestItems(context, limit = row.layout.limit, parentId = row.layout.libraryId)
                                        LauncherQuery.Favorites,
                                        LauncherQuery.Library,
                                        LauncherQuery.LatestMovies,
                                        LauncherQuery.LatestEpisodes,
                                        LauncherQuery.LatestSeries,
                                        LauncherQuery.ReleasedMovies,
                                        LauncherQuery.ReleasedEpisodes,
                                        LauncherQuery.ReleasedSeries,
                                        ->
                                            api
                                                .getItems(
                                                    context,
                                                    ItemsQuery(
                                                        recursive = true,
                                                        includeItemTypes =
                                                            when (row.layout.query) {
                                                                LauncherQuery.LatestMovies,
                                                                LauncherQuery.ReleasedMovies,
                                                                -> listOf("Movie")
                                                                LauncherQuery.LatestEpisodes,
                                                                LauncherQuery.ReleasedEpisodes,
                                                                -> listOf("Episode")
                                                                LauncherQuery.LatestSeries,
                                                                LauncherQuery.ReleasedSeries,
                                                                -> listOf("Series")
                                                                else -> listOf("Movie", "Episode")
                                                            },
                                                        limit = row.layout.limit,
                                                        parentId = row.layout.libraryId,
                                                        sortBy = if (released) "PremiereDate" else "DateCreated",
                                                        sortOrder = "Descending",
                                                        enableTotalRecordCount = false,
                                                        filters =
                                                            if (row.layout.query == LauncherQuery.Favorites) {
                                                                listOf(ItemFilter.IsFavorite)
                                                            } else {
                                                                emptyList()
                                                            },
                                                        maxPremiereDate = releasedCutoff.takeIf { released },
                                                    ),
                                                ).items
                                    }
                                val cards =
                                    items
                                        .asSequence()
                                        .mapNotNull { dto ->
                                            val item = dto.toDomainMediaItem() ?: return@mapNotNull null
                                            val premiereDate = item.premiereDate
                                            if (released && (premiereDate == null || premiereDate > releasedCutoff)) {
                                                null
                                            } else {
                                                card(dto, item)
                                            }
                                        }.distinctBy { it.id }
                                        .take(row.layout.limit)
                                        .toList()
                                snapshots.commit(boundary, lease, row, cards, LauncherRowStatus.Fresh)
                                LauncherRefreshOutcome.Success
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                if (failure.isDenied()) {
                                    try {
                                        snapshots.commit(boundary, lease, row, emptyList(), LauncherRowStatus.Denied)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (cleanupFailure: Exception) {
                                        launcherFailure("denied-row-cleanup", cleanupFailure)
                                    }
                                    val rejection = confirmRejection(effectiveSession, boundary, lease, request)
                                    if (rejection != null) return@withPermit rejection
                                } else {
                                    snapshots.commit(boundary, lease, row, null, LauncherRowStatus.Failed)
                                }
                                launcherFailure("row-refresh", failure)
                                LauncherRefreshOutcome.Retry
                            }
                        }
                    }
                }.map { result ->
                    try {
                        result.await()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        launcherFailure("row-refresh", failure)
                        LauncherRefreshOutcome.Retry
                    }
                }.let { outcomes ->
                    when {
                        LauncherRefreshOutcome.Invalid in outcomes -> LauncherRefreshOutcome.Invalid
                        LauncherRefreshOutcome.BoundaryChanged in outcomes -> LauncherRefreshOutcome.BoundaryChanged
                        outcomes.all { it == LauncherRefreshOutcome.Success } -> LauncherRefreshOutcome.Success
                        else -> LauncherRefreshOutcome.Retry
                    }
                }
        }
    }

    private suspend fun applyUserPolicy(
        session: Session,
        policy: UserPolicyDto?,
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
        request: Long,
    ): Session? {
        val updated =
            if (policy == null) {
                session
            } else {
                session.copy(maxParentalRating = policy.maxParentalRating, enableContentDownloading = policy.enableContentDownloading)
            }
        val rating = updated.maxParentalRating
        if (rating != session.maxParentalRating || rating != state.value.maxParentalRating) {
            // The pending marker already protects disk. Retire both live caches before the next cancellable operation.
            val invalidated =
                withContext(NonCancellable) {
                    if (!snapshots.invalidateForRatingChange(boundary, lease, request, updated.snapshotSource(), rating)) {
                        return@withContext false
                    }
                    invalidateArtwork(boundary, lease)
                    true
                }
            if (!invalidated) {
                launcherLogger.i { "stage=launcher-policy event=discarded reason=stale-refresh generation=$request" }
                return null
            }
            launcherLogger.i { "stage=launcher-policy event=invalidated reason=rating-changed generation=$request" }
        }
        if (updated == session) return session
        val result =
            try {
                sessions.updateUserPolicy(session, boundary.epoch, rating, updated.enableContentDownloading)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                launcherFailure("launcher-policy-save", failure)
                return null
            }
        if (result == ParentalRatingUpdateResult.Rejected) {
            launcherLogger.i { "stage=launcher-policy event=rejected reason=stale-session generation=$request" }
            return null
        }
        return updated
    }

    private suspend fun confirmRejection(
        session: Session,
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
        request: Long,
    ): LauncherRefreshOutcome? {
        val current = sessions.sessionState.value as? SessionState.LoggedIn ?: return boundaryOutcome()
        if (LauncherBoundary(current.session.accountIdentity(), current.boundaryEpoch) != boundary) return boundaryOutcome()
        if (!isRejected(current)) {
            val user =
                try {
                    api.getCurrentUser(session.requestContext())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (!failure.isDenied()) return null
                    null
                }
            if (user != null && user.id == session.userId) {
                val policy = user.policy ?: return null
                if (policy.maxParentalRating == session.maxParentalRating) return null
                applyUserPolicy(session, policy, boundary, lease, request)
                return LauncherRefreshOutcome.Retry
            }
        }
        return finishRejection(session, boundary, lease)
    }

    private suspend fun finishRejection(
        session: Session,
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
    ): LauncherRefreshOutcome =
        withContext(NonCancellable) {
            registry.withBoundaryMutation {
                val current = sessions.sessionState.value as? SessionState.LoggedIn ?: return@withBoundaryMutation boundaryOutcome()
                if (LauncherBoundary(current.session.accountIdentity(), current.boundaryEpoch) != boundary ||
                    current.session.serverUrl != session.serverUrl ||
                    current.session.accessToken != session.accessToken
                ) {
                    return@withBoundaryMutation boundaryOutcome()
                }
                if (current.session.onlineAccessRejected && cleanedRejection == boundary) {
                    return@withBoundaryMutation LauncherRefreshOutcome.Invalid
                }
                if (!isCurrentLease(lease)) {
                    return@withBoundaryMutation if (isRejected(current)) LauncherRefreshOutcome.Retry else boundaryOutcome()
                }
                rejected.value = boundary
                val persisted =
                    current.session.onlineAccessRejected ||
                        try {
                            sessions.rejectActiveSession(session, lease, this).also {
                                if (it) launcherLogger.i { "stage=media-refresh event=rejected reason=invalid-session" }
                            }
                        } catch (failure: Exception) {
                            launcherFailure("denied-session-persist", failure)
                            false
                        }
                if (cleanedRejection != boundary && clearRejectedRuntime(boundary)) cleanedRejection = boundary
                if (persisted && cleanedRejection == boundary) LauncherRefreshOutcome.Invalid else LauncherRefreshOutcome.Retry
            }
        }

    private suspend fun BoundaryMutation.clearRejectedRuntime(boundary: LauncherBoundary): Boolean {
        var cleared = true
        try {
            downloads.beforeAccountSwitch(boundary.account, this).getOrThrow()
        } catch (failure: Exception) {
            launcherFailure("denied-transfer-checkpoint", failure)
            cleared = false
        }
        try {
            clearAccount(boundary.account)
        } catch (failure: Exception) {
            launcherFailure("denied-cache-cleanup", failure)
            cleared = false
        } finally {
            installRestoredAccount(boundary.account, boundary.epoch)
        }
        return cleared
    }

    private suspend fun invalidateArtwork(
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
    ) {
        try {
            images.invalidate(boundary, lease)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            launcherFailure("artwork-clear", failure)
        }
    }

    private suspend fun prepareImages(
        session: Session,
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
        reset: Boolean,
    ) {
        try {
            if (reset) images.reset(session, boundary, lease) else images.activate(session, boundary, lease)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            launcherFailure("artwork-prepare", failure)
        }
    }

    private fun Exception.isDenied(): Boolean =
        this is JellyfinApiException.Unauthorized || this is JellyfinApiException.ServerError && statusCode == 403

    private fun card(
        dto: BaseItemDto,
        item: MediaItem,
    ): LauncherCard? {
        if (item.id.length > 256) return null
        val backdrop = item.imageRefs.backdropTag?.takeIf { it.isNotBlank() && it.length <= 256 }
        val primary = item.imageRefs.primaryTag?.takeIf { it.isNotBlank() && it.length <= 256 }
        val progress =
            dto.runTimeTicks?.takeIf { it > 0L }?.let { duration ->
                dto.userData?.playbackPositionTicks?.let {
                    (it.toDouble() / duration)
                        .takeIf(
                            Double::isFinite,
                        )?.coerceIn(0.0, 1.0)
                        ?.toFloat()
                }
            }
        return LauncherCard(
            id = item.id,
            title = item.name.take(300),
            mediaKind = item.kind.name,
            progress = progress,
            primaryTag = primary,
            backdropTag = backdrop,
            overview = item.overview?.take(MAX_HERO_OVERVIEW),
            seriesName = item.seriesName?.take(300),
            year = item.productionYear?.takeIf { it in 1..9999 },
            runtimeMinutes =
                item.runtime
                    ?.takeIf { it.isFinite() && !it.isNegative() }
                    ?.inWholeMinutes
                    ?.takeIf { it <= MAX_HERO_RUNTIME_MINUTES }
                    ?.toInt(),
            officialRating = item.officialRating?.take(64),
            season = item.parentIndexNumber?.takeIf { it >= 0 },
            episode = item.indexNumber?.takeIf { it >= 0 },
        )
    }

    private fun Session.requestContext() = AuthenticatedRequestContext(serverUrl, userId, accessToken)

    private fun Session.snapshotSource(): String = launcherHash("${launcherMediaKey(accountIdentity(), maxParentalRating)}:$serverUrl")

    private class RefreshFlight(
        var foregroundAttached: Boolean,
    ) {
        val completion = CompletableDeferred<LauncherRefreshOutcome>()
        lateinit var job: Job
        var workerWaiters = 0
        var followUpRequested = false
    }
}
