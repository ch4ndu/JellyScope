// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.domain.model.SeerrAvailability
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal class DemoEntryReader(
    private val artwork: Map<String, DemoArtwork>,
    user: JsonObject,
) {
    val entries = mutableMapOf<String, CatalogEntry>()
    private val favorites = user.strings("favorites").toSet()
    private val progress = user.obj("resume_fraction").mapValues { it.value.jsonPrimitive.double }
    private val played = user.strings("played_episode_ids").toSet()

    fun facets(discover: JsonObject): List<CatalogShelf> =
        listOf("genres" to DemoKind.Genre, "studios" to DemoKind.Studio, "collections" to DemoKind.Collection).map { (key, kind) ->
            val links =
                discover.objects(key).map { facet ->
                    val items = facet.shelf("title_ids", "Titles")
                    val id = facet.text("id")
                    val card = DemoCard(id, kind, facet.text("name"), titleCount(items), art(facet, "art_id"), "Collection artwork")
                    add(CatalogEntry(card, shelves = listOf(items)))
                    CatalogLink(id)
                }
            CatalogShelf(key, key.replaceFirstChar(Char::uppercase), links)
        }

    fun suggestions(discover: JsonObject): CatalogShelf {
        val links =
            discover.objects("suggestions").map { suggestion ->
                val seed = entries.getValue(suggestion.text("because_of")).card
                val items = suggestion.shelf("title_ids", "Suggested titles")
                val id = "suggestion:${seed.id}"
                val card =
                    DemoCard(
                        id,
                        DemoKind.Suggestion,
                        "Because you liked ${seed.title}",
                        titleCount(items),
                        seed.artwork,
                        seed.artworkLabel,
                    )
                add(CatalogEntry(card, shelves = listOf(items)))
                CatalogLink(id)
            }
        return CatalogShelf("suggestions", "Suggestions", links)
    }

    fun libraryTitle(
        title: JsonObject,
        facets: List<CatalogShelf>,
    ) {
        val id = title.text("id")
        val kind = if (title.text("type") == "movie") DemoKind.Movie else DemoKind.Series
        val images = title.obj("images")
        val subtitle = listOfNotNull(kind.name, title.optionalText("year"), title.duration()).joinToString(" · ")
        val card = libraryCard(id, kind, title.text("title"), subtitle, art(images, "card_art_id"), images.text("label"))
        val shelves =
            buildList {
                if (kind == DemoKind.Series) {
                    title.objects("seasons").forEach { season ->
                        val row = season.shelf("episode_ids", season.text("title"))
                        add(row.copy(id = "season:${season.integer("number")}"))
                    }
                }
                addPeople(title)
                for (facet in facets) {
                    val matching =
                        facet.entries.filter { link ->
                            entries
                                .getValue(link.id)
                                .shelves
                                .single()
                                .entries
                                .any { it.id == id }
                        }
                    if (matching.isNotEmpty()) add(facet.copy(entries = matching))
                }
                add(title.shelf("similar_ids", "Related titles"))
            }
        add(
            CatalogEntry(
                card = card,
                overview = title.text("overview"),
                metadata =
                    listOfNotNull(
                        title.optionalText("studio"),
                        title.strings("genres").joinToString(" · "),
                        title.optionalText("release_date"),
                        title.optionalText("duration_edition"),
                    ),
                backdrop = art(images, "backdrop_art_id"),
                backdropLabel = images.optionalText("backdrop_label") ?: card.artworkLabel,
                shelves = shelves,
                sourceLinks =
                    listOfNotNull(
                        title.sourceLink(),
                        title.optionalText("duration_source")?.let { DemoLink("Runtime and edition", it) },
                    ),
                canPlay = true,
                canFavorite = true,
                year = title.optionalText("year")?.toIntOrNull(),
                genres = title.strings("genres"),
                releaseDate = title.optionalText("release_date"),
                runtimeSeconds = title.optionalText("duration_seconds")?.toIntOrNull(),
            ),
        )
    }

    fun episode(episode: JsonObject) {
        val seriesId = episode.text("series_id")
        val series = entries.getValue(seriesId)
        val number = episode.integer("episode_number")
        val numberLabel =
            if ((episode.optionalText("number_basis") ?: "publisher") ==
                "publisher"
            ) {
                "Episode $number"
            } else {
                "Demo sequence $number"
            }
        val airDate = episode.optionalText("air_date")
        val genres = if ("genres" in episode) episode.strings("genres") else series.genres
        val card =
            libraryCard(
                episode.text("id"),
                DemoKind.Episode,
                episode.text("title"),
                listOfNotNull(series.card.title, numberLabel, episode.duration()).joinToString(" · "),
                art(episode, "art_id"),
                episode.optionalText("art_label") ?: "Episode still",
            )
        add(
            CatalogEntry(
                card = card,
                overview = episode.optionalText("overview").orEmpty(),
                metadata =
                    listOfNotNull(
                        airDate ?: episode.optionalText("listing_date")?.let { "Published on NASA+ · $it" } ?: episode.optionalText("year"),
                        genres.joinToString(" · "),
                    ),
                shelves = listOf(CatalogShelf("series", "Series", listOf(CatalogLink(seriesId)))),
                sourceLinks = listOf(episode.sourceLink()),
                canPlay = true,
                canFavorite = true,
                year = (airDate?.take(4) ?: episode.optionalText("year"))?.toIntOrNull(),
                genres = genres,
                releaseDate = airDate ?: episode.optionalText("listing_date"),
                runtimeSeconds = episode.optionalText("duration_seconds")?.toIntOrNull(),
                episodeNumber = number,
            ),
        )
    }

    fun person(person: JsonObject) {
        val portrait = person.optionalText("portrait_art_id")
        val image = portrait?.let(artwork::getValue) ?: art(person, "known_for_art_id")
        val label = if (portrait == null) person.text("known_for_art_label") else "Portrait"
        val card = DemoCard(person.text("id"), DemoKind.Person, person.text("name"), "Person", image, label)
        val credits = person.objects("credits")
        val groups =
            listOf(
                Triple("regular", "Known for in the library", person.strings("known_for_regular_ids")),
                Triple("seerr", "Known for in Requests", person.strings("known_for_seerr_ids")),
            ).mapNotNull { (catalog, heading, ids) ->
                if (ids.isEmpty()) return@mapNotNull null
                val roles = credits.filter { it.text("catalog") == catalog }.groupBy { it.text("id") }
                val links =
                    ids.map { id ->
                        val role = roles[id]?.joinToString(" · ") { it.text("role") }
                        CatalogLink(if (catalog == "seerr") requestId(id) else id, role)
                    }
                CatalogShelf(catalog, heading, links)
            }
        add(CatalogEntry(card, person.text("overview"), shelves = groups, sourceLinks = listOf(person.sourceLink())))
    }

    fun requestTitle(title: JsonObject) {
        val kind = if (title.text("type") == "Movie") DemoKind.Movie else DemoKind.Series
        val images = title.obj("images")
        val label = images.text("label")
        val release = title["release"]?.jsonObject
        val availability = SeerrAvailability.valueOf(title.text("standard_availability"))
        val available = availability == SeerrAvailability.Available
        val subtitle =
            listOfNotNull(
                kind.name,
                release?.releaseDescription() ?: title.optionalText("year"),
                if (available) "Available in library" else null,
            ).joinToString(" · ")
        val card =
            DemoCard(
                requestId(title.text("fixture_media_id")),
                kind,
                title.text("title"),
                subtitle,
                art(images, "card_art_id"),
                label,
            )
        val seasons =
            title.objects("seasons").map { season ->
                val missing = season.text("standard_availability") == SeerrAvailability.Unknown.name
                val count = season.integer("numbered_episode_count")
                val number = season.integer("number")
                DemoSeason(
                    number = number,
                    title = season.text("title"),
                    episodeCount = count,
                    countBasis = season.optionalText("count_basis"),
                    artwork = art(season, "art_id"),
                    artworkLabel = label,
                    eligible = number > 0 && missing && count > 0,
                    status = if (missing) "Missing" else season.text("standard_availability"),
                )
            }
        val shelves =
            buildList {
                addPeople(title)
                val similar = title.requestIds("similar_ids").map { CatalogLink(it) }
                if (similar.isNotEmpty()) add(CatalogShelf("similar", "Similar titles", similar))
            }
        val sources =
            buildList {
                add(title.sourceLink())
                release?.strings("sources")?.forEach { add(DemoLink("Release source", it)) }
                title.objects("seasons").forEach { add(DemoLink("Season ${it.integer("number")} source", it.text("source"))) }
            }.distinctBy { it.url }
        add(
            CatalogEntry(
                card = card,
                overview = title.text("overview"),
                metadata = listOfNotNull(release?.releaseDescription(), title.strings("genres").joinToString(" · ")),
                backdrop = art(images, "backdrop_art_id"),
                backdropLabel = images.optionalText("backdrop_label") ?: label,
                shelves = shelves,
                sourceLinks = sources,
                libraryId = title.optionalText("library_id"),
                requestSeasons = seasons,
                year = title.optionalText("year")?.toIntOrNull(),
                genres = title.strings("genres"),
                availability = availability,
            ),
        )
    }

    private fun MutableList<CatalogShelf>.addPeople(title: JsonObject) {
        val credits = title.objects("people") + if ("crew" in title) title.objects("crew") else emptyList()
        val people =
            credits.groupBy { it.text("person_id") }.map { (id, roles) ->
                CatalogLink(id, roles.joinToString(" · ") { it.text("role") })
            }
        if (people.isNotEmpty()) add(CatalogShelf("people", "Cast and crew", people))
    }

    private fun libraryCard(
        id: String,
        kind: DemoKind,
        title: String,
        subtitle: String,
        image: DemoArtwork,
        label: String,
    ): DemoCard = DemoCard(id, kind, title, subtitle, image, label, id in favorites, progress[id] ?: 0.0, id in played)

    private fun add(entry: CatalogEntry) {
        require(entries.put(entry.card.id, entry) == null) { "Duplicate demo identity" }
    }

    private fun art(
        record: JsonObject,
        key: String,
    ): DemoArtwork = artwork.getValue(record.text(key))
}

private fun titleCount(shelf: CatalogShelf): String = if (shelf.entries.size == 1) "1 title" else "${shelf.entries.size} titles"

private fun JsonObject.sourceLink(): DemoLink = DemoLink("Source", text("source_page"))

private fun JsonObject.duration(): String? {
    val seconds = optionalText("duration_seconds")?.toInt() ?: return null
    val minutes = seconds / 60
    val remainder = seconds % 60
    return when {
        remainder == 0 -> "$minutes min"
        minutes == 0 -> "$remainder sec"
        else -> "$minutes min $remainder sec"
    }
}

private fun JsonObject.releaseDescription(): String {
    val kind = text("kind")
    val description =
        when (kind) {
            "theatrical", "streaming" -> "$kind release"
            "returning season" -> "return of season ${integer("season")}"
            "season premiere" -> "season ${integer("season")} premiere"
            else -> kind
        }
    return "${text("date")} · ${listOfNotNull(optionalText("territory"), description).joinToString(" ")}"
}
