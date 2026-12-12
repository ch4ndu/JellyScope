// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.demo

import com.jellyscope.core.data.local.GridSortStore
import com.jellyscope.core.data.local.LibrarySortStore
import com.jellyscope.core.data.local.LibraryViewPreferencesStore
import com.jellyscope.core.data.local.SavedLibrarySort
import com.jellyscope.core.domain.model.LibraryInnerView
import com.jellyscope.core.domain.model.LibrarySortBy
import com.jellyscope.core.domain.model.LibrarySortOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The ordinary library and grid presenters may remember choices only for the lifetime of this visit. */
class DemoBrowsePreferences internal constructor() {
    val views: LibraryViewPreferencesStore =
        object : LibraryViewPreferencesStore {
            private val rememberView = MutableStateFlow(true)
            private val libraries = MutableStateFlow(emptyMap<String, String>())
            private val selectedViews = MutableStateFlow(emptyMap<String, LibraryInnerView>())
            override val rememberLastView = rememberView.asStateFlow()

            override fun lastLibraryId(accountKey: String) = libraries.value[accountKey]

            override fun savedView(libraryKey: String) = selectedViews.value[libraryKey]

            override suspend fun setRememberLastView(enabled: Boolean) {
                rememberView.value = enabled
            }

            override suspend fun setLastLibraryId(
                accountKey: String,
                libraryId: String,
            ) {
                libraries.update { it + (accountKey to libraryId) }
            }

            override suspend fun setSavedView(
                libraryKey: String,
                view: LibraryInnerView,
            ) {
                selectedViews.update { it + (libraryKey to view) }
            }
        }

    val librarySort: LibrarySortStore =
        object : LibrarySortStore {
            private val sorts = MutableStateFlow(emptyMap<String, SavedLibrarySort>())

            override fun savedSort(libraryKey: String) =
                sorts.value[libraryKey] ?: SavedLibrarySort(LibrarySortBy.Random, LibrarySortOrder.Ascending)

            override suspend fun setSort(
                libraryKey: String,
                sortBy: LibrarySortBy,
                sortOrder: LibrarySortOrder,
            ) {
                sorts.update { it + (libraryKey to SavedLibrarySort(sortBy, sortOrder)) }
            }
        }

    val gridSort: GridSortStore =
        object : GridSortStore {
            private val sorts = MutableStateFlow(emptyMap<String, String>())

            override fun savedSort(gridKey: String) = sorts.value[gridKey]

            override suspend fun setSort(
                gridKey: String,
                sortName: String,
            ) {
                sorts.update { it + (gridKey to sortName) }
            }
        }
}
