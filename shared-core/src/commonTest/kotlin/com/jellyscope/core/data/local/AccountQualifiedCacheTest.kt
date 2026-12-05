// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.data.local

import com.jellyscope.core.data.remote.JellyfinApiException
import com.jellyscope.core.domain.model.AccountIdentity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AccountQualifiedCacheTest {
    @Test
    fun ordinaryLoadsAndForcedRefreshesKeepTheLastSuccess() =
        runTest {
            val registry = ServerScopedStoreRegistry()
            val cache = DiscoveryCache(registry)
            val account = AccountIdentity("server-1", "user-1")
            registry.transitionToAccount(account, boundaryEpoch = 1L)
            var loads = 0

            assertFalse(
                cache
                    .getOrLoad<List<String>>(account, 1L, "upcoming") {
                        loads += 1
                        Result.failure(IllegalStateException("first"))
                    }.isSuccess,
            )
            val ordinaryLoadStarted = CompletableDeferred<Unit>()
            val finishOrdinaryLoad = CompletableDeferred<Unit>()
            val lateOrdinaryLoad =
                async {
                    cache.getOrLoad(account, 1L, "upcoming") {
                        ordinaryLoadStarted.complete(Unit)
                        finishOrdinaryLoad.await()
                        Result.success(listOf("late ordinary result"))
                    }
                }
            ordinaryLoadStarted.await()
            assertEquals(
                emptyList<String>(),
                cache
                    .getOrLoad<List<String>>(account, 1L, "upcoming") {
                        loads += 1
                        Result.success(emptyList())
                    }.getOrThrow(),
            )
            assertEquals(2, loads)
            assertEquals(
                emptyList<String>(),
                cache.getOrLoad<List<String>>(account, 1L, "upcoming") { error("cached empty success") }.getOrThrow(),
            )
            assertEquals(
                listOf("fresh"),
                cache
                    .getOrLoad(account, 1L, "upcoming", forceRefresh = true) {
                        Result.success(listOf("fresh"))
                    }.getOrThrow(),
            )
            assertFalse(
                cache
                    .getOrLoad<List<String>>(account, 1L, "upcoming", forceRefresh = true) {
                        Result.failure(IllegalStateException("refresh"))
                    }.isSuccess,
            )
            finishOrdinaryLoad.complete(Unit)
            assertEquals(listOf("late ordinary result"), lateOrdinaryLoad.await().getOrThrow())
            assertEquals(
                listOf("fresh"),
                cache.getOrLoad<List<String>>(account, 1L, "upcoming") { error("cached replacement") }.getOrThrow(),
            )
        }

    @Test
    fun sameLogicalKeyIsIsolatedAcrossAccounts() =
        runTest {
            val registry = ServerScopedStoreRegistry()
            val cache = DiscoveryCache(registry)
            val first = AccountIdentity("server-1", "user-1")
            val second = AccountIdentity("server-1", "user-2")
            registry.transitionToAccount(first, boundaryEpoch = 1L)
            assertEquals("first", cache.getOrLoad(first, 1L, "upcoming") { Result.success("first") }.getOrThrow())
            registry.transitionToAccount(second, boundaryEpoch = 2L)

            assertEquals("second", cache.getOrLoad(second, 2L, "upcoming") { Result.success("second") }.getOrThrow())
        }

    @Test
    fun oldLoadCannotRepopulateAfterBoundaryTransition() =
        runTest {
            val registry = ServerScopedStoreRegistry()
            val cache = DiscoveryCache(registry)
            val first = AccountIdentity("server-1", "user-1")
            val second = AccountIdentity("server-2", "user-2")
            registry.transitionToAccount(first, boundaryEpoch = 1L)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val oldLoad =
                async {
                    cache.getOrLoad(first, 1L, "upcoming", forceRefresh = true) {
                        started.complete(Unit)
                        release.await()
                        Result.success("old")
                    }
                }
            started.await()
            registry.transitionToAccount(second, boundaryEpoch = 2L)
            assertEquals("new", cache.getOrLoad(second, 2L, "upcoming") { Result.success("new") }.getOrThrow())
            release.complete(Unit)
            assertEquals("old", oldLoad.await().getOrThrow())
            registry.transitionToAccount(first, boundaryEpoch = 3L)

            var reloads = 0
            val current =
                cache
                    .getOrLoad(first, 3L, "upcoming") {
                        reloads += 1
                        Result.success("fresh")
                    }.getOrThrow()
            assertEquals("fresh", current)
            assertEquals(1, reloads)
        }

    @Test
    fun leaseRetiredBeforeLookupCannotUseCachedValueOrStartLoad() =
        runTest {
            val registry = ServerScopedStoreRegistry()
            val cache = DetailRelatedCache(registry)
            registry.register(cache)
            val first = AccountIdentity("server-1", "user-1")
            val second = AccountIdentity("server-2", "user-2")
            registry.transitionToAccount(first, boundaryEpoch = 1L)
            assertEquals("first", cache.getOrLoad(first, 1L, "related") { Result.success("first") }.getOrThrow())
            var loaded = false

            val lookup =
                registry.withBoundaryMutation {
                    // Queue lease acquisition first and the transition before the guarded lookup.
                    val pending =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            cache.getOrLoad(first, 1L, "related") {
                                loaded = true
                                Result.success("retired")
                            }
                        }
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        registry.transitionToAccount(second, boundaryEpoch = 2L)
                    }
                    pending
                }

            assertEquals(JellyfinApiException.Unauthorized, lookup.await().exceptionOrNull())
            assertFalse(loaded)
        }
}
