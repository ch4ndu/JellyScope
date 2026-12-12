// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.image

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.CachePolicy
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.cancel

/** The guest image client and its memory cache belong to one open demo. */
@OptIn(ExperimentalCoilApi::class)
@Composable
fun rememberDemoArtworkLoader(): ImageLoader {
    val context = LocalPlatformContext.current
    val transport = remember(context) { createDemoArtworkTransport() }
    val loader =
        remember(context, transport) {
            ImageLoader
                .Builder(context)
                .components { add(KtorNetworkFetcherFactory(transport.client)) }
                .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.12).build() }
                .diskCache(null)
                .diskCachePolicy(CachePolicy.DISABLED)
                .applyPlatformImageTuning()
                .build()
        }
    DisposableEffect(loader) {
        onDispose {
            loader.shutdown()
            transport.client.coroutineContext.cancel()
            transport.client.close()
            transport.closePlatformSession()
        }
    }
    return loader
}

internal class DemoArtworkTransport(
    val client: HttpClient,
    val closePlatformSession: () -> Unit = {},
)

internal expect fun createDemoArtworkTransport(): DemoArtworkTransport

internal fun HttpClientConfig<*>.identifyDemoArtworkRequests() {
    // The bundled renditions are direct HTTPS images. Never follow them to another destination.
    followRedirects = false
    defaultRequest {
        headers.append(HttpHeaders.UserAgent, "JellyScopeDemo/1.0 (https://github.com/ch4ndu/JellyScope)")
    }
}
