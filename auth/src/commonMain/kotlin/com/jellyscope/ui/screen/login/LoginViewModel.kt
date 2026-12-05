// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.domain.action.AuthError
import com.jellyscope.core.domain.action.LoginAction
import com.jellyscope.core.domain.model.ServerInfo
import com.jellyscope.core.domain.model.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LoginViewModel(
    serverInfo: ServerInfo,
    initialUsername: String,
    initialPassword: String,
    private val loginAction: LoginAction,
    private val workDispatcher: CoroutineDispatcher = platformIoDispatcher(),
) : ViewModel() {
    private val _state =
        MutableStateFlow(
            LoginUiState(
                serverInfo = serverInfo,
                username = initialUsername,
                password = initialPassword,
            ),
        )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun accept(intent: LoginIntent) {
        when (intent) {
            is LoginIntent.UpdateUsername -> reduce(LoginChange.UsernameChanged(intent.username))
            is LoginIntent.UpdatePassword -> reduce(LoginChange.PasswordChanged(intent.password))
        }
    }

    private fun reduce(change: LoginChange) {
        _state.update { current -> reduceLogin(current, change) }
    }

    fun startQuickConnect(
        quickConnect: QuickConnectViewModel,
        sessionState: StateFlow<SessionState>,
    ) {
        if (!_state.value.isSubmitting && sessionState.value is SessionState.LoggedOut) {
            quickConnect.accept(QuickConnectIntent.Start)
        }
    }

    fun submit(
        quickConnect: QuickConnectViewModel,
        sessionState: StateFlow<SessionState>,
    ) {
        val current = _state.value
        if (current.isSubmitting ||
            sessionState.value !is SessionState.LoggedOut ||
            quickConnect.state.value == QuickConnectUiState.Success
        ) {
            return
        }

        reduce(LoginChange.SubmitStarted)
        val polling = quickConnect.cancelPolling()
        viewModelScope.launch {
            val result =
                try {
                    // The poll may have entered the repository's commit before cancellation.
                    polling?.join()
                    if (sessionState.value !is SessionState.LoggedOut) return@launch

                    withContext(workDispatcher) {
                        loginAction(
                            current.serverInfo.serverUrl,
                            current.username,
                            current.password,
                        )
                    }
                } catch (cancellation: CancellationException) {
                    reduce(LoginChange.SubmitCancelled)
                    throw cancellation
                }
            result.fold(
                onSuccess = { reduce(LoginChange.SubmitSucceeded) },
                onFailure = { throwable ->
                    reduce(LoginChange.SubmitFailed(throwable.toLoginError()))
                    startQuickConnect(quickConnect, sessionState)
                },
            )
        }
    }

    override fun onCleared() {
        _state.update { it.copy(password = "") }
        super.onCleared()
    }
}

private fun Throwable.toLoginError(): LoginError =
    when (this) {
        AuthError.InvalidCredentials -> LoginError.InvalidCredentials
        AuthError.NotReachable -> LoginError.NotReachable
        else -> LoginError.ServerError
    }
