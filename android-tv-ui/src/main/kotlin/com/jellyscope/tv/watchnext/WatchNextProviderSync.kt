// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import com.jellyscope.core.data.local.AccountWorkLease
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.local.WatchNextSyncState
import com.jellyscope.core.data.local.WatchNextSyncStore
import com.jellyscope.core.data.remote.AuthHeaderProvider
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.playback.WatchNextOrigin
import com.jellyscope.core.domain.playback.selectWatchNextCandidates
import com.jellyscope.core.domain.usecase.GetContinueWatchingUseCase
import com.jellyscope.core.domain.usecase.GetNextUpUseCase
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

@SuppressLint("RestrictedApi")
internal class WatchNextProviderSync(
    context: Context,
    private val receiver: ComponentName,
    private val getContinueWatchingUseCase: GetContinueWatchingUseCase,
    private val getNextUpUseCase: GetNextUpUseCase,
    private val syncStore: WatchNextSyncStore,
    imageUrlBuilder: JellyfinImageUrlBuilder,
    httpClient: HttpClient,
    authHeaderProvider: AuthHeaderProvider,
    private val serverScopedStoreRegistry: ServerScopedStoreRegistry,
) {
    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver
    private val dismissals = WatchNextDismissalStore(appContext)
    private val posterCache =
        WatchNextPosterCache(
            context = appContext,
            imageUrlBuilder = imageUrlBuilder,
            httpClient = httpClient,
            authHeaderProvider = authHeaderProvider,
        )

    suspend fun sync(
        session: Session,
        lease: AccountWorkLease,
        isEligible: () -> Boolean,
    ) {
        withContext(Dispatchers.IO) {
            val stagingDirectory = WatchNextContract.stagingDirectory(appContext, session.accountIdentity())
            try {
                val desiredItems = loadDesiredItems(isEligible) ?: return@withContext
                val desiredPrograms =
                    desiredItems.mapIndexed { index, desiredItem ->
                        if (!isEligible()) return@withContext
                        desiredItem.toProgram(
                            receiver = receiver,
                            session = session,
                            posterCache = posterCache,
                            // Two item IDs can map to the same temporary JPEG filename.
                            stagingDirectory = stagingDirectory.resolve(index.toString()),
                        )
                    }

                serverScopedStoreRegistry.withGuardedLease(lease) {
                    if (!isEligible()) return@withGuardedLease
                    reconcileProviderPrograms(session, desiredPrograms)
                    persistSyncState(session = session, desiredItems = desiredItems)
                }
            } finally {
                stagingDirectory.deleteRecursively()
            }
        }
    }

    private suspend fun loadDesiredItems(isEligible: () -> Boolean): List<DesiredWatchNextItem>? =
        coroutineScope {
            val continueWatching = async { if (isEligible()) getContinueWatchingUseCase().getOrThrow() else null }
            val nextUp = async { if (isEligible()) getNextUpUseCase(includeResumable = false).getOrThrow() else null }
            selectWatchNextCandidates(
                continueWatching = continueWatching.await() ?: return@coroutineScope null,
                nextUp = nextUp.await() ?: return@coroutineScope null,
                limit = MAX_WATCH_NEXT_ITEMS,
            ).map { candidate ->
                DesiredWatchNextItem(
                    item = candidate.item,
                    watchNextType =
                        when (candidate.origin) {
                            WatchNextOrigin.ContinueWatching ->
                                TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE
                            WatchNextOrigin.NextUp -> candidate.item.nextEpisodeWatchNextType()
                        },
                )
            }
        }

    private fun reconcileProviderPrograms(
        session: Session,
        desiredPrograms: List<DesiredWatchNextProgram>,
    ) {
        val accountIdentity = session.accountIdentity()
        val existingPrograms = appContext.readOwnedWatchNextRows()
        val publishable = dismissals.programsToPublish(accountIdentity, desiredPrograms, existingPrograms)
        val byProviderId = publishable.associateBy { program -> WatchNextContract.accountPayload(accountIdentity, program.itemId) }
        val keptPrograms = mutableMapOf<String, WatchNextProgram>()

        existingPrograms.forEach { program ->
            val id = program.internalProviderId
            if (id != null && id in byProviderId && id !in keptPrograms) {
                keptPrograms[id] = program
            } else {
                contentResolver.deleteWatchNextRow(program)
            }
        }

        val programsToInsert = mutableListOf<ContentValues>()
        byProviderId.forEach { (ownershipId, desired) ->
            desired.stagedPoster?.let(posterCache::commitPoster)
            val existing = keptPrograms[ownershipId]
            if (existing == null) {
                programsToInsert += desired.contentValues
            } else {
                contentResolver.update(
                    TvContractCompat.buildWatchNextProgramUri(existing.id),
                    desired.contentValuesForReconciliationUpdate(existing),
                    null,
                    null,
                )
            }
        }

        if (programsToInsert.isNotEmpty()) {
            contentResolver.bulkInsert(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                programsToInsert.toTypedArray(),
            )
        }
    }

    private suspend fun persistSyncState(
        session: Session,
        desiredItems: List<DesiredWatchNextItem>,
    ) {
        val syncedAt = System.currentTimeMillis()
        syncStore.clear(session.serverId, session.userId)
        desiredItems.forEach { desiredItem ->
            val item = desiredItem.item
            syncStore.upsert(
                serverId = session.serverId,
                userId = session.userId,
                state =
                    WatchNextSyncState(
                        itemId = item.id,
                        playbackPositionTicks = item.playbackPositionTicks,
                        played = item.played,
                        lastSyncedAtEpochMs = syncedAt,
                    ),
            )
        }
    }
}

@SuppressLint("RestrictedApi")
internal fun Context.readOwnedWatchNextRows(): List<WatchNextProgram> {
    val cursor =
        contentResolver.query(
            TvContractCompat.WatchNextPrograms.CONTENT_URI,
            WatchNextProgram.PROJECTION,
            null,
            null,
            null,
        ) ?: error("Watch Next rows unavailable")

    return cursor.use {
        buildList {
            while (cursor.moveToNext()) {
                val row = WatchNextProgram.fromCursor(cursor)
                check(!row.packageName.isNullOrEmpty()) { "Watch Next row owner unavailable" }
                if (row.packageName == packageName) {
                    val browsable = cursor.getColumnIndexOrThrow(TvContractCompat.WatchNextPrograms.COLUMN_BROWSABLE)
                    check(!cursor.isNull(browsable)) { "Watch Next visibility unavailable" }
                    add(row)
                }
            }
        }
    }
}

internal fun ContentResolver.deleteWatchNextRow(row: WatchNextProgram) {
    val deleted = delete(TvContractCompat.buildWatchNextProgramUri(row.id), null, null)
    check(deleted == 1) { "Watch Next row deletion incomplete" }
}
