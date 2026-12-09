// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DemoSessionTest {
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
                "library_titles":[],"request_only_titles":[$titles],"discover":{"demo_page_size":6,"trending_ids":[],"movies_ids":[],"tv_ids":[]},
                "search":{"ids":[]},"initial_requests":[${seeds.joinToString()}],"on_submit":{"title":"Demo request saved","body":"Saved"}}}
            """.trimIndent()
    }
}
