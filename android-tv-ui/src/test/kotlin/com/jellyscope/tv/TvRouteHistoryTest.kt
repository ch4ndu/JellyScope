// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import com.jellyscope.tv.ui.focus.TvRouteEntryId
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.ObjectStreamClass
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TvRouteHistoryTest {
    @Test
    fun nestedDetailPersonHistoryPopsInExactReverseOrder() {
        val home = TvRouteSnapshot(route = TvRoute.Home.name)
        val detailA = TvRouteSnapshot(route = TvRoute.Detail.name, detailItemId = "detail-a")
        val personX = TvRouteSnapshot(route = TvRoute.Person.name, personItemId = "person-x")
        val history =
            TvRouteHistory()
                .push(home)
                .push(detailA)
                .push(personX)

        val personPop = assertNotNull(history.pop())
        assertEquals(personX, personPop.snapshot)
        val detailPop = assertNotNull(personPop.history.pop())
        assertEquals(detailA, detailPop.snapshot)
        val homePop = assertNotNull(detailPop.history.pop())
        assertEquals(home, homePop.snapshot)
        assertEquals(null, homePop.history.pop())
    }

    @Test
    fun routePayloadSurvivesSaveAndRestore() {
        val expected =
            TvRouteHistory(
                entries =
                    listOf(
                        TvRouteSnapshot(
                            route = TvRoute.Series.name,
                            seriesItemId = "series-1",
                            seasonItemId = "season-2",
                        ),
                        TvRouteSnapshot(
                            route = TvRoute.Collection.name,
                            collectionItemId = "collection-3",
                            focusPath =
                                com.jellyscope.tv.ui.focus.TvFocusPath(
                                    scopes = listOf("collection", "grid"),
                                    targetKind = com.jellyscope.tv.ui.focus.TvFocusTargetKind.Item,
                                    targetKey = "item:collection-item-3",
                                    fallbackIndex = 3,
                                ),
                        ),
                        TvRouteSnapshot(
                            route = TvRoute.Player.name,
                            playerItemId = "episode-3",
                            playerMediaSourceId = "source-4",
                            playerInitialAudioStreamIndex = 5,
                            playerInitialSubtitleStreamIndex = 6,
                            playerInitialSubtitleAssetId = "local-asset-7",
                            playerStartTicks = 7L,
                            playerRouteKey = 8,
                            playerOfflineDownloadId = "download-9",
                            playerOfflineRestartFromBeginning = true,
                        ),
                    ),
            )
        val bytes =
            ByteArrayOutputStream().use { output ->
                ObjectOutputStream(output).use { stream -> stream.writeObject(expected) }
                output.toByteArray()
            }

        val restored =
            ObjectInputStream(ByteArrayInputStream(bytes)).use { stream ->
                stream.readObject() as TvRouteHistory
            }

        assertEquals(expected, restored)
        val snapshotDescriptor = ObjectStreamClass.lookup(TvRouteSnapshot::class.java)
        assertEquals(3310704469416780909L, snapshotDescriptor.serialVersionUID)
        assertEquals(null, snapshotDescriptor.getField("playerQueueIds"))
        assertEquals(-7368125634806129770L, ObjectStreamClass.lookup(TvRouteHistory::class.java).serialVersionUID)
    }

    @Test
    fun seriesViewModelIsRetainedOnlyWhileSeriesFlowIsCurrentOrInHistory() {
        val seriesHistory =
            TvRouteHistory().push(
                TvRouteSnapshot(
                    route = TvRoute.Series.name,
                    seriesItemId = "series-1",
                ),
            )

        assertEquals(setOf("series-2"), retainedSeriesIds(TvRoute.Season.name, "series-2", TvRouteHistory()))
        assertEquals(setOf("series-1"), retainedSeriesIds(TvRoute.Detail.name, "series-2", seriesHistory))
        assertEquals(emptySet<String>(), retainedSeriesIds(TvRoute.Home.name, "series-2", TvRouteHistory()))
    }

    @Test
    fun topLevelResetClearsNestedHistory() {
        val homeId = TvRouteEntryId(1)
        val detailId = TvRouteEntryId(2)
        val activeId = TvRouteEntryId(3)
        val nestedHistory =
            TvRouteHistory()
                .push(TvRouteSnapshot(route = TvRoute.Home.name, routeEntryId = homeId))
                .push(TvRouteSnapshot(route = TvRoute.Detail.name, routeEntryId = detailId, detailItemId = "detail-1"))

        val cleared = nestedHistory.clear()
        assertEquals(emptyList(), cleared.entries)
        assertFalse(cleared.retainsEntry(homeId, activeId))
        assertFalse(cleared.retainsEntry(detailId, activeId))
        assertTrue(cleared.retainsEntry(activeId, activeId))
        assertFalse(cleared.retainsEntry(activeId, TvRouteEntryId(4)))
    }

    @Test
    fun retainedDetailEntriesIncludeActiveAndHistoricalDetailsOnly() {
        val activeId = TvRouteEntryId(4)
        val history =
            TvRouteHistory(
                entries =
                    listOf(
                        TvRouteSnapshot(route = TvRoute.Home.name, routeEntryId = TvRouteEntryId(1)),
                        TvRouteSnapshot(route = TvRoute.Detail.name, routeEntryId = TvRouteEntryId(2), detailItemId = "parent"),
                        TvRouteSnapshot(route = TvRoute.Person.name, routeEntryId = TvRouteEntryId(3)),
                    ),
            )

        assertEquals(
            setOf(TvRouteEntryId(2), activeId),
            retainedDetailEntryIds(TvRoute.Detail.name, activeId, history),
        )
        assertEquals(
            setOf(TvRouteEntryId(2)),
            retainedDetailEntryIds(TvRoute.Player.name, activeId, history),
        )
    }

    @Test
    fun detailRenderKeyCapturesItemPayload() {
        val parent = TvRouteRenderKey(TvRoute.Detail.name, TvRouteEntryId(7), detailItemId = "parent")
        val child = TvRouteRenderKey(TvRoute.Detail.name, TvRouteEntryId(8), detailItemId = "child")

        assertEquals("parent", parent.detailItemId)
        assertEquals("child", child.detailItemId)
        assertFalse(parent == child)
    }

    @Test
    fun seriesSeasonRenderKeyCapturesPayloadAndSeasonTabDoesNotChangeContentIdentity() {
        val a =
            TvRouteRenderKey(
                TvRoute.Season.name,
                TvRouteEntryId(3),
                seriesItemId = "series-1",
                seasonItemId = "s1",
            )
        val tabSwitch = a.copy(seasonItemId = "s2")
        val otherSeries = a.copy(entryId = TvRouteEntryId(4), seriesItemId = "series-2")

        assertNotEquals(a, tabSwitch)
        assertEquals(a.contentIdentity(), tabSwitch.contentIdentity())
        assertNotEquals(a.contentIdentity(), otherSeries.contentIdentity())
        assertNotEquals(a.contentIdentity(), a.copy(route = TvRoute.Series.name).contentIdentity())
    }
}
