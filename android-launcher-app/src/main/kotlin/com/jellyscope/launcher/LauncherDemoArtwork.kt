// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.CachePolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.Serializable

internal const val DEMO_CREDITS_SUFFIX = "/credits"

internal data class LauncherDemoCreditOrigin(
    val rowId: String,
    val itemId: String,
    val presentationKey: String?,
) : Serializable {
    val focusKey: String get() = "row:$rowId:$itemId$DEMO_CREDITS_SUFFIX"
}

internal fun List<String>.withDemoCreditKeys(guest: Boolean): List<String> =
    if (guest) this + filter { it.startsWith("row:") }.map { it + DEMO_CREDITS_SUFFIX } else this

@OptIn(ExperimentalCoilApi::class)
@Composable
internal fun rememberLauncherDemoImages(presentationKey: String?): ImageLoader {
    val context = LocalContext.current.applicationContext
    val client =
        remember(presentationKey) {
            HttpClient(OkHttp) {
                defaultRequest {
                    headers.append(HttpHeaders.UserAgent, "JellyScopeDemo/1.0 (https://github.com/ch4ndu/JellyScope)")
                }
            }
        }
    val loader =
        remember(context, client) {
            ImageLoader
                .Builder(context)
                .components { add(KtorNetworkFetcherFactory(client)) }
                .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.10).build() }
                .diskCache(null)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
        }
    DisposableEffect(loader) {
        onDispose {
            loader.shutdown()
            client.coroutineContext.cancel()
            client.close()
        }
    }
    return loader
}

