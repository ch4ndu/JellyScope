// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.GetItemDetailUseCase
import com.jellyscope.core.domain.usecase.ObserveImageQualityUseCase
import com.jellyscope.core.domain.usecase.ObserveTileSizeUseCase
import com.jellyscope.tv.ObserveTvFocusedCardZoomUseCase
import com.jellyscope.tv.TvAppEntry
import com.jellyscope.tv.TvLauncherHost
import com.jellyscope.tv.TvLoggedInApp
import com.jellyscope.tv.TvMediaEntry
import com.jellyscope.tv.TvPlaybackLinkDelivery
import com.jellyscope.tv.ui.LocalTvFocusZoomEnabled
import com.jellyscope.tv.ui.TvRailTarget
import com.jellyscope.tv.ui.TvSafeAreaContent
import com.jellyscope.tv.watchnext.WatchNextScheduler
import com.jellyscope.ui.adaptive.LocalTileScale
import com.jellyscope.ui.adaptive.tvTileScaleFor
import com.jellyscope.ui.component.AdaptiveSpinner
import com.jellyscope.ui.component.LocalImageDecodeScale
import com.jellyscope.ui.demo.DemoVisitHost
import com.jellyscope.ui.image.InstallJellyfinImageLoader
import com.jellyscope.ui.platform.LocalDownloadNotificationPermissionRequester
import com.jellyscope.ui.screen.detail.LocalDetailFocusZoomEnabled
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
internal fun LauncherTvHost(
    model: LauncherViewModel,
    state: LauncherUiState,
    images: LauncherImages,
    openApp: (String) -> Unit,
    systemSettings: () -> Unit,
    isDefaultHome: Boolean,
    delivery: TvPlaybackLinkDelivery,
    dialogs: @Composable () -> Unit,
) {
    val sessions = koinInject<SessionRepository>()
    val session by sessions.sessionState.collectAsStateWithLifecycle()
    val media = koinInject<LauncherMediaRepository>()
    val rejected by media.rejectedSession.collectAsStateWithLifecycle()
    val loggedIn =
        (session as? SessionState.LoggedIn)?.takeIf {
            val boundary = LauncherBoundary(it.session.accountIdentity(), it.boundaryEpoch)
            state.signedIn && state.boundaryKey == boundary.key
        }
    val online =
        loggedIn != null &&
            !loggedIn.session.onlineAccessRejected &&
            !state.cleanupPending &&
            rejected != LauncherBoundary(loggedIn.session.accountIdentity(), loggedIn.boundaryEpoch)
    val context = LocalContext.current
    val application = context.applicationContext as LauncherApplication
    val watchNext = koinInject<WatchNextScheduler>()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, loggedIn?.boundaryEpoch, online, state.demoVisit != null) {
        if (loggedIn != null && state.demoVisit == null) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (online && application.permitsOnlineMedia(loggedIn)) {
                    runCatching { watchNext.schedulePeriodic() }
                    runCatching { watchNext.enqueueImmediate() }
                }
                application.startSignedInForegroundWork(online)
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val size by koinInject<ObserveTileSizeUseCase>()().collectAsStateWithLifecycle()
    val quality by koinInject<ObserveImageQualityUseCase>()().collectAsStateWithLifecycle()
    val zoom by koinInject<ObserveTvFocusedCardZoomUseCase>()().collectAsStateWithLifecycle()
    // HOME resets the nested media host without disposing the demo session.
    key(state.homeResetGeneration.takeIf { state.demoVisit == null }) {
        TvMediaEntry(
            delivery = delivery,
            sessions = sessions.sessionState,
            state = session,
            visitingDemo = state.demoVisit != null,
            onlineAvailable = { owner ->
                !state.cleanupPending &&
                    rejected != LauncherBoundary(owner.session.accountIdentity(), owner.boundaryEpoch) &&
                    application.permitsOnlineMedia(owner)
            },
            onPlaybackStopped = { owner ->
                if (application.permitsOnlineMedia(owner)) runCatching { watchNext.enqueueImmediate() }
            },
        ) { accountEntry ->
            val link = accountEntry?.pendingPlaybackLink
            if (link != null && (state.backgroundSuppressed || state.appEdit != null)) {
                SideEffect {
                    val current = model.state.value
                    if (current.dialog != null) model.accept(LauncherIntent.DismissDialog)
                    if (current.route != LauncherRoute.Home || current.appEdit != null) model.accept(LauncherIntent.BackToHome)
                }
            }
            CompositionLocalProvider(
                LocalTileScale provides tvTileScaleFor(size),
                LocalImageDecodeScale provides quality.decodeScale,
                LocalTvFocusZoomEnabled provides zoom,
                LocalDetailFocusZoomEnabled provides zoom,
                LocalDownloadNotificationPermissionRequester provides {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
            ) {
                Box(Modifier.fillMaxSize().onPreviewKeyEvent { state.backgroundSuppressed }) {
                    when {
                        state.demoVisit != null ->
                            key(state.presentationGeneration) {
                                DemoVisitHost(onExit = { model.accept(LauncherIntent.ExitDemo) }, dpad = true) { visit, exit ->
                                    val generation = state.presentationGeneration
                                    LaunchedEffect(visit, generation) {
                                        visit.favoriteIds.collect { ids ->
                                            model.accept(LauncherIntent.DemoFavoritesChanged(generation, ids))
                                        }
                                    }
                                    LauncherMediaHost(
                                        TvAppEntry.Demo(visit, exit),
                                        state,
                                        model,
                                        images,
                                        openApp,
                                        systemSettings,
                                        isDefaultHome,
                                    )
                                }
                            }
                        loggedIn != null && accountEntry != null ->
                            key(loggedIn.session.accountIdentity()) {
                                // Restore local routes by durable owner. Rotate all screen stores on a live token replacement.
                                val renderedEpoch = remember { mutableLongStateOf(loggedIn.boundaryEpoch) }
                                if (renderedEpoch.longValue != loggedIn.boundaryEpoch) {
                                    SideEffect { renderedEpoch.longValue = loggedIn.boundaryEpoch }
                                } else {
                                    val boundary = LauncherBoundary(loggedIn.session.accountIdentity(), loggedIn.boundaryEpoch)
                                    if (online && application.permitsOnlineMedia(loggedIn)) {
                                        InstallJellyfinImageLoader(
                                            httpClient = koinInject(),
                                            serverScopedStoreRegistry = koinInject(),
                                            accountIdentity = boundary.account,
                                            boundaryEpoch = boundary.epoch,
                                        )
                                    }
                                    LauncherMediaHost(
                                        accountEntry,
                                        state,
                                        model,
                                        images,
                                        openApp,
                                        systemSettings,
                                        isDefaultHome,
                                        online,
                                    )
                                }
                            }
                        link != null || (state.signedIn && sessions.sessionState.value is SessionState.LoggedIn) -> {
                            // The two collectors can observe the new account in either order. Keep its header focus for that account.
                            TvSafeAreaContent { AdaptiveSpinner(Modifier.align(Alignment.Center)) }
                            if (accountEntry != null && link != null) {
                                BackHandler {
                                    if (accountEntry.onPlaybackLinkHandled(link)) {
                                        accountEntry.onExternalEntryFinished(accountEntry.deliveryGeneration)
                                    }
                                }
                            }
                        }
                        else ->
                            key(state.homeResetGeneration) {
                                SignedOutLauncher(state, model, openApp, systemSettings, isDefaultHome)
                            }
                    }
                }
            }
            if (link == null) dialogs()
        }
    }
}

@Composable
private fun LauncherMediaHost(
    entry: TvAppEntry,
    state: LauncherUiState,
    model: LauncherViewModel,
    images: LauncherImages,
    openApp: (String) -> Unit,
    systemSettings: () -> Unit,
    isDefaultHome: Boolean,
    online: Boolean = true,
) {
    val sessionRepository = koinInject<SessionRepository>()
    val media = koinInject<LauncherMediaRepository>()

    fun onlineAvailable(): Boolean {
        if (entry is TvAppEntry.Demo) return true
        val current = sessionRepository.sessionState.value as? SessionState.LoggedIn ?: return false
        val boundary = LauncherBoundary(entry.session.accountIdentity(), entry.boundaryEpoch)
        return online &&
            !model.state.value.cleanupPending &&
            current.session.accountIdentity() == boundary.account &&
            current.boundaryEpoch == boundary.epoch &&
            !media.isRejected(current)
    }
    key(state.homeResetGeneration) {
        val header = rememberSaveable(saver = LauncherFocus.saver) { LauncherFocus() }
        TvLoggedInApp(
            entry,
            launcher =
                TvLauncherHost(
                    onlineAvailable = ::onlineAvailable,
                    startOnCustomShelves =
                        entry is TvAppEntry.Account &&
                            online &&
                            entry.pendingPlaybackLink == null &&
                            when (state.loginOrigin) {
                                LauncherLoginOrigin.Jellyfin -> true
                                null -> state.selectedTab == LauncherTab.Jellyfin && state.homeInvoker == LauncherTab.Jellyfin.focusKey
                                else -> false
                            },
                    cancelShelfReveal = header::cancelContentReveal,
                    refreshedLibraries =
                        state.media.navigationLibraries.takeIf {
                            entry is TvAppEntry.Account && online && state.media.boundaryKey == state.boundaryKey
                        },
                    onLogoutDialogOpened =
                        if (entry is TvAppEntry.Account && entry.pendingPlaybackLink == null && state.dialog == LauncherDialog.Logout) {
                            { model.accept(LauncherIntent.DismissDialog) }
                        } else {
                            null
                        },
                    header = { navigation ->
                        val tab = if (navigation.selected == TvRailTarget.CustomShelves) LauncherTab.Jellyfin else LauncherTab.Essentials
                        LaunchedEffect(tab, state.route, state.presentationGeneration) {
                            val latest = model.state.value
                            if (latest.route == LauncherRoute.Home &&
                                latest.presentationGeneration == state.presentationGeneration &&
                                latest.homeResetGeneration == state.homeResetGeneration &&
                                latest.selectedTab != tab
                            ) {
                                model.accept(LauncherIntent.SelectTab(tab))
                            }
                        }
                        LauncherTheme {
                            LauncherTvHeader(navigation, online, header, isDefaultHome, state, model) {
                                model.accept(LauncherIntent.RememberInvoker("settings"))
                                systemSettings()
                            }
                        }
                    },
                    apps = { LauncherTheme { LauncherAppsRow(state, model, openApp, isDefaultHome) } },
                    shelves = { openItem, headerFocused ->
                        val shelfFocus = rememberSaveable(state.presentationKey, saver = LauncherFocus.saver) { LauncherFocus() }
                        DisposableEffect(shelfFocus, header) {
                            shelfFocus.bindHeader(header, launcherHeaderKeys)
                            onDispose { shelfFocus.unbindHeader() }
                        }
                        val scope = rememberCoroutineScope()
                        val imageScope by images.active.collectAsStateWithLifecycle()
                        val demo = entry as? TvAppEntry.Demo
                        val detail = if (demo == null) koinInject<GetItemDetailUseCase>() else null
                        val demoImages = if (demo != null) rememberLauncherPublicImages(state.presentationKey) else null
                        LauncherTheme {
                            LauncherCustomShelves(
                                state,
                                shelfFocus,
                                model,
                                imageScope?.takeIf { demo == null && it.isActive && it.boundary.key == state.boundaryKey },
                                demoImages,
                                state.backgroundSuppressed,
                                onMedia = { rowId, itemId, presentation ->
                                    fun selection(): LauncherCard? {
                                        val latest = model.state.value
                                        if (!latest.hasMediaSelection(rowId, itemId, presentation)) return null
                                        if (!onlineAvailable()) return null
                                        if (demo == null) {
                                            val current = sessionRepository.sessionState.value as? SessionState.LoggedIn ?: return null
                                            if (LauncherBoundary(current.session.accountIdentity(), current.boundaryEpoch).key !=
                                                latest.boundaryKey
                                            ) {
                                                return null
                                            }
                                        }
                                        return latest.homeRows
                                            .first { it.id == rowId }
                                            .cards
                                            .first { it.id == itemId }
                                    }
                                    val card = selection()
                                    if (card != null) {
                                        scope.launch {
                                            val kind =
                                                demo?.visit?.previewItem(itemId)?.kind
                                                    ?: MediaKind.entries.firstOrNull { it.name == card.mediaKind }
                                                    ?: detail
                                                        ?.invoke(itemId)
                                                        ?.getOrNull()
                                                        ?.item
                                                        ?.kind
                                            if (selection() != null) {
                                                if (kind != null) {
                                                    openItem(itemId, kind)
                                                } else {
                                                    model.accept(LauncherIntent.ShowDialog(LauncherDialog.PlaybackStale))
                                                }
                                            }
                                        }
                                    }
                                },
                                headerFocused = headerFocused,
                                onContentEntry = { if (state.homeTabActivation) model.accept(LauncherIntent.HomeContentEntered) },
                                onConnect = { model.accept(LauncherIntent.BeginLogin(LauncherLoginOrigin.Jellyfin)) },
                                onSettings = {
                                    model.accept(
                                        LauncherIntent.OpenSettings(
                                            account = true,
                                            invoker =
                                                shelfFocus.current ?: JELLYFIN_SETTINGS,
                                        ),
                                    )
                                },
                                onRefresh = { model.accept(LauncherIntent.Refresh) },
                            )
                        }
                    },
                    launcherSettings = {
                        LauncherTheme {
                            if (entry is TvAppEntry.Demo) {
                                val focus = rememberSaveable(saver = LauncherFocus.saver) { LauncherFocus() }
                                LauncherSettingsScreen(
                                    state,
                                    focus,
                                    model,
                                    isDefaultHome,
                                    Modifier.fillMaxSize(),
                                    tabHeaderFocused = header.hasFocus,
                                    returnToHeader = { header.enter() },
                                )
                            } else {
                                Button(
                                    onClick = {
                                        model.accept(
                                            LauncherIntent.OpenSettings(account = true, invoker = "launcher-preferences"),
                                        )
                                    },
                                ) {
                                    Text(stringResource(if (online) R.string.launcher_preferences else R.string.recovery_settings))
                                }
                            }
                        }
                    },
                ),
        )
    }
}
