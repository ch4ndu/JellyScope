// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.data.local

import com.jellyscope.core.data.remote.JellyfinApiException
import com.jellyscope.core.domain.model.AccountIdentity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Small account-qualified cache kernel for successful refetchable results.
 * Failed results are deliberately never retained, and an optional registry
 * rejects stale account leases before a load or commit can cross a boundary.
 */
internal class AccountScopedSuccessCache(
    private val serverScopedStoreRegistry: ServerScopedStoreRegistry? = null,
    private val capacity: Int? = null,
) : RefetchableServerCache,
    AccountScopedClearableStore {
    private val mutex = Mutex()
    private val entries = linkedMapOf<CacheKey, Result<*>>()

    suspend fun <T> getOrLoad(
        accountIdentity: AccountIdentity,
        boundaryEpoch: Long,
        key: String,
        forceRefresh: Boolean = false,
        onStored: (() -> Unit)? = null,
        load: suspend () -> Result<T>,
    ): Result<T> {
        val registry = serverScopedStoreRegistry
        val lease =
            if (registry != null) {
                registry.acquireWorkLease(accountIdentity, boundaryEpoch)
                    ?: return Result.failure(JellyfinApiException.Unauthorized)
            } else {
                null
            }
        val cacheKey = CacheKey(accountIdentity, key)
        val cachedResult =
            if (registry != null && lease != null) {
                // The outer result distinguishes an admitted miss from a retired lease.
                val lookup =
                    registry.withGuardedLease(lease) {
                        Result.success(if (forceRefresh) null else cached<T>(cacheKey))
                    } ?: return Result.failure(JellyfinApiException.Unauthorized)
                lookup.getOrThrow()
            } else if (!forceRefresh) {
                cached<T>(cacheKey)
            } else {
                null
            }
        if (cachedResult != null) return cachedResult
        val result = load()
        if (result.isSuccess) {
            val stored =
                if (registry != null && lease != null) {
                    registry.withGuardedLease(lease) { store(cacheKey, result, forceRefresh) } == true
                } else {
                    store(cacheKey, result, forceRefresh)
                }
            if (stored) onStored?.invoke()
        }
        return result
    }

    private suspend fun <T> cached(cacheKey: CacheKey): Result<T>? =
        mutex.withLock {
            val result = entries[cacheKey] ?: return@withLock null
            if (capacity != null) {
                entries.remove(cacheKey)
                entries[cacheKey] = result
            }
            @Suppress("UNCHECKED_CAST")
            result as Result<T>
        }

    private suspend fun store(
        cacheKey: CacheKey,
        result: Result<*>,
        forceRefresh: Boolean,
    ): Boolean =
        mutex.withLock {
            // An ordinary miss may finish after a refresh has populated this key.
            if (!forceRefresh && cacheKey in entries) return@withLock false
            entries.remove(cacheKey)
            entries[cacheKey] = result
            if (capacity != null && entries.size > capacity) {
                entries.remove(entries.keys.first())
            }
            true
        }

    override suspend fun clearServerScoped() {
        mutex.withLock { entries.clear() }
    }

    override suspend fun clearAccount(accountIdentity: AccountIdentity) {
        mutex.withLock {
            entries.keys.removeAll { cacheKey -> cacheKey.accountIdentity == accountIdentity }
        }
    }

    override suspend fun clearServerScoped(serverId: String) {
        mutex.withLock {
            entries.keys.removeAll { cacheKey -> cacheKey.accountIdentity.serverId == serverId }
        }
    }

    private data class CacheKey(
        val accountIdentity: AccountIdentity,
        val logicalKey: String,
    )
}
