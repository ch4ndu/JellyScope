// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.jellyscope.tv.ui.focus.TvRouteEntryId

internal typealias TvDetailEntryStore = TvRouteViewModelStore<TvRouteEntryId>

/** Detail owns a model per entry. Series and Season share one per series across the stack and outgoing renders. */
internal class TvRouteViewModelStore<K : Any>(
    private val ownerFactory: () -> ViewModelStoreOwner = { TvEntryViewModelStoreOwner() },
) {
    private val owners = mutableMapOf<K, ViewModelStoreOwner>()
    private val renderedEntryCounts = mutableMapOf<K, Int>()
    private var retainedEntryIds = emptySet<K>()

    fun ownerFor(entryId: K): ViewModelStoreOwner = owners.getOrPut(entryId, ownerFactory)

    @Composable
    fun renderedOwner(entryId: K): ViewModelStoreOwner {
        DisposableEffect(this, entryId) {
            onEntryRendered(entryId)
            onDispose { onEntryDisposed(entryId) }
        }
        return ownerFor(entryId)
    }

    fun updateRetainedEntries(entryIds: Set<K>) {
        retainedEntryIds = entryIds
        owners.keys.filter { it !in entryIds && it !in renderedEntryCounts }.forEach { owners.remove(it)?.viewModelStore?.clear() }
    }

    fun onEntryRendered(entryId: K) {
        renderedEntryCounts[entryId] = renderedEntryCounts.getOrElse(entryId) { 0 } + 1
    }

    fun onEntryDisposed(entryId: K) {
        val remaining = renderedEntryCounts.getOrElse(entryId) { 0 } - 1
        if (remaining > 0) {
            renderedEntryCounts[entryId] = remaining
        } else {
            renderedEntryCounts.remove(entryId)
            // Other incoming owners may still be waiting for their render effects to run.
            if (entryId !in retainedEntryIds) owners.remove(entryId)?.viewModelStore?.clear()
        }
    }

    fun clear() {
        owners.values.forEach { owner -> owner.viewModelStore.clear() }
        owners.clear()
        renderedEntryCounts.clear()
        retainedEntryIds = emptySet()
    }

    internal fun contains(entryId: K): Boolean = entryId in owners
}

private class TvEntryViewModelStoreOwner : ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()
}
