// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

@OptIn(ExperimentalCoilApi::class)
@Composable
internal fun rememberLauncherPublicImages(
    presentationKey: String?,
    demo: Boolean = true,
): ImageLoader {
    val context = LocalContext.current.applicationContext
    val client =
        remember(presentationKey, demo) {
            HttpClient(OkHttp) {
                followRedirects = false
                engine {
                    config {
                        followRedirects(false)
                        followSslRedirects(false)
                    }
                }
                defaultRequest {
                    val agent = if (demo) "JellyScopeDemo" else "JellyScopeLauncher"
                    headers.append(HttpHeaders.UserAgent, "$agent/1.0 (https://github.com/ch4ndu/JellyScope)")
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
                contentScale = ContentScale.Crop,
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
