// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.domain.model.SeerrRequestStatus

/** The owning session serializes review, revalidation, insertion and reset under one lock. */
internal class DemoRequests(
    private val catalog: DemoCatalog,
) {
    private val info = catalog.requestInfo
    private val reviews = mutableMapOf<DemoRequestReview, List<Int>>()
    private var rows = catalog.initialRequests

    fun history(): List<DemoHistoryRow> = rows.toList()

    fun options(entry: CatalogEntry): DemoRequestOptions? {
        val initialSeasons = entry.requestSeasons ?: return null
        val active =
            rows.filter {
                it.card.id == entry.card.id &&
                    it.quality == info.quality &&
                    it.status != SeerrRequestStatus.Declined.name &&
                    it.status != SeerrRequestStatus.Completed.name
            }
        val seasons =
            initialSeasons.map { season ->
                val existing = active.firstOrNull { row -> row.seasons.any { it.number == season.number } }
                if (existing == null || !season.eligible) season else season.copy(eligible = false, status = existing.status)
            }
        val movie = entry.card.kind == DemoKind.Movie
        val canRequest = !entry.available && if (movie) active.isEmpty() else seasons.any { it.eligible }
        val status =
            when {
                entry.available -> "Available in library"
                active.isEmpty() -> "Missing"
                !movie && canRequest -> "Partially requested"
                else -> active.first().status
            }
        return DemoRequestOptions(canRequest, info.quality, info.requiresApproval, status, seasons)
    }

    fun review(
        id: String,
        seasonNumbers: List<Int>,
    ): DemoRequestReview? {
        val entry = catalog.entries[id] ?: return null
        val seasons = selection(entry, seasonNumbers) ?: return null
        val review = DemoRequestReview(id, entry.card.title, info.quality, seasons, info.requiresApproval)
        reviews[review] = seasons.map { it.number }
        return review
    }

    fun cancel(review: DemoRequestReview) {
        reviews.remove(review)
    }

    fun confirm(review: DemoRequestReview): DemoRequestReceipt? {
        val numbers = reviews.remove(review) ?: return null
        val entry = catalog.entries.getValue(review.mediaId)
        val seasons = selection(entry, numbers) ?: return null
        val row =
            DemoHistoryRow(
                requestId = (rows.firstOrNull()?.requestId ?: 0) + 1,
                card = entry.card,
                quality = info.quality,
                status = SeerrRequestStatus.Pending.name,
                seasons = seasons,
            )
        rows = listOf(row) + rows
        return DemoRequestReceipt(catalog.submitHeading, catalog.submitBody, row)
    }

    fun reset() {
        reviews.clear()
        rows = catalog.initialRequests
    }

    private fun selection(
        entry: CatalogEntry,
        numbers: List<Int>,
    ): List<DemoSeason>? {
        val options = options(entry) ?: return null
        if (!options.canRequest) return null
        if (entry.card.kind == DemoKind.Movie) return if (numbers.isEmpty()) emptyList() else null
        if (numbers.isEmpty()) return null
        val seasons = options.seasons.filter { it.eligible && it.number in numbers }
        return seasons.takeIf { it.size == numbers.size }
    }
}
