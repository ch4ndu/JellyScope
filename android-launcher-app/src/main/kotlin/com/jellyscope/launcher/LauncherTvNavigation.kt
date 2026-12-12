// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.jellyscope.tv.TvLauncherNavigation
import com.jellyscope.tv.ui.TvRailTarget
import com.jellyscope.tv.ui.TvRouteScope
import com.jellyscope.tv.ui.TvSeerrScreen
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.seerr.SeerrViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Apps, the account panel and the installation's Seerr account have no Jellyfin route owner. */
@Composable
internal fun SignedOutLauncher(
    state: LauncherUiState,
    model: LauncherViewModel,
    openApp: (String) -> Unit,
    systemSettings: () -> Unit,
    isDefaultHome: Boolean,
) {
    val header = rememberSaveable(saver = LauncherFocus.saver) { LauncherFocus() }
    val headerRequester = remember { FocusRequester() }
    val bodyRequester = remember { FocusRequester() }
    var settings by rememberSaveable { mutableStateOf(false) }
    val selected =
        when {
            settings -> TvRailTarget.Settings
            state.selectedTab == LauncherTab.Seerr -> TvRailTarget.Requests
            state.selectedTab == LauncherTab.Jellyfin -> TvRailTarget.CustomShelves
            else -> TvRailTarget.Home
        }
    var headerFocused by remember { mutableStateOf(false) }
    var generation by remember(state.presentationGeneration) { mutableIntStateOf(0) }
    var entry by remember(state.presentationGeneration) { mutableStateOf<Pair<TvRailTarget, Int>?>(null) }
    var requestsEntry by remember(selected, state.presentationGeneration) { mutableStateOf<(() -> Boolean)?>(null) }
    var requestsFullScreen by remember(selected, state.presentationGeneration) { mutableStateOf(false) }
    val showHeader = !requestsFullScreen
    var bodyPlaced by remember(selected) { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused

    fun select(target: TvRailTarget) {
        if (target == TvRailTarget.Discover) return
        settings = target == TvRailTarget.Settings
        val tab =
            when (target) {
                TvRailTarget.CustomShelves -> LauncherTab.Jellyfin
                TvRailTarget.Requests -> LauncherTab.Seerr
                else -> LauncherTab.Essentials
            }
        if (tab != model.state.value.selectedTab) model.accept(LauncherIntent.SelectTab(tab))
    }

    fun cancelEntry() {
        generation++
        entry = null
    }

    fun returnToHeader() {
        headerRequester.requestFocusSafely()
    }

    val modal = state.backgroundSuppressed
    LaunchedEffect(entry, selected, windowFocused, modal, headerFocused, requestsEntry, showHeader, bodyPlaced, state.apps.loaded) {
        val pending = entry ?: return@LaunchedEffect
        if (pending.first != selected || pending.second != generation || modal || !windowFocused) return@LaunchedEffect
        if (selected == TvRailTarget.Requests) {
            // Registration can change while a connection restores. Keep Down pending until focus actually leaves the header.
            if (headerFocused && showHeader) requestsEntry?.invoke()
        } else if (bodyPlaced && bodyRequester.requestFocusSafely()) {
            entry = null
        }
    }
    LaunchedEffect(Unit) {
        if (selected == TvRailTarget.Home) entry = selected to generation
    }
    BackHandler(enabled = isDefaultHome && !modal && !headerFocused && selected == TvRailTarget.Home) {}
    Column(Modifier.fillMaxSize().background(LauncherStyle.backgroundDepth)) {
        if (showHeader) {
            LauncherTheme {
                LauncherTvHeader(
                    TvLauncherNavigation(
                        selected,
                        emptyList(),
                        false,
                        headerRequester,
                        select = {
                            cancelEntry()
                            select(it)
                        },
                        enter = { target ->
                            cancelEntry()
                            if (target != TvRailTarget.Discover) {
                                select(target)
                                entry = target to generation
                            }
                        },
                        focusChanged = { focused ->
                            if (headerFocused && !focused && selected == TvRailTarget.Requests) entry = null
                            headerFocused = focused
                        },
                        cancelPendingEntry = ::cancelEntry,
                    ),
                    mediaAvailable = false,
                    headerFocus = header,
                    isDefaultHome = isDefaultHome,
                    state = state,
                    model = model,
                    onAndroidSettings = {
                        model.accept(LauncherIntent.RememberInvoker("settings"))
                        systemSettings()
                    },
                )
            }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { bodyPlaced = true }
                .focusRequester(bodyRequester)
                .focusProperties {
                    onExit = {
                        if (showHeader && requestedFocusDirection == FocusDirection.Up) returnToHeader()
                        if (showHeader &&
                            selected == TvRailTarget.Requests &&
                            (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right)
                        ) {
                            cancelFocusChange()
                        }
                    }
                }.focusGroup(),
        ) {
            when (selected) {
                TvRailTarget.Settings ->
                    LauncherTheme {
                        val focus = rememberSaveable(saver = LauncherFocus.saver) { LauncherFocus() }
                        LauncherSettingsScreen(
                            state,
                            focus,
                            model,
                            isDefaultHome,
                            Modifier.fillMaxSize(),
                            tabHeaderFocused = headerFocused,
                            returnToHeader = ::returnToHeader,
                        )
                    }
                TvRailTarget.Requests ->
                    if (!modal) {
                        key(state.presentationGeneration) {
                            val owner by koinInject<LauncherSeerrConnection>().standaloneOwner.collectAsStateWithLifecycle()
                            TvRouteScope(owner) {
                                val visit = state.presentationGeneration
                                val current: () -> Boolean = {
                                    val latest = model.state.value
                                    latest.presentationGeneration == visit &&
                                        latest.selectedTab == LauncherTab.Seerr &&
                                        latest.demoVisit == null &&
                                        !latest.backgroundSuppressed &&
                                        !latest.busy &&
                                        !latest.restoring
                                }
                                val requests = koinViewModel<SeerrViewModel>(parameters = { parametersOf(owner, current) })
                                val ui by requests.state.collectAsStateWithLifecycle()
                                val images =
                                    rememberLauncherPublicImages(
                                        ui.artworkScope(owner),
                                        demo = false,
                                    )
                                TvSeerrScreen(
                                    requests,
                                    images,
                                    headerRequester,
                                    headerFocused,
                                    generation.toLong(),
                                    registerEntry = { requestsEntry = it },
                                    onFullScreenChanged = { requestsFullScreen = it },
                                )
                            }
                        }
                    }
                TvRailTarget.CustomShelves ->
                    LauncherTheme {
                        BackHandler(enabled = !headerFocused && !modal) { returnToHeader() }
                        Column(Modifier.padding(LauncherStyle.inset)) {
                            Text(stringResource(R.string.connect_jellyfin), style = LauncherStyle.heading)
                            Button(
                                onClick = {
                                    if (state.signedIn || state.cleanupPending) {
                                        select(TvRailTarget.Settings)
                                    } else {
                                        model.accept(LauncherIntent.BeginLogin(LauncherLoginOrigin.Jellyfin))
                                    }
                                },
                            ) {
                                Text(
                                    stringResource(
                                        if (state.signedIn ||
                                            state.cleanupPending
                                        ) {
                                            R.string.header_settings
                                        } else {
                                            R.string.connect_server
                                        },
                                    ),
                                )
                            }
                        }
                    }
                else -> LauncherTheme { LauncherAppsRow(state, model, openApp, isDefaultHome) }
            }
        }
    }
}
