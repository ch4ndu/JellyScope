// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Text
import com.jellyscope.ui.focus.rememberCenterPivotBringIntoViewSpec

@Composable
internal fun LauncherAppsEntry(
    launcher: State<LauncherUiState>,
    model: LauncherViewModel,
    onApp: (String) -> Unit,
    systemSettings: () -> Unit,
    onArtworkFocused: (ImageBitmap?) -> Unit,
    returnToRail: () -> Unit,
) {
    val state by remember(launcher) {
        derivedStateOf(structuralEqualityPolicy()) {
            with(launcher.value) {
                LauncherAppsRowState(apps, appEdit, appEditEpoch, appFocusTarget, orderWriting, backgroundSuppressed)
            }
        }
    }
    LauncherAppsRow(state, model::accept, onApp, systemSettings, onArtworkFocused, returnToRail)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LauncherAppsRow(
    state: LauncherAppsRowState,
    onIntent: (LauncherIntent) -> Unit,
    onApp: (String) -> Unit,
    systemSettings: () -> Unit,
    onArtworkFocused: (ImageBitmap?) -> Unit,
    returnToRail: () -> Unit,
) {
    val focus = rememberSaveable(saver = LauncherFocus.saver) { LauncherFocus() }
    val appKeys = remember(state.apps.catalog) { state.apps.catalog.map { "apps:${it.componentKey}" } + SYSTEM_SETTINGS_KEY }
    val moving = state.appEdit as? LauncherAppEdit.Moving
    val horizontalSpec = rememberCenterPivotBringIntoViewSpec()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var waitingForCatalog by remember { mutableStateOf(!state.apps.loaded) }
    val request = state.appFocusTarget
    LaunchedEffect(request, windowFocused, state.backgroundSuppressed, appKeys, state.apps.loaded) {
        if (!windowFocused || state.backgroundSuppressed) return@LaunchedEffect
        if (waitingForCatalog && state.apps.loaded) {
            waitingForCatalog = false
            if (focus.hasFocus && request == null) focus.request(appKeys.first())
        }
        val target =
            when (request) {
                is LauncherAppFocusTarget.App -> request.key.takeIf { it in appKeys } ?: appKeys.first()
                is LauncherAppFocusTarget.HomeContent -> appKeys.first()
                else -> return@LaunchedEffect
            }
        focus.request(target)
        onIntent(LauncherIntent.AppFocusHandled(request))
    }

    fun move(index: Int): Boolean {
        if (index < 0) returnToRail() else appKeys.getOrNull(index)?.let(focus::request)
        return true
    }
    BackHandler(enabled = moving != null && !state.backgroundSuppressed) {
        onIntent(LauncherIntent.FinishMoving)
    }
    Column(
        Modifier.padding(top = LauncherStyle.appRowPadding).launcherFocusScope(focus) { appKeys },
        verticalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
    ) {
        Text(
            stringResource(R.string.apps),
            Modifier.padding(horizontal = LauncherStyle.inset),
            style = LauncherStyle.section,
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalSpec) {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = LauncherStyle.inset, vertical = LauncherStyle.appRowPadding)
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
            ) {
                state.apps.catalog.forEachIndexed { index, app ->
                    key(app.componentKey) {
                        LauncherAppTile(
                            app,
                            app.label,
                            focus,
                            appKeys[index],
                            index,
                            state.appEditEpoch,
                            onArtworkFocused = onArtworkFocused,
                            clickLabel = stringResource(if (moving != null) R.string.finish_move else R.string.open_app),
                            direction = {
                                if (moving != null) {
                                    when (it) {
                                        Key.DirectionLeft -> {
                                            onIntent(LauncherIntent.MoveApp(-1))
                                            true
                                        }
                                        Key.DirectionRight -> {
                                            onIntent(LauncherIntent.MoveApp(1))
                                            true
                                        }
                                        Key.DirectionUp, Key.DirectionDown -> true
                                        else -> false
                                    }
                                } else {
                                    when (it) {
                                        Key.DirectionLeft -> move(index - 1)
                                        Key.DirectionRight -> move(index + 1)
                                        else -> false
                                    }
                                }
                            },
                            onClick = {
                                if (moving != null) {
                                    onIntent(LauncherIntent.FinishMoving)
                                } else {
                                    onIntent(LauncherIntent.RememberInvoker(appKeys[index]))
                                    onApp(app.componentKey)
                                }
                            },
                            onLongClick =
                                if (moving == null) {
                                    { anchor -> onIntent(LauncherIntent.ShowAppMenu(app.componentKey, anchor)) }
                                } else {
                                    null
                                },
                            moving = moving?.componentKey == app.componentKey,
                            selected = (state.appEdit as? LauncherAppEdit.Menu)?.target?.componentKey == app.componentKey,
                        )
                    }
                }
                // This action is fixed after the catalog. It never enters app order or Move.
                val settings = stringResource(R.string.system_settings)
                LauncherAppTile(
                    app = null,
                    label = settings,
                    focus = focus,
                    target = SYSTEM_SETTINGS_KEY,
                    position = appKeys.lastIndex,
                    interactionEpoch = state.appEditEpoch,
                    clickLabel = settings,
                    onArtworkFocused = onArtworkFocused,
                    direction = {
                        when (it) {
                            Key.DirectionLeft -> move(appKeys.lastIndex - 1)
                            Key.DirectionRight -> true
                            else -> false
                        }
                    },
                    onClick = {
                        onIntent(LauncherIntent.RememberInvoker(SYSTEM_SETTINGS_KEY))
                        systemSettings()
                    },
                )
            }
        }
        if (moving != null) {
            val catalog = state.apps.catalog
            val label =
                remember(catalog, moving.componentKey) {
                    catalog.firstOrNull { it.componentKey == moving.componentKey }?.label.orEmpty()
                }
            Text(
                stringResource(R.string.moving_app, label),
                Modifier.padding(horizontal = LauncherStyle.inset),
                color = LauncherStyle.text,
                style = LauncherStyle.body,
            )
            Text(
                stringResource(if (state.orderWriting) R.string.saving_app_order else R.string.move_instructions),
                Modifier.padding(horizontal = LauncherStyle.inset),
                color = LauncherStyle.muted,
                style = LauncherStyle.body,
            )
        }
        if (state.orderWriting && moving == null) {
            Text(
                stringResource(R.string.saving_app_order),
                Modifier.padding(horizontal = LauncherStyle.inset),
                style = LauncherStyle.body,
            )
        }
        if (state.apps.loaded && state.apps.catalog.isEmpty()) {
            Text(
                stringResource(R.string.apps_empty),
                Modifier.padding(horizontal = LauncherStyle.inset),
                style = LauncherStyle.body,
            )
        }
        if (!state.apps.durable) {
            Text(
                stringResource(R.string.app_order_unsaved),
                Modifier.padding(horizontal = LauncherStyle.inset),
                style = LauncherStyle.body,
            )
        }
    }
}
