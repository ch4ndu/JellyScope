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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.jellyscope.tv.ui.TvSettingsDetailDialog
import com.jellyscope.tv.watchnext.EXTRA_ACCOUNT_PAYLOAD
import com.jellyscope.tv.watchnext.EXTRA_ITEM_ID
import com.jellyscope.tv.watchnext.WatchNextScheduler
import com.jellyscope.ui.adaptive.LocalTileScale
import com.jellyscope.ui.adaptive.tvTileScaleFor
import com.jellyscope.ui.component.LocalImageDecodeScale
import com.jellyscope.ui.component.launch.AmbientLaunchScaffold
import com.jellyscope.ui.demo.DemoScreen
import com.jellyscope.ui.image.InstallJellyfinImageLoader
import com.jellyscope.ui.platform.LocalDownloadNotificationPermissionRequester
import com.jellyscope.ui.screen.detail.DetailInteractionMode
import com.jellyscope.ui.screen.detail.LocalDetailFocusZoomEnabled
import com.jellyscope.ui.screen.detail.LocalDetailInteractionMode
import com.jellyscope.ui.theme.JellyScopeTheme
import com.jellyscope.ui.theme.toAppColorTheme
import org.koin.android.ext.android.get
import org.koin.compose.koinInject
import com.jellyscope.ui.component.AdaptiveSpinner as TvSpinner

