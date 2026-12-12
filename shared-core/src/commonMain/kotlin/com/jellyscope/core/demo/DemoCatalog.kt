// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.domain.model.SeerrAvailability
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.core.domain.model.SeerrQuality
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock

internal data class CatalogLink(
    val id: String,
    val subtitle: String? = null,
)

internal data class CatalogShelf(
    val id: String,
    val title: String,
    val entries: List<CatalogLink>,
)

internal class CatalogEntry(
    val card: DemoCard,
    val overview: String = "",
    val metadata: List<String> = emptyList(),
    val backdrop: DemoArtwork? = card.artwork,
    val backdropLabel: String = card.artworkLabel,
    val shelves: List<CatalogShelf> = emptyList(),
    val sourceLinks: List<DemoLink> = emptyList(),
    val canPlay: Boolean = false,
    val canFavorite: Boolean = false,
    val libraryId: String? = null,
    val requestSeasons: List<DemoSeason>? = null,
    val year: Int? = null,
    val genres: List<String> = emptyList(),
    val releaseDate: String? = null,
    val runtimeSeconds: Int? = null,
    val episodeNumber: Int? = null,
    val availability: SeerrAvailability = SeerrAvailability.Unknown,
) {
    val searchKey = card.title.demoSearchKey()
    val available get() = availability == SeerrAvailability.Available
}

/** Parse once. Each image, content record and route retains its own identity across all shelves. */
internal class DemoCatalog(
    json: String,
) {
    val entries: Map<String, CatalogEntry>
    val artwork: Map<String, DemoArtwork>
    val sections: Map<DemoSection, List<CatalogShelf>>
    val searchShelves: List<CatalogShelf>
    val initialFavorites: List<String>
    val addedOrder: Map<String, Int>
    val requestInfo: DemoRequestInfo
    val requestOrder: Map<SeerrCatalog, List<String>>
    val pageSize: Int
    val initialRequests: List<DemoHistoryRow>
    val submitHeading: String
    val submitBody: String

    init {
        val root = Json.parseToJsonElement(json).jsonObject
        val regular = root.obj("regular")
        val seerr = root.obj("seerr")
        val attribution = root["artwork_attribution"]?.jsonObject.orEmpty()
        artwork = root.obj("artwork").mapValues { (id, value) -> JsonObject(attribution + value.jsonObject).artwork(id) }
        val user = regular.obj("user_state")
        initialFavorites = user.strings("favorites")
        addedOrder =
            if ("recently_added_order" in
                user
            ) {
                user.strings("recently_added_order").withIndex().associate { it.value to it.index }
            } else {
                emptyMap()
            }
        val reader = DemoEntryReader(artwork, user)
        val discover = regular.obj("discover")
        val facets = reader.facets(discover)
        regular.objects("titles").forEach { reader.libraryTitle(it, facets) }
        regular.objects("episodes").forEach(reader::episode)
        root.objects("people").forEach(reader::person)
        (seerr.objects("library_titles") + seerr.objects("request_only_titles")).forEach(reader::requestTitle)
        val suggestions = reader.suggestions(discover)
        entries = reader.entries

        val entryDate =
            Clock.System
                .now()
                .toLocalDateTime(TimeZone.currentSystemDefault())
                .date
        val schedule =
            discover.objects("upcoming").map {
                val id = it.text("episode_id")
                val date = entryDate.plus(it.integer("days_after_demo_start"), DateTimeUnit.DAY)
                CatalogLink(id, "$date · ${entries.getValue(id).card.subtitle}")
            }
        sections =
            buildMap {
                put(DemoSection.Home, regular.obj("home").shelves())
                regular.objects("libraries").forEach { library ->
                    val section =
                        when (library.text("id")) {
                            "movies" -> DemoSection.Movies
                            "tv-shows" -> DemoSection.TvShows
                            else -> error("Unknown demo library")
                        }
                    val all = library.shelf("title_ids", library.text("name"), shuffle = true)
                    put(section, listOf(all) + library.obj("recommendations").shelves())
                }
                put(DemoSection.Discover, facets + listOf(suggestions, CatalogShelf("upcoming", "Demo schedule", schedule)))
            }
        val regularSearch = regular.obj("search")
        searchShelves =
            listOf(
                regularSearch.shelf("title_ids", "Titles"),
                regularSearch.shelf("episode_ids", "Episodes"),
                regularSearch.shelf("person_ids", "People"),
            )
        val info = seerr.obj("demo_session")
        val quality = info.strings("request_qualities").single()
        require(quality == SeerrQuality.Standard.name)
        requestInfo =
            DemoRequestInfo(
                displayName = info.text("display_name"),
                connection = info.text("connection"),
                quality = quality,
                movieQuota = info.text("movie_quota"),
                tvQuota = info.text("tv_quota"),
                requiresApproval = info.getValue("requires_approval").jsonPrimitive.boolean,
                hideAvailableByDefault = info.getValue("hide_available_by_default").jsonPrimitive.boolean,
                snapshot = seerr.text("snapshot"),
            )
        val discovery = seerr.obj("discover")
        pageSize = discovery.integer("demo_page_size").also { require(it > 0) }

        // Discover filters each server page in the UI. Lead with shuffled requestable titles so the first page is useful.
        fun discoverOrder(field: String) = discovery.requestIds(field).shuffled().sortedBy { entries.getValue(it).available }
        requestOrder =
            mapOf(
                SeerrCatalog.Trending to discoverOrder("trending_ids"),
                SeerrCatalog.Movies to discoverOrder("movies_ids"),
                SeerrCatalog.Tv to discoverOrder("tv_ids"),
                SeerrCatalog.Search to seerr.obj("search").requestIds("ids"),
            )
        initialRequests =
            seerr
                .objects("initial_requests")
                .map { seed ->
                    val entry = entries.getValue(requestId(seed.text("fixture_media_id")))
                    val seasons = requireNotNull(entry.requestSeasons).associateBy { it.number }
                    DemoHistoryRow(
                        requestId = seed.integer("request_id"),
                        card = entry.card,
                        quality = seed.text("quality"),
                        status = seed.text("status"),
                        seasons = seed.strings("seasons").map { seasons.getValue(it.toInt()) },
                    )
                }.sortedByDescending { it.requestId }
        val submit = seerr.obj("on_submit")
        submitHeading = submit.text("title")
        submitBody = submit.text("body")
        require(sections.keys.containsAll(DemoSection.entries))
        val shelves = sections.values.flatten() + searchShelves + entries.values.flatMap { it.shelves }
        require(shelves.all { row -> row.entries.all { it.id in entries } })
        require(initialFavorites.all { it in entries } && requestOrder.values.all { ids -> ids.all { it in entries } })
        require(entries.values.all { it.libraryId == null || it.libraryId in entries })
    }
}

