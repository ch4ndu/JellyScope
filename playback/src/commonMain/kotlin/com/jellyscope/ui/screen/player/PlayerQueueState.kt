// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

internal data class PlayerQueueState(
    val ids: List<String>,
    val currentIndex: Int = 0,
    val playlist: PlaylistUi? = null,
) {
    val identity: String = ids.joinToString(separator = "\u001f")

    val previousIndex: Int?
        get() = (currentIndex - 1).takeIf(::canSelect)

    val nextIndex: Int?
        get() = (currentIndex + 1).takeIf(::canSelect)

    fun canSelect(index: Int): Boolean = ids.size > 1 && index in ids.indices

    fun select(index: Int): PlayerQueueState =
        copy(
            currentIndex = index,
            playlist = playlist?.copy(currentIndex = index),
        )

    fun itemsById(): Map<String, QueueItemUi> = playlist?.items.orEmpty().associateBy { item -> item.id }

    fun shuffled(
        currentItemId: String,
        existingItemsById: Map<String, QueueItemUi>,
    ): PlayerQueueState {
        val shuffledIds = listOf(currentItemId) + ids.filterNot { id -> id == currentItemId }.shuffled()
        return PlayerQueueState(
            ids = shuffledIds,
            playlist = playlist?.copy(items = projectQueueItems(shuffledIds, existingItemsById), currentIndex = 0),
        )
    }

    fun withMetadata(resolvedItemsById: Map<String, QueueItemUi>): PlayerQueueState =
        copy(
            playlist =
                PlaylistUi(
                    items = projectQueueItems(ids, itemsById() + resolvedItemsById),
                    currentIndex = currentIndex.takeIf { index -> index in ids.indices } ?: 0,
                ),
        )

    fun withDerivedEpisodes(
        derivedIds: List<String>,
        resolvedItems: List<QueueItemUi>,
    ): PlayerQueueState? {
        if (ids.isNotEmpty()) return null
        return PlayerQueueState(
            ids = derivedIds,
            playlist = PlaylistUi(items = resolvedItems, currentIndex = 0),
        )
    }
}
