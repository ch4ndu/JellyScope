// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.ui.geometry.Rect

internal sealed interface LauncherIntent {
    data class RestoreSelectedTab(
        val tab: LauncherTab?,
        val seerrReturnTab: LauncherTab? = null,
        val homeResetGeneration: Int = 0,
    ) : LauncherIntent

    data class Foreground(
        val started: Boolean,
    ) : LauncherIntent

    data class Resumed(
        val externalReturn: Boolean = false,
    ) : LauncherIntent

    data object Refresh : LauncherIntent

    data object TryDemo : LauncherIntent

    data object RetryDemo : LauncherIntent

    data class DemoFavoritesChanged(
        val generation: Long,
        val ids: Set<String>,
    ) : LauncherIntent

    data object ExitDemo : LauncherIntent

    data object ToggleHero : LauncherIntent

    data class RememberInvoker(
        val key: String,
    ) : LauncherIntent

    data class SelectTab(
        val tab: LauncherTab,
    ) : LauncherIntent

    data class OpenSettings(
        val account: Boolean,
        val invoker: String,
    ) : LauncherIntent

    data class SettingsFocusHandled(
        val target: LauncherSettingsFocusTarget,
    ) : LauncherIntent

    data object HomeContentEntered : LauncherIntent

    data class BeginLogin(
        val origin: LauncherLoginOrigin,
    ) : LauncherIntent

    data object AppUnavailable : LauncherIntent

    data object BackToHome : LauncherIntent

    data object HomeInvoked : LauncherIntent

    data class ShowDialog(
        val dialog: LauncherDialog,
    ) : LauncherIntent

    data object DismissDialog : LauncherIntent

    data class CancelLogin(
        val visit: Int,
    ) : LauncherIntent

    data object RetryCleanup : LauncherIntent

    data class ShowAppMenu(
        val key: String,
        val anchor: Rect,
    ) : LauncherIntent

    data object DismissAppEdit : LauncherIntent

    data object MenuAppToOpen : LauncherIntent

    data object StartMoving : LauncherIntent

    data object FinishMoving : LauncherIntent

    data class MoveApp(
        val delta: Int,
    ) : LauncherIntent

    data class AppFocusHandled(
        val target: LauncherAppFocusTarget,
    ) : LauncherIntent
}
