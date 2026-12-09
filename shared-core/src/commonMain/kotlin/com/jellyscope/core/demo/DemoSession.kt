// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.domain.model.SeerrCatalog
import kotlinx.atomicfu.locks.ReentrantLock
import kotlinx.atomicfu.locks.withLock

/** One guest visit. Create from the bundled resource and discard when leaving the demo. */
class DemoSession private constructor(
    private val catalog: DemoCatalog,
) {
    companion object {
        /** A malformed or incomplete resource is a recoverable load failure on either platform. */
        fun open(json: String): DemoSession? = runCatching { DemoSession(DemoCatalog(json)) }.getOrNull()
    }

    private val lock = ReentrantLock()
    private val favorites = catalog.initialFavorites.toMutableSet()
    private val requests = DemoRequests(catalog)

    val requestInfo: DemoRequestInfo get() = catalog.requestInfo

    fun browse(section: DemoSection): List<DemoShelf> =
        lock.withLock {
            catalog.sections.getValue(section).map {
                if (section == DemoSection.Home && it.id == "favorites") {
                    DemoShelf(it.id, it.title, favorites.map { id -> card(id) })
                } else {
                    shelf(it)
                }
            }
        }

    /** Blank queries return no shelves. All returned cards open through detail(id). */
    fun search(query: String): List<DemoShelf> =
        lock.withLock {
            val term = query.demoSearchKey()
            if (term.isEmpty()) return@withLock emptyList()
            catalog.searchShelves.mapNotNull { group ->
                val matches = group.entries.filter { term in catalog.entries.getValue(it.id).searchKey }
                if (matches.isEmpty()) null else shelf(group.copy(entries = matches))
            }
        }

    fun detail(id: String): DemoDetail? =
        lock.withLock {
            val entry = catalog.entries[id] ?: return@withLock null
            DemoDetail(
                card = card(id),
                overview = entry.overview,
                metadata = entry.metadata,
                backdrop = entry.backdrop,
                backdropLabel = entry.backdropLabel,
                shelves = entry.shelves.map(::shelf),
                sourceLinks = entry.sourceLinks,
                canPlay = entry.canPlay,
                canFavorite = entry.canFavorite,
                libraryMatch = entry.libraryId?.let { card(it) },
                request = requests.options(entry),
            )
        }

    fun toggleFavorite(id: String) {
        lock.withLock {
            if (catalog.entries[id]?.canFavorite == true && !favorites.remove(id)) favorites.add(id)
        }
    }

    fun playbackMessage(id: String): String? = if (catalog.entries[id]?.canPlay == true) "Playback is unavailable in this demo" else null

    /** Returns the first [page] six-card pages. Search always includes library matches. */
    fun requestPage(
        category: SeerrCatalog,
        query: String,
        hideAvailable: Boolean,
        page: Int,
    ): DemoPage {
        val ids = catalog.requestOrder.getValue(category)
        val term = query.demoSearchKey()
        val matches =
            when (category) {
                SeerrCatalog.Search -> ids.filter { term.isNotEmpty() && term in catalog.entries.getValue(it).searchKey }
                else -> if (hideAvailable) ids.filterNot { catalog.entries.getValue(it).available } else ids
            }
        val limit = page.coerceIn(1, matches.size.coerceAtLeast(1)) * catalog.pageSize
        return DemoPage(matches.take(limit).map { catalog.entries.getValue(it).card }, matches.size, matches.size > limit)
    }

    fun history(): List<DemoHistoryRow> = lock.withLock { requests.history() }

    fun reviewRequest(
        id: String,
        seasonNumbers: List<Int>,
    ): DemoRequestReview? = lock.withLock { requests.review(id, seasonNumbers) }

    fun cancelReview(review: DemoRequestReview) {
        lock.withLock { requests.cancel(review) }
    }

    /** Only a successful first confirmation returns an acknowledgement to present. */
    fun confirm(review: DemoRequestReview): DemoRequestReceipt? = lock.withLock { requests.confirm(review) }

    fun reset() {
        lock.withLock {
            favorites.clear()
            favorites.addAll(catalog.initialFavorites)
            requests.reset()
        }
    }

    private fun card(
        id: String,
        subtitle: String? = null,
    ): DemoCard {
        val original = catalog.entries.getValue(id).card
        val favorite = id in favorites
        if (subtitle == null && favorite == original.favorite) return original
        return original.copy(subtitle = subtitle ?: original.subtitle, favorite = favorite)
    }

    private fun shelf(row: CatalogShelf): DemoShelf = DemoShelf(row.id, row.title, row.entries.map { card(it.id, it.subtitle) })
}
