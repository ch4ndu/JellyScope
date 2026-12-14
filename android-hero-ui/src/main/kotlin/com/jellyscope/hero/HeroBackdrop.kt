// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.hero

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

@Composable
fun <T> HeroBackdrop(
    target: T,
    assetKey: Any?,
    navy: Color,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    HeroContentCrossfade(
        target,
        assetKey,
        modifier.backdropMask(),
        HeroTiming.ARTWORK_MILLIS,
    ) { layer ->
        if (layer != null) {
            BackdropLayer(navy) { content(layer) }
        }
    }
}

private class ArtworkSlot(
    val url: String,
) {
    // Each painter can complete only its own wait, even when a URL is requested again.
    val loaded = CompletableDeferred<Boolean>()
}

@Composable
fun HomeHeroBackdrop(
    target: String?,
    navy: Color,
    reveal: () -> Float,
    dismissing: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (url: String, onLoaded: (Boolean) -> Unit) -> Unit,
) {
    var back by remember { mutableStateOf<ArtworkSlot?>(null) }
    var front by remember { mutableStateOf<ArtworkSlot?>(null) }
    var pending by remember { mutableStateOf<ArtworkSlot?>(null) }
    var opacity by remember { mutableFloatStateOf(0f) }
    var blend by remember { mutableFloatStateOf(0f) }
    var opacityCeiling by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(dismissing) {
        if (dismissing) {
            opacityCeiling = minOf(opacityCeiling, opacity)
        } else if (opacityCeiling < minOf(reveal(), opacity)) {
            // A late success advanced behind the ceiling. Resume from the visible alpha.
            animate(opacityCeiling, 1f, animationSpec = tween(HeroTiming.ARTWORK_MILLIS)) { value, _ ->
                opacityCeiling = value
            }
        } else {
            opacityCeiling = 1f
        }
    }

    LaunchedEffect(target) {
        suspend fun fadeTo(
            endOpacity: Float,
            endBlend: Float,
        ) {
            val startOpacity = opacity
            val startBlend = blend
            if (startOpacity == endOpacity && startBlend == endBlend) return
            animate(0f, 1f, animationSpec = tween(HeroTiming.ARTWORK_MILLIS)) { progress, _ ->
                opacity = startOpacity + (endOpacity - startOpacity) * progress
                blend = startBlend + (endBlend - startBlend) * progress
            }
        }

        pending = null
        var selected = back?.takeIf { it.url == target } ?: front?.takeIf { it.url == target }
        if (target != null && selected == null) {
            if (blend >= 0.5f) back = front
            front = null
            blend = 0f
            val incoming = ArtworkSlot(target)
            pending = incoming
            // A slow replacement must not freeze a partially revealed image.
            val restore = if (back != null && opacity < 1f) launch { fadeTo(1f, 0f) } else null
            val ready = incoming.loaded.await()
            restore?.cancel()
            if (ready) {
                selected = incoming
                if (back == null) back = incoming else front = incoming
            }
            pending = null
        }

        // Keep the back opaque. On reversal only the foreground's contribution changes.
        when {
            selected == null -> fadeTo(0f, blend)
            selected === front -> fadeTo(1f, 1f)
            else -> fadeTo(1f, 0f)
        }
        back = selected
        front = null
        blend = 0f
    }

    Box(modifier.backdropMask { minOf(reveal(), opacity, opacityCeiling) }) {
        // Keep measurement and the painter in the same keyed group through promotion.
        for (slot in listOfNotNull(back, front, pending)) {
            key(slot) {
                BackdropLayer(
                    navy,
                    Modifier.graphicsLayer {
                        alpha =
                            when (slot) {
                                back -> 1f
                                front -> blend
                                else -> 0f
                            }
                    },
                ) {
                    content(slot.url) { slot.loaded.complete(it) }
                }
            }
        }
    }
}

private fun Modifier.backdropMask(opacity: () -> Float = { 1f }): Modifier =
    graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        alpha = opacity()
    }.drawWithCache {
        val horizontal = Brush.horizontalGradient(0f to Color.Transparent, 0.45f to Color.Black)
        val vertical = Brush.verticalGradient(0f to Color.Black, 0.78f to Color.Black, 1f to Color.Transparent)
        onDrawWithContent {
            drawContent()
            drawRect(horizontal, blendMode = BlendMode.DstIn)
            drawRect(vertical, blendMode = BlendMode.DstIn)
        }
    }

@Composable
private fun BackdropLayer(
    navy: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.fillMaxSize()) {
        content()
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(listOf(navy.copy(alpha = 0.55f), navy.copy(alpha = 0.2f), Color.Transparent)),
            ),
        )
    }
}
