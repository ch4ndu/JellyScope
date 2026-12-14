// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tvos.presenter

import com.jellyscope.core.domain.action.AuthError
import com.jellyscope.core.domain.action.SessionRemovalAuthorization
import com.jellyscope.core.domain.action.SessionRemovalError
import com.jellyscope.core.domain.action.SessionRemovalScope
import com.jellyscope.core.domain.action.SignOutAccountAction
import com.jellyscope.core.domain.action.SwitchAccountAction
import com.jellyscope.core.domain.model.AccountIdentity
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
import com.jellyscope.tvos.bridge.WatchHandle
import com.jellyscope.tvos.bridge.watchIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TvAccountsPresenter(
    observeAccounts: ObserveAccountsUseCase,
    switchAccount: SwitchAccountAction,
    signOutAccount: SignOutAccountAction,
    dispatchers: TvosDispatchers,
    private val getDownloadRemovalPreview: DownloadRemovalPreviewReader? = null,
    private val issueDownloadRemovalAuthorization: DownloadRemovalAuthorizationIssuer? = null,
    private val releaseDownloadRemovalPreview: DownloadRemovalPreviewReleaser? = null,
) : TvPresenter(dispatchers) {
    private val liveAccounts = observeAccounts()
    private var visitOwner = liveAccounts.value.singleOrNull(AccountSession::isActive)?.identity()
    private val switchAccountAction = switchAccount
    private val signOutAccountAction = signOutAccount
    private val _state = MutableStateFlow(TvAccountsState())
    val state: StateFlow<TvAccountsState> = _state.asStateFlow()

    private var accountsById: Map<String, AccountSession> = emptyMap()
    private var removal: TvAccountRemoval? = null
    private var removalCancelRequested = false
    private var closed = false

    init {
        scope.launch {
            liveAccounts.collect { accounts ->
                val active = accounts.singleOrNull(AccountSession::isActive)?.identity()
                if (visitOwner == null) visitOwner = active
                val pending = removal
                if (pending?.phase is TvAccountRemovalPhase.AwaitingConfirmation && !pending.command.matches(accounts)) {
                    dismissPendingRemoval()
                }
                if (active == null || active != visitOwner) {
                    accountsById = emptyMap()
                    reduce(TvAccountsChange.AccountsObserved(emptyList(), null))
                    return@collect
                }
                val projection =
                    withContext(workDispatcher) {
                        val accountSnapshot = accounts.toList()
                        val summaries =
                            accountSnapshot.map { account ->
                                TvAccountSummary(
                                    id = account.accountId,
                                    serverName = account.serverName,
                                    serverUrl = account.serverUrl,
                                    userName = account.userName,
                                    isActive = account.isActive,
                                )
                            }
                        AccountProjection(
                            accountsById = accountSnapshot.associateBy(AccountSession::accountId),
                            summaries = summaries,
                            activeAccountId = summaries.firstOrNull(TvAccountSummary::isActive)?.id,
                        )
                    }
                if (closed || accounts != liveAccounts.value) return@collect
                accountsById = projection.accountsById
                reduce(TvAccountsChange.AccountsObserved(projection.summaries, projection.activeAccountId))
            }
        }
    }

    private fun reduce(change: TvAccountsChange) {
        _state.update { current -> reduceTvAccounts(current, change) }
    }

    fun accept(intent: TvAccountsIntent) {
        if (closed) return
        when (intent) {
            is TvAccountsIntent.SwitchAccount -> switchAccount(intent.accountId)
            is TvAccountsIntent.SignOutAccount -> signOutAccount(intent.accountId)
            TvAccountsIntent.ConfirmPendingRemoval -> confirmPendingRemoval()
            TvAccountsIntent.DismissPendingRemoval -> dismissPendingRemoval()
        }
    }

    fun watchState(onChange: (TvAccountsState) -> Unit): WatchHandle = state.watchIn(scope, onChange)

    private fun currentCommand(accountId: String): AccountCommand? {
        val owner = state.value.activeAccountId?.let(accountsById::get) ?: return null
        if (owner.identity() != visitOwner) return null
        val target = accountsById[accountId]
        if (target == null) {
            publishError(TvAccountError.AccountNotFound)
            return null
        }
        return AccountCommand(owner, target).takeIf { it.matches(liveAccounts.value) }
    }

    private fun switchAccount(accountId: String) {
        if (state.value.operationInFlight || state.value.activeAccountId == accountId) return
        val command = currentCommand(accountId) ?: return
        runSimpleOperation(command, "switch-failed") { switchAccountAction(accountId) }
    }

    private fun signOutAccount(accountId: String) {
        if (state.value.operationInFlight) return
        val command = currentCommand(accountId) ?: return
        val account = command.target
        val reader = getDownloadRemovalPreview
        val issuer = issueDownloadRemovalAuthorization
        val releaser = releaseDownloadRemovalPreview
        if (reader == null && issuer == null && releaser == null) {
            runSimpleOperation(command, "sign-out-failed", DiagnosticOperation.AuthSignOut) { signOutAccountAction(accountId) }
            return
        }
        if (reader == null || issuer == null || releaser == null) {
            publishError(TvAccountError.Server)
            return
        }

        val scopeSnapshot = SessionRemovalScope.Account(account.identity())
        removal = TvAccountRemoval(command, scopeSnapshot, TvAccountRemovalPhase.ReadingPreview)
        removalCancelRequested = false
        reduce(TvAccountsChange.RemovalStarted(accountId))
        scope.launch {
            if (!command.matches(liveAccounts.value)) {
                finishRemoval()
                return@launch
            }
            val preview = readPreview(scopeSnapshot, reader, releaser)
            if (preview == null) {
                val wasCancelled = closed || removalCancelRequested || removal?.scope != scopeSnapshot
                finishRemoval(error = if (wasCancelled) null else TvAccountError.Server)
                return@launch
            }
            if (closed || removalCancelRequested || removal?.scope != scopeSnapshot) {
                releasePreview(scopeSnapshot, preview, releaser)
                finishRemoval()
                return@launch
            }
            removal = removal?.copy(phase = TvAccountRemovalPhase.AwaitingConfirmation(preview))
            continueWithPreview(account, scopeSnapshot, preview, refreshedAfterStale = false)
        }
    }

    private fun confirmPendingRemoval() {
        val pending = removal ?: return
        val account = pending.command.target
        val scopeSnapshot = pending.scope
        val preview = pending.phase.preview ?: return
        val issuer = issueDownloadRemovalAuthorization ?: return
        if (state.value.removalConfirmation?.accountId != account.accountId) return
        if (!pending.command.matches(liveAccounts.value)) return dismissPendingRemoval()
        removal = removal?.copy(phase = TvAccountRemovalPhase.Authorizing(preview))
        reduce(TvAccountsChange.RemovalConfirmed)
        scope.launch {
            if (!ownsPreview(scopeSnapshot, preview)) return@launch
            val authorization = issueAuthorization(pending.command, scopeSnapshot, preview, issuer)
            if (!ownsPreview(scopeSnapshot, preview)) return@launch
            when {
                !pending.command.matches(liveAccounts.value) -> finishRemovalReleasing(scopeSnapshot, preview, null)
                authorization != null -> signOutAuthorized(pending.command, scopeSnapshot, preview, authorization)
                state.value.error == TvAccountError.RemovalConfirmationStale -> refreshStalePreview(account, scopeSnapshot, preview)
                else ->
                    finishRemovalReleasing(
                        scopeSnapshot = scopeSnapshot,
                        preview = preview,
                        error = state.value.error ?: TvAccountError.Server,
                    )
            }
        }
    }

    private fun dismissPendingRemoval() {
        val scopeSnapshot = removal?.scope
        val preview = removal?.phase?.preview
        val releaser = releaseDownloadRemovalPreview
        removalCancelRequested = true
        reduce(TvAccountsChange.RemovalDismissed(preview == null))
        if (scopeSnapshot == null || preview == null || releaser == null) return
        removal = removal?.copy(phase = TvAccountRemovalPhase.ReadingPreview)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            releasePreview(scopeSnapshot, preview, releaser)
            finishRemoval()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        removalCancelRequested = true
        val scopeSnapshot = removal?.scope
        val preview = removal?.phase?.preview
        val releaser = releaseDownloadRemovalPreview
        removal = removal?.copy(phase = TvAccountRemovalPhase.ReadingPreview)
        if (scopeSnapshot != null && preview != null && releaser != null) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                releasePreview(scopeSnapshot, preview, releaser)
            }
        }
        super.close()
    }

    private suspend fun continueWithPreview(
        account: AccountSession,
        scopeSnapshot: SessionRemovalScope.Account,
        preview: DownloadRemovalPreview,
        refreshedAfterStale: Boolean,
    ) {
        if (removal?.command?.matches(liveAccounts.value) != true) {
            finishRemovalReleasing(scopeSnapshot, preview, null)
            return
        }
        val confirmation = preview.confirmations.firstOrNull { item -> item.accountIdentity == scopeSnapshot.accountIdentity }
        if (confirmation == null) {
            finishRemovalReleasing(scopeSnapshot, preview, TvAccountError.Server)
            return
        }
        reduce(
            TvAccountsChange.PreviewLoaded(
                TvAccountRemovalConfirmation(
                    account.accountId,
                    account.serverName,
                    account.userName,
                    confirmation.recordCount,
                    confirmation.displayedBytes,
                    refreshedAfterStale,
                ),
            ),
        )
    }

    private suspend fun refreshStalePreview(
        account: AccountSession,
        scopeSnapshot: SessionRemovalScope.Account,
        stalePreview: DownloadRemovalPreview?,
    ) {
        val releaser = releaseDownloadRemovalPreview ?: return finishRemoval(error = TvAccountError.Server)
        if (stalePreview != null) {
            if (removal?.phase?.preview === stalePreview) removal = removal?.copy(phase = TvAccountRemovalPhase.ReadingPreview)
            releasePreview(scopeSnapshot, stalePreview, releaser)
        }
        val pending = removal
        if (closed ||
            removalCancelRequested ||
            pending == null ||
            pending.scope != scopeSnapshot ||
            !pending.command.matches(liveAccounts.value)
        ) {
            finishRemoval()
            return
        }
        val reader = getDownloadRemovalPreview ?: return finishRemoval(error = TvAccountError.Server)
        val freshPreview = readPreview(scopeSnapshot, reader, releaser)
        if (freshPreview == null) {
            finishRemoval(error = TvAccountError.Server)
            return
        }
        if (closed || removalCancelRequested || removal?.scope != scopeSnapshot) {
            releaseDownloadRemovalPreview?.let { releaser -> releasePreview(scopeSnapshot, freshPreview, releaser) }
            finishRemoval()
            return
        }
        removal = removal?.copy(phase = TvAccountRemovalPhase.AwaitingConfirmation(freshPreview))
        continueWithPreview(account, scopeSnapshot, freshPreview, refreshedAfterStale = true)
    }

    private suspend fun signOutAuthorized(
        command: AccountCommand,
        scopeSnapshot: SessionRemovalScope.Account,
        preview: DownloadRemovalPreview,
        authorization: SessionRemovalAuthorization,
    ) {
        if (!ownsPreview(scopeSnapshot, preview)) return
        removal = removal?.copy(phase = TvAccountRemovalPhase.Removing)
        var actionStarted = false
        val result =
            try {
                withContext(workDispatcher) {
                    if (!command.matches(liveAccounts.value)) return@withContext null
                    actionStarted = true
                    signOutAccountAction(command.target.accountId, authorization)
                }
            } catch (error: CancellationException) {
                if (!actionStarted) {
                    releaseDownloadRemovalPreview?.let { releaser -> releasePreview(scopeSnapshot, preview, releaser) }
                }
                throw error
            } catch (error: Throwable) {
                if (!actionStarted) {
                    releaseDownloadRemovalPreview?.let { releaser -> releasePreview(scopeSnapshot, preview, releaser) }
                }
                Result.failure<Unit>(error)
            }
        if (result == null) {
            finishRemovalReleasing(scopeSnapshot, preview, null)
            return
        }
        if (closed || removalCancelRequested || removal?.scope != scopeSnapshot) {
            finishRemoval()
            return
        }
        val failure = result.exceptionOrNull()
        when (failure) {
            SessionRemovalError.ConfirmationStale -> {
                publishError(TvAccountError.RemovalConfirmationStale, keepOperation = true)
                refreshStalePreview(command.target, scopeSnapshot, stalePreview = null)
            }
            SessionRemovalError.ArtifactInUse -> finishRemoval(error = TvAccountError.ArtifactInUse)
            null -> finishRemoval()
            else -> {
                logAccountFailure("sign-out-failed", DiagnosticOperation.AuthSignOut, failure)
                finishRemoval(error = failure.toTvAccountError())
            }
        }
    }

    private suspend fun readPreview(
        scopeSnapshot: SessionRemovalScope.Account,
        reader: DownloadRemovalPreviewReader,
        releaser: DownloadRemovalPreviewReleaser,
    ): DownloadRemovalPreview? {
        var acquiredPreview: DownloadRemovalPreview? = null
        var handedOff = false
        return try {
            val preview =
                withContext(NonCancellable + workDispatcher) {
                    reader(scopeSnapshot).also { acquired -> acquiredPreview = acquired }
                }
            handedOff = true
            preview
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            logAccountFailure("preview-failed", DiagnosticOperation.GetDownloadRemovalPreview, error)
            null
        } finally {
            if (!handedOff) {
                acquiredPreview?.let { preview -> releasePreview(scopeSnapshot, preview, releaser) }
            }
        }
    }

    private suspend fun issueAuthorization(
        command: AccountCommand,
        scopeSnapshot: SessionRemovalScope.Account,
        preview: DownloadRemovalPreview,
        issuer: DownloadRemovalAuthorizationIssuer,
    ): SessionRemovalAuthorization? =
        try {
            withContext(workDispatcher) {
                if (command.matches(liveAccounts.value)) issuer(scopeSnapshot, preview) else null
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: SessionRemovalError.ConfirmationStale) {
            if (ownsPreview(scopeSnapshot, preview)) {
                publishError(TvAccountError.RemovalConfirmationStale, keepOperation = true)
            }
            null
        } catch (error: Throwable) {
            logAccountFailure("authorization-failed", DiagnosticOperation.AuthorizeDownloadRemoval, error)
            if (ownsPreview(scopeSnapshot, preview)) {
                publishError(TvAccountError.Server, keepOperation = true)
            }
            null
        }

    private suspend fun releasePreview(
        scopeSnapshot: SessionRemovalScope.Account,
        preview: DownloadRemovalPreview,
        releaser: DownloadRemovalPreviewReleaser,
    ) {
        try {
            withContext(NonCancellable + workDispatcher) { releaser(scopeSnapshot, preview) }
        } catch (_: Throwable) {
            Unit
        }
    }

    private suspend fun finishRemovalReleasing(
        scopeSnapshot: SessionRemovalScope.Account,
        preview: DownloadRemovalPreview,
        error: TvAccountError?,
    ) {
        if (removal?.phase?.preview === preview) removal = removal?.copy(phase = TvAccountRemovalPhase.ReadingPreview)
        releaseDownloadRemovalPreview?.let { releaser -> releasePreview(scopeSnapshot, preview, releaser) }
        finishRemoval(error)
    }

    private fun ownsPreview(
        scopeSnapshot: SessionRemovalScope.Account,
        preview: DownloadRemovalPreview,
    ): Boolean =
        !closed &&
            !removalCancelRequested &&
            removal?.scope == scopeSnapshot &&
            removal?.phase?.preview === preview

    private fun runSimpleOperation(
        command: AccountCommand,
        failureEvent: String,
        operationKind: DiagnosticOperation? = null,
        operation: suspend () -> Result<*>,
    ) {
        reduce(TvAccountsChange.OperationStarted(command.target.accountId))
        scope.launch {
            val result =
                try {
                    withContext(workDispatcher) {
                        if (command.matches(liveAccounts.value)) operation() else null
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    Result.failure<Any?>(error)
                }
            val failure = result?.exceptionOrNull()
            if (failure != null) logAccountFailure(failureEvent, operationKind, failure)
            finishRemoval(error = failure?.toTvAccountError())
        }
    }

    private fun finishRemoval(error: TvAccountError? = null) {
        removal = null
        removalCancelRequested = false
        reduce(TvAccountsChange.OperationFinished(error))
    }

    private fun publishError(
        error: TvAccountError,
        keepOperation: Boolean = false,
    ) {
        reduce(TvAccountsChange.Failed(error, keepOperation))
    }
}

private data class AccountProjection(
    val accountsById: Map<String, AccountSession>,
    val summaries: List<TvAccountSummary>,
    val activeAccountId: String?,
)

private fun AccountSession.identity(): AccountIdentity = AccountIdentity(serverId, userId)

private fun Throwable.toTvAccountError(): TvAccountError =
    when (this) {
        AuthError.AccountNotFound -> TvAccountError.AccountNotFound
        SessionRemovalError.DownloadRemovalConfirmationRequired -> TvAccountError.RemovalConfirmationRequired
        SessionRemovalError.ConfirmationStale -> TvAccountError.RemovalConfirmationStale
        SessionRemovalError.ArtifactInUse -> TvAccountError.ArtifactInUse
        else -> TvAccountError.Server
    }

private fun logAccountFailure(
    stage: String,
    operation: DiagnosticOperation?,
    error: Throwable,
) {
    tvAccountsLogger.w {
        if (operation == null) {
            formatSafeFailureDiagnostic(stage = stage, event = "failed", throwable = error)
        } else {
            formatSafeFailureDiagnostic(
                stage = stage,
                event = "failed",
                operation = operation,
                throwable = error,
            )
        }
    }
}

private val tvAccountsLogger = diagnosticLogger(DiagnosticTag.TvSettingsPresenter)

private class AccountCommand(
    private val owner: AccountSession,
    val target: AccountSession,
) {
    fun matches(accounts: List<AccountSession>): Boolean {
        val active = accounts.singleOrNull(AccountSession::isActive) ?: return false
        return active.accountId == owner.accountId &&
            active.identity() == owner.identity() &&
            accounts.any { it.accountId == target.accountId && it.identity() == target.identity() }
    }
}

private data class TvAccountRemoval(
    val command: AccountCommand,
    val scope: SessionRemovalScope.Account,
    val phase: TvAccountRemovalPhase,
)

private sealed interface TvAccountRemovalPhase {
    val preview: DownloadRemovalPreview? get() = null

    data object ReadingPreview : TvAccountRemovalPhase

    data class AwaitingConfirmation(
        override val preview: DownloadRemovalPreview,
    ) : TvAccountRemovalPhase

    data class Authorizing(
        override val preview: DownloadRemovalPreview,
    ) : TvAccountRemovalPhase

    data object Removing : TvAccountRemovalPhase
}
