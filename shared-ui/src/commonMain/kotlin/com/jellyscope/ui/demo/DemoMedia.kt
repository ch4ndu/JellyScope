// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jellyscope.core.demo.DemoArtwork
import com.jellyscope.core.demo.DemoCard
import com.jellyscope.core.demo.DemoKind
import com.jellyscope.core.demo.DemoShelf
import com.jellyscope.ui.adaptive.tileScaled
import com.jellyscope.ui.component.DesktopScrollOrientation
import com.jellyscope.ui.component.MediaCard
import com.jellyscope.ui.component.MediaCardKind
import com.jellyscope.ui.component.MediaCardUi
import com.jellyscope.ui.component.desktopScrollInput
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_artwork_credit
import com.jellyscope.ui.generated.resources.demo_artwork_missing
import com.jellyscope.ui.generated.resources.home_empty_row
import com.jellyscope.ui.generated.resources.home_view_all
import com.jellyscope.ui.generated.resources.home_view_all_cd
import com.jellyscope.ui.theme.Dimensions
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DemoShelfRow(
    shelf: DemoShelf,
    browser: DemoBrowser,
    loader: ImageLoader,
) {
    val prefix = "${shelf.id}/card/"
    val entry = browser.entry
    val pending = entry.pendingFocus
    LaunchedEffect(pending, shelf.cards) {
        if (missingFocusCard(pending, prefix, shelf)) {
            entry.pendingFocus = if (shelf.cards.isEmpty()) browser.tab.name else "${shelf.id}/all"
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dimensions.formSpacing),
            horizontalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DemoHeading(shelf.title, Modifier.weight(1f))
            if (shelf.cards.isNotEmpty()) {
                val description = stringResource(Res.string.home_view_all_cd, shelf.title)
                DemoButton(
                    stringResource(Res.string.home_view_all),
                    { browser.openShelf(shelf.id) },
                    Modifier.demoFocus(browser, "${shelf.id}/all").semantics { contentDescription = description },
                )
            }
        }
        if (shelf.cards.isEmpty()) {
            Text(stringResource(Res.string.home_empty_row), Modifier.padding(horizontal = Dimensions.formSpacing))
        } else {
            val scroll = browser.entry.row(shelf.id)
            LazyRow(
                state = scroll,
                modifier = Modifier.fillMaxWidth().desktopScrollInput(scroll, DesktopScrollOrientation.Horizontal),
                contentPadding = PaddingValues(horizontal = Dimensions.formSpacing),
                horizontalArrangement = Arrangement.spacedBy(Dimensions.cardSpacing),
            ) {
                items(shelf.cards, key = { it.id }) { card ->
                    val width = if (card.kind == DemoKind.Episode) Dimensions.libraryCardWidth else Dimensions.posterCardWidth
                    DemoTile(card, "$prefix${card.id}", browser, loader, Modifier.width(width.tileScaled()))
                }
            }
        }
    }
}

@Composable
internal fun DemoShelfGrid(
    shelf: DemoShelf,
    parent: String,
    browser: DemoBrowser,
    loader: ImageLoader,
) {
    val entry = browser.entry
    val scroll = entry.grid(shelf.id)
    val pending = entry.pendingFocus
    LaunchedEffect(pending, shelf.cards) {
        if (missingFocusCard(pending, "grid/", shelf)) {
            scroll.requestScrollToItem(0)
            entry.pendingFocus = DETAIL_HEADING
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
        item("heading", span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(parent, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                DemoHeading(shelf.title, if (browser.dpad) Modifier.demoFocus(browser, DETAIL_HEADING).focusable() else Modifier)
            }
        }
        if (shelf.cards.isEmpty()) {
            item("empty", span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(Res.string.home_empty_row)) }
        }
        items(shelf.cards, key = { it.id }) { card -> DemoTile(card, "grid/${card.id}", browser, loader) }
    }
}

private fun missingFocusCard(
    token: String?,
    prefix: String,
    shelf: DemoShelf,
): Boolean {
    if (token == null || !token.startsWith(prefix)) return false
    val id = token.removePrefix(prefix).removeSuffix("/credits")
    return shelf.cards.none { it.id == id }
}

@Composable
internal fun DemoHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

@Composable
internal fun DemoTile(
    card: DemoCard,
    token: String,
    browser: DemoBrowser,
    loader: ImageLoader,
    modifier: Modifier = Modifier,
) {
    val ui =
        remember(card) {
            MediaCardUi(
                id = card.id,
                title = card.title,
                subtitle = card.subtitle.takeIf { it.isNotBlank() },
                progressFraction = card.progress.takeIf { it > 0 }?.toFloat(),
                watched = card.played,
                isFavorite = card.favorite,
                unplayedCount = null,
                imageUrl = null,
                kind =
                    when (card.kind) {
                        DemoKind.Movie -> MediaCardKind.Movie
                        DemoKind.Series -> MediaCardKind.Series
                        DemoKind.Episode -> MediaCardKind.Episode
                        else -> MediaCardKind.Other
                    },
            )
        }
    Column(modifier) {
        MediaCard(
            item = ui,
            session = null,
            onClick = { browser.open(card.id) },
            modifier = Modifier.demoFocus(browser, token),
            fillWidth = true,
            useWideCard = card.kind == DemoKind.Episode,
            artwork = { DemoImage(card.artwork, card.artworkLabel, card.title, loader, Modifier.fillMaxSize()) },
        )
        DemoCredit(card.artwork, card.artworkLabel, browser, token)
    }
}

@Composable
internal fun DemoImage(
    art: DemoArtwork?,
    label: String,
    title: String,
    loader: ImageLoader,
    modifier: Modifier,
) {
    var unavailable by remember(art) { mutableStateOf(false) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
        if (art != null) {
            AsyncImage(
                model = art.imageUrl,
                imageLoader = loader,
                contentDescription = listOf(art.title, label).filter { it.isNotBlank() }.joinToString(" · "),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                onError = { unavailable = true },
                onSuccess = { unavailable = false },
            )
        }
        if (art == null || unavailable) {
            Text(
                stringResource(Res.string.demo_artwork_missing, art?.title ?: title),
                modifier = Modifier.padding(Dimensions.contentSpacing),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun DemoCredit(
    art: DemoArtwork?,
    label: String,
    browser: DemoBrowser,
    token: String,
) {
    if (art == null) return
    val description = stringResource(Res.string.demo_artwork_credit, art.title)
    val byline = art.creditLines.joinToString(" · ").ifBlank { art.title }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .demoFocus(browser, "$token/credits")
                .clickable(role = Role.Button, onClickLabel = description) { browser.credits(art, label) }
                .heightIn(min = Dimensions.minTouchTarget)
                .padding(vertical = Dimensions.labelGlyphSpacing),
        verticalArrangement = Arrangement.Center,
    ) {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            byline,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
        )
    }
}
