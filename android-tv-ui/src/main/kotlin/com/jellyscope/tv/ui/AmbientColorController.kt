// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import co.touchlab.kermit.Logger
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.core.util.runCatchingCancellable
import com.jellyscope.core.util.safeDiagnosticType
import com.jellyscope.hero.extractHeroAmbientColor
import com.jellyscope.ui.component.AmbientColorExtractor
import com.jellyscope.ui.component.AmbientImageSource
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.PublicArtworkOwner
import com.jellyscope.ui.component.rememberArtworkAmbientColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.util.concurrent.atomic.AtomicLong

private val ambientLogger = Logger.withTag("AmbientColorController")
private val ambientFailureLogger = diagnosticLogger(DiagnosticTag.AmbientColor)
private val ambientTransitionCounter = AtomicLong(0L)

internal enum class TvHeroAmbientSurface(
    val token: String,
) {
    Home("home"),
    Recommended("recommended"),
    Library("library"),
    Collection("collection"),
    ViewAll("view-all"),
    Discover("discover"),
    Find("find"),
    Requests("requests"),
}

private object EmptyAmbientOwnerKey

internal data class TvHeroAmbientPresentation(
    val animationOwnerKey: Any,
    val transition: Long,
    val color: Color?,
    val clearWhenColorMissing: Boolean,
) {
    companion object {
        val Empty =
            TvHeroAmbientPresentation(
                animationOwnerKey = EmptyAmbientOwnerKey,
                transition = 0L,
                color = null,
                clearWhenColorMissing = true,
            )
    }
}

internal data class TvHeroAmbientOwnershipState(
    val ownerKey: Any?,
    val transition: Long,
    val color: Color?,
)

internal fun selectTvHeroAmbientOwner(
    ownerKey: Any?,
    transition: Long,
): TvHeroAmbientOwnershipState =
    TvHeroAmbientOwnershipState(
        ownerKey = ownerKey,
        transition = transition,
        color = null,
    )

internal fun applyTvHeroAmbientColor(
    state: TvHeroAmbientOwnershipState,
    ownerKey: Any,
    transition: Long,
    color: Color,
): TvHeroAmbientOwnershipState =
    if (state.ownerKey === ownerKey && state.transition == transition) {
        state.copy(color = color)
    } else {
        state
    }

private class TvHeroAmbientOwnerKey(
    val itemId: String,
    val surface: TvHeroAmbientSurface,
    val cacheKey: String,
)

private data class AmbientExtractionRequest(
    val itemId: String,
    val cacheKey: String,
    val ownerKey: TvHeroAmbientOwnerKey,
    val transition: Long,
    val surface: TvHeroAmbientSurface,
)

private enum class AmbientPosterSource(
    val token: String,
) {
    SampleCache("sample-cache"),
    ImageLoader("image-loader"),
}

private sealed interface AmbientExtractionResult {
    data class ColorReady(
        val color: Color,
    ) : AmbientExtractionResult

    data object NoSwatch : AmbientExtractionResult

    data class Failed(
        val throwable: Throwable,
    ) : AmbientExtractionResult
}

internal class TvAmbientArtworkSample(
    val request: ImageRequest,
    val imageLoader: ImageLoader,
)

private const val AMBIENT_SAMPLE_SIZE = 96

