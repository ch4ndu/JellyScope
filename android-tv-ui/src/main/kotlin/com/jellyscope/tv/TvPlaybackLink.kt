// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.tv.watchnext.EXTRA_ACCOUNT_PAYLOAD
import com.jellyscope.tv.watchnext.EXTRA_ITEM_ID
import com.jellyscope.tv.watchnext.WatchNextContract

internal val mediaEntryLogger = diagnosticLogger(DiagnosticTag.TvPlaybackLink)

// Keep the wire and identifier rules synchronized with docs/engineering/tv-ux-behaviors.md.
private fun Intent.playbackLink(): TvPlaybackLink? {
    val uri = data ?: return null
    if (action != Intent.ACTION_VIEW || uri.scheme != "jellyscope") return null
    val kind =
        when (uri.host) {
            "play" -> TvPlaybackLinkKind.Play
            "details" -> TvPlaybackLinkKind.Details
            else -> return null
        }
    // Android drops empty path segments and decodes query names before deduplicating them.
    val path = uri.encodedPath.orEmpty()
    val parameters = uri.encodedQuery?.split('&', limit = 3).orEmpty()
    val validShape =
        uri.isHierarchical &&
            uri.encodedAuthority == uri.host &&
            uri.fragment == null &&
            path.startsWith('/') &&
            path.length > 1 &&
            path.indexOf('/', 1) == -1 &&
            parameters.size == 2 &&
            parameters.map { it.substringBefore('=') }.toSet() == setOf("serverId", "userId")
    if (!validShape) {
        mediaEntryLogger.i { "stage=playback-link event=rejected reason=invalid-link" }
        return null
    }
    val serverId = uri.getQueryParameter("serverId").orEmpty()
    val userId = uri.getQueryParameter("userId").orEmpty()
    val itemId = uri.lastPathSegment.orEmpty()
    if (listOf(serverId, userId, itemId).any { id -> !id.isPlaybackLinkId() }) {
        mediaEntryLogger.i { "stage=playback-link event=rejected reason=invalid-link" }
        return null
    }
    mediaEntryLogger.i { "stage=playback-link event=received" }
    return TvPlaybackLink(kind = kind, serverId = serverId, userId = userId, itemId = itemId)
}

private fun String.isPlaybackLinkId(): Boolean =
    length in 1..128 &&
        all { character ->
            character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character == '-' || character == '_'
        }

private fun Intent.watchNextPayload(): String? =
    getStringExtra(EXTRA_ACCOUNT_PAYLOAD)
        ?.let(WatchNextContract::parseAccountPayload)
        ?.let { payload ->
            WatchNextContract.accountPayload(
                accountIdentity = AccountIdentity(payload.serverId, payload.userId),
                itemId = payload.itemId,
            )
        }

private fun Intent.mediaLink(strictLauncherEntry: Boolean): TvPlaybackLink? {
    if (data != null) return playbackLink()
    if (strictLauncherEntry && action != Intent.ACTION_VIEW) return null
    val payload = WatchNextContract.parseAccountPayload(watchNextPayload()) ?: return null
    mediaEntryLogger.i { "stage=media-entry event=received source=watch-next" }
    return TvPlaybackLink(
        kind = TvPlaybackLinkKind.WatchNext,
        serverId = payload.serverId,
        userId = payload.userId,
        itemId = payload.itemId,
    )
}

enum class TvPlaybackLinkRejection { LoginRequired, AccountMismatch, PlayerActive }

enum class TvPlaybackLinkKind { Play, Details, WatchNext }

// A parsed instance is one delivery. Equal URIs must still retrigger the one-shot
// effect when a second intent arrives before Compose observes the cleared value.
class TvPlaybackLink(
    val kind: TvPlaybackLinkKind,
    val serverId: String,
    val userId: String,
    val itemId: String,
)

/** The receiving Activity owns the intent and one identity per actual delivery. */
class TvPlaybackLinkDelivery(
    private val activity: Activity,
    private val strictLauncherEntry: Boolean = false,
) {
    internal var pending by mutableStateOf<TvPlaybackLink?>(null)
        private set
    val hasPendingLink: Boolean get() = pending != null
    internal var generation by mutableLongStateOf(0L)
        private set
    internal var ordinaryLaunch by mutableStateOf(false)
        private set

    fun restore(
        savedState: Bundle?,
        clearMedia: Boolean = false,
    ) {
        if (clearMedia) activity.intent = activity.intent.withoutMedia()
        pending = activity.intent.mediaLink(strictLauncherEntry)
        generation = savedState?.getLong(STATE_DELIVERY_GENERATION) ?: 0L
        ordinaryLaunch = savedState?.getBoolean(STATE_ORDINARY_LAUNCH) == true && pending == null
    }

    fun save(outState: Bundle) {
        outState.putLong(STATE_DELIVERY_GENERATION, generation)
        outState.putBoolean(STATE_ORDINARY_LAUNCH, ordinaryLaunch)
    }

    fun receive(
        intent: Intent,
        clearMedia: Boolean = false,
    ) {
        activity.intent = if (clearMedia) intent.withoutMedia() else intent
        generation += 1L
        pending = activity.intent.mediaLink(strictLauncherEntry)
        ordinaryLaunch = pending == null
    }

    internal fun consume(link: TvPlaybackLink): Boolean {
        if (pending !== link) return false
        pending = null
        activity.intent = activity.intent.withoutMedia()
        return true
    }

    internal fun finish(expectedGeneration: Long) {
        if (generation == expectedGeneration && pending == null) {
            mediaEntryLogger.i { "stage=media-entry event=finished" }
            activity.finish()
        }
    }

    private fun Intent.withoutMedia() =
        Intent(this).apply {
            data = null
            removeExtra(EXTRA_ACCOUNT_PAYLOAD)
            removeExtra(EXTRA_ITEM_ID)
        }
}

private const val STATE_DELIVERY_GENERATION = "tv.media.deliveryGeneration"
private const val STATE_ORDINARY_LAUNCH = "tv.media.ordinaryLaunch"
