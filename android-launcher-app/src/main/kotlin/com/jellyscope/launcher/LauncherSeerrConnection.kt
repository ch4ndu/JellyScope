// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.launcher

import com.jellyscope.core.data.local.RefetchableServerCache
import com.jellyscope.core.data.local.SecureStore
import com.jellyscope.core.data.local.SeerrSessionStore
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.local.SessionStore
import com.jellyscope.core.data.remote.SeerrApi
import com.jellyscope.core.data.remote.configureJellyfinApi
import com.jellyscope.core.data.repository.SeerrRepository
import com.jellyscope.core.data.repository.SeerrRepositoryOwner
import com.jellyscope.core.data.repository.SeerrServiceRepository
import com.jellyscope.core.domain.action.AuthError
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.MediaItemDetail
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.core.domain.model.SeerrConnection
import com.jellyscope.core.domain.model.SeerrError
import com.jellyscope.core.domain.model.SeerrLoginMethod
import com.jellyscope.core.domain.model.SeerrMediaKey
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.SeerrPublicationToken
import com.jellyscope.core.domain.model.SeerrQuality
import com.jellyscope.core.domain.model.SeerrRequestCreated
import com.jellyscope.core.domain.model.SeerrRequestIntent
import com.jellyscope.core.domain.model.SeerrResult
import com.jellyscope.core.domain.model.SeerrServiceInfo
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal class LauncherSeerrConnection(
    secureStore: SecureStore,
    json: Json,
    private val linked: SeerrSessionStore,
    private val sessionStore: SessionStore,
    private val sessions: () -> StateFlow<SessionState>,
    private val refreshLinkedPolicy: suspend (SessionState.LoggedIn) -> Result<Unit>,
    private val registry: ServerScopedStoreRegistry,
    private val cleaner: LauncherAccountStoreCleaner,
    lookupLibraryItem: suspend (String) -> MediaItemDetail?,
    scope: CoroutineScope,
) : RefetchableServerCache {
    private val standalone = SeerrSessionStore(secureStore, json, storageKey = "launcher_standalone_seerr")
    private val repository =
        SeerrServiceRepository(
            SeerrApi(launcherSeerrClient(), json),
            registry,
            ::currentOwner,
            lookupLibraryItem,
            requireLinkedLibraryUser = true,
        )

    // Access under the Jellyfin mutation gate. This namespace never enters its account registry or session envelope.
    private val installation = MutableStateFlow(SeerrOwner(AccountIdentity("launcher-installation", "seerr"), -1L))
    val standaloneOwner: StateFlow<SeerrOwner> = installation.asStateFlow()
    private var selected: SeerrOwner? = null

    init {
        registry.register(this)
        scope.launch {
            combine(sessions(), cleaner.cleanupPending) { state, pending -> blocked(state, pending) }
                .distinctUntilChanged()
                .collect { reason ->
                    if (reason != null) {
                        registry.withBoundaryMutation {
                            if (blocked(sessions().value, cleaner.isCleanupPending) != null) retire()
                        }
                    }
                }
        }
    }

    fun forPresentation(
        owner: SeerrOwner,
        isCurrent: () -> Boolean,
    ): SeerrRepository = Presentation(owner, isCurrent)

    private inner class Presentation(
        private val expectedOwner: SeerrOwner,
        private val visitCurrent: () -> Boolean,
    ) : SeerrRepository {
        private fun ownerCurrent(): Boolean = visitCurrent() && matches(expectedOwner, sessions().value)

        override suspend fun connection(owner: SeerrOwner) = restore(owner)

        override suspend fun restore(owner: SeerrOwner) = restoreOwner(owner, null)

        override suspend fun restore(token: SeerrPublicationToken): SeerrResult<SeerrConnection> {
            if (!isCurrent(token, catalog = false)) return SeerrResult.Failure(SeerrError.StaleOwner)
            return restoreOwner(token.owner, token)
        }

        private suspend fun restoreOwner(
            owner: SeerrOwner,
            previous: SeerrPublicationToken?,
        ): SeerrResult<SeerrConnection> {
            val expected = sessions().value
            if (owner != expectedOwner || !ownerCurrent()) return SeerrResult.Failure(SeerrError.StaleOwner)
            val policyError = verifyLinked(expected)
            var rejection = SeerrError.StaleOwner
            val admitted =
                registry.withBoundaryMutation {
                    val state = sessions().value
                    if (!ownerCurrent() || !sameBoundary(expected, state)) return@withBoundaryMutation null
                    val reason =
                        blocked(state, cleaner.isCleanupPending)
                            ?: policyError
                            ?: if (state is SessionState.LoggedOut) durableRejection(state) else null
                    if (!ownerCurrent()) return@withBoundaryMutation null
                    if (reason != null) {
                        if (reason != SeerrError.VerificationUnavailable &&
                            (previous == null || blocked(state, cleaner.isCleanupPending) != null)
                        ) {
                            retire()
                        }
                        rejection = reason
                        return@withBoundaryMutation null
                    }
                    currentOwner()?.let { return@withBoundaryMutation it.owner }
                    repository.clearServerScoped()
                    selected = owner
                    owner
                }
            if (admitted == null) {
                if (previous != null && rejection in lostPolicy) return revoke(previous, rejection)
                return SeerrResult.Failure(rejection, previous?.takeIf { rejection == SeerrError.VerificationUnavailable })
            }
            return repository.withPresentation(previous, ::ownerCurrent) { this.restore(admitted) }
        }

        override suspend fun validateService(
            owner: SeerrOwner,
            url: String,
        ): SeerrResult<SeerrServiceInfo> {
            if (owner != expectedOwner) return SeerrResult.Failure(SeerrError.StaleOwner)
            val captured =
                when (val result = restore(owner)) {
                    is SeerrResult.Success -> result.token
                    is SeerrResult.Failure -> return result
                }
            return validateService(captured, url)
        }

        override suspend fun validateService(
            token: SeerrPublicationToken,
            url: String,
        ) = call(token) { this.validateService(token.owner, url) }

        override suspend fun connect(
            token: SeerrPublicationToken,
            method: SeerrLoginMethod,
            identifier: String,
            password: String,
        ) = call(token) { this.connect(token, method, identifier, password) }

        override suspend fun beginQuickConnect(token: SeerrPublicationToken) = call(token) { this.beginQuickConnect(token) }

        override suspend fun completeQuickConnect(token: SeerrPublicationToken) = call(token) { this.completeQuickConnect(token) }

        override suspend fun cancelAuthentication(token: SeerrPublicationToken) = call(token) { this.cancelAuthentication(token) }

        override suspend fun disconnect(owner: SeerrOwner): SeerrResult<SeerrConnection> =
            when (val connection = restore(owner)) {
                is SeerrResult.Success -> disconnect(connection.token)
                is SeerrResult.Failure -> connection.token?.let { this.disconnect(it) } ?: connection
            }

        override suspend fun disconnect(token: SeerrPublicationToken) = call(token) { this.disconnect(token.owner) }

        override suspend fun catalog(
            token: SeerrPublicationToken,
            catalog: SeerrCatalog,
            page: Int,
            query: String,
        ) = call(token) { this.catalog(token, catalog, page, query) }

        override suspend fun detail(
            token: SeerrPublicationToken,
            key: SeerrMediaKey,
        ) = call(token) { this.detail(token, key) }

        override suspend fun request(
            token: SeerrPublicationToken,
            intent: SeerrRequestIntent,
        ): SeerrResult<SeerrRequestCreated> {
            val state = sessions().value
            if (!isCurrent(token, catalog = false)) return SeerrResult.Failure(SeerrError.StaleOwner)
            if (state is SessionState.LoggedIn && state.session.maxParentalRating != null) {
                return SeerrResult.Failure(SeerrError.RestrictedAccount, token)
            }
            val error = verifyLinked(state)
            if (!ownerCurrent() || !sameBoundary(state, sessions().value)) return SeerrResult.Failure(SeerrError.StaleOwner)
            blocked(sessions().value, cleaner.isCleanupPending)?.let { return SeerrResult.Failure(it) }
            if (error != null && error in lostPolicy) return revoke(token, error)
            if (error != null) return SeerrResult.Failure(error, token)
            return call(token) { this.request(token, intent) }
        }

        override suspend fun reconcileRequest(token: SeerrPublicationToken) = call(token) { this.reconcileRequest(token) }

        override suspend fun requests(
            token: SeerrPublicationToken,
            skip: Int,
        ) = call(token) { this.requests(token, skip) }

        override suspend fun similar(
            token: SeerrPublicationToken,
            key: SeerrMediaKey,
        ) = call(token) { this.similar(token, key) }

        override suspend fun person(
            token: SeerrPublicationToken,
            personId: Int,
        ) = call(token) { this.person(token, personId) }

        override suspend fun quota(token: SeerrPublicationToken) = call(token) { this.quota(token) }

        override suspend fun resolveLibraryItem(
            token: SeerrPublicationToken,
            key: SeerrMediaKey,
            quality: SeerrQuality,
        ) = call(token) { this.resolveLibraryItem(token, key, quality) }

        override suspend fun isCurrent(
            token: SeerrPublicationToken,
            catalog: Boolean,
        ) = token.owner == expectedOwner && ownerCurrent() && repository.isCurrent(token, catalog)

        override suspend fun publishIfCurrent(
            token: SeerrPublicationToken,
            catalog: Boolean,
            publish: () -> Unit,
        ): Boolean {
            var published = false
            repository.publishIfCurrent(token, catalog) {
                if (token.owner == expectedOwner && ownerCurrent()) {
                    publish()
                    published = true
                }
            }
            return published
        }

        private suspend fun <T> call(
            token: SeerrPublicationToken,
            operation: suspend SeerrRepository.() -> SeerrResult<T>,
        ): SeerrResult<T> {
            if (token.owner != expectedOwner) return SeerrResult.Failure(SeerrError.StaleOwner)
            return repository.withPresentation(token, ::ownerCurrent, operation)
        }

        // A delayed policy response cannot retire a later login of the same account.
        private suspend fun revoke(
            token: SeerrPublicationToken,
            error: SeerrError,
        ): SeerrResult<Nothing> =
            call(token) {
                val retired = repository.retireIfCurrent(token)
                SeerrResult.Failure(if (retired) error else SeerrError.StaleOwner)
            }

        private suspend fun verifyLinked(state: SessionState): SeerrError? {
            if (!ownerCurrent()) return SeerrError.StaleOwner
            blocked(state, cleaner.isCleanupPending)?.let { return it }
            if (state !is SessionState.LoggedIn) return null
            val lease = registry.acquireWorkLease(state.session.accountIdentity(), state.boundaryEpoch) ?: return SeerrError.StaleOwner
            var rejection: SeerrError? = null
            val admitted =
                registry.withGuardedLease(lease) {
                    rejection = durableRejection(state)
                    rejection == null && ownerCurrent() && !cleaner.isCleanupPending
                }
            if (admitted != true) return rejection ?: SeerrError.StaleOwner
            val failure = refreshLinkedPolicy(state).exceptionOrNull() ?: return null
            return if (failure == AuthError.InvalidCredentials || (failure is AuthError.ServerError && failure.statusCode == 403)) {
                SeerrError.AuthenticationRequired
            } else {
                SeerrError.VerificationUnavailable
            }
        }
    }

    private fun currentOwner(): SeerrRepositoryOwner? {
        val state = sessions().value
        if (blocked(state, cleaner.isCleanupPending) != null) {
            selected = null
            return null
        }
        val owner = selected?.takeIf { matches(it, state) } ?: return null
        return when (state) {
            is SessionState.LoggedIn -> SeerrRepositoryOwner.linked(state, linked)
            is SessionState.LoggedOut -> SeerrRepositoryOwner.standalone(owner, standalone)
            SessionState.Restoring -> null
        }
    }

    private fun matches(
        owner: SeerrOwner,
        state: SessionState,
    ): Boolean =
        when (state) {
            is SessionState.LoggedIn -> owner.account == state.session.accountIdentity() && owner.boundaryEpoch == state.boundaryEpoch
            is SessionState.LoggedOut -> owner == standaloneOwner.value
            SessionState.Restoring -> false
        }

    private fun sameBoundary(
        first: SessionState,
        second: SessionState,
    ): Boolean =
        if (first is SessionState.LoggedIn && second is SessionState.LoggedIn) {
            first.boundaryEpoch == second.boundaryEpoch && first.session.accountIdentity() == second.session.accountIdentity()
        } else {
            first == second
        }

    // A failed secure read at cold startup can publish LoggedOut. Verify the durable boundary before choosing either store.
    private suspend fun durableRejection(state: SessionState): SeerrError? =
        try {
            val saved = sessionStore.readSession()
            when {
                sessionStore.isLogoutPending() -> {
                    cleaner.markCleanupPending()
                    SeerrError.PersistenceFailed
                }
                state is SessionState.LoggedOut && saved != null -> SeerrError.StaleOwner
                state is SessionState.LoggedIn &&
                    (
                        saved == null ||
                            saved.onlineAccessRejected ||
                            saved.serverId != state.session.serverId ||
                            saved.userId != state.session.userId ||
                            saved.accessToken != state.session.accessToken
                    ) -> SeerrError.AuthenticationRequired
                else -> null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            launcherFailure("seerr-owner-restore", failure)
            SeerrError.PersistenceFailed
        }

    private fun blocked(
        state: SessionState,
        cleanupPending: Boolean,
    ): SeerrError? =
        when {
            cleanupPending -> SeerrError.PersistenceFailed
            state == SessionState.Restoring -> SeerrError.StaleOwner
            state is SessionState.LoggedIn && state.session.onlineAccessRejected -> SeerrError.AuthenticationRequired
            else -> null
        }

    private suspend fun retire() {
        selected = null
        repository.clearServerScoped()
    }

    // The registry independently retires the repository's transport and connection generation under the same gate.
    override suspend fun clearServerScoped() {
        selected = null
        val owner = installation.value
        installation.value = owner.copy(boundaryEpoch = owner.boundaryEpoch - 1)
    }
}

private val lostPolicy = setOf(SeerrError.AuthenticationRequired, SeerrError.PersistenceFailed)

private fun launcherSeerrClient() =
    HttpClient(OkHttp) {
        configureJellyfinApi(followRedirects = false, enableHttpLogging = false)
        engine {
            config {
                followRedirects(false)
                followSslRedirects(false)
            }
        }
    }
