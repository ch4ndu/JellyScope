// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.domain.action.AuthError
import com.jellyscope.core.domain.action.QuickConnectLoginAction
import com.jellyscope.core.domain.model.QuickConnectCode
import com.jellyscope.core.domain.model.QuickConnectLoginUpdate
import com.jellyscope.core.domain.model.ServerInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class QuickConnectViewModel(
    private val serverInfo: ServerInfo,
    private val quickConnectLoginAction: QuickConnectLoginAction,
    private val workDispatcher: CoroutineDispatcher = platformIoDispatcher(),
) : ViewModel() {
    private val _state = MutableStateFlow<QuickConnectUiState>(QuickConnectUiState.Idle)
    val state: StateFlow<QuickConnectUiState> = _state.asStateFlow()

    private var job: Job? = null

    fun accept(intent: QuickConnectIntent) {
        when (intent) {
            QuickConnectIntent.Start -> start()
            QuickConnectIntent.Cancel -> cancelPolling()
        }
    }

    private fun reduce(change: QuickConnectChange) {
        _state.update { current -> reduceQuickConnect(current, change) }
    }

    private fun start() {
        if (job?.isActive == true || _state.value == QuickConnectUiState.Success) {
            return
        }

        reduce(QuickConnectChange.Cancelled)
        job =
            viewModelScope.launch {
                quickConnectLoginAction(serverInfo).distinctUntilChanged().flowOn(workDispatcher).collect { result ->
                    result.fold(
                        onSuccess = { update ->
                            reduce(QuickConnectChange.Updated(update.toUiState()))
                        },
                        onFailure = { throwable ->
                            reduce(QuickConnectChange.Updated(QuickConnectUiState.Error(throwable.toUiError())))
                        },
                    )
                }
            }
    }

    internal fun cancelPolling(): Job? {
        val previous = job
        previous?.cancel()
        job = null
        reduce(QuickConnectChange.Cancelled)
        return previous
    }

    override fun onCleared() {
        cancelPolling()
        super.onCleared()
    }
}

private fun QuickConnectLoginUpdate.toUiState(): QuickConnectUiState =
    when (this) {
        is QuickConnectLoginUpdate.CodeAvailable -> code.toCodeShownState()
        is QuickConnectLoginUpdate.Polling -> code.toPollingState()
        is QuickConnectLoginUpdate.Success -> QuickConnectUiState.Success
    }

private fun QuickConnectCode.toCodeShownState(): QuickConnectUiState.CodeShown =
    QuickConnectUiState.CodeShown(
        secret = secret,
        code = code,
        displayCode = code.formatQuickConnectCode(),
    )

private fun QuickConnectCode.toPollingState(): QuickConnectUiState.Polling =
    QuickConnectUiState.Polling(
        secret = secret,
        code = code,
        displayCode = code.formatQuickConnectCode(),
    )

private fun Throwable.toUiError(): QuickConnectUiError =
    when (this) {
        AuthError.QuickConnectExpired -> QuickConnectUiError.Expired
        AuthError.QuickConnectUnavailable -> QuickConnectUiError.Unavailable
        else -> QuickConnectUiError.ServerError
    }

private fun String.formatQuickConnectCode(): String = chunked(QUICK_CONNECT_CODE_GROUP_SIZE).joinToString(" ")

private const val QUICK_CONNECT_CODE_GROUP_SIZE = 3