private class AmbientColorController(
    private val scope: CoroutineScope,
    private val onResult: (AmbientExtractionRequest, AmbientExtractionResult) -> Boolean,
) {
    private val cache = LruCache<String, Color>(64)

    private var extractionJob: Job? = null

    fun cancelExtraction() {
        extractionJob?.cancel()
    }

    fun colorFor(cacheKey: String): Color? = cache.get(cacheKey)

    fun extractFromPoster(
        request: AmbientExtractionRequest,
        sample: TvAmbientArtworkSample,
        source: AmbientPosterSource,
    ) {
        logAmbientTransition(
            surface = request.surface,
            transition = request.transition,
            event = "extraction",
            source = source.token,
            result = "requested",
        )
        cache.get(request.cacheKey)?.let { cached ->
            publishResult(
                request = request,
                result = AmbientExtractionResult.ColorReady(cached),
                source = "color-cache",
            )
            return
        }

        cancelExtraction()
        extractionJob =
            scope.launch(Dispatchers.Default) {
                val result =
                    runCatchingCancellable {
                        val sampleRequest =
                            sample.request
                                .newBuilder()
                                .size(AMBIENT_SAMPLE_SIZE, AMBIENT_SAMPLE_SIZE)
                                .scale(Scale.FIT)
                                .precision(Precision.EXACT)
                                .allowHardware(false)
                                .memoryCachePolicy(CachePolicy.DISABLED)
                                .target(null)
                                .listener(null)
                                .build()
                        val decoded = sample.imageLoader.execute(sampleRequest)
                        ensureActive()
                        val bitmap =
                            when (decoded) {
                                is SuccessResult -> (decoded.image as? BitmapImage)?.bitmap
                                is ErrorResult -> throw decoded.throwable
                            }
                        bitmap?.let { extractHeroAmbientColor(it) }?.let { AmbientExtractionResult.ColorReady(it) }
                            ?: AmbientExtractionResult.NoSwatch
                    }.getOrElse { error -> AmbientExtractionResult.Failed(error) }

                withContext(Dispatchers.Main) {
                    val color = (result as? AmbientExtractionResult.ColorReady)?.color
                    if (color != null) {
                        cache.put(request.cacheKey, color)
                    }
                    publishResult(
                        request = request,
                        result = result,
                        source = "palette",
                    )
                }
            }
    }

    private fun publishResult(
        request: AmbientExtractionRequest,
        result: AmbientExtractionResult,
        source: String,
    ) {
        if (result is AmbientExtractionResult.Failed) {
            ambientFailureLogger.w { formatAmbientColorFailureDiagnostic(result.throwable) }
        }
        val accepted = onResult(request, result)
        if (!accepted) {
            logAmbientTransition(
                surface = request.surface,
                transition = request.transition,
                event = "extraction",
                source = source,
                result = "stale-rejected",
            )
            return
        }

        when (result) {
            is AmbientExtractionResult.ColorReady ->
                logAmbientTransition(
                    surface = request.surface,
                    transition = request.transition,
                    event = "extraction",
                    source = source,
                    result = "applied",
                    color = result.color,
                )
            AmbientExtractionResult.NoSwatch ->
                logAmbientTransition(
                    surface = request.surface,
                    transition = request.transition,
                    event = "extraction",
                    source = source,
                    result = "no-swatch",
                )
            is AmbientExtractionResult.Failed ->
                logAmbientTransition(
                    surface = request.surface,
                    transition = request.transition,
                    event = "extraction",
                    source = source,
                    result = "failed",
                    exceptionType = result.throwable.safeDiagnosticType(),
                )
        }
    }
}

internal fun formatAmbientColorFailureDiagnostic(throwable: Throwable): String =
    formatSafeFailureDiagnostic(
        stage = "ambient-color",
        event = "failed",
        operation = DiagnosticOperation.AmbientColorExtraction,
        throwable = throwable,
    )

internal data class TvHeroAmbientState(
    val presentation: TvHeroAmbientPresentation,
    val onPosterLoaded: ((artworkKey: String, sample: TvAmbientArtworkSample) -> Unit)?,
    val onArtworkLoaded: (AmbientImageSource) -> Unit = {},
)

