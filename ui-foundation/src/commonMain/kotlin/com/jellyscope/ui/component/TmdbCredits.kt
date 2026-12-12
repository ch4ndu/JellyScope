// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.ui.focus.scrollSectionIntoView
import com.jellyscope.ui.generated.resources.Res
import com.jellyscope.ui.generated.resources.tmdb_credits
import com.jellyscope.ui.generated.resources.tmdb_notice
import com.jellyscope.ui.theme.Dimensions
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

/** The final row also scrolls into view on TV layouts that manage D-pad scrolling themselves. */
fun LazyListScope.tmdbCredits(
    visible: Boolean,
    listState: LazyListState,
    horizontalPadding: Dp = Dimensions.screenPadding,
) {
    if (!visible) return
    item(key = "tmdb-credits") {
        val scope = rememberCoroutineScope()
        TmdbCredits(
            Modifier.padding(horizontal = horizontalPadding).onFocusChanged {
                if (it.isFocused) {
                    scope.launch {
                        val last = listState.layoutInfo.totalItemsCount - 1
                        if (last >= 0) listState.scrollSectionIntoView(last)
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
fun TmdbCredits(modifier: Modifier = Modifier) {
    val logo by produceState<ImageBitmap?>(null) {
        value = withContext(platformIoDispatcher()) { Res.readBytes("files/demo/tmdb_logo.png").decodeToImageBitmap() }
    }
    Column(
        modifier.semantics(mergeDescendants = true) {}.focusable(),
        verticalArrangement = Arrangement.spacedBy(Dimensions.contentSpacing),
    ) {
        Text(stringResource(Res.string.tmdb_credits), style = MaterialTheme.typography.titleSmall)
        logo?.let { Image(it, contentDescription = null, modifier = Modifier.width(104.dp)) }
        Text(stringResource(Res.string.tmdb_notice), style = MaterialTheme.typography.bodyMedium)
    }
}
