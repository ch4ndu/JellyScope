// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {
    private val model: LauncherViewModel by viewModel()
    private var externalReturn = false
    private var isDefaultHome by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.isHomeDelivery()) model.accept(LauncherIntent.HomeInvoked)
        val savedTab = savedInstanceState?.getString(STATE_SELECTED_TAB)
        model.accept(LauncherIntent.RestoreSelectedTab(LauncherTab.entries.firstOrNull { it.name == savedTab }))
        val images = get<LauncherImages>()
        setContent {
            LauncherShell(model, images, ::openApp, ::openSystemSettings, ::openMedia, isDefaultHome, ::openHomeSettings)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val state = model.state.value
        outState.putString(STATE_SELECTED_TAB, (state.demoVisit?.returnTab ?: state.selectedTab).name)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.isHomeDelivery()) model.accept(LauncherIntent.HomeInvoked)
    }

    override fun onStart() {
        super.onStart()
        model.accept(LauncherIntent.Foreground(true))
    }

    override fun onResume() {
        super.onResume()
        isDefaultHome =
            try {
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val resolved = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
                resolved?.let { ComponentName(it.packageName, it.name) == componentName } == true
            } catch (failure: Exception) {
                launcherFailure("home-default", failure)
                false
            }
        model.accept(LauncherIntent.Resumed(externalReturn))
        externalReturn = false
    }

    override fun onStop() {
        model.accept(LauncherIntent.Foreground(false))
        super.onStop()
    }

    private fun openApp(key: String) {
        lifecycleScope.launch {
            try {
                val intent = get<LauncherAppsRepository>().launchIntent(key)
                if (intent == null || !launch(intent, "app-launch")) model.accept(LauncherIntent.AppUnavailable)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                launcherFailure("app-launch", failure)
                model.accept(LauncherIntent.AppUnavailable)
            }
        }
    }

    private fun openSystemSettings() {
        if (!launch(
                Intent(Settings.ACTION_SETTINGS),
                "system-settings",
            )
        ) {
            model.accept(LauncherIntent.ShowDialog(LauncherDialog.SystemSettings))
        }
    }

    private fun openHomeSettings() {
        if (!launch(
                Intent(Settings.ACTION_HOME_SETTINGS),
                "home-settings",
            )
        ) {
            model.accept(LauncherIntent.ShowDialog(LauncherDialog.HomeSettingsUnavailable))
        }
    }

    private fun Intent.isHomeDelivery(): Boolean = action == Intent.ACTION_MAIN && hasCategory(Intent.CATEGORY_HOME) && data == null

    private fun openMedia(
        rowId: String,
        itemId: String,
        presentationKey: String?,
    ) {
        fun currentSelection(): LauncherUiState? = model.state.value.takeIf { it.hasMediaSelection(rowId, itemId, presentationKey) }

        fun feedback(dialog: LauncherDialog) {
            if (currentSelection() != null) model.accept(LauncherIntent.ShowDialog(dialog))
        }

        val origin = currentSelection()
        if (origin == null) {
            Log.i("Launcher", "stage=details-select event=rejected reason=selection-changed")
            return
        }
        val demo = origin.demoVisit != null
        val intent =
            if (demo) {
                JellyScopePlaybackContract.demoIntent(itemId)
            } else {
                playbackSession(origin)?.let { JellyScopePlaybackContract.detailsIntent(it.serverId, it.userId, itemId) }
            }
        if (intent == null) {
            feedback(LauncherDialog.PlaybackStale)
            return
        }
        model.accept(LauncherIntent.RememberInvoker("row:$rowId:$itemId"))
        try {
            val player = ComponentName(JellyScopePlaybackContract.PLAYER_PACKAGE, JellyScopePlaybackContract.PLAYER_ACTIVITY)
            if (!packageManager.getActivityInfo(player, 0).canReceiveLauncherLink()) {
                Log.i("Launcher", "stage=details-resolve event=rejected reason=target-unavailable")
                feedback(LauncherDialog.PlaybackUnavailable)
                return
            }
            val expected =
                if (demo) ComponentName(JellyScopePlaybackContract.PLAYER_PACKAGE, JellyScopePlaybackContract.DEMO_ACTIVITY) else player
            val resolved = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            if (resolved == null ||
                !resolved.canReceiveLauncherLink() ||
                ComponentName(resolved.packageName, resolved.name) != expected
            ) {
                val reason = if (demo) "demo-unsupported" else "details-unsupported"
                Log.i("Launcher", "stage=details-resolve event=rejected reason=$reason")
                feedback(if (demo) LauncherDialog.DemoUnsupported else LauncherDialog.DetailsUnsupported)
                return
            }
            // Resolution may block. Recheck current authority immediately before dispatch,
            // with no coroutine or suspension between this check and startActivity.
            val latest = currentSelection() ?: return
            if (!demo && playbackSession(latest) == null) {
                feedback(LauncherDialog.PlaybackStale)
                return
            }
            if (!launch(intent.setComponent(expected), if (demo) "demo-launch" else "details-launch")) {
                feedback(LauncherDialog.PlaybackFailed)
            }
        } catch (failure: PackageManager.NameNotFoundException) {
            launcherFailure("details-target", failure)
            feedback(LauncherDialog.PlaybackUnavailable)
        } catch (failure: SecurityException) {
            launcherFailure("details-resolve", failure)
            feedback(LauncherDialog.PlaybackFailed)
        }
    }

    private fun ActivityInfo.canReceiveLauncherLink(): Boolean = enabled && applicationInfo.enabled && exported

    private fun playbackSession(current: LauncherUiState): Session? {
        val loggedIn = get<SessionRepository>().sessionState.value as? SessionState.LoggedIn ?: return null
        val key = LauncherBoundary(loggedIn.session.accountIdentity(), loggedIn.boundaryEpoch).key
        return loggedIn.session.takeIf { current.boundaryKey == key && current.media.boundaryKey == key }
    }

    private fun launch(
        intent: Intent,
        stage: String,
    ): Boolean =
        try {
            startActivity(intent)
            externalReturn = true
            true
        } catch (failure: ActivityNotFoundException) {
            launcherFailure(stage, failure)
            false
        } catch (failure: SecurityException) {
            launcherFailure(stage, failure)
            false
        }
}

private const val STATE_SELECTED_TAB = "launcher.selectedTab"
