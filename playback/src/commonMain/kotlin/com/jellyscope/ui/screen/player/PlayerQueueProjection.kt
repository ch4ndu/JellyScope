// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

import com.jellyscope.core.domain.model.JellyfinImageType
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.MediaItem
import com.jellyscope.core.domain.playback.MediaSegment
import com.jellyscope.core.domain.playback.MediaSegmentType
import com.jellyscope.core.domain.playback.PlaybackState
import com.jellyscope.core.domain.playback.PlaybackStatus
import com.jellyscope.core.domain.playback.TrickplayInfo
import com.jellyscope.core.domain.usecase.GetItemDetailUseCase
import com.jellyscope.core.domain.usecase.GetItemsByIdsUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class PlayerQueueProjection(
    private val getItemDetailUseCase: GetItemDetailUseCase,
    private val getItemsByIdsUseCase: GetItemsByIdsUseCase,
    private val imageUrlBuilder: JellyfinImageUrlBuilder,
    private val serverUrl: String,
    private val workDispatcher: CoroutineDispatcher,
) {
    suspend fun resolveQueueItems(
        queue: PlayerQueueState,
        publish: suspend (items: Map<String, QueueItemUi>, complete: Boolean) -> Unit,
    ) {
        val ids = queue.ids
        val requested = mutableSetOf<String>()
        val missing = mutableListOf<String>()
        if (ids.size > QUEUE_METADATA_BATCH_SIZE) {
            val nearby =
                withContext(workDispatcher) {
                    val start =
                        (queue.currentIndex - QUEUE_METADATA_BATCH_SIZE / 2).coerceIn(0, ids.size - QUEUE_METADATA_BATCH_SIZE)
                    val batch = ids.subList(start, start + QUEUE_METADATA_BATCH_SIZE).filter(requested::add)
                    val items = mutableMapOf<String, QueueItemUi>()
                    resolveBatch(batch, items, missing)
                    items
                }
            if (nearby.isNotEmpty()) publish(nearby, false)
        }

        val resolved =
            withContext(workDispatcher) {
                val items = mutableMapOf<String, QueueItemUi>()
                for (batch in ids.asSequence().filter(requested::add).chunked(QUEUE_METADATA_BATCH_SIZE)) {
                    resolveBatch(batch, items, missing)
                }
                for (id in missing) {
                    currentCoroutineContext().ensureActive()
                    val detail =
                        getItemDetailUseCase(id, includePlaybackFields = false).getOrElse { failure ->
                            if (failure is CancellationException) throw failure
                            null
                        } ?: continue
                    if (detail.item.id == id) items[id] = detail.item.toQueueItemUi()
                }
                items
            }
        publish(resolved, true)
    }

    private suspend fun resolveBatch(
        batch: List<String>,
        resolved: MutableMap<String, QueueItemUi>,
        missing: MutableList<String>,
    ) {
        currentCoroutineContext().ensureActive()
        val items =
            getItemsByIdsUseCase(batch).getOrElse { failure ->
                if (failure is CancellationException) throw failure
                return
            }
        val itemsById = items.associateBy { item -> item.id }
        // Only a successful batch can establish a miss eligible for a detail lookup.
        for (id in batch) {
            val item = itemsById[id]
            if (item == null) missing.add(id) else resolved[id] = item.toQueueItemUi()
        }
    }

    fun queueItemsForMediaItems(
        queueIds: List<String>,
        itemsById: Map<String, MediaItem>,
    ): List<QueueItemUi> = queueIds.map { id -> itemsById[id]?.toQueueItemUi() ?: unresolvedQueueItem(id) }

    fun upNextFor(
        playbackState: PlaybackState,
        queue: PlayerQueueState,
        mediaSegments: List<MediaSegment>,
    ): UpNextInfo? {
        if (!playbackState.isInUpNextWindow(mediaSegments)) {
            return null
        }

        val nextIndex = queue.nextIndex ?: return null
        val nextItem = queue.playlist?.items?.getOrNull(nextIndex) ?: return null
        if (!queue.metadataComplete && nextItem.title.isBlank()) return null
        return UpNextInfo(
            itemId = nextItem.id,
            title = nextItem.title,
            imageUrl = nextItem.imageUrl,
            index = nextIndex,
            seasonNumber = nextItem.seasonNumber,
            episodeNumber = nextItem.episodeNumber,
        )
    }

    fun trickplayTileUrls(
        itemId: String,
        trickplay: TrickplayInfo?,
    ): List<String> =
        if (trickplay == null) {
            emptyList()
        } else {
            List(trickplay.tileCount) { index ->
                imageUrlBuilder.trickplayTileUrl(
                    serverUrl = serverUrl,
                    itemId = itemId,
                    mediaSourceId = trickplay.mediaSourceId,
                    width = trickplay.width,
                    index = index,
                )
            }
        }

    private fun MediaItem.toQueueItemUi(): QueueItemUi =
        QueueItemUi(
            id = id,
            title = name,
            imageUrl =
                imageRefs.primaryTag?.let { tag ->
                    imageUrlBuilder.build(
                        serverUrl = serverUrl,
                        itemId = id,
                        type = JellyfinImageType.Primary,
                        tag = tag,
                        maxWidth = 300,
                    )
                },
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
        )

    private fun PlaybackState.isInUpNextWindow(mediaSegments: List<MediaSegment>): Boolean {
        if (status == PlaybackStatus.Completed) {
            return true
        }
        if (status != PlaybackStatus.Playing) {
            return false
        }

        val positionMs = positionMs.coerceAtLeast(0L)
        val durationMs = durationMs?.coerceAtLeast(0L)
        val outroSegment = mediaSegments.firstOrNull { segment -> segment.type == MediaSegmentType.Outro }
        if (outroSegment != null) {
            val beforeDurationEnd = durationMs == null || positionMs < durationMs
            return positionMs >= outroSegment.startMs && beforeDurationEnd
        }

        val thresholdStartMs =
            durationMs
                ?.minus(UP_NEXT_THRESHOLD_MS)
                ?.coerceAtLeast(0L)
                ?: return false
        return positionMs >= thresholdStartMs && positionMs < durationMs
    }
}

internal fun unresolvedQueueItem(id: String): QueueItemUi =
    QueueItemUi(
        id = id,
        title = "",
        imageUrl = null,
    )
