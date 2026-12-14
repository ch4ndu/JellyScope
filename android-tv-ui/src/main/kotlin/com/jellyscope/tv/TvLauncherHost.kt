// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.jellyscope.hero.extractHeroAmbientColor
import com.jellyscope.tv.ui.HERO_SETTLE_MS
import com.jellyscope.tv.ui.LocalTvHostedRailController
import com.jellyscope.tv.ui.TvHeroAmbientPresentation
import com.jellyscope.tv.ui.TvLauncherSetting
import com.jellyscope.tv.ui.requestTvFocusWithRetry
import com.jellyscope.tv.ui.tvHomeAmbientBackground
import com.jellyscope.ui.screen.detail.requestFocusSafely
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class TvLauncherHost(
    val railRequester: FocusRequester,
    val apps: @Composable ((ImageBitmap?) -> Unit) -> Unit,
    val launcherSettings: @Composable () -> List<TvLauncherSetting>,
    val onHomeVisibilityChanged: (Boolean) -> Unit,
    val refreshHomeOnResume: () -> Boolean,
    val returnToSignIn: Boolean = false,
    val onDrawerBack: (() -> Unit)? = null,
    val onlineAvailable: () -> Boolean = { true },
)

@Composable
internal fun rememberLauncherAmbient(artwork: ImageBitmap?): TvHeroAmbientPresentation {
    if (artwork == null) return TvHeroAmbientPresentation.Empty
    // A new focus cancels the previous sample. Keep the old tint until its replacement is ready.
    val presentation by produceState(TvHeroAmbientPresentation.Empty, artwork) {
        if (value != TvHeroAmbientPresentation.Empty) delay(HERO_SETTLE_MS)
        val color =
            withContext(Dispatchers.Default) {
                extractHeroAmbientColor(artwork.asAndroidBitmap(), preferSecondaryAccent = true)
            }
        value = TvHeroAmbientPresentation(artwork, 0L, color, clearWhenColorMissing = true)
    }
    return presentation
}

@Composable
fun Modifier.tvLauncherBackground(artwork: ImageBitmap?): Modifier =
    tvHomeAmbientBackground(rememberLauncherAmbient(artwork), overlay = true)

@Composable
internal fun TvLauncherContent(
    apps: @Composable ((ImageBitmap?) -> Unit) -> Unit,
    onAmbientPresentationChanged: (TvHeroAmbientPresentation) -> Unit,
) {
    var artwork by remember { mutableStateOf<ImageBitmap?>(null) }
    val ambient = rememberLauncherAmbient(artwork)
    SideEffect { onAmbientPresentationChanged(ambient) }
    val navigation = LocalTvHostedRailController.current
    val requester = remember { FocusRequester() }
    DisposableEffect(navigation, requester) {
        val key = navigation.contentRegistrationKey
        navigation.setContentRightFocusAction(key, null)
        navigation.setContentRightFocusRequester(key, requester)
        onDispose { navigation.setContentRightFocusRequester(key, null) }
    }
    LaunchedEffect(navigation) {
        if (!navigation.railHasFocus && !navigation.contentAutofocusSuppressed) {
            requestTvFocusWithRetry { navigation.railHasFocus || requester.requestFocusSafely() }
        }
    }
    BackHandler(enabled = navigation.visible && !navigation.railHasFocus) { navigation.requestRailFocus() }
    Box(
        Modifier
            .fillMaxSize()
            .tvHomeAmbientBackground(ambient, overlay = true)
            .focusRequester(requester)
            .focusGroup(),
    ) {
        apps { artwork = it }
    }
}
