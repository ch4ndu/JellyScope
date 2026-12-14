// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.res.stringResource
import com.jellyscope.tv.ui.TvLauncherSetting
import com.jellyscope.tv.ui.TvLauncherSetting.Icon
import com.jellyscope.tv.ui.TvSettingsDetailDialog
import com.jellyscope.tv.ui.tvLauncherServerDetail

private data class AccountSettingsState(
    val busy: Boolean,
    val restoring: Boolean,
    val backgroundSuppressed: Boolean,
    val signedIn: Boolean,
    val cleanupPending: Boolean,
    val canTryDemo: Boolean,
)

@Composable
internal fun launcherAccountSettings(
    launcher: State<LauncherUiState>,
    model: LauncherViewModel,
    isDefaultHome: Boolean,
    online: Boolean,
): List<TvLauncherSetting> {
    val state by remember(launcher) {
        derivedStateOf(structuralEqualityPolicy()) {
            with(launcher.value) {
                AccountSettingsState(busy, restoring, backgroundSuppressed, signedIn, cleanupPending, canTryDemo)
            }
        }
    }
    val available = !state.busy && !state.restoring && !state.backgroundSuppressed
    val cleanup = !state.signedIn && state.cleanupPending
    var showConnection by remember { mutableStateOf(false) }
    if (showConnection) {
        val url by remember(launcher) { derivedStateOf(structuralEqualityPolicy()) { launcher.value.serverUrl } }
        val detail = if (url.isBlank()) stringResource(R.string.signed_out) else tvLauncherServerDetail(url)
        TvSettingsDetailDialog(stringResource(R.string.connection_details), detail, onDismiss = { showConnection = false })
    }
    val accountAction =
        when {
            cleanup ->
                TvLauncherSetting(
                    Icon.RetryLogout,
                    stringResource(R.string.retry_sign_out),
                    stringResource(R.string.cleanup_failed_title),
                    available,
                ) { model.accept(LauncherIntent.RetryCleanup) }
            !online ->
                TvLauncherSetting(
                    Icon.SignIn,
                    stringResource(if (state.signedIn) R.string.sign_in_again else R.string.sign_in),
                    stringResource(
                        when {
                            state.restoring -> R.string.restoring
                            state.busy -> R.string.connection_busy
                            state.signedIn -> R.string.sign_in_required
                            else -> R.string.signed_out
                        },
                    ),
                    available,
                ) { model.accept(LauncherIntent.BeginLogin) }
            else ->
                TvLauncherSetting(
                    Icon.Refresh,
                    stringResource(R.string.refresh_account),
                    stringResource(if (state.busy) R.string.connection_busy else R.string.server_account),
                    available,
                ) { model.accept(LauncherIntent.Refresh) }
        }
    return listOfNotNull(
        accountAction,
        if (state.signedIn) {
            null
        } else {
            TvLauncherSetting(
                Icon.Server,
                stringResource(R.string.connection_details),
                stringResource(R.string.server_url),
            ) { showConnection = true }
        },
        TvLauncherSetting(
            Icon.Demo,
            stringResource(R.string.try_demo),
            stringResource(R.string.demo_library),
            state.canTryDemo,
        ) { model.accept(LauncherIntent.TryDemo) },
        TvLauncherSetting(
            Icon.Home,
            stringResource(R.string.choose_home),
            stringResource(if (isDefaultHome) R.string.default_home else R.string.android_settings),
        ) { model.accept(LauncherIntent.ShowDialog(LauncherDialog.HomeSettings)) },
    )
}
