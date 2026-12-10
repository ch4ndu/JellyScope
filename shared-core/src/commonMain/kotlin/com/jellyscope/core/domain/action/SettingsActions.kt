// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.action

import com.jellyscope.core.data.local.AppThemeStore
import com.jellyscope.core.data.local.DesktopMpvPresentationStore
import com.jellyscope.core.data.local.GridSortStore
import com.jellyscope.core.data.local.ImageQualityStore
import com.jellyscope.core.data.local.LibrarySortStore
import com.jellyscope.core.data.local.LibraryViewPreferencesStore
import com.jellyscope.core.data.local.PictureInPictureStore
import com.jellyscope.core.data.local.PlaybackPreferencesStore
import com.jellyscope.core.data.local.PlayerClockStore
import com.jellyscope.core.data.local.PlayerDeviceSettingsStore
import com.jellyscope.core.data.local.RecentSearchStore
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.local.TileSizeStore
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.AppColorThemeId
import com.jellyscope.core.domain.model.DesktopMpvPresentation
import com.jellyscope.core.domain.model.ImageQuality
import com.jellyscope.core.domain.model.LibraryInnerView
import com.jellyscope.core.domain.model.LibrarySortBy
import com.jellyscope.core.domain.model.LibrarySortOrder
import com.jellyscope.core.domain.model.PlaybackPreferences
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.TileSizeId
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.playback.PlayerDeviceSettings
import kotlinx.atomicfu.locks.ReentrantLock
import kotlinx.atomicfu.locks.withLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

class SetAppThemeAction(
    private val appThemeStore: AppThemeStore,
) {
    suspend operator fun invoke(theme: AppColorThemeId) = appThemeStore.setTheme(theme)
}

class SetTileSizeAction(
    private val tileSizeStore: TileSizeStore,
) {
    suspend operator fun invoke(tileSize: TileSizeId) = tileSizeStore.setTileSize(tileSize)
}

class SetImageQualityAction(
    private val imageQualityStore: ImageQualityStore,
) {
    suspend operator fun invoke(imageQuality: ImageQuality) = imageQualityStore.setImageQuality(imageQuality)
}

class SetRememberLastLibraryViewAction(
    private val store: LibraryViewPreferencesStore,
) {
    suspend operator fun invoke(enabled: Boolean) = store.setRememberLastView(enabled)
}

class SetSavedLibraryViewAction(
    private val store: LibraryViewPreferencesStore,
) {
    suspend operator fun invoke(
        libraryKey: String,
        view: LibraryInnerView,
    ) = store.setSavedView(libraryKey, view)
}

class SetLastLibraryIdAction(
    private val store: LibraryViewPreferencesStore,
) {
    suspend operator fun invoke(
        accountKey: String,
        libraryId: String,
    ) {
        store.setLastLibraryId(accountKey, libraryId)
    }
}

class SetPictureInPictureEnabledAction(
    private val pictureInPictureStore: PictureInPictureStore,
) {
    suspend operator fun invoke(enabled: Boolean) = pictureInPictureStore.setEnabled(enabled)
}

class SetPlayerClockEnabledAction(
    private val playerClockStore: PlayerClockStore,
) {
    suspend operator fun invoke(enabled: Boolean) = playerClockStore.setEnabled(enabled)
}

class SetDesktopMpvPresentationAction(
    private val store: DesktopMpvPresentationStore,
) {
    suspend operator fun invoke(presentation: DesktopMpvPresentation) = store.select(presentation)
}

class SavePlayerDeviceSettingsAction(
    private val playerDeviceSettingsStore: PlayerDeviceSettingsStore,
) {
    suspend operator fun invoke(settings: PlayerDeviceSettings) = playerDeviceSettingsStore.setSettings(settings)
}

class SavePlaybackPreferencesAction(
    private val playbackPreferencesStore: PlaybackPreferencesStore,
) {
    suspend operator fun invoke(
        accountIdentity: AccountIdentity,
        preferences: PlaybackPreferences,
    ) = playbackPreferencesStore.save(accountIdentity = accountIdentity, preferences = preferences)
}

class SetGridSortAction(
    private val gridSortStore: GridSortStore,
) {
    suspend operator fun invoke(
        gridKey: String,
        sortName: String,
    ) = gridSortStore.setSort(gridKey = gridKey, sortName = sortName)
}

class SetLibrarySortAction(
    private val librarySortStore: LibrarySortStore,
) {
    suspend operator fun invoke(
        libraryKey: String,
        sortBy: LibrarySortBy,
        sortOrder: LibrarySortOrder,
    ) = librarySortStore.setSort(
        libraryKey = libraryKey,
        sortBy = sortBy,
        sortOrder = sortOrder,
    )
}

