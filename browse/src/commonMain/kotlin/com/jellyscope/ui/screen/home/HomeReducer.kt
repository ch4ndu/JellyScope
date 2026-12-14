// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.home

internal sealed interface HomeChange {
    data object Reset : HomeChange

    data class RowUpdated(
        val row: HomeRow,
        val state: RowState,
        val generation: Int,
        val featured: RowState? = null,
    ) : HomeChange
}

internal fun reduceHome(
    current: HomeUiState,
    change: HomeChange,
    generations: Map<HomeRow, Int>,
): HomeUiState =
    when (change) {
        HomeChange.Reset -> HomeUiState()
        is HomeChange.RowUpdated -> {
            val previous = current.rowState(change.row)
            val sameRow = previous == change.state
            val sameFeatured = change.featured == null || change.featured == current.featured
            if (generations[change.row] != change.generation || (sameRow && sameFeatured)) {
                current
            } else {
                when (change.row) {
                    HomeRow.ContinueWatching -> current.copy(continueWatching = change.state)
                    HomeRow.NextUp -> current.copy(nextUp = change.state)
                    HomeRow.RecentlyAdded -> {
                        val featured = change.featured ?: change.state.toFeaturedState()
                        current.copy(
                            recentlyAdded = if (sameRow) previous else change.state,
                            featured = if (featured == current.featured) current.featured else featured,
                        )
                    }
                    HomeRow.Favorites -> current.copy(favorites = change.state)
                }
            }
        }
    }

private fun RowState.toFeaturedState(): RowState =
    when (this) {
        is RowState.Content -> RowState.Content(items.take(HOME_FEATURED_ITEM_LIMIT))
        RowState.Empty -> RowState.Empty
        RowState.Error -> RowState.Error
        RowState.Loading -> RowState.Loading
    }

internal const val HOME_FEATURED_ITEM_LIMIT = 5
