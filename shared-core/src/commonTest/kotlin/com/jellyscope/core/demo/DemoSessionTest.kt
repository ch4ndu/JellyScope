// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.domain.model.FindQuery
import com.jellyscope.core.domain.model.JellyfinImageType
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.LibraryItemsRequest
import com.jellyscope.core.domain.model.LibrarySortBy
import com.jellyscope.core.domain.model.LibrarySortOrder
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.MediaRibbon
import com.jellyscope.core.domain.model.SeerrAvailability
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.core.domain.model.SeerrCatalogPage
import com.jellyscope.core.domain.model.SeerrConnection
import com.jellyscope.core.domain.model.SeerrMediaKey
import com.jellyscope.core.domain.model.SeerrMediaType
import com.jellyscope.core.domain.model.SeerrQuality
import com.jellyscope.core.domain.model.SeerrRequestIntent
import com.jellyscope.core.domain.model.SeerrRequestsPage
import com.jellyscope.core.domain.model.SeerrResult
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.model.parseFindYear
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoSessionTest {
    @Test
    fun ordinaryMediaAndRequestActionsShareOnlyTheirOwningVisit() =
        runTest {
            val asset = "ui-foundation/src/commonMain/composeResources/files/demo/catalog.json"
            val path =
                generateSequence(SystemFileSystem.resolve(Path("."))) { it.parent }
                    .map { Path(it, asset) }
                    .first(SystemFileSystem::exists)
            val json = SystemFileSystem.source(path).buffered().use { it.readString() }
            val visit = assertNotNull(DemoSession.open(json))
            val media = visit.media
            val movie =
                media
                    .search(FindQuery("Home Alone"))
                    .getOrThrow()
                    .movies
                    .single { it.name == "Home Alone" }
            val yearText = "1990"
            val byYear = media.search(FindQuery(yearText, year = parseFindYear(yearText))).getOrThrow()
            assertTrue(movie in byYear.movies)
            assertTrue(byYear.movies.all { it.productionYear == 1990 })
            assertTrue(media.search(FindQuery("Weak Hero", year = 1990)).getOrThrow().isEmpty)

            val home = visit.browse(DemoSection.Home)
            val featured =
                home
                    .single { it.id == "featured" }
                    .cards
                    .take(5)
                    .map { it.id }
            assertEquals(featured, visit.featuredItems(5).map { it.id })
            val recent = home.single { it.id == "recently_added" }.cards.map { it.id }
            assertEquals(recent, media.getRecentlyAdded().getOrThrow().map { it.id })
            val byName = LibraryItemsRequest("movies", sortBy = LibrarySortBy.Name, sortOrder = LibrarySortOrder.Descending)
            assertTrue(movie in media.getLibraryItems(byName).getOrThrow().items)
            val movieOrder =
                visit
                    .browse(DemoSection.Movies)
                    .single { it.id == "title_ids" }
                    .cards
                    .map { it.id }
            val randomOrder = byName.copy(sortBy = LibrarySortBy.Random, sortOrder = LibrarySortOrder.Ascending)
            val randomPage = media.getLibraryItems(randomOrder).getOrThrow()
            assertEquals(movieOrder, randomPage.items.map { it.id })

            val moviesWithRuntime = randomPage.items.filter { it.runtime != null }
            val missingRuntime = randomPage.items.single { it.runtime == null }
            for (order in LibrarySortOrder.entries) {
                val request = byName.copy(sortBy = LibrarySortBy.Runtime, sortOrder = order)
                // A 16-item page splits an equal-runtime group in both directions.
                val first = media.getLibraryItems(request.copy(limit = 16)).getOrThrow()
                assertEquals(16, first.items.size)
                val rest = media.getLibraryItems(request.copy(startIndex = first.receivedCount)).getOrThrow()
                val expected =
                    when (order) {
                        LibrarySortOrder.Ascending -> moviesWithRuntime.sortedBy { it.runtime }
                        LibrarySortOrder.Descending -> moviesWithRuntime.sortedByDescending { it.runtime }
                    }
                assertEquals(expected + missingRuntime, first.items + rest.items)
            }

            assertTrue(movie in media.getRibbonItems(MediaRibbon.Favorites).getOrThrow())
            val image =
                JellyfinImageUrlBuilder().build(
                    visit.presentationSession.serverUrl,
                    movie.id,
                    JellyfinImageType.Primary,
                    movie.imageRefs.primaryTag,
                    480,
                )
            assertEquals("https://image.tmdb.org/t/p/w500/onTSipZ8R3bliBdKfPtsDuHTdlL.jpg", visit.artwork(image)?.imageUrl)
            media.setFavorite(visit.presentationSession.accountIdentity(), movie.id, false).getOrThrow()
            assertEquals(featured, visit.featuredItems(5).map { it.id })
            assertFalse(
                media
                    .getItemDetail(movie.id)
                    .getOrThrow()
                    .item.isFavorite,
            )
            assertFalse(media.getRibbonItems(MediaRibbon.Favorites).getOrThrow().any { it.id == movie.id })

            val show =
                media
                    .search(FindQuery("Weak Hero"))
                    .getOrThrow()
                    .shows
                    .single()
            assertTrue(show in media.getLibraryItems(LibraryItemsRequest("tv-shows")).getOrThrow().items)
            assertTrue(show in media.getRecentlyAdded().getOrThrow())
            val seasons = media.getSeasons(show.id).getOrThrow()
            assertEquals(listOf(1, 2), seasons.map { it.indexNumber })
            val season = seasons.first()
            val episodes = media.getEpisodes(show.id, season.id).getOrThrow()
            val secondSeason = media.getEpisodes(show.id, seasons.last().id).getOrThrow()
            assertEquals((1..8).toList(), episodes.map { it.indexNumber })
            assertEquals((1..8).toList(), secondSeason.map { it.indexNumber })
            assertTrue(secondSeason.none { later -> episodes.any { it.id == later.id } })
            assertEquals(
                seasons.last().id,
                media
                    .getItemDetail(secondSeason.last().id)
                    .getOrThrow()
                    .item.seasonId,
            )
            val episode = media.getItemDetail(episodes.first().id).getOrThrow().item
            assertEquals(MediaKind.Episode, episode.kind)
            assertEquals(show.id, episode.seriesId)
            assertEquals(season.id, episode.seasonId)
            assertEquals(episode, visit.previewItem(episode.id))
            assertNull(visit.previewItem("requests:200709"))

            val key = SeerrMediaKey(SeerrMediaType.Tv, 200709)
            val intent = SeerrRequestIntent(key, SeerrQuality.Standard, seasons = listOf(2))
            val token = assertIs<SeerrResult.Success<SeerrConnection>>(visit.seerr.connection(visit.seerrOwner)).token

            suspend fun visibleTrending(page: Int) =
                assertIs<SeerrResult.Success<SeerrCatalogPage>>(visit.seerr.catalog(token, SeerrCatalog.Trending, page, ""))
                    .value.items
                    .filter { it.standardAvailability != SeerrAvailability.Available }
            val firstPage = visibleTrending(1)
            val secondPage = visibleTrending(2)
            assertEquals(20, firstPage.size)
            assertEquals(13, secondPage.size)
            assertEquals(33, (firstPage + secondPage).map { it.key }.distinct().size)
            assertIs<SeerrResult.Success<*>>(visit.seerr.request(token, intent))
            val row = assertIs<SeerrResult.Success<SeerrRequestsPage>>(visit.seerr.requests(token, 0)).value.items.first()
            assertEquals(key, row.request.key)
            assertEquals(listOf(2), row.request.seasons)
            visit.close()
            assertIs<SeerrResult.Failure>(visit.seerr.request(token, intent))
            val next = assertNotNull(DemoSession.open(json))
            assertTrue(
                next.media
                    .getItemDetail(movie.id)
                    .getOrThrow()
                    .item.isFavorite,
            )
            assertIs<SeerrResult.Failure>(next.seerr.request(token, intent))
            val nextToken = assertIs<SeerrResult.Success<SeerrConnection>>(next.seerr.connection(next.seerrOwner)).token
            val freshRows = assertIs<SeerrResult.Success<SeerrRequestsPage>>(next.seerr.requests(nextToken, 0)).value.items
            assertTrue(freshRows.none { it.request.key == key })
        }

    @Test
    fun shuffledDiscoveryKeepsPageBoundariesWhenReturningFromADetail() {
        val session = assertNotNull(DemoSession.open(catalog()))
        val first = session.requestPage(SeerrCatalog.Trending, "", hideAvailable = false, page = 1).cards
        assertNotNull(session.detail(first.first().id))
        val second = session.requestPage(SeerrCatalog.Trending, "", hideAvailable = false, page = 2).cards
        val all = session.requestPage(SeerrCatalog.Trending, "", hideAvailable = false, page = 3).cards

        assertEquals(2, first.size)
        assertEquals(first, second.take(2))
        assertEquals(4, second.size)
        assertEquals(second, all.take(4))
        assertEquals(6, all.size)
        assertEquals((1..6).map { "requests:$it" }.toSet(), all.map { it.id }.toSet())
    }

    @Test
    fun onlyAnUnconsumedReviewWithItsExactSeasonsCanAppendOneSessionRequest() {
        val json = catalog()
        val session = assertNotNull(DemoSession.open(json))
        val movie = "requests:1"
        val series = "requests:2"
        val initial = session.history()
        val cancelled = assertNotNull(session.reviewRequest(movie, emptyList()))
        session.cancelReview(cancelled)
        assertNull(session.confirm(cancelled))
        val oldVisit = assertNotNull(session.reviewRequest(movie, emptyList()))
        val movieReview = assertNotNull(session.reviewRequest(movie, emptyList()))
        assertEquals("Pending", assertNotNull(session.confirm(movieReview)).row.status)
        assertNull(session.confirm(movieReview))
        assertNull(session.reviewRequest(movie, emptyList()))
        assertNull(session.reviewRequest(series, emptyList()))

        val overlap = assertNotNull(session.reviewRequest(series, listOf(4, 5)))
        val fourth = assertNotNull(session.reviewRequest(series, listOf(4)))
        val fifth = assertNotNull(session.reviewRequest(series, listOf(5)))
        assertEquals(
            5,
            assertNotNull(session.confirm(fifth))
                .row.seasons
                .single()
                .number,
        )
        assertNull(session.confirm(overlap))
        val options = assertNotNull(session.detail(series)?.request)
        assertEquals(listOf(4), options.seasons.filter { it.eligible }.map { it.number })
        assertEquals(
            4,
            assertNotNull(session.confirm(fourth))
                .row.seasons
                .single()
                .number,
        )
        assertEquals(7, session.history().size)
        assertEquals(4, initial.size)

        val nextVisit = assertNotNull(DemoSession.open(json))
        assertNull(nextVisit.confirm(oldVisit))
        assertEquals(initial, nextVisit.history())
        session.reset()
        assertNull(session.confirm(oldVisit))
        assertEquals(initial, session.history())
        assertNotNull(session.reviewRequest(series, listOf(4, 5)))
    }

    private fun catalog(): String {
        val statuses = listOf("Pending", "Approved", "Declined", "Completed")
        val seeds =
            statuses.mapIndexed { i, status ->
                """{"request_id":${i + 1},"fixture_media_id":${i + 3},"quality":"Standard","seasons":[],"status":"$status"}"""
            }
        val seasons =
            listOf(4, 5).joinToString { number ->
                """{"number":$number,"title":"Season $number","numbered_episode_count":2,"standard_availability":"Unknown","art_id":"a","source":"s"}"""
            }
        val titles =
            (1..6).joinToString { id ->
                """{"fixture_media_id":$id,"type":"${if (id == 2) "Tv" else "Movie"}","title":"Title $id","overview":"","genres":[],
                    "source_page":"s","standard_availability":"Unknown","people":[],"seasons":[${if (id == 2) seasons else ""}],
                    "similar_ids":[],"images":{"card_art_id":"a","backdrop_art_id":"a","label":"Illustration"}}"""
            }
        return """
            {"artwork":{"a":{"title":"Art","image_url":"i","source":"s","rights_page":"s","license":"l","license_url":"l",
                "credit_lines":[],"credit_links":[]}},"people":[],
             "regular":{"user_state":{"favorites":[],"resume_fraction":{},"played_episode_ids":[]},"titles":[],"episodes":[],"home":{},
                "discover":{"genres":[],"studios":[],"collections":[],"upcoming":[],"suggestions":[]},
                "libraries":[{"id":"movies","name":"Movies","title_ids":[],"recommendations":{}},
                    {"id":"tv-shows","name":"TV Shows","title_ids":[],"recommendations":{}}],
                "search":{"title_ids":[],"episode_ids":[],"person_ids":[]}},
             "seerr":{"snapshot":"2026-12-07","demo_session":{"display_name":"Demo User","connection":"Demo","request_qualities":["Standard"],
                "movie_quota":"Unlimited","tv_quota":"Unlimited","requires_approval":true,"hide_available_by_default":true},
                "library_titles":[],"request_only_titles":[$titles],"discover":{"demo_page_size":2,"trending_ids":[1,2,3,4,5,6],"movies_ids":[],"tv_ids":[]},
                "search":{"ids":[]},"initial_requests":[${seeds.joinToString()}],"on_submit":{"title":"Demo request saved","body":"Saved"}}}
            """.trimIndent()
    }
}
