// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tvos.presenter

import com.jellyscope.core.data.local.LibrarySortStore
import com.jellyscope.core.data.local.SavedLibrarySort
import com.jellyscope.core.domain.action.SetLibrarySortAction
import com.jellyscope.core.domain.model.JellyfinImageUrlBuilder
import com.jellyscope.core.domain.model.LibraryCollectionType
import com.jellyscope.core.domain.model.LibrarySortBy
import com.jellyscope.core.domain.model.LibrarySortOrder
import com.jellyscope.core.domain.model.PagedItems
import com.jellyscope.core.domain.usecase.GetLibraryFiltersUseCase
import com.jellyscope.core.domain.usecase.GetLibraryItemsUseCase
import com.jellyscope.core.domain.usecase.GetLibrarySortUseCase
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvLibraryBrowsePresenterTest {
    @Test
    fun loadsFirstPage() =
        runTest {
            val repository = FakeTvMediaRepository(pageProvider = pagedLibrary(totalCount = 100))
            val presenter = presenter(repository)

            presenter.accept(TvLibraryBrowseIntent.Load)
            runCurrent()

            val state = presenter.state.value
            assertFalse(state.isLoading)
            assertEquals(60, state.items.size)
            assertEquals(100, state.totalCount)
            assertFalse(state.endReached)
            presenter.close()
        }

    @Test
    fun stopsAfterThreeFullRequestsWithoutCardsOnLoadOrRefreshAndRetriesAtConsumedOffset() =
        runTest {
            for (refreshWindow in listOf(0, 60, 120)) {
                val secondOffset = refreshWindow.coerceAtLeast(60)
                val retryOffset = secondOffset + 120
                val repository = FakeTvMediaRepository(pageProvider = pagedLibrary(totalCount = retryOffset + 1))
                val presenter = presenter(repository)
                if (refreshWindow > 0) {
                    presenter.accept(TvLibraryBrowseIntent.Load)
                    runCurrent()
                    if (refreshWindow > 60) {
                        presenter.accept(TvLibraryBrowseIntent.LoadMoreIfNeeded(focusedIndex = 59))
                        runCurrent()
                    }
                    assertEquals(refreshWindow, presenter.state.value.items.size)
                }

                val requests = mutableListOf<Pair<Int, Int>>()
                repository.pageProvider = { request ->
                    requests += request.startIndex to request.limit
                    if (request.startIndex < retryOffset) {
                        Result.success(
                            PagedItems(
                                items = emptyList(),
                                totalCount = retryOffset + 1,
                                startIndex = request.startIndex,
                                receivedCount = request.limit,
                            ),
                        )
                    } else {
                        pagedLibrary(totalCount = retryOffset + 1)(request)
                    }
                }
                presenter.accept(
                    if (refreshWindow == 0) TvLibraryBrowseIntent.Load else TvLibraryBrowseIntent.RefreshSilently,
                )
                runCurrent()

                val stopped = presenter.state.value
                val expectedRequests = listOf(0 to secondOffset, secondOffset to 60, (secondOffset + 60) to 60)
                assertEquals(expectedRequests, requests)
                assertEquals(retryOffset, stopped.consumedOffset)
                assertTrue(stopped.items.isEmpty())
                assertFalse(stopped.isLoading)
                assertFalse(stopped.isLoadingMore)
                assertFalse(stopped.endReached)
                assertEquals(TvErrorKind.Server, stopped.error)

                presenter.accept(TvLibraryBrowseIntent.RefreshSilently)
                runCurrent()
                assertEquals(expectedRequests, requests)

                presenter.accept(TvLibraryBrowseIntent.Retry)
                runCurrent()

                val resumed = presenter.state.value
                assertEquals(expectedRequests + (retryOffset to 60), requests)
                assertEquals(listOf("item-$retryOffset"), resumed.items.map { it.id })
                assertEquals(retryOffset + 1, resumed.consumedOffset)
                assertTrue(resumed.endReached)
                assertNull(resumed.error)
                presenter.close()
            }
        }

    @Test
    fun loadMoreAppendsNextPageAndReachesEnd() =
        runTest {
            val repository = FakeTvMediaRepository(pageProvider = pagedLibrary(totalCount = 70))
            val presenter = presenter(repository)
            presenter.accept(TvLibraryBrowseIntent.Load)
            runCurrent()

            presenter.accept(TvLibraryBrowseIntent.LoadMoreIfNeeded(focusedIndex = presenter.state.value.items.size - 1))
            runCurrent()

            val state = presenter.state.value
            assertEquals(70, state.items.size)
            assertTrue(state.endReached)
            assertEquals("item-69", state.items.last().id)
            presenter.close()
        }

    @Test
    fun loadMoreFarFromEndIsIgnored() =
        runTest {
            val repository = FakeTvMediaRepository(pageProvider = pagedLibrary(totalCount = 100))
            val presenter = presenter(repository)
            presenter.accept(TvLibraryBrowseIntent.Load)
            runCurrent()

            presenter.accept(TvLibraryBrowseIntent.LoadMoreIfNeeded(focusedIndex = 0))
            runCurrent()

            assertEquals(60, presenter.state.value.items.size)
            presenter.close()
        }

    @Test
    fun pageFailureKeepsLoadedItemsAndSetsError() =
        runTest {
            var calls = 0
            val repository =
                FakeTvMediaRepository(
                    pageProvider = { request ->
                        calls += 1
                        if (calls == 1) {
                            pagedLibrary(totalCount = 100)(request)
                        } else {
                            Result.failure(IllegalStateException("down"))
                        }
                    },
                )
            val presenter = presenter(repository)
            presenter.accept(TvLibraryBrowseIntent.Load)
            runCurrent()

            presenter.accept(TvLibraryBrowseIntent.LoadMoreIfNeeded(focusedIndex = 59))
            runCurrent()

            val state = presenter.state.value
            assertEquals(60, state.items.size)
            assertEquals(TvErrorKind.Network, state.error)
            presenter.close()
        }

    private fun pagedLibrary(totalCount: Int): (com.jellyscope.core.domain.model.LibraryItemsRequest) -> Result<PagedItems> =
        { request ->
            val items =
                (request.startIndex until minOf(request.startIndex + request.limit, totalCount))
                    .map { index -> mediaItem(id = "item-$index") }
            Result.success(
                PagedItems(
                    items = items,
                    totalCount = totalCount,
                    startIndex = request.startIndex,
                ),
            )
        }

    private fun TestScope.presenter(repository: FakeTvMediaRepository): TvLibraryBrowsePresenter =
        object : LibrarySortStore {
            override fun savedSort(libraryKey: String): SavedLibrarySort? = null

            override suspend fun setSort(
                libraryKey: String,
                sortBy: LibrarySortBy,
                sortOrder: LibrarySortOrder,
            ) = Unit
        }.let { sortStore ->
            TvLibraryBrowsePresenter(
                session = testSession(),
                libraryId = "library-1",
                collectionType = LibraryCollectionType.Movies,
                getLibraryItems = GetLibraryItemsUseCase(repository),
                getLibraryFilters = GetLibraryFiltersUseCase(repository),
                getLibrarySort = GetLibrarySortUseCase(sortStore),
                setLibrarySort = SetLibrarySortAction(sortStore),
                imageUrlBuilder = JellyfinImageUrlBuilder(),
                dispatchers = testDispatchers(StandardTestDispatcher(testScheduler)),
            )
        }
}
