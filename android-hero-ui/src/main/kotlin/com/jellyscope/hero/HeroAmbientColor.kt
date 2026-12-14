// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.hero

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import kotlin.math.abs
import kotlin.math.roundToInt

fun extractHeroAmbientColor(
    bitmap: Bitmap,
    preferSecondaryAccent: Boolean = false,
): Color? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) return null
    val scale = minOf(1f, 96f / maxOf(bitmap.width, bitmap.height))
    val resized =
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
    try {
        val palette = Palette.from(resized).generate()
        val primary =
            palette.vibrantSwatch ?: palette.darkVibrantSwatch ?: palette.dominantSwatch
                ?: palette.mutedSwatch ?: palette.darkMutedSwatch ?: return null
        val swatch = if (preferSecondaryAccent) palette.secondaryAccent(primary) ?: primary else primary
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(swatch.rgb, hsl)
        if (hsl[1] >= 0.08f) hsl[1] = hsl[1].coerceAtLeast(0.45f)
        hsl[2] = hsl[2].coerceIn(0.16f, 0.30f)
        return Color(ColorUtils.HSLToColor(hsl))
    } finally {
        if (resized !== bitmap) resized.recycle()
    }
}

private fun Palette.secondaryAccent(primary: Palette.Swatch): Palette.Swatch? {
    // Ignore edge pixels and shadows. A small, vivid logo detail can still qualify.
    val population = swatches.sumOf { it.population }
    val dominant = dominantSwatch ?: return null
    return swatches
        .asSequence()
        .filter { it.population * 100 >= population && it.hsl[1] >= 0.45f && it.hsl[2] in 0.2f..0.8f }
        .filter { it.hasDistinctHueFrom(primary) && it.hasDistinctHueFrom(dominant) }
        .maxByOrNull { it.population * it.hsl[1] }
}

private fun Palette.Swatch.hasDistinctHueFrom(other: Palette.Swatch): Boolean {
    // Grays have no meaningful hue. Red wraps through zero on the hue wheel.
    if (other.hsl[1] < 0.15f) return true
    val distance = abs(hsl[0] - other.hsl[0])
    return minOf(distance, 360f - distance) >= 45f
}
