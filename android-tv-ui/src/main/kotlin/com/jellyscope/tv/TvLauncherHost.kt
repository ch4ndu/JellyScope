// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.jellyscope.core.domain.model.Library
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.tv.ui.LocalTvHostedRailController
import com.jellyscope.tv.ui.TvRailTarget

class TvLauncherHost(
    val header: @Composable (TvLauncherNavigation) -> Unit,
    val apps: @Composable () -> Unit,
    val shelves: @Composable (openItem: (String, MediaKind) -> Unit, headerFocused: Boolean) -> Unit,
    val launcherSettings: @Composable () -> Unit,
    val onlineAvailable: () -> Boolean = { true },
    val onLogoutDialogOpened: (() -> Unit)? = null,
    val refreshedLibraries: List<Library>? = null,
    val cancelShelfReveal: () -> Unit = {},
    val startOnCustomShelves: Boolean = false,
)

class TvLauncherNavigation(
    val selected: TvRailTarget,
    val libraries: List<Library>,
    val downloadsVisible: Boolean,
    val returnFocus: FocusRequester,
    val select: (TvRailTarget) -> Unit,
    val enter: (TvRailTarget) -> Unit,
    val focusChanged: (Boolean) -> Unit,
    val cancelPendingEntry: () -> Unit,
)

@Composable
internal fun TvLauncherContent(content: @Composable () -> Unit) {
    val navigation = LocalTvHostedRailController.current
    val requester = remember { FocusRequester() }
    DisposableEffect(navigation, requester) {
        val key = navigation.contentRegistrationKey
        navigation.setContentRightFocusAction(key, null)
        navigation.setContentRightFocusRequester(key, requester)
        onDispose { navigation.setContentRightFocusRequester(key, null) }
    }
    BackHandler(enabled = navigation.navigationVisible && !navigation.railHasFocus) { navigation.requestNavigationFocus() }
    Box(Modifier.fillMaxSize().focusRequester(requester).focusGroup()) { content() }
}
