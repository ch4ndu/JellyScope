// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.navigation

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.ObserveImageQualityUseCase
import com.jellyscope.core.domain.usecase.ObserveTileSizeUseCase
import com.jellyscope.ui.adaptive.LocalTileScale
import com.jellyscope.ui.adaptive.LocalWindowWidthTier
import com.jellyscope.ui.adaptive.WindowWidthTier
import com.jellyscope.ui.adaptive.tileScaleFor
import com.jellyscope.ui.component.LocalImageDecodeScale
import com.jellyscope.ui.component.dismissKeyboardOnTap
import com.jellyscope.ui.component.rememberScopedViewModelStoreOwner
import com.jellyscope.ui.demo.DemoPresentationHost
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_exit
import com.jellyscope.ui.generated.resources.library_tab_cd
import com.jellyscope.ui.generated.resources.library_tab_label
import com.jellyscope.ui.generated.resources.nav_discover
import com.jellyscope.ui.generated.resources.nav_discover_cd
import com.jellyscope.ui.generated.resources.nav_downloads
import com.jellyscope.ui.generated.resources.nav_downloads_cd
import com.jellyscope.ui.generated.resources.nav_find
import com.jellyscope.ui.generated.resources.nav_find_cd
import com.jellyscope.ui.generated.resources.nav_home
import com.jellyscope.ui.generated.resources.nav_home_cd
import com.jellyscope.ui.generated.resources.nav_requests
import com.jellyscope.ui.generated.resources.nav_requests_cd
import com.jellyscope.ui.image.LocalDemoPresentation
import com.jellyscope.ui.image.demoViewModel
import com.jellyscope.ui.screen.seerr.SeerrViewModel
import com.jellyscope.ui.theme.Dimensions
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.StringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

data class TopLevelNavItem(
    val route: String,
    val label: StringResource,
    val contentDescription: StringResource,
    val icon: TopLevelNavIcon,
)

enum class TopLevelNavIcon {
    Home,
    Discover,
    Requests,
    Library,
    Find,
    Downloads,
    ExitDemo,
}

val TopLevelNavItems =
    listOf(
        TopLevelNavItem(
            route = Routes.Home,
            label = Res.string.nav_home,
            contentDescription = Res.string.nav_home_cd,
            icon = TopLevelNavIcon.Home,
        ),
        TopLevelNavItem(
            route = Routes.LibraryRoot,
            label = Res.string.library_tab_label,
            contentDescription = Res.string.library_tab_cd,
            icon = TopLevelNavIcon.Library,
        ),
        TopLevelNavItem(
            route = Routes.Discover,
            label = Res.string.nav_discover,
            contentDescription = Res.string.nav_discover_cd,
            icon = TopLevelNavIcon.Discover,
        ),
        TopLevelNavItem(
            route = Routes.Requests,
            label = Res.string.nav_requests,
            contentDescription = Res.string.nav_requests_cd,
            icon = TopLevelNavIcon.Requests,
        ),
        TopLevelNavItem(
            route = Routes.Find,
            label = Res.string.nav_find,
            contentDescription = Res.string.nav_find_cd,
            icon = TopLevelNavIcon.Find,
        ),
        TopLevelNavItem(
            route = Routes.Downloads,
            label = Res.string.nav_downloads,
            contentDescription = Res.string.nav_downloads_cd,
            icon = TopLevelNavIcon.Downloads,
        ),
    )

internal fun topLevelNavItems(enableContentDownloading: Boolean): List<TopLevelNavItem> =
    TopLevelNavItems.filter { item ->
        item.icon != TopLevelNavIcon.Downloads || enableContentDownloading
    }

private val exitDemoItem = TopLevelNavItem("exit-demo", Res.string.demo_exit, Res.string.demo_exit, TopLevelNavIcon.ExitDemo)

@Composable
fun LoggedInNavHost(
    session: Session,
    boundaryEpoch: Long,
    onLogoutComplete: () -> Unit,
    modifier: Modifier = Modifier,
    initialPlaybackItemId: String? = null,
    initialDetailItemId: String? = null,
    initialDetailEvent: InitialDetailNavigationEvent? = null,
    onInitialDetailEventConsumed: (Long) -> Unit = {},
) {
    val navController = rememberNavController()
    val playback = remember(session.serverId, session.userId, boundaryEpoch) { AccountPlaybackState() }
    DisposableEffect(playback) { onDispose { playback.close() } }
    LoggedInShell(
        navController = navController,
        session = session,
        boundaryEpoch = boundaryEpoch,
        onExit = onLogoutComplete,
        playback = playback,
        modifier = modifier,
    ) {
        LaunchedEffect(initialDetailEvent, session.accountIdentity(), boundaryEpoch) {
            val event = initialDetailEvent ?: return@LaunchedEffect
            if (event.isEligibleFor(session.accountIdentity(), boundaryEpoch)) {
                navController.navigate(Routes.detail(event.itemId))
            }
            onInitialDetailEventConsumed(event.eventId)
        }
        LaunchedEffect(initialDetailItemId, initialPlaybackItemId, session.accountIdentity(), boundaryEpoch) {
            if (initialDetailEvent != null) return@LaunchedEffect
            resolveInitialLoggedInRoute(
                initialDetailItemId = initialDetailItemId,
                initialPlaybackItemId = initialPlaybackItemId,
            )?.let(navController::navigate)
        }
    }
}

