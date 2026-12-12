// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.data.repository

import com.jellyscope.core.data.local.FakeSecureStore
import com.jellyscope.core.data.local.SeerrSessionStore
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.local.StoredSeerrSession
import com.jellyscope.core.data.remote.SeerrApi
import com.jellyscope.core.data.remote.SeerrCookie
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.SeerrAvailability
import com.jellyscope.core.domain.model.SeerrError
import com.jellyscope.core.domain.model.SeerrMediaCard
import com.jellyscope.core.domain.model.SeerrMediaKey
import com.jellyscope.core.domain.model.SeerrMediaType
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.SeerrQuality
import com.jellyscope.core.domain.model.SeerrRequestEntry
import com.jellyscope.core.domain.model.SeerrRequestIntent
import com.jellyscope.core.domain.model.SeerrRequestStatus
import com.jellyscope.core.domain.model.SeerrRequestSummary
import com.jellyscope.core.domain.model.SeerrRequestsPage
import com.jellyscope.core.domain.model.SeerrResult
import com.jellyscope.core.domain.model.SeerrSeason
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SeerrRepositoryOwnershipTest {
    @Test
    fun lateStandaloneRestoreCannotPublishAfterDisconnectAndOwnerReplacement() =
        runTest {
            val client = HttpClient { followRedirects = false }
            try {
                val verifying = CompletableDeferred<Unit>()
                val finish = CompletableDeferred<Unit>()
                client.plugin(HttpSend).intercept {
                    verifying.complete(Unit)
                    finish.await()
                    error("Offline")
                }
                val registry = ServerScopedStoreRegistry()
                val account = AccountIdentity("installation", "seerr")
                val store = SeerrSessionStore(FakeSecureStore(), Json, storageKey = "standalone-test")
                val first = SeerrOwner(account, -1)
                val next = SeerrOwner(account, -2)
                var selected = SeerrRepositoryOwner.standalone(first, store)
                val repository =
                    SeerrServiceRepository(
                        SeerrApi(client, Json),
                        registry,
                        { selected },
                        workDispatcher = StandardTestDispatcher(testScheduler),
                    )
                store.writeVerified(
                    account,
                    StoredSeerrSession(
                        "https://seerr.example",
                        7,
                        "Local",
                        listOf(SeerrCookie("connect.sid", "sample", "seerr.example", "/", true, null)),
                    ),
                )
                val late = async { repository.restore(first) }
                verifying.await()

                registry.withBoundaryMutation {
                    clearAll()
                    selected = SeerrRepositoryOwner.standalone(next, store)
                }
                val disconnected = assertIs<SeerrResult.Success<*>>(repository.disconnect(next))
                finish.complete(Unit)

                assertEquals(SeerrError.StaleOwner, assertIs<SeerrResult.Failure>(late.await()).error)
                assertTrue(repository.isCurrent(disconnected.token, catalog = false))
                assertNull(store.read(account))
            } finally {
                client.close()
            }
        }

    @Test
    fun checkedHistoryGuardsReopenedDetailAndTheNextPost() =
        runTest {
            val series = SeerrMediaKey(SeerrMediaType.Tv, 42)
            val movie = SeerrMediaKey(SeerrMediaType.Movie, 42)
            val quality = SeerrQuality.Standard
            val pending = SeerrRequestSummary(7, series, quality, SeerrRequestStatus.Pending, listOf(1))
            val card = SeerrMediaCard(series, "Show", null, null, SeerrAvailability.Unknown, SeerrAvailability.Unknown)
            val page = SeerrRequestsPage(listOf(SeerrRequestEntry(pending, card)), 1, 1, 1, 20)
            val intent = SeerrRequestIntent(series, quality, listOf(1, 2))
            val truncated = page.copy(items = emptyList())
            val incomplete = SeerrRequestCheck(intent, truncated)
            assertEquals(SeerrError.InvalidResponse, incomplete.append(truncated))
            assertFalse(incomplete.resolved)
            val check = SeerrRequestCheck(intent, page)
            assertNull(check.append(page))
            assertTrue(check.resolved)

            val staleDetail = emptyList<SeerrRequestSummary>()
            val known = ReconciledSeerrHistory().remember(check.matches, staleDetail)
            val receipt = ReconciledSeerrHistory().remember(listOf(pending))
            val refresh = SeerrTitleRefresh()
            refresh.forTitle(receipt, movie, staleDetail, true) { error("Unrelated title read request history") }
            val reopened = refresh.forTitle(known, series, staleDetail, true) { null }
            val requests = reopened.records.mergeWith(staleDetail)
            val done = refresh.forTitle(receipt, series, staleDetail, true) { null }
            assertEquals(requests, done.records.mergeWith(staleDetail))
            val seasons = listOf(1, 2).map { SeerrSeason(it, null, 1, SeerrAvailability.Unknown, SeerrAvailability.Unknown) }
            assertEquals(listOf(2), seasons.eligibleForRequest(quality, false, requests))
            assertEquals(listOf(1, 2), seasons.eligibleForRequest(SeerrQuality.FourK, false, requests))

            val remaining = intent.copy(seasons = listOf(2))
            refresh.forTitle(done, series, staleDetail, true, remaining) { error("Unrequested season read request history") }
            val failedRow = pending.copy(status = SeerrRequestStatus.Failed)
            val failedPage = page.copy(items = listOf(SeerrRequestEntry(failedRow, card)))
            val failed = refresh.forTitle(reopened, series, staleDetail, true) { failedPage }
            assertEquals(listOf(2), seasons.eligibleForRequest(quality, false, failed.records.mergeWith(staleDetail)))
            val declinedRow = pending.copy(status = SeerrRequestStatus.Declined)
            val declinedPage = page.copy(items = listOf(SeerrRequestEntry(declinedRow, card)))
            val shortPage = declinedPage.copy(totalResults = 2)
            val listed = refresh.observeHistory(failed, shortPage, 0)
            val inconclusive = refresh.forTitle(listed, series, staleDetail, true) { shortPage }
            assertEquals(failedRow, inconclusive.records.single().request)
            val declined = refresh.forTitle(failed, series, listOf(pending), true) { declinedPage }
            assertEquals(listOf(1, 2), seasons.eligibleForRequest(quality, false, declined.records.mergeWith(listOf(pending))))

            val replacement = SeerrRequestEntry(pending.copy(id = 8), card)
            val both = declinedPage.copy(items = listOf(replacement) + declinedPage.items, totalResults = 2)
            val myRequests = refresh.observeHistory(failed, both, 0)
            val fromHistoryRow = refresh.forTitle(myRequests, series, staleDetail, true) { null }
            val fromTitle = refresh.forTitle(declined, series, staleDetail, true, intent) { both }
            for (history in listOf(fromHistoryRow, fromTitle)) {
                val projected = history.records.mergeWith(staleDetail)
                assertEquals(setOf(declinedRow, replacement.request), projected.toSet())
                assertEquals(listOf(2), seasons.eligibleForRequest(quality, false, projected))
                assertEquals(listOf(1, 2), seasons.eligibleForRequest(SeerrQuality.FourK, false, projected))
            }

            val empty = page.copy(items = emptyList(), totalResults = 0, totalPages = 0)
            val unrelated = SeerrRequestEntry(pending.copy(id = 9, key = movie, seasons = emptyList()), card.copy(key = movie))
            for (whole in listOf(empty, page.copy(items = listOf(unrelated)))) {
                val removed = refresh.forTitle(fromHistoryRow, series, staleDetail, true) { whole }
                assertTrue(removed.records.isEmpty())
                refresh.forTitle(removed, series, staleDetail, true) { error("Removed selection read request history") }
                val returned = refresh.observeHistory(removed, page.copy(items = listOf(replacement)), 0)
                assertEquals(replacement.request, returned.records.single().request)
            }
            val otherRows = (10..29).map { unrelated.copy(request = unrelated.request.copy(id = it)) }
            val head = page.copy(items = otherRows, totalPages = 2, totalResults = 21)
            val tail = head.copy(items = listOf(unrelated), page = 2, nextSkip = 40)
            val partial = refresh.forTitle(fromHistoryRow, series, staleDetail, true) { head }
            assertTrue(partial.records.any { it.request == replacement.request })
            val complete = refresh.forTitle(partial, series, staleDetail, true) { if (it == 0) head else tail }
            assertTrue(complete.records.isEmpty())

            val headWithDecline = head.copy(items = declinedPage.items + otherRows.drop(1))
            val beforeTail = refresh.forTitle(receipt, series, staleDetail, true) { headWithDecline }
            assertEquals(pending, beforeTail.records.single().request)
            val replacementTail = tail.copy(items = listOf(replacement))
            val afterTail = refresh.forTitle(beforeTail, series, staleDetail, true) { if (it == 0) headWithDecline else replacementTail }
            assertEquals(setOf(declinedRow, replacement.request), afterTail.records.map { it.request }.toSet())
        }
}
