// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

internal fun resolvePlaybackSelection(
    durableSelection: PlaybackSelection?,
    sourceSelection: PlaybackSelection?,
    legacyItemSelection: PlaybackSelection?,
    durableStoreAvailable: Boolean,
): PlaybackSelection? =
    durableSelection
        ?: sourceSelection
        ?: legacyItemSelection.takeUnless { durableStoreAvailable }
