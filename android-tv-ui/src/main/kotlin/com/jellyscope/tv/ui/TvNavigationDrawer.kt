// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerState
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Icon
import com.jellyscope.core.domain.model.Library
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.demo_exit
import com.jellyscope.ui.screen.detail.requestFocusSafely
import com.jellyscope.ui.screen.settings.SettingsIcons
import com.jellyscope.ui.theme.LocalJellyfinPalette
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import com.jellyscope.ui.component.DetailBodyStyle as TvBodyStyle
import com.jellyscope.ui.component.DetailText as TvText
import org.jetbrains.compose.resources.stringResource as sharedStringResource

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvNavigationDrawer(
    drawerState: DrawerState,
    selected: TvRailTarget?,
    onSelect: (TvRailTarget) -> Unit,
    modifier: Modifier = Modifier,
    userName: String? = null,
    onDrawerBack: (() -> Unit)? = null,
    visible: Boolean = true,
    mediaAvailable: Boolean = true,
    downloadsVisible: Boolean = false,
    onExitDemo: (() -> Unit)? = null,
    libraries: List<Library> = emptyList(),
    onFocusStateChanged: (Boolean) -> Unit = {},
    onTargetFocused: (TvRailTarget) -> Unit = {},
    onImmediateTargetFocused: (TvRailTarget) -> Unit = {},
    onNavigationInput: () -> Unit = {},
    selectedItemFocusRequester: FocusRequester? = null,
    contentRightFocusRequester: FocusRequester? = null,
    onExitRight: ((TvRailTarget) -> Boolean)? = null,
    underlayClippedToRail: () -> Boolean = { false },
    underlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    val missingLibrary = selected is TvRailTarget.Library && libraries.none { it.id == selected.id }
    val selectedFocusTarget = if (missingLibrary) TvRailTarget.Home else selected
    val requestContentRightFocus =
        onExitRight ?: contentRightFocusRequester?.let { requester ->
            { _: TvRailTarget -> requester.requestFocusSafely() }
        }

    val expanded = drawerState.currentValue == DrawerValue.Open
    if (onDrawerBack != null) {
        BackHandler(enabled = expanded && visible, onBack = onDrawerBack)
    }
    // Width frames are read only in layout and draw, never composition.
    val drawerWidth =
        animateDpAsState(
            targetValue =
                if (expanded) {
                    TvDimens.drawerExpandedWidth
                } else {
                    TvDimens.drawerCollapsedWidth
                },
            animationSpec = tween(durationMillis = TV_DRAWER_WIDTH_ANIMATION_MS),
            label = "tv-drawer-width",
        )

    BoxWithConstraints(modifier = modifier) {
        val measuredContentWidth = if (visible) maxOf(0.dp, maxWidth - TvDimens.drawerCollapsedWidth) else maxWidth
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        if (underlayClippedToRail()) {
                            // Clip, not resize, so underlay brushes keep full-host coordinates.
                            val railWidth = drawerRailWidthPx(drawerWidth, size.width.roundToInt()).toFloat()
                            val railStart = if (layoutDirection == LayoutDirection.Rtl) size.width - railWidth else 0f
                            clipRect(left = railStart, right = railStart + railWidth) {
                                this@drawWithContent.drawContent()
                            }
                        } else {
                            drawContent()
                        }
                    },
            content = underlay,
        )
        Row(modifier = Modifier.fillMaxSize()) {
            if (visible) {
                Column(
                    modifier =
                        Modifier
                            .layout { measurable, constraints ->
                                val railWidth = drawerRailWidthPx(drawerWidth, constraints.maxWidth)
                                val placeable =
                                    measurable.measure(constraints.copy(minWidth = railWidth, maxWidth = railWidth))
                                layout(placeable.width, placeable.height) {
                                    placeable.placeRelative(0, 0)
                                }
                            }.onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key != Key.DirectionRight) onNavigationInput()
                                false
                            }.fillMaxHeight()
                            .background(
                                if (expanded) {
                                    LocalJellyfinPalette.current.navy
                                } else {
                                    Color.Transparent
                                },
                            ).verticalScroll(rememberScrollState())
                            .focusProperties {
                                onEnter = {
                                    selectedItemFocusRequester?.requestFocusSafely()
                                }
                            }.then(
                                selectedItemFocusRequester?.let { requester ->
                                    Modifier.focusRestorer(requester)
                                } ?: Modifier.focusRestorer(),
                            ).focusGroup()
                            .onFocusChanged { state ->
                                drawerState.setValue(
                                    if (state.hasFocus) {
                                        DrawerValue.Open
                                    } else {
                                        DrawerValue.Closed
                                    },
                                )
                                onFocusStateChanged(state.hasFocus)
                            }.padding(vertical = TvDimens.drawerVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(TvDimens.drawerSectionGap),
                ) {
                    if (userName != null) {
                        TvDrawerUserBlock(userName, expanded, Modifier.fillMaxWidth())
                    }

                    @Composable
                    fun destination(
                        target: TvRailTarget,
                        label: String,
                        icon: TvDrawerIconKind,
                    ) {
                        key(target) {
                            TvDrawerItem(
                                label = label,
                                icon = icon,
                                selected = selected == target,
                                expanded = expanded,
                                onClick = { onSelect(target) },
                                onFocused = { onTargetFocused(target) },
                                onImmediateFocused = { onImmediateTargetFocused(target) },
                                focusRequester = selectedItemFocusRequester.takeIf { target == selectedFocusTarget },
                                rightFocusRequester = contentRightFocusRequester,
                                onExitRight = { requestContentRightFocus?.invoke(target) == true },
                            )
                        }
                    }

                    if (mediaAvailable) {
                        destination(TvRailTarget.Find, stringResource(R.string.tv_search), TvDrawerIconKind.Search)
                    }
                    destination(TvRailTarget.Home, stringResource(R.string.tv_home_tab), TvDrawerIconKind.Home)
                    if (mediaAvailable) {
                        destination(TvRailTarget.Favorites, stringResource(R.string.tv_favorites), TvDrawerIconKind.Favorite)
                    }
                    if (downloadsVisible) {
                        destination(TvRailTarget.Downloads, stringResource(R.string.tv_downloads_tab), TvDrawerIconKind.Downloads)
                    }
                    if (mediaAvailable) {
                        libraries.forEach { library ->
                            destination(TvRailTarget.Library(library.id), library.name, TvDrawerIconKind.Library)
                        }
                        destination(TvRailTarget.Discover, stringResource(R.string.tv_discover_tab), TvDrawerIconKind.Discover)
                    }
                    if (mediaAvailable || userName == null) {
                        destination(TvRailTarget.Requests, stringResource(R.string.tv_requests_tab), TvDrawerIconKind.Requests)
                    }
                    if (onExitDemo == null) {
                        destination(TvRailTarget.Settings, stringResource(R.string.tv_settings_tab), TvDrawerIconKind.Settings)
                    } else {
                        // Exit never replaces the current page on dwell. Right re-enters that page.
                        TvDrawerItem(
                            label = sharedStringResource(Res.string.demo_exit),
                            icon = TvDrawerIconKind.Exit,
                            selected = false,
                            expanded = expanded,
                            onClick = onExitDemo,
                            onImmediateFocused = onNavigationInput,
                            rightFocusRequester = contentRightFocusRequester,
                            onExitRight = { selected != null && requestContentRightFocus?.invoke(selected) == true },
                        )
                    }
                }
            }
            // Keep content mounted when signed-out Requests opens a full-screen detail.
            TvDrawerContentSlot(
                measuredWidth = measuredContentWidth,
                content = content,
            )
        }
    }
}

