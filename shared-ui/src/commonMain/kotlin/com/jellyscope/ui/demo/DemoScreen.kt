// SPDX-License-Identifier: MPL-2.0

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.jellyscope.ui.demo

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import coil3.ImageLoader
import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.demo.DemoKind
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.runCatchingCancellable
import com.jellyscope.ui.component.BackButton
import com.jellyscope.ui.component.ChromeDimens
import com.jellyscope.ui.component.DesktopScrollOrientation
import com.jellyscope.ui.component.desktopScrollInput
import com.jellyscope.ui.component.dismissKeyboardOnTap
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.app_name
import com.jellyscope.ui.generated.resources.demo_close_preview
import com.jellyscope.ui.generated.resources.demo_exit
import com.jellyscope.ui.generated.resources.demo_load_error
import com.jellyscope.ui.generated.resources.demo_preview_unavailable
import com.jellyscope.ui.generated.resources.home_retry_button
import com.jellyscope.ui.generated.resources.launch_mark_solid
import com.jellyscope.ui.image.rememberDemoArtworkLoader
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.theme.Dimensions
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private enum class DemoOpenError(
    val message: StringResource,
    val reason: String,
) {
    Catalog(Res.string.demo_load_error, "catalog-unavailable"),
    Title(Res.string.demo_preview_unavailable, "title-unavailable"),
}

private val previewLogger = diagnosticLogger(DiagnosticTag.TvPlaybackLink)

@OptIn(ExperimentalResourceApi::class)
@Composable
fun DemoScreen(
    onExit: () -> Unit,
    dpad: Boolean = false,
    previewTitleId: String? = null,
) {
    var attempt by remember(previewTitleId) { mutableIntStateOf(0) }
    var session by remember(previewTitleId) { mutableStateOf<DemoSession?>(null) }
    var error by remember(previewTitleId) { mutableStateOf<DemoOpenError?>(null) }
    LaunchedEffect(previewTitleId, attempt) {
        error = null
        val opened =
            withContext(platformIoDispatcher()) {
                runCatchingCancellable {
                    DemoSession.open(Res.readBytes("files/demo/catalog.json").decodeToString())
                }.getOrNull()
            }
        val failure =
            when {
                opened == null -> DemoOpenError.Catalog
                previewTitleId != null && !opened.isLibraryTitle(previewTitleId) -> DemoOpenError.Title
                else -> null
            }
        if (previewTitleId != null) {
            if (failure == null) {
                previewLogger.i { "stage=demo-detail event=opened" }
            } else {
                previewLogger.i { "stage=demo-detail event=rejected reason=${failure.reason}" }
            }
        }
        if (failure == null) session = opened else error = failure
    }
    val exitLabel = stringResource(if (previewTitleId == null) Res.string.demo_exit else Res.string.demo_close_preview)
    val current = session
    if (current == null) {
        val failure = error
        BackHandler(onBack = onExit)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimensions.formSpacing)) {
                if (failure != null) {
                    Text(stringResource(failure.message), color = MaterialTheme.colorScheme.onBackground)
                    if (failure == DemoOpenError.Catalog) {
                        DemoButton(stringResource(Res.string.home_retry_button), { attempt++ }, Modifier.demoInitialFocus(dpad))
                    }
                } else {
                    CircularProgressIndicator()
                }
                DemoButton(exitLabel, onExit, Modifier.demoInitialFocus(dpad && failure != DemoOpenError.Catalog))
            }
        }
        return
    }

    DisposableEffect(current) { onDispose { current.reset() } }
    val browser = remember(current, dpad, previewTitleId) { DemoBrowser(current, dpad, previewTitleId) }
    val loader = rememberDemoArtworkLoader()
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        DemoBrowserContent(browser, loader, exitLabel, onExit)
    }
}

private fun DemoSession.isLibraryTitle(id: String): Boolean {
    val detail = detail(id) ?: return false
    return when (detail.card.kind) {
        DemoKind.Movie, DemoKind.Series, DemoKind.Episode -> detail.request == null
        else -> false
    }
}

@Composable
private fun DemoBrowserContent(
    browser: DemoBrowser,
    loader: ImageLoader,
    exitLabel: String,
    onExit: () -> Unit,
) {
    BackHandler(enabled = browser.dialog == null) { browser.back(onExit) }
    val entry = browser.entry
    val navScroll = if (browser.isDetailPreview) null else rememberScrollState()
    key(entry) {
        val entryFocus = remember { entry.lastFocus ?: if (entry.nested) DETAIL_HEADING else browser.tab.name }
        LaunchedEffect(entry) {
            if (browser.dpad) entry.pendingFocus = entryFocus
        }
        Column(Modifier.fillMaxSize().dismissKeyboardOnTap()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dimensions.formSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
            ) {
                if (entry.nested && !browser.dpad) BackButton(onClick = { browser.back(onExit) })
                Image(painterResource(Res.drawable.launch_mark_solid), null, Modifier.size(Dimensions.searchIconSize))
                Text(
                    stringResource(Res.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.weight(1f))
                DemoButton(exitLabel, onExit, Modifier.demoFocus(browser, "exit"))
            }
            if (navScroll != null) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .desktopScrollInput(navScroll, DesktopScrollOrientation.Horizontal)
                            .horizontalScroll(navScroll)
                            .padding(horizontal = Dimensions.formSpacing),
                    horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
                ) {
                    DemoTab.entries.forEach { tab ->
                        FilterChip(
                            selected = browser.tab == tab,
                            onClick = { browser.selectTab(tab) },
                            label = { Text(stringResource(tab.label)) },
                            modifier = Modifier.demoFocus(browser, tab.name),
                        )
                    }
                }
            }
            HorizontalDivider()
            if (entry.id != null) {
                DemoDetailPage(browser, entry.id, loader)
            } else if (browser.tab == DemoTab.Requests) {
                DemoRequestsPage(browser, loader)
            } else {
                DemoLibraryPage(browser, loader)
            }
        }
    }
    browser.dialog?.let { dialog -> key(dialog) { DemoOverlay(browser, dialog) } }
}

@Composable
internal fun DemoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    if (primary) {
        Button(onClick = onClick, enabled = enabled, modifier = modifier) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(text) }
    }
}

@Composable
internal fun Modifier.demoInitialFocus(enabled: Boolean): Modifier {
    val requester = remember { FocusRequester() }
    LaunchedEffect(enabled) {
        if (enabled) {
            withFrameNanos { }
            requester.requestFocusSafely()
        }
    }
    return focusRequester(requester).demoFocusBorder()
}

@Composable
internal fun Modifier.demoFocus(
    browser: DemoBrowser,
    token: String,
): Modifier {
    val entry = browser.entry
    val requester = remember { FocusRequester() }
    val requested = entry.pendingFocus == token && browser.dialog == null
    LaunchedEffect(requested) {
        if (requested) {
            withFrameNanos { }
            if (requester.requestFocusSafely()) entry.pendingFocus = null
        }
    }
    return focusRequester(requester)
        .onFocusChanged { if (it.isFocused) entry.lastFocus = token }
        .demoFocusBorder()
}

@Composable
internal fun Modifier.demoFocusBorder(): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.then(
        if (focused) Modifier.border(ChromeDimens.focusBorder, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small) else Modifier,
    )
}
