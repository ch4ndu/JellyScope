// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.rememberDrawerState
import com.jellyscope.core.domain.model.DownloadId
import com.jellyscope.core.domain.model.Library
import com.jellyscope.core.domain.model.LibraryCollectionType
import com.jellyscope.core.domain.model.LibraryFilterSelection
import com.jellyscope.core.domain.model.LibraryItemFilter
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.playback.SubtitleSelectionIntent
import com.jellyscope.core.domain.usecase.GetItemDetailUseCase
import com.jellyscope.core.domain.usecase.GetUserLibrariesUseCase
import com.jellyscope.core.domain.usecase.LibraryShuffleQueue
import com.jellyscope.core.domain.usecase.ObserveSessionStateUseCase
import com.jellyscope.tv.ui.LocalDownloadArtworkLoader
import com.jellyscope.tv.ui.LocalTvHostedRailController
import com.jellyscope.tv.ui.R
import com.jellyscope.tv.ui.TvCollectionScreen
import com.jellyscope.tv.ui.TvDiscoverScreen
import com.jellyscope.tv.ui.TvDownloadDetailScreen
import com.jellyscope.tv.ui.TvDownloadsScreen
import com.jellyscope.tv.ui.TvFindScreen
import com.jellyscope.tv.ui.TvGridScreen
import com.jellyscope.tv.ui.TvHeroAmbientPresentation
import com.jellyscope.tv.ui.TvHomeScreen
import com.jellyscope.tv.ui.TvHostedRailController
import com.jellyscope.tv.ui.TvLibraryScreen
import com.jellyscope.tv.ui.TvNavigationDrawer
import com.jellyscope.tv.ui.TvPersonScreen
import com.jellyscope.tv.ui.TvPlayerScreen
import com.jellyscope.tv.ui.TvRailTarget
import com.jellyscope.tv.ui.TvRouteScope
import com.jellyscope.tv.ui.TvSeerrScreen
import com.jellyscope.tv.ui.TvSettingsBackdrop
import com.jellyscope.tv.ui.TvSettingsDetailDialog
import com.jellyscope.tv.ui.TvSettingsScreen
import com.jellyscope.tv.ui.focus.LocalTvFocusCoordinator
import com.jellyscope.tv.ui.focus.TvFocusMemoryState
import com.jellyscope.tv.ui.focus.TvRouteEntryId
import com.jellyscope.tv.ui.focus.rememberTvFocusCoordinator
import com.jellyscope.tv.ui.rememberLocalDownloadArtworkLoader
import com.jellyscope.tv.ui.requestTvFocusWithRetry
import com.jellyscope.tv.ui.toRailTarget
import com.jellyscope.tv.ui.tvHomeAmbientBackground
import com.jellyscope.ui.component.MediaCardKind
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.demo.DemoPresentationHost
import com.jellyscope.ui.image.LocalDemoPresentation
import com.jellyscope.ui.screen.detail.DetailInteractionMode
import com.jellyscope.ui.screen.detail.LocalDetailFocusBridge
import com.jellyscope.ui.screen.detail.LocalDetailInteractionMode
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.discover.DiscoverViewModel
import com.jellyscope.ui.screen.downloads.DownloadRecordsStatus
import com.jellyscope.ui.screen.downloads.DownloadUsageScope
import com.jellyscope.ui.screen.downloads.DownloadsSectionKind
import com.jellyscope.ui.screen.downloads.DownloadsViewModel
import com.jellyscope.ui.screen.find.FindViewModel
import com.jellyscope.ui.screen.grid.GridViewModel
import com.jellyscope.ui.screen.home.HomeRow
import com.jellyscope.ui.screen.home.HomeViewModel
import com.jellyscope.ui.screen.library.LibraryBrowseViewModel
import com.jellyscope.ui.screen.library.LibraryHubViewModel
import com.jellyscope.ui.screen.player.PlayerLaunchOptions
import com.jellyscope.ui.screen.seerr.SeerrViewModel
import com.jellyscope.ui.theme.LocalAppBackgroundBrush
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import com.jellyscope.ui.component.AdaptiveSpinner as TvSpinner

private fun localLauncherRoute(
    route: String,
    offlineDownloadId: DownloadId?,
): Boolean =
    when (route) {
        TvRoute.Home.name, TvRoute.Settings.name, TvRoute.Downloads.name, TvRoute.DownloadDetail.name -> true
        TvRoute.Player.name -> offlineDownloadId != null
        else -> false
    }

