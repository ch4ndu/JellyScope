// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal suspend fun loadLauncherDemoCatalog(assets: AssetManager): LauncherDemoVisit =
    withContext(Dispatchers.IO) {
        assets.open("catalog.json").bufferedReader().use { parseLauncherDemoCatalog(it.readText()) }
    }

internal fun parseLauncherDemoCatalog(text: String): LauncherDemoVisit {
    val catalog = Json.parseToJsonElement(text).jsonObject
    val regular = catalog.getValue("regular").jsonObject
    val home = regular.getValue("home").jsonObject
    val artwork = catalog.getValue("artwork").jsonObject
    val progress =
        regular
            .getValue("user_state")
            .jsonObject
            .getValue("resume_fraction")
            .jsonObject
    val titles = regular.getValue("titles").jsonArray.map { it.jsonObject }
    val episodes = regular.getValue("episodes").jsonArray.map { it.jsonObject }
    val records = (titles + episodes).associateBy { it.text("id") }
    val recentlyAdded =
        home
            .getValue("recently_added")
            .jsonArray
            .map { it.jsonPrimitive.content }
            .shuffled()
    val shelves =
        defaultLauncherLayout().rows.associateWith { layout ->
            val ids =
                when (layout.query) {
                    LauncherQuery.Latest -> recentlyAdded
                    LauncherQuery.LatestMovies -> recentlyAdded.filter { records.getValue(it).text("type") == "movie" }
                    LauncherQuery.LatestSeries -> recentlyAdded.filter { records.getValue(it).text("type") == "series" }
                    LauncherQuery.LatestEpisodes ->
                        episodes.shuffled().distinctBy { it.text("series_id") }.map { it.text("id") }
                    else -> home.getValue(layout.id.replace('-', '_')).jsonArray.map { it.jsonPrimitive.content }
                }
            ids.take(layout.limit)
        }

    val lookup = LauncherDemoCatalog(records, artwork, progress)
    val cards =
        shelves.values
            .flatten()
            .distinct()
            .associateWith(lookup::card)
    return LauncherDemoVisit(
        status = LauncherDemoStatus.Ready,
        rows =
            shelves.map { (layout, ids) ->
                LauncherRow(layout, defaultLauncherTitle(layout.id), ids.map(cards::getValue), LauncherRowStatus.Fresh)
            },
        artworkById = cards.keys.associateWith(lookup::images),
        catalog = lookup,
    )
}

internal fun LauncherDemoVisit.withFavorites(ids: Set<String>?): LauncherDemoVisit {
    if (ids == null) return this
    // The session can publish before the launcher catalog loads, including during a retry.
    val lookup = catalog ?: return copy(pendingFavoriteIds = ids)
    val favorites = rows.first { it.layout.query == LauncherQuery.Favorites }
    val visibleIds = ids.take(favorites.layout.limit)
    if (visibleIds == favorites.cards.map { it.id }) return this

    val previous = favorites.cards.associateBy { it.id }
    val cards = visibleIds.map { id -> previous[id] ?: lookup.card(id) }
    val updatedRows = rows.map { if (it === favorites) it.copy(cards = cards) else it }
    val images =
        updatedRows.flatMap { it.cards }.associate { card ->
            card.id to (artworkById[card.id] ?: lookup.images(card.id))
        }
    return copy(rows = updatedRows, artworkById = images)
}

/** Retain the visit's parsed records so a favorite outside the initial shelves can be projected on demand. */
internal class LauncherDemoCatalog(
    private val records: Map<String, JsonObject>,
    private val artwork: JsonObject,
    private val progress: JsonObject,
) {
    fun card(id: String): LauncherCard {
        require(isValidDemoItemId(id))
        val record = records.getValue(id)
        val series = record["series_id"]?.jsonPrimitive?.contentOrNull?.let(records::getValue)
        if (record["images"] == null) {
            require(series != null)
        } else {
            require(record.text("type") in setOf("movie", "series"))
        }
        return LauncherCard(
            id = id,
            title = record.text("title"),
            overview = record["overview"]?.jsonPrimitive?.content.orEmpty(),
            progress = progress[id]?.jsonPrimitive?.float,
            seriesName = series?.text("title"),
            year =
                record["year"]?.jsonPrimitive?.int ?: record["air_date"]
                    ?.jsonPrimitive
                    ?.content
                    ?.take(4)
                    ?.toIntOrNull(),
            runtimeMinutes =
                record["duration_seconds"]
                    ?.jsonPrimitive
                    ?.int
                    ?.div(60)
                    ?.takeIf { it > 0 },
        )
    }

    fun images(id: String): LauncherDemoCardArtwork {
        val record = records.getValue(id)
        val images = record["images"]?.jsonObject
        if (images == null) {
            val art = artwork.getValue(record.text("art_id")).jsonObject.toArtwork()
            return LauncherDemoCardArtwork(card = art, hero = art)
        }
        return LauncherDemoCardArtwork(
            card = artwork.getValue(images.text("card_art_id")).jsonObject.toArtwork(),
            hero = artwork.getValue(images.text("backdrop_art_id")).jsonObject.toArtwork(),
        )
    }
}

private fun JsonObject.text(key: String): String = requireNotNull(getValue(key).jsonPrimitive.contentOrNull)

private fun JsonObject.toArtwork(): LauncherDemoArtwork =
    LauncherDemoArtwork(
        title = text("title"),
        imageUrl = text("image_url").also { require(it.startsWith("https://image.tmdb.org/t/p/")) },
    )

private fun isValidDemoItemId(value: String): Boolean =
    value.length in 1..128 &&
        value.all { character ->
            character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character == '-' || character == '_'
        }
