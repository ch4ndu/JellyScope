// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color.TRANSPARENT
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.jellyscope.core.domain.model.ServerInfo
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.ObserveAppThemeUseCase
import com.jellyscope.core.domain.usecase.ObserveImageQualityUseCase
import com.jellyscope.core.domain.usecase.ObserveSessionStateUseCase
import com.jellyscope.core.domain.usecase.ObserveTileSizeUseCase
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.tv.ui.LocalTvFocusZoomEnabled
import com.jellyscope.tv.ui.TvLoginScreen
import com.jellyscope.tv.ui.TvRouteScope
import com.jellyscope.tv.ui.TvSafeAreaContent
import com.jellyscope.tv.ui.TvServerEntryScreen
import com.jellyscope.tv.watchnext.WatchNextScheduler
import com.jellyscope.ui.adaptive.LocalTileScale
import com.jellyscope.ui.adaptive.tvTileScaleFor
import com.jellyscope.ui.component.LocalImageDecodeScale
import com.jellyscope.ui.component.launch.AmbientLaunchScaffold
import com.jellyscope.ui.demo.DemoVisitHost
import com.jellyscope.ui.image.InstallJellyfinImageLoader
import com.jellyscope.ui.platform.LocalDownloadNotificationPermissionRequester
import com.jellyscope.ui.screen.detail.DetailInteractionMode
import com.jellyscope.ui.screen.detail.LocalDetailFocusZoomEnabled
import com.jellyscope.ui.screen.detail.LocalDetailInteractionMode
import com.jellyscope.ui.theme.JellyScopeTheme
import com.jellyscope.ui.theme.LocalAppBackgroundBrush
import com.jellyscope.ui.theme.toAppColorTheme
import org.koin.android.ext.android.get
import org.koin.compose.koinInject
import com.jellyscope.ui.component.AdaptiveSpinner as TvSpinner

class MainActivity : ComponentActivity() {
    private val delivery = TvPlaybackLinkDelivery(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        delivery.restore(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT),
        )

        // Resolve the UI preferences and session state needed to choose the entry screen.
        val observeSessionStateUseCase = get<ObserveSessionStateUseCase>()
        val observeAppThemeUseCase = get<ObserveAppThemeUseCase>()
        val observeTileSizeUseCase = get<ObserveTileSizeUseCase>()
        val observeImageQualityUseCase = get<ObserveImageQualityUseCase>()
        val focusedCardZoom = get<ObserveTvFocusedCardZoomUseCase>().invoke()

