// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import com.jellyscope.tv.ui.focus.TvRouteEntryId
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TvPresentationStateKeyTest {
    @Test
    fun overlappingRouteEntriesNeverUseTheSameSaveableStateHolderKey() {
        val outgoingEntries =
            listOf(
                TvRouteRenderKey(TvRoute.Grid.name, TvRouteEntryId(8), gridRow = "Favorites", presentationEpoch = 4),
                TvRouteRenderKey(TvRoute.Collection.name, TvRouteEntryId(8), presentationEpoch = 4),
                TvRouteRenderKey(TvRoute.Library.name, TvRouteEntryId(8), presentationEpoch = 4),
            )

        outgoingEntries.forEach { outgoing ->
            val incoming = outgoing.copy(entryId = TvRouteEntryId(9))
            assertNotEquals(outgoing.presentationStateKey(), incoming.presentationStateKey())
        }
    }

    @Test
    fun theSameBackStackEntryReusesItsPresentationStateKey() {
        val parent = TvRouteSnapshot(TvRoute.Library.name, TvRouteEntryId(8), libraryParentId = "library-id")
        val childId = TvRouteEntryId(9)
        val history = TvRouteHistory().push(parent)
        assertTrue(history.retainsEntry(parent.routeEntryId, childId))

        val popped = assertNotNull(history.pop())
        val renderedParent =
            TvRouteRenderKey(
                route = popped.snapshot.route,
                entryId = popped.snapshot.routeEntryId,
                presentationEpoch = 4,
                library = TvLibraryRoutePayload(popped.snapshot.libraryParentId, null, "Other", null, null),
            )
        assertFalse(popped.history.retainsEntry(childId, renderedParent.entryId))
        assertTrue(popped.history.retainsEntry(parent.routeEntryId, renderedParent.entryId))

        assertEquals(
            parent.presentationStateKey(presentationEpoch = 4),
            renderedParent.presentationStateKey(),
        )
        assertEquals("library-library-id-entry-8-presentation-4", renderedParent.presentationStateKey())
    }
}
