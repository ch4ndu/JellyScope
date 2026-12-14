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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.ObserveImageQualityUseCase
import com.jellyscope.core.domain.usecase.ObserveTileSizeUseCase
import com.jellyscope.tv.ObserveTvFocusedCardZoomUseCase
import com.jellyscope.tv.TvAppEntry
import com.jellyscope.tv.TvLauncherHost
import com.jellyscope.tv.TvLoggedInApp
import com.jellyscope.tv.TvMediaEntry
import com.jellyscope.tv.TvPlaybackLinkDelivery
import com.jellyscope.tv.ui.LocalTvFocusZoomEnabled
import com.jellyscope.tv.ui.TvSafeAreaContent
import com.jellyscope.ui.adaptive.LocalTileScale
import com.jellyscope.ui.adaptive.tvTileScaleFor
import com.jellyscope.ui.component.AdaptiveSpinner
import com.jellyscope.ui.component.LocalImageDecodeScale
import com.jellyscope.ui.demo.DemoVisitHost
import com.jellyscope.ui.image.InstallJellyfinImageLoader
import com.jellyscope.ui.platform.LocalDownloadNotificationPermissionRequester
import com.jellyscope.ui.screen.detail.DetailInteractionMode
import com.jellyscope.ui.screen.detail.LocalDetailFocusZoomEnabled
import com.jellyscope.ui.screen.detail.LocalDetailInteractionMode
import com.jellyscope.ui.screen.detail.requestFocusSafely
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
internal fun LauncherTvHost(
    model: LauncherViewModel,
    state: LauncherUiState,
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
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, loggedIn?.boundaryEpoch, online, state.demoActive) {
        if (loggedIn != null && !state.demoActive) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                application.startSignedInForegroundWork(online)
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val size by koinInject<ObserveTileSizeUseCase>()().collectAsStateWithLifecycle()
    val quality by koinInject<ObserveImageQualityUseCase>()().collectAsStateWithLifecycle()
    val zoom by koinInject<ObserveTvFocusedCardZoomUseCase>()().collectAsStateWithLifecycle()
    // HOME resets the nested media host without disposing the demo session.
    key(state.homeResetGeneration.takeIf { !state.demoActive }) {
        TvMediaEntry(
            delivery = delivery,
            sessions = sessions.sessionState,
            state = session,
            visitingDemo = state.demoActive,
            onlineAvailable = { owner ->
                !state.cleanupPending &&
                    rejected != LauncherBoundary(owner.session.accountIdentity(), owner.boundaryEpoch) &&
                    application.permitsOnlineMedia(owner)
            },
            onPlaybackStopped = {},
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
                LocalDetailInteractionMode provides DetailInteractionMode.Dpad,
                LocalDownloadNotificationPermissionRequester provides {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
            ) {
                val signingIn = state.route == LauncherRoute.Login && link == null
                Box(
                    Modifier.fillMaxSize().onPreviewKeyEvent {
                        if (signingIn) state.dialog != null || it.isRepeatedLauncherActivation else state.backgroundSuppressed
                    },
                ) {
                    when {
                        signingIn -> key(state.loginVisit) { LauncherAccountLogin(state, model) }
                        state.demoActive ->
                            key(state.presentationGeneration) {
                                DemoVisitHost(onExit = { model.accept(LauncherIntent.ExitDemo) }, dpad = true) { visit, exit ->
                                    LauncherMediaHost(
                                        TvAppEntry.Demo(visit, exit),
                                        state,
                                        model,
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
                                        openApp,
                                        systemSettings,
                                        isDefaultHome,
                                        online,
                                    )
                                }
                            }
                        link != null || (state.signedIn && sessions.sessionState.value is SessionState.LoggedIn) -> {
                            // The two collectors can observe the new account in either order. Wait for the correct account before requesting focus.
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
                if (link == null) dialogs()
            }
        }
    }
}

@Composable
private fun LauncherMediaHost(
    entry: TvAppEntry,
    state: LauncherUiState,
    model: LauncherViewModel,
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
        val railRequester = remember { FocusRequester() }
        val returnTarget = state.appFocusTarget as? LauncherAppFocusTarget.SignIn
        if (returnTarget != null) SideEffect { model.accept(LauncherIntent.AppFocusHandled(returnTarget)) }
        TvLoggedInApp(
            entry,
            launcher =
                TvLauncherHost(
                    onHomeVisibilityChanged = model::mediaHomeChanged,
                    refreshHomeOnResume = { !model.repeatedHome },
                    onlineAvailable = ::onlineAvailable,
                    railRequester = railRequester,
                    returnToSignIn = returnTarget != null,
                    onDrawerBack = if (isDefaultHome) ({ model.accept(LauncherIntent.HomeInvoked) }) else null,
                    apps = { onArtworkFocused ->
                        LauncherTheme {
                            LauncherAppsRow(state, model, openApp, systemSettings, onArtworkFocused) { railRequester.requestFocusSafely() }
                        }
                    },
                    launcherSettings = { launcherAccountSettings(state, model, isDefaultHome, online) },
                ),
        )
    }
}
