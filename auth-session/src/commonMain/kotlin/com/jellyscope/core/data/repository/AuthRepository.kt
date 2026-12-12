// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.data.repository

import com.jellyscope.core.coroutines.platformIoDispatcher
import com.jellyscope.core.data.local.SessionStore
import com.jellyscope.core.data.local.StoreCleanupException
import com.jellyscope.core.data.remote.AuthenticatedRequestContext
import com.jellyscope.core.data.remote.JellyfinApi
import com.jellyscope.core.data.remote.JellyfinApiException
import com.jellyscope.core.data.remote.PublicSystemInfoDto
import com.jellyscope.core.data.remote.ServerUrlNormalizationResult
import com.jellyscope.core.data.remote.ServerUrlNormalizer
import com.jellyscope.core.domain.action.AuthError
import com.jellyscope.core.domain.action.SessionRemovalAuthorization
import com.jellyscope.core.domain.action.SessionRemovalError
import com.jellyscope.core.domain.model.QuickConnectCode
import com.jellyscope.core.domain.model.QuickConnectLoginUpdate
import com.jellyscope.core.domain.model.ServerInfo
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.SessionState
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.platform.DeviceInfoProvider
import com.jellyscope.core.util.DiagnosticOperation
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import com.jellyscope.core.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

interface AuthRepository {
    suspend fun validateServer(input: String): Result<ServerInfo>

    suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<Session>

    fun loginWithQuickConnect(serverInfo: ServerInfo): Flow<Result<QuickConnectLoginUpdate>> =
        flowOf(Result.failure(AuthError.QuickConnectUnavailable))

    suspend fun reauthenticate(
        owner: SessionState.LoggedIn,
        username: String,
        password: String,
    ): Result<Session> = Result.failure(AuthError.AccountNotFound)

    fun reauthenticateWithQuickConnect(
        owner: SessionState.LoggedIn,
        server: ServerInfo,
    ): Flow<Result<QuickConnectLoginUpdate>> = flowOf(Result.failure(AuthError.QuickConnectUnavailable))

