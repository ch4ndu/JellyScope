// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.domain.model.AccountIdentity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class WatchNextAccountCacheClearableStoreTest {
    private val context = RuntimeEnvironment.getApplication()
    private val first = AccountIdentity("server/one", "user/one")
    private val sibling = first.copy(userId = "user_one")

    @Test
    fun accountCleanupRemovesOnlyTheTargetPosterNamespace() =
        kotlinx.coroutines.test.runTest {
            val firstFile = WatchNextContract.posterFile(context, first, "item-1")
            val siblingFile = WatchNextContract.posterFile(context, sibling, "item-1")
            val otherServerFile = WatchNextContract.posterFile(context, first.copy(serverId = "server_one"), "item-1")
            val legacyFile = WatchNextContract.posterRootDirectory(context).resolve("server_one/user_one/item-1.jpg")
            listOf(firstFile, siblingFile, otherServerFile, legacyFile).forEach { file -> file.parentFile?.mkdirs() }
            firstFile.writeBytes(byteArrayOf(1))
            siblingFile.writeBytes(byteArrayOf(2))
            otherServerFile.writeBytes(byteArrayOf(3))
            legacyFile.writeBytes(byteArrayOf(4))

            try {
                val firstUri = WatchNextContract.posterUri(context, first, "item-1")
                val siblingUri = WatchNextContract.posterUri(context, sibling, "item-1")
                assertNotEquals(firstUri, siblingUri)
                assertEquals(firstFile, WatchNextContract.posterFileForUri(context, firstUri))
                assertEquals(siblingFile, WatchNextContract.posterFileForUri(context, siblingUri))
                val legacyUri = firstUri.buildUpon().path("/posters/server_one/user_one/item-1").build()
                assertNull(WatchNextContract.posterFileForUri(context, legacyUri))

                val store = WatchNextAccountCacheClearableStore(context)
                store.clearAccount(first)
                assertFalse(firstFile.exists())
                assertContentEquals(byteArrayOf(2), siblingFile.readBytes())

                store.clearServerScoped(first.serverId)
                assertFalse(siblingFile.exists())
                assertContentEquals(byteArrayOf(3), otherServerFile.readBytes())
                assertContentEquals(byteArrayOf(4), legacyFile.readBytes())
            } finally {
                WatchNextContract.posterRootDirectory(context).deleteRecursively()
            }
        }

    @Test
    fun accountSwitchThroughTheSessionRegistryClearsWatchNextPosterCache() =
        kotlinx.coroutines.test.runTest {
            val replacement = AccountIdentity("server-2", "user-2")
            val firstFile = WatchNextContract.posterFile(context, first, "item-1")
            val siblingFile = WatchNextContract.posterFile(context, sibling, "item-1")
            firstFile.parentFile?.mkdirs()
            siblingFile.parentFile?.mkdirs()
            firstFile.writeBytes(byteArrayOf(1))
            siblingFile.writeBytes(byteArrayOf(2))

            try {
                val registry = ServerScopedStoreRegistry()
                registry.register(WatchNextAccountCacheClearableStore(context))
                registry.transitionToAccount(first, boundaryEpoch = 1L)
                registry.transitionToAccount(replacement, boundaryEpoch = 2L)

                assertFalse(firstFile.exists())
                assertFalse(siblingFile.exists())
            } finally {
                WatchNextContract.posterRootDirectory(context).deleteRecursively()
            }
        }
}
