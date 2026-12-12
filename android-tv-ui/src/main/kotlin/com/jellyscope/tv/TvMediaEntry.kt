// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.tv.ui.R
import com.jellyscope.tv.ui.TvSafeAreaContent
import com.jellyscope.tv.ui.TvSettingsDetailDialog
import com.jellyscope.ui.component.AdaptiveSpinner
import kotlinx.coroutines.flow.StateFlow

/** Binds an Activity delivery to the restored account before the routed media host sees it. */
@Composable
fun TvMediaEntry(
    delivery: TvPlaybackLinkDelivery,
    sessions: StateFlow<SessionState>,
    state: SessionState,
    visitingDemo: Boolean,
    onlineAvailable: (SessionState.LoggedIn) -> Boolean = { true },
    onPlaybackStopped: (SessionState.LoggedIn) -> Unit,
    content: @Composable (TvAppEntry.Account?) -> Unit,
) {
    val link = delivery.pending
    val account = state as? SessionState.LoggedIn
    val online = account != null && !visitingDemo && onlineAvailable(account)
    var notice by remember(state, visitingDemo, online) { mutableStateOf<TvPlaybackLinkRejection?>(null) }
    val accepted =
        link?.takeIf {
            online && account != null && it.serverId == account.session.serverId && it.userId == account.session.userId
        }
    LaunchedEffect(link, state, online, visitingDemo) {
        if (link != null &&
            state !is SessionState.Restoring &&
            accepted == null &&
            sessions.value == state &&
            delivery.consume(link)
        ) {
            if (online) {
                mediaEntryLogger.i { "stage=playback-link event=rejected reason=account-mismatch" }
                notice = TvPlaybackLinkRejection.AccountMismatch
            } else {
                mediaEntryLogger.i { "stage=playback-link event=rejected reason=logged-out" }
                if (!visitingDemo) notice = TvPlaybackLinkRejection.LoginRequired
            }
        }
    }
    if (state == SessionState.Restoring && link != null) {
        TvSafeAreaContent { AdaptiveSpinner(modifier = Modifier.align(Alignment.Center)) }
    } else {
        val entry =
            account?.let { owner ->
                TvAppEntry.Account(
                    session = owner.session,
                    boundaryEpoch = owner.boundaryEpoch,
                    pendingPlaybackLink = accepted,
                    deliveryGeneration = delivery.generation,
                    ordinaryLaunch = delivery.ordinaryLaunch,
                    onPlaybackLinkHandled = { handled ->
                        val consumed = onlineAvailable(owner) && delivery.consume(handled)
                        if (consumed) notice = null
                        consumed
                    },
                    onPlaybackLinkRejected = { reason -> notice = reason },
                    onExternalEntryFinished = { generation -> if (onlineAvailable(owner)) delivery.finish(generation) },
                    onPlaybackStopped = { onPlaybackStopped(owner) },
                    isPlaybackLinkCurrent = { candidate -> delivery.pending === candidate && onlineAvailable(owner) },
                )
            }
        content(entry)
    }
    notice?.takeIf { link == null }?.let { rejection ->
        val (title, detail) =
            when (rejection) {
                TvPlaybackLinkRejection.LoginRequired ->
                    R.string.tv_playback_link_login_title to R.string.tv_playback_link_login_message
                TvPlaybackLinkRejection.AccountMismatch ->
                    R.string.tv_playback_link_account_title to R.string.tv_playback_link_account_message
                TvPlaybackLinkRejection.PlayerActive ->
                    R.string.tv_playback_link_active_title to R.string.tv_playback_link_active_message
            }
        TvSettingsDetailDialog(title = stringResource(title), detail = stringResource(detail), onDismiss = { notice = null })
    }
}
