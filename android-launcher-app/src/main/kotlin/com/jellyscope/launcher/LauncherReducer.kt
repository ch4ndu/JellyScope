// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.ui.geometry.Rect
import com.jellyscope.core.domain.model.SessionState

internal sealed interface LauncherChange {
    data class SessionObserved(
        val sessionState: SessionState,
        val loggedIn: SessionState.LoggedIn?,
        val key: String?,
    ) : LauncherChange

    data class AppsObserved(
        val value: LauncherAppsState,
    ) : LauncherChange

    data class CleanupObserved(
        val value: Boolean,
    ) : LauncherChange

    data class DemoModeChanged(
        val entering: Boolean,
    ) : LauncherChange

    data class TabRestored(
        val tab: LauncherTab,
        val homeResetGeneration: Int = 0,
    ) : LauncherChange

    data class Resumed(
        val externalReturn: Boolean,
    ) : LauncherChange

    data class InvokerRemembered(
        val key: String,
    ) : LauncherChange

    data class TabSelected(
        val tab: LauncherTab,
    ) : LauncherChange

    data object LoginOpened : LauncherChange

    data object ReturnedToContent : LauncherChange

    data object HomeReset : LauncherChange

    data class DialogShown(
        val dialog: LauncherDialog,
    ) : LauncherChange

    data object DialogDismissed : LauncherChange

    data class BusyChanged(
        val busy: Boolean,
    ) : LauncherChange

    data object LoginCompleted : LauncherChange

    data object LoginCancelled : LauncherChange

    data class AppMenuShown(
        val key: String,
        val anchor: Rect,
    ) : LauncherChange

    data object AppEditDismissed : LauncherChange

    data class MovingStarted(
        val key: String,
    ) : LauncherChange

    data class AppFocusHandled(
        val target: LauncherAppFocusTarget,
    ) : LauncherChange

    data class OrderWritingChanged(
        val writing: Boolean,
    ) : LauncherChange

    data class OrderWritten(
        val actual: LauncherAppsState,
        val epoch: Int,
        val success: (LauncherUiState) -> LauncherUiState,
    ) : LauncherChange
}

