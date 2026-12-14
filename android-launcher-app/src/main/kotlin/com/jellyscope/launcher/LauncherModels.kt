// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import java.security.MessageDigest

internal const val HOME_CONTENT = "home:content"
internal const val SYSTEM_SETTINGS_KEY = "apps:system-settings"

// Signed-in navigation belongs to TvLoggedInApp.
internal enum class LauncherTab { Home, Seerr, Settings }

internal data class LauncherBoundary(
    val account: AccountIdentity,
    val epoch: Long,
) {
    val key: String get() = "${launcherAccountKey(account)}:$epoch"
}

internal data class LauncherApp(
    val componentKey: String,
    val label: String,
    val icon: ImageBitmap?,
    val banner: ImageBitmap? = null,
)

internal data class LauncherAppTarget(
    val componentKey: String,
    val anchor: Rect,
)

internal sealed interface LauncherAppEdit {
    data class Menu(
        val target: LauncherAppTarget,
    ) : LauncherAppEdit

    data class Moving(
        val componentKey: String,
    ) : LauncherAppEdit
}

internal sealed interface LauncherAppFocusTarget {
    val generation: Int

    data class App(
        val componentKey: String,
        override val generation: Int,
    ) : LauncherAppFocusTarget {
        val key: String
            get() = "apps:$componentKey"
    }

    data class SignIn(
        override val generation: Int,
    ) : LauncherAppFocusTarget

    data class HomeContent(
        override val generation: Int,
    ) : LauncherAppFocusTarget
}

internal data class LauncherAppsState(
    val catalog: List<LauncherApp> = emptyList(),
    val durable: Boolean = true,
    val loaded: Boolean = false,
)

internal enum class LauncherRoute { Home, Login }

internal enum class LauncherDialog {
    SystemSettings,
    HomeSettings,
    HomeSettingsUnavailable,
    AppUnavailable,
    CleanupFailed,
}

internal data class LauncherUiState(
    val route: LauncherRoute = LauncherRoute.Home,
    val restoring: Boolean = true,
    val signedIn: Boolean = false,
    val onlineAccessRejected: Boolean = false,
    val serverUrl: String = "",
    val boundaryKey: String? = null,
    val demoActive: Boolean = false,
    val presentationGeneration: Long = 0,
    val apps: LauncherAppsState = LauncherAppsState(),
    val busy: Boolean = false,
    val cleanupPending: Boolean = false,
    val maxParentalRating: Int? = null,
    val dialog: LauncherDialog? = null,
    val focusGeneration: Int = 0,
    val homeResetGeneration: Int = 0,
    val homeInvoker: String = HOME_CONTENT,
    val selectedTab: LauncherTab = LauncherTab.Home,
    val loginVisit: Int = 0,
    val appEdit: LauncherAppEdit? = null,
    val appEditEpoch: Int = 0,
    val appFocusTarget: LauncherAppFocusTarget? = null,
    val orderWriting: Boolean = false,
) {
    val backgroundSuppressed: Boolean
        get() = route != LauncherRoute.Home || appEdit is LauncherAppEdit.Menu || dialog != null

    val canTryDemo: Boolean
        get() = !backgroundSuppressed && !demoActive && !busy && !restoring && appEdit == null
}

internal data class LauncherHostState(
    val signedIn: Boolean,
    val boundaryKey: String?,
    val cleanupPending: Boolean,
    val demoActive: Boolean,
    val presentationGeneration: Long,
    val homeResetGeneration: Int,
    val route: LauncherRoute,
    val loginVisit: Int,
    val dialogVisible: Boolean,
    val backgroundSuppressed: Boolean,
    val editing: Boolean,
    val returnTarget: LauncherAppFocusTarget.SignIn?,
)

internal data class LauncherAppsRowState(
    val apps: LauncherAppsState,
    val appEdit: LauncherAppEdit?,
    val appEditEpoch: Int,
    val appFocusTarget: LauncherAppFocusTarget?,
    val orderWriting: Boolean,
    val backgroundSuppressed: Boolean,
)

internal fun launcherHash(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal fun launcherAccountKey(account: AccountIdentity): String =
    launcherHash("${account.serverId.length}:${account.serverId}${account.userId}")

internal val launcherLogger = diagnosticLogger(DiagnosticTag.MediaRepository)

internal fun launcherFailure(
    stage: String,
    throwable: Throwable,
) {
    launcherLogger.w { formatSafeFailureDiagnostic(stage, "failed", throwable) }
}
