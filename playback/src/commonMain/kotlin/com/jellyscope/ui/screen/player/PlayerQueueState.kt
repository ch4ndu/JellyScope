// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

internal class PlayerQueueState private constructor(
    val ids: List<String>,
    val identity: String,
    val playlist: PlaylistUi?,
    val metadataComplete: Boolean,
) {
    // Only a new order needs a new countdown and backend-switch identity.
    constructor(
        ids: List<String>,
        items: List<QueueItemUi>? = null,
        metadataComplete: Boolean = false,
    ) : this(
        ids = ids,
        identity = ids.joinToString(separator = "\u001f"),
        playlist = if (ids.size > 1) PlaylistUi(items ?: ids.map(::unresolvedQueueItem), currentIndex = 0) else null,
        metadataComplete = metadataComplete,
    )

    val currentIndex: Int
        get() = playlist?.currentIndex ?: 0

    val previousIndex: Int?
        get() = (currentIndex - 1).takeIf(::canSelect)

    val nextIndex: Int?
        get() = (currentIndex + 1).takeIf(::canSelect)

    fun canSelect(index: Int): Boolean = ids.size > 1 && index in ids.indices

    fun select(index: Int): PlayerQueueState = PlayerQueueState(ids, identity, playlist?.copy(currentIndex = index), metadataComplete)

    fun shuffled(): PlayerQueueState {
        val items = playlist?.items?.toMutableList() ?: return this
        val current = items.removeAt(currentIndex)
        items.shuffle()
        items.add(0, current)
        return PlayerQueueState(ids = items.map { item -> item.id }, items = items, metadataComplete = metadataComplete)
    }

    fun withMetadata(
        resolvedItemsById: Map<String, QueueItemUi>,
        complete: Boolean,
    ): PlayerQueueState {
        val current = playlist ?: return this
        val updated =
            if (resolvedItemsById.isEmpty()) {
                current
            } else {
                current.copy(items = current.items.map { item -> resolvedItemsById[item.id] ?: item })
            }
        return PlayerQueueState(ids, identity, updated, metadataComplete = metadataComplete || complete)
    }
}