internal fun reduceLauncher(
    current: LauncherUiState,
    change: LauncherChange,
): LauncherUiState =
    when (change) {
        is LauncherChange.SessionObserved ->
            with(change) {
                val restoring = sessionState == SessionState.Restoring
                val rating = loggedIn?.session?.maxParentalRating
                val rejected = loggedIn?.session?.onlineAccessRejected == true
                val ownerChanged = current.boundaryKey != key || current.restoring != restoring || current.maxParentalRating != rating
                val base =
                    if (ownerChanged && current.demoActive) {
                        current.resetHome().copy(demoActive = false)
                    } else if (current.signedIn && loggedIn == null) {
                        current.resetHome()
                    } else {
                        current
                    }
                val keepFocus =
                    if (current.demoActive || current.selectedTab == LauncherTab.Seerr) {
                        !ownerChanged
                    } else {
                        current.boundaryKey == key
                    }
                base.copy(
                    restoring = restoring,
                    maxParentalRating = rating,
                    presentationGeneration = current.presentationGeneration + if (ownerChanged) 1 else 0,
                    signedIn = loggedIn != null,
                    onlineAccessRejected = rejected,
                    serverUrl =
                        loggedIn?.session?.serverUrl
                            ?: (sessionState as? SessionState.LoggedOut)?.serverUrl.orEmpty(),
                    boundaryKey = key,
                    homeInvoker = if (keepFocus) base.homeInvoker else HOME_CONTENT,
                    appEdit = base.appEdit.takeIf { keepFocus },
                    appEditEpoch = base.appEditEpoch + if (keepFocus) 0 else 1,
                    appFocusTarget =
                        base.appFocusTarget.takeIf {
                            keepFocus || it is LauncherAppFocusTarget.HomeContent
                        },
                )
            }
        is LauncherChange.AppsObserved ->
            with(change) {
                val edit = current.appEdit
                val missing =
                    when (edit) {
                        is LauncherAppEdit.Menu ->
                            value.catalog.none { it.componentKey == edit.target.componentKey }
                        is LauncherAppEdit.Moving -> value.catalog.none { it.componentKey == edit.componentKey }
                        else -> false
                    }
                val updated = current.copy(apps = value)
                if (missing) updated.closeAppEdit() else updated
            }
        is LauncherChange.CleanupObserved ->
            with(change) {
                current.copy(
                    cleanupPending = value,
                    presentationGeneration =
                        current.presentationGeneration + if (!current.demoActive && value != current.cleanupPending) 1 else 0,
                )
            }
        is LauncherChange.DemoModeChanged ->
            current.resetHome().copy(
                presentationGeneration = current.presentationGeneration + 1,
                demoActive = change.entering,
            )
        is LauncherChange.TabRestored ->
            current.copy(homeResetGeneration = change.homeResetGeneration, selectedTab = change.tab)
        is LauncherChange.Resumed ->
            with(change) {
                val generation = current.focusGeneration + 1
                val target =
                    if (externalReturn &&
                        current.route == LauncherRoute.Home &&
                        current.dialog == null &&
                        current.appEdit == null &&
                        current.appFocusTarget == null
                    ) {
                        when {
                            current.homeInvoker.startsWith("apps:") ->
                                LauncherAppFocusTarget.App(current.homeInvoker.removePrefix("apps:"), generation)
                            else -> null
                        }
                    } else {
                        current.appFocusTarget
                    }
                current.copy(focusGeneration = generation, appFocusTarget = target)
            }
        is LauncherChange.InvokerRemembered ->
            with(change) {
                current.copy(homeInvoker = key, appFocusTarget = null)
            }
        is LauncherChange.TabSelected ->
            with(change) {
                current.copy(
                    route = LauncherRoute.Home,
                    selectedTab = tab,
                    homeInvoker = HOME_CONTENT,
                    appEdit = null,
                    appEditEpoch = current.appEditEpoch + 1,
                    appFocusTarget = null,
                    focusGeneration = current.focusGeneration + 1,
                )
            }
        LauncherChange.LoginOpened ->
            current.copy(
                route = LauncherRoute.Login,
                loginVisit = current.loginVisit + 1,
                appEdit = null,
                appEditEpoch = current.appEditEpoch + 1,
                appFocusTarget = null,
                focusGeneration = current.focusGeneration + 1,
            )
        LauncherChange.ReturnedToContent ->
            current.copy(
                route = LauncherRoute.Home,
                appEdit = null,
                appEditEpoch = current.appEditEpoch + 1,
                appFocusTarget = null,
                focusGeneration = current.focusGeneration + 1,
            )
        LauncherChange.HomeReset -> current.resetHome()
        is LauncherChange.DialogShown ->
            with(change) {
                current.copy(
                    dialog = dialog,
                    appEdit = null,
                    // Preserve the invoking tile when an external activity could not open.
                    appEditEpoch = if (current.appEdit == null) current.appEditEpoch else current.appEditEpoch + 1,
                )
            }
        LauncherChange.DialogDismissed ->
            run {
                current.copy(dialog = null, focusGeneration = current.focusGeneration + 1)
            }
        is LauncherChange.BusyChanged ->
            with(change) {
                current.copy(busy = busy)
            }
        LauncherChange.LoginCompleted ->
            run {
                if (current.route != LauncherRoute.Login) {
                    current
                } else {
                    current.copy(
                        route = LauncherRoute.Home,
                        selectedTab = LauncherTab.Home,
                        homeInvoker = HOME_CONTENT,
                        appFocusTarget = null,
                        focusGeneration = current.focusGeneration + 1,
                    )
                }
            }
        LauncherChange.LoginCancelled ->
            run {
                current.copy(
                    route = LauncherRoute.Home,
                    appFocusTarget = LauncherAppFocusTarget.SignIn(current.focusGeneration + 1),
                    focusGeneration = current.focusGeneration + 1,
                )
            }
        is LauncherChange.AppMenuShown ->
            with(change) {
                current.copy(
                    // Keep the focused tile attached until the menu releases the long press.
                    appEdit = LauncherAppEdit.Menu(LauncherAppTarget(key, anchor)),
                    appFocusTarget = null,
                )
            }
        LauncherChange.AppEditDismissed ->
            run {
                current.closeAppEdit()
            }
        is LauncherChange.MovingStarted ->
            with(change) {
                current
                    .copy(
                        route = LauncherRoute.Home,
                        selectedTab = LauncherTab.Home,
                        appEdit = LauncherAppEdit.Moving(key),
                        appEditEpoch =
                            current.appEditEpoch + 1,
                    ).withAppFocus(key)
            }
        is LauncherChange.AppFocusHandled ->
            with(change) {
                if (current.appFocusTarget == target) current.copy(appFocusTarget = null) else current
            }
        is LauncherChange.OrderWritingChanged ->
            with(change) {
                current.copy(orderWriting = writing)
            }
        is LauncherChange.OrderWritten ->
            with(change) {
                val updated = current.copy(apps = actual)
                if (current.appEditEpoch == epoch) success(updated) else updated
            }
    }

private fun LauncherUiState.resetHome(): LauncherUiState =
    copy(
        route = LauncherRoute.Home,
        dialog = null,
        homeInvoker = HOME_CONTENT,
        selectedTab = LauncherTab.Home,
        appEdit = null,
        appEditEpoch = appEditEpoch + 1,
        appFocusTarget = LauncherAppFocusTarget.HomeContent(focusGeneration + 1),
        focusGeneration = focusGeneration + 1,
        homeResetGeneration = homeResetGeneration + 1,
    )

internal fun LauncherUiState.withAppFocus(key: String): LauncherUiState {
    val target = LauncherAppFocusTarget.App(key, focusGeneration + 1)
    return copy(
        appFocusTarget = target,
        focusGeneration = target.generation,
        homeInvoker = target.key,
    )
}

internal fun LauncherUiState.closeAppEdit(): LauncherUiState {
    val edit = appEdit ?: return this
    val key =
        when (edit) {
            is LauncherAppEdit.Menu -> edit.target.componentKey
            is LauncherAppEdit.Moving -> edit.componentKey
        }
    return copy(appEdit = null, appEditEpoch = appEditEpoch + 1).withAppFocus(key)
}
