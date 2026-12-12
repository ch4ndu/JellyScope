// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.image

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import com.jellyscope.core.demo.DemoSession

class DemoPresentation internal constructor(
    val visit: DemoSession,
    val imageLoader: ImageLoader,
    val openEpisode: (String) -> Unit,
    val unavailable: () -> Unit,
)

val LocalDemoPresentation = staticCompositionLocalOf<DemoPresentation?> { null }

/** Scope the normal navigation subtree to its open visit. The owner calls visit.close() on exit. */
@Composable
fun ProvideDemoPresentation(
    visit: DemoSession,
    onOpenEpisode: (String) -> Unit,
    onUnavailable: () -> Unit,
    content: @Composable () -> Unit,
) {
    key(visit) {
        val loader = rememberDemoArtworkLoader()
        val openEpisode by rememberUpdatedState(onOpenEpisode)
        val unavailable by rememberUpdatedState(onUnavailable)
        val presentation =
            remember(visit, loader) {
                DemoPresentation(
                    visit = visit,
                    imageLoader = loader,
                    openEpisode = { if (visit.isOpen.value) openEpisode(it) },
                    unavailable = { if (visit.isOpen.value) unavailable() },
                )
            }
        CompositionLocalProvider(LocalDemoPresentation provides presentation, content = content)
    }
}

@Composable
fun mediaImageLoader(): ImageLoader = LocalDemoPresentation.current?.imageLoader ?: SingletonImageLoader.get(LocalPlatformContext.current)

@Composable
fun browsePlayAction(onPlay: (String, Long) -> Unit): (String, Long) -> Unit {
    val guest = LocalDemoPresentation.current ?: return onPlay
    return { _, _ -> guest.unavailable() }
}

/** Uses the destination's ViewModelStore and a visit-specific key, including for retained TV routes. */
@Composable
inline fun <reified T : ViewModel> demoViewModel(
    key: String = "",
    viewModelStoreOwner: ViewModelStoreOwner? = null,
    crossinline create: (DemoSession) -> T,
): T? {
    val visit = LocalDemoPresentation.current?.visit ?: return null
    val owner = viewModelStoreOwner ?: checkNotNull(LocalViewModelStoreOwner.current)
    return viewModel<T>(owner, key = "demo-${visit.seerrOwner.boundaryEpoch}-${T::class.simpleName}-$key") { create(visit) }
}
