// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextDecoration
import com.jellyscope.core.demo.DemoArtwork
import com.jellyscope.core.demo.DemoSeason
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_artwork_license
import com.jellyscope.ui.generated.resources.demo_artwork_original
import com.jellyscope.ui.generated.resources.demo_artwork_rights
import com.jellyscope.ui.generated.resources.demo_artwork_source
import com.jellyscope.ui.generated.resources.demo_done
import com.jellyscope.ui.generated.resources.demo_link_unavailable
import com.jellyscope.ui.generated.resources.demo_request_quality
import com.jellyscope.ui.generated.resources.demo_request_quota
import com.jellyscope.ui.generated.resources.seerr_approval_required
import com.jellyscope.ui.generated.resources.seerr_auto_approval
import com.jellyscope.ui.generated.resources.seerr_cancel
import com.jellyscope.ui.generated.resources.seerr_confirm
import com.jellyscope.ui.generated.resources.seerr_confirmation_title
import com.jellyscope.ui.theme.Dimensions
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DemoOverlay(
    browser: DemoBrowser,
    dialog: DemoDialog,
) {
    val review = dialog as? DemoDialog.Review
    val title =
        when (dialog) {
            is DemoDialog.Credits -> dialog.art.title
            is DemoDialog.Playback -> dialog.message
            is DemoDialog.Review -> stringResource(Res.string.seerr_confirmation_title, dialog.ticket.title)
            is DemoDialog.Saved -> dialog.receipt.heading
        }
    AlertDialog(
        onDismissRequest = browser::dismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
            ) {
                when (dialog) {
                    is DemoDialog.Credits -> DemoArtworkCredits(dialog.art, dialog.label)
                    is DemoDialog.Playback -> Text(dialog.title)
                    is DemoDialog.Review -> {
                        val ticket = dialog.ticket
                        DemoRequestSummary(ticket.title, ticket.quality, ticket.seasons)
                        val info = browser.session.requestInfo
                        Text(stringResource(Res.string.demo_request_quota, info.movieQuota, info.tvQuota))
                        Text(
                            stringResource(
                                if (ticket.requiresApproval) Res.string.seerr_approval_required else Res.string.seerr_auto_approval,
                            ),
                        )
                    }
                    is DemoDialog.Saved -> {
                        val row = dialog.receipt.row
                        DemoRequestSummary(row.card.title, row.quality, row.seasons)
                        Text(dialog.receipt.body)
                    }
                }
            }
        },
        dismissButton =
            if (review == null) {
                null
            } else {
                {
                    DemoButton(stringResource(Res.string.seerr_cancel), browser::dismiss, Modifier.demoInitialFocus(browser.dpad))
                }
            },
        confirmButton = {
            if (review != null) {
                DemoButton(
                    stringResource(Res.string.seerr_confirm),
                    { browser.confirm(review) },
                    Modifier.demoFocusBorder(),
                    primary = true,
                )
            } else {
                DemoButton(stringResource(Res.string.demo_done), browser::dismiss, Modifier.demoInitialFocus(browser.dpad), primary = true)
            }
        },
    )
}

@Composable
private fun DemoRequestSummary(
    title: String,
    quality: String,
    seasons: List<DemoSeason>,
) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(Res.string.demo_request_quality, quality))
    seasons.forEach { Text(it.displayTitle) }
}

@Composable
private fun DemoArtworkCredits(
    art: DemoArtwork,
    label: String,
) {
    if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelLarge)
    art.creditLines.forEach { Text(it) }
    art.restrictions?.takeIf(String::isNotBlank)?.let { Text(it) }
    art.creditLinks.forEach { link -> DemoExternalLink(link.label, link.url) }
    DemoExternalLink(stringResource(Res.string.demo_artwork_original), art.imageUrl)
    DemoExternalLink(stringResource(Res.string.demo_artwork_source), art.sourceUrl)
    DemoExternalLink(stringResource(Res.string.demo_artwork_rights), art.rightsUrl)
    DemoExternalLink(stringResource(Res.string.demo_artwork_license, art.license), art.licenseUrl)
}

@Composable
internal fun DemoExternalLink(
    label: String,
    url: String,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    var showAddress by remember(url) { mutableStateOf(false) }
    Column {
        TextButton(
            modifier = modifier.demoFocusBorder(),
            onClick = { showAddress = runCatching { uriHandler.openUri(url) }.isFailure },
        ) {
            Text(label, textDecoration = TextDecoration.Underline)
        }
        if (showAddress) {
            Text(stringResource(Res.string.demo_link_unavailable), style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Text(url) }
        }
    }
}