@Composable
internal fun LoggedInNavHost(
    visit: DemoSession,
    onExit: () -> Unit,
) {
    val navController = rememberNavController()
    DemoPresentationHost(
        visit = visit,
        onOpenEpisode = { itemId -> navController.navigate(Routes.detail(itemId)) },
        onExitDemo = onExit,
    ) {
        LoggedInShell(
            navController = navController,
            session = visit.presentationSession,
            boundaryEpoch = visit.seerrOwner.boundaryEpoch,
            onExit = onExit,
            playback = null,
        )
    }
}

@Composable
private fun LoggedInShell(
    navController: NavHostController,
    session: Session,
    boundaryEpoch: Long,
    onExit: () -> Unit,
    playback: AccountPlaybackState?,
    modifier: Modifier = Modifier,
    incomingLinkEffects: @Composable () -> Unit = {},
) {
    val observeTileSizeUseCase = koinInject<ObserveTileSizeUseCase>()
    val observeImageQualityUseCase = koinInject<ObserveImageQualityUseCase>()
    val imageQuality by observeImageQualityUseCase().collectAsStateWithLifecycle()
    val tileSize by observeTileSizeUseCase().collectAsStateWithLifecycle()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val windowWidthTier = WindowWidthTier.fromAvailableWidth(maxWidth)
        CompositionLocalProvider(
            LocalWindowWidthTier provides windowWidthTier,
            LocalTileScale provides tileScaleFor(windowWidthTier, tileSize),
            LocalImageDecodeScale provides imageQuality.decodeScale,
        ) {
            LoggedInNavHostContent(
                navController = navController,
                session = session,
                boundaryEpoch = boundaryEpoch,
                onExit = onExit,
                playback = playback,
            )
            incomingLinkEffects()
        }
    }
}

