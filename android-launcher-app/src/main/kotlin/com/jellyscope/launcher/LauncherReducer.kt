// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.ui.geometry.Rect
import com.jellyscope.core.domain.model.SessionState

internal sealed interface LauncherChange {
    data class PreferencesObserved(
        val value: LauncherPreferenceState,
    ) : LauncherChange

    data class SessionObserved(
        val sessionState: SessionState,
        val loggedIn: SessionState.LoggedIn?,
        val key: String?,
    ) : LauncherChange

    data class MediaObserved(
        val value: LauncherMediaState,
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

    data class DemoVisitUpdated(
        val generation: Long,
        val visit: LauncherDemoVisit,
    ) : LauncherChange

    data class DemoFavoritesObserved(
        val generation: Long,
        val ids: Set<String>,
    ) : LauncherChange

    data class TabRestored(
        val tab: LauncherTab,
        val seerrReturnTab: LauncherTab? = null,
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

    data class SettingsOpened(
        val account: Boolean,
        val invoker: String,
    ) : LauncherChange

    data class SettingsFocusHandled(
        val target: LauncherSettingsFocusTarget,
    ) : LauncherChange

    data object HomeContentEntered : LauncherChange

    data class LoginOpened(
        val origin: LauncherLoginOrigin,
    ) : LauncherChange

    data class Navigated(
        val route: LauncherRoute,
        val invoker: String?,
    ) : LauncherChange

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

// Session and media collectors can observe a same-account policy change in either order.
private fun LauncherMediaState.forSession(
    boundary: String?,
    rating: Int?,
    rejected: Boolean,
): LauncherMediaState = if (!rejected && boundaryKey == boundary && maxParentalRating == rating) this else LauncherMediaState()

internal fun reduceLauncher(
    current: LauncherUiState,
    change: LauncherChange,
    latestMedia: LauncherMediaState,
): LauncherUiState =
    when (change) {
        is LauncherChange.PreferencesObserved ->
            with(change) {
                current.copy(preferences = value)
            }
        is LauncherChange.SessionObserved ->
            with(change) {
                val restoring = sessionState == SessionState.Restoring
                val rating = loggedIn?.session?.maxParentalRating
                val rejected = loggedIn?.session?.onlineAccessRejected == true
                val ownerChanged = current.boundaryKey != key || current.restoring != restoring || current.maxParentalRating != rating
                val base =
                    if (ownerChanged && current.demoVisit != null) {
                        current.resetHome(current.demoVisit.returnTab, appsOnly = false).copy(
                            demoVisit = null,
                            seerrReturnTab = current.demoVisit.returnMediaTab,
                        )
                    } else if (current.signedIn && loggedIn == null) {
                        current.resetHome(LauncherTab.Essentials, appsOnly = true)
                    } else {
                        current
                    }
                val keepFocus =
                    if (current.demoVisit != null || current.selectedTab == LauncherTab.Seerr) {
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
                    dialog = base.dialog.takeUnless { it == LauncherDialog.Logout && current.boundaryKey != key },
                    accountLabel = loggedIn?.session?.let { "${it.userName} · ${it.serverName}" }.orEmpty(),
                    serverUrl =
                        loggedIn?.session?.serverUrl
                            ?: (sessionState as? SessionState.LoggedOut)?.serverUrl.orEmpty(),
                    boundaryKey = key,
                    homeInvoker =
                        when {
                            keepFocus -> base.homeInvoker
                            base.selectedTab == LauncherTab.Essentials -> HOME_CONTENT
                            base.selectedTab == LauncherTab.Seerr -> LauncherTab.Seerr.focusKey
                            loggedIn == null -> JELLYFIN_CONNECT
                            else -> LauncherTab.Jellyfin.focusKey
                        },
                    homeTabActivation = base.homeTabActivation && keepFocus,
                    appEdit = base.appEdit.takeIf { keepFocus },
                    appEditEpoch = base.appEditEpoch + if (keepFocus) 0 else 1,
                    appFocusTarget =
                        base.appFocusTarget.takeIf {
                            keepFocus || it is LauncherAppFocusTarget.HomeContent && it.appsOnly
                        },
                    settingsFocusTarget = base.settingsFocusTarget.takeIf { keepFocus },
                    media = latestMedia.forSession(key, rating, rejected),
                )
            }
        is LauncherChange.MediaObserved ->
            current.copy(media = change.value.forSession(current.boundaryKey, current.maxParentalRating, current.onlineAccessRejected))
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
                        current.presentationGeneration + if (current.demoVisit == null && value != current.cleanupPending) 1 else 0,
                )
            }
        is LauncherChange.DemoModeChanged -> {
            val tab =
                when {
                    change.entering -> LauncherTab.Essentials
                    current.demoVisit?.returnTab == LauncherTab.Seerr -> LauncherTab.Seerr
                    !current.signedIn -> LauncherTab.Jellyfin
                    else -> current.demoVisit?.returnTab ?: current.selectedTab
                }
            val mediaTab = if (current.selectedTab == LauncherTab.Seerr) current.seerrReturnTab else current.selectedTab
            current.resetHome(tab, appsOnly = false).copy(
                presentationGeneration = current.presentationGeneration + 1,
                seerrReturnTab = if (change.entering) LauncherTab.Essentials else current.demoVisit?.returnMediaTab ?: mediaTab,
                demoVisit = if (change.entering) LauncherDemoVisit(returnTab = current.selectedTab, returnMediaTab = mediaTab) else null,
            )
        }
        is LauncherChange.DemoVisitUpdated ->
            current.updateDemoVisit(change.generation) { visit ->
                change.visit
                    .copy(returnTab = visit.returnTab, returnMediaTab = visit.returnMediaTab)
                    .withFavorites(visit.pendingFavoriteIds)
            }
        is LauncherChange.DemoFavoritesObserved ->
            current.updateDemoVisit(change.generation) { visit -> visit.withFavorites(change.ids) }
        is LauncherChange.TabRestored ->
            with(change) {
                current.copy(
                    homeResetGeneration = homeResetGeneration,
                    selectedTab = tab,
                    seerrReturnTab = seerrReturnTab?.takeUnless { it == LauncherTab.Seerr } ?: LauncherTab.Essentials,
                    homeInvoker =
                        when {
                            tab == LauncherTab.Seerr -> tab.focusKey
                            tab != LauncherTab.Jellyfin -> current.homeInvoker
                            current.signedIn -> tab.focusKey
                            else -> JELLYFIN_CONNECT
                        },
                )
            }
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
                            current.homeInvoker.startsWith("row:") -> LauncherAppFocusTarget.Content(current.homeInvoker, generation)
                            current.homeInvoker in launcherHeaderKeys -> LauncherAppFocusTarget.Header(current.homeInvoker, generation)
                            else -> null
                        }
                    } else {
                        current.appFocusTarget
                    }
                current.copy(focusGeneration = generation, homeTabActivation = false, appFocusTarget = target)
            }
        is LauncherChange.InvokerRemembered ->
            with(change) {
                current.copy(homeInvoker = key, homeTabActivation = false)
            }
        is LauncherChange.TabSelected ->
            with(change) {
                val previousMediaTab = if (current.selectedTab == LauncherTab.Seerr) current.seerrReturnTab else current.selectedTab
                current.copy(
                    route = LauncherRoute.Home,
                    selectedTab = tab,
                    seerrReturnTab = previousMediaTab,
                    homeInvoker = tab.focusKey,
                    homeTabActivation = true,
                    loginOrigin = null,
                    appEdit = null,
                    appEditEpoch = current.appEditEpoch + 1,
                    appFocusTarget = null,
                    settingsFocusTarget = null,
                    focusGeneration = current.focusGeneration + 1,
                )
            }
        is LauncherChange.SettingsOpened ->
            with(change) {
                current.copy(
                    route = LauncherRoute.Settings,
                    homeInvoker = if (current.route == LauncherRoute.Home) invoker else current.homeInvoker,
                    homeTabActivation = false,
                    loginOrigin = null,
                    appEdit = null,
                    appEditEpoch = current.appEditEpoch + 1,
                    appFocusTarget = null,
                    settingsFocusTarget = if (account) LauncherSettingsFocusTarget(current.focusGeneration + 1) else null,
                    focusGeneration = current.focusGeneration + 1,
                )
            }
        is LauncherChange.SettingsFocusHandled ->
            with(change) {
                if (current.settingsFocusTarget == target) current.copy(settingsFocusTarget = null) else current
            }
        LauncherChange.HomeContentEntered ->
            run {
                if (current.homeTabActivation) current.copy(homeTabActivation = false) else current
            }
        is LauncherChange.LoginOpened ->
            with(change) {
                current.copy(
                    route = LauncherRoute.Login,
                    loginOrigin = origin,
                    loginVisit = current.loginVisit + 1,
                    homeTabActivation = false,
                    appEdit = null,
                    appEditEpoch = current.appEditEpoch + 1,
                    appFocusTarget = null,
                    settingsFocusTarget = null,
                    focusGeneration = current.focusGeneration + 1,
                )
            }
        is LauncherChange.Navigated ->
            with(change) {
                current.copy(
                    route = route,
                    homeInvoker = invoker ?: current.homeInvoker,
                    loginOrigin = if (route == LauncherRoute.Login) current.loginOrigin else null,
                    homeTabActivation = false,
                    appEdit = null,
                    appEditEpoch = current.appEditEpoch + 1,
                    appFocusTarget =
                        if (route == LauncherRoute.Home && (invoker ?: current.homeInvoker) in launcherHeaderKeys) {
                            LauncherAppFocusTarget.Header(invoker ?: current.homeInvoker, current.focusGeneration + 1)
                        } else {
                            null
                        },
                    settingsFocusTarget = null,
                    focusGeneration = current.focusGeneration + 1,
                )
            }
        LauncherChange.HomeReset -> current.resetHome(LauncherTab.Essentials, appsOnly = true)
        is LauncherChange.DialogShown ->
            with(change) {
                current.copy(
                    dialog = dialog,
                    route = if (dialog == LauncherDialog.Logout) LauncherRoute.Home else current.route,
                    appEdit = null,
                    appEditEpoch = current.appEditEpoch + 1,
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
                val origin = current.loginOrigin
                if (current.route != LauncherRoute.Login || origin == null) {
                    current
                } else {
                    val tab = if (origin == LauncherLoginOrigin.Jellyfin) LauncherTab.Jellyfin else LauncherTab.Essentials
                    current.copy(
                        route = LauncherRoute.Home,
                        selectedTab = tab,
                        homeInvoker = tab.focusKey,
                        homeTabActivation = true,
                        appFocusTarget =
                            if (origin == LauncherLoginOrigin.Jellyfin) {
                                LauncherAppFocusTarget.Header(tab.focusKey, current.focusGeneration + 1)
                            } else {
                                null
                            },
                        loginOrigin = null,
                        focusGeneration = current.focusGeneration + 1,
                    )
                }
            }
        LauncherChange.LoginCancelled ->
            run {
                val jellyfin = current.loginOrigin == LauncherLoginOrigin.Jellyfin
                current.copy(
                    route = if (current.loginOrigin == LauncherLoginOrigin.Settings) LauncherRoute.Settings else LauncherRoute.Home,
                    selectedTab = if (jellyfin) LauncherTab.Jellyfin else current.selectedTab,
                    homeInvoker = if (jellyfin) JELLYFIN_CONNECT else current.homeInvoker,
                    homeTabActivation = false,
                    loginOrigin = null,
                    focusGeneration = current.focusGeneration + 1,
                )
            }
        is LauncherChange.AppMenuShown ->
            with(change) {
                current.copy(
                    appEdit = LauncherAppEdit.Menu(LauncherAppTarget(key, anchor)),
                    appEditEpoch = current.appEditEpoch + 1,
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
                        selectedTab = LauncherTab.Essentials,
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

private inline fun LauncherUiState.updateDemoVisit(
    generation: Long,
    update: (LauncherDemoVisit) -> LauncherDemoVisit,
): LauncherUiState {
    val visit = demoVisit ?: return this
    if (presentationGeneration != generation) return this
    return copy(demoVisit = update(visit))
}

private fun LauncherUiState.resetHome(
    tab: LauncherTab,
    appsOnly: Boolean,
): LauncherUiState =
    copy(
        route = LauncherRoute.Home,
        dialog = null,
        homeInvoker = HOME_CONTENT,
        selectedTab = tab,
        homeTabActivation = false,
        loginOrigin = null,
        appEdit = null,
        appEditEpoch = appEditEpoch + 1,
        appFocusTarget = LauncherAppFocusTarget.HomeContent(focusGeneration + 1, appsOnly),
        settingsFocusTarget = null,
        focusGeneration = focusGeneration + 1,
        homeResetGeneration = homeResetGeneration + 1,
    )

internal fun LauncherUiState.withAppFocus(key: String): LauncherUiState {
    val target = LauncherAppFocusTarget.App(key, focusGeneration + 1)
    return copy(
        appFocusTarget = target,
        focusGeneration = target.generation,
        homeTabActivation = false,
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
