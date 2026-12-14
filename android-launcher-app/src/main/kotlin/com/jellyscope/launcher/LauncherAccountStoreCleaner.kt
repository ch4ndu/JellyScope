// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.content.Context
import com.jellyscope.core.data.local.AccountScopedClearableStore
import com.jellyscope.core.data.local.AccountStoreCleaner
import com.jellyscope.core.data.local.DownloadRemovalStore
import com.jellyscope.core.data.local.PersistentAccountStoreCleaner
import com.jellyscope.core.data.local.RefetchableServerCache
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.local.SessionStore
import com.jellyscope.core.data.local.appendCleanupFailures
import com.jellyscope.core.data.local.throwIfCleanupFailed
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

// Older launcher versions wrote account-scoped metadata and artwork here.
// Retain logout cleanup without loading, refreshing or displaying these files.
private class LegacyLauncherCache(
    private val directory: File,
) : AccountScopedClearableStore {
    override suspend fun clearServerScoped() = clearMatching { true }

    override suspend fun clearServerScoped(serverId: String) = clearMatching { it.startsWith(launcherHash(serverId) + "-") }

    override suspend fun clearAccount(accountIdentity: AccountIdentity) {
        val stem = launcherHash(accountIdentity.serverId) + "-" + launcherAccountKey(accountIdentity)
        clearMatching { it.startsWith(stem) }
    }

    private suspend fun clearMatching(matches: (String) -> Boolean) =
        withContext(Dispatchers.IO) {
            val files = directory.listFiles()
            check(files != null || !directory.exists())
            val failures = mutableListOf<Throwable>()
            files.orEmpty().filter { matches(it.name) }.forEach { file ->
                try {
                    check(file.deleteRecursively() || !file.exists())
                } catch (failure: Exception) {
                    appendCleanupFailures(failures, failure)
                }
            }
            throwIfCleanupFailed(failures)
        }
}

internal class LauncherAccountStoreCleaner(
    private val sessionStore: SessionStore,
    private val registry: ServerScopedStoreRegistry,
    private val removals: DownloadRemovalStore,
    private val persistent: PersistentAccountStoreCleaner,
    context: Context,
    private val signedOut: () -> Boolean,
) : AccountStoreCleaner {
    private val snapshots = LegacyLauncherCache(File(context.noBackupFilesDir, "launcher-rows"))
    private val images = LegacyLauncherCache(File(context.noBackupFilesDir, "launcher-artwork"))
    private val _cleanupPending = MutableStateFlow(false)
    val isCleanupPending: Boolean get() = _cleanupPending.value
    val cleanupPending = _cleanupPending.asStateFlow()

    fun markCleanupPending() {
        _cleanupPending.value = true
    }

    suspend fun checkSignedOutCleanup(sessions: SessionRepository): Unit =
        withContext(Dispatchers.IO) {
            registry.withBoundaryMutation {
                if (sessions.sessionState.value !is SessionState.LoggedOut) return@withBoundaryMutation
                try {
                    if (sessionStore.isLogoutPending() || sessionStore.readSession() != null || removals.pending().isNotEmpty()) {
                        markCleanupPending()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    launcherFailure("account-restore", failure)
                    markCleanupPending()
                }
            }
        }

    suspend fun retrySignedOutCleanup(sessions: SessionRepository) {
        sessions.retryPendingRemoval().getOrThrow()
        if (!isCleanupPending) return
        withContext(Dispatchers.IO) {
            registry.withBoundaryMutation {
                check(!sessionStore.isLogoutPending() && removals.pending().isEmpty())
                when (sessions.sessionState.value) {
                    is SessionState.LoggedIn -> _cleanupPending.value = false
                    is SessionState.LoggedOut -> runtimeCaches.clearServerScoped()
                    SessionState.Restoring -> Unit
                }
            }
        }
    }

    // Registry cleanup also runs after the durable logout phase and can independently fail.
    val runtimeCaches: RefetchableServerCache =
        object : RefetchableServerCache, AccountScopedClearableStore {
            override suspend fun clearServerScoped() {
                clearCaches { it.clearServerScoped() }
                if (_cleanupPending.value && !sessionStore.isLogoutPending()) _cleanupPending.value = false
            }

            override suspend fun clearServerScoped(serverId: String) = clearCaches { it.clearServerScoped(serverId) }

            override suspend fun clearAccount(accountIdentity: AccountIdentity) = clearCaches { it.clearAccount(accountIdentity) }
        }

    private suspend fun clearCaches(clear: suspend (AccountScopedClearableStore) -> Unit) {
        val failures = mutableListOf<Throwable>()
        attemptAll(failures, { clear(snapshots) }, { clear(images) })
        // An account switch must not block the remaining account behind full logout recovery.
        if (failures.isNotEmpty() && signedOut()) markCleanupPending()
        throwIfCleanupFailed(failures)
    }

    override suspend fun clearAll() {
        val failures = mutableListOf<Throwable>()
        _cleanupPending.value = true
        attemptAll(
            failures,
            { snapshots.clearServerScoped() },
            { images.clearServerScoped() },
            { persistent.clearAll() },
        )
        if (failures.isNotEmpty()) {
            attemptAll(failures, { sessionStore.markLogoutPending() })
        }
        _cleanupPending.value = failures.isNotEmpty()
        throwIfCleanupFailed(failures)
    }

    override suspend fun clearServer(serverId: String) {
        val failures = mutableListOf<Throwable>()
        attemptAll(
            failures,
            { persistent.clearServer(serverId) },
            { snapshots.clearServerScoped(serverId) },
            { images.clearServerScoped(serverId) },
        )
        throwIfCleanupFailed(failures)
    }

    override suspend fun clearAccount(accountIdentity: AccountIdentity) {
        val failures = mutableListOf<Throwable>()
        attemptAll(
            failures,
            { snapshots.clearAccount(accountIdentity) },
            { images.clearAccount(accountIdentity) },
            { persistent.clearAccount(accountIdentity) },
        )
        throwIfCleanupFailed(failures)
    }

    private suspend fun attemptAll(
        failures: MutableList<Throwable>,
        vararg operations: suspend () -> Unit,
    ) {
        operations.forEach { operation ->
            try {
                operation()
            } catch (failure: Throwable) {
                appendCleanupFailures(failures, failure)
            }
        }
    }
}