// Shared by the rail layout and underlay clip so both agree to the pixel.
private fun Density.drawerRailWidthPx(
    drawerWidth: State<Dp>,
    hostWidthPx: Int,
): Int = drawerWidth.value.roundToPx().coerceIn(0, hostWidthPx)

@Composable
private fun TvDrawerContentSlot(
    measuredWidth: Dp,
    content: @Composable () -> Unit,
) {
    // Visible width is the Row's remaining space after the rail.
    Layout(
        content = content,
        modifier =
            Modifier
                .fillMaxHeight()
                .clipToBounds(),
    ) { measurables, constraints ->
        val contentWidth = measuredWidth.roundToPx().coerceAtLeast(0)
        val placeables =
            measurables.map { measurable ->
                measurable.measure(
                    constraints.copy(
                        minWidth = contentWidth,
                        maxWidth = contentWidth,
                    ),
                )
            }
        layout(width = constraints.maxWidth, height = constraints.maxHeight) {
            placeables.forEach { placeable -> placeable.placeRelative(0, 0) }
        }
    }
}

internal enum class TvRailDestination {
    Find,
    Discover,
    Requests,
    Favorites,
    Home,
    Downloads,
    Settings,
}

@Composable
private fun TvDrawerUserBlock(
    userName: String,
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .padding(start = if (expanded) TvDimens.drawerUserExpandedStartPadding else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(
                        if (expanded) {
                            TvDimens.drawerUserExpandedAvatarSize
                        } else {
                            TvDimens.drawerUserCollapsedAvatarSize
                        },
                    ).clip(CircleShape)
                    .background(LocalJellyfinPalette.current.cyan),
            contentAlignment = Alignment.Center,
        ) {
            TvText(
                text =
                    userName
                        .firstOrNull()
                        ?.uppercaseChar()
                        ?.toString()
                        .orEmpty(),
                style = TvBodyStyle.copy(fontWeight = FontWeight.Bold),
                color = LocalJellyfinPalette.current.onFocusedLight,
                maxLines = 1,
            )
        }
        if (expanded) {
            Spacer(modifier = Modifier.width(TvDimens.drawerUserNameGap))
            TvText(
                text = userName,
                style = TvBodyStyle.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TvDrawerItem(
    label: String,
    icon: TvDrawerIconKind,
    selected: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit = {},
    onImmediateFocused: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    rightFocusRequester: FocusRequester? = null,
    onExitRight: (() -> Boolean)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val palette = LocalJellyfinPalette.current
    val contentColor =
        when {
            focused -> palette.onFocusedLight
            selected -> palette.cyan
            else -> palette.textSecondary
        }

    val currentOnFocused by rememberUpdatedState(onFocused)
    LaunchedEffect(focused) {
        if (focused) {
            delay(TV_DRAWER_TARGET_DWELL_MS.toLong())
            if (focused) {
                currentOnFocused()
            }
        }
    }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(TvDimens.drawerItemHeight)
                .clip(RoundedCornerShape(TvDimens.drawerItemRadius))
                .background(if (focused) Color.White else Color.Transparent)
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                .then(
                    rightFocusRequester?.let { requester ->
                        Modifier.focusProperties { right = requester }
                    } ?: Modifier,
                ).onPreviewKeyEvent { event ->
                    event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionRight &&
                        onExitRight?.invoke() == true
                }.onFocusChanged { state ->
                    if (state.isFocused && !focused) onImmediateFocused()
                    focused = state.isFocused
                }.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ).focusable()
                .semantics {
                    contentDescription = label
                    role = Role.Button
                }.padding(
                    start = if (expanded) TvDimens.drawerItemExpandedStartPadding else 0.dp,
                    end = if (expanded) TvDimens.drawerItemExpandedEndPadding else 0.dp,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
    ) {
        TvDrawerIcon(
            icon = icon,
            color = contentColor,
            modifier = Modifier.size(TvDimens.drawerIconSize),
        )
        if (expanded) {
            Spacer(modifier = Modifier.width(TvDimens.drawerLabelGap))
            TvText(
                text = label,
                style = TvBodyStyle.copy(fontWeight = FontWeight.SemiBold),
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TvDrawerIcon(
    icon: TvDrawerIconKind,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector =
            when (icon) {
                TvDrawerIconKind.Search -> TvIcons.Magnify
                TvDrawerIconKind.Discover -> TvIcons.Compass
                TvDrawerIconKind.Requests -> TvIcons.FormatListBulleted
                TvDrawerIconKind.Favorite -> TvIcons.HeartOutline
                TvDrawerIconKind.Home -> TvIcons.Home
                TvDrawerIconKind.Downloads -> TvIcons.Download
                TvDrawerIconKind.Library -> TvIcons.ViewGrid
                TvDrawerIconKind.Settings -> TvIcons.Cog
                TvDrawerIconKind.Exit -> SettingsIcons.SignOut
            },
        contentDescription = null,
        tint = color,
        modifier = modifier,
    )
}

private enum class TvDrawerIconKind {
    Search,
    Discover,
    Requests,
    Favorite,
    Home,
    Downloads,
    Library,
    Settings,
    Exit,
}

private const val TV_DRAWER_WIDTH_ANIMATION_MS = 180
private const val TV_DRAWER_TARGET_DWELL_MS = 500
