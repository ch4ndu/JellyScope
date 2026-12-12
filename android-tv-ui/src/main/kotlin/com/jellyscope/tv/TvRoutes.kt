// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.model.DownloadId
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.Session
import com.jellyscope.tv.ui.focus.TvFocusMemoryEntry
import com.jellyscope.tv.ui.focus.TvFocusPath
import com.jellyscope.tv.ui.focus.TvRouteEntryId
import com.jellyscope.ui.image.demoViewModel
import com.jellyscope.ui.screen.player.PlayerLaunchOptions
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.ParametersDefinition
import java.io.Serializable

sealed interface TvAppEntry {
    val session: Session
    val boundaryEpoch: Long

    class Account(
        override val session: Session,
        override val boundaryEpoch: Long,
        val pendingPlaybackLink: TvPlaybackLink? = null,
        val deliveryGeneration: Long = 0L,
        val ordinaryLaunch: Boolean = false,
        val onPlaybackLinkHandled: (TvPlaybackLink) -> Boolean = { false },
        val onPlaybackLinkRejected: (TvPlaybackLinkRejection) -> Unit = {},
        val onExternalEntryFinished: (Long) -> Unit = {},
        val onPlaybackStopped: () -> Unit = {},
        internal val isPlaybackLinkCurrent: (TvPlaybackLink) -> Boolean = { true },
    ) : TvAppEntry

    class Demo(
        val visit: DemoSession,
        val onExit: () -> Unit,
        val previewItem: MediaItem? = null,
    ) : TvAppEntry {
        override val session = visit.presentationSession
        override val boundaryEpoch = visit.seerrOwner.boundaryEpoch
    }
}

/** Both presentations retain the model in the same TV route or top-level store. */
@Composable
internal inline fun <reified T : ViewModel> tvRouteViewModel(
    viewModelStoreOwner: ViewModelStoreOwner = checkNotNull(LocalViewModelStoreOwner.current),
    key: String? = null,
    noinline parameters: ParametersDefinition,
    crossinline demo: (DemoSession) -> T,
): T =
    demoViewModel(key.orEmpty(), viewModelStoreOwner, demo) ?: koinViewModel(
        viewModelStoreOwner = viewModelStoreOwner,
        key = key,
        parameters = parameters,
    )

internal enum class TvRoute {
    Home,
    CustomShelves,
    Settings,
    Detail,
    Grid,
    Library,
    FilteredLibrary,
    Find,
    Discover,
    Requests,
    Favorites,
    Downloads,
    DownloadDetail,
    Collection,
    Person,
    Series,
    Season,
    Player,
}

internal enum class TvExternalEntryPhase { None, Loading, Failure }

internal fun tvTopLevelViewModelKey(
    session: Session,
    routeKey: String,
): String = "tv-top-level-${session.serverId}-${session.userId}-$routeKey"

internal fun tvSeriesSeasonViewModelKey(
    session: Session,
    seriesId: String,
): String = "tv-series-season-${session.serverId}-${session.userId}-$seriesId"

internal fun tvDetailViewModelKey(
    session: Session,
    entryId: TvRouteEntryId,
    itemId: String,
): String = "tv-detail-${session.serverId}-${session.userId}-${entryId.value}-$itemId"

internal fun shouldRetainTvSeriesSeasonViewModel(
    route: String,
    history: TvRouteHistory,
): Boolean = route.isTvSeriesSeasonRoute() || history.entries.any { snapshot -> snapshot.route.isTvSeriesSeasonRoute() }

internal fun String.isTvSeriesSeasonRoute(): Boolean = this == TvRoute.Series.name || this == TvRoute.Season.name

internal data class TvRouteSnapshot(
    val route: String,
    val routeEntryId: TvRouteEntryId = TvRouteEntryId(0L),
    val focusPath: TvFocusPath? = null,
    val focusMemoryEntries: List<TvFocusMemoryEntry> = emptyList(),
    val detailItemId: String = "",
    val downloadDetailId: String = "",
    val collectionItemId: String = "",
    val collectionTitle: String? = null,
    val collectionOriginLibraryId: String? = null,
    val personItemId: String = "",
    val seriesItemId: String = "",
    val seasonItemId: String = "",
    val gridRow: String = "",
    val libraryParentId: String? = null,
    val libraryTitle: String? = null,
    val libraryCollectionType: String = "Other",
    val libraryFilterGenreId: String? = null,
    val libraryFilterStudioId: String? = null,
    val playerItemId: String = "",
    val playerMediaSourceId: String? = null,
    val playerInitialAudioStreamIndex: Int? = null,
    val playerInitialSubtitleStreamIndex: Int? = null,
    val playerInitialSubtitleAssetId: String? = null,
    val playerStartTicks: Long = 0L,
    val playerRouteKey: Int = 0,
    val playerOfflineDownloadId: String? = null,
    val playerOfflineRestartFromBeginning: Boolean = false,
) : Serializable {
    fun presentationStateKey(presentationEpoch: Long): String =
        tvPresentationStateKey(
            route,
            routeEntryId,
            presentationEpoch,
            gridRow,
            libraryParentId,
            libraryFilterGenreId,
            libraryFilterStudioId,
        )

    // Legacy streams carry an extra queue field, which deserialization now discards.
    private companion object {
        @Suppress("ktlint:standard:property-naming")
        private const val serialVersionUID = 3310704469416780909L
    }
}