internal fun requestId(fixtureId: String): String = "requests:$fixtureId"

internal fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

internal fun JsonObject.text(key: String): String = requireNotNull(getValue(key).jsonPrimitive.contentOrNull)

internal fun JsonObject.optionalText(key: String): String? = get(key)?.jsonPrimitive?.contentOrNull

internal fun JsonObject.integer(key: String): Int = getValue(key).jsonPrimitive.int

internal fun JsonObject.objects(key: String): List<JsonObject> = getValue(key).jsonArray.map { it.jsonObject }

internal fun JsonObject.strings(key: String): List<String> = getValue(key).jsonArray.map { it.jsonPrimitive.content }

internal fun JsonObject.requestIds(key: String): List<String> = strings(key).map(::requestId)

internal fun JsonObject.shelf(
    key: String,
    title: String,
    shuffle: Boolean = false,
): CatalogShelf {
    val ids = strings(key)
    val ordered = if (shuffle) ids.shuffled() else ids
    return CatalogShelf(key, title, ordered.map { CatalogLink(it) })
}

private fun JsonObject.shelves(): List<CatalogShelf> =
    keys.map { key ->
        val title = key.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        shelf(key, title, shuffle = key == "featured" || key == "recently_added" || key == "movie_recommendations")
    }

private fun JsonObject.artwork(id: String): DemoArtwork =
    DemoArtwork(
        id = id,
        title = text("title"),
        imageUrl = text("image_url"),
        creditLines = strings("credit_lines"),
        creditLinks = objects("credit_links").map { DemoLink(it.text("label"), it.text("url")) },
        sourceUrl = text("source"),
        rightsUrl = text("rights_page"),
        license = text("license"),
        licenseUrl = text("license_url"),
        restrictions = optionalText("other_restrictions"),
    )

/** The catalog currently includes both composed and keyboard-entered Latin names. */
internal fun String.demoSearchKey(): String =
    buildString {
        for (char in this@demoSearchKey.trim().lowercase()) {
            when (char) {
                in '\u0300'..'\u036f' -> Unit
                'á', 'à', 'â', 'ä', 'ã', 'å' -> append('a')
                'é', 'è', 'ê', 'ë' -> append('e')
                'í', 'ì', 'î', 'ï' -> append('i')
                'ó', 'ò', 'ô', 'ö', 'õ' -> append('o')
                'ú', 'ù', 'û', 'ü' -> append('u')
                'ç' -> append('c')
                'ñ' -> append('n')
                '’' -> append('\'')
                '–', '—' -> append('-')
                else -> append(char)
            }
        }
    }
