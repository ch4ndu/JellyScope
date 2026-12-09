// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.demo

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jellyscope.core.demo.DemoArtwork
import com.jellyscope.core.demo.DemoRequestReceipt
import com.jellyscope.core.demo.DemoRequestReview
import com.jellyscope.core.demo.DemoSection
import com.jellyscope.core.demo.DemoSession
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.nav_discover
import com.jellyscope.ui.generated.resources.nav_find
import com.jellyscope.ui.generated.resources.nav_home
import com.jellyscope.ui.generated.resources.nav_requests
import com.jellyscope.ui.generated.resources.seerr_discover
import com.jellyscope.ui.generated.resources.seerr_movies
import com.jellyscope.ui.generated.resources.seerr_my_requests
import com.jellyscope.ui.generated.resources.seerr_tv
import org.jetbrains.compose.resources.StringResource

internal enum class DemoTab(
    val label: StringResource,
    val section: DemoSection? = null,
) {
    Home(Res.string.nav_home, DemoSection.Home),
    Movies(Res.string.seerr_movies, DemoSection.Movies),
    Tv(Res.string.seerr_tv, DemoSection.TvShows),
    Discover(Res.string.nav_discover, DemoSection.Discover),
    Search(Res.string.nav_find),
    Requests(Res.string.nav_requests),
}

internal enum class RequestTab(
    val label: StringResource,
) {
    Discover(Res.string.seerr_discover),
    Search(Res.string.nav_find),
    History(Res.string.seerr_my_requests),
}

/** Scroll and focus belong to the specific visit to this page, including duplicate titles in a path. */
internal class DemoEntry(
    val id: String? = null,
    val shelfId: String? = null,
) {
    val nested: Boolean get() = id != null || shelfId != null
    val scroll = LazyListState()
    private val rows = mutableMapOf<String, LazyListState>()
    private val grids = mutableMapOf<String, LazyGridState>()
    var lastFocus: String? = null
    var pendingFocus by mutableStateOf<String?>(null)
    var selectedSeasons by mutableStateOf(emptyList<Int>())

    fun row(key: String): LazyListState = rows.getOrPut(key) { LazyListState() }

    fun grid(key: String): LazyGridState = grids.getOrPut(key) { LazyGridState() }
}

internal sealed interface DemoDialog {
    data class Credits(
        val art: DemoArtwork,
        val label: String,
    ) : DemoDialog

    data class Playback(
        val title: String,
        val message: String,
    ) : DemoDialog

    data class Review(
        val ticket: DemoRequestReview,
    ) : DemoDialog

    data class Saved(
        val receipt: DemoRequestReceipt,
    ) : DemoDialog
}

/** Only presentation state is held here. The guest session owns media, eligibility and request writes. */
internal class DemoBrowser(
    val session: DemoSession,
    val dpad: Boolean,
    previewTitleId: String? = null,
) {
    val isDetailPreview = previewTitleId != null
    var tab by mutableStateOf(DemoTab.Home)
        private set
    private val stacks = mutableMapOf(DemoTab.Home to mutableStateListOf(DemoEntry(previewTitleId)))
    val entry: DemoEntry get() = stacks.getValue(tab).last()
    var dialog by mutableStateOf<DemoDialog?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set
    var libraryQuery by mutableStateOf("")
    var requestTab by mutableStateOf(RequestTab.Discover)
    var discoverCategory by mutableStateOf(SeerrCatalog.Trending)
    var requestQuery by mutableStateOf("")
    var hideAvailable by mutableStateOf(session.requestInfo.hideAvailableByDefault)
    val requestPages = mutableStateMapOf<SeerrCatalog, Int>()

    fun selectTab(next: DemoTab) {
        if (isDetailPreview) return
        val stack = stacks.getOrPut(next) { mutableStateListOf(DemoEntry()) }
        if (next == tab) {
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
        }
        tab = next
        if (dpad) entry.lastFocus = next.name
    }

    fun open(id: String) {
        if (entry.id != id || entry.shelfId != null) stacks.getValue(tab).add(DemoEntry(id))
    }

    fun openShelf(shelfId: String) {
        if (entry.shelfId != shelfId) stacks.getValue(tab).add(DemoEntry(entry.id, shelfId))
    }

    fun back(onExit: () -> Unit) {
        val stack = stacks.getValue(tab)
        if (dialog != null) {
            dismiss()
        } else if (stack.size > 1) {
            stack.removeAt(stack.lastIndex)
        } else {
            onExit()
        }
    }

    fun favorite(id: String) {
        session.toggleFavorite(id)
        refresh()
    }

    fun refresh() {
        revision++
    }

    fun credits(
        art: DemoArtwork,
        label: String,
    ) {
        dialog = DemoDialog.Credits(art, label)
    }

    fun play(
        id: String,
        title: String,
    ) {
        session.playbackMessage(id)?.let { dialog = DemoDialog.Playback(title, it) }
    }

    fun review(id: String) {
        if (dialog != null) return
        val ticket = session.reviewRequest(id, entry.selectedSeasons)
        if (ticket == null) refresh() else dialog = DemoDialog.Review(ticket)
    }

    fun confirm(review: DemoDialog.Review) {
        if (dialog !== review) return
        val receipt = session.confirm(review.ticket)
        val eligible =
            session
                .detail(review.ticket.mediaId)
                ?.request
                ?.seasons
                .orEmpty()
                .filter { it.eligible }
        entry.selectedSeasons = entry.selectedSeasons.filter { number -> eligible.any { it.number == number } }
        refresh()
        dialog = receipt?.let { DemoDialog.Saved(it) }
        if (receipt == null) focusDetailHeading()
    }

    fun dismiss() {
        val closing = dialog ?: return
        if (closing is DemoDialog.Review) session.cancelReview(closing.ticket)
        dialog = null
        if (closing is DemoDialog.Saved) {
            focusDetailHeading()
        } else if (dpad) {
            entry.pendingFocus = entry.lastFocus
        }
    }

    private fun focusDetailHeading() {
        if (dpad) {
            entry.scroll.requestScrollToItem(0)
            entry.pendingFocus = DETAIL_HEADING
        }
    }
}

internal const val DETAIL_HEADING = "detail-heading"
