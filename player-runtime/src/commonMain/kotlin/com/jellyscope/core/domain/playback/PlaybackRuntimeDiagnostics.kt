// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.playback

/**
 * Maps mpv's hwdec-current (the active hardware API path, "no" for software,
 * or unavailable) on Android and desktop. The result is the engine-observed
 * decode path, not the actual decoder component or hardware proof.
 */
internal fun mpvVideoDecodingMode(hardwareDecoder: String?): PlaybackVideoDecodingMode? =
    when {
        hardwareDecoder.isNullOrBlank() -> null
        hardwareDecoder == "no" -> PlaybackVideoDecodingMode.Software
        hardwareDecoder.endsWith("-copy") -> PlaybackVideoDecodingMode.HardwareCopyBack
        else -> PlaybackVideoDecodingMode.Hardware
    }

/** Returns the cumulative AVFoundation drop count, ignoring its negative unknown sentinel. */
fun sumValidDroppedFrames(eventCounts: List<Long>): Long? =
    eventCounts
        .filter { count -> count >= 0L }
        .takeIf { counts -> counts.isNotEmpty() }
        ?.sum()

internal data class DroppedFramePoll(
    val measurement: DroppedFrameMeasurement?,
    val baselineCount: Long?,
    val baselineTimeMs: Long?,
)

/**
 * The first LibVLC sample establishes a baseline. Clear it if `lostPictures`
 * is missing or decreases, or if time fails to advance. An unchanged count
 * over a positive interval measures zero drops.
 */
internal fun droppedFramePoll(
    previousCount: Long?,
    previousTimeMs: Long?,
    currentCount: Long?,
    nowMs: Long,
): DroppedFramePoll {
    if (currentCount == null) return DroppedFramePoll(null, null, null)
    if (previousCount == null || previousTimeMs == null) {
        return DroppedFramePoll(null, currentCount, nowMs)
    }
    val elapsedMs = nowMs - previousTimeMs
    if (currentCount < previousCount || elapsedMs <= 0L) {
        return DroppedFramePoll(null, null, null)
    }
    return DroppedFramePoll(
        measurement = DroppedFrameMeasurement.create(currentCount - previousCount, elapsedMs),
        baselineCount = currentCount,
        baselineTimeMs = nowMs,
    )
}

/**
 * One mpv poll of its two cumulative drop counters. Output drops and decoder
 * drops are separate views of the same pipeline, so a qualifying interval uses
 * the greater delta rather than summing both counters.
 */
internal data class MpvDroppedFramePoll(
    val measurement: DroppedFrameMeasurement?,
    val outputBaselineCount: Long?,
    val decoderBaselineCount: Long?,
    val baselineTimeNanos: Long?,
)

internal fun mpvDroppedFramePoll(
    previousOutputCount: Long?,
    previousDecoderCount: Long?,
    previousTimeNanos: Long?,
    currentOutputCount: Long?,
    currentDecoderCount: Long?,
    nowNanos: Long,
): MpvDroppedFramePoll {
    if (
        currentOutputCount == null ||
        currentOutputCount < 0L ||
        currentDecoderCount == null ||
        currentDecoderCount < 0L
    ) {
        return MpvDroppedFramePoll(null, null, null, null)
    }
    if (previousOutputCount == null || previousDecoderCount == null || previousTimeNanos == null) {
        return MpvDroppedFramePoll(null, currentOutputCount, currentDecoderCount, nowNanos)
    }
    val elapsedNanos = nowNanos - previousTimeNanos
    if (
        currentOutputCount < previousOutputCount ||
        currentDecoderCount < previousDecoderCount ||
        elapsedNanos <= 0L
    ) {
        return MpvDroppedFramePoll(null, null, null, null)
    }
    val elapsedMs = elapsedNanos / 1_000_000L
    if (elapsedMs <= 0L) {
        return MpvDroppedFramePoll(null, currentOutputCount, currentDecoderCount, nowNanos)
    }
    val outputDelta = currentOutputCount - previousOutputCount
    val decoderDelta = currentDecoderCount - previousDecoderCount
    return MpvDroppedFramePoll(
        measurement = DroppedFrameMeasurement.create(maxOf(outputDelta, decoderDelta), elapsedMs),
        outputBaselineCount = currentOutputCount,
        decoderBaselineCount = currentDecoderCount,
        baselineTimeNanos = nowNanos,
    )
}
