// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.util.Log
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo

/** Attached controls only; a rejected request remains pending until attachment. */
internal class LauncherFocus {
    private val attached = mutableMapOf<String, FocusRequester>()
    private var retainedTile: PinnableContainer? = null
    private var tilePin: PinnableContainer.PinnedHandle? = null
    var pending by mutableStateOf<String?>(null)
        private set
    private var focusedKey by mutableStateOf<String?>(null)
    private var remembered by mutableStateOf<String?>(null)
    val entryRequester = FocusRequester()
    val hasFocus: Boolean get() = focusedKey != null
    val current: String? get() = remembered

    fun request(key: String) {
        pending = key
        Log.i("Launcher", "stage=focus-handoff event=requested attached=${attached.containsKey(key)}")
        attempt(key)
    }

    fun cancel() {
        pending = null
    }

    fun isFocused(key: String): Boolean = focusedKey == key

    // Banner Back enters synchronously, even after pointer scrolling moves the tile offscreen.
    fun retainTile(container: PinnableContainer?) {
        if (retainedTile === container) return
        tilePin?.release()
        retainedTile = container
        tilePin = container?.pin()
    }

    fun releaseTile(container: PinnableContainer?) {
        if (retainedTile === container) retainTile(null)
    }

    // The caller owns group entry. A reveal must not grant a later attachment
    // permission to take focus from a drawer or media shelf.
    fun requestEntry(
        keys: List<String>,
        list: LazyListState,
    ): Boolean {
        val key = (pending ?: remembered)?.takeIf { it in keys } ?: keys.first()
        val requester = attached[key]
        if (requester == null) {
            list.requestScrollToItem(keys.indexOf(key))
            return false
        }
        val accepted = runCatching { requester.requestFocus() }.getOrDefault(false) || isFocused(key)
        if (accepted && list.layoutInfo.visibleItemsInfo.none { it.key == key }) {
            list.requestScrollToItem(keys.indexOf(key))
        }
        return accepted
    }

    fun requestTile(
        key: String,
        keys: List<String>,
        list: LazyListState,
    ) {
        if (isFocused(key)) {
            cancel()
            return
        }
        val staged = pending == key
        request(key)
        if (pending == key && !staged) {
            val index = keys.indexOf(key)
            if (index >= 0) list.requestScrollToItem(index)
        }
    }

    fun attach(
        key: String,
        requester: FocusRequester,
        windowFocused: Boolean,
    ) {
        attached[key] = requester
        if (windowFocused) attempt(key)
    }

    fun detach(
        key: String,
        requester: FocusRequester,
    ) {
        if (attached[key] !== requester) return
        attached.remove(key)
        blurred(key)
    }

    fun blurred(key: String) {
        if (focusedKey == key) focusedKey = null
    }

    fun focused(key: String) {
        focusedKey = key
        remembered = key
        if (pending == key) {
            pending = null
            Log.i("Launcher", "stage=focus-handoff event=applied")
        }
    }

    private fun attempt(key: String) {
        if (pending == key) {
            val accepted = runCatching { attached[key]?.requestFocus() ?: false }.getOrDefault(false)
            // A container's onEnter may redirect and clear this request itself.
            // Do not reinstate it just because the outer request was redirected.
            if (accepted && focusedKey == key) {
                pending = null
            }
        }
    }

    companion object {
        val saver =
            listSaver<LauncherFocus, String>(
                save = { focus -> listOf(focus.remembered.orEmpty()) },
                restore = { saved -> LauncherFocus().apply { remembered = saved.firstOrNull()?.takeIf(String::isNotEmpty) } },
            )
    }
}

internal fun Modifier.launcherFocusScope(
    focus: LauncherFocus,
    keys: List<String>,
    list: LazyListState,
    available: Boolean,
): Modifier =
    focusRequester(focus.entryRequester)
        .focusProperties {
            onEnter = {
                if (!available || !focus.requestEntry(keys, list)) cancelFocusChange()
            }
            onExit = { focus.cancel() }
        }.focusGroup()

internal fun Modifier.launcherFocus(
    focus: LauncherFocus,
    key: String,
): Modifier =
    composed {
        val windowInfo = LocalWindowInfo.current
        val requester = remember(focus, key) { FocusRequester() }
        DisposableEffect(focus, key) { onDispose { focus.detach(key, requester) } }
        focusRequester(requester)
            .onGloballyPositioned { focus.attach(key, requester, windowInfo.isWindowFocused) }
            .onFocusChanged {
                if (it.isFocused && windowInfo.isWindowFocused) {
                    focus.focused(key)
                } else {
                    focus.blurred(key)
                }
            }
    }
