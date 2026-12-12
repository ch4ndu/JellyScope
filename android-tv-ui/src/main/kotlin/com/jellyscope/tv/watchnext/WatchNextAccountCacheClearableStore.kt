// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import android.content.Context
import androidx.tvprovider.media.tv.WatchNextProgram
import com.jellyscope.core.data.local.AccountScopedClearableStore
import com.jellyscope.core.data.local.RefetchableServerCache
import com.jellyscope.core.domain.model.AccountIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Clears only JellyScope-owned Watch Next rows and account-qualified poster files. */
internal class WatchNextAccountCacheClearableStore(
    context: Context,
) : AccountScopedClearableStore,
    RefetchableServerCache {
    private val appContext = context.applicationContext
    private val dismissals = WatchNextDismissalStore(appContext)

    override suspend fun clearAccount(accountIdentity: AccountIdentity) {
        withContext(Dispatchers.IO) {
            WatchNextContract.posterDirectory(appContext, accountIdentity).deleteRecursively()
            appContext.clearOwnedWatchNextRows(dismissals, accountIdentity.serverId, accountIdentity.userId)
        }
    }

    override suspend fun clearServerScoped(serverId: String) {
        withContext(Dispatchers.IO) {
            WatchNextContract.serverPosterDirectory(appContext, serverId).deleteRecursively()
            appContext.clearOwnedWatchNextRows(dismissals, serverId)
        }
    }

    override suspend fun clearServerScoped() {
        withContext(Dispatchers.IO) {
            WatchNextContract.posterRootDirectory(appContext).deleteRecursively()
            appContext.clearOwnedWatchNextRows(dismissals)
        }
    }
}

internal fun Context.clearOwnedWatchNextRows(
    dismissals: WatchNextDismissalStore,
    serverId: String? = null,
    userId: String? = null,
) {
    if (!WatchNextSupport.isSupported(this)) return

    fun matches(row: WatchNextProgram): Boolean {
        if (serverId == null) return true
        val owner = WatchNextContract.parseAccountPayload(row.internalProviderId) ?: return false
        return owner.serverId == serverId && (userId == null || owner.userId == userId)
    }

    val rows = readOwnedWatchNextRows().filter(::matches)
    if (rows.isEmpty()) return
    dismissals.recordHiddenRows(rows)
    rows.forEach(contentResolver::deleteWatchNextRow)
    check(readOwnedWatchNextRows().none(::matches)) { "Watch Next row cleanup incomplete" }
}
