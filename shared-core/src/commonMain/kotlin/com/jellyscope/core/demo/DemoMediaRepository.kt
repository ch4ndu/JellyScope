// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.data.repository.MediaRepository
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.FindMediaKind
import com.jellyscope.core.domain.model.FindProjection
import com.jellyscope.core.domain.model.FindQuery
import com.jellyscope.core.domain.model.LibraryCollectionType
import com.jellyscope.core.domain.model.LibraryFacet
import com.jellyscope.core.domain.model.LibraryFacets
import com.jellyscope.core.domain.model.LibraryFilterSelection
import com.jellyscope.core.domain.model.LibraryItemFilter
import com.jellyscope.core.domain.model.LibraryItemsRequest
import com.jellyscope.core.domain.model.LibraryRecommendationRequest
import com.jellyscope.core.domain.model.LibraryRecommendationRow
import com.jellyscope.core.domain.model.LibraryRecommendationSection
import com.jellyscope.core.domain.model.LibraryShuffleRequest
import com.jellyscope.core.domain.model.LibrarySortBy
import com.jellyscope.core.domain.model.LibrarySortOrder
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.MediaRibbon
import com.jellyscope.core.domain.model.MediaSuggestions
import com.jellyscope.core.domain.model.PagedItems
import com.jellyscope.core.domain.model.Person
import com.jellyscope.core.domain.model.PersonFilmography
import com.jellyscope.core.domain.model.PersonHeader
import com.jellyscope.core.domain.model.WatchedFilter
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.model.isAvailableFor
import com.jellyscope.core.domain.playback.PlaybackInfo
import com.jellyscope.core.domain.usecase.DiscoveryLoad

