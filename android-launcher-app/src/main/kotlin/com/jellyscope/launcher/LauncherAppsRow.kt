// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Text
import com.jellyscope.ui.focus.rememberCenterPivotBringIntoViewSpec

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LauncherAppsRow(
    state: LauncherUiState,
    model: LauncherViewModel,
    onApp: (String) -> Unit,
    isDefaultHome: Boolean,
) {
    val focus = rememberSaveable(saver = LauncherFocus.saver) { LauncherFocus() }
    val appKeys = remember(state.apps.catalog) { state.apps.catalog.map { "apps:${it.componentKey}" } }
    val moving = state.appEdit as? LauncherAppEdit.Moving
    val horizontalSpec = rememberCenterPivotBringIntoViewSpec()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var emptyRowFocused by remember { mutableStateOf(false) }
    val request = state.appFocusTarget
    LaunchedEffect(request, windowFocused, state.backgroundSuppressed, appKeys) {
        if (!windowFocused || state.backgroundSuppressed || appKeys.isEmpty()) return@LaunchedEffect
        if (emptyRowFocused && request == null) {
            emptyRowFocused = false
            focus.request(appKeys.first())
            return@LaunchedEffect
        }
        val target =
            when (request) {
                is LauncherAppFocusTarget.App -> request.key.takeIf { it in appKeys } ?: appKeys.first()
                is LauncherAppFocusTarget.HomeContent -> if (request.appsOnly) appKeys.first() else return@LaunchedEffect
                else -> return@LaunchedEffect
            }
        focus.request(target)
        model.accept(LauncherIntent.AppFocusHandled(request))
    }

    fun move(index: Int): Boolean {
        appKeys.getOrNull(index)?.let(focus::request)
        return true
    }
    val activity = LocalActivity.current
    BackHandler(enabled = !state.backgroundSuppressed && (moving != null || focus.hasFocus || emptyRowFocused)) {
        if (moving != null) {
            model.accept(LauncherIntent.FinishMoving)
        } else if (!isDefaultHome) {
            activity?.finish()
        }
    }
    Column(
        if (appKeys.isEmpty()) {
            Modifier
                .onFocusChanged {
                    emptyRowFocused = it.hasFocus
                }.focusable()
        } else {
            Modifier.launcherFocusScope(focus) { appKeys }
        },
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
                            clickLabel = stringResource(if (moving != null) R.string.finish_move else R.string.open_app),
                            onFocused = {
                                if (!state.backgroundSuppressed) {
                                    if (state.homeTabActivation) model.accept(LauncherIntent.HomeContentEntered)
                                    focus.rememberRow("apps", appKeys[index], index)
                                }
                            },
                            direction = {
                                if (moving != null) {
                                    when (it) {
                                        Key.DirectionLeft -> {
                                            model.accept(LauncherIntent.MoveApp(-1))
                                            true
                                        }
                                        Key.DirectionRight -> {
                                            model.accept(LauncherIntent.MoveApp(1))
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
                                    model.accept(LauncherIntent.FinishMoving)
                                } else {
                                    model.accept(LauncherIntent.RememberInvoker(appKeys[index]))
                                    onApp(app.componentKey)
                                }
                            },
                            onLongClick =
                                if (moving == null) {
                                    { anchor -> model.accept(LauncherIntent.ShowAppMenu(app.componentKey, anchor)) }
                                } else {
                                    null
                                },
                            moving = moving?.componentKey == app.componentKey,
                            selected = (state.appEdit as? LauncherAppEdit.Menu)?.target?.componentKey == app.componentKey,
                        )
                    }
                }
            }
        }
        if (moving != null) {
            Text(
                stringResource(R.string.moving_app, state.editedApp?.label.orEmpty()),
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
