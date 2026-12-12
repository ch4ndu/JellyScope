// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import android.annotation.SuppressLint
import android.content.Context
import androidx.tvprovider.media.tv.WatchNextProgram
import com.jellyscope.core.data.local.AccountScopedClearableStore
import com.jellyscope.core.domain.model.AccountIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

@SuppressLint("RestrictedApi")
internal class WatchNextDismissalStore(
    context: Context,
    private val retainDismissalsFor: suspend (AccountIdentity) -> Boolean = { false },
) : AccountScopedClearableStore {
    private val appContext = context.applicationContext

    fun programsToPublish(
        account: AccountIdentity,
        desired: List<DesiredWatchNextProgram>,
        ownedRows: List<WatchNextProgram>,
    ): List<DesiredWatchNextProgram> {
        recordHiddenRows(ownedRows)
        val directory = directory(account.serverId, account.userId)
        return desired.filterNot { program -> File(directory, key(program.itemId)).exists() }
    }

    fun recordHiddenRows(ownedRows: List<WatchNextProgram>) {
        for (row in ownedRows) {
            if (row.isBrowsable) continue
            val owner = WatchNextContract.parseAccountPayload(row.internalProviderId) ?: continue
            val directory = directory(owner.serverId, owner.userId)
            check(directory.mkdirs() || directory.isDirectory) { "Watch Next dismissal directory unavailable" }
            val marker = File(directory, key(owner.itemId))
            check(marker.createNewFile() || marker.isFile) { "Watch Next dismissal unavailable" }
        }
    }

    override suspend fun clearAccount(accountIdentity: AccountIdentity) {
        clear(accountIdentity.serverId, accountIdentity.userId)
    }

    override suspend fun clearServerScoped(serverId: String) {
        clear(serverId)
    }

    override suspend fun clearServerScoped() {
        clear()
    }

    private suspend fun clear(
        serverId: String? = null,
        userId: String? = null,
    ) {
        withContext(Dispatchers.IO) {
            // Each registration can run even if the other failed earlier in the registry.
            appContext.clearOwnedWatchNextRows(this@WatchNextDismissalStore, serverId, userId)
            // A launcher denial retires published rows while the local account still exists.
            if (serverId == null || userId == null || !retainDismissalsFor(AccountIdentity(serverId, userId))) {
                check(directory(serverId, userId).deleteRecursively()) { "Watch Next dismissal cleanup incomplete" }
            }
        }
    }

    private fun directory(
        serverId: String?,
        userId: String?,
    ): File {
        val root = File(appContext.noBackupFilesDir, "watch-next-dismissals")
        if (serverId == null) return root
        val server = File(root, key(serverId))
        return if (userId == null) server else File(server, key(userId))
    }

    private fun key(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()
}
