// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.jellyscope.core.domain.usecase.ObserveAppThemeUseCase
import com.jellyscope.tv.TvPlaybackLinkDelivery
import com.jellyscope.ui.theme.JellyScopeTheme
import com.jellyscope.ui.theme.toAppColorTheme
import org.koin.compose.koinInject

@Composable
internal fun LauncherShell(
    model: LauncherViewModel,
    images: LauncherImages,
    openApp: (String) -> Unit,
    systemSettings: () -> Unit,
    isDefaultHome: Boolean,
    homeSettings: () -> Unit,
    delivery: TvPlaybackLinkDelivery,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val theme by koinInject<ObserveAppThemeUseCase>()().collectAsStateWithLifecycle()
    JellyScopeTheme(theme = theme.toAppColorTheme()) {
        LauncherTvHost(model, state, images, openApp, systemSettings, isDefaultHome, delivery) {
            LauncherDialogs(state, model, openApp, isDefaultHome, homeSettings)
        }
    }
}

@Composable
private fun LauncherDialogs(
    state: LauncherUiState,
    model: LauncherViewModel,
    openApp: (String) -> Unit,
    isDefaultHome: Boolean,
    homeSettings: () -> Unit,
) {
    LauncherTheme {
        if (state.route != LauncherRoute.Home) {
            val modalFocus = remember(state.route) { LauncherFocus() }
            modalFocus.enabled = state.dialog == null
            val dismiss: () -> Unit = {
                if (state.route ==
                    LauncherRoute.Login
                ) {
                    model.accept(LauncherIntent.CancelLogin(state.loginVisit))
                } else {
                    model.accept(LauncherIntent.BackToHome)
                }
            }
            Dialog(
                onDismissRequest = dismiss,
                properties =
                    DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false,
                        dismissOnClickOutside = false,
                        dismissOnBackPress = false,
                    ),
            ) {
                val settingsPanel = state.route == LauncherRoute.Settings
                val modalModifier =
                    when {
                        settingsPanel -> Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)
                        else -> Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
                    }
                Box(
                    modalModifier
                        .then(if (state.dialog != null) Modifier.clearAndSetSemantics {} else Modifier)
                        .onPreviewKeyEvent { state.dialog != null || it.isRepeatedLauncherActivation },
                    contentAlignment = if (settingsPanel) Alignment.CenterEnd else Alignment.TopStart,
                ) {
                    when (state.route) {
                        LauncherRoute.Settings ->
                            LauncherSettingsScreen(
                                state,
                                modalFocus,
                                model,
                                isDefaultHome,
                                Modifier
                                    .widthIn(max = 360.dp)
                                    .fillMaxWidth()
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)),
                            )
                        LauncherRoute.Login -> key(state.loginVisit) { LauncherAccountLogin(state, model) }
                        LauncherRoute.Home -> Unit
                    }
                }
            }
        }
        LauncherAppActions(state, model) { model.accept(LauncherIntent.MenuAppToOpen)?.let(openApp) }
        state.dialog?.takeUnless { it == LauncherDialog.Logout }?.let {
            LauncherDialogContent(it, {
                model.accept(LauncherIntent.DismissDialog)
            }, isDefaultHome, homeSettings, state.demoVisit != null)
        }
    }
}

@Composable
private fun LauncherDialogContent(
    dialog: LauncherDialog,
    dismiss: () -> Unit,
    isDefaultHome: Boolean,
    homeSettings: () -> Unit,
    guest: Boolean,
) {
    val focus = remember(dialog) { LauncherFocus() }
    val title =
        when (dialog) {
            LauncherDialog.SystemSettings -> R.string.settings_unavailable_title
            LauncherDialog.HomeSettings -> R.string.choose_home
            LauncherDialog.HomeSettingsUnavailable -> R.string.home_settings_unavailable_title
            LauncherDialog.AppUnavailable -> R.string.app_unavailable_title
            LauncherDialog.PlaybackStale -> R.string.playback_stale_title
            LauncherDialog.Logout -> return
            LauncherDialog.CleanupFailed -> R.string.cleanup_failed_title
        }
    val message =
        when (dialog) {
            LauncherDialog.SystemSettings -> R.string.settings_unavailable_message
            LauncherDialog.HomeSettings -> R.string.home_settings_prompt
            LauncherDialog.HomeSettingsUnavailable -> R.string.home_settings_unavailable_message
            LauncherDialog.AppUnavailable -> R.string.app_unavailable_message
            LauncherDialog.PlaybackStale -> if (guest) R.string.demo_selection_changed else R.string.playback_stale_message
            LauncherDialog.Logout -> return
            LauncherDialog.CleanupFailed -> R.string.cleanup_failed_message
        }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        val homePrompt = dialog == LauncherDialog.HomeSettings
        LaunchedEffect(dialog, windowFocused) { if (windowFocused) focus.request(if (homePrompt) "confirm" else "dismiss") }
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp)
                .widthIn(
                    max = 520.dp,
                ).heightIn(max = 480.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
                .focusGroup()
                .onPreviewKeyEvent { it.isRepeatedLauncherActivation },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(title), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(message), color = MaterialTheme.colorScheme.onSurface)
            if (homePrompt) {
                Text(stringResource(if (isDefaultHome) R.string.home_selected else R.string.home_not_selected))
                Text(stringResource(R.string.home_support), color = LauncherStyle.muted)
                Column(
                    Modifier.onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown &&
                            it.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
                        ) {
                            focus.request(if (it.key == Key.DirectionUp || it.key == Key.DirectionLeft) "confirm" else "dismiss")
                            true
                        } else {
                            false
                        }
                    },
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LauncherAccountAction(R.string.open_android_home_settings, focus, "confirm", true, homeSettings)
                    LauncherAccountAction(R.string.cancel, focus, "dismiss", true, dismiss)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(
                        onClick = dismiss,
                        modifier =
                            Modifier.launcherFocus(focus, "dismiss").focusProperties {
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            },
                    ) { Text(stringResource(R.string.dismiss)) }
                }
            }
        }
    }
}
