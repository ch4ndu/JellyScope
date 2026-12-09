// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.demo

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import coil3.ImageLoader
import com.jellyscope.core.demo.DemoArtwork
import com.jellyscope.core.demo.DemoDetail
import com.jellyscope.ui.component.DesktopScrollOrientation
import com.jellyscope.ui.component.clearFocusOnEscape
import com.jellyscope.ui.component.desktopScrollInput
import com.jellyscope.ui.component.keepKeyboardOnTap
import com.jellyscope.ui.component.rememberSoftKeyboardDismissal
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_library_search
import com.jellyscope.ui.generated.resources.detail_favorite
import com.jellyscope.ui.generated.resources.detail_unfavorite
import com.jellyscope.ui.generated.resources.download_action_resume
import com.jellyscope.ui.generated.resources.find_empty
import com.jellyscope.ui.generated.resources.home_featured_info
import com.jellyscope.ui.generated.resources.home_featured_play
import com.jellyscope.ui.generated.resources.seerr_open_library
import com.jellyscope.ui.theme.Dimensions
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DemoLibraryPage(
    browser: DemoBrowser,
    loader: ImageLoader,
) {
    val section = browser.tab.section
    val query = browser.libraryQuery
    val shelves =
        remember(browser, section, query, browser.revision) {
            if (section == null) browser.session.search(query) else browser.session.browse(section)
        }
    shelves.firstOrNull { it.id == browser.entry.shelfId }?.let {
        DemoShelfGrid(it, stringResource(browser.tab.label), browser, loader)
        return
    }
    val featured =
        remember(browser, shelves) {
            if (browser.tab ==
                DemoTab.Home
            ) {
                shelves
                    .firstOrNull { it.id == "featured" }
                    ?.cards
                    ?.firstOrNull()
                    ?.let { browser.session.detail(it.id) }
            } else {
                null
            }
        }
    val scroll = browser.entry.scroll
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxWidth().desktopScrollInput(scroll, DesktopScrollOrientation.Vertical),
        contentPadding = PaddingValues(vertical = Dimensions.formSpacing),
        verticalArrangement = Arrangement.spacedBy(Dimensions.homeRowSpacing),
    ) {
        if (section == null) {
            item("search") {
                DemoSearchField(
                    query,
                    { browser.libraryQuery = it },
                    stringResource(Res.string.demo_library_search),
                    Modifier.padding(horizontal = Dimensions.formSpacing).demoFocus(browser, "query"),
                )
            }
            if (query.isNotBlank() && shelves.isEmpty()) {
                item("empty") { Text(stringResource(Res.string.find_empty), Modifier.padding(horizontal = Dimensions.formSpacing)) }
            }
        }
        if (featured != null) item("hero") { DemoHero(featured, browser, loader, featured = true) }
        items(shelves, key = { it.id }) { shelf -> DemoShelfRow(shelf, browser, loader) }
    }
}

@Composable
internal fun DemoSearchField(
    value: String,
    update: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    val dismissKeyboard = rememberSoftKeyboardDismissal()
    OutlinedTextField(
        value = value,
        onValueChange = update,
        label = { Text(label) },
        singleLine = true,
        modifier = modifier.fillMaxWidth().keepKeyboardOnTap().clearFocusOnEscape(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { dismissKeyboard() }),
    )
}