        setContent {
            val notificationPermissionLauncher =
                rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    downloadNotificationPermissionLogger.i {
                        if (granted) {
                            "stage=notification-permission event=result-granted"
                        } else {
                            "stage=notification-permission event=result-denied"
                        }
                    }
                }
            val requestDownloadNotificationPermission = {
                when {
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ->
                        downloadNotificationPermissionLogger.i {
                            "stage=notification-permission event=skipped-below-33"
                        }

                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED ->
                        downloadNotificationPermissionLogger.i {
                            "stage=notification-permission event=skipped-already-granted"
                        }

                    else -> {
                        downloadNotificationPermissionLogger.i {
                            "stage=notification-permission event=request-launched"
                        }
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            val appTheme by observeAppThemeUseCase().collectAsStateWithLifecycle()
            val tileSize by observeTileSizeUseCase().collectAsStateWithLifecycle()
            val imageQuality by observeImageQualityUseCase().collectAsStateWithLifecycle()
            val focusZoomEnabled by focusedCardZoom.collectAsStateWithLifecycle()

            JellyScopeTheme(theme = appTheme.toAppColorTheme()) {
                CompositionLocalProvider(
                    LocalTileScale provides tvTileScaleFor(tileSize),
                    LocalImageDecodeScale provides imageQuality.decodeScale,
                    LocalTvFocusZoomEnabled provides focusZoomEnabled,
                    LocalDetailFocusZoomEnabled provides focusZoomEnabled,
                    LocalDetailInteractionMode provides DetailInteractionMode.Dpad,
                ) {
                    TvApp(
                        observeSessionStateUseCase = observeSessionStateUseCase,
                        delivery = delivery,
                        requestDownloadNotificationPermission = requestDownloadNotificationPermission,
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        delivery.save(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        delivery.receive(intent)
    }
}

internal val tvPlaybackLinkLogger = diagnosticLogger(DiagnosticTag.TvPlaybackLink)
private val downloadNotificationPermissionLogger = diagnosticLogger(DiagnosticTag.DownloadNotificationPermission)

@Composable
private fun TvApp(
    observeSessionStateUseCase: ObserveSessionStateUseCase,
    delivery: TvPlaybackLinkDelivery,
    requestDownloadNotificationPermission: () -> Unit,
) {
    val sessionStates = observeSessionStateUseCase()
    val sessionState = sessionStates.collectAsStateWithLifecycle().value
    var visitingDemo by remember(sessionState is SessionState.LoggedOut) { mutableStateOf(false) }
    val watchNext = koinInject<WatchNextScheduler>()
    TvMediaEntry(
        delivery = delivery,
        sessions = sessionStates,
        state = sessionState,
        visitingDemo = visitingDemo,
        onPlaybackStopped = { watchNext.enqueueImmediate() },
    ) { accountEntry ->
        when (val state = sessionState) {
            SessionState.Restoring -> {
                TvSafeAreaContent {
                    TvSpinner(modifier = Modifier.align(Alignment.Center))
                }
            }
            is SessionState.LoggedOut -> {
                var validatedServerInfo by remember { mutableStateOf<ServerInfo?>(null) }
                var returnedFromDemo by remember { mutableStateOf(false) }
                if (visitingDemo) {
                    Box(Modifier.fillMaxSize().background(LocalAppBackgroundBrush.current)) {
                        DemoVisitHost(
                            onExit = {
                                returnedFromDemo = true
                                visitingDemo = false
                            },
                            dpad = true,
                        ) { visit, exit ->
                            TvLoggedInApp(TvAppEntry.Demo(visit, onExit = exit))
                        }
                    }
                } else {
                    AmbientLaunchScaffold(
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        imeAware = false,
                    ) {
                        TvSafeAreaContent(drawAppBackground = false) {
                            TvRouteScope(Unit) {
                                val serverInfo = validatedServerInfo
                                if (serverInfo == null) {
                                    TvServerEntryScreen(
                                        initialServerUrl = state.serverUrl ?: TvDeveloperConfig.SERVER_URL.ifBlank { null },
                                        onServerValidated = {
                                            if (!visitingDemo) {
                                                returnedFromDemo = false
                                                validatedServerInfo = it
                                            }
                                        },
                                        onTryDemo = {
                                            validatedServerInfo = null
                                            visitingDemo = true
                                        },
                                        focusDemoOnEntry = returnedFromDemo,
                                    )
                                } else {
                                    TvRouteScope(serverInfo) {
                                        TvLoginScreen(
                                            serverInfo = serverInfo,
                                            sessionState = sessionStates,
                                            onBackToServer = { validatedServerInfo = null },
                                            prefillUsername = TvDeveloperConfig.USERNAME,
                                            prefillPassword = TvDeveloperConfig.PASSWORD,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            is SessionState.LoggedIn -> {
                val context = LocalContext.current
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                val account = state.session.accountIdentity()
                LaunchedEffect(lifecycle, account, state.boundaryEpoch) {
                    lifecycle.withResumed {
                        val current = sessionStates.value
                        if (current is SessionState.LoggedIn &&
                            current.session.accountIdentity() == account &&
                            current.boundaryEpoch == state.boundaryEpoch
                        ) {
                            (context.applicationContext as TvApplication).startSignedInForegroundWork()
                            runCatching { watchNext.schedulePeriodic() }
                            runCatching { watchNext.enqueueImmediate() }
                        }
                    }
                }
                key(account, state.boundaryEpoch) {
                    InstallJellyfinImageLoader(
                        httpClient = koinInject(),
                        serverScopedStoreRegistry = koinInject(),
                        accountIdentity = account,
                        boundaryEpoch = state.boundaryEpoch,
                    )
                    CompositionLocalProvider(LocalDownloadNotificationPermissionRequester provides requestDownloadNotificationPermission) {
                        TvLoggedInApp(checkNotNull(accountEntry))
                    }
                }
            }
        }
    }
}
