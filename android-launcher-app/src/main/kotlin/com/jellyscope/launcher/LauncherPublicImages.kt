// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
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
internal fun rememberLauncherPublicImages(presentationKey: String?): ImageLoader {
    val context = LocalContext.current.applicationContext
    val client =
        remember(presentationKey) {
            HttpClient(OkHttp) {
                followRedirects = false
                engine {
                    config {
                        followRedirects(false)
                        followSslRedirects(false)
                    }
                }
                defaultRequest {
                    headers.append(HttpHeaders.UserAgent, "JellyScopeLauncher/1.0 (https://github.com/ch4ndu/JellyScope)")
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
