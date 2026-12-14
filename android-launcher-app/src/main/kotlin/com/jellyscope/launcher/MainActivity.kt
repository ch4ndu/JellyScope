// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color.TRANSPARENT
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.jellyscope.tv.TvPlaybackLinkDelivery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {
    private val model: LauncherViewModel by viewModel()
    private val delivery = TvPlaybackLinkDelivery(this, strictLauncherEntry = true)
    private var externalReturn = false
    private var resumedSinceStart = false
    private var isDefaultHome by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT),
        )
        (application as LauncherApplication).activityState = model.state
        val home = intent.isHomeDelivery()
        delivery.restore(savedInstanceState, clearMedia = home)
        if (savedInstanceState == null && home) model.accept(LauncherIntent.HomeInvoked)
        val savedTab = savedInstanceState?.getString(STATE_SELECTED_TAB)
        model.accept(
            LauncherIntent.RestoreSelectedTab(
                LauncherTab.entries.firstOrNull { it.name == savedTab },
                savedInstanceState?.getInt(STATE_HOME_RESET_GENERATION) ?: 0,
            ),
        )
        setContent {
            LauncherShell(model, ::openApp, ::openSystemSettings, isDefaultHome, ::openHomeSettings, delivery)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val state = model.state.value
        delivery.save(outState)
        outState.putInt(STATE_HOME_RESET_GENERATION, state.homeResetGeneration)
        outState.putString(STATE_SELECTED_TAB, state.selectedTab.name)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val home = intent.isHomeDelivery()
        // A foreground HOME can pause and resume this same Activity. Leave the current
        // delivery and the keyed navigation tree intact when Home is already showing.
        // A demo or playback-link dialog owns a separate window over the Home route.
        val foregroundHome = home && resumedSinceStart && !externalReturn && hasWindowFocus()
        model.repeatedHome = foregroundHome && !delivery.hasPendingLink && model.isShowingHome()
        if (model.repeatedHome) return
        delivery.receive(intent, clearMedia = home)
        if (home) model.accept(LauncherIntent.HomeInvoked)
    }

    override fun onDestroy() {
        val host = application as LauncherApplication
        if (!isChangingConfigurations && host.activityState === model.state) host.activityState = null
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        model.accept(LauncherIntent.Foreground(true))
    }

    override fun onResume() {
        super.onResume()
        resumedSinceStart = true
        if (model.repeatedHome) return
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

    override fun onPause() {
        model.repeatedHome = false
        super.onPause()
    }

    override fun onStop() {
        resumedSinceStart = false
        model.repeatedHome = false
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

private const val STATE_HOME_RESET_GENERATION = "launcher.homeResetGeneration"
private const val STATE_SELECTED_TAB = "launcher.selectedTab"
