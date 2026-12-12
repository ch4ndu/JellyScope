// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.domain.model.ImageRefs
import com.jellyscope.core.domain.model.Library
import com.jellyscope.core.domain.model.LibraryCollectionType
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.MediaItemDetail
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.MediaPerson
import com.jellyscope.core.domain.model.MediaPersonType
import com.jellyscope.core.domain.model.Studio
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** One immutable domain projection. Favorite membership is overlaid from the owning session on read. */
internal class DemoLibrary(
    private val catalog: DemoCatalog,
) {
    val sections = mapOf("movies" to DemoSection.Movies, "tv-shows" to DemoSection.TvShows)
    val libraries =
        sections.map { (id, section) ->
            val type = if (section == DemoSection.Movies) LibraryCollectionType.Movies else LibraryCollectionType.TvShows
            Library(
                id,
                catalog.sections
                    .getValue(section)
                    .first()
                    .title,
                type,
            )
        }
    private val seasonsBySeries = mutableMapOf<String, List<MediaItem>>()
    private val seasonByEpisode = mutableMapOf<String, MediaItem>()
    private val episodeIdsBySeason = mutableMapOf<String, List<String>>()
    private val details: Map<String, MediaItemDetail>

    init {
        catalog.entries.values.filter { it.card.kind == DemoKind.Series && it.requestSeasons == null }.forEach { series ->
            seasonsBySeries[series.card.id] =
                series.shelves.filter { it.id.startsWith("season:") }.map { row ->
                    val season =
                        MediaItem(
                            id = "${series.card.id}:${row.id}",
                            name = row.title,
                            kind = MediaKind.Other,
                            seriesId = series.card.id,
                            seriesName = series.card.title,
                            indexNumber = row.id.substringAfter(':').toInt(),
                            imageRefs = series.imageRefs(),
                            unplayedItemCount =
                                row.entries.count {
                                    !catalog.entries
                                        .getValue(it.id)
                                        .card.played
                                },
                        )
                    episodeIdsBySeason[season.id] = row.entries.map { it.id }
                    row.entries.forEach { require(seasonByEpisode.put(it.id, season) == null) }
                    season
                }
        }
        details =
            catalog.entries.values
                .filter { it.canFavorite || it.card.kind == DemoKind.Collection }
                .associate { it.card.id to it.toMediaDetail() }
    }

    fun seasons(seriesId: String) = seasonsBySeries.getValue(seriesId)

    /** Libraries use their first visit-shuffled title as a cover. A season inherits its series art. */
    fun artwork(
        itemId: String,
        imageType: String,
    ): DemoArtwork? {
        val entryId =
            when {
                itemId in sections ->
                    catalog.sections
                        .getValue(sections.getValue(itemId))
                        .first()
                        .entries
                        .firstOrNull()
                        ?.id
                itemId in episodeIdsBySeason -> itemId.substringBeforeLast(":season:")
                else -> itemId
            }
        val entry = entryId?.let(catalog.entries::get) ?: return null
        return when (imageType) {
            "Primary" -> entry.card.artwork
            "Backdrop" -> entry.backdrop
            else -> null
        }
    }

    fun episodeIds(
        seriesId: String,
        seasonId: String,
    ): List<String> {
        require(seasons(seriesId).any { it.id == seasonId })
        return episodeIdsBySeason.getValue(seasonId)
    }

    fun detail(
        id: String,
        favorites: Set<String>,
    ): MediaItemDetail {
        val base = details.getValue(id)
        val item = base.item
        val favorite = id in favorites
        return if (item.isFavorite == favorite) base else base.copy(item = item.copy(isFavorite = favorite))
    }

    private fun CatalogEntry.toMediaDetail(): MediaItemDetail {
        val kind =
            when (card.kind) {
                DemoKind.Movie -> MediaKind.Movie
                DemoKind.Series -> MediaKind.Series
                DemoKind.Episode -> MediaKind.Episode
                else -> MediaKind.Other
            }
        val season = if (kind == MediaKind.Episode) seasonByEpisode.getValue(card.id) else null
        val people =
            links("people").map { link ->
                val person = catalog.entries.getValue(link.id).card
                val role = link.subtitle
                val type =
                    when (role?.substringBefore(" · ")) {
                        "Director" -> MediaPersonType.Director
                        "Writer" -> MediaPersonType.Writer
                        "Producer" -> MediaPersonType.Producer
                        else -> MediaPersonType.Actor
                    }
                MediaPerson(person.id, person.title, role, type, person.artwork?.id)
            }
        val studios =
            links("studios").map { link ->
                Studio(
                    link.id,
                    catalog.entries
                        .getValue(link.id)
                        .card.title,
                )
            }
        val item =
            MediaItem(
                id = card.id,
                name = card.title,
                kind = kind,
                overview = overview,
                genres = genres,
                productionYear = year,
                premiereDate = releaseDate?.let { Instant.parse("${it}T00:00:00Z") },
                runtime = runtimeSeconds?.seconds,
                seriesId = season?.seriesId,
                seriesName = season?.seriesName,
                seasonId = season?.id,
                indexNumber = episodeNumber,
                parentIndexNumber = season?.indexNumber,
                unplayedItemCount = seasonsBySeries[card.id]?.sumOf { it.unplayedItemCount ?: 0 },
                played = card.played,
                isFavorite = card.favorite,
                playedPercentage = card.progress.takeIf { it > 0 }?.times(100),
                playbackPositionTicks = runtimeSeconds?.takeIf { card.progress > 0 }?.let { (it * 10_000_000L * card.progress).toLong() },
                imageRefs = imageRefs(),
                people = people,
            )
        val tmdbType =
            when (card.kind) {
                DemoKind.Movie -> "movie"
                DemoKind.Series -> "tv"
                else -> null
            }
        val tmdbId =
            tmdbType?.let {
                card.id
                    .removePrefix("tmdb-$it-")
                    .toIntOrNull()
                    ?.toString()
            }
        return MediaItemDetail(
            item = item,
            overview = overview,
            genres = genres,
            tmdbId = tmdbId,
            tmdbItemType = tmdbType.takeIf { tmdbId != null },
            productionYear = year,
            studios = studios,
            people = people,
        )
    }
}

internal fun CatalogEntry.imageRefs() = ImageRefs(primaryTag = card.artwork?.id, backdropTag = backdrop?.id)

internal fun CatalogEntry.links(shelf: String): List<CatalogLink> = shelves.firstOrNull { it.id == shelf }?.entries.orEmpty()
