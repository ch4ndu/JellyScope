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
    val records =
        (regular.getValue("titles").jsonArray + regular.getValue("episodes").jsonArray)
            .map { it.jsonObject }
            .associateBy { it.text("id") }
    val shelves =
        defaultLauncherLayout().rows.associateWith { layout ->
            home
                .getValue(layout.id.replace('-', '_'))
                .jsonArray
                .take(layout.limit)
                .map { it.jsonPrimitive.content }
        }

    val credits = mutableMapOf<String, LauncherDemoCardArtwork>()
    val cards =
        shelves.values.flatten().distinct().associateWith { id ->
            require(JellyScopePlaybackContract.isValidIdentifier(id))
            val record = records.getValue(id)
            val series = record["series_id"]?.jsonPrimitive?.contentOrNull?.let(records::getValue)
            val images = record["images"]?.jsonObject
            if (images == null) {
                require(series != null)
                val art = artwork.getValue(record.text("art_id")).jsonObject.toArtwork(record.text("art_label"))
                credits[id] = LauncherDemoCardArtwork(card = art, hero = art)
            } else {
                require(record.text("type") in setOf("movie", "series"))
                val label = images.text("label")
                credits[id] =
                    LauncherDemoCardArtwork(
                        card = artwork.getValue(images.text("card_art_id")).jsonObject.toArtwork(label),
                        hero = artwork.getValue(images.text("backdrop_art_id")).jsonObject.toArtwork(label),
                    )
            }
            LauncherCard(
                id = id,
                title = record.text("title"),
                overview = record.text("overview"),
                progress = progress[id]?.jsonPrimitive?.float,
                seriesName = series?.text("title"),
                year = record["year"]?.jsonPrimitive?.int,
                runtimeMinutes =
                    record["duration_seconds"]
                        ?.jsonPrimitive
                        ?.int
                        ?.div(60)
                        ?.takeIf { it > 0 },
            )
        }
    return LauncherDemoVisit(
        status = LauncherDemoStatus.Ready,
        rows =
            shelves.map { (layout, ids) ->
                LauncherRow(layout, defaultLauncherTitle(layout.id), ids.map(cards::getValue), LauncherRowStatus.Fresh)
            },
        artworkById = credits,
    )
}

private fun JsonObject.text(key: String): String = requireNotNull(getValue(key).jsonPrimitive.contentOrNull)

private fun JsonObject.toArtwork(label: String): LauncherDemoArtwork =
    LauncherDemoArtwork(
        label = label,
        title = text("title"),
        imageUrl = text("image_url"),
        sourceUrl = text("source"),
        rightsUrl = text("rights_page"),
        license = text("license"),
        licenseUrl = text("license_url"),
        creditLines = getValue("credit_lines").jsonArray.map { it.jsonPrimitive.content },
        creditLinks =
            getValue("credit_links").jsonArray.map {
                val link = it.jsonObject
                LauncherDemoCreditLink(link.text("label"), link.text("url"))
            },
        restrictions = get("other_restrictions")?.jsonPrimitive?.contentOrNull,
    )