    suspend fun addAccount(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<Session> =
        login(
            serverUrl = serverUrl,
            username = username,
            password = password,
        )

    suspend fun signOut(
        accountId: String,
        authorization: SessionRemovalAuthorization = SessionRemovalAuthorization.None,
    ): Result<Unit> = Result.failure(AuthError.AccountNotFound)

    suspend fun logout(authorization: SessionRemovalAuthorization = SessionRemovalAuthorization.None): Result<Unit>

    suspend fun refreshParentalRating(
        expectedSession: Session,
        expectedBoundaryEpoch: Long,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("Parental rating refresh is not implemented."))
}

class DefaultAuthRepository(
    private val jellyfinApi: JellyfinApi,
    private val sessionStore: SessionStore,
    private val sessionRepository: SessionRepository,
    private val sessionTransitionCoordinator: SessionTransitionCoordinator,
    private val deviceInfoProvider: DeviceInfoProvider,
    private val workDispatcher: CoroutineDispatcher = platformIoDispatcher(),
) : AuthRepository {
    override suspend fun validateServer(input: String): Result<ServerInfo> {
        val normalized =
            when (val result = ServerUrlNormalizer.normalize(input)) {
                is ServerUrlNormalizationResult.Normalized -> result.url
                is ServerUrlNormalizationResult.Invalid -> return Result.failure(AuthError.InvalidUrl)
            }

        return runCatchingCancellable {
            withContext(workDispatcher) {
                jellyfinApi.getPublicSystemInfo(normalized).toDomain(serverUrl = normalized)
            }
        }.mapError(DiagnosticOperation.AuthValidateServer)
    }

    override suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<Session> = authenticate(serverUrl, username, password, null)

    override suspend fun reauthenticate(
        owner: SessionState.LoggedIn,
        username: String,
        password: String,
    ): Result<Session> = authenticate(owner.session.serverUrl, username, password, owner)

    private suspend fun authenticate(
        serverUrl: String,
        username: String,
        password: String,
        owner: SessionState.LoggedIn?,
    ): Result<Session> {
        val normalizedServerUrl =
            when (val result = ServerUrlNormalizer.normalize(serverUrl)) {
                is ServerUrlNormalizationResult.Normalized -> result.url
                is ServerUrlNormalizationResult.Invalid -> return Result.failure(AuthError.InvalidUrl)
            }
        val ordinaryAttempt = if (owner == null) sessionTransitionCoordinator.beginAuthenticationAttempt() else null
        return runCatchingCancellable {
            val authenticationAttempt = ordinaryAttempt ?: beginLogin(owner)
            withContext(workDispatcher) {
                val deviceId = sessionStore.readOrCreateDeviceId(deviceInfoProvider::newDeviceId)
                val serverInfo =
                    jellyfinApi
                        .getPublicSystemInfo(normalizedServerUrl)
                        .toDomain(serverUrl = normalizedServerUrl)
                if (owner != null && serverInfo.serverId != owner.session.serverId) throw AuthError.InvalidCredentials
                val authResult =
                    jellyfinApi.authenticateByName(
                        serverUrl = normalizedServerUrl,
                        username = username.trimEnd(),
                        password = password,
                    )
                val session = authResult.toSession(serverInfo, deviceId)
                verifyRecoveryOwner(owner, session)
                sessionRepository.setLoggedIn(session, authenticationAttempt)
                session
            }
        }.mapError(DiagnosticOperation.AuthLogin)
    }

    override fun loginWithQuickConnect(serverInfo: ServerInfo): Flow<Result<QuickConnectLoginUpdate>> = quickConnect(serverInfo, null)

    override fun reauthenticateWithQuickConnect(
        owner: SessionState.LoggedIn,
        server: ServerInfo,
    ): Flow<Result<QuickConnectLoginUpdate>> = quickConnect(server, owner)

    private suspend fun beginLogin(owner: SessionState.LoggedIn?): AuthenticationAttemptToken =
        if (owner == null) {
            sessionTransitionCoordinator.beginAuthenticationAttempt()
        } else {
            sessionTransitionCoordinator.beginAuthenticationAttempt {
                verifyRecoveryOwner(owner)
                val snapshot = withContext(workDispatcher) { sessionStore.readSnapshot() }
                val saved = snapshot.activeSession?.copy(onlineAccessRejected = owner.session.onlineAccessRejected)
                if (snapshot.logoutPending || saved != owner.session.toStored()) throw AuthError.AccountNotFound
            }
        }

    private fun verifyRecoveryOwner(
        owner: SessionState.LoggedIn?,
        authenticated: Session? = null,
    ) {
        if (owner == null) return
        val active = sessionRepository.sessionState.value as? SessionState.LoggedIn
        if (active == null ||
            active.boundaryEpoch != owner.boundaryEpoch ||
            active.session.accountIdentity() != owner.session.accountIdentity()
        ) {
            throw AuthError.AccountNotFound
        }
        if (authenticated != null && authenticated.accountIdentity() != owner.session.accountIdentity()) throw AuthError.InvalidCredentials
    }

    private fun quickConnect(
        serverInfo: ServerInfo,
        owner: SessionState.LoggedIn?,
    ): Flow<Result<QuickConnectLoginUpdate>> =
        flow {
            val authenticationAttempt = beginLogin(owner)
            if (owner != null && (serverInfo.serverId != owner.session.serverId || serverInfo.serverUrl != owner.session.serverUrl)) {
                throw AuthError.InvalidCredentials
            }
            val deviceId = sessionStore.readOrCreateDeviceId(deviceInfoProvider::newDeviceId)
            val initiated = jellyfinApi.initiateQuickConnect(serverInfo.serverUrl)
            val code =
                QuickConnectCode(
                    secret = initiated.secret,
                    code = initiated.code,
                )
            emit(Result.success(QuickConnectLoginUpdate.CodeAvailable(code)))

            var state = initiated
            while (!state.authenticated) {
                emit(Result.success(QuickConnectLoginUpdate.Polling(code)))
                delay(QUICK_CONNECT_POLL_INTERVAL)
                state =
                    jellyfinApi.getQuickConnectState(
                        serverUrl = serverInfo.serverUrl,
                        secret = code.secret,
                    )
            }

            val authResult =
                jellyfinApi.authenticateWithQuickConnect(
                    serverUrl = serverInfo.serverUrl,
                    secret = code.secret,
                )
            val session = authResult.toSession(serverInfo, deviceId)
            verifyRecoveryOwner(owner, session)
            sessionRepository.setLoggedIn(session, authenticationAttempt)
            emit(Result.success(QuickConnectLoginUpdate.Success(session)))
        }.flowOn(workDispatcher).catch { throwable ->
            if (throwable is CancellationException) {
                throw throwable
            }
            authLogger.w {
                formatSafeFailureDiagnostic(
                    stage = "quick-connect",
                    event = "failed",
                    operation = DiagnosticOperation.AuthQuickConnect,
                    throwable = throwable,
                )
            }
            emit(Result.failure(throwable.toAuthError()))
        }

    override suspend fun addAccount(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<Session> =
        login(
            serverUrl = serverUrl,
            username = username,
            password = password,
        )

    override suspend fun signOut(
        accountId: String,
        authorization: SessionRemovalAuthorization,
    ): Result<Unit> =
        runCatchingCancellable {
            sessionRepository.removeAccount(accountId, authorization).getOrThrow()
            Unit
        }.mapError(DiagnosticOperation.AuthSignOut)

    override suspend fun logout(authorization: SessionRemovalAuthorization): Result<Unit> =
        runCatchingCancellable {
            val previousServerUrl =
                when (val state = sessionRepository.sessionState.value) {
                    is SessionState.LoggedIn ->
                        state.session.serverUrl
                    is SessionState.LoggedOut ->
                        state.serverUrl
                    SessionState.Restoring ->
                        null
                }

            sessionRepository.setLoggedOut(previousServerUrl, authorization).getOrThrow()
        }.mapError(DiagnosticOperation.AuthLogout)

    override suspend fun refreshParentalRating(
        expectedSession: Session,
        expectedBoundaryEpoch: Long,
    ): Result<Unit> =
        runCatchingCancellable {
            withContext(workDispatcher) {
                val user = jellyfinApi.getCurrentUser(expectedSession.toRequestContext())
                if (user.id != expectedSession.userId) {
                    throw JellyfinApiException.Unauthorized
                }
                sessionRepository.updateParentalRating(
                    expectedSession = expectedSession,
                    expectedBoundaryEpoch = expectedBoundaryEpoch,
                    maxParentalRating = user.policy?.maxParentalRating,
                )
            }
            Unit
        }.mapError(DiagnosticOperation.RefreshParentalRating)
}

private fun PublicSystemInfoDto.toDomain(serverUrl: String): ServerInfo =
    ServerInfo(
        serverUrl = serverUrl,
        serverId = id?.trim()?.takeIf(String::isNotEmpty) ?: throw AuthError.ServerError(statusCode = null),
        serverName =
            serverName?.trim()?.takeIf(String::isNotEmpty)
                ?: normalizedServerAuthority(serverUrl)
                ?: serverUrl,
        version = version?.trim().orEmpty(),
        productName = productName?.trim().orEmpty(),
    )

private fun com.jellyscope.core.data.remote.AuthenticationResultDto.toSession(
    serverInfo: ServerInfo,
    deviceId: String,
): Session =
    serverInfo.canonicalServerId().let { canonicalServerId ->
        if (!serverId.isNullOrBlank() && serverId != canonicalServerId) {
            throw AuthError.ServerError(statusCode = null)
        }
        Session(
            serverUrl = serverInfo.serverUrl,
            serverId = canonicalServerId,
            serverName = serverInfo.serverName,
            userId = user.id,
            userName = user.name,
            accessToken = accessToken,
            deviceId = deviceId,
            enableContentDownloading = user.policy?.enableContentDownloading == true,
            maxParentalRating = user.policy?.maxParentalRating,
        )
    }

private fun ServerInfo.canonicalServerId(): String =
    serverId.trim().takeIf(String::isNotEmpty) ?: throw AuthError.ServerError(statusCode = null)

private fun normalizedServerAuthority(serverUrl: String): String? =
    serverUrl
        .substringAfter("://", missingDelimiterValue = "")
        .substringBefore('/')
        .trim()
        .takeIf(String::isNotEmpty)

private fun Session.toRequestContext(): AuthenticatedRequestContext =
    AuthenticatedRequestContext(
        serverUrl = serverUrl,
        userId = userId,
        accessToken = accessToken,
    )

private fun <T> Result<T>.mapError(operation: DiagnosticOperation): Result<T> =
    fold(
        onSuccess = { value -> Result.success(value) },
        onFailure = { throwable ->
            if (throwable is CancellationException) {
                throw throwable
            }
            authLogger.w {
                formatSafeFailureDiagnostic(
                    stage = "auth-request",
                    event = "failed",
                    operation = operation,
                    throwable = throwable,
                )
            }
            Result.failure(
                when (throwable) {
                    is SessionRemovalError,
                    is StoreCleanupException,
                    -> throwable
                    else -> throwable.toAuthError()
                },
            )
        },
    )

private fun Throwable.toAuthError(): AuthError =
    when (this) {
        JellyfinApiException.NotReachable -> AuthError.NotReachable
        JellyfinApiException.InvalidCredentials -> AuthError.InvalidCredentials
        JellyfinApiException.Unauthorized -> AuthError.InvalidCredentials
        JellyfinApiException.QuickConnectExpired -> AuthError.QuickConnectExpired
        JellyfinApiException.QuickConnectUnavailable -> AuthError.QuickConnectUnavailable
        is JellyfinApiException.ServerError -> AuthError.ServerError(statusCode)
        is JellyfinApiException.Unexpected -> AuthError.ServerError(statusCode = null)
        is AuthError -> this
        else -> AuthError.ServerError(statusCode = null)
    }

private val QUICK_CONNECT_POLL_INTERVAL = 5.seconds

private val authLogger = diagnosticLogger(DiagnosticTag.AuthRepository)