class MainActivity : ComponentActivity() {
    private var pendingPlaybackLink by mutableStateOf<TvPlaybackLink?>(null)
    private var deliveryGeneration by mutableLongStateOf(0L)
    private var ordinaryLaunch by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingPlaybackLink = intent.mediaLink()
        deliveryGeneration = savedInstanceState?.getLong(STATE_DELIVERY_GENERATION) ?: 0L
        // Restore an earlier warm-launch signal; null consumed data never creates one here.
        ordinaryLaunch = savedInstanceState?.getBoolean(STATE_ORDINARY_LAUNCH) == true && pendingPlaybackLink == null
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT),
        )

        // Only lightweight startup state is resolved for the first frame; the
        // HTTP client and store registry resolve lazily in the LoggedIn branch
        // so cold start never builds them on the main thread.
        val observeSessionStateUseCase = get<ObserveSessionStateUseCase>()
        val observeAppThemeUseCase = get<ObserveAppThemeUseCase>()
        val observeTileSizeUseCase = get<ObserveTileSizeUseCase>()
        val observeImageQualityUseCase = get<ObserveImageQualityUseCase>()
        val tvUiPreferencesStore = get<TvUiPreferencesStore>()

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
            val focusZoomEnabled by tvUiPreferencesStore.focusedCardZoomEnabled.collectAsStateWithLifecycle()

            JellyScopeTheme(theme = appTheme.toAppColorTheme()) {
                CompositionLocalProvider(
                    LocalTileScale provides tvTileScaleFor(tileSize),
                    LocalImageDecodeScale provides imageQuality.decodeScale,
                    LocalTvFocusZoomEnabled provides focusZoomEnabled,
                    LocalDetailFocusZoomEnabled provides focusZoomEnabled,
                    LocalDetailInteractionMode provides DetailInteractionMode.Dpad,
                    LocalDownloadNotificationPermissionRequester provides requestDownloadNotificationPermission,
                ) {
                    TvApp(
                        observeSessionStateUseCase = observeSessionStateUseCase,
                        pendingPlaybackLink = pendingPlaybackLink,
                        deliveryGeneration = deliveryGeneration,
                        ordinaryLaunch = ordinaryLaunch,
                        onPlaybackLinkHandled = { handled ->
                            // A newer intent may arrive before Compose updates the running effect.
                            if (pendingPlaybackLink !== handled) {
                                false
                            } else {
                                pendingPlaybackLink = null
                                // A consumed launch must not replay after Activity recreation.
                                setIntent(
                                    Intent(intent).apply {
                                        data = null
                                        removeExtra(EXTRA_ACCOUNT_PAYLOAD)
                                        removeExtra(EXTRA_ITEM_ID)
                                    },
                                )
                                true
                            }
                        },
                        onExternalEntryFinished = { expectedGeneration ->
                            if (deliveryGeneration == expectedGeneration && pendingPlaybackLink == null) {
                                tvPlaybackLinkLogger.i { "stage=media-entry event=finished" }
                                this@MainActivity.finish()
                            }
                        },
                        onPlaybackStopped = { WatchNextScheduler.enqueueImmediate(this@MainActivity) },
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(STATE_DELIVERY_GENERATION, deliveryGeneration)
        outState.putBoolean(STATE_ORDINARY_LAUNCH, ordinaryLaunch)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deliveryGeneration += 1L
        pendingPlaybackLink = intent.mediaLink()
        // Invalid or unrelated URI deliveries are ordinary launches too. Recreation is not.
        ordinaryLaunch = pendingPlaybackLink == null
    }
}

private const val STATE_DELIVERY_GENERATION = "tv.media.deliveryGeneration"
private const val STATE_ORDINARY_LAUNCH = "tv.media.ordinaryLaunch"

private val downloadNotificationPermissionLogger = diagnosticLogger(DiagnosticTag.DownloadNotificationPermission)

@Composable
private fun TvApp(
    observeSessionStateUseCase: ObserveSessionStateUseCase,
    pendingPlaybackLink: TvPlaybackLink?,
    deliveryGeneration: Long,
    ordinaryLaunch: Boolean,
    onPlaybackLinkHandled: (TvPlaybackLink) -> Boolean,
    onExternalEntryFinished: (Long) -> Unit,
    onPlaybackStopped: () -> Unit,
) {
    val sessionStates = observeSessionStateUseCase()
    val sessionState by sessionStates.collectAsStateWithLifecycle()
    // A notice belongs only to this full session state, including logout and epoch transitions.
    var playbackRejection by remember(sessionState) { mutableStateOf<TvPlaybackLinkRejection?>(null) }

    when (val state = sessionState) {
        SessionState.Restoring -> {
            TvSafeAreaContent {
                TvSpinner(modifier = Modifier.align(Alignment.Center))
            }
        }
        is SessionState.LoggedOut -> {
            var validatedServerInfo by remember { mutableStateOf<ServerInfo?>(null) }
            var visitingDemo by remember { mutableStateOf(false) }
            var returnedFromDemo by remember { mutableStateOf(false) }
            LaunchedEffect(pendingPlaybackLink, state) {
                if (pendingPlaybackLink != null &&
                    observeSessionStateUseCase().value == state &&
                    onPlaybackLinkHandled(pendingPlaybackLink)
                ) {
                    tvPlaybackLinkLogger.i { "stage=playback-link event=rejected reason=logged-out" }
                    playbackRejection = TvPlaybackLinkRejection.LoginRequired
                }
            }
            if (visitingDemo) {
                TvSafeAreaContent {
                    DemoScreen(dpad = true, onExit = {
                        returnedFromDemo = true
                        visitingDemo = false
                    })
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
            LaunchedEffect(state.session.serverId, state.session.userId, state.boundaryEpoch) {
                WatchNextScheduler.enqueueImmediate(context)
            }
            val acceptedPlaybackLink =
                pendingPlaybackLink?.takeIf { link ->
                    link.serverId == state.session.serverId && link.userId == state.session.userId
                }
            LaunchedEffect(pendingPlaybackLink, state) {
                if (pendingPlaybackLink != null &&
                    acceptedPlaybackLink == null &&
                    observeSessionStateUseCase().value == state &&
                    onPlaybackLinkHandled(pendingPlaybackLink)
                ) {
                    tvPlaybackLinkLogger.i { "stage=playback-link event=rejected reason=account-mismatch" }
                    playbackRejection = TvPlaybackLinkRejection.AccountMismatch
                }
            }
            key(state.session.accountIdentity(), state.boundaryEpoch) {
                InstallJellyfinImageLoader(
                    httpClient = koinInject(),
                    serverScopedStoreRegistry = koinInject(),
                    accountIdentity = state.session.accountIdentity(),
                    boundaryEpoch = state.boundaryEpoch,
                )
                TvLoggedInApp(
                    session = state.session,
                    boundaryEpoch = state.boundaryEpoch,
                    pendingPlaybackLink = acceptedPlaybackLink,
                    deliveryGeneration = deliveryGeneration,
                    ordinaryLaunch = ordinaryLaunch,
                    onPlaybackLinkHandled = { link ->
                        val handled = onPlaybackLinkHandled(link)
                        if (handled) playbackRejection = null
                        handled
                    },
                    onPlaybackLinkRejected = { playbackRejection = it },
                    onExternalEntryFinished = onExternalEntryFinished,
                    onPlaybackStopped = onPlaybackStopped,
                )
            }
        }
    }
    playbackRejection?.takeIf { pendingPlaybackLink == null }?.let { rejection ->
        val (title, detail) =
            when (rejection) {
                TvPlaybackLinkRejection.LoginRequired ->
                    R.string.tv_playback_link_login_title to R.string.tv_playback_link_login_message
                TvPlaybackLinkRejection.AccountMismatch ->
                    R.string.tv_playback_link_account_title to R.string.tv_playback_link_account_message
                TvPlaybackLinkRejection.PlayerActive ->
                    R.string.tv_playback_link_active_title to R.string.tv_playback_link_active_message
            }
        TvSettingsDetailDialog(
            title = stringResource(title),
            detail = stringResource(detail),
            onDismiss = { playbackRejection = null },
        )
    }
}