internal fun String?.toTvOfflineDownloadIdOrNull(): DownloadId? =
    this
        ?.takeIf { value -> value.isNotBlank() }
        ?.let { value -> runCatching { DownloadId(value) }.getOrNull() }

/** Immutable launch input retained while its player entry animates out. */
internal data class TvPlayerRoutePayload(
    val itemId: String,
    val options: PlayerLaunchOptions,
)

internal data class TvLibraryRoutePayload(
    val parentId: String?,
    val title: String?,
    val collectionType: String,
    val filterGenreId: String?,
    val filterStudioId: String?,
)

internal data class TvCollectionRoutePayload(
    val itemId: String,
    val title: String?,
)

internal data class TvRouteRenderKey(
    val route: String,
    val entryId: TvRouteEntryId,
    val detailItemId: String = "",
    val downloadDetailId: String = "",
    val seriesItemId: String = "",
    val seasonItemId: String = "",
    val player: TvPlayerRoutePayload? = null,
    val presentationEpoch: Long = 0L,
    val gridRow: String = "",
    val library: TvLibraryRoutePayload? = null,
    val collection: TvCollectionRoutePayload? = null,
    val personItemId: String = "",
) {
    fun presentationStateKey(): String =
        tvPresentationStateKey(
            route,
            entryId,
            presentationEpoch,
            gridRow,
            library?.parentId,
            library?.filterGenreId,
            library?.filterStudioId,
        )

    /**
     * Identity for AnimatedContent's contentKey. seasonItemId is EXCLUDED — a
     * season tab switch mutates the payload of the SAME route entry and must
     * update the existing composition in place, never start a route transition.
     */
    fun contentIdentity(): TvRouteRenderKey = copy(seasonItemId = "")
}

internal fun retainedDetailEntryIds(
    route: String,
    activeEntryId: TvRouteEntryId,
    history: TvRouteHistory,
): Set<TvRouteEntryId> =
    buildSet {
        if (route == TvRoute.Detail.name) {
            add(activeEntryId)
        }
        history.entries
            .filter { snapshot -> snapshot.route == TvRoute.Detail.name }
            .forEach { snapshot -> add(snapshot.routeEntryId) }
    }

private fun tvPresentationStateKey(
    route: String,
    entryId: TvRouteEntryId,
    presentationEpoch: Long,
    gridRow: String = "",
    libraryParentId: String? = null,
    libraryFilterGenreId: String? = null,
    libraryFilterStudioId: String? = null,
): String {
    // Preserve the saved keys of entries retained across activity restoration.
    val baseKey =
        when (route) {
            TvRoute.Home.name -> "home"
            TvRoute.Grid.name -> "grid-$gridRow"
            TvRoute.Library.name -> "library-${libraryParentId.orEmpty()}"
            TvRoute.FilteredLibrary.name -> "library-filter-${libraryFilterGenreId.orEmpty()}-${libraryFilterStudioId.orEmpty()}"
            TvRoute.Favorites.name -> "favorites"
            TvRoute.Find.name -> "find"
            TvRoute.Discover.name -> "discover"
            TvRoute.Requests.name -> "requests"
            TvRoute.Downloads.name -> "downloads"
            else -> route
        }
    return "$baseKey-entry-${entryId.value}-presentation-$presentationEpoch"
}

internal data class TvRouteHistory(
    val entries: List<TvRouteSnapshot> = emptyList(),
) : Serializable {
    fun retainsEntry(
        entryId: TvRouteEntryId,
        activeEntryId: TvRouteEntryId,
    ): Boolean = entryId == activeEntryId || entries.any { snapshot -> snapshot.routeEntryId == entryId }

    fun push(snapshot: TvRouteSnapshot): TvRouteHistory = copy(entries = entries + snapshot)

    fun clear(): TvRouteHistory = TvRouteHistory()

    fun pop(): TvRoutePop? {
        val snapshot = entries.lastOrNull() ?: return null
        return TvRoutePop(
            snapshot = snapshot,
            history = copy(entries = entries.dropLast(1)),
        )
    }

    private companion object {
        @Suppress("ktlint:standard:property-naming")
        private const val serialVersionUID = -7368125634806129770L
    }
}

internal data class TvRoutePop(
    val snapshot: TvRouteSnapshot,
    val history: TvRouteHistory,
)

internal class TvTopLevelViewModelStoreOwner : ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()
}

internal class TvSeriesSeasonViewModelStoreOwner : ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()
}
