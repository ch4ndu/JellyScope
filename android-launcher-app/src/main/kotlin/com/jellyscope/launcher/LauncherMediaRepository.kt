// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.os.SystemClock
import com.jellyscope.core.data.local.AccountWorkLease
import com.jellyscope.core.data.local.BoundaryMutation
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.remote.AuthenticatedRequestContext
import com.jellyscope.core.data.remote.JellyfinApi
import com.jellyscope.core.data.remote.JellyfinApiException
import com.jellyscope.core.data.remote.UserPolicyDto
import com.jellyscope.core.data.repository.ParentalRatingUpdateResult
import com.jellyscope.core.data.repository.SessionBoundaryParticipant
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class LauncherRefreshOutcome { Success, Retry, NoSession, BoundaryChanged, Invalid }

internal class LauncherMediaRepository(
    private val api: JellyfinApi,
    private val sessions: SessionRepository,
    private val registry: ServerScopedStoreRegistry,
    private val downloads: SessionBoundaryParticipant,
    private val scope: CoroutineScope,
) {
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
                // Saving a refreshed policy can emit a new session for the same account.
                if (boundary != null && active == boundary) return@collectLatest
                active = null
                ready.value = null
                val previous = flight
                previous?.followUpRequested = false
                previous?.completion?.complete(
                    when {
                        sessionState is SessionState.LoggedOut -> LauncherRefreshOutcome.NoSession
                        else -> LauncherRefreshOutcome.BoundaryChanged
                    },
                )
                previous?.job?.cancelAndJoin()
                lastSuccessElapsed = 0L
                if (boundary != rejected.value) rejected.value = null
                try {
                    registry.withBoundaryMutation {
                        if (cleanedRejection != boundary) cleanedRejection = null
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
                        active = boundary
                        ready.value = boundary to LauncherRefreshOutcome.Success
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    launcherFailure("account-activate", failure)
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
                        launcherLogger.i { "stage=account-refresh event=cancelled reason=worker-detached" }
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
                    launcherLogger.i { "stage=account-refresh event=completed result=${outcome.name}" }
                    run.completion.complete(outcome)
                } catch (cancelled: CancellationException) {
                    run.completion.cancel(cancelled)
                    throw cancelled
                } catch (failure: Exception) {
                    launcherFailure("account-refresh", failure)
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
        val outcome = withContext(Dispatchers.IO) { refreshPolicy(session, boundary, lease) }
        val current = sessions.sessionState.value as? SessionState.LoggedIn ?: return boundaryOutcome()
        if (current.boundaryEpoch != boundary.epoch || current.session.accountIdentity() != boundary.account) return boundaryOutcome()
        if (isRejected(current)) {
            return if (outcome == LauncherRefreshOutcome.Invalid) outcome else LauncherRefreshOutcome.Retry
        }
        if (active != boundary || registry.withGuardedLease(lease) { true } != true) {
            return boundaryOutcome()
        }
        if (outcome == LauncherRefreshOutcome.Success) {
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

    private suspend fun refreshPolicy(
        session: Session,
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
    ): LauncherRefreshOutcome {
        val context = session.requestContext()
        val user =
            try {
                api.getCurrentUser(context).also { if (it.id != session.userId) throw JellyfinApiException.Unauthorized }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure.isDenied()) {
                    val rejection = confirmRejection(session, boundary, lease)
                    if (rejection != null) return rejection
                }
                launcherFailure("policy-refresh", failure)
                return LauncherRefreshOutcome.Retry
            }
        return applyUserPolicy(session, user.policy, boundary)
    }

    private suspend fun applyUserPolicy(
        session: Session,
        policy: UserPolicyDto?,
        boundary: LauncherBoundary,
    ): LauncherRefreshOutcome {
        if (policy == null ||
            (policy.maxParentalRating == session.maxParentalRating && policy.enableContentDownloading == session.enableContentDownloading)
        ) {
            return LauncherRefreshOutcome.Success
        }
        val result = sessions.updateUserPolicy(session, boundary.epoch, policy.maxParentalRating, policy.enableContentDownloading)
        return if (result == ParentalRatingUpdateResult.Rejected) LauncherRefreshOutcome.Retry else LauncherRefreshOutcome.Success
    }

    private suspend fun confirmRejection(
        session: Session,
        boundary: LauncherBoundary,
        lease: AccountWorkLease,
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
                applyUserPolicy(session, user.policy, boundary)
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
                                if (it) launcherLogger.i { "stage=account-refresh event=rejected reason=invalid-session" }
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

    private fun Exception.isDenied(): Boolean =
        this is JellyfinApiException.Unauthorized || this is JellyfinApiException.ServerError && statusCode == 403

    private fun Session.requestContext() = AuthenticatedRequestContext(serverUrl, userId, accessToken)

    private class RefreshFlight(
        var foregroundAttached: Boolean,
    ) {
        val completion = CompletableDeferred<LauncherRefreshOutcome>()
        lateinit var job: Job
        var workerWaiters = 0
        var followUpRequested = false
    }
}
