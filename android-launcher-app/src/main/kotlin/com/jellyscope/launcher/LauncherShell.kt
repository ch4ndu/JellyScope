// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.jellyscope.core.domain.usecase.ObserveAppThemeUseCase
import com.jellyscope.tv.TvPlaybackLinkDelivery
import com.jellyscope.tv.ui.TvSettingsDialogAction
import com.jellyscope.tv.ui.TvSettingsDialogFrame
import com.jellyscope.tv.ui.requestTvFocusWithRetry
import com.jellyscope.ui.component.DetailText
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.theme.JellyScopeTheme
import com.jellyscope.ui.theme.toAppColorTheme
import org.koin.compose.koinInject

@Composable
internal fun LauncherShell(
    model: LauncherViewModel,
    openApp: (String) -> Unit,
    systemSettings: () -> Unit,
    isDefaultHome: Boolean,
    homeSettings: () -> Unit,
    delivery: TvPlaybackLinkDelivery,
) {
    val state = model.state.collectAsStateWithLifecycle()
    val theme by koinInject<ObserveAppThemeUseCase>()().collectAsStateWithLifecycle()
    JellyScopeTheme(theme = theme.toAppColorTheme()) {
        LauncherTvHost(model, state, openApp, systemSettings, isDefaultHome, delivery) {
            LauncherDialogs(state, model, openApp, isDefaultHome, homeSettings)
        }
    }
}

@Composable
private fun LauncherDialogs(
    state: State<LauncherUiState>,
    model: LauncherViewModel,
    openApp: (String) -> Unit,
    isDefaultHome: Boolean,
    homeSettings: () -> Unit,
) {
    LauncherTheme {
        LauncherAppActions(state, model) { model.accept(LauncherIntent.MenuAppToOpen)?.let(openApp) }
        val dialog by remember(state) { derivedStateOf(structuralEqualityPolicy()) { state.value.dialog } }
        dialog?.let {
            LauncherDialogContent(it, {
                model.accept(LauncherIntent.DismissDialog)
            }, isDefaultHome, homeSettings)
        }
    }
}

@Composable
private fun LauncherDialogContent(
    dialog: LauncherDialog,
    dismiss: () -> Unit,
    isDefaultHome: Boolean,
    homeSettings: () -> Unit,
) {
    if (dialog == LauncherDialog.HomeSettings) {
        val confirm = remember { FocusRequester() }
        val cancel = remember { FocusRequester() }
        TvSettingsDialogFrame(stringResource(R.string.choose_home), dismiss) {
            val windowFocused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(windowFocused) {
                if (windowFocused) requestTvFocusWithRetry { confirm.requestFocusSafely() }
            }
            DetailText(text = stringResource(R.string.home_settings_prompt))
            DetailText(text = stringResource(if (isDefaultHome) R.string.home_selected else R.string.home_not_selected))
            DetailText(text = stringResource(R.string.home_support))
            TvSettingsDialogAction(
                stringResource(R.string.open_android_home_settings),
                confirm,
                homeSettings,
                modifier =
                    Modifier.focusProperties {
                        down = cancel
                        right = cancel
                    },
            )
            TvSettingsDialogAction(
                stringResource(R.string.cancel),
                cancel,
                dismiss,
                modifier =
                    Modifier.focusProperties {
                        up = confirm
                        left = confirm
                    },
            )
        }
        return
    }
    val focus = remember(dialog) { LauncherFocus() }
    val title =
        when (dialog) {
            LauncherDialog.SystemSettings -> R.string.settings_unavailable_title
            LauncherDialog.HomeSettings -> R.string.choose_home
            LauncherDialog.HomeSettingsUnavailable -> R.string.home_settings_unavailable_title
            LauncherDialog.AppUnavailable -> R.string.app_unavailable_title
            LauncherDialog.CleanupFailed -> R.string.cleanup_failed_title
        }
    val message =
        when (dialog) {
            LauncherDialog.SystemSettings -> R.string.settings_unavailable_message
            LauncherDialog.HomeSettings -> R.string.home_settings_prompt
            LauncherDialog.HomeSettingsUnavailable -> R.string.home_settings_unavailable_message
            LauncherDialog.AppUnavailable -> R.string.app_unavailable_message
            LauncherDialog.CleanupFailed -> R.string.cleanup_failed_message
        }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(dialog, windowFocused) { if (windowFocused) focus.request("dismiss") }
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
