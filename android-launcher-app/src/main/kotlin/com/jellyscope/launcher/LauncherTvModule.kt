// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import com.jellyscope.core.data.local.AccountStoreCleaner
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.remote.AuthHeaderProvider
import com.jellyscope.core.data.remote.ClientInfo
import com.jellyscope.core.data.remote.JellyfinApiException
import com.jellyscope.core.data.remote.SessionAuthHeaderProvider
import com.jellyscope.core.data.repository.AuthRepository
import com.jellyscope.core.data.repository.MediaRepository
import com.jellyscope.core.data.repository.SessionRepository
import com.jellyscope.core.domain.action.BeginSeerrQuickConnectAction
import com.jellyscope.core.domain.action.CancelSeerrAuthenticationAction
import com.jellyscope.core.domain.action.CompleteSeerrQuickConnectAction
import com.jellyscope.core.domain.action.ConnectSeerrAction
import com.jellyscope.core.domain.action.DisconnectSeerrAction
import com.jellyscope.core.domain.action.ReconcileSeerrRequestAction
import com.jellyscope.core.domain.action.RequestSeerrMediaAction
import com.jellyscope.core.domain.action.RestoreSeerrConnectionAction
import com.jellyscope.core.domain.action.ValidateSeerrServiceAction
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.playback.PlaybackHealthGuidancePolicy
import com.jellyscope.core.domain.usecase.GetSeerrCatalogUseCase
import com.jellyscope.core.domain.usecase.GetSeerrConnectionUseCase
import com.jellyscope.core.domain.usecase.GetSeerrDetailUseCase
import com.jellyscope.core.domain.usecase.GetSeerrPersonUseCase
import com.jellyscope.core.domain.usecase.GetSeerrRequestsUseCase
import com.jellyscope.core.domain.usecase.GetSeerrSimilarUseCase
import com.jellyscope.core.domain.usecase.ResolveSeerrLibraryItemUseCase
import com.jellyscope.core.domain.usecase.ValidateSeerrPublicationUseCase
import com.jellyscope.tv.watchnext.WatchNextScheduler
import com.jellyscope.ui.AppInfo
import com.jellyscope.ui.screen.seerr.SeerrViewModel
import kotlinx.coroutines.CoroutineScope
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.util.concurrent.atomic.AtomicBoolean

internal fun launcherTvModule(
    context: LauncherApplication,
    scope: CoroutineScope,
) = module {
    single { ClientInfo(BuildConfig.VERSION_NAME, "JellyScope Launcher") }
    single { WatchNextScheduler(context, MainActivity::class.java, context::permitsOnlineMedia) }
    single<AuthHeaderProvider> {
        val headers = SessionAuthHeaderProvider(get(), get(), get())
        object : AuthHeaderProvider {
            override suspend fun authHeader(token: String?): String {
                if (token == null) return headers.authHeader(null)
                val sessions = get<SessionRepository>()
                val owner = sessions.sessionState.value as? SessionState.LoggedIn ?: throw JellyfinApiException.Unauthorized
                val media = get<LauncherMediaRepository>()
                if (owner.session.accessToken != token || media.isRejected(owner)) throw JellyfinApiException.Unauthorized
                val header = headers.authHeader(token)
                val active = sessions.sessionState.value as? SessionState.LoggedIn ?: throw JellyfinApiException.Unauthorized
                if (active.boundaryEpoch != owner.boundaryEpoch || active.session.accessToken != token || media.isRejected(active)) {
                    throw JellyfinApiException.Unauthorized
                }
                return header
            }
        }
    }
    single { AppInfo(versionName = get<ClientInfo>().versionName) }
    single { PlaybackHealthGuidancePolicy.Actionable }
    single { LauncherSnapshotStore(context, get(), get()) }
    single { LauncherImages(context, get(), get()) }
    single {
        LauncherAccountStoreCleaner(
            sessionStore = get(),
            registry = get(),
            removals = get(),
            persistent = get(),
            snapshots = get(),
            images = get(),
        ).also {
            get<ServerScopedStoreRegistry>().register(it.runtimeCaches)
        }
    }
    single<AccountStoreCleaner> { get<LauncherAccountStoreCleaner>() }
    single {
        LauncherSeerrConnection(
            secureStore = get(),
            json = get(),
            linked = get(),
            sessionStore = get(),
            sessions = { get<SessionRepository>().sessionState },
            refreshLinkedPolicy = { state -> get<AuthRepository>().refreshParentalRating(state.session, state.boundaryEpoch) },
            registry = get(),
            cleaner = get(),
            lookupLibraryItem = { id -> get<MediaRepository>().getItemDetail(id).getOrNull() },
            scope = scope,
        )
    }
    single { LauncherConfigurationRepository(get(), get(), get()) }
    single {
        LauncherMediaRepository(
            api = get(),
            sessions = get(),
            registry = get(),
            snapshots = get(),
            images = get(),
            configurations = get(),
            downloads = get(),
            scope = scope,
        )
    }
    single { LauncherAppsRepository(context, get()) }
    single { LauncherPreferences(context, scope) }
    viewModel { parameters ->
        val session = parameters.getOrNull<Session>()
        val owner = session?.let { SeerrOwner(it.accountIdentity(), parameters.get<Long>()) } ?: parameters.get<SeerrOwner>()
        val current: () -> Boolean =
            if (session == null) {
                parameters.get()
            } else {
                val sessions = get<SessionRepository>()
                val media = get<LauncherMediaRepository>()
                val allowed = {
                    val active = sessions.sessionState.value as? SessionState.LoggedIn
                    active != null &&
                        active.boundaryEpoch == owner.boundaryEpoch &&
                        active.session.accountIdentity() == owner.account &&
                        !media.isRejected(active)
                }
                allowed
            }
        val open = AtomicBoolean(true)
        val visitCurrent = { open.get() && current() }
        val repository = get<LauncherSeerrConnection>().forPresentation(owner, visitCurrent)
        SeerrViewModel(
            owner = owner,
            session = session,
            getConnection = GetSeerrConnectionUseCase(repository),
            getCatalog = GetSeerrCatalogUseCase(repository),
            getDetail = GetSeerrDetailUseCase(repository),
            getSimilar = GetSeerrSimilarUseCase(repository),
            getRequests = GetSeerrRequestsUseCase(repository),
            getPerson = GetSeerrPersonUseCase(repository),
            resolveLibraryItem = ResolveSeerrLibraryItemUseCase(repository),
            validatePublication = ValidateSeerrPublicationUseCase(repository),
            validateService = ValidateSeerrServiceAction(repository),
            restoreConnection = RestoreSeerrConnectionAction(repository),
            connect = ConnectSeerrAction(repository),
            beginQuickConnect = BeginSeerrQuickConnectAction(repository),
            completeQuickConnect = CompleteSeerrQuickConnectAction(repository),
            cancelAuthentication = CancelSeerrAuthenticationAction(repository),
            disconnect = DisconnectSeerrAction(repository),
            requestMedia = RequestSeerrMediaAction(repository),
            reconcileRequest = ReconcileSeerrRequestAction(repository),
            observeSessionState = get(),
            visit = null,
            presentationCurrent = visitCurrent,
            allowEmptyJellyfinPassword = true,
        ).apply {
            addCloseable(AutoCloseable { open.set(false) })
        }
    }
    viewModel {
        LauncherViewModel(
            sessions = get(),
            media = get(),
            apps = get(),
            cleaner = get(),
            preferences = get(),
            loadDemoCatalog = { loadLauncherDemoCatalog(context.assets) },
        )
    }
}
