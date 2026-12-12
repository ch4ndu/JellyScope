// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv

import android.app.Application
import com.jellyscope.core.data.local.LogCollectionPreferenceStore
import com.jellyscope.core.data.local.PreviousRunFailurePlatform
import com.jellyscope.core.data.local.PreviousRunFailureStore
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.remote.ClientInfo
import com.jellyscope.core.di.androidCoreModule
import com.jellyscope.core.di.coreModuleWithDeferredLocalSubtitleSync
import com.jellyscope.core.di.downloadsModule
import com.jellyscope.core.di.startLocalSubtitleSync
import com.jellyscope.core.domain.platform.NativeDiagnosticLogSource
import com.jellyscope.core.domain.playback.DeviceProfileProvider
import com.jellyscope.core.domain.playback.PlaybackHealthGuidancePolicy
import com.jellyscope.core.download.DownloadLifecycleHost
import com.jellyscope.core.playback.AndroidLibVlcFontCache
import com.jellyscope.core.playback.androidPlaybackModule
import com.jellyscope.core.util.LogBufferStore
import com.jellyscope.core.util.configureApplicationLogWriters
import com.jellyscope.core.util.consumePreviousRunFailure
import com.jellyscope.core.util.installPreviousRunFailureHandler
import com.jellyscope.core.util.reportLatestAndroidProcessExit
import com.jellyscope.tv.watchnext.WatchNextScheduler
import com.jellyscope.ui.AppInfo
import com.jellyscope.ui.di.sharedUiModule
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.dsl.module
import java.util.concurrent.atomic.AtomicBoolean

class TvApplication : Application() {
    private val signedInWorkStarted = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()

        startKoin {
            androidContext(this@TvApplication)
            modules(
                androidCoreModule(
                    context = this@TvApplication,
                    developerOpenSubtitlesApiKey =
                        TvDeveloperConfig.OPEN_SUBTITLES_API_KEY.takeIf(String::isNotBlank),
                ),
                tvAppModule,
                downloadsModule,
                coreModuleWithDeferredLocalSubtitleSync(),
                androidPlaybackModule(this@TvApplication),
                sharedUiModule,
            )
        }
        val koin = GlobalContext.get()
        val applicationScope = koin.get<CoroutineScope>()
        val preferenceStore = koin.get<LogCollectionPreferenceStore>()
        val nativeDiagnosticLogSource = koin.get<NativeDiagnosticLogSource>()
        configureApplicationLogWriters(
            diagnosticsWriter = koin.get<LogBufferStore>().logWriter,
            preferenceStore = preferenceStore,
            applicationScope = applicationScope,
            isDebugBuild = BuildConfig.DEBUG,
        )
        if (!preferenceStore.enabled.value) {
            applicationScope.launch {
                runCatching { nativeDiagnosticLogSource.clear() }
            }
        }
        consumePreviousRunFailure(
            store = koin.get<PreviousRunFailureStore>(),
            preferenceStore = preferenceStore,
            logBufferStore = koin.get<LogBufferStore>(),
        )
        installPreviousRunFailureHandler(
            store = koin.get<PreviousRunFailureStore>(),
            platform = PreviousRunFailurePlatform.AndroidTv,
        )
        reportLatestAndroidProcessExit(
            context = this,
            preferenceStore = preferenceStore,
            applicationScope = applicationScope,
        )

        runCatching {
            val registry = koin.get<ServerScopedStoreRegistry>()
            koin.get<WatchNextScheduler>().registerStores(registry)
        }
    }

    internal fun startSignedInForegroundWork() {
        if (!signedInWorkStarted.compareAndSet(false, true)) return
        val koin = GlobalContext.get()
        val applicationScope = koin.get<CoroutineScope>()
        applicationScope.launch { koin.startLocalSubtitleSync() }
        applicationScope.launch { koin.get<DownloadLifecycleHost>().start() }
        applicationScope.launch { AndroidLibVlcFontCache.warmUp(this@TvApplication) }
        applicationScope.launch {
            runCatching { koin.get<HttpClient>() }
            runCatching { koin.get<DeviceProfileProvider>().capabilities() }
        }
    }
}

internal val tvAppModule =
    module {
        includes(tvUiPreferencesModule)
        single { WatchNextScheduler(androidContext(), MainActivity::class.java) }
        single { ClientInfo(versionName = BuildConfig.VERSION_NAME) }
        single { AppInfo(versionName = get<ClientInfo>().versionName) }
        single { PlaybackHealthGuidancePolicy.Actionable }
    }
