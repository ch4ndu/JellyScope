// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.data.repository.MediaRepository
import com.jellyscope.core.data.repository.SeerrRepository
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.ReentrantLock
import kotlinx.atomicfu.locks.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One guest visit. Create from the bundled resource and discard when leaving the demo. */
class DemoSession private constructor(
    private val catalog: DemoCatalog,
) {
    companion object {
        private val nextVisit = atomic(0L)

        /** A malformed or incomplete resource is a recoverable load failure on either platform. */
        fun open(json: String): DemoSession? = runCatching { DemoSession(DemoCatalog(json)) }.getOrNull()
    }

    private val lock = ReentrantLock()
    private val favorites = MutableStateFlow(catalog.initialFavorites.toSet())
    private val requests = DemoRequests(catalog)
    private val active = MutableStateFlow(true)
    private val visitId = nextVisit.incrementAndGet()
    private val artworkByUrl = catalog.artwork.values.associateBy { it.imageUrl }
    private val library = DemoLibrary(catalog)

    val requestInfo: DemoRequestInfo get() = catalog.requestInfo
    val isOpen = active.asStateFlow()
    val favoriteIds = favorites.asStateFlow()

    /** Catalog addition order, newest first. The shuffled Home shelf has a separate display order. */
    val addedOrder: Map<String, Int> get() = catalog.addedOrder

    /** Render input for this visit only. The non-HTTP origin identifies unresolved catalog images. */
    val presentationSession =
        Session(
            serverUrl = "${DEMO_ORIGIN}visit-$visitId",
            serverId = "demo-$visitId",
            serverName = requestInfo.connection,
            userId = "guest",
            userName = requestInfo.displayName,
            accessToken = "",
            deviceId = "",
        )
    val seerrOwner = SeerrOwner(presentationSession.accountIdentity(), visitId)
    val media: MediaRepository = DemoMediaRepository(this, catalog, library)
    val seerr: SeerrRepository = DemoSeerrRepository(this, catalog)
    val browsePreferences = DemoBrowsePreferences()

    /** Resolves a launcher detail preview only for a movie, series or episode in this visit's library. */
    fun previewItem(id: String?): MediaItem? = whileOpen { id?.let(::libraryItem) }

    /** Returns regular media from the visit's Featured shelf in its original display order. */
    fun featuredItems(limit: Int): List<MediaItem> =
        whileOpen {
            val entries =
                catalog.sections
                    .getValue(DemoSection.Home)
                    .firstOrNull { it.id == "featured" }
                    ?.entries
                    .orEmpty()
            entries
                .asSequence()
                .mapNotNull { libraryItem(it.id) }
                .take(limit.coerceAtLeast(0))
                .toList()
        }.orEmpty()

    private fun libraryItem(id: String): MediaItem? =
        if (catalog.entries[id]?.canPlay == true) library.detail(id, favorites.value).item else null

    /** Accepts a catalog art ID, its exact public URL, or this visit's ordinary image-builder output. */
    fun artwork(reference: String?): DemoArtwork? {
        if (reference == null || !active.value) return null
        val art =
            when {
                reference.startsWith("${presentationSession.serverUrl}/Items/") -> {
                    val path = reference.removePrefix("${presentationSession.serverUrl}/Items/").substringBefore('?')
                    val tag = reference.substringAfter("?tag=", "").substringBefore('&')
                    library
                        .artwork(path.substringBefore("/Images/"), path.substringAfter("/Images/", ""))
                        ?.takeIf { tag.isEmpty() || it.id == tag }
                }
                else -> catalog.artwork[reference] ?: artworkByUrl[reference]
            }
        return art?.takeIf { GUEST_IMAGE_URL.matches(it.imageUrl) }
    }

    /** Revokes pending confirmations and publication rights before a shell releases the visit. */
    fun close() {
        lock.withLock {
            active.value = false
            requests.reset()
        }
    }

    internal fun <T> whileOpen(block: () -> T): T? = lock.withLock { if (active.value) block() else null }

    fun browse(section: DemoSection): List<DemoShelf> =
        lock.withLock {
            catalog.sections.getValue(section).map {
                if (section == DemoSection.Home && it.id == "favorites") {
                    DemoShelf(it.id, it.title, favorites.value.map { id -> card(id) })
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
            setFavorite(id, id !in favorites.value)
        }
    }

    internal fun setFavorite(
        id: String,
        favorite: Boolean,
    ): Boolean =
        lock.withLock {
            if (!active.value || catalog.entries[id]?.canFavorite != true) return@withLock false
            favorites.value = if (favorite) favorites.value + id else favorites.value - id
            true
        }

    fun playbackMessage(id: String): String? = if (catalog.entries[id]?.canPlay == true) "Playback is unavailable in this demo" else null

    /** Returns the first [page] catalog pages. Search includes library matches. */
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

    internal fun requestOptions(entry: CatalogEntry) = lock.withLock { requests.options(entry) }

    fun reviewRequest(
        id: String,
        seasonNumbers: List<Int>,
    ): DemoRequestReview? = whileOpen { requests.review(id, seasonNumbers) }

    fun cancelReview(review: DemoRequestReview) {
        lock.withLock { requests.cancel(review) }
    }

    /** Only a successful first confirmation returns an acknowledgement to present. */
    fun confirm(review: DemoRequestReview): DemoRequestReceipt? = whileOpen { requests.confirm(review) }

    fun reset() {
        lock.withLock {
            favorites.value = catalog.initialFavorites.toSet()
            requests.reset()
        }
    }

    private fun card(
        id: String,
        subtitle: String? = null,
    ): DemoCard {
        val original = catalog.entries.getValue(id).card
        val favorite = id in favorites.value
        if (subtitle == null && favorite == original.favorite) return original
        return original.copy(subtitle = subtitle ?: original.subtitle, favorite = favorite)
    }

    private fun shelf(row: CatalogShelf): DemoShelf = DemoShelf(row.id, row.title, row.entries.map { card(it.id, it.subtitle) })
}

private val GUEST_IMAGE_URL = Regex("https://image\\.tmdb\\.org/t/p/(w[0-9]+|original)/[A-Za-z0-9._-]+\\.(jpg|jpeg|png|webp)")

private const val DEMO_ORIGIN = "jellyscope-demo://"

/** A renderer-only session cannot construct an authenticated request, including outside composition during prefetch. */
val Session.isDemoPresentation: Boolean get() = serverUrl.startsWith(DEMO_ORIGIN)
