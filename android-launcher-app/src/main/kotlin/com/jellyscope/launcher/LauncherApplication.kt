// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import android.app.Application
import com.jellyscope.core.data.local.LogCollectionPreferenceStore
import com.jellyscope.core.data.local.PreviousRunFailurePlatform
import com.jellyscope.core.data.local.PreviousRunFailureStore
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.local.SessionStore
import com.jellyscope.core.data.local.WatchNextSyncStore
import com.jellyscope.core.data.remote.configureJellyfinApi
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.di.androidCoreModule
import com.jellyscope.core.di.coreModuleWithDeferredLocalSubtitleSync
import com.jellyscope.core.di.downloadsModule
import com.jellyscope.core.di.startLocalSubtitleSync
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.platform.NativeDiagnosticLogSource
import com.jellyscope.core.download.DownloadLifecycleHost
import com.jellyscope.core.playback.AndroidLibVlcFontCache
import com.jellyscope.core.playback.androidPlaybackModule
import com.jellyscope.core.util.LogBufferStore
import com.jellyscope.core.util.configureApplicationLogWriters
import com.jellyscope.core.util.consumePreviousRunFailure
import com.jellyscope.core.util.installPreviousRunFailureHandler
import com.jellyscope.core.util.reportLatestAndroidProcessExit
import com.jellyscope.tv.tvUiPreferencesModule
import com.jellyscope.tv.watchnext.WatchNextScheduler
import com.jellyscope.ui.di.sharedUiModule
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import java.util.concurrent.atomic.AtomicBoolean

class LauncherApplication : Application() {
    private val signedInWorkStarted = AtomicBoolean(false)

    // WorkManager can run with no Activity. While one owns a demo visit, use its actual state.
    @Volatile
    internal var activityState: StateFlow<LauncherUiState>? = null

    override fun onCreate() {
        super.onCreate()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val koin =
            startKoin {
                androidContext(this@LauncherApplication)
                modules(
                    androidCoreModule(this@LauncherApplication),
                    coreModuleWithDeferredLocalSubtitleSync(::launcherApiClient, preserveForbiddenStatus = true),
                    downloadsModule { account ->
                        val active = get<SessionRepository>().sessionState.value as? SessionState.LoggedIn
                        active != null &&
                            active.session.accountIdentity() == account &&
                            !active.session.onlineAccessRejected &&
                            active.session.enableContentDownloading &&
                            !get<LauncherAccountStoreCleaner>().isCleanupPending &&
                            get<LauncherMediaRepository>().rejectedSession.value != LauncherBoundary(account, active.boundaryEpoch)
                    },
                    androidPlaybackModule(this@LauncherApplication),
                    sharedUiModule,
                    tvUiPreferencesModule,
                    launcherTvModule(this@LauncherApplication, scope),
                )
            }.koin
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

        // Register the existing launcher cleanup owners before session restoration starts.
        val registry = koin.get<ServerScopedStoreRegistry>()
        registry.register(koin.get<WatchNextSyncStore>())
        koin.get<WatchNextScheduler>().registerStores(registry) { account ->
            koin.get<SessionStore>().readAccounts().any { it.serverId == account.serverId && it.userId == account.userId }
        }
        koin.get<LauncherSeerrConnection>()
        koin.get<LauncherMediaRepository>()
        scope.launch {
            koin.get<SessionRepository>().sessionState.collect { state ->
                try {
                    when (state) {
                        is SessionState.LoggedIn -> LauncherRefreshScheduler.schedule(this@LauncherApplication)
                        is SessionState.LoggedOut -> LauncherRefreshScheduler.cancel(this@LauncherApplication)
                        SessionState.Restoring -> Unit
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    launcherFailure("refresh-schedule", failure)
                }
            }
        }
    }

    internal suspend fun startSignedInForegroundWork(online: Boolean) {
        val koin = GlobalContext.get()
        if (signedInWorkStarted.compareAndSet(false, true)) {
            val scope = koin.get<CoroutineScope>()
            scope.launch { koin.get<DownloadLifecycleHost>().start() }
            scope.launch { AndroidLibVlcFontCache.warmUp(this@LauncherApplication) }
        }
        if (online) withContext(Dispatchers.Default) { koin.startLocalSubtitleSync() }
    }

    internal fun permitsOnlineMedia(owner: SessionState.LoggedIn): Boolean {
        val koin = GlobalContext.get()
        val current = koin.get<SessionRepository>().sessionState.value as? SessionState.LoggedIn ?: return false
        val boundary = LauncherBoundary(owner.session.accountIdentity(), owner.boundaryEpoch)
        return current.boundaryEpoch == boundary.epoch &&
            current.session.accountIdentity() == boundary.account &&
            !current.session.onlineAccessRejected &&
            activityState?.value?.demoVisit == null &&
            !koin.get<LauncherAccountStoreCleaner>().isCleanupPending &&
            koin.get<LauncherMediaRepository>().rejectedSession.value != boundary
    }
}

internal fun launcherApiClient() =
    HttpClient(OkHttp) {
        configureJellyfinApi(followRedirects = false, enableHttpLogging = false)
        engine {
            config {
                followRedirects(false)
                followSslRedirects(false)
            }
        }
    }