@Composable
private fun LoggedInNavHostContent(
    navController: NavHostController,
    session: Session,
    boundaryEpoch: Long,
    onExit: () -> Unit,
    playback: AccountPlaybackState?,
) {
    val guest = LocalDemoPresentation.current
    val kidsExpanded = playback?.kids?.activeSession?.expanded == true
    if (kidsExpanded) {
        val focusManager = LocalFocusManager.current
        LaunchedEffect(Unit) {
            focusManager.clearFocus(force = true)
        }
    }
    val currentRoute =
        navController
            .currentBackStackEntryAsState()
            .value
            ?.destination
            ?.route
    val visibleTopLevelNavItems =
        remember(session.enableContentDownloading, guest) {
            if (guest == null) topLevelNavItems(session.enableContentDownloading) else topLevelNavItems(false) + exitDemoItem
        }
    val onItemSelected: (TopLevelNavItem) -> Unit = { item ->
        if (item.icon == TopLevelNavIcon.ExitDemo) onExit() else navController.navigateTopLevel(item.route)
    }
    val topLevelRoutes = remember(visibleTopLevelNavItems) { visibleTopLevelNavItems.mapTo(HashSet()) { item -> item.route } }
    val windowWidthTier = LocalWindowWidthTier.current
    val seerrOwner = rememberScopedViewModelStoreOwner(session.accountIdentity() to boundaryEpoch)
    var seerrViewModel by remember(seerrOwner) {
        mutableStateOf<SeerrViewModel?>(null)
    }
    // Requests resolves synchronously even before the restored route reaches the shell collector.
    val requestsViewModel: @Composable () -> SeerrViewModel = {
        val resolved: SeerrViewModel =
            demoViewModel(viewModelStoreOwner = seerrOwner) { SeerrViewModel(it) } ?: koinViewModel(
                viewModelStoreOwner = seerrOwner,
                parameters = { parametersOf(session, boundaryEpoch) },
            )
        SideEffect { seerrViewModel = resolved }
        resolved
    }
    val activeRequestsViewModel = if (currentRoute == Routes.Requests) seerrViewModel else null
    val seerrDetailActive =
        activeRequestsViewModel?.let { vm ->
            val detailFlow = remember(vm) { vm.state.map { it.detail != null }.distinctUntilChanged() }
            val active by detailFlow.collectAsStateWithLifecycle(initialValue = vm.state.value.detail != null)
            active
        } ?: false
    val showTopLevelChrome =
        currentRoute != null && currentRoute in topLevelRoutes && !seerrDetailActive
    val showBottomBar = showTopLevelChrome && windowWidthTier == WindowWidthTier.Compact
    val showAdaptiveRail = showTopLevelChrome && windowWidthTier != WindowWidthTier.Compact
    var adaptiveNavRailExpanded by rememberSaveable(session.serverId, session.userId, boundaryEpoch) {
        mutableStateOf(false)
    }
    val railStartInset = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LocalLayoutDirection.current)
    val adaptiveNavRailTargetWidth =
        if (adaptiveNavRailExpanded) {
            Dimensions.adaptiveNavRailExpandedWidth + railStartInset
        } else {
            Dimensions.adaptiveNavRailCollapsedWidth + railStartInset
        }
    val adaptiveNavRailWidth =
        animateDpAsState(
            targetValue = adaptiveNavRailTargetWidth,
            label = "adaptive-nav-rail-width",
        )
    val currentRailWidth =
        remember(showAdaptiveRail, adaptiveNavRailWidth) {
            {
                if (showAdaptiveRail) {
                    adaptiveNavRailWidth.value
                } else {
                    Dimensions.zero
                }
            }
        }
    val loggedInContentInsets = WindowInsets(0, 0, 0, 0)
    val bottomBarContentPadding =
        if (showBottomBar) {
            Dimensions.bottomNavigationContentPadding +
                WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        } else {
            Dimensions.zero
        }
    val onSettingsClick: () -> Unit =
        guest?.unavailable ?: {
            navController.navigate(Routes.Settings) { launchSingleTop = true }
        }

    Box(modifier = Modifier.fillMaxSize().dismissKeyboardOnTap()) {
        Box(
            modifier =
                Modifier.fillMaxSize().then(
                    if (kidsExpanded) {
                        Modifier
                            .clearAndSetSemantics {}
                            .focusProperties { onEnter = { cancelFocusChange() } }
                            .focusGroup()
                    } else {
                        Modifier
                    },
                ),
        ) {
            AdaptiveRailScaffold(
                railWidth = currentRailWidth,
                rail = {
                    if (showAdaptiveRail) {
                        AdaptiveNavRail(
                            items = visibleTopLevelNavItems,
                            selectedRoute = selectedTopLevelRoute(currentRoute),
                            expanded = adaptiveNavRailExpanded,
                            onExpandedChange = { expanded -> adaptiveNavRailExpanded = expanded },
                            onItemSelected = onItemSelected,
                        )
                    }
                },
            ) {
                LoggedInNavGraph(
                    navController = navController,
                    requestsViewModel = requestsViewModel,
                    session = session,
                    boundaryEpoch = boundaryEpoch,
                    onExit = onExit,
                    onSettingsClick = onSettingsClick,
                    loggedInContentInsets = loggedInContentInsets,
                    startSafeDrawingConsumed = showAdaptiveRail,
                    bottomBarContentPadding = bottomBarContentPadding,
                    playback = playback,
                )
            }
            if (showBottomBar) {
                LoggedInBottomBar(
                    currentRoute = currentRoute,
                    items = visibleTopLevelNavItems,
                    onItemSelected = onItemSelected,
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                )
            }
        }
        if (playback != null) {
            KidsPlaybackHost(
                state = playback.kids,
                session = session,
                boundaryEpoch = boundaryEpoch,
                railWidth = currentRailWidth,
                bottomPadding = bottomBarContentPadding,
                onOpenPlaybackSettings = onSettingsClick,
                onOpenDownloads = {
                    navController.navigate(Routes.Downloads) { launchSingleTop = true }
                },
            )
        }
    }
}

internal fun resolveInitialLoggedInRoute(
    initialDetailItemId: String?,
    initialPlaybackItemId: String?,
): String? {
    initialDetailItemId
        ?.trim()
        ?.takeIf(String::isNotBlank)
        ?.let(Routes::detail)
        ?.let { route -> return route }
    return initialPlaybackItemId
        ?.trim()
        ?.takeIf(String::isNotBlank)
        ?.let { itemId ->
            Routes.player(
                itemId = itemId,
                startTicks = 0L,
                mediaSourceId = null,
            )
        }
}

@Composable
private fun AdaptiveRailScaffold(
    railWidth: () -> Dp,
    rail: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Layout(
        content = {
            Box(modifier = Modifier.fillMaxSize()) {
                content()
            }
            Box(modifier = Modifier.fillMaxHeight()) {
                rail()
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val layoutWidth = constraints.maxWidth
        val layoutHeight = constraints.maxHeight
        val railWidthPx = railWidth().roundToPx().coerceIn(0, layoutWidth)
        val contentWidth = layoutWidth - railWidthPx
        val contentPlaceable =
            measurables[0].measure(
                Constraints.fixed(contentWidth, layoutHeight),
            )
        val railPlaceable =
            measurables[1].measure(
                Constraints.fixed(railWidthPx, layoutHeight),
            )

        layout(layoutWidth, layoutHeight) {
            contentPlaceable.placeRelative(railWidthPx, 0)
            railPlaceable.placeRelative(0, 0)
        }
    }
}
