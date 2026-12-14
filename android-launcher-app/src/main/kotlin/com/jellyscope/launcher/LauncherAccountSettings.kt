// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.action.ValidateServerAction
import com.jellyscope.core.domain.model.ServerInfo
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.tv.ui.TvLoginScreen
import com.jellyscope.tv.ui.TvRouteScope
import com.jellyscope.tv.ui.TvSafeAreaContent
import com.jellyscope.tv.ui.TvServerEntryScreen
import com.jellyscope.ui.component.AdaptiveSpinner
import com.jellyscope.ui.component.launch.AmbientLaunchScaffold
import com.jellyscope.ui.screen.login.LoginViewModel
import com.jellyscope.ui.screen.login.QuickConnectViewModel
import kotlinx.coroutines.job
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun LauncherAccountLogin(
    launcher: State<LauncherUiState>,
    loginVisit: Int,
    model: LauncherViewModel,
) {
    val sessions = koinInject<SessionRepository>()
    val owner = remember { sessions.sessionState.value as? SessionState.LoggedIn }
    val serverUrl by remember(launcher) { derivedStateOf(structuralEqualityPolicy()) { launcher.value.serverUrl } }
    val savedUrl = serverUrl.takeIf { it.isNotBlank() }
    var checkingSaved by remember { mutableStateOf(owner != null && savedUrl != null) }
    var server by remember { mutableStateOf<ServerInfo?>(null) }
    var wrongServer by remember { mutableStateOf(false) }

    fun select(candidate: ServerInfo) {
        wrongServer = owner != null && (candidate.serverId != owner.session.serverId || candidate.serverUrl != owner.session.serverUrl)
        if (!wrongServer && candidate != server && model.isLoginVisit(loginVisit)) {
            if (server != null) model.cancelLoginWork()
            server = candidate
        }
    }

    val cancelLogin = { model.accept(LauncherIntent.CancelLogin(loginVisit)) }
    BackHandler(onBack = cancelLogin)
    AmbientLaunchScaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), imeAware = false) {
        TvSafeAreaContent(drawAppBackground = false) {
            val selected = server
            when {
                checkingSaved && savedUrl != null -> {
                    val validate = koinInject<ValidateServerAction>()
                    LaunchedEffect(savedUrl) {
                        validate(savedUrl).getOrNull()?.let(::select)
                        checkingSaved = false
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AdaptiveSpinner() }
                }
                selected == null ->
                    TvRouteScope("server") {
                        Column {
                            if (wrongServer) Text(stringResource(R.string.recovery_server_mismatch))
                            TvServerEntryScreen(initialServerUrl = savedUrl, onServerValidated = ::select, showEmptyDiscovery = true)
                        }
                    }
                else ->
                    key(selected) {
                        TvRouteScope(selected) {
                            val username = owner?.session?.userName.orEmpty()
                            val password = koinViewModel<LoginViewModel>(parameters = { parametersOf(selected, username, "", owner) })
                            val quickConnect = koinViewModel<QuickConnectViewModel>(parameters = { parametersOf(selected, owner) })
                            val jobs =
                                remember(password, quickConnect) {
                                    listOf(password.viewModelScope.coroutineContext.job, quickConnect.viewModelScope.coroutineContext.job)
                                }
                            var ready by remember(jobs) { mutableStateOf(false) }
                            DisposableEffect(jobs) { onDispose { jobs.forEach { it.cancel() } } }
                            LaunchedEffect(jobs) { ready = model.attachLogin(loginVisit, jobs) }
                            if (ready) {
                                TvLoginScreen(
                                    serverInfo = selected,
                                    sessionState = sessions.sessionState,
                                    onBackToServer = cancelLogin,
                                    prefillUsername = username,
                                    prefillPassword = "",
                                    modifier = Modifier.credentialBack(cancelLogin),
                                    viewModel = password,
                                    quickConnectViewModel = quickConnect,
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AdaptiveSpinner() }
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun Modifier.credentialBack(onCancel: () -> Unit): Modifier {
    val view = LocalView.current
    var cancelDownTime by remember { mutableStateOf<Long?>(null) }
    return onPreviewKeyEvent { event ->
        if (event.key != Key.Back) return@onPreviewKeyEvent false
        val key = event.nativeKeyEvent
        when (event.type) {
            KeyEventType.KeyDown -> {
                if (key.repeatCount > 0) return@onPreviewKeyEvent true
                // The IME can dismiss itself without ending editing. Let the field handle only a visible keyboard.
                val imeVisible = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
                cancelDownTime = if (imeVisible) null else key.downTime
                !imeVisible
            }
            KeyEventType.KeyUp -> {
                val cancel = cancelDownTime == key.downTime && !key.isCanceled
                cancelDownTime = null
                if (cancel) onCancel()
                true
            }
            else -> false
        }
    }
}