@Composable
fun TvLoggedInApp(
    entry: TvAppEntry,
    launcher: TvLauncherHost? = null,
) {
    val session = entry.session
    val boundaryEpoch = entry.boundaryEpoch
    val account = entry as? TvAppEntry.Account
    val demo = entry as? TvAppEntry.Demo
    val preview = demo?.previewItem
    val pendingPlaybackLink = account?.pendingPlaybackLink
    val deliveryGeneration = account?.deliveryGeneration ?: 0L
    val ordinaryLaunch = account?.ordinaryLaunch == true
    val online = launcher?.onlineAvailable?.invoke() != false
    val completedOnly = launcher != null && account != null && (!online || !isTvDownloadsVisible(session))
    val observeSessionStateUseCase = if (account != null) koinInject<ObserveSessionStateUseCase>() else null
    val currentPlaybackLink by rememberUpdatedState(pendingPlaybackLink)
    val focusCoordinator = rememberTvFocusCoordinator()
    val topLevelViewModelStoreOwner =
        remember(session.serverId, session.userId, online) { TvTopLevelViewModelStoreOwner() }
    val localDownloads =
        if (completedOnly) {
            koinViewModel<DownloadsViewModel>(
                viewModelStoreOwner = topLevelViewModelStoreOwner,
                key = tvTopLevelViewModelKey(session, "downloads"),
                parameters = { parametersOf(session, DownloadUsageScope.ResumedList) },
            )
        } else {
            null
        }
    val localState = localDownloads?.state?.collectAsStateWithLifecycle()?.value
    val downloadsVisible =
        when {
            account == null -> false
            localState == null -> isTvDownloadsVisible(session)
            localState.recordsStatus != DownloadRecordsStatus.Ready -> true
            else -> localState.sections.any { it.kind == DownloadsSectionKind.Completed }
        }
    val accountIdentity = session.accountIdentity()
    val detailEntryStore = remember(accountIdentity, boundaryEpoch, online) { TvDetailEntryStore() }
    val filteredLibraryStore = remember(accountIdentity, boundaryEpoch, online) { TvRouteViewModelStore<TvRouteEntryId>() }
    val seriesStore = remember(accountIdentity, boundaryEpoch, online) { TvRouteViewModelStore<String>() }
    val homeStateHolder = rememberSaveableStateHolder()
    val gridStateHolder = rememberSaveableStateHolder()
    val libraryStateHolder = rememberSaveableStateHolder()
    val findStateHolder = rememberSaveableStateHolder()
    val discoverStateHolder = rememberSaveableStateHolder()
    val requestsStateHolder = rememberSaveableStateHolder()
    val downloadsStateHolder = rememberSaveableStateHolder()
    val routeStateHolders =
        remember {
            listOf(
                homeStateHolder,
                gridStateHolder,
                libraryStateHolder,
                findStateHolder,
                discoverStateHolder,
                requestsStateHolder,
                downloadsStateHolder,
            )
        }
    var route by rememberSaveable {
        mutableStateOf(
            when (preview?.kind) {
                null -> if (launcher?.returnToSignIn == true) TvRoute.Settings else TvRoute.Home
                MediaKind.Series -> TvRoute.Series
                else -> TvRoute.Detail
            }.name,
        )
    }
    var routeHistory by rememberSaveable { mutableStateOf(TvRouteHistory()) }
    var externalRoot by rememberSaveable { mutableStateOf(false) }
    var externalPhase by rememberSaveable { mutableStateOf(TvExternalEntryPhase.None) }
    var phaseGeneration by rememberSaveable { mutableLongStateOf(deliveryGeneration) }
    var drawerAmbientPresentation by remember { mutableStateOf(TvHeroAmbientPresentation.Empty) }
    var detailItemId by rememberSaveable { mutableStateOf(preview?.takeUnless { it.kind == MediaKind.Series }?.id.orEmpty()) }
    var downloadDetailId by rememberSaveable { mutableStateOf("") }
    var collectionItemId by rememberSaveable { mutableStateOf("") }
    var collectionTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var collectionOriginLibraryId by rememberSaveable { mutableStateOf<String?>(null) }
    var personItemId by rememberSaveable { mutableStateOf("") }
    var seriesItemId by rememberSaveable { mutableStateOf(preview?.takeIf { it.kind == MediaKind.Series }?.id.orEmpty()) }
    var seasonItemId by rememberSaveable { mutableStateOf("") }
    var gridRow by rememberSaveable { mutableStateOf(HomeRow.ContinueWatching.name) }
    var libraryParentId by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryCollectionType by rememberSaveable { mutableStateOf(LibraryCollectionType.Other.name) }
    var libraryFilterGenreId by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryFilterStudioId by rememberSaveable { mutableStateOf<String?>(null) }
    var playerItemId by rememberSaveable { mutableStateOf("") }
    var playerMediaSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var playerInitialAudioStreamIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var playerInitialSubtitleStreamIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var playerInitialSubtitleAssetId by rememberSaveable { mutableStateOf<String?>(null) }
    var playerOfflineDownloadId by rememberSaveable { mutableStateOf<String?>(null) }
    var playerOfflineRestartFromBeginning by rememberSaveable { mutableStateOf(false) }
    var playerStartTicks by rememberSaveable { mutableLongStateOf(0L) }
    var playerRouteKey by rememberSaveable { mutableIntStateOf(0) }
    // Keep the old queue's positional stateSaver call so restore consumes exactly that slot.
    rememberSaveable(stateSaver = legacyPlayerQueueDiscardSaver) {
        mutableStateOf(Unit)
    }
    var playerQueues by remember(accountIdentity, boundaryEpoch) {
        mutableStateOf(emptyMap<TvRouteEntryId, List<String>>())
    }
    var loadedLibraries by remember(session.serverId, session.userId, online) { mutableStateOf<List<Library>?>(null) }
    val navigationLibraries = loadedLibraries.orEmpty()

    LaunchedEffect(deliveryGeneration, online) {
        if (phaseGeneration != deliveryGeneration) {
            externalPhase = TvExternalEntryPhase.None
            phaseGeneration = deliveryGeneration
        }
        if (ordinaryLaunch || !online) {
            externalRoot = false
            externalPhase = TvExternalEntryPhase.None
        }
    }

    val retainedSeries = remember(route, seriesItemId, routeHistory) { retainedSeriesIds(route, seriesItemId, routeHistory) }
    val retainedFilteredLibraries =
        remember(route, focusCoordinator.activeRouteEntryId, routeHistory) {
            buildSet {
                if (route == TvRoute.FilteredLibrary.name) add(focusCoordinator.activeRouteEntryId)
                routeHistory.entries.forEach { entry ->
                    if (entry.route == TvRoute.FilteredLibrary.name) add(entry.routeEntryId)
                }
            }
        }
    SideEffect {
        seriesStore.updateRetainedEntries(retainedSeries)
        filteredLibraryStore.updateRetainedEntries(retainedFilteredLibraries)
        detailEntryStore.updateRetainedEntries(
            retainedDetailEntryIds(
                route = route,
                activeEntryId = focusCoordinator.activeRouteEntryId,
                history = routeHistory,
            ),
        )
    }

    DisposableEffect(topLevelViewModelStoreOwner) {
        onDispose { topLevelViewModelStoreOwner.viewModelStore.clear() }
    }

    DisposableEffect(detailEntryStore) {
        onDispose { detailEntryStore.clear() }
    }

    DisposableEffect(filteredLibraryStore) {
        onDispose { filteredLibraryStore.clear() }
    }

    DisposableEffect(seriesStore) {
        onDispose { seriesStore.clear() }
    }

    if (preview == null && online) {
        val getUserLibraries =
            when (entry) {
                is TvAppEntry.Account -> koinInject<GetUserLibrariesUseCase>()
                is TvAppEntry.Demo -> remember(entry.visit) { GetUserLibrariesUseCase(entry.visit.media) }
            }
        LaunchedEffect(session.serverId, session.userId, getUserLibraries) {
            loadedLibraries = getUserLibraries().getOrNull()
        }
    }

    fun currentRouteSnapshot(): TvRouteSnapshot =
        TvRouteSnapshot(
            route = route,
            routeEntryId = focusCoordinator.activeRouteEntryId,
            focusPath = focusCoordinator.activePath,
            focusMemoryEntries = focusCoordinator.activeMemory.entries,
            detailItemId = detailItemId,
            downloadDetailId = downloadDetailId,
            collectionItemId = collectionItemId,
            collectionTitle = collectionTitle,
            collectionOriginLibraryId = collectionOriginLibraryId,
            personItemId = personItemId,
            seriesItemId = seriesItemId,
            seasonItemId = seasonItemId,
            gridRow = gridRow,
            libraryParentId = libraryParentId,
            libraryTitle = libraryTitle,
            libraryCollectionType = libraryCollectionType,
            libraryFilterGenreId = libraryFilterGenreId,
            libraryFilterStudioId = libraryFilterStudioId,
            playerItemId = playerItemId,
            playerMediaSourceId = playerMediaSourceId,
            playerInitialAudioStreamIndex = playerInitialAudioStreamIndex,
            playerInitialSubtitleStreamIndex = playerInitialSubtitleStreamIndex,
            playerInitialSubtitleAssetId = playerInitialSubtitleAssetId,
            playerOfflineDownloadId = playerOfflineDownloadId,
            playerOfflineRestartFromBeginning = playerOfflineRestartFromBeginning,
            playerStartTicks = playerStartTicks,
            playerRouteKey = playerRouteKey,
        )

    var reconciledRouteState by remember { mutableStateOf(false) }
    SideEffect {
        if (!reconciledRouteState) {
            val epoch = focusCoordinator.presentationEpoch
            val retainedKeys =
                buildSet<Any> {
                    add(currentRouteSnapshot().presentationStateKey(epoch))
                    routeHistory.entries.forEach { snapshot -> add(snapshot.presentationStateKey(epoch)) }
                }
            routeStateHolders.forEach { holder ->
                holder.keys.filterNot { stateKey -> stateKey in retainedKeys }.forEach(holder::removeState)
            }
            reconciledRouteState = true
        }
    }

    fun restoreRoute(snapshot: TvRouteSnapshot) {
        detailItemId = snapshot.detailItemId
        downloadDetailId = snapshot.downloadDetailId
        collectionItemId = snapshot.collectionItemId
        collectionTitle = snapshot.collectionTitle
        collectionOriginLibraryId = snapshot.collectionOriginLibraryId
        personItemId = snapshot.personItemId
        seriesItemId = snapshot.seriesItemId
        seasonItemId = snapshot.seasonItemId
        gridRow = snapshot.gridRow
        libraryParentId = snapshot.libraryParentId
        libraryTitle = snapshot.libraryTitle
        libraryCollectionType = snapshot.libraryCollectionType
        libraryFilterGenreId = snapshot.libraryFilterGenreId
        libraryFilterStudioId = snapshot.libraryFilterStudioId
        playerItemId = snapshot.playerItemId
        playerMediaSourceId = snapshot.playerMediaSourceId
        playerInitialAudioStreamIndex = snapshot.playerInitialAudioStreamIndex
        playerInitialSubtitleStreamIndex = snapshot.playerInitialSubtitleStreamIndex
        playerInitialSubtitleAssetId = snapshot.playerInitialSubtitleAssetId
        playerOfflineDownloadId = snapshot.playerOfflineDownloadId
        playerOfflineRestartFromBeginning = snapshot.playerOfflineRestartFromBeginning
        playerStartTicks = snapshot.playerStartTicks
        playerRouteKey = snapshot.playerRouteKey
        route = snapshot.route
    }

    fun isCurrentSession(): Boolean {
        val current = observeSessionStateUseCase?.invoke()?.value as? SessionState.LoggedIn ?: return false
        return current.boundaryEpoch == boundaryEpoch && current.session.accountIdentity() == session.accountIdentity()
    }

    fun finishExternalEntry() {
        if (account != null && isCurrentSession()) account.onExternalEntryFinished(deliveryGeneration)
    }

    fun removePresentationState(stateKey: String) {
        routeStateHolders.forEach { holder -> holder.removeState(stateKey) }
    }

    fun retireRoute(snapshot: TvRouteSnapshot) {
        // A reset retires the whole stack before advancing the presentation epoch.
        removePresentationState(snapshot.presentationStateKey(focusCoordinator.presentationEpoch))
        if (snapshot.route == TvRoute.Player.name) {
            playerQueues -= snapshot.routeEntryId
        }
    }

    fun clearRouteHistory() {
        routeHistory.entries.forEach(::retireRoute)
        routeHistory = routeHistory.clear()
    }

    fun popRoute(fallback: TvRoute = TvRoute.Home) {
        val popped = routeHistory.pop()
        if (popped == null) {
            if (demo?.previewItem != null) {
                demo.onExit()
                return
            }
            if (externalRoot && !ordinaryLaunch) {
                finishExternalEntry()
                return
            }
            retireRoute(currentRouteSnapshot())
            externalRoot = false
            focusCoordinator.resetTopLevel()
            playerOfflineDownloadId = null
            route = fallback.name
            return
        }
        retireRoute(currentRouteSnapshot())
        routeHistory = popped.history
        focusCoordinator.restoreParent(
            routeEntryId = popped.snapshot.routeEntryId,
            path = popped.snapshot.focusPath,
            memory = TvFocusMemoryState(popped.snapshot.focusMemoryEntries),
        )
        restoreRoute(popped.snapshot)
    }

    fun resetRoute(target: TvRoute) {
        retireRoute(currentRouteSnapshot())
        clearRouteHistory()
        externalRoot = false
        focusCoordinator.resetTopLevel()
        playerOfflineDownloadId = null
        route = target.name
    }

    fun pushCurrentRoute(): TvRouteEntryId {
        routeHistory = routeHistory.push(currentRouteSnapshot())
        return focusCoordinator.allocateChildEntry()
    }

    fun openPlayer(
        itemId: String,
        startTicks: Long,
        mediaSourceId: String?,
        initialAudioStreamIndex: Int? = null,
        initialSubtitleSelection: SubtitleSelectionIntent = SubtitleSelectionIntent.Unspecified,
        queue: List<String> = emptyList(),
        offlineDownloadId: DownloadId? = null,
        offlineRestartFromBeginning: Boolean = false,
    ) {
        if (account == null) return
        if (launcher != null && (!isCurrentSession() || (offlineDownloadId == null && !launcher.onlineAvailable()))) return
        val entryId = pushCurrentRoute()
        playerItemId = itemId
        playerStartTicks = startTicks
        playerMediaSourceId = mediaSourceId
        playerInitialAudioStreamIndex = initialAudioStreamIndex
        playerOfflineDownloadId = offlineDownloadId?.value
        playerOfflineRestartFromBeginning = offlineDownloadId != null && offlineRestartFromBeginning
        playerInitialSubtitleAssetId = (initialSubtitleSelection as? SubtitleSelectionIntent.LocalAsset)?.assetId
        playerInitialSubtitleStreamIndex =
            initialSubtitleSelection
                .takeUnless { it is SubtitleSelectionIntent.LocalAsset }
                ?.wireIndexOrNull()
        if (queue.isNotEmpty()) {
            val snapshot = if (queue is LibraryShuffleQueue) queue else queue.toList()
            playerQueues += entryId to snapshot
        }
        playerRouteKey += 1
        route = TvRoute.Player.name
    }

    fun openShuffledPlayer(
        origin: TvRouteEntryId,
        queue: List<String>,
    ) {
        if (focusCoordinator.activeRouteEntryId == origin && isCurrentSession()) {
            queue.firstOrNull()?.let { itemId -> openPlayer(itemId, 0L, null, queue = queue) }
        }
    }

    var contentAutofocusSuppressed by remember { mutableStateOf(false) }

    fun selectTopLevelRoute(
        target: TvRoute,
        origin: TvRailSelectionOrigin = TvRailSelectionOrigin.Content,
    ) {
        if (target == TvRoute.Downloads && !downloadsVisible) {
            return
        }
        val destinationChanged = route != target.name
        if (destinationChanged) {
            if (origin == TvRailSelectionOrigin.Content) {
                contentAutofocusSuppressed = false
            } else {
                contentAutofocusSuppressed = true
            }
        } else if (origin == TvRailSelectionOrigin.Rail) {
            contentAutofocusSuppressed = true
        } else {
            contentAutofocusSuppressed = false
        }
        if (destinationChanged) {
            resetRoute(target)
        } else {
            clearRouteHistory()
        }
    }

    LaunchedEffect(downloadsVisible, online, route) {
        if ((!online && !localLauncherRoute(route, playerOfflineDownloadId.toTvOfflineDownloadIdOrNull())) ||
            (!downloadsVisible && (route == TvRoute.Downloads.name || route == TvRoute.DownloadDetail.name))
        ) {
            resetRoute(TvRoute.Home)
        }
    }

    fun openTvItem(
        itemId: String,
        kind: MediaCardKind,
        title: String? = null,
        collectionType: LibraryCollectionType = LibraryCollectionType.Other,
    ) {
        if (launcher?.onlineAvailable?.invoke() == false) return
        when (kind) {
            MediaCardKind.Library -> {
                resetRoute(TvRoute.Library)
                libraryParentId = itemId
                libraryTitle = title
                libraryCollectionType = collectionType.name
                libraryFilterGenreId = null
                libraryFilterStudioId = null
            }
            MediaCardKind.Series -> {
                pushCurrentRoute()
                seriesItemId = itemId
                route = TvRoute.Series.name
            }
            MediaCardKind.Movie,
            MediaCardKind.Episode,
            MediaCardKind.Other,
            -> {
                pushCurrentRoute()
                detailItemId = itemId
                route = TvRoute.Detail.name
            }
        }
    }

    fun openTvItem(item: MediaCardUi) {
        openTvItem(
            itemId = item.id,
            kind = item.kind,
            title = item.title,
            collectionType = item.libraryCollectionType ?: LibraryCollectionType.Other,
        )
    }

    fun openNavigationLibrary(
        library: Library,
        origin: TvRailSelectionOrigin = TvRailSelectionOrigin.Content,
    ) {
        if (launcher?.onlineAvailable?.invoke() == false) return
        if (route != TvRoute.Library.name || libraryParentId != library.id) {
            if (origin == TvRailSelectionOrigin.Content) {
                contentAutofocusSuppressed = false
            } else {
                contentAutofocusSuppressed = true
            }
        } else if (origin == TvRailSelectionOrigin.Rail) {
            contentAutofocusSuppressed = true
        } else {
            contentAutofocusSuppressed = false
        }
        resetRoute(TvRoute.Library)
        libraryParentId = library.id
        libraryTitle = library.name
        libraryCollectionType = library.collectionType.name
        libraryFilterGenreId = null
        libraryFilterStudioId = null
    }

    if (launcher != null && account != null && route == TvRoute.Player.name) {
        // A real HOME intent disposes this route without invoking the player's Back action.
        DisposableEffect(Unit) {
            onDispose { if (route == TvRoute.Player.name) account.onPlaybackStopped() }
        }
    }

    if (account != null && online) {
        val getItemDetailUseCase = koinInject<GetItemDetailUseCase>()
        LaunchedEffect(pendingPlaybackLink, deliveryGeneration) {
            val link = pendingPlaybackLink
            if (link == null) {
                if (phaseGeneration == deliveryGeneration && externalPhase == TvExternalEntryPhase.Loading) {
                    finishExternalEntry()
                }
                return@LaunchedEffect
            }

            fun isCurrentDelivery(): Boolean = currentPlaybackLink === link && isCurrentSession() && account.isPlaybackLinkCurrent(link)

            if (!isCurrentDelivery()) return@LaunchedEffect
            if (route == TvRoute.Player.name) {
                if (account.onPlaybackLinkHandled(link)) {
                    externalPhase = TvExternalEntryPhase.None
                    mediaEntryLogger.i { "stage=playback-link event=rejected reason=player-active" }
                    account.onPlaybackLinkRejected(TvPlaybackLinkRejection.PlayerActive)
                }
                return@LaunchedEffect
            }

            phaseGeneration = deliveryGeneration
            externalPhase = TvExternalEntryPhase.Loading
            mediaEntryLogger.i { "stage=media-entry event=lookup-started" }
            val kindResult: Result<MediaKind> =
                try {
                    val detail = getItemDetailUseCase(link.itemId, includePlaybackFields = false).getOrThrow()
                    Result.success(detail.item.kind)
                } catch (cancelled: CancellationException) {
                    mediaEntryLogger.i { "stage=media-entry event=cancelled" }
                    throw cancelled
                } catch (failure: Exception) {
                    Result.failure(failure)
                }
            currentCoroutineContext().ensureActive()
            if (!isCurrentDelivery()) {
                mediaEntryLogger.i { "stage=media-entry event=discarded reason=stale-delivery" }
                return@LaunchedEffect
            }
            if (route == TvRoute.Player.name) {
                if (account.onPlaybackLinkHandled(link)) {
                    externalPhase = TvExternalEntryPhase.None
                    mediaEntryLogger.i { "stage=media-entry event=rejected reason=player-active" }
                    account.onPlaybackLinkRejected(TvPlaybackLinkRejection.PlayerActive)
                }
                return@LaunchedEffect
            }
            val mediaKind =
                kindResult.getOrElse { failure ->
                    if (account.onPlaybackLinkHandled(link)) {
                        externalPhase = TvExternalEntryPhase.Failure
                        mediaEntryLogger.i { "stage=media-entry event=failed exceptionType=${failure::class.simpleName}" }
                    }
                    return@LaunchedEffect
                }
            if (account.onPlaybackLinkHandled(link)) {
                val target = if (mediaKind == MediaKind.Series) TvRoute.Series else TvRoute.Detail
                if (target == TvRoute.Series) {
                    seriesItemId = link.itemId
                    seasonItemId = ""
                } else {
                    detailItemId = link.itemId
                }
                resetRoute(target)
                externalRoot = true
                externalPhase = TvExternalEntryPhase.None
                contentAutofocusSuppressed = false
                mediaEntryLogger.i { "stage=media-entry event=handed-off" }
            }
        }
    }

    fun openCollection(
        item: MediaCardUi,
        originLibraryId: String? = null,
    ) {
        if (launcher?.onlineAvailable?.invoke() == false) return
        pushCurrentRoute()
        collectionItemId = item.id
        collectionTitle = item.title
        collectionOriginLibraryId = originLibraryId
        route = TvRoute.Collection.name
    }

    fun openPerson(itemId: String) {
        if (launcher?.onlineAvailable?.invoke() == false) return
        pushCurrentRoute()
        personItemId = itemId
        route = TvRoute.Person.name
    }

    fun openFilteredLibrary(
        title: String,
        genreId: String? = null,
        studioId: String? = null,
        originLibraryId: String? = null,
        originCollectionType: LibraryCollectionType = LibraryCollectionType.Other,
    ) {
        if (launcher?.onlineAvailable?.invoke() == false) return
        pushCurrentRoute()
        libraryParentId = originLibraryId
        libraryTitle = title
        libraryCollectionType = originCollectionType.name
        libraryFilterGenreId = genreId
        libraryFilterStudioId = studioId
        route = TvRoute.FilteredLibrary.name
    }

    fun openDetailRelatedItem(item: MediaCardUi) {
        if (launcher?.onlineAvailable?.invoke() == false) return
        when (item.kind) {
            MediaCardKind.Movie,
            MediaCardKind.Episode,
            MediaCardKind.Other,
            -> {
                pushCurrentRoute()
                detailItemId = item.id
            }
            else -> openTvItem(item)
        }
    }

    val phase = externalPhase.takeIf { online && phaseGeneration == deliveryGeneration && !ordinaryLaunch } ?: TvExternalEntryPhase.None

    // Gate outside the animation/rail host so outgoing Home content and Back handlers are absent.
    if (account != null && online && route != TvRoute.Player.name && (pendingPlaybackLink != null || phase != TvExternalEntryPhase.None)) {
        Box(Modifier.fillMaxSize().background(LocalAppBackgroundBrush.current)) {
            if (pendingPlaybackLink != null || phase != TvExternalEntryPhase.Failure) {
                TvSpinner(modifier = Modifier.align(Alignment.Center))
            }
        }
        if (pendingPlaybackLink == null && phase == TvExternalEntryPhase.Failure) {
            TvSettingsDetailDialog(
                title = stringResource(R.string.tv_playback_link_details_title),
                detail = stringResource(R.string.tv_playback_link_details_message),
                onDismiss = { finishExternalEntry() },
            )
        }
        BackHandler {
            if (isCurrentSession()) {
                val link = pendingPlaybackLink
                if (link != null && account.onPlaybackLinkHandled(link)) {
                    phaseGeneration = deliveryGeneration
                    externalPhase = TvExternalEntryPhase.Loading
                }
                finishExternalEntry()
            }
        }
        return
    }

    // Use the actual route, outside AnimatedContent, so an outgoing Home cannot
    // mask a detail, player or external entry when the remote sends HOME.
    if (launcher != null && route == TvRoute.Home.name) {
        DisposableEffect(launcher.onHomeVisibilityChanged) {
            launcher.onHomeVisibilityChanged(true)
            onDispose { launcher.onHomeVisibilityChanged(false) }
        }
    }

    TvRoutePresentation(
        demo = demo,
        onOpenEpisode = { openTvItem(it, MediaCardKind.Episode) },
    ) {
        val guest = LocalDemoPresentation.current
        val openSettings = guest?.unavailable ?: { resetRoute(TvRoute.Settings) }

        // Remote PLAY starts the focused item at its resume point.
        fun playTvItemDirect(item: MediaCardUi) {
            if (guest != null) {
                guest.unavailable()
                return
            }
            val playable =
                item.kind == MediaCardKind.Movie ||
                    item.kind == MediaCardKind.Episode ||
                    item.kind == MediaCardKind.Other
            if (playable && item.supported) {
                openPlayer(
                    itemId = item.id,
                    startTicks = item.resumePositionTicks ?: 0L,
                    mediaSourceId = null,
                )
            }
        }

        var requestsVisited by remember(session.serverId, session.userId, boundaryEpoch) { mutableStateOf(false) }
        LaunchedEffect(route) { if (route == TvRoute.Requests.name) requestsVisited = true }
        val seerrViewModel =
            if (online && (requestsVisited || route == TvRoute.Requests.name)) {
                tvRouteViewModel(
                    viewModelStoreOwner = topLevelViewModelStoreOwner,
                    key = tvTopLevelViewModelKey(session, "requests-$boundaryEpoch"),
                    parameters = { parametersOf(session, boundaryEpoch) },
                    demo = { SeerrViewModel(it) },
                )
            } else {
                null
            }
        val activeRequestsViewModel = if (route == TvRoute.Requests.name) seerrViewModel else null
        val seerrDetailActive =
            activeRequestsViewModel?.let { vm ->
                val flow = remember(vm) { vm.state.map { it.detail != null }.distinctUntilChanged() }
                val active by flow.collectAsStateWithLifecycle(initialValue = vm.state.value.detail != null)
                active
            } ?: false
        val railEnabled =
            preview == null &&
                isTvRailRoute(route, downloadsVisible) &&
                !(route == TvRoute.Requests.name && seerrDetailActive)
        val selectedRailDestination = selectedTvRailDestination(route, downloadsVisible)
        val selectedRailLibraryId = libraryParentId.takeIf { route == TvRoute.Library.name }
        val selectedRailTarget =
            selectedRailLibraryId
                ?.let { libraryId -> TvRailTarget.Library(libraryId) }
                ?: selectedRailDestination?.toRailTarget()
        val selectedRailLibraryLoaded =
            selectedRailLibraryId != null && navigationLibraries.any { library -> library.id == selectedRailLibraryId }
        if (launcher != null && online && selectedRailLibraryId != null && loadedLibraries != null && !selectedRailLibraryLoaded) {
            // A successful reload can retire a restored destination. A failed load is not evidence of removal.
            LaunchedEffect(selectedRailLibraryId) { selectTopLevelRoute(TvRoute.Home) }
        }
        val railSelectedTabRequester = launcher?.railRequester ?: remember { FocusRequester() }
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        var railHasFocus by remember { mutableStateOf(false) }
        val activeContentRegistrationKey =
            route
                .takeIf {
                    isTvRailRoute(
                        it,
                        downloadsVisible,
                    )
                }?.let { "$it:${focusCoordinator.activeRouteEntryId.value}" }
                .orEmpty()
        val railInputGenerationState = remember { mutableStateOf(0L) }
        var railInputGeneration by railInputGenerationState
        var focusedRailTarget by remember { mutableStateOf<TvRailTarget?>(null) }
        var pendingRailEntry by remember { mutableStateOf<Pair<String, Long>?>(null) }

        fun cancelRailEntry() {
            railInputGeneration++
            pendingRailEntry = null
        }
        var contentRightFocusRegistrationKey by remember { mutableStateOf("") }
        var contentRightFocusRequester by remember { mutableStateOf<FocusRequester?>(null) }
        var contentRightFocusActionRegistrationKey by remember { mutableStateOf("") }
        var contentRightFocusAction by remember { mutableStateOf<(() -> Boolean)?>(null) }
        val activeContentRightFocusRequester =
            contentRightFocusRequester.takeIf {
                contentRightFocusRegistrationKey == activeContentRegistrationKey
            }
        val activeContentRightFocusAction =
            contentRightFocusAction.takeIf {
                contentRightFocusActionRegistrationKey == activeContentRegistrationKey
            }

        LaunchedEffect(railEnabled) {
            if (!railEnabled) {
                railHasFocus = false
                drawerState.setValue(DrawerValue.Closed)
                contentRightFocusRegistrationKey = ""
                contentRightFocusRequester = null
                contentRightFocusActionRegistrationKey = ""
                contentRightFocusAction = null
                contentAutofocusSuppressed = false
            }
        }

        fun requestRailFocus(): Boolean {
            if (!railEnabled) {
                return false
            }
            drawerState.setValue(DrawerValue.Open)
            return railSelectedTabRequester.requestFocusSafely()
        }

        fun availableToLauncher(target: TvRailTarget): Boolean =
            launcher?.onlineAvailable?.invoke() != false ||
                target == TvRailTarget.Home ||
                target == TvRailTarget.Downloads ||
                target == TvRailTarget.Settings

        fun selectRailTarget(target: TvRailTarget) {
            if (!availableToLauncher(target)) return
            if (target == TvRailTarget.Downloads && !downloadsVisible) {
                return
            }
            val focusOnlyFallback =
                route == TvRoute.Library.name &&
                    !selectedRailLibraryLoaded &&
                    target == TvRailTarget.Home
            if (target == selectedRailTarget) {
                return
            }
            if (focusOnlyFallback) {
                return
            }
            when (target) {
                TvRailTarget.Find -> selectTopLevelRoute(TvRoute.Find, TvRailSelectionOrigin.Rail)
                TvRailTarget.Discover -> selectTopLevelRoute(TvRoute.Discover, TvRailSelectionOrigin.Rail)
                TvRailTarget.Requests -> selectTopLevelRoute(TvRoute.Requests, TvRailSelectionOrigin.Rail)
                TvRailTarget.Favorites -> selectTopLevelRoute(TvRoute.Favorites, TvRailSelectionOrigin.Rail)
                TvRailTarget.Home -> selectTopLevelRoute(TvRoute.Home, TvRailSelectionOrigin.Rail)
                TvRailTarget.Downloads -> selectTopLevelRoute(TvRoute.Downloads, TvRailSelectionOrigin.Rail)
                TvRailTarget.Settings -> selectTopLevelRoute(TvRoute.Settings, TvRailSelectionOrigin.Rail)
                is TvRailTarget.Library ->
                    navigationLibraries
                        .firstOrNull { library -> library.id == target.id }
                        ?.let { library -> openNavigationLibrary(library, TvRailSelectionOrigin.Rail) }
            }
        }

        fun enterContent(target: TvRailTarget): Boolean {
            cancelRailEntry()
            if (!availableToLauncher(target)) return false
            selectRailTarget(target)
            val allowed =
                when (target) {
                    TvRailTarget.Downloads -> downloadsVisible
                    is TvRailTarget.Library -> navigationLibraries.any { it.id == target.id }
                    TvRailTarget.Home -> !(route == TvRoute.Library.name && !selectedRailLibraryLoaded)
                    else -> true
                }
            if (allowed) {
                pendingRailEntry = "$route:${focusCoordinator.activeRouteEntryId.value}" to railInputGeneration
            }
            return true
        }

        val hostedRailEnabledState = rememberUpdatedState(true)
        val hostedRailVisibleState = rememberUpdatedState(railEnabled)
        val hostedRailHasFocusState = rememberUpdatedState(railEnabled && railHasFocus)
        val hostedRailAutofocusSuppressedState = rememberUpdatedState(contentAutofocusSuppressed)
        val hostedRailRegistrationKeyState = rememberUpdatedState(activeContentRegistrationKey)
        val hostedRailRequestFocusState = rememberUpdatedState<() -> Boolean>({ requestRailFocus() })
        val hostedRailSetRequesterState =
            rememberUpdatedState<(String, FocusRequester?) -> Unit> { registrationKey, requester ->
                if (registrationKey == activeContentRegistrationKey) {
                    contentRightFocusRegistrationKey = registrationKey
                    contentRightFocusRequester = requester
                }
            }
        val hostedRailSetActionState =
            rememberUpdatedState<(String, (() -> Boolean)?) -> Unit> { registrationKey, action ->
                if (registrationKey == activeContentRegistrationKey) {
                    contentRightFocusActionRegistrationKey = registrationKey
                    contentRightFocusAction = action
                }
            }
        val hostedRailController =
            remember {
                TvHostedRailController(
                    inputGenerationState = railInputGenerationState,
                    enabledState = hostedRailEnabledState,
                    visibleState = hostedRailVisibleState,
                    railHasFocusState = hostedRailHasFocusState,
                    contentAutofocusSuppressedState = hostedRailAutofocusSuppressedState,
                    contentRegistrationKeyState = hostedRailRegistrationKeyState,
                    requestRailFocusState = hostedRailRequestFocusState,
                    setContentRightFocusRequesterState = hostedRailSetRequesterState,
                    setContentRightFocusActionState = hostedRailSetActionState,
                )
            }

        CompositionLocalProvider(
            LocalDownloadArtworkLoader provides if (online) null else rememberLocalDownloadArtworkLoader(),
            LocalTvHostedRailController provides hostedRailController,
            LocalTvFocusCoordinator provides focusCoordinator,
            LocalDetailInteractionMode provides DetailInteractionMode.Dpad,
        ) {
            // Hoisted so the rail underlay can read settle state in draw. Keyed
            // by railEnabled to keep the lifetime of routeContent's two call sites.
            val routeTransition =
                key(railEnabled) {
                    val entryId = focusCoordinator.activeRouteEntryId
                    updateTransition(
                        targetState =
                            TvRouteRenderKey(
                                route = route,
                                entryId = entryId,
                                presentationEpoch = focusCoordinator.presentationEpoch,
                                detailItemId = detailItemId.takeIf { route == TvRoute.Detail.name }.orEmpty(),
                                downloadDetailId = downloadDetailId.takeIf { route == TvRoute.DownloadDetail.name }.orEmpty(),
                                seriesItemId = seriesItemId.takeIf { route.isTvSeriesSeasonRoute() }.orEmpty(),
                                seasonItemId = seasonItemId.takeIf { route == TvRoute.Season.name }.orEmpty(),
                                personItemId = personItemId.takeIf { route == TvRoute.Person.name }.orEmpty(),
                                gridRow = if (route == TvRoute.Grid.name) gridRow else "",
                                library =
                                    when (route) {
                                        TvRoute.Library.name,
                                        TvRoute.FilteredLibrary.name,
                                        TvRoute.Favorites.name,
                                        ->
                                            TvLibraryRoutePayload(
                                                parentId = libraryParentId,
                                                title = libraryTitle,
                                                collectionType = libraryCollectionType,
                                                filterGenreId = libraryFilterGenreId,
                                                filterStudioId = libraryFilterStudioId,
                                            )
                                        else -> null
                                    },
                                collection =
                                    if (route == TvRoute.Collection.name) {
                                        TvCollectionRoutePayload(collectionItemId, collectionTitle)
                                    } else {
                                        null
                                    },
                                player =
                                    if (route == TvRoute.Player.name) {
                                        TvPlayerRoutePayload(
                                            itemId = playerItemId,
                                            options =
                                                PlayerLaunchOptions(
                                                    startPositionTicks = playerStartTicks,
                                                    mediaSourceId = playerMediaSourceId,
                                                    initialAudioStreamIndex = playerInitialAudioStreamIndex,
                                                    initialSubtitleSelection =
                                                        playerInitialSubtitleAssetId
                                                            ?.let(SubtitleSelectionIntent::LocalAsset)
                                                            ?: SubtitleSelectionIntent.fromWireIndex(playerInitialSubtitleStreamIndex),
                                                    queue = playerQueues[entryId].orEmpty(),
                                                    offlineDownloadId = playerOfflineDownloadId.toTvOfflineDownloadIdOrNull(),
                                                    offlineRestartFromBeginning = playerOfflineRestartFromBeginning,
                                                ),
                                        )
                                    } else {
                                        null
                                    },
                            ),
                        label = "tv-route",
                    )
                }
            pendingRailEntry?.let { pending ->
                LaunchedEffect(
                    pending,
                    routeTransition.currentState,
                    routeTransition.targetState,
                    routeTransition.isRunning,
                    activeContentRegistrationKey,
                    activeContentRightFocusAction,
                    activeContentRightFocusRequester,
                    railHasFocus,
                    railEnabled,
                    focusCoordinator.focusTrapActive,
                ) {
                    if (pendingRailEntry != pending) return@LaunchedEffect
                    if (!railEnabled ||
                        !railHasFocus ||
                        focusCoordinator.focusTrapActive ||
                        pending.second != railInputGeneration ||
                        pending.first != activeContentRegistrationKey
                    ) {
                        pendingRailEntry = null
                        return@LaunchedEffect
                    }
                    if (routeTransition.isRunning ||
                        routeTransition.currentState != routeTransition.targetState ||
                        "${routeTransition.targetState.route}:${routeTransition.targetState.entryId.value}" != pending.first
                    ) {
                        return@LaunchedEffect
                    }
                    val action = activeContentRightFocusAction
                    val requester = activeContentRightFocusRequester
                    if (action == null && requester == null) return@LaunchedEffect
                    requestTvFocusWithRetry {
                        if (pendingRailEntry != pending ||
                            railInputGeneration != pending.second ||
                            !railHasFocus ||
                            focusCoordinator.focusTrapActive ||
                            activeContentRegistrationKey != pending.first
                        ) {
                            true
                        } else {
                            val accepted = action?.invoke() ?: requester?.requestFocusSafely() ?: false
                            if (accepted) {
                                pendingRailEntry = null
                                contentAutofocusSuppressed = false
                            }
                            accepted
                        }
                    }
                }
            }
            val routeContent: @Composable () -> Unit = {
                focusCoordinator.pendingRestore?.let { restore ->
                    LaunchedEffect(routeTransition.targetState, routeTransition.isRunning, restore.token) {
                        if (focusCoordinator.pendingRestore?.token == restore.token &&
                            restore.routeEntryId == routeTransition.targetState.entryId
                        ) {
                            focusCoordinator.updateRestoreStatus(
                                if (routeTransition.isRunning) {
                                    com.jellyscope.tv.ui.focus.TvFocusRestoreStatus.PendingTransition
                                } else {
                                    com.jellyscope.tv.ui.focus.TvFocusRestoreStatus.PendingGroup
                                },
                            )
                        }
                    }
                }
                routeTransition.AnimatedContent(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && !focusCoordinator.focusTrapActive) cancelRailEntry()
                                focusCoordinator.cancelForUserInput(
                                    event,
                                    // Modal-trapped keys do not cancel pending restore.
                                    interactive = !routeTransition.isRunning && !focusCoordinator.focusTrapActive,
                                )
                                false
                            },
                    transitionSpec = { tvRouteTransitionSpec() },
                    contentKey = { key -> key.contentIdentity() },
                ) { renderKey ->
                    val animatedRoute = renderKey.route
                    val presentationStateKey = renderKey.presentationStateKey()
                    // An outgoing provider can mount during a transition after its entry is retired.
                    // Remove the key after registration so that disposal cannot save it again.
                    SideEffect {
                        if (!routeHistory.retainsEntry(renderKey.entryId, focusCoordinator.activeRouteEntryId)) {
                            removePresentationState(presentationStateKey)
                        }
                    }
                    val entryDetailFocusBridge =
                        remember(focusCoordinator, renderKey.entryId) {
                            TvRouteEntryDetailFocusBridge(focusCoordinator, renderKey.entryId)
                        }
                    val renderedRailController =
                        remember(hostedRailController, renderKey.route, renderKey.entryId) {
                            hostedRailController.forRenderedEntry("${renderKey.route}:${renderKey.entryId.value}")
                        }
                    CompositionLocalProvider(
                        LocalDetailFocusBridge provides entryDetailFocusBridge,
                        LocalTvHostedRailController provides renderedRailController,
                    ) {
                        when {
                            !online && !localLauncherRoute(animatedRoute, renderKey.player?.options?.offlineDownloadId) -> Unit
                            !online && animatedRoute == TvRoute.Home.name && launcher != null ->
                                TvLauncherContent(launcher.apps) {
                                    drawerAmbientPresentation =
                                        it
                                }
                            !downloadsVisible &&
                                launcher != null &&
                                (animatedRoute == TvRoute.Downloads.name || animatedRoute == TvRoute.DownloadDetail.name) -> Unit
                            animatedRoute.isTvSeriesSeasonRoute() -> {
                                val showingSeason = animatedRoute == TvRoute.Season.name
                                BackHandler {
                                    popRoute()
                                }
                                TvRouteScope(key = "series-${renderKey.seriesItemId}") {
                                    TvSeriesSeasonAdapter(
                                        showingSeason = showingSeason,
                                        session = session,
                                        seriesId = renderKey.seriesItemId,
                                        initialSeasonId = renderKey.seasonItemId,
                                        onBackFromSeries = { popRoute() },
                                        onBackFromSeason = { popRoute() },
                                        onPlayFromSeries = {
                                            itemId,
                                            startTicks,
                                            mediaSourceId,
                                            audioStreamIndex,
                                            subtitleSelection,
                                            queue,
                                            ->
                                            openPlayer(
                                                itemId = itemId,
                                                startTicks = startTicks,
                                                mediaSourceId = mediaSourceId,
                                                initialAudioStreamIndex = audioStreamIndex,
                                                initialSubtitleSelection = subtitleSelection,
                                                queue = queue,
                                            )
                                        },
                                        onPlayFromSeason = {
                                            itemId,
                                            startTicks,
                                            mediaSourceId,
                                            audioStreamIndex,
                                            subtitleSelection,
                                            queue,
                                            ->
                                            openPlayer(
                                                itemId = itemId,
                                                startTicks = startTicks,
                                                mediaSourceId = mediaSourceId,
                                                initialAudioStreamIndex = audioStreamIndex,
                                                initialSubtitleSelection = subtitleSelection,
                                                queue = queue,
                                            )
                                        },
                                        onSeasonSelected = { selectedSeasonId ->
                                            seasonItemId = selectedSeasonId
                                            pushCurrentRoute()
                                            route = TvRoute.Season.name
                                        },
                                        onSeasonTabSelected = { selectedSeasonId -> seasonItemId = selectedSeasonId },
                                        onRelatedItemSelected = { item -> openTvItem(item) },
                                        onPlayRelatedDirect = { item -> playTvItemDirect(item) },
                                        onPersonSelected = { selectedPersonId -> openPerson(selectedPersonId) },
                                        viewModelStoreOwner = seriesStore.renderedOwner(renderKey.seriesItemId),
                                    )
                                }
                            }
                            animatedRoute == TvRoute.Detail.name -> {
                                val renderedItemId = renderKey.detailItemId
                                BackHandler { popRoute() }
                                TvRouteScope(key = "detail-${renderKey.entryId.value}-$renderedItemId") {
                                    TvDetailAdapter(
                                        session = session,
                                        itemId = renderedItemId,
                                        onBack = { popRoute() },
                                        onPlay = { itemId, startTicks, mediaSourceId, audioStreamIndex, subtitleSelection ->
                                            openPlayer(
                                                itemId = itemId,
                                                startTicks = startTicks,
                                                mediaSourceId = mediaSourceId,
                                                initialAudioStreamIndex = audioStreamIndex,
                                                initialSubtitleSelection = subtitleSelection,
                                            )
                                        },
                                        onPlayWithSubtitleIntent = {
                                            itemId,
                                            startTicks,
                                            mediaSourceId,
                                            audioStreamIndex,
                                            subtitleSelection,
                                            ->
                                            openPlayer(
                                                itemId = itemId,
                                                startTicks = startTicks,
                                                mediaSourceId = mediaSourceId,
                                                initialAudioStreamIndex = audioStreamIndex,
                                                initialSubtitleSelection = subtitleSelection,
                                            )
                                        },
                                        onRelatedItemSelected = { item -> openDetailRelatedItem(item) },
                                        onPlayRelatedDirect = { item -> playTvItemDirect(item) },
                                        onPersonSelected = { selectedPersonId -> openPerson(selectedPersonId) },
                                        onOpenDownloads = guest?.unavailable ?: { resetRoute(TvRoute.Downloads) },
                                        onPlayOffline = { record ->
                                            openPlayer(
                                                itemId = record.businessKey.itemId,
                                                startTicks = 0L,
                                                mediaSourceId = record.businessKey.mediaSourceId,
                                                offlineDownloadId = record.downloadId,
                                            )
                                        },
                                        entryId = renderKey.entryId,
                                        viewModelStoreOwner = detailEntryStore.renderedOwner(renderKey.entryId),
                                    )
                                }
                            }
                            animatedRoute == TvRoute.Grid.name -> {
                                BackHandler { popRoute() }
                                val row =
                                    HomeRow.entries.firstOrNull { value -> value.name == renderKey.gridRow }
                                        ?: HomeRow.ContinueWatching
                                gridStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvGridScreen(
                                        session = session,
                                        row = row,
                                        onBack = { popRoute() },
                                        onHomeSelected = { resetRoute(TvRoute.Home) },
                                        onFindSelected = { resetRoute(TvRoute.Find) },
                                        onDiscoverSelected = { resetRoute(TvRoute.Discover) },
                                        onFavoritesSelected = { resetRoute(TvRoute.Favorites) },
                                        onSettingsSelected = openSettings,
                                        onItemSelected = { item -> openTvItem(item) },
                                        onItemPlayDirect = { item -> playTvItemDirect(item) },
                                        onShuffle = { queue -> openShuffledPlayer(renderKey.entryId, queue) },
                                        viewModel =
                                            tvRouteViewModel(
                                                viewModelStoreOwner = topLevelViewModelStoreOwner,
                                                key = tvTopLevelViewModelKey(session, "grid-${row.name}"),
                                                parameters = { parametersOf(session, row) },
                                                demo = { GridViewModel(it, row) },
                                            ),
                                    )
                                }
                            }
                            animatedRoute == TvRoute.Library.name && renderKey.library != null -> {
                                val library = renderKey.library
                                val key = "library-${library.parentId.orEmpty()}"
                                val currentLibraryType =
                                    LibraryCollectionType.entries.firstOrNull { type -> type.name == library.collectionType }
                                        ?: LibraryCollectionType.Other
                                val libraryHubViewModel =
                                    library.parentId?.let { parentId ->
                                        tvRouteViewModel(
                                            viewModelStoreOwner = topLevelViewModelStoreOwner,
                                            key = tvTopLevelViewModelKey(session, "hub-$key"),
                                            parameters = { parametersOf(session, parentId, currentLibraryType) },
                                            demo = { LibraryHubViewModel(it, parentId, currentLibraryType) },
                                        )
                                    }
                                libraryStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvRouteScope(key = key) {
                                        TvLibraryScreen(
                                            session = session,
                                            parentId = null,
                                            title = library.title,
                                            onBack = { resetRoute(TvRoute.Home) },
                                            onItemSelected = { item -> openTvItem(item) },
                                            onItemPlayDirect = { item -> playTvItemDirect(item) },
                                            onShuffleQueue = { queue -> openShuffledPlayer(renderKey.entryId, queue) },
                                            collectionType = currentLibraryType,
                                            hubViewModel = libraryHubViewModel,
                                            onAmbientPresentationChanged = { presentation ->
                                                drawerAmbientPresentation = presentation
                                            },
                                            viewModelKey = key,
                                            viewModel =
                                                tvRouteViewModel(
                                                    viewModelStoreOwner = topLevelViewModelStoreOwner,
                                                    key = tvTopLevelViewModelKey(session, key),
                                                    parameters = { parametersOf(session, library.parentId, currentLibraryType) },
                                                    demo = { LibraryBrowseViewModel(it, library.parentId, currentLibraryType) },
                                                ),
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.Requests.name -> {
                                requestsStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvRouteScope(key = "requests") {
                                        TvSeerrScreen(
                                            viewModel = requireNotNull(seerrViewModel),
                                            session = session,
                                            onBack = { requestRailFocus() },
                                            onOpenLibrary = { item ->
                                                when (item.kind) {
                                                    MediaKind.Series -> openTvItem(item.itemId, MediaCardKind.Series)
                                                    MediaKind.Movie -> openTvItem(item.itemId, MediaCardKind.Movie)
                                                    else -> Unit
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.Find.name -> {
                                findStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvRouteScope(key = "find") {
                                        TvFindScreen(
                                            session = session,
                                            onBack = { resetRoute(TvRoute.Home) },
                                            onItemSelected = { item -> openTvItem(item) },
                                            onItemPlayDirect = { item -> playTvItemDirect(item) },
                                            viewModel =
                                                tvRouteViewModel(
                                                    viewModelStoreOwner = topLevelViewModelStoreOwner,
                                                    key = tvTopLevelViewModelKey(session, "find"),
                                                    parameters = { parametersOf(session) },
                                                    demo = { FindViewModel(it) },
                                                ),
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.Favorites.name -> {
                                val favoritesFilters =
                                    LibraryFilterSelection(itemFilters = listOf(LibraryItemFilter.Favorite))
                                libraryStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvRouteScope(key = "favorites") {
                                        TvLibraryScreen(
                                            session = session,
                                            parentId = renderKey.library?.parentId,
                                            title = stringResource(R.string.tv_favorites),
                                            initialFilters = favoritesFilters,
                                            viewModelKey = "library-favorites",
                                            onBack = { resetRoute(TvRoute.Home) },
                                            onItemSelected = { item -> openTvItem(item) },
                                            onItemPlayDirect = { item -> playTvItemDirect(item) },
                                            onShuffleQueue = {},
                                            collectionType = LibraryCollectionType.Other,
                                            viewModel =
                                                tvRouteViewModel(
                                                    viewModelStoreOwner = topLevelViewModelStoreOwner,
                                                    key = tvTopLevelViewModelKey(session, "library-favorites"),
                                                    parameters = {
                                                        parametersOf(session, null, LibraryCollectionType.Other, favoritesFilters)
                                                    },
                                                    demo = {
                                                        LibraryBrowseViewModel(it, null, LibraryCollectionType.Other, favoritesFilters)
                                                    },
                                                ),
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.Downloads.name && downloadsVisible -> {
                                downloadsStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvRouteScope(key = "downloads") {
                                        TvDownloadsScreen(
                                            completedOnly = completedOnly,
                                            session = session,
                                            onBack = { resetRoute(TvRoute.Home) },
                                            onOpenDownloadDetail = { downloadId ->
                                                pushCurrentRoute()
                                                downloadDetailId = downloadId.value
                                                route = TvRoute.DownloadDetail.name
                                            },
                                            viewModel =
                                                koinViewModel<DownloadsViewModel>(
                                                    viewModelStoreOwner = topLevelViewModelStoreOwner,
                                                    key = tvTopLevelViewModelKey(session, "downloads"),
                                                    parameters = { parametersOf(session, DownloadUsageScope.ResumedList) },
                                                ),
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.DownloadDetail.name && downloadsVisible -> {
                                val downloadId = renderKey.downloadDetailId.toTvOfflineDownloadIdOrNull()
                                if (downloadId == null) {
                                    LaunchedEffect(renderKey) { popRoute(TvRoute.Downloads) }
                                } else {
                                    TvRouteScope(key = "download-detail-${renderKey.entryId.value}") {
                                        TvDownloadDetailScreen(
                                            completedOnly = completedOnly,
                                            session = session,
                                            downloadId = downloadId,
                                            onBack = { popRoute(TvRoute.Downloads) },
                                            onPlayOffline = { record, restart ->
                                                openPlayer(
                                                    itemId = record.businessKey.itemId,
                                                    startTicks = 0L,
                                                    mediaSourceId = record.businessKey.mediaSourceId,
                                                    offlineDownloadId = record.downloadId,
                                                    offlineRestartFromBeginning = restart,
                                                )
                                            },
                                            viewModel =
                                                koinViewModel<DownloadsViewModel>(
                                                    viewModelStoreOwner = topLevelViewModelStoreOwner,
                                                    key = tvTopLevelViewModelKey(session, "downloads"),
                                                    parameters = { parametersOf(session, DownloadUsageScope.ResumedList) },
                                                ),
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.Player.name && renderKey.player != null && account != null -> {
                                val player = renderKey.player
                                val options = player.options
                                TvRouteScope(key = "player-${renderKey.entryId.value}") {
                                    TvPlayerScreen(
                                        session = session,
                                        itemId = player.itemId,
                                        startPositionTicks = options.startPositionTicks,
                                        mediaSourceId = options.mediaSourceId,
                                        initialAudioStreamIndex = options.initialAudioStreamIndex,
                                        initialSubtitleSelection = options.initialSubtitleSelection,
                                        queue = options.queue,
                                        offlineDownloadId = options.offlineDownloadId,
                                        offlineRestartFromBeginning = options.offlineRestartFromBeginning,
                                        onBack = {
                                            if (focusCoordinator.activeRouteEntryId == renderKey.entryId) {
                                                account.onPlaybackStopped()
                                                popRoute()
                                            }
                                        },
                                        onOpenPlaybackSettings = {
                                            if (focusCoordinator.activeRouteEntryId == renderKey.entryId) {
                                                account.onPlaybackStopped()
                                                resetRoute(TvRoute.Settings)
                                            }
                                        },
                                    )
                                }
                            }
                            animatedRoute == TvRoute.Discover.name -> {
                                discoverStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvRouteScope(key = "discover") {
                                        TvDiscoverScreen(
                                            session = session,
                                            onBack = {},
                                            onGenreSelected = { genre ->
                                                openFilteredLibrary(
                                                    title = genre.name,
                                                    genreId = genre.id ?: genre.name,
                                                )
                                            },
                                            onStudioSelected = { studio ->
                                                openFilteredLibrary(
                                                    title = studio.name,
                                                    studioId = studio.id ?: studio.name,
                                                )
                                            },
                                            onCollectionSelected = { item -> openCollection(item) },
                                            onItemSelected = { item -> openTvItem(item) },
                                            onItemPlayDirect = { item -> playTvItemDirect(item) },
                                            viewModel =
                                                tvRouteViewModel(
                                                    viewModelStoreOwner = topLevelViewModelStoreOwner,
                                                    key = tvTopLevelViewModelKey(session, "discover"),
                                                    parameters = { parametersOf(session, null) },
                                                    demo = { DiscoverViewModel(it) },
                                                ),
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.FilteredLibrary.name && renderKey.library != null -> {
                                val library = renderKey.library
                                BackHandler { popRoute(TvRoute.Discover) }
                                val filters =
                                    LibraryFilterSelection(
                                        genreIds = library.filterGenreId?.let { genreId -> listOf(genreId) }.orEmpty(),
                                        studioIds = library.filterStudioId?.let { studioId -> listOf(studioId) }.orEmpty(),
                                    )
                                val key = "library-filter-${library.filterGenreId.orEmpty()}-${library.filterStudioId.orEmpty()}"
                                libraryStateHolder.SaveableStateProvider(presentationStateKey) {
                                    CompositionLocalProvider(
                                        LocalViewModelStoreOwner provides filteredLibraryStore.renderedOwner(renderKey.entryId),
                                    ) {
                                        TvLibraryScreen(
                                            session = session,
                                            parentId = library.parentId,
                                            title = library.title,
                                            initialFilters = filters,
                                            viewModelKey = key,
                                            onBack = { popRoute(TvRoute.Discover) },
                                            onItemSelected = { item -> openTvItem(item) },
                                            onItemPlayDirect = { item -> playTvItemDirect(item) },
                                            onShuffleQueue = {},
                                            collectionType =
                                                LibraryCollectionType.entries.firstOrNull { type -> type.name == library.collectionType }
                                                    ?: LibraryCollectionType.Other,
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.Collection.name && renderKey.collection != null -> {
                                val collection = renderKey.collection
                                BackHandler { popRoute(TvRoute.Discover) }
                                gridStateHolder.SaveableStateProvider(presentationStateKey) {
                                    TvRouteScope(key = "collection-${collection.itemId}") {
                                        TvCollectionScreen(
                                            session = session,
                                            collectionId = collection.itemId,
                                            title = collection.title,
                                            onBack = { popRoute(TvRoute.Discover) },
                                            onHomeSelected = { resetRoute(TvRoute.Home) },
                                            onFindSelected = { resetRoute(TvRoute.Find) },
                                            onFavoritesSelected = { resetRoute(TvRoute.Favorites) },
                                            onSettingsSelected = openSettings,
                                            onItemSelected = { item -> openTvItem(item) },
                                            onItemPlayDirect = { item -> playTvItemDirect(item) },
                                        )
                                    }
                                }
                            }
                            animatedRoute == TvRoute.Person.name -> {
                                BackHandler { popRoute(TvRoute.Discover) }
                                TvRouteScope(key = "person-${renderKey.personItemId}") {
                                    TvPersonScreen(
                                        session = session,
                                        personId = renderKey.personItemId,
                                        onBack = { popRoute(TvRoute.Discover) },
                                        onHomeSelected = { resetRoute(TvRoute.Home) },
                                        onFindSelected = { resetRoute(TvRoute.Find) },
                                        onFavoritesSelected = { resetRoute(TvRoute.Favorites) },
                                        onSettingsSelected = openSettings,
                                        onItemSelected = { item -> openTvItem(item) },
                                        onItemPlayDirect = { item -> playTvItemDirect(item) },
                                    )
                                }
                            }
                            animatedRoute == TvRoute.Settings.name && account != null -> {
                                TvRouteScope(key = "settings") {
                                    TvSettingsScreen(
                                        session = session,
                                        onLogoutComplete = { resetRoute(TvRoute.Home) },
                                        launcherSettings = launcher?.launcherSettings?.invoke().orEmpty(),
                                        returnToSignIn = launcher?.returnToSignIn == true,
                                        onlineAvailable = launcher?.onlineAvailable,
                                    )
                                }
                            }
                            else -> {
                                // Home owns full-bleed background and saveable row state.
                                homeStateHolder.SaveableStateProvider(presentationStateKey) {
                                    val pendingHomeRestore =
                                        focusCoordinator.readyRestore
                                            ?.takeIf { restore -> restore.routeEntryId == renderKey.entryId }
                                            ?.takeIf { restore -> restore.path.scopes.firstOrNull() == "home" }
                                    val entryHomePath =
                                        remember(
                                            renderKey.entryId,
                                            renderKey.presentationEpoch,
                                            pendingHomeRestore?.token,
                                        ) {
                                            pendingHomeRestore?.path
                                                ?: Snapshot.withoutReadObservation {
                                                    focusCoordinator.activePath
                                                        ?.takeIf {
                                                            focusCoordinator.activeRouteEntryId == renderKey.entryId
                                                        }?.takeIf { path -> path.scopes.firstOrNull() == "home" }
                                                }
                                        }
                                    val pendingHomeRow =
                                        entryHomePath
                                            ?.scopes
                                            ?.firstOrNull { scope -> scope.startsWith("row:") }
                                            ?.removePrefix("row:")
                                    val homeViewModel =
                                        tvRouteViewModel(
                                            viewModelStoreOwner = topLevelViewModelStoreOwner,
                                            key = tvTopLevelViewModelKey(session, "home"),
                                            parameters = { parametersOf(session) },
                                            demo = { HomeViewModel(it) },
                                        )
                                    TvHomeScreen(
                                        appsRow = launcher?.apps,
                                        refreshOnResume = launcher?.refreshHomeOnResume,
                                        session = session,
                                        restoredFocusItemId =
                                            entryHomePath
                                                ?.targetKey
                                                ?.takeIf {
                                                    entryHomePath.targetKind ==
                                                        com.jellyscope.tv.ui.focus.TvFocusTargetKind.Item
                                                }?.removePrefix("item:"),
                                        restoredFocusRow = pendingHomeRow,
                                        restoredFocusIndex = entryHomePath?.fallbackIndex ?: 0,
                                        restoredFocusViewAll =
                                            entryHomePath?.targetKind ==
                                                com.jellyscope.tv.ui.focus.TvFocusTargetKind.ViewAll,
                                        onViewAllSelected = { row ->
                                            if (launcher?.onlineAvailable?.invoke() != false) {
                                                pushCurrentRoute()
                                                gridRow = row.name
                                                route = TvRoute.Grid.name
                                            }
                                        },
                                        onItemSelected = { item ->
                                            if (item.supported) {
                                                openTvItem(item)
                                            }
                                        },
                                        onItemPlayDirect = { item ->
                                            playTvItemDirect(item)
                                        },
                                        onAmbientPresentationChanged = { presentation ->
                                            drawerAmbientPresentation = presentation
                                        },
                                        viewModel = homeViewModel,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (railEnabled) {
                TvNavigationDrawer(
                    drawerState = drawerState,
                    selected = selectedRailTarget,
                    onSelect = ::selectRailTarget,
                    userName = session.userName,
                    mediaAvailable = online,
                    downloadsVisible = downloadsVisible,
                    onExitDemo = demo?.onExit,
                    onDrawerBack =
                        if (launcher != null && selectedRailTarget == TvRailTarget.Home) {
                            {
                                enterContent(TvRailTarget.Home)
                                Unit
                            }
                        } else {
                            launcher?.onDrawerBack
                        },
                    modifier = Modifier.fillMaxSize(),
                    libraries = navigationLibraries,
                    onFocusStateChanged = { hasFocus ->
                        railHasFocus = hasFocus
                        if (!hasFocus) pendingRailEntry = null
                    },
                    onImmediateTargetFocused = { target ->
                        if (focusedRailTarget != target) cancelRailEntry()
                        focusedRailTarget = target
                    },
                    onNavigationInput = ::cancelRailEntry,
                    onTargetFocused = { target -> selectRailTarget(target) },
                    selectedItemFocusRequester = railSelectedTabRequester,
                    contentRightFocusRequester = activeContentRightFocusRequester,
                    onExitRight = ::enterContent,
                    // Read in underlay draw only: a settled Home/Library route is
                    // full-bleed opaque, so the underlay need only fill the rail.
                    underlayClippedToRail = {
                        val settledKey = routeTransition.currentState
                        !routeTransition.isRunning &&
                            settledKey == routeTransition.targetState &&
                            settledKey.route == route &&
                            (route == TvRoute.Home.name || route == TvRoute.Library.name)
                    },
                    underlay = {
                        when (route) {
                            TvRoute.Home.name,
                            TvRoute.Library.name,
                            -> {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .tvHomeAmbientBackground(drawerAmbientPresentation),
                                )
                            }
                            TvRoute.Settings.name -> TvSettingsBackdrop()
                            else -> Unit
                        }
                    },
                ) {
                    routeContent()
                }
            } else {
                routeContent()
            }
        }
    }
}

@Composable
private fun TvRoutePresentation(
    demo: TvAppEntry.Demo?,
    onOpenEpisode: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(LocalAppBackgroundBrush.current)) {
        if (demo == null) {
            content()
        } else {
            DemoPresentationHost(
                visit = demo.visit,
                onOpenEpisode = onOpenEpisode,
                dpad = true,
                onExitDemo = if (demo.previewItem == null) demo.onExit else null,
                content = content,
            )
        }
    }
}

private enum class TvRailSelectionOrigin {
    Content,
    Rail,
}

private val legacyPlayerQueueDiscardSaver = Saver<Unit, Any>(save = { null }, restore = { Unit })
