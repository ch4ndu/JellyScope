// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

enum class DemoSection { Home, Movies, TvShows, Discover }

enum class DemoKind { Movie, Series, Episode, Person, Genre, Studio, Collection, Suggestion }

data class DemoLink(
    val label: String,
    val url: String,
)

data class DemoArtwork(
    val id: String,
    val title: String,
    val imageUrl: String,
    val creditLines: List<String>,
    val creditLinks: List<DemoLink>,
    val sourceUrl: String,
    val rightsUrl: String,
    val license: String,
    val licenseUrl: String,
    val restrictions: String?,
)

data class DemoCard(
    val id: String,
    val kind: DemoKind,
    val title: String,
    val subtitle: String,
    val artwork: DemoArtwork?,
    val artworkLabel: String,
    val favorite: Boolean = false,
    val progress: Double = 0.0,
    val played: Boolean = false,
)

data class DemoShelf(
    val id: String,
    val title: String,
    val cards: List<DemoCard>,
)

data class DemoDetail(
    val card: DemoCard,
    val overview: String,
    val metadata: List<String>,
    val backdrop: DemoArtwork?,
    val backdropLabel: String,
    val shelves: List<DemoShelf>,
    val sourceLinks: List<DemoLink>,
    val canPlay: Boolean,
    val canFavorite: Boolean,
    val libraryMatch: DemoCard?,
    val request: DemoRequestOptions?,
)

data class DemoPage(
    val cards: List<DemoCard>,
    val total: Int,
    val hasMore: Boolean,
)

data class DemoRequestInfo(
    val displayName: String,
    val connection: String,
    val quality: String,
    val movieQuota: String,
    val tvQuota: String,
    val requiresApproval: Boolean,
    val hideAvailableByDefault: Boolean,
    val snapshot: String,
)

data class DemoSeason(
    val number: Int,
    val title: String,
    val episodeCount: Int,
    val countBasis: String?,
    val artwork: DemoArtwork?,
    val artworkLabel: String,
    val eligible: Boolean,
    val status: String,
) {
    val displayTitle: String get() = if (title == "Season $number") title else "Season $number · $title"
}

data class DemoRequestOptions(
    val canRequest: Boolean,
    val quality: String,
    val requiresApproval: Boolean,
    val status: String,
    val seasons: List<DemoSeason>,
)

class DemoRequestReview internal constructor(
    val mediaId: String,
    val title: String,
    val quality: String,
    val seasons: List<DemoSeason>,
    val requiresApproval: Boolean,
)

data class DemoHistoryRow(
    val requestId: Int,
    val card: DemoCard,
    val quality: String,
    val status: String,
    val seasons: List<DemoSeason>,
)

data class DemoRequestReceipt(
    val heading: String,
    val body: String,
    val row: DemoHistoryRow,
)
