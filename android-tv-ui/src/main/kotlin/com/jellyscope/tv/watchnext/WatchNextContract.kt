// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.jellyscope.core.domain.model.AccountIdentity
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal const val EXTRA_ITEM_ID = "ItemId"
internal const val EXTRA_ACCOUNT_PAYLOAD = "AccountPayload"

internal const val POSTER_PATH = "posters"

private const val POSTER_PROVIDER_AUTHORITY_SUFFIX = ".watchnext.poster"
private const val POSTER_CACHE_DIR = "watch-next-posters"
internal const val POSTER_FILE_EXTENSION = ".jpg"

internal object WatchNextContract {
    fun accountPayload(
        accountIdentity: AccountIdentity,
        itemId: String,
    ): String =
        listOf(accountIdentity.serverId, accountIdentity.userId, itemId)
            .joinToString(PAYLOAD_SEPARATOR, prefix = "$PAYLOAD_PREFIX$PAYLOAD_SEPARATOR") { value -> Uri.encode(value) }

    fun parseAccountPayload(payload: String?): WatchNextPayload? {
        val parts = payload?.split(PAYLOAD_SEPARATOR, limit = 4) ?: return null
        if (parts.size != 4 || parts.first() != PAYLOAD_PREFIX || parts.drop(1).any { part -> part.isBlank() }) {
            return null
        }
        val values = parts.drop(1).map(Uri::decode)
        if (values.any { value -> value.isBlank() }) {
            return null
        }
        return WatchNextPayload(
            serverId = values[0],
            userId = values[1],
            itemId = values[2],
        )
    }

    fun launchIntent(
        receiver: ComponentName,
        accountIdentity: AccountIdentity,
        itemId: String,
    ): Intent =
        Intent(Intent.ACTION_VIEW)
            .setComponent(receiver)
            .putExtra(EXTRA_ITEM_ID, itemId)
            .putExtra(EXTRA_ACCOUNT_PAYLOAD, accountPayload(accountIdentity = accountIdentity, itemId = itemId))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun posterUri(
        context: Context,
        accountIdentity: AccountIdentity,
        itemId: String,
        imageSource: PosterImageSource? = null,
    ): Uri =
        Uri
            .Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(posterAuthority(context))
            .appendPath(POSTER_PATH)
            .appendPath(componentKey(accountIdentity.serverId))
            .appendPath(componentKey(accountIdentity.userId))
            .appendPath(posterCacheKey(itemId, imageSource))
            .build()

    fun posterFile(
        context: Context,
        accountIdentity: AccountIdentity,
        itemId: String,
        imageSource: PosterImageSource? = null,
    ): File = File(posterDirectory(context, accountIdentity), "${posterCacheKey(itemId, imageSource)}$POSTER_FILE_EXTENSION")

    fun posterFileForUri(
        context: Context,
        uri: Uri,
    ): File? {
        val segments = uri.pathSegments
        if (segments.size != 4 || segments.first() != POSTER_PATH) return null
        val (_, serverKey, userKey, posterKey) = segments
        // These are published keys. Never sanitize or hash a decoded URI segment again.
        if (!COMPONENT_KEY.matches(serverKey) || !COMPONENT_KEY.matches(userKey) || !POSTER_KEY.matches(posterKey)) {
            return null
        }
        return activePosterRoot(context).resolve(serverKey).resolve(userKey).resolve("$posterKey$POSTER_FILE_EXTENSION")
    }

    fun posterDirectory(
        context: Context,
        accountIdentity: AccountIdentity,
    ): File = serverPosterDirectory(context, accountIdentity.serverId).resolve(componentKey(accountIdentity.userId))

    fun serverPosterDirectory(
        context: Context,
        serverId: String,
    ): File = activePosterRoot(context).resolve(componentKey(serverId))

    fun posterRootDirectory(context: Context): File = File(context.applicationContext.cacheDir, POSTER_CACHE_DIR)

    // The legacy sanitizer could never produce a server directory containing a dot.
    private fun activePosterRoot(context: Context): File = posterRootDirectory(context).resolve(".v2")

    fun stagingDirectory(
        context: Context,
        accountIdentity: AccountIdentity,
    ): File =
        File(context.applicationContext.cacheDir, "$POSTER_STAGING_DIR/.v2")
            .resolve(componentKey(accountIdentity.serverId))
            .resolve("${componentKey(accountIdentity.userId)}-${UUID.randomUUID()}")

    private fun posterAuthority(context: Context): String = "${context.packageName}$POSTER_PROVIDER_AUTHORITY_SUFFIX"

    // Underscores in old URIs could represent any discarded character. Re-key even a literal underscore.
    private fun componentKey(value: String): String = if (PLAIN_KEY.matches(value)) value else "~${digest(value)}"

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()

    private fun posterCacheKey(
        itemId: String,
        imageSource: PosterImageSource?,
    ): String {
        val itemKey = componentKey(itemId)
        if (imageSource == null) return itemKey
        // v2 excludes older entries that may contain fallback bytes under a remote key.
        val sourceKey = "v2:${imageSource.type.apiValue}:${imageSource.tag}"
        return "$itemKey-${digest("$itemId|$sourceKey")}"
    }
}

internal data class WatchNextPayload(
    val serverId: String,
    val userId: String,
    val itemId: String,
)

private const val PAYLOAD_SEPARATOR = "|"
private const val PAYLOAD_PREFIX = "jellyscope-watch-next"
private const val POSTER_STAGING_DIR = "watch-next-staging"

// A simple item ID must be shorter than a source-qualified key (item, hyphen, 64 hex digits).
private val PLAIN_KEY = Regex("[a-z0-9-]{1,64}")
private val COMPONENT_KEY = Regex("(?:${PLAIN_KEY.pattern}|~[0-9a-f]{64})")
private val POSTER_KEY = Regex("${COMPONENT_KEY.pattern}(?:-[0-9a-f]{64})?")
