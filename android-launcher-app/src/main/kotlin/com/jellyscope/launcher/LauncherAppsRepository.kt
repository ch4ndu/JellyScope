// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

internal class LauncherAppsRepository(
    context: Context,
    private val json: Json,
) {
    private val resources = context.resources
    private val packageManager = context.packageManager
    private val ownPackage = context.packageName
    private val preferences = context.getSharedPreferences("launcher-device-pins", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val _state = MutableStateFlow(LauncherAppsState())
    val state = _state.asStateFlow()
    private var committedOrder: List<String>? = null

    private var catalogConfiguration: Configuration? = null
    private var artworkRevisions = emptyMap<String, ArtworkRevision>()

    private data class ArtworkRevision(
        val updatedAt: Long,
        val version: Long,
        val source: String?,
        val activityBanner: Int,
        val applicationBanner: Int,
        val resolvedIcon: Int,
        val activityIcon: Int,
        val applicationIcon: Int,
    )

    @Suppress("DEPRECATION")
    suspend fun refresh() =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val tv = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
                val normal = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                val configuration = Configuration(resources.configuration)
                val previous =
                    if (configuration == catalogConfiguration) {
                        _state.value.catalog.associateBy { it.componentKey }
                    } else {
                        emptyMap()
                    }
                val revisions = mutableMapOf<String, ArtworkRevision>()
                val catalog =
                    (tv + normal)
                        .map { it.activityInfo.packageName }
                        .distinct()
                        .mapNotNull { packageName ->
                            val intent = preferredLaunchIntent(packageName) ?: return@mapNotNull null
                            packageManager.resolveActivity(intent, 0)?.let { app(it, previous, revisions) }
                        }.sortedWith(compareBy<LauncherApp> { it.label.lowercase(Locale.getDefault()) }.thenBy { it.componentKey })
                val available = catalog.associateBy { it.componentKey }
                // Capture the durable source before Editor.commit can change the
                // preferences' in-memory map even when its disk write fails.
                val source = committedOrder ?: storedOrder().also { committedOrder = it }
                val surviving = source.distinct().filter { it in available }
                val order = surviving + catalog.map { it.componentKey }.filter { it !in surviving }
                val ordered = order.mapNotNull(available::get)
                catalogConfiguration = configuration
                artworkRevisions = revisions
                try {
                    persist(order)
                    committedOrder = order
                    _state.value = LauncherAppsState(ordered, loaded = true)
                } catch (failure: Exception) {
                    // Discovery remains usable; only a successful commit changes authority.
                    launcherFailure("app-order-refresh-save", failure)
                    _state.value = LauncherAppsState(ordered, durable = false, loaded = true)
                }
            }
        }

    suspend fun move(
        key: String,
        delta: Int,
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val candidate = _state.value.catalog.toMutableList()
            val index = candidate.indexOfFirst { it.componentKey == key }
            check(index >= 0)
            val destination = index + delta
            if (destination !in candidate.indices || delta !in listOf(-1, 1)) return@withLock
            candidate.add(destination, candidate.removeAt(index))
            val order = candidate.map { it.componentKey }
            // Also makes a previously non-durable refresh snapshot durable.
            persist(order)
            committedOrder = order
            _state.value = LauncherAppsState(candidate, loaded = true)
        }
    }

    @Suppress("DEPRECATION")
    suspend fun launchIntent(key: String): Intent? =
        withContext(Dispatchers.IO) {
            val component = ComponentName.unflattenFromString(key)
            if (component == null || component.packageName == ownPackage) {
                launcherLogger.i { "stage=app-resolve event=rejected reason=invalid-component" }
                return@withContext null
            }
            try {
                val intent = preferredLaunchIntent(component.packageName)
                if (intent == null || intent.component != component) {
                    launcherLogger.i { "stage=app-resolve event=rejected reason=stale-component" }
                    return@withContext null
                }
                val activity = packageManager.resolveActivity(intent, 0)?.activityInfo
                if (activity == null || !activity.isLaunchable() || ComponentName(activity.packageName, activity.name) != component) {
                    launcherLogger.i { "stage=app-resolve event=rejected reason=unavailable-component" }
                    return@withContext null
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } catch (failure: SecurityException) {
                launcherFailure("app-resolve", failure)
                null
            }
        }

    private fun preferredLaunchIntent(packageName: String): Intent? =
        packageManager.getLeanbackLaunchIntentForPackage(packageName) ?: packageManager.getLaunchIntentForPackage(packageName)

    private fun ActivityInfo.isLaunchable(): Boolean = packageName != ownPackage && enabled && applicationInfo.enabled && exported

    private fun storedOrder(): List<String> =
        try {
            val key = if (preferences.contains("app-order-v1")) "app-order-v1" else "pins"
            json.decodeFromString<List<String>>(preferences.getString(key, "[]").orEmpty())
        } catch (failure: Exception) {
            launcherFailure("app-order-read", failure)
            emptyList()
        }

    private fun persist(order: List<String>) {
        check(preferences.edit().putString("app-order-v1", json.encodeToString(order)).commit())
    }

    private fun app(
        info: ResolveInfo,
        previous: Map<String, LauncherApp>,
        revisions: MutableMap<String, ArtworkRevision>,
    ): LauncherApp? {
        val activity = info.activityInfo
        if (!activity.isLaunchable()) return null
        val component = ComponentName(activity.packageName, activity.name).flattenToString()
        val label =
            try {
                info
                    .loadLabel(packageManager)
                    .toString()
                    .takeIf(String::isNotBlank)
                    ?.take(200)
                    ?: activity.packageName
            } catch (failure: Exception) {
                launcherFailure("app-label", failure)
                activity.packageName
            }
        val revision = artworkRevision(info)
        val existing = previous[component]
        if (existing != null && revision != null && revision == artworkRevisions[component]) {
            revisions[component] = revision
            return if (existing.label == label) existing else existing.copy(label = label)
        }

        val application = activity.applicationInfo
        var complete = true

        fun loadBanner(
            resource: Int,
            stage: String,
        ): ImageBitmap? {
            if (resource == 0) return null
            val image =
                try {
                    packageManager.getDrawable(activity.packageName, resource, application)?.raster(320, 180)
                } catch (failure: Exception) {
                    launcherFailure(stage, failure)
                    null
                }
            // A lower-priority fallback must not hide a failed resource on the next refresh.
            if (image == null) complete = false
            return image
        }

        fun loadIcon(): Drawable {
            val preferred = info.iconResource
            if (preferred == 0 || revision == null || !complete) {
                complete = false
                return info.loadIcon(packageManager)
            }
            // ResolveInfo.loadIcon can silently substitute a lower-priority icon.
            for (resource in listOf(preferred, activity.icon, application.icon).distinct()) {
                if (resource == 0) continue
                val drawable =
                    try {
                        packageManager.getDrawable(activity.packageName, resource, application)
                    } catch (failure: Exception) {
                        launcherFailure("app-icon", failure)
                        null
                    }
                if (drawable != null) return packageManager.getUserBadgedIcon(drawable, Process.myUserHandle())
                complete = false
            }
            return packageManager.getUserBadgedIcon(packageManager.defaultActivityIcon, Process.myUserHandle())
        }

        val banner = loadBanner(activity.banner, "app-banner") ?: loadBanner(application.banner, "application-banner")
        val icon =
            if (banner == null) {
                try {
                    loadIcon().raster(96, 96)
                } catch (failure: Exception) {
                    launcherFailure("app-icon", failure)
                    null
                }
            } else {
                null
            }
        if (revision != null && complete && (banner != null || icon != null)) revisions[component] = revision
        return LauncherApp(component, label, icon, banner)
    }

    @Suppress("DEPRECATION")
    private fun artworkRevision(info: ResolveInfo): ArtworkRevision? {
        val activity = info.activityInfo
        val application = activity.applicationInfo
        // A replacement can retain the version code and every drawable ID.
        val pkg =
            try {
                packageManager.getPackageInfo(activity.packageName, 0)
            } catch (failure: PackageManager.NameNotFoundException) {
                launcherFailure("app-revision", failure)
                return null
            } catch (failure: SecurityException) {
                launcherFailure("app-revision", failure)
                return null
            }
        if (pkg.lastUpdateTime <= 0 || pkg.applicationInfo?.sourceDir != application.sourceDir) return null
        if (info.resolvePackageName != null && info.resolvePackageName != activity.packageName) return null
        return ArtworkRevision(
            updatedAt = pkg.lastUpdateTime,
            version = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong(),
            source = application.sourceDir,
            activityBanner = activity.banner,
            applicationBanner = application.banner,
            resolvedIcon = info.iconResource,
            activityIcon = activity.icon,
            applicationIcon = application.icon,
        )
    }

    private fun Drawable.raster(
        width: Int,
        height: Int,
    ): ImageBitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val scale = minOf(width.toFloat() / intrinsicWidth.coerceAtLeast(1), height.toFloat() / intrinsicHeight.coerceAtLeast(1))
        val drawWidth = if (intrinsicWidth > 0) (intrinsicWidth * scale).toInt().coerceAtLeast(1) else width
        val drawHeight = if (intrinsicHeight > 0) (intrinsicHeight * scale).toInt().coerceAtLeast(1) else height
        val canvas = Canvas(bitmap)
        canvas.translate((width - drawWidth) / 2f, (height - drawHeight) / 2f)
        setBounds(0, 0, drawWidth, drawHeight)
        draw(canvas)
        return bitmap.asImageBitmap()
    }
}
