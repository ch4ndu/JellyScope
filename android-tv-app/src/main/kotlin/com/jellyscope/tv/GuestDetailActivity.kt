// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.jellyscope.tv.ui.TvSafeAreaContent
import com.jellyscope.ui.demo.DemoPreviewHost
import com.jellyscope.ui.theme.JellyScopeTheme

/** A guest detail in the caller's task, independent of the TV app's main Activity and session. */
class GuestDetailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action != Intent.ACTION_VIEW) {
            tvPlaybackLinkLogger.i { "stage=demo-detail event=rejected reason=invalid-link" }
            finish()
            return
        }
        val titleId = guestDetailId(intent.action, intent.dataString)
        tvPlaybackLinkLogger.i { "stage=demo-detail event=received" }
        enableEdgeToEdge()
        setContent {
            JellyScopeTheme {
                TvSafeAreaContent {
                    DemoPreviewHost(titleId = titleId, onClose = ::finish, dpad = true) { visit, item, close ->
                        TvLoggedInApp(TvAppEntry.Demo(visit, onExit = close, previewItem = item))
                    }
                }
            }
        }
    }
}

// Match the encoded form so alternate spellings and empty path segments cannot alias a title.
private val guestDetailUri = Regex("jellyscope://demo/([A-Za-z0-9_-]{1,128})")

internal fun guestDetailId(
    action: String?,
    uri: String?,
): String? {
    if (action != Intent.ACTION_VIEW || uri == null) return null
    return guestDetailUri.matchEntire(uri)?.groupValues?.get(1)
}