internal class DemoMediaRepository(
    private val visit: DemoSession,
    private val catalog: DemoCatalog,
    private val library: DemoLibrary,
) : MediaRepository {
    private fun <T : Any> read(block: () -> T): Result<T> = runCatching { checkNotNull(visit.whileOpen(block)) }

    private fun <T> Result<T>.asFreshLoad() = map { DiscoveryLoad(it, isFresh = true) }

    private fun item(id: String) = library.detail(id, visit.favoriteIds.value).item

    private fun items(links: List<CatalogLink>) = links.map { item(it.id) }

    private fun shelf(
        section: DemoSection,
        key: String,
    ) = catalog.sections
        .getValue(section)
        .firstOrNull { it.id == key }
        ?.entries
        .orEmpty()

    private fun ribbonItems(row: MediaRibbon): List<MediaItem> =
        when (row) {
            MediaRibbon.ContinueWatching -> items(shelf(DemoSection.Home, "continue_watching"))
            MediaRibbon.Favorites -> visit.favoriteIds.value.map(::item)
            MediaRibbon.NextUp -> items(shelf(DemoSection.Home, "next_up"))
            MediaRibbon.RecentlyAdded -> items(shelf(DemoSection.Home, "recently_added"))
        }

    override suspend fun getLibraries() = read { library.libraries }

    override suspend fun getContinueWatching() = read { ribbonItems(MediaRibbon.ContinueWatching) }

    override suspend fun getNextUp(
        seriesId: String?,
        includeResumable: Boolean,
    ) = read {
        val next = ribbonItems(MediaRibbon.NextUp)
        if (seriesId == null) next else next.filter { it.seriesId == seriesId }
    }

    override suspend fun getRecentlyAdded() = read { ribbonItems(MediaRibbon.RecentlyAdded) }

    override suspend fun getFavorites() = read { ribbonItems(MediaRibbon.Favorites) }

    override suspend fun getRibbonItems(
        ribbon: MediaRibbon,
        limit: Int,
    ) = read { ribbonItems(ribbon).take(limit.coerceAtLeast(0)) }

    override suspend fun getItemDetail(
        itemId: String,
        includePlaybackFields: Boolean,
    ) = read { library.detail(itemId, visit.favoriteIds.value) }

    override suspend fun getRelated(
        itemId: String,
        kind: MediaKind,
        seriesId: String?,
    ) = read { items(catalog.entries.getValue(seriesId ?: itemId).links("similar_ids")) }

    override suspend fun getSeasons(seriesId: String) = read { library.seasons(seriesId) }

    override suspend fun getEpisodes(
        seriesId: String,
        seasonId: String,
        seasonIndex: Int?,
    ) = read { library.episodeIds(seriesId, seasonId).map(::item) }

    override suspend fun getUpcomingEpisodes(forceRefresh: Boolean) = read { items(shelf(DemoSection.Discover, "upcoming")) }

    override suspend fun getUpcomingEpisodesWithFreshness(forceRefresh: Boolean) = getUpcomingEpisodes(forceRefresh).asFreshLoad()

    private fun libraryLinks(parentId: String?): List<CatalogLink> {
        val sections = if (parentId.isNullOrBlank()) library.sections.values else listOf(library.sections.getValue(parentId))
        return sections.flatMap { shelf(it, "title_ids") }
    }

    override suspend fun getLibraryItems(request: LibraryItemsRequest) =
        read {
            val collectionType = library.libraries.firstOrNull { it.id == request.parentId }?.collectionType ?: LibraryCollectionType.Other
            require(request.sortBy.isAvailableFor(collectionType, isDemo = true))
            val matches = items(libraryLinks(request.parentId)).filter { matchesFilters(it, request.filters) }
            val descending = request.sortOrder == LibrarySortOrder.Descending
            val ordered =
                when (request.sortBy) {
                    LibrarySortBy.Name -> matches.sortedWithMissingLast(descending) { it.name.demoSearchKey() }
                    LibrarySortBy.PremiereDate -> matches.sortedWithMissingLast(descending) { it.premiereDate }
                    LibrarySortBy.Runtime -> matches.sortedWithMissingLast(descending) { it.runtime }
                    // The catalog indexes additions newest first.
                    LibrarySortBy.DateCreated -> matches.sortedWithMissingLast(!descending) { catalog.addedOrder[it.id] }
                    // Random keeps the visit's shuffled order across page requests.
                    else -> if (descending) matches.asReversed() else matches
                }
            ordered.page(request.startIndex, request.limit)
        }

    private fun matchesFilters(
        item: MediaItem,
        filters: LibraryFilterSelection,
    ): Boolean {
        val entry = catalog.entries.getValue(item.id)
        return (filters.genres.isEmpty() || item.genres.any { it in filters.genres }) &&
            (filters.genreIds.isEmpty() || entry.links("genres").any { it.id in filters.genreIds }) &&
            (filters.studioIds.isEmpty() || entry.links("studios").any { it.id in filters.studioIds }) &&
            (filters.years.isEmpty() || item.productionYear in filters.years) &&
            filters.officialRatings.isEmpty() &&
            filters.tags.isEmpty() &&
            filters.seriesStatus.isEmpty() &&
            !filters.hasSubtitles &&
            !filters.hasTrailer &&
            !filters.hasSpecialFeature &&
            filters.itemFilters.all {
                when (it) {
                    LibraryItemFilter.Played -> item.played
                    LibraryItemFilter.Unplayed -> !item.played
                    LibraryItemFilter.Resumable -> (item.playedPercentage ?: 0.0) > 0
                    LibraryItemFilter.Favorite -> item.isFavorite
                }
            }
    }

    override suspend fun getLibraryRecommendationSection(request: LibraryRecommendationRequest) =
        read {
            val section = library.sections.getValue(request.parentId)
            val key =
                when (request.section) {
                    LibraryRecommendationSection.ContinueWatching -> "continue_watching"
                    LibraryRecommendationSection.RecentlyAdded -> "recently_added"
                    LibraryRecommendationSection.NextUp -> "next_up"
                    LibraryRecommendationSection.MovieRecommendations -> "movie_recommendations"
                }
            val cards = items(shelf(section, key)).take(request.limit.coerceAtLeast(0))
            if (cards.isEmpty()) emptyList() else listOf(LibraryRecommendationRow(key, request.section, items = cards))
        }

    private fun facets(
        group: String,
        parentId: String?,
    ): List<LibraryFacet> {
        val parentIds = parentId?.let { libraryLinks(it).mapTo(mutableSetOf()) { link -> link.id } }
        return shelf(DemoSection.Discover, group).mapNotNull { link ->
            val entry = catalog.entries.getValue(link.id)
            if (parentIds != null && entry.links("title_ids").none { it.id in parentIds }) return@mapNotNull null
            LibraryFacet(entry.card.id, entry.card.title, entry.imageRefs())
        }
    }

    override suspend fun getGenres(
        parentId: String?,
        forceRefresh: Boolean,
    ) = read { facets("genres", parentId) }

    override suspend fun getGenresWithFreshness(
        parentId: String?,
        forceRefresh: Boolean,
    ) = getGenres(parentId, forceRefresh).asFreshLoad()

    override suspend fun getStudios(
        parentId: String?,
        forceRefresh: Boolean,
    ) = read { facets("studios", parentId) }

    override suspend fun getStudiosWithFreshness(
        parentId: String?,
        forceRefresh: Boolean,
    ) = getStudios(parentId, forceRefresh).asFreshLoad()

    override suspend fun getLibraryFilters(parentId: String?) =
        read {
            LibraryFacets(
                genres = facets("genres", parentId),
                studios = facets("studios", parentId),
                years = libraryLinks(parentId).mapNotNull { catalog.entries.getValue(it.id).year }.distinct().sortedDescending(),
            )
        }

    override suspend fun getCollections(
        parentId: String?,
        forceRefresh: Boolean,
    ) = read { facets("collections", parentId).mapNotNull { it.id?.let(::item) } }

    override suspend fun getCollectionsWithFreshness(
        parentId: String?,
        forceRefresh: Boolean,
    ) = getCollections(parentId, forceRefresh).asFreshLoad()

    override suspend fun getCollectionItems(
        collectionId: String,
        startIndex: Int,
        limit: Int,
    ) = read {
        val entry = catalog.entries.getValue(collectionId)
        require(entry.card.kind == DemoKind.Collection)
        items(entry.links("title_ids")).page(startIndex, limit)
    }

    override suspend fun getGenreItems(
        genre: String,
        parentId: String?,
        startIndex: Int,
        limit: Int,
    ) = read { items(libraryLinks(parentId)).filter { genre in it.genres }.page(startIndex, limit) }

    override suspend fun getStudioItems(
        studioId: String,
        parentId: String?,
        startIndex: Int,
        limit: Int,
    ) = read {
        items(libraryLinks(parentId))
            .filter {
                catalog.entries
                    .getValue(it.id)
                    .links("studios")
                    .any { link -> link.id == studioId }
            }.page(startIndex, limit)
    }

    override suspend fun getSuggestions(forceRefresh: Boolean) =
        read {
            val group = shelf(DemoSection.Discover, "suggestions").firstOrNull()?.let { catalog.entries.getValue(it.id) }
            MediaSuggestions(
                seedItem = group?.let { item(it.card.id.removePrefix("suggestion:")) },
                items = items(group?.links("title_ids").orEmpty()),
            )
        }

    override suspend fun getSuggestionsWithFreshness(forceRefresh: Boolean) = getSuggestions(forceRefresh).asFreshLoad()

    override suspend fun getItemsByIds(ids: List<String>) = read { ids.filter { catalog.entries[it]?.canFavorite == true }.map(::item) }

    override suspend fun search(query: FindQuery) =
        read {
            val term =
                query.text
                    .demoSearchKey()
                    .takeUnless { it == query.year?.toString() }
                    .orEmpty()
            val matches =
                catalog.searchShelves
                    .filter { it.id != "person_ids" }
                    .flatMap { it.entries }
                    .filter { term in catalog.entries.getValue(it.id).searchKey }
                    .map { item(it.id) }
                    .filter { item ->
                        val kind =
                            when (item.kind) {
                                MediaKind.Movie -> FindMediaKind.Movies
                                MediaKind.Series -> FindMediaKind.Shows
                                MediaKind.Episode -> FindMediaKind.Episodes
                                else -> return@filter false
                            }
                        kind in query.mediaKinds &&
                            (query.year == null || query.year == item.productionYear) &&
                            (query.personId == null || item.people.any { it.id == query.personId }) &&
                            (query.genreNames.isEmpty() || item.genres.any { it in query.genreNames }) &&
                            when (query.watchedFilter) {
                                WatchedFilter.Any -> true
                                WatchedFilter.Unwatched -> !item.played
                                WatchedFilter.InProgress -> (item.playedPercentage ?: 0.0) > 0
                            }
                    }
            FindProjection.project(matches, query.runtimeBucket)
        }

    override suspend fun findPersons(term: String) =
        read {
            val key = term.demoSearchKey()
            catalog.searchShelves
                .first { it.id == "person_ids" }
                .entries
                .map { catalog.entries.getValue(it.id) }
                .filter { key.isNotEmpty() && key in it.searchKey }
                .map { Person(it.card.id, it.card.title, it.imageRefs()) }
        }

    override suspend fun getPerson(personId: String) =
        read {
            val entry = catalog.entries.getValue(personId)
            require(entry.card.kind == DemoKind.Person)
            PersonHeader(personId, entry.card.title, entry.overview, entry.imageRefs())
        }

    override suspend fun getPersonItems(personId: String) = getPersonItemsPage(personId, 0, Int.MAX_VALUE)

    override suspend fun getPersonItemsPage(
        personId: String,
        startIndex: Int,
        limit: Int,
    ) = read {
        val entry = catalog.entries.getValue(personId)
        require(entry.card.kind == DemoKind.Person)
        val page = items(entry.links("regular")).page(startIndex, limit)
        PersonFilmography(
            movies = page.items.filter { it.kind == MediaKind.Movie },
            series = page.items.filter { it.kind == MediaKind.Series },
            totalCount = page.totalCount,
            startIndex = page.startIndex,
        )
    }

    override suspend fun setFavorite(
        expectedAccountIdentity: AccountIdentity,
        itemId: String,
        favorite: Boolean,
    ) = read {
        check(visit.presentationSession.accountIdentity() == expectedAccountIdentity)
        check(visit.setFavorite(itemId, favorite))
    }

    override suspend fun setPlayed(
        expectedAccountIdentity: AccountIdentity,
        itemId: String,
        played: Boolean,
    ): Result<Unit> = Result.failure(UnsupportedOperationException())

    override suspend fun getLibraryShuffleQueue(request: LibraryShuffleRequest): Result<List<String>> =
        Result.failure(UnsupportedOperationException())

    override suspend fun getPlaybackInfo(
        itemId: String,
        mediaSourceId: String?,
        startTimeTicks: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        maxStreamingBitrate: Long?,
    ): Result<PlaybackInfo> = Result.failure(UnsupportedOperationException())
}

private fun <T : Comparable<T>> List<MediaItem>.sortedWithMissingLast(
    descending: Boolean,
    selector: (MediaItem) -> T?,
): List<MediaItem> {
    val order = if (descending) reverseOrder<T>() else naturalOrder<T>()
    return sortedWith(compareBy(nullsLast(order), selector))
}

private fun List<MediaItem>.page(
    start: Int,
    limit: Int,
): PagedItems {
    val offset = start.coerceIn(0, size)
    return PagedItems(drop(offset).take(limit.coerceAtLeast(0)), size, offset)
}
