// SPDX-License-Identifier: MPL-2.0

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.jellyscope.ui.demo

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.runCatchingCancellable
import com.jellyscope.ui.component.ChromeDimens
import com.jellyscope.ui.component.rememberScopedViewModelStoreOwner
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_close_preview
import com.jellyscope.ui.generated.resources.demo_exit
import com.jellyscope.ui.generated.resources.demo_load_error
import com.jellyscope.ui.generated.resources.demo_preview_unavailable
import com.jellyscope.ui.generated.resources.home_retry_button
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.theme.Dimensions
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val previewLogger = diagnosticLogger(DiagnosticTag.TvPlaybackLink)

/** Opens one catalog and gives the platform shell an owner and an exit action for this visit. */
@Composable
fun DemoVisitHost(
    onExit: () -> Unit,
    dpad: Boolean = false,
    content: @Composable (visit: DemoSession, exit: () -> Unit) -> Unit,
) {
    DemoCatalogHost(onExit, dpad, preview = false, content = content)
}

/** A launcher preview opens its own visit even while a different Activity has an active account. */
@Composable
fun DemoPreviewHost(
    titleId: String?,
    onClose: () -> Unit,
    dpad: Boolean = true,
    content: @Composable (visit: DemoSession, item: MediaItem, close: () -> Unit) -> Unit,
) {
    key(titleId) {
        DemoCatalogHost(onClose, dpad, preview = true) { visit, close ->
            val item = remember(visit, titleId) { visit.previewItem(titleId) }
            LaunchedEffect(item) {
                if (item == null) {
                    previewLogger.i { "stage=demo-detail event=rejected reason=title-unavailable" }
                } else {
                    previewLogger.i { "stage=demo-detail event=opened" }
                }
            }
            if (item == null) {
                DemoLoadStatus(Res.string.demo_preview_unavailable, Res.string.demo_close_preview, close, dpad)
            } else {
                Column(Modifier.fillMaxSize()) {
                    TextButton(
                        onClick = close,
                        modifier = Modifier.align(Alignment.End).demoFocusBorder(),
                    ) { Text(stringResource(Res.string.demo_close_preview)) }
                    Box(Modifier.fillMaxWidth().weight(1f)) { content(visit, item, close) }
                }
            }
        }
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
private fun DemoCatalogHost(
    onExit: () -> Unit,
    dpad: Boolean,
    preview: Boolean,
    content: @Composable (DemoSession, () -> Unit) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var visit by remember(attempt) { mutableStateOf<DemoSession?>(null) }
    var failed by remember(attempt) { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        visit =
            withContext(platformIoDispatcher()) {
                runCatchingCancellable {
                    DemoSession.open(Res.readBytes("files/demo/catalog.json").decodeToString())
                }.getOrNull()
            }
        failed = visit == null
        if (preview && failed) previewLogger.i { "stage=demo-detail event=rejected reason=catalog-unavailable" }
    }
    val current = visit
    val leave by rememberUpdatedState(onExit)
    val exit: () -> Unit =
        remember(current) {
            {
                if (current == null || current.isOpen.value) {
                    current?.close()
                    leave()
                }
            }
        }
    // Registered before the platform navigation subtree so its nested Back handlers take priority.
    BackHandler(onBack = exit)
    if (current == null) {
        DemoLoadStatus(
            message = if (failed) Res.string.demo_load_error else null,
            exitLabel = if (preview) Res.string.demo_close_preview else Res.string.demo_exit,
            onExit = exit,
            dpad = dpad,
            onRetry =
                if (failed) {
                    { attempt++ }
                } else {
                    null
                },
        )
    } else {
        key(current) {
            val owner = rememberScopedViewModelStoreOwner(current)
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { content(current, exit) }
        }
    }
    DisposableEffect(attempt) {
        onDispose { visit?.close() }
    }
}

@Composable
private fun DemoLoadStatus(
    message: StringResource?,
    exitLabel: StringResource,
    onExit: () -> Unit,
    dpad: Boolean,
    onRetry: (() -> Unit)? = null,
) {
    Box(Modifier.fillMaxSize().padding(Dimensions.screenPadding), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimensions.formSpacing)) {
            if (message != null) {
                Text(stringResource(message), color = MaterialTheme.colorScheme.onBackground)
            } else {
                CircularProgressIndicator()
            }
            if (onRetry != null) {
                OutlinedButton(onClick = onRetry, modifier = Modifier.demoInitialFocus(dpad)) {
                    Text(stringResource(Res.string.home_retry_button))
                }
            }
            OutlinedButton(onClick = onExit, modifier = Modifier.demoInitialFocus(dpad && onRetry == null)) {
                Text(stringResource(exitLabel))
            }
        }
    }
}

@Composable
internal fun Modifier.demoInitialFocus(enabled: Boolean): Modifier {
    if (!enabled) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) {
        withFrameNanos { }
        requester.requestFocusSafely()
    }
    return focusRequester(requester).demoFocusBorder()
}

@Composable
internal fun Modifier.demoFocusBorder(): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.then(
        if (focused) Modifier.border(ChromeDimens.focusBorder, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small) else Modifier,
    )
}