class AddRecentSearchAction(
    private val recentSearchStore: RecentSearchStore,
    private val sessions: SessionRepository,
    private val registry: ServerScopedStoreRegistry,
) {
    private val historyLock = ReentrantLock()
    private var currentRevision: HistoryRevision? = null

    data class CapturedOwner internal constructor(
        internal val accountIdentity: AccountIdentity,
        internal val boundaryEpoch: Long,
    )

    class HistoryRevision internal constructor(
        internal val owner: CapturedOwner,
        internal val clearSettled: Deferred<Unit>? = null,
    )

    fun capture(accountIdentity: AccountIdentity): CapturedOwner? {
        val loggedIn = sessions.sessionState.value as? SessionState.LoggedIn ?: return null
        if (loggedIn.session.accountIdentity() != accountIdentity) return null
        return CapturedOwner(accountIdentity, loggedIn.boundaryEpoch)
    }

    fun revisionFor(owner: CapturedOwner?): HistoryRevision? =
        historyLock.withLock {
            if (owner == null || !isCurrentOwner(owner)) return@withLock null
            currentRevision?.takeIf { it.owner == owner }
                ?: HistoryRevision(owner).also { currentRevision = it }
        }

    internal fun registerClear(
        owner: CapturedOwner?,
        settled: Deferred<Unit>,
    ): HistoryRevision? =
        historyLock.withLock {
            if (owner == null || !isCurrentOwner(owner)) return@withLock null
            HistoryRevision(owner, settled).also { currentRevision = it }
        }

    suspend fun awaitClear(revision: HistoryRevision): Boolean {
        if (!historyLock.withLock { isCurrentRevision(revision) }) return false
        // A pending clear may itself need the registry gate.
        revision.clearSettled?.await()
        return historyLock.withLock { isCurrentRevision(revision) }
    }

    fun publishIfCurrent(
        revision: HistoryRevision,
        publish: () -> Unit,
    ): Boolean =
        historyLock.withLock {
            if (!isCurrentRevision(revision)) return@withLock false
            publish()
            true
        }

    suspend operator fun invoke(
        revision: HistoryRevision,
        query: String,
    ): Boolean {
        if (!awaitClear(revision)) return false
        return guardedMutation(revision) { account ->
            recentSearchStore.add(account.serverId, account.userId, query)
        }
    }

    internal suspend fun guardedMutation(
        revision: HistoryRevision,
        mutate: suspend (AccountIdentity) -> Unit,
    ): Boolean {
        val owner = revision.owner
        val lease =
            registry.acquireWorkLease(owner.accountIdentity, owner.boundaryEpoch)
                ?: return false
        return registry.withGuardedLease(lease) {
            if (!historyLock.withLock { isCurrentRevision(revision) }) return@withGuardedLease false
            mutate(owner.accountIdentity)
            true
        } ?: false
    }

    private fun isCurrentRevision(revision: HistoryRevision): Boolean = currentRevision === revision && isCurrentOwner(revision.owner)

    private fun isCurrentOwner(owner: CapturedOwner): Boolean {
        val loggedIn = sessions.sessionState.value as? SessionState.LoggedIn ?: return false
        return loggedIn.boundaryEpoch == owner.boundaryEpoch && loggedIn.session.accountIdentity() == owner.accountIdentity
    }
}

class ClearRecentSearchesAction(
    private val recentSearchStore: RecentSearchStore,
    private val addRecentSearchAction: AddRecentSearchAction,
) {
    class PendingClear internal constructor(
        val revision: AddRecentSearchAction.HistoryRevision,
        private val settled: CompletableDeferred<Unit>,
    ) {
        /** Complete from the intent job's completion handler, after any UI publication. */
        fun settle() {
            settled.complete(Unit)
        }
    }

    fun admit(owner: AddRecentSearchAction.CapturedOwner?): PendingClear? {
        val settled = CompletableDeferred<Unit>()
        val revision = addRecentSearchAction.registerClear(owner, settled) ?: return null
        return PendingClear(revision, settled)
    }

    suspend operator fun invoke(clear: PendingClear): Boolean =
        addRecentSearchAction.guardedMutation(clear.revision) { account ->
            recentSearchStore.clear(account.serverId, account.userId)
        }

    suspend operator fun invoke(serverId: String) = recentSearchStore.clear(serverId)

    suspend operator fun invoke(
        serverId: String,
        userId: String,
    ) = recentSearchStore.clear(serverId, userId)
}
