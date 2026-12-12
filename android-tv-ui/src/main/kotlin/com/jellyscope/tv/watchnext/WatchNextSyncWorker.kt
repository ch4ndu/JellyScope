// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.ObserveSessionStateUseCase
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.core.util.runCatchingCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext

class WatchNextSyncWorker(
    appContext: Context,
    workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result {
        if (!WatchNextSupport.isSupported(applicationContext)) {
            return Result.failure()
        }

        val koin =
            runCatching { GlobalContext.get() }
                .getOrElse { return Result.retry() }
        val observeSession = koin.get<ObserveSessionStateUseCase>()
        val loggedIn =
            when (val state = awaitSessionState(observeSession)) {
                is SessionState.LoggedIn -> state
                is SessionState.LoggedOut -> return Result.success()
                SessionState.Restoring -> return Result.retry()
            }
        val scheduler = koin.get<WatchNextScheduler>()
        val account = loggedIn.session.accountIdentity()

        fun isEligible(): Boolean {
            val current = observeSession().value as? SessionState.LoggedIn ?: return false
            return current.boundaryEpoch == loggedIn.boundaryEpoch &&
                current.session.accountIdentity() == account &&
                scheduler.isEligible(current)
        }
        if (!isEligible()) return Result.success()
        val registry = koin.get<ServerScopedStoreRegistry>()
        val lease = registry.acquireWorkLease(account, loggedIn.boundaryEpoch) ?: return Result.retry()

        return runCatchingCancellable {
            WatchNextProviderSync(
                context = applicationContext,
                receiver = scheduler.receiver,
                getContinueWatchingUseCase = koin.get(),
                getNextUpUseCase = koin.get(),
                syncStore = koin.get(),
                imageUrlBuilder = koin.get(),
                httpClient = koin.get(),
                authHeaderProvider = koin.get(),
                serverScopedStoreRegistry = registry,
            ).sync(loggedIn.session, lease, ::isEligible)
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { throwable ->
                logWatchNextSyncFailure(throwable)
                Result.retry()
            },
        )
    }

    private suspend fun awaitSessionState(observeSessionStateUseCase: ObserveSessionStateUseCase): SessionState {
        val stateFlow = observeSessionStateUseCase()
        return withTimeoutOrNull(SESSION_RESTORE_TIMEOUT) {
            stateFlow.first { state -> state !is SessionState.Restoring }
        } ?: stateFlow.value
    }
}

internal fun logWatchNextSyncFailure(throwable: Throwable) {
    watchNextLogger.w {
        formatSafeFailureDiagnostic(
            stage = "sync",
            event = "failed",
            operation = DiagnosticOperation.WatchNextSync,
            throwable = throwable,
        )
    }
}
