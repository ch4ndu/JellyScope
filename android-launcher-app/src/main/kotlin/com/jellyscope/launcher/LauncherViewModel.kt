// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.util.Log
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

internal class LauncherViewModel(
    private val sessions: SessionRepository,
    private val media: LauncherMediaRepository,
    private val apps: LauncherAppsRepository,
    private val cleaner: LauncherAccountStoreCleaner,
) : ViewModel() {
    private val _state = MutableStateFlow(LauncherUiState())
    val state = _state.asStateFlow()
    private var foregroundJob: Job? = null
    private var tabRestorationEligible = true
    private var loginJobs = emptyList<Job>()

    // The signed-in and demo screens own their own navigation below the launcher shell.
    private var mediaHomeVisible = false
    var repeatedHome = false

    fun mediaHomeChanged(visible: Boolean) {
        mediaHomeVisible = visible
        if (!visible) repeatedHome = false
    }

    fun isShowingHome(): Boolean {
        val current = state.value
        if (current.backgroundSuppressed || current.appEdit != null) return false
        return if (current.signedIn || current.demoActive) mediaHomeVisible else current.selectedTab == LauncherTab.Home
    }

    fun isLoginVisit(visit: Int): Boolean = state.value.let { it.route == LauncherRoute.Login && it.loginVisit == visit }

    // Both jobs belong to the TV login route. A cancelled poll may still be draining an atomic commit.
    suspend fun attachLogin(
        visit: Int,
        jobs: List<Job>,
    ): Boolean {
        if (!isLoginVisit(visit)) return false
        val draining = loginJobs.filterNot { it.isCompleted }
        draining.forEach { it.cancel() }
        loginJobs = draining + jobs
        draining.joinAll()
        return isLoginVisit(visit) && jobs.all { it.isActive }
    }

    fun cancelLoginWork() {
        loginJobs.forEach { it.cancel() }
    }

    // Use the previous route to distinguish login completion from an account refresh.
    private fun reduce(change: LauncherChange): LauncherUiState = _state.getAndUpdate { current -> reduceLauncher(current, change) }

    fun accept(intent: LauncherIntent) {
        when (intent) {
            is LauncherIntent.RestoreSelectedTab -> restoreSelectedTab(intent.tab, intent.homeResetGeneration)
            is LauncherIntent.Foreground -> foreground(intent.started)
            is LauncherIntent.Resumed -> resumed(intent.externalReturn)
            LauncherIntent.Refresh -> refresh()
            LauncherIntent.TryDemo -> tryDemo()
            LauncherIntent.ExitDemo -> exitDemo()
            is LauncherIntent.RememberInvoker -> rememberInvoker(intent.key)
            is LauncherIntent.SelectTab -> selectTab(intent.tab)
            LauncherIntent.BeginLogin -> beginLogin()
            LauncherIntent.AppUnavailable -> appUnavailable()
            LauncherIntent.BackToHome -> backToHome()
            LauncherIntent.HomeInvoked -> homeInvoked()
            is LauncherIntent.ShowDialog -> showDialog(intent.dialog)
            LauncherIntent.DismissDialog -> dismissDialog()
            is LauncherIntent.CancelLogin -> cancelLogin(intent.visit)
            LauncherIntent.RetryCleanup -> retryCleanup()
            is LauncherIntent.ShowAppMenu -> showAppMenu(intent.key, intent.anchor)
            LauncherIntent.DismissAppEdit -> dismissAppEdit()
            LauncherIntent.MenuAppToOpen -> menuAppToOpen()
            LauncherIntent.StartMoving -> startMoving()
            LauncherIntent.FinishMoving -> finishMoving()
            is LauncherIntent.MoveApp -> moveApp(intent.delta)
            is LauncherIntent.AppFocusHandled -> appFocusHandled(intent.target)
        }
    }

    fun accept(intent: LauncherIntent.MenuAppToOpen): String? = menuAppToOpen()

    init {
        viewModelScope.launch {
            sessions.sessionState.collect { sessionState ->
                if (sessionState is SessionState.LoggedOut) {
                    cleaner.checkSignedOutCleanup(sessions)
                    if (sessions.sessionState.value != sessionState) return@collect
                }
                val loggedIn = sessionState as? SessionState.LoggedIn
                val key = loggedIn?.let { LauncherBoundary(it.session.accountIdentity(), it.boundaryEpoch).key }
                val boundaryChanged = _state.value.boundaryKey != key
                reduce(LauncherChange.SessionObserved(sessionState, loggedIn, key))
                if (loggedIn != null && boundaryChanged) {
                    val previous = reduce(LauncherChange.LoginCompleted)
                    if (previous.route == LauncherRoute.Login) tabRestorationEligible = false
                    refreshLiveMedia(fresh = true)
                }
            }
        }
        viewModelScope.launch {
            apps.state.collect { value ->
                reduce(LauncherChange.AppsObserved(value))
            }
        }
        viewModelScope.launch {
            cleaner.cleanupPending.collect { value -> reduce(LauncherChange.CleanupObserved(value)) }
        }
    }

    private fun restoreSelectedTab(
        tab: LauncherTab?,
        homeResetGeneration: Int,
    ) {
        if (!tabRestorationEligible) return
        tabRestorationEligible = false
        if (tab == null) return
        reduce(LauncherChange.TabRestored(tab, homeResetGeneration))
    }

    private fun foreground(started: Boolean) {
        foregroundJob?.cancel()
        foregroundJob = null
        if (started) {
            foregroundJob =
                viewModelScope.launch {
                    while (true) {
                        delay(TimeUnit.MINUTES.toMillis(LAUNCHER_REFRESH_INTERVAL_MINUTES))
                        refreshLiveMedia()
                    }
                }
        }
    }

    private fun resumed(externalReturn: Boolean = false) {
        reduce(LauncherChange.Resumed(externalReturn))
        val returnTarget =
            when (state.value.appFocusTarget) {
                is LauncherAppFocusTarget.App -> "app"
                is LauncherAppFocusTarget.HomeContent -> "home"
                is LauncherAppFocusTarget.SignIn -> "sign-in"
                null -> "none"
            }
        Log.i("Launcher", "stage=focus-return event=resumed external=$externalReturn target=$returnTarget")
        refreshLiveMedia(manual = externalReturn)
        viewModelScope.launch { refreshApps() }
    }

    private fun refresh() {
        if (_state.value.demoActive) return
        media.refresh(manual = true)
        viewModelScope.launch { refreshApps() }
    }

    private fun refreshLiveMedia(
        manual: Boolean = false,
        fresh: Boolean = false,
    ) {
        if (!_state.value.demoActive) media.refresh(manual = manual, fresh = fresh)
    }

    private fun tryDemo() {
        if (!_state.value.canTryDemo) return
        tabRestorationEligible = false
        reduce(LauncherChange.DemoModeChanged(entering = true))
    }

    private fun exitDemo() {
        if (!_state.value.demoActive) return
        tabRestorationEligible = false
        reduce(LauncherChange.DemoModeChanged(entering = false))
    }

    private fun rememberInvoker(key: String) {
        reduce(LauncherChange.InvokerRemembered(key))
    }

    private fun selectTab(tab: LauncherTab) {
        tabRestorationEligible = false
        val previousTab = _state.value.selectedTab
        Log.i("Launcher", "stage=tab-selection event=requested changed=${previousTab != tab}")
        reduce(LauncherChange.TabSelected(tab))
    }

    private fun beginLogin() {
        val current = _state.value
        val active = sessions.sessionState.value
        val maySignIn =
            active is SessionState.LoggedOut || active is SessionState.LoggedIn && media.isRejected(active)
        if (!maySignIn || current.demoActive || current.busy || current.restoring) return
        if (active is SessionState.LoggedOut && (current.signedIn || cleaner.isCleanupPending)) return
        cancelLoginWork()
        reduce(LauncherChange.LoginOpened)
    }

    private fun appUnavailable() {
        showDialog(LauncherDialog.AppUnavailable)
        viewModelScope.launch { refreshApps() }
    }

    private fun backToHome() {
        cancelLoginWork()
        reduce(LauncherChange.ReturnedToContent)
    }

    private fun homeInvoked() {
        cancelLoginWork()
        resetHome()
    }

    private fun resetHome() {
        tabRestorationEligible = false
        reduce(LauncherChange.HomeReset)
    }

    private fun showDialog(dialog: LauncherDialog) {
        if (_state.value.demoActive && dialog == LauncherDialog.CleanupFailed) return
        reduce(LauncherChange.DialogShown(dialog))
    }

    private fun dismissDialog() {
        reduce(LauncherChange.DialogDismissed)
    }

    private fun cancelLogin(visit: Int) {
        if (_state.value.loginVisit != visit) return
        cancelLoginWork()
        if (_state.value.route != LauncherRoute.Login) return
        tabRestorationEligible = false
        reduce(LauncherChange.LoginCancelled)
    }

    private fun retryCleanup() {
        if (!_state.value.cleanupPending ||
            _state.value.busy ||
            _state.value.demoActive ||
            sessions.sessionState.value !is SessionState.LoggedOut
        ) {
            return
        }
        reduce(LauncherChange.BusyChanged(true))
        viewModelScope.launch {
            try {
                cleaner.retrySignedOutCleanup(sessions)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                launcherFailure("account-cleanup-retry", failure)
                showDialog(LauncherDialog.CleanupFailed)
            } finally {
                reduce(LauncherChange.BusyChanged(false))
            }
        }
    }

    private fun showAppMenu(
        key: String,
        anchor: Rect,
    ) {
        val current = _state.value
        if (current.dialog != null || current.apps.catalog.none { it.componentKey == key }) return
        if (current.route != LauncherRoute.Home || current.selectedTab != LauncherTab.Home) return
        reduce(LauncherChange.AppMenuShown(key, anchor))
    }

    private fun dismissAppEdit() {
        reduce(LauncherChange.AppEditDismissed)
    }

    private fun menuAppToOpen(): String? {
        val menu = _state.value.appEdit as? LauncherAppEdit.Menu ?: return null
        if (_state.value.apps.catalog
                .none { it.componentKey == menu.target.componentKey }
        ) {
            appUnavailable()
            return null
        }
        dismissAppEdit()
        return menu.target.componentKey
    }

    private fun startMoving() {
        val current = _state.value
        val menu = current.appEdit as? LauncherAppEdit.Menu ?: return
        val key = menu.target.componentKey
        if (current.orderWriting || current.apps.catalog.size < 2 || current.apps.catalog.none { it.componentKey == key }) return
        tabRestorationEligible = false
        reduce(LauncherChange.MovingStarted(key))
    }

    private fun finishMoving() {
        if (_state.value.appEdit is LauncherAppEdit.Moving) dismissAppEdit()
    }

    private fun moveApp(delta: Int) {
        val current = _state.value
        val move = current.appEdit as? LauncherAppEdit.Moving ?: return
        val index = current.apps.catalog.indexOfFirst { it.componentKey == move.componentKey }
        if (current.orderWriting || delta !in listOf(-1, 1) || index < 0 || index + delta !in current.apps.catalog.indices) return
        writeOrder({
            apps.move(move.componentKey, delta)
            check(
                apps.state.value.catalog
                    .any { it.componentKey == move.componentKey },
            )
        }) { it.withAppFocus(move.componentKey) }
    }

    private fun appFocusHandled(target: LauncherAppFocusTarget) {
        reduce(LauncherChange.AppFocusHandled(target))
    }

    private suspend fun refreshApps() {
        try {
            apps.refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            launcherFailure("apps-refresh", failure)
        }
    }

    private fun writeOrder(
        block: suspend () -> Unit,
        success: (LauncherUiState) -> LauncherUiState,
    ) {
        if (_state.value.orderWriting) return
        val epoch = _state.value.appEditEpoch
        reduce(LauncherChange.OrderWritingChanged(true))
        viewModelScope.launch {
            try {
                block()
                val actual = apps.state.value
                reduce(LauncherChange.OrderWritten(actual, epoch, success))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                launcherFailure("app-order-move-save", failure)
                dismissAppEdit()
                showDialog(LauncherDialog.AppUnavailable)
            } finally {
                reduce(LauncherChange.OrderWritingChanged(false))
            }
        }
    }
}
