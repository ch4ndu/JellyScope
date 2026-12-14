// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Text
import com.jellyscope.ui.focus.rememberCenterPivotBringIntoViewSpec
import kotlinx.coroutines.flow.first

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
    val list = rememberLazyListState()
    val request = state.appFocusTarget
    val available = windowFocused && !state.backgroundSuppressed
    // The temporary gear can take focus before the restored catalog arrives.
    val savedKey = remember(focus) { focus.current }
    var awaitingCatalog by remember { mutableStateOf(!state.apps.loaded) }
    DisposableEffect(available, appKeys, state.appEditEpoch) {
        onDispose { focus.cancel() }
    }
    val previousKey = remember(appKeys) { focus.current.takeIf { focus.hasFocus } }
    LaunchedEffect(appKeys, state.apps.loaded) {
        if (!state.apps.loaded) return@LaunchedEffect
        val firstLoad = awaitingCatalog
        awaitingCatalog = false
        if (request == null && available && (previousKey != null || focus.hasFocus)) {
            val key = if (firstLoad) savedKey else previousKey ?: focus.current
            focus.requestTile(key?.takeIf { it in appKeys } ?: appKeys.first(), appKeys, list)
        } else if (request == null && focus.current != null) {
            // Signed-out banner and drawer entry are synchronous. Keep the
            // remembered tile in reach after a catalog change without taking focus.
            val layout = snapshotFlow { list.layoutInfo }.first { it.totalItemsCount == appKeys.size }
            val key = focus.current?.takeIf { it in appKeys } ?: appKeys.first()
            val index = appKeys.indexOf(key)
            if (!focus.hasFocus && focus.pending == null && layout.visibleItemsInfo.none { it.index == index && it.key == key }) {
                list.requestScrollToItem(index)
            }
        }
    }
    LaunchedEffect(request, available, appKeys, state.apps.loaded) {
        if (!available || !state.apps.loaded) return@LaunchedEffect
        val key =
            when (request) {
                is LauncherAppFocusTarget.App -> request.key.takeIf { it in appKeys } ?: appKeys.first()
                is LauncherAppFocusTarget.HomeContent -> appKeys.first()
                else -> return@LaunchedEffect
            }
        focus.requestTile(key, appKeys, list)
        try {
            snapshotFlow { focus.pending != key || focus.isFocused(key) }.first { it }
            if (focus.isFocused(key)) onIntent(LauncherIntent.AppFocusHandled(request))
        } finally {
            if (focus.pending == key) focus.cancel()
        }
    }

    fun move(
        index: Int,
        delta: Int,
    ): Boolean {
        val from = focus.pending?.let(appKeys::indexOf)?.takeIf { it >= 0 } ?: index
        val next = from + delta
        if (next < 0) {
            focus.cancel()
            returnToRail()
        } else {
            appKeys.getOrNull(next)?.let { focus.requestTile(it, appKeys, list) }
        }
        return true
    }
    BackHandler(enabled = moving != null && !state.backgroundSuppressed) {
        onIntent(LauncherIntent.FinishMoving)
    }
    Column(
        Modifier
            .padding(top = LauncherStyle.appRowPadding)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    if (request is LauncherAppFocusTarget.App || request is LauncherAppFocusTarget.HomeContent) {
                        onIntent(LauncherIntent.RememberInvoker(focus.current ?: HOME_CONTENT))
                    }
                    if (event.key != Key.DirectionLeft && event.key != Key.DirectionRight) focus.cancel()
                }
                false
            }.launcherFocusScope(focus, appKeys, list, available),
        verticalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
    ) {
        Text(
            stringResource(R.string.apps),
            Modifier.padding(horizontal = LauncherStyle.inset),
            style = LauncherStyle.section,
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalSpec) {
            LazyRow(
                state = list,
                contentPadding = PaddingValues(horizontal = LauncherStyle.inset, vertical = LauncherStyle.appRowPadding),
                horizontalArrangement = Arrangement.spacedBy(LauncherStyle.appGap),
            ) {
                itemsIndexed(state.apps.catalog, key = { index, _ -> appKeys[index] }) { index, app ->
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
                                    Key.DirectionLeft -> move(index, -1)
                                    Key.DirectionRight -> move(index, 1)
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
                // This action is fixed after the catalog. It never enters app order or Move.
                item(key = SYSTEM_SETTINGS_KEY, contentType = "settings") {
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
                                Key.DirectionLeft -> move(appKeys.lastIndex, -1)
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
