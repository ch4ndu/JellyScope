// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.savedstate.read
import com.jellyscope.core.domain.model.LibraryCollectionType
import com.jellyscope.core.domain.model.LibraryFilterSelection
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.playback.SubtitleSelectionIntent
import com.jellyscope.ui.image.LocalDemoPresentation
import com.jellyscope.ui.image.demoViewModel
import com.jellyscope.ui.screen.collection.CollectionScreen
import com.jellyscope.ui.screen.detail.AdaptiveSeasonScreen
import com.jellyscope.ui.screen.detail.DetailScreen
import com.jellyscope.ui.screen.detail.SeriesIntent
import com.jellyscope.ui.screen.detail.SeriesScreen
import com.jellyscope.ui.screen.detail.SeriesViewModel
import com.jellyscope.ui.screen.discover.DiscoverScreen
import com.jellyscope.ui.screen.find.FindScreen
import com.jellyscope.ui.screen.grid.GridScreen
import com.jellyscope.ui.screen.home.HomeRow
import com.jellyscope.ui.screen.home.HomeScreen
import com.jellyscope.ui.screen.library.LibraryScreen
import com.jellyscope.ui.screen.library.LibraryTabScreen
import com.jellyscope.ui.screen.person.PersonScreen
import com.jellyscope.ui.screen.seerr.SeerrIntent
import com.jellyscope.ui.screen.seerr.SeerrScreen
import com.jellyscope.ui.screen.seerr.SeerrSection
import com.jellyscope.ui.screen.seerr.SeerrViewModel
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LoggedInNavGraph(
    navController: NavHostController,
    requestsViewModel: @Composable () -> SeerrViewModel,
    session: Session,
    boundaryEpoch: Long,
    onExit: () -> Unit,
    onSettingsClick: () -> Unit,
    loggedInContentInsets: WindowInsets,
    startSafeDrawingConsumed: Boolean,
    bottomBarContentPadding: Dp,
    playback: AccountPlaybackState?,
) {
    val guest = LocalDemoPresentation.current

    fun back() {
        if (guest != null && navController.previousBackStackEntry == null) onExit() else navController.popBackStack()
    }

    fun openPlayer(route: String) {
        if (guest != null) guest.unavailable() else navController.navigate(route)
    }

    fun playItem(
        itemId: String,
        startTicks: Long,
    ) = openPlayer(Routes.player(itemId, startTicks, mediaSourceId = null))

    fun playEpisode(
        itemId: String,
        startTicks: Long,
        mediaSourceId: String?,
        audioStreamIndex: Int?,
        subtitleSelection: SubtitleSelectionIntent,
        queue: List<String>,
    ) = openPlayer(Routes.player(itemId, startTicks, mediaSourceId, audioStreamIndex, subtitleSelection, queue))

    fun playDetail(
        itemId: String,
        startTicks: Long,
        mediaSourceId: String?,
        audioStreamIndex: Int?,
        subtitleSelection: SubtitleSelectionIntent,
    ) = playEpisode(itemId, startTicks, mediaSourceId, audioStreamIndex, subtitleSelection, emptyList())

    fun shuffleLibrary(itemIds: List<String>) {
        if (playback == null) {
            guest?.unavailable?.invoke()
            return
        }
        val first = itemIds.firstOrNull() ?: return
        openPlayer(Routes.player(first, 0L, mediaSourceId = null, queueKey = playback.queues.put(itemIds)))
    }

    NavHost(
        navController = navController,
        startDestination = Routes.Home,
        modifier = Modifier.fillMaxSize(),
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
    ) {
        composable(Routes.Home) {
            LoggedInScreenFrame(
                contentWindowInsets = loggedInContentInsets,
                startSafeDrawingConsumed = startSafeDrawingConsumed,
            ) {
                HomeScreen(
                    session = session,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onViewAllSelected = { row -> navController.navigate(Routes.grid(row.name)) },
                    onPlayItem = ::playItem,
                    onSettingsClick = onSettingsClick,
                    bottomContentPadding = bottomBarContentPadding,
                )
            }
        }
        composable(Routes.Discover) {
            LoggedInScreenFrame(
                contentWindowInsets = loggedInContentInsets,
                startSafeDrawingConsumed = startSafeDrawingConsumed,
            ) {
                DiscoverScreen(
                    session = session,
                    onGenreSelected = { facet ->
                        navController.navigate(
                            Routes.filteredLibraryForGenre(
                                genre = facet.id ?: facet.name,
                                title = facet.name,
                            ),
                        )
                    },
                    onStudioSelected = { facet ->
                        navController.navigate(
                            Routes.filteredLibraryForStudio(
                                studioId = facet.id ?: facet.name,
                                title = facet.name,
                            ),
                        )
                    },
                    onCollectionSelected = { item ->
                        navController.navigate(Routes.collection(item.id, item.title))
                    },
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onSettingsClick = onSettingsClick,
                    bottomContentPadding = bottomBarContentPadding,
                )
            }
        }
        composable(Routes.Requests) {
            val viewModel = requestsViewModel()
            val requestsState = viewModel.state.collectAsStateWithLifecycle()
            val handlesBack by remember(requestsState) {
                derivedStateOf {
                    val state = requestsState.value
                    state.ownerValid &&
                        (state.detail != null || state.connection.authenticating || state.section == SeerrSection.Connection)
                }
            }
            BackHandler(enabled = handlesBack) {
                viewModel.accept(SeerrIntent.Back)
            }
            LoggedInScreenFrame(
                contentWindowInsets = loggedInContentInsets,
                startSafeDrawingConsumed = startSafeDrawingConsumed,
            ) {
                SeerrScreen(
                    viewModel = viewModel,
                    session = session,
                    onSettingsClick = onSettingsClick,
                    bottomContentPadding = bottomBarContentPadding,
                    onOpenLibrary = { item ->
                        when (item.kind) {
                            MediaKind.Series -> navController.navigate(Routes.series(item.itemId))
                            MediaKind.Movie -> navController.navigate(Routes.detail(item.itemId))
                            else -> Unit
                        }
                    },
                )
            }
        }
        composable(Routes.LibraryRoot) {
            LoggedInScreenFrame(
                contentWindowInsets = loggedInContentInsets,
                startSafeDrawingConsumed = startSafeDrawingConsumed,
            ) {
                LibraryTabScreen(
                    session = session,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onPlayItem = ::playItem,
                    onShuffleQueue = ::shuffleLibrary,
                    onSettingsClick = onSettingsClick,
                    bottomContentPadding = bottomBarContentPadding,
                )
            }
        }
        composable(Routes.Find) {
            LoggedInScreenFrame(
                contentWindowInsets = loggedInContentInsets,
                startSafeDrawingConsumed = startSafeDrawingConsumed,
            ) {
                FindScreen(
                    session = session,
                    onBack = ::back,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onSettingsClick = onSettingsClick,
                    bottomContentPadding = bottomBarContentPadding,
                )
            }
        }
        composable(
            Routes.Detail,
            enterTransition = drillDownEnter,
            exitTransition = drillDownExit,
            popEnterTransition = { EnterTransition.None },
            popExitTransition = drillDownPopExit,
        ) { entry ->
            val itemId =
                entry.arguments
                    ?.read { getStringOrNull(Routes.ItemIdArgument) }
                    .orEmpty()
            LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                DetailScreen(
                    session = session,
                    itemId = itemId,
                    onBack = ::back,
                    onPlayClick = ::playDetail,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onPersonSelected = { personId -> navController.navigate(Routes.person(personId)) },
                    onPlayWithSubtitleIntent = ::playDetail,
                    onOpenDownloads = guest?.unavailable ?: { navController.navigate(Routes.Downloads) },
                    onPlayOffline = { record ->
                        openPlayer(
                            Routes.player(
                                itemId = record.businessKey.itemId,
                                startTicks = 0L,
                                mediaSourceId = record.businessKey.mediaSourceId,
                                offlineDownloadId = record.downloadId,
                            ),
                        )
                    },
                    onSettingsClick = onSettingsClick,
                    modifier = Modifier,
                )
            }
        }
        navigation(
            route = Routes.SeriesGraph,
            startDestination = Routes.Series,
        ) {
            composable(
                Routes.Series,
                enterTransition = drillDownEnter,
                exitTransition = drillDownExit,
                popEnterTransition = { EnterTransition.None },
                popExitTransition = drillDownPopExit,
            ) { entry ->
                val seriesId =
                    entry.arguments
                        ?.read { getStringOrNull(Routes.SeriesIdArgument) }
                        .orEmpty()
                val seriesViewModel = seriesGraphViewModel(navController, session, seriesId)
                LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                    SeriesScreen(
                        session = session,
                        seriesId = seriesId,
                        onBack = ::back,
                        onPlayClick = ::playDetail,
                        onPlayEpisode = ::playEpisode,
                        onSeasonRouteSelected = { seasonId ->
                            navController.navigate(Routes.season(seriesId, seasonId))
                        },
                        onItemSelected = { item -> navController.navigateToMediaItem(item) },
                        onPersonSelected = { personId -> navController.navigate(Routes.person(personId)) },
                        onSettingsClick = onSettingsClick,
                        modifier = Modifier,
                        viewModel = seriesViewModel,
                    )
                }
            }
            composable(
                Routes.Season,
                enterTransition = drillDownEnter,
                exitTransition = drillDownExit,
                popEnterTransition = { EnterTransition.None },
                popExitTransition = drillDownPopExit,
            ) { entry ->
                val seriesId =
                    entry.arguments
                        ?.read { getStringOrNull(Routes.SeriesIdArgument) }
                        .orEmpty()
                val seasonId =
                    entry.arguments
                        ?.read { getStringOrNull(Routes.SeasonIdArgument) }
                        ?.let(Routes::decodeRouteValue)
                        .orEmpty()
                val seriesViewModel = seriesGraphViewModel(navController, session, seriesId)
                LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                    AdaptiveSeasonScreen(
                        session = session,
                        seriesId = seriesId,
                        initialSeasonId = seasonId,
                        onBack = ::back,
                        onPlay = ::playEpisode,
                        onSeasonSelected = { seasonId -> seriesViewModel.accept(SeriesIntent.SelectSeason(seasonId)) },
                        onPersonSelected = { personId -> navController.navigate(Routes.person(personId)) },
                        modifier = Modifier,
                        viewModel = seriesViewModel,
                    )
                }
            }
        }
        composable(
            Routes.Collection,
            enterTransition = drillDownEnter,
            exitTransition = drillDownExit,
            popEnterTransition = { EnterTransition.None },
            popExitTransition = drillDownPopExit,
        ) { entry ->
            val collectionId =
                entry.arguments
                    ?.read { getStringOrNull(Routes.CollectionIdArgument) }
                    ?.let(Routes::decodeRouteValue)
                    .orEmpty()
            val title =
                entry.arguments
                    ?.read { getStringOrNull(Routes.TitleArgument) }
                    ?.takeIf { value -> value.isNotBlank() }
            LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                CollectionScreen(
                    session = session,
                    collectionId = collectionId,
                    title = title,
                    onBack = ::back,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onPlayItem = ::playItem,
                    onSettingsClick = onSettingsClick,
                    modifier = Modifier,
                )
            }
        }
        composable(
            Routes.Person,
            enterTransition = drillDownEnter,
            exitTransition = drillDownExit,
            popEnterTransition = { EnterTransition.None },
            popExitTransition = drillDownPopExit,
        ) { entry ->
            val personId =
                entry.arguments
                    ?.read { getStringOrNull(Routes.PersonIdArgument) }
                    ?.let(Routes::decodeRouteValue)
                    .orEmpty()
            LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                PersonScreen(
                    session = session,
                    personId = personId,
                    onBack = ::back,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onPlayItem = ::playItem,
                    onSettingsClick = onSettingsClick,
                    modifier = Modifier,
                )
            }
        }
        composable(Routes.FilteredLibrary) { entry ->
            val title =
                entry.arguments
                    ?.read { getStringOrNull(Routes.TitleArgument) }
                    ?.let(Routes::decodeRouteValue)
                    ?.takeIf { value -> value.isNotBlank() }
            val genre =
                entry.arguments
                    ?.read { getStringOrNull(Routes.GenreArgument) }
                    ?.let(Routes::decodeRouteValue)
                    ?.takeIf { value -> value.isNotBlank() }
            val studioId =
                entry.arguments
                    ?.read { getStringOrNull(Routes.StudioIdArgument) }
                    ?.let(Routes::decodeRouteValue)
                    ?.takeIf { value -> value.isNotBlank() }
            val parentId =
                entry.arguments
                    ?.read { getStringOrNull(Routes.ParentIdArgument) }
                    ?.let(Routes::decodeRouteValue)
                    ?.takeIf { value -> value.isNotBlank() }
            val collectionType =
                entry.arguments
                    ?.read { getStringOrNull(Routes.LibraryTypeArgument) }
                    ?.let { value -> LibraryCollectionType.entries.firstOrNull { type -> type.name == value } }
                    ?: LibraryCollectionType.Other
            val initialFilters =
                LibraryFilterSelection(
                    genreIds = genre?.let(::listOf).orEmpty(),
                    studioIds = studioId?.let(::listOf).orEmpty(),
                )
            LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                LibraryScreen(
                    session = session,
                    parentId = parentId.orEmpty(),
                    title = title,
                    onBack = ::back,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onPlayItem = ::playItem,
                    onShuffleQueue = {},
                    collectionType = collectionType,
                    initialFilters = initialFilters,
                    initialFilterLabel = title,
                    onSettingsClick = onSettingsClick,
                    modifier = Modifier,
                )
            }
        }
        composable(Routes.Library) { entry ->
            val parentId =
                entry.arguments
                    ?.read { getStringOrNull(Routes.ParentIdArgument) }
                    .orEmpty()
            val title =
                entry.arguments
                    ?.read { getStringOrNull(Routes.TitleArgument) }
                    ?.let(Routes::decodeRouteValue)
                    ?.takeIf { value -> value.isNotBlank() }
            val collectionType =
                entry.arguments
                    ?.read { getStringOrNull(Routes.LibraryTypeArgument) }
                    ?.let { value -> LibraryCollectionType.entries.firstOrNull { type -> type.name == value } }
                    ?: LibraryCollectionType.Other
            LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                LibraryScreen(
                    session = session,
                    parentId = parentId,
                    title = title,
                    onBack = ::back,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onPlayItem = ::playItem,
                    onShuffleQueue = ::shuffleLibrary,
                    collectionType = collectionType,
                    onSettingsClick = onSettingsClick,
                    modifier = Modifier,
                )
            }
        }
        composable(
            Routes.Grid,
            enterTransition = drillDownEnter,
            exitTransition = drillDownExit,
            popEnterTransition = { EnterTransition.None },
            popExitTransition = drillDownPopExit,
        ) { entry ->
            val row =
                entry.arguments
                    ?.read { getStringOrNull(Routes.RowArgument) }
                    ?.let(Routes::decodeRouteValue)
                    ?.let { rowName -> HomeRow.entries.firstOrNull { row -> row.name == rowName } }
                    ?: HomeRow.RecentlyAdded
            LoggedInScreenFrame(contentWindowInsets = loggedInContentInsets) {
                GridScreen(
                    session = session,
                    row = row,
                    onBack = ::back,
                    onItemSelected = { item -> navController.navigateToMediaItem(item) },
                    onPlayItem = ::playItem,
                    onShuffleQueue = { queue ->
                        queue.firstOrNull()?.let { firstItemId ->
                            openPlayer(
                                Routes.player(
                                    itemId = firstItemId,
                                    startTicks = 0L,
                                    mediaSourceId = null,
                                    queue = queue,
                                ),
                            )
                        }
                    },
                    onSettingsClick = onSettingsClick,
                    modifier = Modifier,
                )
            }
        }
        if (playback != null) {
            accountDestinations(
                navController = navController,
                session = session,
                boundaryEpoch = boundaryEpoch,
                onLogoutComplete = onExit,
                loggedInContentInsets = loggedInContentInsets,
                startSafeDrawingConsumed = startSafeDrawingConsumed,
                bottomBarContentPadding = bottomBarContentPadding,
                playback = playback,
            )
        }
    }
}

@Composable
private fun seriesGraphViewModel(
    navController: NavHostController,
    session: Session,
    seriesId: String,
): SeriesViewModel {
    val graphEntry = remember(navController, seriesId) { navController.getBackStackEntry(Routes.seriesGraph(seriesId)) }
    return demoViewModel(seriesId, graphEntry) { SeriesViewModel(it, seriesId) } ?: koinViewModel(
        viewModelStoreOwner = graphEntry,
        parameters = { parametersOf(session, seriesId) },
    )
}