@Composable
internal fun LauncherDemoImage(
    art: LauncherDemoArtwork?,
    title: String,
    loader: ImageLoader,
    modifier: Modifier,
) {
    var unavailable by remember(loader, art?.imageUrl) { mutableStateOf(false) }
    Box(modifier.background(LauncherStyle.surface), contentAlignment = Alignment.Center) {
        if (art != null) {
            AsyncImage(
                model = art.imageUrl,
                imageLoader = loader,
                contentDescription = art.title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                onError = { unavailable = true },
                onSuccess = { unavailable = false },
            )
        }
        if (art == null || unavailable) {
            Text(
                stringResource(R.string.demo_artwork_unavailable, art?.title ?: title),
                Modifier.padding(6.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
internal fun LauncherDemoHero(
    card: LauncherCard,
    art: LauncherDemoArtwork,
    loader: ImageLoader,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = LauncherStyle.inset, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LauncherDemoImage(art, card.title, loader, Modifier.size(172.dp, 116.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(card.title, style = LauncherStyle.heroTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val metadata = card.heroMetadata()
            if (metadata.isNotEmpty()) Text(metadata, style = LauncherStyle.body)
            card.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = LauncherStyle.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            LauncherDemoByline(art)
        }
    }
}

@Composable
private fun LauncherDemoByline(art: LauncherDemoArtwork) {
    if (art.label.isNotBlank()) Text(art.label, style = MaterialTheme.typography.labelMedium)
    Text(art.creditLines.joinToString(" · ").ifBlank { art.title }, style = MaterialTheme.typography.labelMedium)
}

@Composable
internal fun LauncherDemoCreditAction(
    art: LauncherDemoArtwork,
    focus: LauncherFocus,
    target: String,
    onFocused: () -> Unit,
    direction: (Key) -> Boolean,
    onClick: () -> Unit,
) {
    val focused = focus.hasFocus && focus.current == target
    val shape = RoundedCornerShape(LauncherStyle.radius)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .launcherFocus(focus, target, onFocused)
            .onPreviewKeyEvent { it.type == KeyEventType.KeyDown && direction(it.key) }
            .background(if (focused) LauncherStyle.tile else LauncherStyle.clear, shape)
            .border(1.dp, if (focused) LauncherStyle.focusOutline else LauncherStyle.clear, shape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.demo_credits_for, art.title),
                onClick = onClick,
            ).padding(4.dp),
    ) {
        LauncherDemoByline(art)
        Text(
            stringResource(R.string.demo_artwork_credits),
            style = MaterialTheme.typography.labelMedium,
            textDecoration = TextDecoration.Underline,
        )
    }
}

@Composable
internal fun LauncherDemoCreditsDialog(
    artwork: LauncherDemoCardArtwork,
    dismiss: () -> Unit,
) {
    val arts = listOf(artwork.card, artwork.hero).distinct()
    val links =
        arts.map { art ->
            art.creditLinks +
                listOf(
                    LauncherDemoCreditLink(stringResource(R.string.demo_original_image), art.imageUrl),
                    LauncherDemoCreditLink(stringResource(R.string.demo_artwork_source), art.sourceUrl),
                    LauncherDemoCreditLink(stringResource(R.string.demo_artwork_rights), art.rightsUrl),
                    LauncherDemoCreditLink(stringResource(R.string.demo_artwork_license, art.license), art.licenseUrl),
                )
        }
    val controls = listOf("close") + links.flatMapIndexed { section, items -> items.indices.map { "$section:$it" } }
    val focus = remember(artwork) { LauncherFocus() }
    var failedAddress by remember(artwork) { mutableStateOf<CreditAddress?>(null) }
    val address = failedAddress
    val back = {
        if (address == null) {
            dismiss()
        } else {
            focus.restoreAfterDialog(address.invoker)
            failedAddress = null
        }
    }
    Dialog(
        onDismissRequest = back,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val handler = LocalUriHandler.current
        val creditsScroll = rememberScrollState()
        val addressScroll = remember(address) { ScrollState(0) }
        val scope = rememberCoroutineScope()
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(windowFocused, address) {
            if (windowFocused) {
                focus.request(if (address != null) "close" else focus.pendingIn(controls) ?: focus.current ?: "close")
            }
        }
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .background(LauncherStyle.surface, RoundedCornerShape(16.dp))
                .padding(20.dp)
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    if (event.isRepeatedLauncherActivation) return@onPreviewKeyEvent true
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val step =
                        when (event.key) {
                            Key.DirectionUp -> -1
                            Key.DirectionDown -> 1
                            Key.DirectionLeft, Key.DirectionRight -> return@onPreviewKeyEvent true
                            else -> return@onPreviewKeyEvent false
                        }
                    if (address != null) {
                        scope.launch {
                            val distance = (addressScroll.viewportSize / 2).coerceAtLeast(1)
                            addressScroll.scrollTo(addressScroll.value + step * distance)
                        }
                    } else {
                        val index = (controls.indexOf(focus.current) + step).coerceIn(controls.indices)
                        focus.request(controls[index])
                    }
                    true
                },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    address?.link?.label ?: stringResource(R.string.demo_artwork_credits),
                    Modifier.weight(1f),
                    style = LauncherStyle.heading,
                )
                Button(onClick = back, modifier = Modifier.launcherFocus(focus, "close")) {
                    Text(stringResource(if (address == null) R.string.close else R.string.demo_back_to_credits))
                }
            }
            if (address != null) {
                Text(
                    stringResource(R.string.demo_link_unavailable, address.link.url),
                    Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(addressScroll),
                    style = LauncherStyle.body,
                )
            } else {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(creditsScroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    arts.forEachIndexed { section, art ->
                        if (arts.size > 1) Text(stringResource(if (section == 0) R.string.demo_card_art else R.string.demo_hero_art))
                        Text(art.title, style = LauncherStyle.header)
                        LauncherDemoByline(art)
                        art.restrictions?.let { Text(it, style = LauncherStyle.body) }
                        links[section].forEachIndexed { index, link ->
                            val control = "$section:$index"
                            Button(
                                onClick = {
                                    if (runCatching { handler.openUri(link.url) }.isFailure) failedAddress = CreditAddress(control, link)
                                },
                                modifier = Modifier.launcherFocus(focus, control),
                            ) { Text(link.label, textDecoration = TextDecoration.Underline) }
                        }
                    }
                }
            }
        }
    }
}

private data class CreditAddress(
    val invoker: String,
    val link: LauncherDemoCreditLink,
)
