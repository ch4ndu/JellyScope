// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.login

import com.jellyscope.core.data.repository.AuthRepository
import com.jellyscope.core.domain.action.AuthError
import com.jellyscope.core.domain.action.LoginAction
import com.jellyscope.core.domain.action.QuickConnectLoginAction
import com.jellyscope.core.domain.action.SessionRemovalAuthorization
import com.jellyscope.core.domain.model.ServerInfo
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LoginViewModelTest {
    @Test
    fun submitClearsPasswordWithoutRestartingQuickConnectOnSuccess() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val loginResult = CompletableDeferred<Result<Session>>()
                val repository = FakeAuthRepository(loginResult)
                val sessionState = MutableStateFlow<SessionState>(SessionState.LoggedOut(null))
                val quickConnect = QuickConnectViewModel(serverInfo, QuickConnectLoginAction(repository), dispatcher)
                val viewModel =
                    LoginViewModel(
                        initialUsername = "",
                        initialPassword = "",
                        serverInfo = serverInfo,
                        loginAction = LoginAction(repository),
                        workDispatcher = dispatcher,
                    )

                viewModel.startQuickConnect(quickConnect, sessionState)
                runCurrent()
                assertIs<QuickConnectUiState.Error>(quickConnect.state.value)
                viewModel.accept(LoginIntent.UpdateUsername("demo-user"))
                viewModel.accept(LoginIntent.UpdatePassword("pw"))
                viewModel.submit(quickConnect, sessionState)
                viewModel.submit(quickConnect, sessionState)
                viewModel.startQuickConnect(quickConnect, sessionState)

                assertTrue(viewModel.state.value.isSubmitting)
                runCurrent()
                assertEquals(1, repository.loginCalls)
                assertEquals(QuickConnectUiState.Idle, quickConnect.state.value)

                sessionState.value = SessionState.LoggedIn(session)
                loginResult.complete(Result.success(session))
                advanceUntilIdle()

                assertFalse(viewModel.state.value.isSubmitting)
                assertEquals("", viewModel.state.value.password)
                assertEquals(null, viewModel.state.value.error)
                assertEquals(QuickConnectUiState.Idle, quickConnect.state.value)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun repeatedSubmitFailureRestartsQuickConnectAfterEachAttempt() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val loginResult =
                    CompletableDeferred<Result<Session>>(
                        Result.failure(AuthError.InvalidCredentials),
                    )
                val repository = FakeAuthRepository(loginResult)
                val sessionState = MutableStateFlow<SessionState>(SessionState.LoggedOut(null))
                val quickConnect = QuickConnectViewModel(serverInfo, QuickConnectLoginAction(repository), dispatcher)
                val viewModel =
                    LoginViewModel(
                        initialUsername = "",
                        initialPassword = "",
                        serverInfo = serverInfo,
                        loginAction = LoginAction(repository),
                        workDispatcher = dispatcher,
                    )

                repeat(2) {
                    viewModel.submit(quickConnect, sessionState)
                    assertEquals(QuickConnectUiState.Idle, quickConnect.state.value)
                    advanceUntilIdle()

                    assertFalse(viewModel.state.value.isSubmitting)
                    assertEquals(LoginError.InvalidCredentials, viewModel.state.value.error)
                    assertIs<QuickConnectUiState.Error>(quickConnect.state.value)
                }
                assertEquals(2, repository.loginCalls)
            } finally {
                Dispatchers.resetMain()
            }
        }
}

private class FakeAuthRepository(
    private val loginResult: CompletableDeferred<Result<Session>>,
) : AuthRepository {
    var loginCalls = 0
        private set

    override suspend fun validateServer(input: String): Result<ServerInfo> = Result.success(serverInfo)

    override suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<Session> {
        loginCalls++
        return loginResult.await()
    }

    override suspend fun logout(authorization: SessionRemovalAuthorization): Result<Unit> = Result.success(Unit)
}

private val serverInfo =
    ServerInfo(
        serverUrl = "https://jellyfin.example",
        serverId = "server-1",
        serverName = "Home Jellyfin",
        version = "10.10.0",
        productName = "Jellyfin Server",
    )

private val session =
    Session(
        serverUrl = "https://jellyfin.example",
        serverId = "server-1",
        serverName = "Home Jellyfin",
        userId = "user-1",
        userName = "Demo User",
        accessToken = "token-1",
        deviceId = "device-1",
    )
