// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.domain.action.AddAccountAction
import com.jellyscope.core.domain.action.AuthError
import com.jellyscope.core.domain.action.SessionRemovalAuthorization
import com.jellyscope.core.domain.action.SessionRemovalError
import com.jellyscope.core.domain.action.SessionRemovalScope
import com.jellyscope.core.domain.action.SignOutAccountAction
import com.jellyscope.core.domain.action.SwitchAccountAction
import com.jellyscope.core.domain.model.AccountSession
import com.jellyscope.core.domain.model.DownloadRemovalPreview
import com.jellyscope.core.domain.usecase.DownloadRemovalAuthorizationIssuer
import com.jellyscope.core.domain.usecase.DownloadRemovalPreviewReader
import com.jellyscope.core.domain.usecase.DownloadRemovalPreviewReleaser
import com.jellyscope.core.domain.usecase.ObserveAccountsUseCase
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AccountViewModel(
    observeAccountsUseCase: ObserveAccountsUseCase,
    private val addAccountAction: AddAccountAction,
    private val switchAccountAction: SwitchAccountAction,
    private val signOutAccountAction: SignOutAccountAction,
    private val getDownloadRemovalPreviewUseCase: DownloadRemovalPreviewReader? = null,
    private val issueDownloadRemovalAuthorizationUseCase: DownloadRemovalAuthorizationIssuer? = null,
    private val releaseDownloadRemovalPreviewUseCase: DownloadRemovalPreviewReleaser? = null,
    private val workDispatcher: CoroutineDispatcher = platformIoDispatcher(),
) : ViewModel() {
    private val accounts = observeAccountsUseCase()
    private var owner = accounts.value.singleOrNull { it.isActive }?.let(::accountIdentity)
    private val _state = MutableStateFlow(AccountUiState())
    val state: StateFlow<AccountUiState> = _state.asStateFlow()
    private var removalJob: Job? = null
    private var confirmation: CompletableDeferred<Unit>? = null

    private fun reduce(change: AccountChange) {
        _state.update { current -> reduceAccount(current, change) }
    }

    fun accept(intent: AccountIntent) {
        if (intent != AccountIntent.DismissPendingRemoval) {
            val active = accounts.value.singleOrNull { it.isActive }
            if (!viewModelScope.isActive || active == null || accountIdentity(active) != owner) {
                accountLogger.i { "stage=account-command event=rejected reason=stale-owner" }
                return
            }
        }
        when (intent) {
            is AccountIntent.AddAccount -> addAccount(intent.serverUrl, intent.username, intent.password)
            is AccountIntent.SwitchTo -> switchTo(intent.accountId)
            is AccountIntent.SignOut -> signOut(intent.accountId)
            AccountIntent.ConfirmPendingRemoval -> confirmation?.complete(Unit)
            AccountIntent.DismissPendingRemoval -> {
                val job = removalJob ?: return
                if (!job.isActive) return
                val phase =
                    when {
                        _state.value.isLoadingRemovalPreview -> "loading"
                        confirmation != null -> "confirmation"
                        else -> "settling"
                    }
                accountLogger.i { "stage=account-removal event=dismissed state=$phase" }
                job.cancel()
            }
        }
    }

    init {
        viewModelScope.launch {
            accounts.collect { current ->
                // The first active account owns this visit even while a switch remounts Settings.
                if (owner == null) owner = current.singleOrNull { it.isActive }?.let(::accountIdentity)
                reduce(AccountChange.AccountsObserved(current))
            }
        }
    }

    private fun addAccount(
        serverUrl: String,
        username: String,
        password: String,
    ) {
        if (_state.value.isAddingAccount) {
            return
        }

        viewModelScope.launch {
            reduce(AccountChange.AddStarted)
            val result =
                withContext(workDispatcher) {
                    addAccountAction(
                        serverUrl = serverUrl,
                        username = username,
                        password = password,
                    )
                }
            reduce(AccountChange.AddFinished(result.exceptionOrNull()?.toUiError()))
        }
    }

    private fun switchTo(accountId: String) {
        if (_state.value.switchingAccountId != null) {
            return
        }

        viewModelScope.launch {
            reduce(AccountChange.SwitchStarted(accountId))
            val result = withContext(workDispatcher) { switchAccountAction(accountId) }
            reduce(AccountChange.SwitchFinished(result.exceptionOrNull()?.toUiError()))
        }
    }

    private fun signOut(accountId: String) {
        if (removalJob != null) return
        val account = accounts.value.firstOrNull { it.accountId == accountId } ?: return
        val scope = SessionRemovalScope.Account(accountIdentity(account))
        val reader = getDownloadRemovalPreviewUseCase
        val issuer = issueDownloadRemovalAuthorizationUseCase
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            ensureActive()
            removalJob = coroutineContext.job
            var error: AccountUiError? = null
            reduce(AccountChange.RemovalStarted(accountId, reader != null && issuer != null))
            try {
                if (reader == null || issuer == null) {
                    withContext(workDispatcher) { signOutAccountAction(accountId, SessionRemovalAuthorization.None) }.getOrThrow()
                } else {
                    error = accountRemovalMutex.withLock { removeWithPreview(accountId, scope, reader, issuer) }
                }
            } catch (cancellation: CancellationException) {
                accountLogger.i { "stage=account-removal event=cancelled" }
                throw cancellation
            } catch (failure: Throwable) {
                accountLogger.w {
                    formatSafeFailureDiagnostic(stage = "account-removal", event = "failed", throwable = failure)
                }
                error = failure.toUiError()
            } finally {
                removalJob = null
                reduce(AccountChange.RemovalFinished(error))
            }
        }
    }

    private suspend fun removeWithPreview(
        accountId: String,
        scope: SessionRemovalScope.Account,
        reader: DownloadRemovalPreviewReader,
        issuer: DownloadRemovalAuthorizationIssuer,
    ): AccountUiError? {
        var retryingStalePreview = false
        while (true) {
            var acquired: DownloadRemovalPreview? = null
            var operation = DiagnosticOperation.GetDownloadRemovalPreview
            try {
                // Record ownership before the return dispatch can discard the result on cancellation.
                val preview = withContext(workDispatcher) { reader(scope).also { acquired = it } }
                currentCoroutineContext().ensureActive()
                if (preview.confirmations.any { it.recordCount > 0L }) {
                    val decision = CompletableDeferred<Unit>()
                    confirmation = decision
                    reduce(AccountChange.PreviewLoaded(preview, accountId))
                    decision.await()
                    retryingStalePreview = false
                }
                confirmation = null
                reduce(AccountChange.PreviewClosed)
                operation = DiagnosticOperation.AuthorizeDownloadRemoval
                val authorization = withContext(workDispatcher) { issuer(scope, preview) }
                currentCoroutineContext().ensureActive()
                operation = DiagnosticOperation.AuthSignOut
                withContext(workDispatcher) {
                    signOutAccountAction(accountId, authorization).getOrThrow()
                    acquired = null
                    accountLogger.i { "stage=account-removal event=sign-out result=consumed" }
                }
                return null
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                accountLogger.w {
                    formatSafeFailureDiagnostic("account-removal", "failed", operation, failure)
                }
                // A stale empty preview gets one automatic reread. A new confirmation starts a new attempt.
                if (failure !is SessionRemovalError.ConfirmationStale || acquired == null || retryingStalePreview) {
                    return if (operation == DiagnosticOperation.AuthSignOut) failure.toUiError() else AccountUiError.RemovalFailed
                }
            } finally {
                confirmation = null
                acquired?.let { preview ->
                    reduce(AccountChange.PreviewClosed)
                    releasePreview(scope, preview)
                }
            }
            currentCoroutineContext().ensureActive()
            retryingStalePreview = true
            reduce(AccountChange.RemovalStarted(accountId, hasPreviewReader = true))
        }
    }

    private suspend fun releasePreview(
        scope: SessionRemovalScope.Account,
        preview: DownloadRemovalPreview,
    ) {
        val release = releaseDownloadRemovalPreviewUseCase ?: return
        withContext(NonCancellable) {
            try {
                val released = withContext(workDispatcher) { release(scope, preview) }
                val result = if (released) "released" else "not-held"
                accountLogger.i { "stage=account-removal-preview event=release result=$result" }
            } catch (_: CancellationException) {
                // The coordinator releases both guards before issuing the cancellable queue wake.
                accountLogger.i { "stage=account-removal-preview event=release result=wake-cancelled" }
            } catch (failure: Throwable) {
                accountLogger.w {
                    formatSafeFailureDiagnostic(
                        stage = "account-removal-preview",
                        event = "release-failed",
                        operation = DiagnosticOperation.ReleaseDownloadRemovalPreview,
                        throwable = failure,
                    )
                }
            }
        }
    }
}

private fun accountIdentity(account: AccountSession) =
    com.jellyscope.core.domain.model.AccountIdentity(
        serverId = account.serverId,
        userId = account.userId,
    )

private fun Throwable.toUiError(): AccountUiError =
    when (this) {
        AuthError.InvalidCredentials -> AccountUiError.InvalidCredentials
        AuthError.NotReachable -> AccountUiError.NotReachable
        AuthError.AccountNotFound -> AccountUiError.AccountNotFound
        is SessionRemovalError -> AccountUiError.RemovalFailed
        else -> AccountUiError.ServerError
    }

// A reopened Settings owner can receive the same guarded preview until the old owner's release finishes.
private val accountRemovalMutex = Mutex()
private val accountLogger = diagnosticLogger(DiagnosticTag.SettingsViewModel)
