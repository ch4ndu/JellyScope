// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import com.jellyscope.tv.tvLauncherBackground
import com.jellyscope.tv.ui.TvLauncherAccountSettings
import com.jellyscope.tv.ui.TvNavigationDrawer
import com.jellyscope.tv.ui.TvRailTarget
import com.jellyscope.tv.ui.TvRouteScope
import com.jellyscope.tv.ui.TvSeerrScreen
import com.jellyscope.tv.ui.TvSettingsBackdrop
import com.jellyscope.tv.ui.requestTvFocusWithRetry
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.seerr.SeerrViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Apps, the account panel and the installation's Seerr account have no Jellyfin route owner. */
@Composable
internal fun SignedOutLauncher(
    launcher: State<LauncherUiState>,
    state: LauncherHostState,
    model: LauncherViewModel,
    openApp: (String) -> Unit,
    systemSettings: () -> Unit,
    isDefaultHome: Boolean,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val railRequester = remember { FocusRequester() }
    val bodyRequester = remember { FocusRequester() }
    val appsRequester = remember { FocusRequester() }
    val bannerRequester = remember { FocusRequester() }
    var appsFocused by remember { mutableStateOf(false) }
    var artwork by remember { mutableStateOf<ImageBitmap?>(null) }
    val selectedTab by remember(launcher) { derivedStateOf(structuralEqualityPolicy()) { launcher.value.selectedTab } }
    val loaded by remember(launcher) { derivedStateOf(structuralEqualityPolicy()) { launcher.value.apps.loaded } }
    val selected =
        when (selectedTab) {
            LauncherTab.Settings -> TvRailTarget.Settings
            LauncherTab.Seerr -> TvRailTarget.Requests
            LauncherTab.Home -> TvRailTarget.Home
        }
    var railFocused by remember { mutableStateOf(false) }
    var generation by remember(state.presentationGeneration) { mutableIntStateOf(0) }
    var entry by remember(state.presentationGeneration) { mutableStateOf<Pair<TvRailTarget, Int>?>(null) }
    var requestsEntry by remember(selected, state.presentationGeneration) { mutableStateOf<(() -> Boolean)?>(null) }
    var requestsFullScreen by remember(selected, state.presentationGeneration) { mutableStateOf(false) }
    val showRail = !requestsFullScreen
    var bodyPlaced by remember(selected) { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused

    fun select(target: TvRailTarget) {
        val tab =
            when (target) {
                TvRailTarget.Settings -> LauncherTab.Settings
                TvRailTarget.Requests -> LauncherTab.Seerr
                TvRailTarget.Home -> LauncherTab.Home
                else -> return
            }
        if (tab != model.state.value.selectedTab) model.accept(LauncherIntent.SelectTab(tab))
    }

    fun cancelEntry() {
        generation++
        entry = null
    }

    fun returnToRail() {
        railRequester.requestFocusSafely()
    }

    val modal = state.backgroundSuppressed
    LaunchedEffect(entry, selected, windowFocused, modal, railFocused, requestsEntry, showRail, bodyPlaced, loaded) {
        val pending = entry ?: return@LaunchedEffect
        if (pending.first != selected || pending.second != generation || modal || !windowFocused) return@LaunchedEffect
        if (selected == TvRailTarget.Requests) {
            // Registration can change while a connection restores. Keep entry pending until focus leaves the rail.
            if (railFocused && showRail) requestsEntry?.invoke()
        } else if (bodyPlaced && bodyRequester.requestFocusSafely()) {
            entry = null
        }
    }

    fun enter(target: TvRailTarget) {
        cancelEntry()
        select(target)
        entry = target to generation
    }

    val returnTarget = state.returnTarget
    LaunchedEffect(returnTarget, windowFocused, modal, bodyPlaced, selected) {
        if (returnTarget == null || !windowFocused || modal || !bodyPlaced) return@LaunchedEffect
        val target = if (selected == TvRailTarget.Home) bannerRequester else bodyRequester
        if (requestTvFocusWithRetry { target.requestFocusSafely() }) {
            model.accept(LauncherIntent.AppFocusHandled(returnTarget))
        }
    }
    LaunchedEffect(Unit) {
        if (returnTarget != null) return@LaunchedEffect
        if (selected == TvRailTarget.Home) {
            entry = selected to generation
        } else {
            returnToRail()
        }
    }
    BackHandler(enabled = !modal && !railFocused && selected == TvRailTarget.Home && !state.editing) {
        if (appsFocused) returnToRail() else appsRequester.requestFocusSafely()
    }
    TvNavigationDrawer(
        underlay = {
            when (selected) {
                TvRailTarget.Home -> Box(Modifier.fillMaxSize().tvLauncherBackground(artwork))
                TvRailTarget.Settings -> TvSettingsBackdrop()
                else -> Unit
            }
        },
        drawerState = drawer,
        selected = selected,
        modifier = Modifier.fillMaxSize().background(LauncherStyle.backgroundDepth),
        visible = showRail,
        mediaAvailable = false,
        selectedItemFocusRequester = railRequester,
        onSelect = ::select,
        onTargetFocused = ::select,
        onImmediateTargetFocused = { cancelEntry() },
        onNavigationInput = ::cancelEntry,
        onFocusStateChanged = { focused ->
            if (railFocused && !focused && selected == TvRailTarget.Requests) entry = null
            railFocused = focused
        },
        onExitRight = { target ->
            enter(target)
            true
        },
        onDrawerBack =
            when {
                selected == TvRailTarget.Home -> ({ enter(TvRailTarget.Home) })
                isDefaultHome -> ({ model.accept(LauncherIntent.HomeInvoked) })
                else -> null
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { bodyPlaced = true }
                .focusRequester(bodyRequester)
                .focusProperties {
                    onExit = {
                        if (showRail && requestedFocusDirection == FocusDirection.Left) returnToRail()
                    }
                }.focusGroup(),
        ) {
            when (selected) {
                TvRailTarget.Settings ->
                    TvLauncherAccountSettings(
                        settings = launcherAccountSettings(launcher, model, isDefaultHome, online = false),
                        railFocused = railFocused,
                        returnToRail = ::returnToRail,
                    )
                TvRailTarget.Requests ->
                    if (!modal) {
                        val owner by koinInject<LauncherSeerrConnection>().standaloneOwner.collectAsStateWithLifecycle()
                        key(state.presentationGeneration, owner) {
                            TvRouteScope(owner) {
                                val visit = state.presentationGeneration
                                val current: () -> Boolean = {
                                    val latest = model.state.value
                                    latest.presentationGeneration == visit &&
                                        latest.selectedTab == LauncherTab.Seerr &&
                                        !latest.demoActive &&
                                        !latest.backgroundSuppressed &&
                                        !latest.busy &&
                                        !latest.restoring
                                }
                                val requests = koinViewModel<SeerrViewModel>(parameters = { parametersOf(owner, current) })
                                val ui = requests.state.collectAsStateWithLifecycle()
                                val artworkScope by remember(requests, owner) {
                                    derivedStateOf(structuralEqualityPolicy()) {
                                        val currentUi = ui.value
                                        if (currentUi.ownerValid && !currentUi.restricted) currentUi.artworkScope(owner) else null
                                    }
                                }
                                TvSeerrScreen(
                                    requests,
                                    rememberLauncherPublicImages(artworkScope),
                                    railRequester,
                                    railFocused,
                                    generation.toLong(),
                                    registerEntry = { requestsEntry = it },
                                    onFullScreenChanged = { requestsFullScreen = it },
                                )
                            }
                        }
                    }
                else ->
                    LauncherTheme {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .focusRestorer()
                                .focusGroup()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.focusRequester(appsRequester).onFocusChanged { appsFocused = it.hasFocus }.focusGroup()) {
                                LauncherAppsEntry(launcher, model, openApp, systemSettings, { artwork = it }, ::returnToRail)
                            }
                            SignInBanner(launcher, bannerRequester, onFocused = { artwork = null }) {
                                model.accept(LauncherIntent.BeginLogin)
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun SignInBanner(
    launcher: State<LauncherUiState>,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onSignIn: () -> Unit,
) {
    val available by remember(launcher) {
        derivedStateOf(structuralEqualityPolicy()) {
            with(launcher.value) { if (restoring || signedIn || cleanupPending) null else !busy }
        }
    }
    val enabled = available ?: return
    Row(
        Modifier
            .padding(horizontal = LauncherStyle.inset)
            .fillMaxWidth()
            .background(LauncherStyle.surface, RoundedCornerShape(LauncherStyle.radius))
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.connect_jellyfin), style = LauncherStyle.section)
            Text(stringResource(R.string.connect_jellyfin_message), style = LauncherStyle.body, color = LauncherStyle.muted)
        }
        Spacer(Modifier.width(20.dp))
        Button(
            onClick = onSignIn,
            enabled = enabled,
            modifier = Modifier.focusRequester(requester).onFocusChanged { if (it.isFocused) onFocused() },
        ) {
            Text(stringResource(R.string.sign_in))
        }
    }
}
