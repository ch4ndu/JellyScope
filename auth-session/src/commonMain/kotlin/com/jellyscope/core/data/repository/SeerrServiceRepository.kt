// SPDX-License-Identifier: MPL-2.0

@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.jellyscope.core.data.repository

import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.data.local.AccountScopedClearableStore
import com.jellyscope.core.data.local.AccountWorkLease
import com.jellyscope.core.data.local.RefetchableServerCache
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.data.local.StoredSeerrSession
import com.jellyscope.core.data.remote.SeerrApi
import com.jellyscope.core.data.remote.SeerrApiResponse
import com.jellyscope.core.data.remote.SeerrCookie
import com.jellyscope.core.data.remote.SeerrTransportSession
import com.jellyscope.core.data.remote.SeerrWireDetail
import com.jellyscope.core.data.remote.SeerrWireQuickConnect
import com.jellyscope.core.data.remote.SeerrWireUser
import com.jellyscope.core.data.remote.normalizeSeerrEndpoint
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.MediaItemDetail
import com.jellyscope.core.domain.model.MediaKind
import com.jellyscope.core.domain.model.SeerrAvailability
import com.jellyscope.core.domain.model.SeerrCatalog
import com.jellyscope.core.domain.model.SeerrCatalogPage
import com.jellyscope.core.domain.model.SeerrConnection
import com.jellyscope.core.domain.model.SeerrConnectionPhase
import com.jellyscope.core.domain.model.SeerrDetail
import com.jellyscope.core.domain.model.SeerrError
import com.jellyscope.core.domain.model.SeerrLibraryItem
import com.jellyscope.core.domain.model.SeerrLoginMethod
import com.jellyscope.core.domain.model.SeerrMediaKey
import com.jellyscope.core.domain.model.SeerrMediaType
import com.jellyscope.core.domain.model.SeerrOwner
import com.jellyscope.core.domain.model.SeerrPerson
import com.jellyscope.core.domain.model.SeerrPublicationToken
import com.jellyscope.core.domain.model.SeerrQuality
import com.jellyscope.core.domain.model.SeerrQuickConnect
import com.jellyscope.core.domain.model.SeerrQuota
import com.jellyscope.core.domain.model.SeerrQuotaKind
import com.jellyscope.core.domain.model.SeerrQuotas
import com.jellyscope.core.domain.model.SeerrRequestCreated
import com.jellyscope.core.domain.model.SeerrRequestIntent
import com.jellyscope.core.domain.model.SeerrRequestOption
import com.jellyscope.core.domain.model.SeerrRequestStatus
import com.jellyscope.core.domain.model.SeerrRequestSummary
import com.jellyscope.core.domain.model.SeerrRequestsPage
import com.jellyscope.core.domain.model.SeerrResult
import com.jellyscope.core.domain.model.SeerrSeason
import com.jellyscope.core.domain.model.SeerrServiceInfo
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** App scoped; register once. No owned coroutine scope or background polling job. */
@HiddenFromObjC
open class SeerrServiceRepository(
    private val api: SeerrApi,
    private val registry: ServerScopedStoreRegistry,
    private val currentOwner: () -> SeerrRepositoryOwner?,
    private val lookupLibraryItem: (suspend (String) -> MediaItemDetail?)? = null,
    private val workDispatcher: CoroutineDispatcher = platformIoDispatcher(),
    private val requireLinkedLibraryUser: Boolean = false,
) : SeerrRepository,
    RefetchableServerCache,
    AccountScopedClearableStore {
    private val mutex = Mutex()
    private var generation = 0L
    private var active: Connection? = null

    init {
        registry.register(this)
    }

    /** The launcher supplies a thread-safe check of the presentation that captured the action. */
    suspend fun <T> withPresentation(
        token: SeerrPublicationToken?,
        isCurrent: () -> Boolean,
        action: suspend SeerrRepository.() -> SeerrResult<T>,
    ): SeerrResult<T> =
        withContext(Presentation(token, isCurrent)) {
            if (!isCurrent()) return@withContext stale()
            val result = action(this@SeerrServiceRepository)
            if (isCurrent()) result else stale()
        }

    private suspend fun acquireLease(owner: SeerrOwner): Lease? {
        val account = registry.acquireWorkLease(owner.account, owner.boundaryEpoch)
        if (account != null) return Lease(owner, account)
        return registry.withBoundaryMutation {
            val current = currentOwner()
            if (current != null && current.owner == owner && current.expectedJellyfinUserId == null) Lease(owner, null) else null
        }
    }

    private suspend fun <T> withLease(
        lease: Lease,
        block: suspend () -> T,
    ): T? {
        lease.account?.let { return registry.withGuardedLease(it, block) }
        // Signed-out work shares the Jellyfin mutation gate without installing a Jellyfin account.
        return registry.withBoundaryMutation {
            val current = currentOwner()
            if (current != null && current.owner == lease.owner && current.expectedJellyfinUserId == null) block() else null
        }
    }

    private suspend fun checkPresentation(checkConnection: Boolean = false) {
        val presentation = currentCoroutineContext()[Presentation] ?: return
        if (!presentation.isCurrent() ||
            (checkConnection && presentation.token != null && presentation.token != active?.token)
        ) {
            abort(SeerrError.StaleOwner)
        }
    }

    override suspend fun connection(owner: SeerrOwner): SeerrResult<SeerrConnection> = loadConnection(owner, forceVerify = false)

    override suspend fun restore(owner: SeerrOwner): SeerrResult<SeerrConnection> = loadConnection(owner, forceVerify = true)

    private suspend fun loadConnection(
        owner: SeerrOwner,
        forceVerify: Boolean,
    ): SeerrResult<SeerrConnection> =
        withContext(workDispatcher) {
            val lease = acquireLease(owner) ?: return@withContext stale()
            try {
                val (connection, needsOperation) =
                    withLease(lease) {
                        mutex.withLock {
                            val policy = checkOwner(owner, catalog = false)
                            checkPresentation(checkConnection = true)
                            val existing = active?.takeIf { it.token.owner == owner }
                            val restoreSaved = forceVerify && existing?.expectedUserId != null
                            val saved = if (existing == null || restoreSaved) persistence { policy.store.read(owner.account) } else null
                            val sameUser =
                                saved != null &&
                                    existing != null &&
                                    saved.matches(existing.transport?.endpoint, existing.expectedUserId, existing.loginMethod?.name)
                            val retained =
                                existing?.takeUnless {
                                    restoreSaved && (!sameUser || saved?.cookies != it.lastPersistedCookies)
                                }
                            val unresolved = if (sameUser) existing?.uncertain else null
                            val reconciled = if (sameUser) existing?.reconciled else null
                            val loadedSavedConnection = saved != null && retained == null
                            val connection =
                                retained ?: replace(owner, saved?.endpoint).also { created ->
                                    if (saved != null) {
                                        created.transport = SeerrTransportSession(saved.endpoint, saved.cookies)
                                        created.lastPersistedCookies = saved.cookies
                                        created.loginMethod = SeerrLoginMethod.valueOf(saved.loginMethod)
                                        created.expectedUserId = saved.seerrUserId
                                        created.uncertain = unresolved
                                        if (reconciled != null) created.reconciled = reconciled
                                    }
                                }
                            val eligible = connection.transport != null && (connection.verified || connection.expectedUserId != null)
                            val needsOperation =
                                eligible &&
                                    (forceVerify || loadedSavedConnection || (connection.expectedUserId != null && !connection.verified))
                            connection to needsOperation
                        }
                    } ?: return@withContext stale()
                if (!needsOperation) {
                    return@withContext withLease(lease) {
                        mutex.withLock {
                            checkToken(connection.token, catalog = false)
                            SeerrResult.Success(connection.publicValue(), connection.token)
                        }
                    } ?: stale()
                }
                operation(connection.token, catalog = false, authenticated = false) { work ->
                    val needsVerification = guarded(work) { forceVerify || !connection.verified }
                    if (needsVerification) {
                        bootstrap(work)
                        verifyUser(work)
                    }
                    guarded(work) { connection.publicValue() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: OperationFailure) {
                failedResult(owner, failure)
            } catch (failure: Throwable) {
                logger.w {
                    formatSafeFailureDiagnostic("seerr-connection", "load-failed", failure) +
                        " reason=PersistenceFailed"
                }
                failedResult(owner, OperationFailure(SeerrError.PersistenceFailed))
            }
        }

    override suspend fun validateService(
        owner: SeerrOwner,
        url: String,
    ): SeerrResult<SeerrServiceInfo> =
        withContext(workDispatcher) {
            val endpoint =
                try {
                    normalizeSeerrEndpoint(url)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    logger.w {
                        formatSafeFailureDiagnostic("seerr-connection", "validation-failed", failure) +
                            " reason=InvalidUrl"
                    }
                    return@withContext failedResult(
                        owner,
                        OperationFailure(SeerrError.InvalidUrl),
                        currentCoroutineContext()[Presentation]?.token,
                    )
                }
            val lease = acquireLease(owner) ?: return@withContext stale()
            try {
                val connection =
                    withLease(lease) {
                        mutex.withLock {
                            checkOwner(owner, catalog = false)
                            checkPresentation(checkConnection = true)
                            currentCoroutineContext().ensureActive()
                            withContext(NonCancellable) {
                                val created = replace(owner, endpoint)
                                clearSavedConnection(created)
                                created
                            }
                        }
                    } ?: return@withContext stale()
                try {
                    operation(connection.token, catalog = false, authenticated = false) { bootstrap(it) }
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) { retireAuthentication(connection.token) }
                    throw cancelled
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: OperationFailure) {
                failedResult(owner, failure)
            }
        }

    override suspend fun connect(
        token: SeerrPublicationToken,
        method: SeerrLoginMethod,
        identifier: String,
        password: String,
    ): SeerrResult<SeerrConnection> =
        withContext(workDispatcher) {
            val authToken =
                when (val started = startAuthentication(token, method)) {
                    is SeerrResult.Failure -> return@withContext started
                    is SeerrResult.Success -> started.token
                }
            var finished = false
            try {
                val result =
                    operation(authToken, catalog = false, authenticated = false) { work ->
                        val service = bootstrap(work)
                        if ((method == SeerrLoginMethod.Local && !service.localLoginEnabled) ||
                            (method == SeerrLoginMethod.Jellyfin && !service.jellyfinLoginEnabled)
                        ) {
                            abort(SeerrError.UnsupportedService)
                        }
                        if (identifier.isBlank() || identifier.length > 512 || password.length > 4096) abort(SeerrError.InvalidCredentials)
                        if (method == SeerrLoginMethod.Local && password.isEmpty()) abort(SeerrError.InvalidCredentials)
                        exchange(work, authenticated = false) { api.login(it, method, identifier.trim(), password) }
                        verifyUser(work)
                        guarded(work) { work.connection.publicValue() }
                    }
                val settled = settleAuthentication(result, authToken)
                finished = true
                settled
            } finally {
                if (!finished) withContext(NonCancellable) { retireAuthentication(authToken) }
            }
        }

    override suspend fun beginQuickConnect(token: SeerrPublicationToken): SeerrResult<SeerrQuickConnect> =
        withContext(workDispatcher) {
            val authToken =
                when (val started = startAuthentication(token, SeerrLoginMethod.Jellyfin)) {
                    is SeerrResult.Failure -> return@withContext started
                    is SeerrResult.Success -> started.token
                }
            var finished = false
            try {
                val result =
                    operation(authToken, catalog = false, authenticated = false) { work ->
                        if (!bootstrap(work).quickConnectSupported) abort(SeerrError.QuickConnectUnavailable)
                        val code =
                            try {
                                exchange(work, authenticated = false) { api.beginQuickConnect(it) }
                            } catch (failure: OperationFailure) {
                                if (failure.error in setOf(SeerrError.InvalidCredentials, SeerrError.MetadataUnavailable)) {
                                    abort(SeerrError.QuickConnectUnavailable)
                                }
                                throw failure
                            }
                        guarded(work) {
                            work.connection.quickConnect = code
                            work.connection.quickConnectExpires = Clock.System.now().toEpochMilliseconds() + 5.minutes.inWholeMilliseconds
                            SeerrQuickConnect(code.code, work.connection.quickConnectExpires)
                        }
                    }
                val settled = settleAuthentication(result, authToken)
                finished = true
                settled
            } finally {
                if (!finished) withContext(NonCancellable) { retireAuthentication(authToken) }
            }
        }

    override suspend fun completeQuickConnect(token: SeerrPublicationToken): SeerrResult<SeerrConnection> =
        withContext(workDispatcher) {
            var finished = false
            try {
                val result =
                    operation(token, catalog = false, authenticated = false) { work ->
                        if (guarded(work) { work.connection.verified }) {
                            return@operation guarded(work) { work.connection.publicValue() }
                        }
                        repeat(150) {
                            val code =
                                guarded(work) {
                                    if (Clock.System.now().toEpochMilliseconds() >=
                                        work.connection.quickConnectExpires
                                    ) {
                                        abort(SeerrError.QuickConnectExpired)
                                    }
                                    work.connection.quickConnect ?: abort(SeerrError.QuickConnectExpired)
                                }
                            val authorized =
                                try {
                                    exchange(work, authenticated = false) { api.checkQuickConnect(it, code.secret) }
                                } catch (failure: OperationFailure) {
                                    if (failure.error == SeerrError.MetadataUnavailable) abort(SeerrError.QuickConnectExpired)
                                    if (failure.error == SeerrError.PermissionDenied) abort(SeerrError.QuickConnectUnavailable)
                                    throw failure
                                }
                            if (authorized) {
                                guarded(work) {
                                    if (Clock.System.now().toEpochMilliseconds() >= work.connection.quickConnectExpires) {
                                        abort(SeerrError.QuickConnectExpired)
                                    }
                                }
                                exchange(work, authenticated = false) { api.completeQuickConnect(it, code.secret) }
                                verifyUser(work)
                                return@operation guarded(work) {
                                    work.connection.quickConnect = null
                                    work.connection.publicValue()
                                }
                            }
                            delay(2_000)
                        }
                        abort(SeerrError.QuickConnectExpired)
                    }
                val settled = settleAuthentication(result, token)
                finished = true
                settled
            } finally {
                if (!finished) withContext(NonCancellable) { retireAuthentication(token) }
            }
        }

    override suspend fun cancelAuthentication(token: SeerrPublicationToken): SeerrResult<SeerrConnection> =
        withContext(workDispatcher) { retireAuthentication(token, explicitCancel = true) }

    private suspend fun <T> settleAuthentication(
        result: SeerrResult<T>,
        token: SeerrPublicationToken,
    ): SeerrResult<T> {
        if (result !is SeerrResult.Failure) return result
        val retired = withContext(NonCancellable) { retireAuthentication(token, includeVerified = false) }
        return if (retired is SeerrResult.Success && result.error != SeerrError.StaleOwner) {
            SeerrResult.Failure(result.error, retired.token, retired.value)
        } else if (retired is SeerrResult.Failure && retired.error == SeerrError.PersistenceFailed) {
            retired
        } else {
            result
        }
    }

    private suspend fun retireAuthentication(
        token: SeerrPublicationToken,
        includeVerified: Boolean = true,
        explicitCancel: Boolean = false,
    ): SeerrResult<SeerrConnection> {
        val lease = acquireLease(token.owner) ?: return stale()
        return try {
            withLease(lease) {
                mutex.withLock {
                    checkOwner(token.owner, catalog = false)
                    if (explicitCancel) checkPresentation()
                    val connection = active ?: abort(SeerrError.StaleOwner)
                    if (connection.token != token && connection.authenticationParent != token) {
                        abort(SeerrError.StaleOwner)
                    }
                    if (connection.verified && (!includeVerified || connection.authenticationParent == null)) {
                        return@withLock SeerrResult.Success(connection.publicValue(), connection.token)
                    }
                    withContext(NonCancellable) {
                        val retired = replace(token.owner, connection.transport?.endpoint)
                        retired.service = connection.service
                        clearSavedConnection(retired)
                        SeerrResult.Success(retired.publicValue(), retired.token)
                    }
                }
            } ?: stale()
        } catch (failure: OperationFailure) {
            failedResult(token.owner, failure)
        }
    }

    private suspend fun startAuthentication(
        token: SeerrPublicationToken,
        method: SeerrLoginMethod,
    ): SeerrResult<SeerrConnection> {
        val lease = acquireLease(token.owner) ?: return stale()
        return try {
            withLease(lease) {
                mutex.withLock {
                    checkToken(token, catalog = false)
                    checkPresentation()
                    val previous = requireNotNull(active)
                    val endpoint = previous.transport?.endpoint ?: abort(SeerrError.AuthenticationRequired)
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) {
                        val created = replace(token.owner, endpoint)
                        // Keep the validated form usable if the pre-login settings refresh fails.
                        created.service = previous.service
                        created.loginMethod = method
                        created.authenticationParent = token
                        clearSavedConnection(created)
                        SeerrResult.Success(created.publicValue(), created.token)
                    }
                }
            } ?: stale()
        } catch (failure: OperationFailure) {
            failedResult(token.owner, failure)
        }
    }

    override suspend fun disconnect(owner: SeerrOwner): SeerrResult<SeerrConnection> =
        withContext(workDispatcher) {
            val lease = acquireLease(owner) ?: return@withContext stale()
            var logoutSession: SeerrTransportSession? = null
            try {
                val disconnected =
                    withLease(lease) {
                        mutex.withLock {
                            checkOwner(owner, catalog = false)
                            checkPresentation(checkConnection = true)
                            currentCoroutineContext().ensureActive()
                            withContext(NonCancellable) {
                                logoutSession = active?.takeIf { it.token.owner == owner }?.transport
                                // Durable local isolation settles before best-effort remote logout.
                                val created = replace(owner, null)
                                clearSavedConnection(created)
                                SeerrResult.Success(created.publicValue(), created.token)
                            }
                        }
                    } ?: return@withContext stale()
                logger.i { "stage=seerr-connection event=disconnected" }
                logoutSession?.let { saved ->
                    withTimeoutOrNull(3_000) {
                        if (isCurrent(disconnected.token, catalog = false)) {
                            val bootstrap = api.publicSettings(saved, "")
                            if (bootstrap.error == null && isCurrent(disconnected.token, catalog = false)) {
                                api.logout(saved.copy(cookies = bootstrap.cookies))
                            }
                        }
                    }
                }
                operation(disconnected.token, catalog = false, authenticated = false) { work ->
                    guarded(work) { work.connection.publicValue() }
                }
            } catch (failure: OperationFailure) {
                failedResult(owner, failure)
            }
        }

    override suspend fun catalog(
        token: SeerrPublicationToken,
        catalog: SeerrCatalog,
        page: Int,
        query: String,
    ): SeerrResult<SeerrCatalogPage> =
        operation(token) { work ->
            if (page <= 0 || query.length > 300 || (catalog == SeerrCatalog.Search && query.isBlank())) abort(SeerrError.InvalidSelection)
            exchange(work) { api.catalog(it, catalog, page, query.trim()) }
        }

    override suspend fun similar(
        token: SeerrPublicationToken,
        key: SeerrMediaKey,
    ): SeerrResult<SeerrCatalogPage> = operation(token) { work -> exchange(work) { api.similar(it, key) } }

    override suspend fun detail(
        token: SeerrPublicationToken,
        key: SeerrMediaKey,
    ): SeerrResult<SeerrDetail> = operation(token) { loadDetail(it, key) }

    override suspend fun person(
        token: SeerrPublicationToken,
        personId: Int,
    ): SeerrResult<SeerrPerson> =
        operation(token) { work ->
            if (personId <= 0) abort(SeerrError.InvalidSelection)
            val person = exchange(work) { api.person(it, personId) }
            val credits = exchange(work) { api.personCredits(it, personId) }
            person.copy(
                movies = credits.filter { it.key.type == SeerrMediaType.Movie },
                series = credits.filter { it.key.type == SeerrMediaType.Tv },
            )
        }

    override suspend fun quota(token: SeerrPublicationToken): SeerrResult<SeerrQuotas> =
        operation(token) { work ->
            val id = guarded(work) { requireNotNull(work.connection.user).user.id }
            exchange(work) { api.quota(it, id) }
        }

    override suspend fun requests(
        token: SeerrPublicationToken,
        skip: Int,
    ): SeerrResult<SeerrRequestsPage> =
        operation(token) { work ->
            if (skip < 0 || skip > Int.MAX_VALUE - 20) abort(SeerrError.InvalidSelection)
            val page = requestPage(work, skip)
            guarded(work) {
                checkPresentation()
                val connection = work.connection
                connection.reconciled = connection.refreshing.observeHistory(connection.reconciled, page, skip)
            }
            // Hydrate each distinct key serially; transport caps the raw page at 20 entries.
            // Optional metadata failures retain actionable identity and status.
            val hydrated = mutableMapOf<SeerrMediaKey, SeerrWireDetail>()
            for (key in page.items.map { it.request.key }.distinct()) {
                try {
                    hydrated[key] = exchange(work) { api.detail(it, key) }
                } catch (failure: OperationFailure) {
                    if (failure.error == SeerrError.RateLimited) break
                    if (failure.error !in optionalReadFailures + SeerrError.PermissionDenied + SeerrError.Blocklisted) throw failure
                }
            }
            page.copy(
                items =
                    page.items.map { entry ->
                        hydrated[entry.request.key]?.let { entry.copy(media = it.media) } ?: entry
                    },
            )
        }

    override suspend fun request(
        token: SeerrPublicationToken,
        intent: SeerrRequestIntent,
    ): SeerrResult<SeerrRequestCreated> =
        withContext(workDispatcher) {
            val lease = acquireLease(token.owner) ?: return@withContext stale()
            var reserved: Connection? = null
            try {
                withLease(lease) {
                    mutex.withLock {
                        checkToken(token, catalog = true)
                        checkPresentation()
                        val connection = requireNotNull(active)
                        if (connection.submitting) abort(SeerrError.RequestInProgress)
                        if (connection.uncertain != null) abort(SeerrError.ReconciliationRequired)
                        connection.submitting = true
                        reserved = connection
                    }
                } ?: return@withContext stale()
                val submitted = intent.copy(seasons = intent.seasons.toList())
                operation(token) { work ->
                    verifyUser(work)
                    bootstrap(work)
                    val detail = loadDetail(work, submitted.key, selection = submitted)
                    val option = if (submitted.quality == SeerrQuality.FourK) detail.fourK else detail.standard
                    option.blockedBy?.let(::abort)
                    if (submitted.key.type == SeerrMediaType.Movie) {
                        if (submitted.seasons.isNotEmpty()) abort(SeerrError.InvalidSelection)
                    } else if (submitted.seasons.isEmpty() ||
                        submitted.seasons.distinct().size != submitted.seasons.size ||
                        submitted.seasons.any { it !in option.eligibleSeasonNumbers }
                    ) {
                        abort(SeerrError.InvalidSelection)
                    }
                    val units = if (submitted.key.type == SeerrMediaType.Movie) 1 else submitted.seasons.size
                    if (!detail.quota.allows(units)) abort(SeerrError.QuotaExceeded)
                    try {
                        val created =
                            exchange(
                                work,
                                onAdmitted = {
                                    work.connection.refreshing.reset()
                                    work.connection.uncertain = submitted
                                },
                            ) { api.request(it, submitted) }
                        guarded(work) {
                            val connection = work.connection
                            connection.reconciled = connection.reconciled.remember(listOf(created))
                            connection.uncertain = null
                        }
                        logger.i { "stage=seerr-request event=created" }
                        SeerrRequestCreated(created)
                    } catch (failure: OperationFailure) {
                        if (failure.error !in uncertainFailures) {
                            mutex.withLock { work.connection.uncertain = null }
                        }
                        if (failure.error == SeerrError.NoSeasonsAvailable) {
                            // Refresh admission after the explicit non-creation response;
                            // the caller renders the typed explanation and reloads detail.
                            try {
                                loadDetail(work, submitted.key)
                            } catch (refresh: OperationFailure) {
                                if (refresh.error !in optionalReadFailures) throw refresh
                            }
                        }
                        throw failure
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: OperationFailure) {
                failedResult(token.owner, failure, token, catalog = true)
            } finally {
                // No boundary reentry is needed: this only releases the captured
                // retired-or-current connection's local submission reservation.
                withContext(NonCancellable) { mutex.withLock { reserved?.submitting = false } }
            }
        }

    override suspend fun reconcileRequest(token: SeerrPublicationToken): SeerrResult<SeerrDetail> =
        operation(token) { work ->
            val intent = guarded(work) { work.connection.uncertain ?: abort(SeerrError.InvalidSelection) }
            val found = checkRequestHistory(work, intent)
            val refreshed = loadDetail(work, intent.key, found)
            guarded(work) {
                currentCoroutineContext().ensureActive()
                checkPresentation()
                work.connection.uncertain = null
                refreshed.copy(reconciliationRequired = false)
            }
        }

    override suspend fun resolveLibraryItem(
        token: SeerrPublicationToken,
        key: SeerrMediaKey,
        quality: SeerrQuality,
    ): SeerrResult<SeerrLibraryItem> =
        operation(token) { work ->
            val lookup = lookupLibraryItem ?: abort(SeerrError.LibraryItemUnavailable)
            if (requireLinkedLibraryUser) {
                val expectedUser = work.connection.owner.expectedJellyfinUserId ?: abort(SeerrError.LibraryItemUnavailable)
                verifyUser(work)
                guarded(work) {
                    val actualUser = work.connection.user?.jellyfinUserId ?: abort(SeerrError.LibraryItemUnavailable)
                    if (normalizedUserId(actualUser) != normalizedUserId(expectedUser)) abort(SeerrError.LibraryItemUnavailable)
                }
            }
            val detail =
                try {
                    exchange(work) { api.detail(it, key) }
                } catch (failure: OperationFailure) {
                    if (failure.error in setOf(SeerrError.InvalidResponse, SeerrError.MetadataUnavailable)) {
                        abort(SeerrError.LibraryItemUnavailable)
                    }
                    throw failure
                }
            val availability = if (quality == SeerrQuality.FourK) detail.media.fourKAvailability else detail.media.standardAvailability
            if (availability !in
                setOf(SeerrAvailability.Available, SeerrAvailability.PartiallyAvailable)
            ) {
                abort(SeerrError.LibraryItemUnavailable)
            }
            val candidate =
                (if (quality == SeerrQuality.FourK) detail.jellyfinMediaId4k else detail.jellyfinMediaId)
                    ?: abort(SeerrError.LibraryItemUnavailable)
            guarded(work) {
                currentCoroutineContext().ensureActive()
                checkPresentation()
            }
            val item = lookup(candidate) ?: abort(SeerrError.LibraryItemUnavailable)
            val kind = if (key.type == SeerrMediaType.Movie) MediaKind.Movie else MediaKind.Series
            if (item.item.id != candidate ||
                item.item.kind != kind ||
                item.tmdbId?.toIntOrNull() != key.tmdbId
            ) {
                abort(SeerrError.LibraryItemUnavailable)
            }
            guarded(work) {
                checkPresentation()
                SeerrLibraryItem(item.item.id, kind, key)
            }
        }

    override suspend fun isCurrent(
        token: SeerrPublicationToken,
        catalog: Boolean,
    ): Boolean = publishIfCurrent(token, catalog) {}

    /** Confirmed loss of the owning login retires its live transport without touching another connection's record. */
    suspend fun retireIfCurrent(token: SeerrPublicationToken): Boolean =
        publishIfCurrent(token, catalog = false, publish = ::retireConnection)

    override suspend fun publishIfCurrent(
        token: SeerrPublicationToken,
        catalog: Boolean,
        publish: () -> Unit,
    ): Boolean {
        val lease = acquireLease(token.owner) ?: return false
        return withLease(lease) {
            mutex.withLock {
                try {
                    checkToken(token, catalog)
                    checkPresentation()
                } catch (_: OperationFailure) {
                    return@withLock false
                }
                publish()
                true
            }
        } ?: false
    }

    private suspend fun bootstrap(work: Work): SeerrServiceInfo {
        val version = exchange(work, authenticated = false) { api.status(it) }
        val settings = exchange(work, authenticated = false) { api.publicSettings(it, version) }
        guarded(work) { work.connection.service = settings }
        return settings
    }

    private suspend fun verifyUser(work: Work) {
        val user = exchange(work, authenticated = false) { api.me(it) }
        val matches = guarded(work) { userMatches(work.connection, user) }
        if (!matches) invalidateConnection(work, SeerrError.AccountMismatch)
        guarded(work) {
            currentCoroutineContext().ensureActive()
            checkPresentation()
            withContext(NonCancellable) {
                val connection = work.connection
                connection.user = user
                connection.expectedUserId = user.user.id
                connection.verified = true
                connection.quickConnect = null
                try {
                    persist(connection)
                } catch (failure: OperationFailure) {
                    connection.verified = false
                    throw failure
                }
            }
        }
        logger.i { "stage=seerr-auth event=verified" }
    }

    private fun userMatches(
        connection: Connection,
        user: SeerrWireUser,
    ): Boolean {
        if (connection.expectedUserId?.let { it != user.user.id } == true) return false
        val expected = connection.owner.expectedJellyfinUserId ?: return true
        val actual = user.jellyfinUserId ?: return true
        return connection.loginMethod == SeerrLoginMethod.Local || normalizedUserId(actual) == normalizedUserId(expected)
    }

    private suspend fun requestPage(
        work: Work,
        skip: Int,
    ): SeerrRequestsPage {
        val id = guarded(work) { requireNotNull(work.connection.user).user.id }
        return exchange(work) { api.requests(it, id, skip) }
    }

    private suspend fun checkRequestHistory(
        work: Work,
        intent: SeerrRequestIntent,
    ): List<SeerrRequestSummary> {
        val first = requestPage(work, 0)
        val read =
            guarded(work) {
                checkPresentation()
                work.connection.checking?.takeIf { it.intent == intent && it.first == first } ?: SeerrRequestCheck(intent, first)
            }
        val budget = if (read.nextSkip == 0) HISTORY_PAGES_PER_CHECK else HISTORY_PAGES_PER_CHECK - 1
        repeat(budget) {
            val page = if (read.nextSkip == 0) first else requestPage(work, read.nextSkip)
            val decisive =
                guarded(work) {
                    checkPresentation()
                    read.append(page)?.let { error ->
                        work.connection.checking = null
                        abort(error)
                    }
                    work.connection.checking = read.takeUnless { it.resolved }
                    read.resolved
                }
            if (decisive) return read.matches
        }
        abort(SeerrError.ReconciliationRequired)
    }

    private suspend fun loadDetail(
        work: Work,
        key: SeerrMediaKey,
        checked: List<SeerrRequestSummary>? = null,
        selection: SeerrRequestIntent? = null,
    ): SeerrDetail {
        val detail = exchange(work) { api.detail(it, key) }
        val connection = work.connection
        val (userId, remembered) = guarded(work) { requireNotNull(connection.user).user.id to connection.reconciled }
        val history =
            try {
                val updated =
                    if (checked != null) {
                        remembered.remember(checked, detail.requests)
                    } else {
                        connection.refreshing.forTitle(
                            remembered,
                            key,
                            detail.requests,
                            detail.requestMetadataComplete,
                            selection,
                        ) { skip ->
                            try {
                                requestPage(work, skip)
                            } catch (failure: OperationFailure) {
                                if (failure.error !in historyRefreshFailures) throw failure
                                null
                            }
                        }
                    }
                if (updated !== remembered) {
                    guarded(work) {
                        currentCoroutineContext().ensureActive()
                        checkPresentation()
                        connection.reconciled = updated
                        if (checked != null) connection.refreshing.reset()
                    }
                }
                updated
            } catch (failure: Throwable) {
                // An unpublished page cannot advance a later proof of absence.
                connection.refreshing.reset()
                throw failure
            }
        val evidence = history.records.filter { it.request.key == key }
        val wire = if (evidence.isEmpty()) detail else detail.copy(requests = evidence.mergeWith(detail.requests))
        val quotas =
            try {
                exchange(work) { api.quota(it, userId) }
            } catch (failure: OperationFailure) {
                if (failure.error !in optionalReadFailures + SeerrError.PermissionDenied + SeerrError.QuotaExceeded) throw failure
                SeerrQuotas(unavailableQuota, unavailableQuota)
            }
        return guarded(work) {
            checkPresentation()
            val quota = if (key.type == SeerrMediaType.Movie) quotas.movie else quotas.tv
            SeerrDetail(
                wire.media,
                wire.overview,
                wire.backdropUrl,
                wire.seasons,
                wire.requests,
                quota,
                requestOption(connection, wire, quota, SeerrQuality.Standard),
                requestOption(connection, wire, quota, SeerrQuality.FourK),
                connection.uncertain != null,
                cast = wire.cast,
            )
        }
    }

    private fun requestOption(
        connection: Connection,
        wire: SeerrWireDetail,
        quota: SeerrQuota,
        quality: SeerrQuality,
    ): SeerrRequestOption {
        val type = wire.media.key.type
        val permission = requireNotNull(connection.user).user.permissions
        val availability = if (quality == SeerrQuality.FourK) wire.media.fourKAvailability else wire.media.standardAvailability
        val eligible = wire.seasons.eligibleForRequest(quality, connection.service?.specialEpisodesEnabled == true, wire.requests)
        val blocked =
            when {
                !permission.canRequest(type, quality) -> SeerrError.PermissionDenied
                quality == SeerrQuality.FourK &&
                    (
                        if (type ==
                            SeerrMediaType.Movie
                        ) {
                            connection.service?.movie4kEnabled
                        } else {
                            connection.service?.series4kEnabled
                        }
                    ) != true ->
                    SeerrError.PermissionDenied
                !wire.requestMetadataComplete || wire.media.title.isNullOrBlank() || availability == SeerrAvailability.Unrecognized ->
                    SeerrError.MetadataUnavailable
                availability == SeerrAvailability.Blocklisted || wire.media.standardAvailability == SeerrAvailability.Blocklisted ->
                    SeerrError.Blocklisted
                availability == SeerrAvailability.Available -> SeerrError.AlreadyAvailable
                type == SeerrMediaType.Movie && (wire.requests.any { it.blocks(quality) } || availability !in requestableAvailability) ->
                    SeerrError.AlreadyRequested
                type == SeerrMediaType.Tv && eligible.isEmpty() -> SeerrError.NoSeasonsAvailable
                quota.kind == SeerrQuotaKind.Unavailable -> SeerrError.QuotaUnavailable
                !quota.allows(1) -> SeerrError.QuotaExceeded
                else -> null
            }
        return SeerrRequestOption(quality, eligible, blocked, permission.requiresApproval(type, quality))
    }

    /** Serializes cookie rotation for one connection, never the account boundary across IO. */
    private suspend fun <T> operation(
        token: SeerrPublicationToken,
        catalog: Boolean = true,
        authenticated: Boolean = true,
        block: suspend (Work) -> T,
    ): SeerrResult<T> =
        withContext(workDispatcher) {
            val lease = acquireLease(token.owner) ?: return@withContext stale()
            try {
                val connection =
                    withLease(lease) {
                        mutex.withLock {
                            checkToken(token, catalog)
                            requireNotNull(active)
                        }
                    } ?: return@withContext stale()
                val work = Work(connection, lease, catalog)
                connection.requests.withLock {
                    guarded(work) {
                        checkPresentation()
                        if (authenticated && !connection.verified) abort(SeerrError.AuthenticationRequired)
                    }
                    val value = block(work)
                    guarded(work) { SeerrResult.Success(value, token) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: OperationFailure) {
                failedResult(token.owner, failure, token, catalog)
            } catch (failure: Throwable) {
                logger.w {
                    formatSafeFailureDiagnostic("seerr-service", "operation-failed", failure) +
                        " reason=InvalidResponse"
                }
                failedResult(token.owner, OperationFailure(SeerrError.InvalidResponse), token, catalog)
            }
        }

    private suspend fun <T> exchange(
        work: Work,
        authenticated: Boolean = true,
        onAdmitted: () -> Unit = {},
        call: suspend (SeerrTransportSession) -> SeerrApiResponse<T>,
    ): T {
        val transport =
            guarded(work) {
                currentCoroutineContext().ensureActive()
                checkPresentation()
                val session = work.connection.transport ?: abort(SeerrError.AuthenticationRequired)
                onAdmitted()
                session
            }
        currentCoroutineContext().ensureActive()
        val response = call(transport)
        guarded(work) {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                work.connection.transport = transport.copy(cookies = response.cookies)
                if (work.connection.verified &&
                    response.error != SeerrError.SessionExpired &&
                    response.cookies != work.connection.lastPersistedCookies
                ) {
                    persist(work.connection)
                }
            }
        }
        if (response.error == SeerrError.SessionExpired) invalidateConnection(work, SeerrError.SessionExpired)
        if (authenticated && response.httpStatus == 403 && response.error != SeerrError.SecurityRejected) {
            // One probe, no recursion and no replay of the original operation.
            val probeTransport =
                guarded(work) {
                    checkPresentation()
                    requireNotNull(work.connection.transport)
                }
            val probe = api.me(probeTransport)
            guarded(work) {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    work.connection.transport = probeTransport.copy(cookies = probe.cookies)
                    if (work.connection.verified &&
                        probe.error != SeerrError.SessionExpired &&
                        probe.cookies != work.connection.lastPersistedCookies
                    ) {
                        persist(work.connection)
                    }
                }
            }
            if (probe.error == SeerrError.SessionExpired) invalidateConnection(work, SeerrError.SessionExpired)
            val user = probe.value ?: abort(SeerrError.VerificationUnavailable)
            if (!guarded(work) { userMatches(work.connection, user) }) invalidateConnection(work, SeerrError.AccountMismatch)
            guarded(work) {
                work.connection.user = user
            }
        }
        response.error?.let(::abort)
        return response.value ?: abort(SeerrError.InvalidResponse)
    }

    private suspend fun invalidateConnection(
        work: Work,
        error: SeerrError,
    ): Nothing {
        val next =
            guarded(work) {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    val endpoint = work.connection.transport?.endpoint
                    val created = replace(work.connection.token.owner, endpoint)
                    clearSavedConnection(created)
                    created.token
                }
            }
        logger.i { "stage=seerr-auth event=expired" }
        throw OperationFailure(error, next)
    }

    private suspend fun <T> guarded(
        work: Work,
        block: suspend () -> T,
    ): T =
        withLease(work.lease) {
            mutex.withLock {
                checkToken(work.connection.token, work.catalog)
                block()
            }
        } ?: abort(SeerrError.StaleOwner)

    private suspend fun persist(connection: Connection) {
        val transport = requireNotNull(connection.transport)
        val saved =
            persistence {
                connection.owner.store.saveVerified(
                    connection.token.owner.account,
                    StoredSeerrSession(
                        transport.endpoint,
                        requireNotNull(connection.user).user.id,
                        requireNotNull(connection.loginMethod).name,
                        transport.cookies,
                    ),
                    requireExisting = connection.lastPersistedCookies != null,
                )
            }
        if (!saved) {
            val retired = replace(connection.token.owner, null)
            throw OperationFailure(SeerrError.SessionExpired, retired.token)
        }
        connection.lastPersistedCookies = transport.cookies
    }

    private suspend fun clearSavedConnection(connection: Connection) {
        try {
            persistence { connection.owner.store.clearAccount(connection.token.owner.account) }
        } catch (failure: OperationFailure) {
            throw OperationFailure(failure.error, connection.token)
        }
    }

    private suspend fun <T> persistence(block: suspend () -> T): T =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            logger.w {
                formatSafeFailureDiagnostic("seerr-persistence", "failed", failure) +
                    " reason=PersistenceFailed"
            }
            abort(SeerrError.PersistenceFailed)
        }

    private fun checkOwner(
        owner: SeerrOwner,
        catalog: Boolean,
    ): SeerrRepositoryOwner {
        val current = currentOwner()?.takeIf { it.owner == owner } ?: abort(SeerrError.StaleOwner)
        if (catalog && current.restricted) abort(SeerrError.RestrictedAccount)
        return current
    }

    private fun checkToken(
        token: SeerrPublicationToken,
        catalog: Boolean,
    ) {
        val current = checkOwner(token.owner, catalog = false)
        if (active?.token != token) abort(SeerrError.StaleOwner)
        if (catalog && current.restricted) abort(SeerrError.RestrictedAccount)
    }

    private fun replace(
        owner: SeerrOwner,
        endpoint: String?,
    ): Connection {
        val policy = checkOwner(owner, catalog = false)
        active?.erase()
        generation += 1
        return Connection(policy, SeerrPublicationToken(owner, generation), endpoint?.let(::SeerrTransportSession))
            .also { active = it }
    }

    private suspend fun failedResult(
        owner: SeerrOwner,
        failure: OperationFailure,
        expected: SeerrPublicationToken? = null,
        catalog: Boolean = false,
    ): SeerrResult.Failure {
        if (failure.error == SeerrError.StaleOwner) return stale()
        val lease = acquireLease(owner) ?: return stale()
        return withLease(lease) {
            mutex.withLock {
                try {
                    checkOwner(owner, catalog = false)
                    val token = failure.replacementToken ?: expected
                    if (token != null && active?.token != token) return@withLock stale()
                    checkOwner(owner, catalog)
                    logger.w { "stage=seerr-service event=failed reason=${failure.error.name}" }
                    val current = active?.takeIf { it.token.owner == owner }
                    SeerrResult.Failure(failure.error, current?.token, current?.publicValue())
                } catch (policy: OperationFailure) {
                    val current = active?.takeIf { it.token.owner == owner }
                    SeerrResult.Failure(policy.error, current?.token, current?.publicValue())
                }
            }
        } ?: stale()
    }

    // Registry invokes these with its gate already held. Never reacquire it here.
    override suspend fun clearServerScoped() = mutex.withLock { retireConnection() }

    override suspend fun clearServerScoped(serverId: String) =
        mutex.withLock {
            if (active
                    ?.token
                    ?.owner
                    ?.account
                    ?.serverId == serverId
            ) {
                retireConnection()
            }
        }

    override suspend fun clearAccount(accountIdentity: AccountIdentity) =
        mutex.withLock {
            if (active?.token?.owner?.account == accountIdentity) retireConnection()
        }

    private fun retireConnection() {
        active?.erase()
        active = null
        generation += 1
    }

    private class Connection(
        val owner: SeerrRepositoryOwner,
        val token: SeerrPublicationToken,
        var transport: SeerrTransportSession?,
    ) {
        val requests = Mutex()
        var lastPersistedCookies: List<SeerrCookie>? = null
        var service: SeerrServiceInfo? = null
        var user: SeerrWireUser? = null
        var expectedUserId: Int? = null
        var loginMethod: SeerrLoginMethod? = null
        var verified = false
        var authenticationParent: SeerrPublicationToken? = null
        var quickConnect: SeerrWireQuickConnect? = null
        var quickConnectExpires = 0L
        var submitting = false
        var uncertain: SeerrRequestIntent? = null
        var checking: SeerrRequestCheck? = null
        var reconciled = ReconciledSeerrHistory()
        val refreshing = SeerrTitleRefresh()

        fun publicValue(): SeerrConnection =
            SeerrConnection(
                when {
                    transport == null -> SeerrConnectionPhase.Disconnected
                    verified -> SeerrConnectionPhase.Connected
                    expectedUserId != null -> SeerrConnectionPhase.VerificationRequired
                    else -> SeerrConnectionPhase.AwaitingLogin
                },
                transport?.endpoint,
                user?.user,
                service,
                loginMethod,
                uncertain,
            )

        fun erase() {
            transport = null
            lastPersistedCookies = null
            user = null
            quickConnect = null
            uncertain = null
            checking = null
            reconciled = ReconciledSeerrHistory()
            verified = false
        }
    }

    private class Work(
        val connection: Connection,
        val lease: Lease,
        val catalog: Boolean,
    )

    private class Lease(
        val owner: SeerrOwner,
        val account: AccountWorkLease?,
    )

    private class Presentation(
        val token: SeerrPublicationToken?,
        val isCurrent: () -> Boolean,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Presentation>
    }

    private class OperationFailure(
        val error: SeerrError,
        val replacementToken: SeerrPublicationToken? = null,
    ) : Exception()

    private fun abort(error: SeerrError): Nothing = throw OperationFailure(error)

    private fun stale(): SeerrResult.Failure = SeerrResult.Failure(SeerrError.StaleOwner)
}

private fun normalizedUserId(value: String): String = value.replace("-", "").lowercase()

/** Only a contiguous, consistent sequence from page one can prove that a request is absent. */
private class SeerrHistoryPages(
    val first: SeerrRequestsPage,
) {
    private val seenIds = mutableSetOf<Int>()
    var nextSkip = 0
        private set

    val complete: Boolean get() = nextSkip > 0 && seenIds.size == first.totalResults

    fun append(page: SeerrRequestsPage): Boolean {
        val size = first.nextSkip
        val count = first.totalResults
        if (complete || first.page != 1 || size <= 0 || count < 0) return false
        val validPages = if (count == 0) first.totalPages in 0..1 else first.totalPages == (count - 1) / size + 1
        if (!validPages ||
            page.totalResults != count ||
            page.totalPages != first.totalPages ||
            page.page != nextSkip / size + 1 ||
            page.nextSkip.toLong() != nextSkip.toLong() + size ||
            page.items.size != (count - nextSkip).coerceIn(0, size) ||
            page.items.any { !seenIds.add(it.request.id) }
        ) {
            return false
        }
        nextSkip = page.nextSkip
        return true
    }
}

/** Exists only between an ambiguous POST and its explicit status check. */
internal class SeerrRequestCheck(
    val intent: SeerrRequestIntent,
    val first: SeerrRequestsPage,
) {
    private val pages = SeerrHistoryPages(first)
    private val observed = mutableListOf<SeerrRequestSummary>()
    val matches: List<SeerrRequestSummary> get() = if (pages.complete) observed else observed.filter { it.active }
    val nextSkip: Int get() = pages.nextSkip
    var resolved = false
        private set

    fun append(page: SeerrRequestsPage): SeerrError? {
        if (!pages.append(page)) return SeerrError.InvalidResponse
        val movie = intent.key.type == SeerrMediaType.Movie
        for (entry in page.items) {
            val request = entry.request
            if (request.overlaps(intent)) observed.add(request)
        }
        resolved =
            when {
                pages.complete -> true
                movie -> observed.any { it.blocks(intent.quality) }
                else -> intent.seasons.all { season -> observed.any { it.blocks(intent.quality, season) } }
            }
        return null
    }
}

internal data class ReconciledSeerrRequest(
    val request: SeerrRequestSummary,
    val detailStatus: SeerrRequestStatus? = null,
    val awaitingDetail: Boolean = false,
) {
    fun identifies(row: SeerrRequestSummary?): Boolean =
        row != null && row.id == request.id && row.key == request.key && row.quality == request.quality

    fun matching(rows: List<SeerrRequestSummary>): SeerrRequestSummary? = rows.firstOrNull(::identifies)

    fun coveredBy(row: SeerrRequestSummary?): Boolean = row != null && identifies(row) && row.coversActiveSelectionOf(request)

    fun withDetail(
        rows: List<SeerrRequestSummary>,
        absentFromHistory: Boolean,
    ): ReconciledSeerrRequest? {
        val row = matching(rows)
        if (absentFromHistory && row?.active != true) return null
        if (row == null) return this
        val updated =
            when {
                // After removal, only the selection still reported by the title can block.
                absentFromHistory && request.active -> row
                !awaitingDetail && row.status != detailStatus -> row.preservingCoverageOf(request)
                else -> request
            }
        return copy(request = updated, detailStatus = row.status, awaitingDetail = false)
    }
}

/** Tracks actual coverage from receipts, status checks and their matching replacements on this connection. */
internal data class ReconciledSeerrHistory(
    val records: List<ReconciledSeerrRequest> = emptyList(),
    private val watched: Set<SeerrRequestIntent> = emptySet(),
) {
    fun remember(
        matches: List<SeerrRequestSummary>,
        detail: List<SeerrRequestSummary>? = null,
    ): ReconciledSeerrHistory {
        if (matches.isEmpty()) return this
        val checked =
            matches.map { row ->
                val saved = records.firstOrNull { it.identifies(row) }
                val accepted = saved?.let { row.preservingCoverageOf(it.request) } ?: row
                val confirmed = ReconciledSeerrRequest(accepted)
                confirmed.copy(detailStatus = detail?.let(confirmed::matching)?.status, awaitingDetail = detail == null)
            }
        val others = records.filterNot { it.matching(matches) != null }
        return copy(records = checked + others, watched = watched + matches.map { it.selection() })
    }

    fun matchingRows(page: SeerrRequestsPage): List<SeerrRequestSummary> {
        if (watched.isEmpty()) return emptyList()
        return page.items.map { it.request }.filter { row -> watched.any { row.overlaps(it) } || records.any { it.identifies(row) } }
    }

    fun withObservations(
        rows: Collection<SeerrRequestSummary>,
        complete: Boolean,
        fromTitle: Boolean,
    ): ReconciledSeerrHistory {
        val incoming = mutableMapOf<Int, SeerrRequestSummary>()
        for (row in rows) {
            if (complete || row.active) incoming[row.id] = row
        }
        if (incoming.isEmpty()) return this
        val updated =
            records.map { saved ->
                val observed = incoming[saved.request.id]?.takeIf(saved::identifies) ?: return@map saved
                incoming.remove(observed.id)
                val row = if (complete) observed else observed.preservingCoverageOf(saved.request)
                val alreadyAgreed = saved.detailStatus == row.status && saved.request.status == row.status
                saved.copy(request = row, awaitingDetail = fromTitle || saved.awaitingDetail || !alreadyAgreed)
            }
        val replacements = incoming.values.map { ReconciledSeerrRequest(it, awaitingDetail = true) }
        val activeScopes = rows.filter { it.active }.map { it.selection() }
        return copy(records = updated + replacements, watched = watched + activeScopes)
    }
}

/** My Requests and affected title refreshes share one pagination checkpoint on this verified connection. */
internal class SeerrTitleRefresh {
    private var progress: SeerrHistoryPages? = null
    private val present = mutableMapOf<Int, SeerrRequestSummary>()

    fun reset() {
        progress = null
        present.clear()
    }

    fun observeHistory(
        history: ReconciledSeerrHistory,
        page: SeerrRequestsPage,
        skip: Int,
        fromTitle: Boolean = false,
    ): ReconciledSeerrHistory {
        val rows = history.matchingRows(page)
        if (history.records.isEmpty() && rows.isEmpty()) return history
        val complete = collectPage(page, skip, rows, fromTitle)
        return history.withObservations(if (complete) present.values else rows, complete, fromTitle)
    }

    private fun collectPage(
        page: SeerrRequestsPage,
        skip: Int,
        rows: List<SeerrRequestSummary>,
        fromTitle: Boolean,
    ): Boolean {
        if (skip == 0) {
            val previous = progress
            if (fromTitle && previous != null && previous.first == page) return previous.complete
            reset()
            progress = SeerrHistoryPages(page)
        }
        val pages = progress ?: return false
        if (skip != pages.nextSkip || !pages.append(page)) {
            reset()
            return false
        }
        for (row in rows) present[row.id] = row
        return pages.complete
    }

    suspend fun forTitle(
        history: ReconciledSeerrHistory,
        key: SeerrMediaKey,
        detail: List<SeerrRequestSummary>,
        detailComplete: Boolean,
        selection: SeerrRequestIntent? = null,
        readPage: suspend (Int) -> SeerrRequestsPage?,
    ): ReconciledSeerrHistory {
        val known = history.records.filter { it.request.key == key }
        val affected =
            known.any { saved ->
                selection == null || saved.request.overlaps(selection) || saved.matching(detail)?.overlaps(selection) == true
            }
        if (!affected) return history
        var observed = history
        val first = readPage(0)
        if (first != null) {
            val continuing = progress?.first == first
            observed = observeHistory(history, first, 0, fromTitle = true)
            val pages = progress
            if (pages != null && !pages.complete) {
                if (known.all { it.coveredBy(present[it.request.id]) }) {
                    reset()
                } else if (continuing) {
                    // Until all pages are present a decline or narrower row can hide a replacement.
                    val skip = pages.nextSkip
                    readPage(skip)?.let { observed = observeHistory(observed, it, skip, fromTitle = true) }
                }
            }
        }
        val whole = if (first != null && progress?.complete == true) present.toMap().also { reset() } else null
        val retained =
            observed.records.mapNotNull { saved ->
                if (saved.request.key != key) return@mapNotNull saved
                val absent = detailComplete && whole != null && !saved.identifies(whole[saved.request.id])
                saved.withDetail(detail, absent)
            }
        return observed.copy(records = retained)
    }
}

internal fun List<ReconciledSeerrRequest>.mergeWith(detail: List<SeerrRequestSummary>): List<SeerrRequestSummary> {
    val confirmed =
        map { saved ->
            val titleRow = saved.matching(detail)
            if (saved.request.active && titleRow != null) saved.request.preservingCoverageOf(titleRow) else saved.request
        }
    return (confirmed + detail).distinctBy { it.id to it.quality }
}

private fun SeerrRequestSummary.overlaps(intent: SeerrRequestIntent): Boolean =
    key == intent.key && quality == intent.quality && (key.type == SeerrMediaType.Movie || seasons.any { it in intent.seasons })

private fun SeerrRequestSummary.selection(): SeerrRequestIntent = SeerrRequestIntent(key, quality, seasons.sorted())

private val SeerrRequestSummary.active: Boolean get() = status != SeerrRequestStatus.Declined && status != SeerrRequestStatus.Completed

private fun SeerrRequestSummary.coversActiveSelectionOf(previous: SeerrRequestSummary): Boolean =
    !previous.active || (active && (key.type == SeerrMediaType.Movie || seasons.containsAll(previous.seasons)))

private fun SeerrRequestSummary.preservingCoverageOf(previous: SeerrRequestSummary): SeerrRequestSummary =
    when {
        coversActiveSelectionOf(previous) -> this
        active -> copy(seasons = (seasons + previous.seasons).distinct())
        else -> previous
    }

private fun SeerrRequestSummary.blocks(
    selectedQuality: SeerrQuality,
    season: Int? = null,
): Boolean = quality == selectedQuality && active && (season == null || season in seasons)

internal fun List<SeerrSeason>.eligibleForRequest(
    quality: SeerrQuality,
    specialsEnabled: Boolean,
    requests: List<SeerrRequestSummary>,
): List<Int> =
    filter { season ->
        val availability = if (quality == SeerrQuality.FourK) season.fourKAvailability else season.standardAvailability
        season.episodeCount > 0 &&
            (season.number > 0 || specialsEnabled) &&
            availability in requestableAvailability &&
            requests.none { it.blocks(quality, season.number) }
    }.map { it.number }

private const val HISTORY_PAGES_PER_CHECK = 4
private val unavailableQuota = SeerrQuota(SeerrQuotaKind.Unavailable)
private val requestableAvailability = setOf(SeerrAvailability.Unknown, SeerrAvailability.Deleted)
private val optionalReadFailures =
    setOf(SeerrError.NetworkUnavailable, SeerrError.InvalidResponse, SeerrError.MetadataUnavailable, SeerrError.RateLimited)
private val historyRefreshFailures =
    optionalReadFailures + setOf(SeerrError.PermissionDenied, SeerrError.Blocklisted, SeerrError.QuotaExceeded)
private val uncertainFailures =
    setOf(
        SeerrError.ReconciliationRequired,
        SeerrError.VerificationUnavailable,
        SeerrError.PersistenceFailed,
        SeerrError.RestrictedAccount,
        SeerrError.StaleOwner,
    )
private val logger = diagnosticLogger(DiagnosticTag.MediaRepository)
