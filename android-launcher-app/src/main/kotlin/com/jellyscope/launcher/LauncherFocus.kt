// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.util.Log
import androidx.compose.foundation.focusGroup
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo

/** Attached controls only; a rejected request remains pending until attachment. */
internal class LauncherFocus {
    private val attached = mutableMapOf<String, FocusRequester>()
    private var pending by mutableStateOf<String?>(null)
    private var focusedKey by mutableStateOf<String?>(null)
    private var remembered by mutableStateOf<String?>(null)
    var enabled by mutableStateOf(true)
    val entryRequester = FocusRequester()
    val hasFocus: Boolean get() = focusedKey != null
    val current: String? get() = remembered

    fun request(key: String) {
        if (!enabled) return
        pending = key
        Log.i("Launcher", "stage=focus-handoff event=requested attached=${attached.containsKey(key)}")
        attempt(key)
    }

    fun requestEntry(fallbackKeys: List<String>): Boolean {
        if (!enabled) return false
        val candidates = (listOfNotNull(pending, remembered).filter { it in fallbackKeys } + fallbackKeys).distinct()
        val accepted = candidates.firstOrNull { key -> runCatching { attached[key]?.requestFocus() ?: false }.getOrDefault(false) }
        if (accepted != null && accepted == pending) pending = null
        return accepted != null
    }

    fun attach(
        key: String,
        requester: FocusRequester,
    ) {
        if (attached[key] !== requester) attached[key] = requester
        attempt(key)
    }

    fun detach(key: String) {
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
        if (enabled && pending == key) {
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
    fallbackKeys: () -> List<String>,
): Modifier =
    focusRequester(focus.entryRequester)
        .focusProperties {
            onEnter = { if (!focus.requestEntry(fallbackKeys())) cancelFocusChange() }
        }.focusGroup()

internal fun Modifier.launcherFocus(
    focus: LauncherFocus,
    key: String,
): Modifier =
    composed {
        val windowInfo = LocalWindowInfo.current
        val requester = remember(focus, key) { FocusRequester() }
        DisposableEffect(focus, key) { onDispose { focus.detach(key) } }
        focusProperties { if (!focus.enabled) canFocus = false }
            .focusRequester(requester)
            .onGloballyPositioned { focus.attach(key, requester) }
            .onFocusChanged {
                if (it.isFocused && windowInfo.isWindowFocused) {
                    focus.focused(key)
                } else {
                    focus.blurred(key)
                }
            }
    }