@Composable
internal fun DemoDetailPage(
    browser: DemoBrowser,
    id: String,
    loader: ImageLoader,
) {
    val detail = remember(browser, id, browser.revision) { browser.session.detail(id) } ?: return
    detail.shelves.firstOrNull { it.id == browser.entry.shelfId }?.let {
        DemoShelfGrid(it, detail.card.title, browser, loader)
        return
    }
    val scroll = browser.entry.scroll
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxWidth().desktopScrollInput(scroll, DesktopScrollOrientation.Vertical),
        contentPadding = PaddingValues(vertical = Dimensions.formSpacing),
        verticalArrangement = Arrangement.spacedBy(Dimensions.detailSectionSpacing),
    ) {
        item("hero") { DemoHero(detail, browser, loader, featured = false) }
        detail.request?.let { request ->
            item("options") { DemoRequestControls(detail, request, browser, loader) }
        }
        items(detail.shelves, key = { it.id }) { shelf -> DemoShelfRow(shelf, browser, loader) }
        if (detail.sourceLinks.isNotEmpty()) {
            item("sources") {
                FlowRow(
                    modifier = Modifier.padding(horizontal = Dimensions.formSpacing),
                    horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
                ) {
                    detail.sourceLinks.forEach { link ->
                        DemoExternalLink(link.label, link.url, Modifier.demoFocus(browser, "source/${link.url}"))
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoHero(
    detail: DemoDetail,
    browser: DemoBrowser,
    loader: ImageLoader,
    featured: Boolean,
) {
    val card = detail.card
    val art = detail.backdrop ?: card.artwork
    val label = if (detail.backdrop != null) detail.backdropLabel else card.artworkLabel
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Dimensions.formSpacing)) {
        val image: @Composable (Modifier) -> Unit = { modifier ->
            val poster = card.artwork?.takeIf { !featured && it.id != art?.id }
            if (poster == null) {
                DemoHeroArtwork(art, label, card.title, "hero", browser, loader, modifier)
            } else {
                Row(modifier, horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing)) {
                    DemoHeroArtwork(poster, card.artworkLabel, card.title, "poster", browser, loader, Modifier.weight(1f))
                    DemoHeroArtwork(art, label, card.title, "backdrop", browser, loader, Modifier.weight(2f))
                }
            }
        }
        val content: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing)) {
                DemoHeading(
                    card.title,
                    if (!featured && browser.dpad) Modifier.demoFocus(browser, DETAIL_HEADING).focusable() else Modifier,
                )
                val metadata =
                    (
                        listOf(
                            card.subtitle,
                        ) + detail.metadata.filterNot { it in card.subtitle }
                    ).filter(String::isNotBlank).joinToString(" · ")
                if (metadata.isNotEmpty()) {
                    Text(
                        metadata,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (detail.overview.isNotBlank()) Text(detail.overview, style = MaterialTheme.typography.bodyMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
                    verticalArrangement = Arrangement.spacedBy(Dimensions.labelGlyphSpacing),
                ) {
                    if (featured) {
                        DemoButton(
                            stringResource(Res.string.home_featured_info),
                            { browser.open(card.id) },
                            Modifier.demoFocus(browser, "featured-info"),
                            primary = true,
                        )
                    }
                    if (detail.canPlay) {
                        DemoButton(
                            stringResource(if (card.progress > 0) Res.string.download_action_resume else Res.string.home_featured_play),
                            { browser.play(card.id, card.title) },
                            Modifier.demoFocus(browser, "play"),
                            primary = !featured,
                        )
                    }
                    if (!featured && detail.canFavorite) {
                        DemoButton(
                            stringResource(if (card.favorite) Res.string.detail_unfavorite else Res.string.detail_favorite),
                            { browser.favorite(card.id) },
                            Modifier.demoFocus(browser, "favorite"),
                        )
                    }
                    detail.libraryMatch?.let { match ->
                        DemoButton(
                            stringResource(Res.string.seerr_open_library),
                            { browser.open(match.id) },
                            Modifier.demoFocus(browser, "library-match"),
                        )
                    }
                }
            }
        }
        if (maxWidth >= Dimensions.windowWidthMediumMin) {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimensions.screenPadding), verticalAlignment = Alignment.CenterVertically) {
                image(Modifier.weight(0.4f))
                content(Modifier.weight(0.6f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing)) {
                image(Modifier.fillMaxWidth())
                content(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun DemoHeroArtwork(
    art: DemoArtwork?,
    label: String,
    title: String,
    token: String,
    browser: DemoBrowser,
    loader: ImageLoader,
    modifier: Modifier,
) {
    Column(modifier) {
        DemoImage(art, label, title, loader, Modifier.fillMaxWidth().height(Dimensions.libraryCardWidth))
        DemoCredit(art, label, browser, token)
    }
}
