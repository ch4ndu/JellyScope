// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.jellyscope.tv.TvLauncherNavigation
import com.jellyscope.tv.ui.TvRailTarget

private val TvRailTarget.headerKey: String get() =
    when (this) {
        is TvRailTarget.Library -> "library:$id"
        TvRailTarget.Home -> LauncherTab.Essentials.focusKey
        TvRailTarget.CustomShelves -> LauncherTab.Jellyfin.focusKey
        TvRailTarget.Requests -> LauncherTab.Seerr.focusKey
        TvRailTarget.Find -> "find"
        TvRailTarget.Discover -> "discover"
        TvRailTarget.Settings -> "jellyscope-settings"
        TvRailTarget.Downloads -> "downloads"
        TvRailTarget.Favorites -> "favorites"
    }

@Composable
internal fun LauncherTvHeader(
    navigation: TvLauncherNavigation,
    mediaAvailable: Boolean,
    headerFocus: LauncherFocus,
    isDefaultHome: Boolean,
    state: LauncherUiState,
    model: LauncherViewModel,
    onAndroidSettings: () -> Unit,
) {
    val main =
        buildList {
            add(TvRailTarget.Home)
            add(TvRailTarget.CustomShelves)
            if (mediaAvailable) {
                navigation.libraries.forEach { add(TvRailTarget.Library(it.id)) }
                add(TvRailTarget.Find)
                add(TvRailTarget.Favorites)
            }
            if (navigation.downloadsVisible) add(TvRailTarget.Downloads)
        }
    val group = listOf(TvRailTarget.Discover, TvRailTarget.Requests, TvRailTarget.Settings)
    val keys = (main + group).map { it.headerKey } + "settings"
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val focusedLibraryRemoved = headerFocus.hasFocus && headerFocus.current?.startsWith("library:") == true && headerFocus.current !in keys
    val selectedLibraryRemoved =
        mediaAvailable &&
            state.demoVisit == null &&
            state.media.boundaryKey == state.boundaryKey &&
            state.media.navigationLibraries != null &&
            navigation.selected is TvRailTarget.Library &&
            navigation.selected.headerKey !in keys
    LaunchedEffect(keys, selectedLibraryRemoved, windowFocused, state.backgroundSuppressed) {
        if (windowFocused && !state.backgroundSuppressed && (selectedLibraryRemoved || focusedLibraryRemoved)) {
            if (selectedLibraryRemoved) navigation.select(TvRailTarget.Home)
            headerFocus.request(navigation.selected.headerKey.takeIf { it in keys } ?: TvRailTarget.Home.headerKey)
        }
    }
    val returnTarget = state.appFocusTarget as? LauncherAppFocusTarget.Header
    LaunchedEffect(returnTarget, windowFocused, state.backgroundSuppressed) {
        if (returnTarget != null && windowFocused && !state.backgroundSuppressed) {
            headerFocus.request(returnTarget.key.takeIf { it in keys } ?: navigation.selected.headerKey)
            model.accept(LauncherIntent.AppFocusHandled(returnTarget))
        }
    }
    BackHandler(enabled = headerFocus.hasFocus && (isDefaultHome || navigation.selected != TvRailTarget.Home)) {
        navigation.cancelPendingEntry()
        if (navigation.selected == TvRailTarget.Home) {
            navigation.enter(TvRailTarget.Home)
        } else {
            navigation.select(TvRailTarget.Home)
            headerFocus.request(TvRailTarget.Home.headerKey)
        }
    }
    val control: @Composable (TvRailTarget?) -> Unit = { target ->
        val id = target?.headerKey ?: "settings"
        key(id) {
            val label =
                when (target) {
                    TvRailTarget.Home -> stringResource(R.string.home)
                    TvRailTarget.CustomShelves -> stringResource(R.string.jellyfin)
                    is TvRailTarget.Library -> navigation.libraries.first { it.id == target.id }.name
                    TvRailTarget.Find -> stringResource(R.string.header_search)
                    TvRailTarget.Discover -> stringResource(R.string.header_discover)
                    TvRailTarget.Requests -> stringResource(R.string.header_requests)
                    TvRailTarget.Favorites -> stringResource(R.string.favorites)
                    TvRailTarget.Downloads -> stringResource(R.string.header_downloads)
                    TvRailTarget.Settings -> stringResource(R.string.header_settings)
                    null -> stringResource(R.string.system_settings)
                }
            val unavailable =
                !mediaAvailable &&
                    (
                        target == TvRailTarget.Discover ||
                            state.signedIn &&
                            (target == TvRailTarget.CustomShelves || target == TvRailTarget.Requests)
                    )
            val requirement = if (unavailable) stringResource(R.string.header_sign_in_required, label) else label
            val active = target == navigation.selected
            var focused by remember { mutableStateOf(false) }
            val shape = CircleShape
            Row(
                Modifier
                    .launcherFocus(headerFocus, id) { navigation.cancelPendingEntry() }
                    .onFocusChanged { focused = it.isFocused }
                    .clip(shape)
                    .background(if (active) Color(0xff714a9c) else Color.Transparent)
                    .then(if (focused) Modifier.border(2.dp, LauncherStyle.focusOutline, shape) else Modifier)
                    .semantics {
                        contentDescription = requirement
                        if (unavailable) disabled()
                        selected = active
                    }.onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else {
                            when (event.key) {
                                Key.DirectionLeft, Key.DirectionRight -> {
                                    navigation.cancelPendingEntry()
                                    val delta = if (event.key == Key.DirectionLeft) -1 else 1
                                    keys.getOrNull(keys.indexOf(id) + delta)?.let(headerFocus::request)
                                    true
                                }
                                Key.DirectionDown -> {
                                    if (target != null && !unavailable) navigation.enter(target)
                                    true
                                }
                                Key.DirectionUp -> true
                                else -> event.isRepeatedLauncherActivation
                            }
                        }
                    }.clickable(role = Role.Tab) {
                        if (target == null) {
                            onAndroidSettings()
                        } else if (!unavailable) {
                            navigation.select(target)
                        }
                    }.alpha(if (unavailable && !focused) .55f else 1f)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    unavailable && focused -> Text(requirement, maxLines = 1, style = LauncherStyle.header)
                    target == TvRailTarget.CustomShelves || target is TvRailTarget.Library ->
                        Text(
                            label,
                            maxLines = 1,
                            style = LauncherStyle.header,
                        )
                    target == null ->
                        Image(
                            painterResource(R.drawable.launcher_settings),
                            null,
                            Modifier.size(22.dp),
                            colorFilter = ColorFilter.tint(LauncherStyle.headerIconTint),
                        )
                    else -> {
                        LauncherHeaderIcon(target)
                        if (target == TvRailTarget.Home) {
                            Spacer(Modifier.width(4.dp))
                            Text(label, maxLines = 1, style = LauncherStyle.header)
                        }
                    }
                }
            }
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(LauncherStyle.background)
            .focusRequester(navigation.returnFocus)
            .onFocusChanged { navigation.focusChanged(it.hasFocus) }
            .launcherFocusScope(headerFocus) { listOf(navigation.selected.headerKey) + keys }
            .padding(horizontal = 28.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            main.forEach { control(it) }
        }
        HeaderDivider()
        Row(Modifier.background(Color.Black.copy(alpha = .28f), CircleShape).focusGroup()) {
            group.forEach { control(it) }
        }
        HeaderDivider()
        control(null)
    }
}

