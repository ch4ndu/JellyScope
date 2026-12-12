// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.jellyscope.core.domain.action.RefreshParentalRatingAction
import com.jellyscope.core.domain.model.ServerInfo
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.usecase.ObserveAppThemeUseCase
import com.jellyscope.core.domain.usecase.ObserveSessionStateUseCase
import com.jellyscope.ui.component.SafeAreaContent
import com.jellyscope.ui.component.dismissKeyboardOnTap
import com.jellyscope.ui.component.launch.AmbientLaunchScaffold
import com.jellyscope.ui.component.rememberScopedViewModelStoreOwner
import com.jellyscope.ui.demo.DemoVisitHost
import com.jellyscope.ui.image.InstallJellyfinImageLoader
import com.jellyscope.ui.navigation.InitialDetailNavigationEvent
import com.jellyscope.ui.navigation.LoggedInNavHost
import com.jellyscope.ui.platform.LocalPlatformCapabilities
import com.jellyscope.ui.screen.home.SessionRestoringContent
import com.jellyscope.ui.screen.login.LoginScreen
import com.jellyscope.ui.screen.serverentry.ServerEntryScreen
import com.jellyscope.ui.theme.JellyScopeTheme
import com.jellyscope.ui.theme.toAppColorTheme
import org.koin.compose.koinInject

/**
 * Shared application root for theme, session restoration, authentication, navigation, and
 * account-scoped deep links. Platform roots own only DI and platform window setup. Detail events
 * are acknowledged after route installation so repeated deliveries remain distinct without
 * replaying across an account boundary.
 */
@Composable
fun JellyScopeApp(
    initialServerUrl: String? = null,
    prefillUsername: String = "",
    prefillPassword: String = "",
    initialPlaybackItemId: String? = null,
    initialDetailItemId: String? = null,
    initialDetailEvent: InitialDetailNavigationEvent? = null,
    onInitialDetailEventConsumed: (Long) -> Unit = {},
    onDetailNavigationBoundaryChanged: (
        accountIdentity: com.jellyscope.core.domain.model.AccountIdentity?,
        boundaryEpoch: Long?,
    ) -> Unit = { _, _ -> },
) {
    val observeAppThemeUseCase = koinInject<ObserveAppThemeUseCase>()
    val appTheme by observeAppThemeUseCase().collectAsStateWithLifecycle()

    JellyScopeTheme(theme = appTheme.toAppColorTheme()) {
        val observeSessionStateUseCase = koinInject<ObserveSessionStateUseCase>()
        val sessionStates = observeSessionStateUseCase()
        val sessionState by sessionStates.collectAsStateWithLifecycle()
        var validatedServerInfo by remember { mutableStateOf<ServerInfo?>(null) }

        when (val state = sessionState) {
            SessionState.Restoring ->
                SafeAreaContent {
                    SessionRestoringContent()
                }
            is SessionState.LoggedOut -> {
                var visitingDemo by remember { mutableStateOf(false) }
                val serverInfo = validatedServerInfo
                if (visitingDemo) {
                    DemoVisitHost(onExit = { visitingDemo = false }) { visit, exit ->
                        LoggedInNavHost(visit = visit, onExit = exit)
                    }
                } else {
                    SideEffect { onDetailNavigationBoundaryChanged(null, null) }
                    val entryOwner = rememberScopedViewModelStoreOwner(Unit)
                    AmbientLaunchScaffold(modifier = Modifier.dismissKeyboardOnTap()) {
                        if (serverInfo == null) {
                            CompositionLocalProvider(LocalViewModelStoreOwner provides entryOwner) {
                                ServerEntryScreen(
                                    initialServerUrl = state.serverUrl ?: initialServerUrl,
                                    onServerValidated = { if (!visitingDemo) validatedServerInfo = it },
                                    onTryDemo = {
                                        validatedServerInfo = null
                                        visitingDemo = true
                                    },
                                )
                            }
                        } else {
                            val loginOwner = rememberScopedViewModelStoreOwner(serverInfo)
                            CompositionLocalProvider(LocalViewModelStoreOwner provides loginOwner) {
                                LoginScreen(
                                    serverInfo = serverInfo,
                                    sessionState = sessionStates,
                                    onBackToServer = { validatedServerInfo = null },
                                    prefillUsername = prefillUsername,
                                    prefillPassword = prefillPassword,
                                )
                            }
                        }
                    }
                }
            }
            is SessionState.LoggedIn -> {
                val platformCapabilities = LocalPlatformCapabilities.current
                val refreshParentalRatingAction = koinInject<RefreshParentalRatingAction>()
                SideEffect {
                    validatedServerInfo = null
                    onDetailNavigationBoundaryChanged(state.session.accountIdentity(), state.boundaryEpoch)
                }
                LaunchedEffect(
                    state.session.accountIdentity(),
                    state.boundaryEpoch,
                    platformCapabilities.supportsKidsPlayback,
                ) {
                    if (platformCapabilities.supportsKidsPlayback) {
                        refreshParentalRatingAction(
                            expectedSession = state.session,
                            expectedBoundaryEpoch = state.boundaryEpoch,
                        )
                    }
                }
                key(state.session.accountIdentity(), state.boundaryEpoch) {
                    InstallJellyfinImageLoader(
                        httpClient = koinInject(),
                        serverScopedStoreRegistry = koinInject(),
                        accountIdentity = state.session.accountIdentity(),
                        boundaryEpoch = state.boundaryEpoch,
                    )
                    LoggedInNavHost(
                        session = state.session,
                        boundaryEpoch = state.boundaryEpoch,
                        onLogoutComplete = { validatedServerInfo = null },
                        initialPlaybackItemId = initialPlaybackItemId,
                        initialDetailItemId = initialDetailItemId,
                        initialDetailEvent = initialDetailEvent,
                        onInitialDetailEventConsumed = onInitialDetailEventConsumed,
                    )
                }
            }
        }
    }
}
