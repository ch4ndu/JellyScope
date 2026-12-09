// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import coil3.ImageLoader
import com.jellyscope.core.demo.DemoDetail
import com.jellyscope.core.demo.DemoRequestOptions
import com.jellyscope.core.demo.DemoSeason
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.ui.adaptive.tileScaled
import com.jellyscope.ui.component.DesktopScrollOrientation
import com.jellyscope.ui.component.desktopScrollInput
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_history_count
import com.jellyscope.ui.generated.resources.demo_request_count
import com.jellyscope.ui.generated.resources.demo_request_quality
import com.jellyscope.ui.generated.resources.demo_request_quota
import com.jellyscope.ui.generated.resources.demo_select_season
import com.jellyscope.ui.generated.resources.seerr_choose_season
import com.jellyscope.ui.generated.resources.seerr_empty
import com.jellyscope.ui.generated.resources.seerr_episode_count
import com.jellyscope.ui.generated.resources.seerr_hide_available
import com.jellyscope.ui.generated.resources.seerr_load_more
import com.jellyscope.ui.generated.resources.seerr_movies
import com.jellyscope.ui.generated.resources.seerr_refresh
import com.jellyscope.ui.generated.resources.seerr_request
import com.jellyscope.ui.generated.resources.seerr_search
import com.jellyscope.ui.generated.resources.seerr_search_prompt
import com.jellyscope.ui.generated.resources.seerr_seasons
import com.jellyscope.ui.generated.resources.seerr_selection_marker
import com.jellyscope.ui.generated.resources.seerr_trending
import com.jellyscope.ui.generated.resources.seerr_tv
import com.jellyscope.ui.theme.Dimensions
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DemoRequestsPage(
    browser: DemoBrowser,
    loader: ImageLoader,
) {
    val info = browser.session.requestInfo
    val tab = browser.requestTab
    val category = if (tab == RequestTab.Search) SeerrCatalog.Search else browser.discoverCategory
    val history = remember(browser, browser.revision) { browser.session.history() }
    val pages = browser.requestPages[category] ?: 1
    val page =
        remember(browser, category, browser.requestQuery, browser.hideAvailable, pages, browser.revision) {
            browser.session.requestPage(category, browser.requestQuery, browser.hideAvailable, pages)
        }
    val scroll = browser.entry.grid(if (tab == RequestTab.History) "history" else category.name)
    var firstNewCard by remember(tab, category) { mutableStateOf<Int?>(null) }
    LaunchedEffect(firstNewCard, page.cards.size) {
        val index = firstNewCard ?: return@LaunchedEffect
        val card = page.cards.getOrNull(index) ?: return@LaunchedEffect
        scroll.requestScrollToItem(index + 1)
        if (browser.dpad) browser.entry.pendingFocus = "${category.name}/${card.id}"
        firstNewCard = null
    }
    Column {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Dimensions.formSpacing),
            horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
        ) {
            RequestTab.entries.forEach { destination ->
                val title =
                    if (destination ==
                        RequestTab.History
                    ) {
                        stringResource(Res.string.demo_history_count, history.size)
                    } else {
                        stringResource(destination.label)
                    }
                DemoChoice(
                    title,
                    destination == tab,
                    { browser.requestTab = destination },
                    Modifier.demoFocus(browser, "request-tab/${destination.name}"),
                )
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(Dimensions.posterCardWidth.tileScaled()),
            state = scroll,
            modifier = Modifier.fillMaxWidth().desktopScrollInput(scroll, DesktopScrollOrientation.Vertical),
            contentPadding = PaddingValues(Dimensions.formSpacing),
            horizontalArrangement = Arrangement.spacedBy(Dimensions.cardSpacing),
            verticalArrangement = Arrangement.spacedBy(Dimensions.formSpacing),
        ) {
            item("filters", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing)) {
                    Text(
                        listOf(info.displayName, info.connection, info.snapshot).joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (tab == RequestTab.Search) {
                        DemoSearchField(
                            browser.requestQuery,
                            {
                                browser.requestQuery = it
                                browser.requestPages[SeerrCatalog.Search] = 1
                            },
                            stringResource(Res.string.seerr_search),
                            Modifier.demoFocus(browser, "requests-query"),
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing)) {
                        if (tab == RequestTab.Discover) {
                            val categories =
                                listOf(
                                    SeerrCatalog.Trending to Res.string.seerr_trending,
                                    SeerrCatalog.Movies to Res.string.seerr_movies,
                                    SeerrCatalog.Tv to Res.string.seerr_tv,
                                )
                            categories.forEach { (value, label) ->
                                DemoChoice(
                                    stringResource(label),
                                    value == category,
                                    { browser.discoverCategory = value },
                                    Modifier.demoFocus(browser, "category/${value.name}"),
                                )
                            }
                            DemoChoice(
                                stringResource(Res.string.seerr_hide_available),
                                browser.hideAvailable,
                                {
                                    browser.hideAvailable = !browser.hideAvailable
                                    listOf(SeerrCatalog.Trending, SeerrCatalog.Movies, SeerrCatalog.Tv).forEach {
                                        browser.requestPages.remove(it)
                                    }
                                },
                                Modifier.demoFocus(browser, "hide-available"),
                            )
                        }
                        DemoButton(stringResource(Res.string.seerr_refresh), browser::refresh, Modifier.demoFocus(browser, "refresh"))
                    }
                    if (tab != RequestTab.History) {
                        val label =
                            when {
                                tab == RequestTab.Search && browser.requestQuery.isBlank() -> stringResource(Res.string.seerr_search_prompt)
                                page.total == 0 -> stringResource(Res.string.seerr_empty)
                                else -> stringResource(Res.string.demo_request_count, page.cards.size, page.total)
                            }
                        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (tab == RequestTab.History) {
                items(history, key = { it.requestId }) { row ->
                    Column {
                        Text(
                            listOf(row.status, row.quality).joinToString(" · "),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (row.seasons.isNotEmpty()) {
                            Text(
                                row.seasons.joinToString { it.displayTitle },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        DemoTile(row.card, "history/${row.requestId}", browser, loader)
                    }
                }
            } else {
                items(page.cards, key = { it.id }) { card -> DemoTile(card, "${category.name}/${card.id}", browser, loader) }
                if (page.hasMore) {
                    item("load", span = { GridItemSpan(maxLineSpan) }) {
                        DemoButton(
                            stringResource(Res.string.seerr_load_more),
                            {
                                firstNewCard = page.cards.size
                                browser.requestPages[category] = pages + 1
                            },
                            Modifier.demoFocus(browser, "load-more"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoChoice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(text) }, modifier = modifier)
}

@Composable
internal fun DemoRequestControls(
    detail: DemoDetail,
    options: DemoRequestOptions,
    browser: DemoBrowser,
    loader: ImageLoader,
) {
    val entry = browser.entry
    val eligibleSelection = entry.selectedSeasons.filter { number -> options.seasons.any { it.eligible && it.number == number } }
    LaunchedEffect(options.seasons) {
        if (eligibleSelection != entry.selectedSeasons) entry.selectedSeasons = eligibleSelection
    }
    Column(verticalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing)) {
        Column(
            Modifier.padding(horizontal = Dimensions.formSpacing),
            verticalArrangement = Arrangement.spacedBy(Dimensions.labelGlyphSpacing),
        ) {
            DemoHeading(stringResource(Res.string.demo_request_quality, options.quality))
            Text(options.status, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val info = browser.session.requestInfo
            Text(stringResource(Res.string.demo_request_quota, info.movieQuota, info.tvQuota), style = MaterialTheme.typography.bodySmall)
            if (options.seasons.isNotEmpty()) DemoHeading(stringResource(Res.string.seerr_seasons))
        }
        if (options.seasons.isNotEmpty()) {
            val scroll = entry.row("request-seasons")
            LazyRow(
                state = scroll,
                modifier = Modifier.fillMaxWidth().desktopScrollInput(scroll, DesktopScrollOrientation.Horizontal),
                contentPadding = PaddingValues(horizontal = Dimensions.formSpacing),
                horizontalArrangement = Arrangement.spacedBy(Dimensions.cardSpacing),
            ) {
                items(options.seasons, key = { it.number }) { season -> DemoSeasonTile(season, browser, loader) }
            }
        }
        if (options.canRequest) {
            val ready = options.seasons.isEmpty() || eligibleSelection.isNotEmpty()
            Column(Modifier.padding(horizontal = Dimensions.formSpacing)) {
                if (!ready) Text(stringResource(Res.string.seerr_choose_season), style = MaterialTheme.typography.bodySmall)
                DemoButton(
                    stringResource(Res.string.seerr_request),
                    { browser.review(detail.card.id) },
                    Modifier.demoFocus(browser, "request-review"),
                    primary = true,
                    enabled = ready,
                )
            }
        }
    }
}

@Composable
private fun DemoSeasonTile(
    season: DemoSeason,
    browser: DemoBrowser,
    loader: ImageLoader,
) {
    val entry = browser.entry
    val token = "season/${season.number}"
    val selected = season.eligible && season.number in entry.selectedSeasons
    Column(
        Modifier.width(Dimensions.seerrSeasonWidth.tileScaled()),
        verticalArrangement = Arrangement.spacedBy(Dimensions.labelGlyphSpacing),
    ) {
        season.artwork?.let {
            DemoImage(
                it,
                season.artworkLabel,
                season.displayTitle,
                loader,
                Modifier.fillMaxWidth().aspectRatio(Dimensions.detailBackdropAspectRatio),
            )
            DemoCredit(it, season.artworkLabel, browser, token)
        }
        Text(season.displayTitle, style = MaterialTheme.typography.titleMedium)
        Text(season.status, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(stringResource(Res.string.seerr_episode_count, season.episodeCount), style = MaterialTheme.typography.bodySmall)
        season.countBasis?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        FilterChip(
            selected = selected,
            onClick = {
                entry.selectedSeasons =
                    if (selected) entry.selectedSeasons - season.number else (entry.selectedSeasons + season.number).sorted()
            },
            label = {
                Text(
                    if (selected) {
                        stringResource(Res.string.seerr_selection_marker)
                    } else {
                        stringResource(Res.string.demo_select_season, season.number)
                    },
                )
            },
            enabled = season.eligible,
            modifier = Modifier.demoFocus(browser, token),
        )
    }
}