@Composable
private fun HeaderDivider() {
    Spacer(Modifier.width(1.dp).height(22.dp).background(Color.White.copy(alpha = .5f)))
}

@Composable
private fun LauncherHeaderIcon(target: TvRailTarget) {
    val data =
        when (target) {
            TvRailTarget.Home -> "M3 10 L12 3 L21 10 V21 H15 V14 H9 V21 H3 Z"
            TvRailTarget.Find -> "M15.5 15.5 L21 21 M17 10 A7 7 0 1 1 3 10 A7 7 0 1 1 17 10"
            TvRailTarget.Favorites -> "M12 21 L3.8 13 C-2 6 6 0 12 7 C18 0 26 6 20.2 13 Z"
            TvRailTarget.Downloads -> "M12 2 V15 M7 10 L12 15 L17 10 M3 16 V21 H21 V16"
            TvRailTarget.Discover -> "M22 12 A10 10 0 1 1 2 12 A10 10 0 1 1 22 12 M16 8 L13.5 13.5 L8 16 L10.5 10.5 Z"
            TvRailTarget.Requests -> "M2 5 H22 V9 C18 9 18 15 22 15 V19 H2 V15 C6 15 6 9 2 9 Z"
            TvRailTarget.Settings -> "M2 5 H7 M12 5 H22 M2 12 H14 M19 12 H22 M2 19 H6 M11 19 H22"
            else -> return
        }
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(Modifier.size(22.dp)) {
        val scale = size.width / 24f
        drawContext.transform.scale(scale, scale, Offset.Zero)
        drawPath(path, LauncherStyle.headerIconTint, style = Stroke(1.9f))
        if (target == TvRailTarget.Settings) {
            listOf(Offset(9.5f, 5f), Offset(16.5f, 12f), Offset(8.5f, 19f)).forEach {
                drawCircle(LauncherStyle.headerIconTint, 2.5f, it, style = Stroke(1.9f))
            }
        }
    }
}