@Composable
internal fun rememberTvHeroAmbientState(
    item: MediaCardUi?,
    surface: TvHeroAmbientSurface,
    accountKey: String,
    wide: Boolean = false,
    artworkAccount: AccountIdentity? = null,
    entry: String = surface.token,
    publicOwner: PublicArtworkOwner? = null,
): TvHeroAmbientState {
    if (artworkAccount != null) {
        val artworkUrl = item?.backdropUrl ?: item?.imageUrl
        val extractor = koinInject<AmbientColorExtractor>()
        val ambient = rememberArtworkAmbientColor(artworkAccount, entry, artworkUrl, extractor, publicOwner)
        val owner = remember(artworkAccount, entry, artworkUrl, publicOwner) { Any() }
        return TvHeroAmbientState(
            presentation =
                if (artworkUrl == null) {
                    TvHeroAmbientPresentation.Empty
                } else {
                    TvHeroAmbientPresentation(owner, 0L, ambient.color, clearWhenColorMissing = true)
                },
            onPosterLoaded = null,
            onArtworkLoaded = ambient::onImageLoaded,
        )
    }
    val requestedOwnerKey =
        remember(item?.id, item?.imageUrl, item?.backdropUrl, item?.imageRef, wide, surface, accountKey) {
            item?.id?.let { itemId ->
                TvHeroAmbientOwnerKey(
                    itemId = itemId,
                    surface = surface,
                    cacheKey = item.ambientImageCacheKey(accountKey, wide),
                )
            }
        }
    val currentRequestedOwnerKey = rememberUpdatedState(requestedOwnerKey)
    val ownershipState =
        remember {
            mutableStateOf(
                TvHeroAmbientOwnershipState(
                    ownerKey = null,
                    transition = 0L,
                    color = null,
                ),
            )
        }
    val scope = rememberCoroutineScope()
    val controller =
        remember {
            AmbientColorController(scope = scope) { request, result ->
                val current = ownershipState.value
                val ownerIsCurrent =
                    currentRequestedOwnerKey.value === request.ownerKey &&
                        current.ownerKey === request.ownerKey &&
                        current.transition == request.transition
                if (ownerIsCurrent && result is AmbientExtractionResult.ColorReady) {
                    ownershipState.value =
                        applyTvHeroAmbientColor(
                            state = current,
                            ownerKey = request.ownerKey,
                            transition = request.transition,
                            color = result.color,
                        )
                }
                ownerIsCurrent
            }
        }
    val posterSamples = remember(accountKey) { PosterSampleSlot() }
    val onPosterLoaded =
        remember(controller, posterSamples) {
            { artworkKey: String, sample: TvAmbientArtworkSample ->
                posterSamples.update(artworkKey, sample)
                val ownerKey = currentRequestedOwnerKey.value
                val current = ownershipState.value
                if (
                    ownerKey != null &&
                    ownerKey.cacheKey == artworkKey &&
                    current.ownerKey === ownerKey &&
                    current.transition > 0L
                ) {
                    logAmbientTransition(
                        surface = ownerKey.surface,
                        transition = current.transition,
                        event = "poster",
                        source = AmbientPosterSource.ImageLoader.token,
                        result = "arrived",
                    )
                    controller.extractFromPoster(
                        request =
                            AmbientExtractionRequest(
                                itemId = ownerKey.itemId,
                                cacheKey = ownerKey.cacheKey,
                                ownerKey = ownerKey,
                                transition = current.transition,
                                surface = ownerKey.surface,
                            ),
                        sample = sample,
                        source = AmbientPosterSource.ImageLoader,
                    )
                }
            }
        }

    LaunchedEffect(requestedOwnerKey) {
        controller.cancelExtraction()
        val ownerKey = requestedOwnerKey
        if (ownerKey == null) {
            ownershipState.value = selectTvHeroAmbientOwner(ownerKey = null, transition = 0L)
            return@LaunchedEffect
        }

        val transition = ambientTransitionCounter.incrementAndGet()
        val selected = selectTvHeroAmbientOwner(ownerKey = ownerKey, transition = transition)
        ownershipState.value = selected
        val cachedColor = controller.colorFor(ownerKey.cacheKey)
        logAmbientTransition(
            surface = ownerKey.surface,
            transition = transition,
            event = "selected",
            source = "color-cache",
            result = if (cachedColor == null) "no-color-cache-miss" else "color-cache-hit",
            color = cachedColor,
        )
        if (cachedColor != null) {
            ownershipState.value =
                applyTvHeroAmbientColor(
                    state = selected,
                    ownerKey = ownerKey,
                    transition = transition,
                    color = cachedColor,
                )
            logAmbientTransition(
                surface = ownerKey.surface,
                transition = transition,
                event = "extraction",
                source = "color-cache",
                result = "applied",
                color = cachedColor,
            )
            return@LaunchedEffect
        }

        val cachedSample = posterSamples.sampleFor(ownerKey.cacheKey)
        logAmbientTransition(
            surface = ownerKey.surface,
            transition = transition,
            event = "poster",
            source = AmbientPosterSource.SampleCache.token,
            result = if (cachedSample == null) "miss" else "hit",
        )
        if (cachedSample != null) {
            controller.extractFromPoster(
                request =
                    AmbientExtractionRequest(
                        itemId = ownerKey.itemId,
                        cacheKey = ownerKey.cacheKey,
                        ownerKey = ownerKey,
                        transition = transition,
                        surface = ownerKey.surface,
                    ),
                sample = cachedSample,
                source = AmbientPosterSource.SampleCache,
            )
        }
    }

    val presentedState =
        if (ownershipState.value.ownerKey === requestedOwnerKey) {
            ownershipState.value
        } else {
            selectTvHeroAmbientOwner(ownerKey = requestedOwnerKey, transition = 0L)
        }
    val presentation =
        if (presentedState.ownerKey == null) {
            TvHeroAmbientPresentation.Empty
        } else {
            TvHeroAmbientPresentation(
                animationOwnerKey = presentedState.ownerKey,
                transition = presentedState.transition,
                color = presentedState.color,
                clearWhenColorMissing = false,
            )
        }

    return TvHeroAmbientState(
        presentation = presentation,
        onPosterLoaded = onPosterLoaded,
    )
}

internal fun MediaCardUi.ambientImageCacheKey(
    accountKey: String,
    wide: Boolean,
): String {
    val usesBackdrop = wide && backdropUrl != null
    val reference = if (usesBackdrop) null else imageRef
    return listOf(
        accountKey,
        id,
        if (usesBackdrop) "backdrop" else "poster",
        (if (usesBackdrop) backdropUrl else imageUrl).orEmpty(),
        reference?.type?.apiValue.orEmpty(),
        reference?.tag.orEmpty(),
    ).joinToString("|")
}

private fun logAmbientTransition(
    surface: TvHeroAmbientSurface,
    transition: Long,
    event: String,
    source: String,
    result: String,
    color: Color? = null,
    exceptionType: String? = null,
) {
    ambientLogger.i {
        buildString {
            append("surface=")
            append(surface.token)
            append(" transition=")
            append(transition)
            append(" event=")
            append(event)
            append(" source=")
            append(source)
            append(" result=")
            append(result)
            if (color != null) {
                append(" color=")
                append(
                    color
                        .toArgb()
                        .toUInt()
                        .toString(16)
                        .padStart(8, '0'),
                )
            }
            if (exceptionType != null) {
                append(" exceptionType=")
                append(exceptionType)
            }
        }
    }
}
