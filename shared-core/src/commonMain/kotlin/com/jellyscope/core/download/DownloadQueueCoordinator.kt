// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.download

import com.jellyscope.core.data.local.DownloadAttemptInvalidationResult
import com.jellyscope.core.data.local.GateHeldBoundaryCommit
import com.jellyscope.core.data.repository.DownloadActiveAttemptRegistration
import com.jellyscope.core.data.repository.DownloadCheckpointFacts
import com.jellyscope.core.data.repository.DownloadCommandCoordinator
import com.jellyscope.core.data.repository.DownloadQueueRepository
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.DownloadCommandResult
import com.jellyscope.core.domain.model.DownloadDeletionResult
import com.jellyscope.core.domain.model.DownloadFailure
import com.jellyscope.core.domain.model.DownloadId
import com.jellyscope.core.domain.model.DownloadPlatformWorkIdentity
import com.jellyscope.core.domain.model.DownloadRecord
import com.jellyscope.core.domain.model.DownloadReservationExtensionResult
import com.jellyscope.core.domain.model.DownloadState
import com.jellyscope.core.domain.model.nextDownloadAttemptGeneration
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.formatSafeFailureDiagnostic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface RegisteredAttemptFinalizationResult {
    data object Started : RegisteredAttemptFinalizationResult

    data object InvalidArtifact : RegisteredAttemptFinalizationResult

    data object StaleAttempt : RegisteredAttemptFinalizationResult
}

/**
 * One application-scoped serialization point for FIFO claims and generation-bound callbacks.
 * Platform hosts may wake it, but they do not select queue order or create another runner.
 */
internal class DownloadQueueCoordinator(
    private val repository: DownloadQueueRepository,
    private val canTransfer: (AccountIdentity) -> Boolean = { true },
) : DownloadCommandCoordinator {
    private val logger = diagnosticLogger(DiagnosticTag.DownloadExecution)
    private val runnerMutex = Mutex()
    private var registeredAttempt: DownloadActiveAttemptRegistration? = null
    private var pendingClaim: PendingClaim? = null
    private val removalPreviewAccounts = mutableSetOf<AccountIdentity>()
    private var removalPreviewReleaseWake: (suspend () -> Result<Unit>)? = null

    // Preflight runs outside the runner lock. Its owner must survive another account's cleanup.
    private class PendingClaim(
        record: DownloadRecord,
    ) {
        val accountIdentity = record.businessKey.accountIdentity
        val attempt = DownloadAttemptIdentity(record.downloadId, record.attemptGeneration)

        fun matches(record: DownloadRecord): Boolean =
            accountIdentity == record.businessKey.accountIdentity &&
                attempt.downloadId == record.downloadId &&
                attempt.attemptGeneration == record.attemptGeneration
    }

    /**
     * Prevents a newly queued row from being claimed while a destructive removal preview is
     * visible. The preview has already quiesced the live writer; keeping the account blocked here
     * is what makes the displayed byte/count snapshot stable until confirmation or dismissal.
     */
    suspend fun beginRemovalPreview(accounts: Set<AccountIdentity>): Boolean =
        runnerMutex.withLock {
            if (accounts.any { account -> account in removalPreviewAccounts }) return@withLock false
            removalPreviewAccounts += accounts
            true
        }

    suspend fun endRemovalPreview(accounts: Set<AccountIdentity>) {
        runnerMutex.withLock {
            removalPreviewAccounts.removeAll(accounts)
        }
    }

    /**
     * Installs the current platform wake used when a dismissed removal preview releases the
     * queue guard.  Registration lives with recovery rather than DI so the cleanup participant
     * can remain common and does not retain a platform scheduler directly.
     */
    suspend fun registerRemovalPreviewReleaseWake(wake: suspend () -> Result<Unit>) {
        runnerMutex.withLock {
            removalPreviewReleaseWake = wake
        }
    }

    /** Runs the registered host wake after the guard has been removed. */
    suspend fun wakeAfterRemovalPreviewRelease(): Result<Unit> {
        val wake = runnerMutex.withLock { removalPreviewReleaseWake }
        return wake?.invoke() ?: Result.success(Unit)
    }

    suspend fun allDownloads(): List<DownloadRecord> = runnerMutex.withLock { repository.allDownloads() }

    suspend fun activeAttempt(accountIdentity: AccountIdentity): DownloadAttemptIdentity? =
        runnerMutex.withLock { activeAttemptLocked(accountIdentity) }

    private suspend fun activeAttemptLocked(accountIdentity: AccountIdentity): DownloadAttemptIdentity? {
        val record = repository.activeRecord() ?: return null
        if (record.businessKey.accountIdentity != accountIdentity || record.state != DownloadState.Downloading) return null
        return DownloadAttemptIdentity(record.downloadId, record.attemptGeneration)
    }

    suspend fun claimNext(
        activeAccount: AccountIdentity,
        platformWorkIdentity: DownloadPlatformWorkIdentity? = null,
    ): DownloadRecord? =
        runnerMutex.withLock {
            if (!canClaimNewWorkLocked(activeAccount)) return@withLock null
            val records = repository.allDownloads()
            val reassociated =
                platformWorkIdentity?.let { identity ->
                    records.firstOrNull { record ->
                        record.platformWorkIdentity == identity &&
                            record.state == DownloadState.Downloading &&
                            record.businessKey.accountIdentity == activeAccount
                    }
                }
            if (reassociated != null) {
                pendingClaim = PendingClaim(reassociated)
                return@withLock reassociated
            }
            if (hasDurableActiveLocked(records)) return@withLock null
            val fifoHead = fifoHeadLocked(records, activeAccount)
            if (fifoHead?.state == DownloadState.BlockedByQuota) return@withLock null
            repository.claimOldest(activeAccount, platformWorkIdentity)?.also { claimed ->
                pendingClaim = PendingClaim(claimed)
            }
        }

    suspend fun claimFailedNetworkRetry(
        record: DownloadRecord,
        platformWorkIdentity: DownloadPlatformWorkIdentity?,
    ): DownloadRecord? =
        runnerMutex.withLock {
            val accountIdentity = record.businessKey.accountIdentity
            if (!canClaimNewWorkLocked(accountIdentity)) return@withLock null
            val records = repository.allDownloads()
            if (hasDurableActiveLocked(records)) return@withLock null
            val current =
                records.firstOrNull { candidate ->
                    candidate.downloadId == record.downloadId &&
                        candidate.attemptGeneration == record.attemptGeneration &&
                        candidate.businessKey.accountIdentity == accountIdentity &&
                        candidate.state == DownloadState.Failed &&
                        candidate.failure == DownloadFailure.Network
                } ?: return@withLock null
            repository
                .claimFailedNetworkRetry(
                    activeAccount = accountIdentity,
                    downloadId = current.downloadId,
                    expectedAttemptGeneration = current.attemptGeneration,
                    platformWorkIdentity = platformWorkIdentity,
                )?.also { claimed ->
                    pendingClaim = PendingClaim(claimed)
                }
        }

    /**
     * A removal preview or transfer denial leaves the FIFO head queued for a later wake.
     * The repository rechecks permission at claim time because it can change after this probe.
     */
    suspend fun hasClaimEligibleWork(activeAccount: AccountIdentity): Boolean =
        runnerMutex.withLock {
            if (!canClaimNewWorkLocked(activeAccount)) return@withLock false
            val records = repository.allDownloads()
            if (hasDurableActiveLocked(records)) return@withLock false
            if (fifoHeadLocked(records, activeAccount)?.state != DownloadState.Queued) return@withLock false
            if (!canTransfer(activeAccount)) {
                logger.i { "stage=download-eligibility event=rejected reason=transfer-denied" }
                return@withLock false
            }
            true
        }

    suspend fun hasBlockedFifoHead(accountIdentity: AccountIdentity): Boolean =
        runnerMutex.withLock {
            fifoHeadLocked(repository.allDownloads(), accountIdentity)?.state == DownloadState.BlockedByQuota
        }

    private fun canClaimNewWorkLocked(accountIdentity: AccountIdentity): Boolean =
        registeredAttempt == null &&
            pendingClaim == null &&
            accountIdentity !in removalPreviewAccounts

    private fun releaseClaimLocked(attempt: DownloadAttemptIdentity) {
        if (pendingClaim?.attempt == attempt) pendingClaim = null
    }

    private fun fifoHeadLocked(
        records: List<DownloadRecord>,
        accountIdentity: AccountIdentity,
    ): DownloadRecord? =
        records
            .filter { record ->
                record.businessKey.accountIdentity == accountIdentity &&
                    (record.state == DownloadState.Queued || record.state == DownloadState.BlockedByQuota)
            }.minByOrNull { record -> record.fifoSequence }

    private fun hasDurableActiveLocked(records: List<DownloadRecord>): Boolean =
        records.any { record ->
            record.state == DownloadState.Downloading || record.state == DownloadState.Finalizing
        }

    /**
     * Associates the real account lease and writer checkpoint callback with one claimed attempt.
     * The coordinator intentionally keeps only one registration and never ages it out.
     */
    suspend fun registerActiveAttempt(registration: DownloadActiveAttemptRegistration): Boolean =
        runnerMutex.withLock {
            if (registeredAttempt != null) return@withLock false
            if (!repository.registerActiveAttempt(registration)) return@withLock false
            registeredAttempt = registration
            releaseClaimLocked(registration.attempt)
            true
        }

    suspend fun updateRegisteredAttemptFacts(
        attempt: DownloadAttemptIdentity,
        physicalBytes: Long,
        checkpointBytes: Long,
    ): Boolean =
        runnerMutex.withLock {
            val registration = registeredAttempt ?: return@withLock false
            if (registration.attempt != attempt) return@withLock false
            if (!repository.updateRegisteredAttemptFacts(attempt, physicalBytes, checkpointBytes)) {
                return@withLock false
            }
            registration.updateFacts(DownloadCheckpointFacts(physicalBytes, checkpointBytes))
            true
        }

    /**
     * Commits the actual sibling-presentation total before its prepared file is made visible.
     * The registered writer and its account lease remain the authority for this Downloading row.
     */
    suspend fun commitRegisteredAttemptPresentationBytes(
        attempt: DownloadAttemptIdentity,
        expectedPresentationBytes: Long,
        presentationBytes: Long,
    ): Boolean =
        runnerMutex.withLock {
            val registration = registeredAttempt ?: return@withLock false
            if (registration.attempt != attempt) return@withLock false
            repository.commitRegisteredAttemptPresentationBytes(
                accountIdentity = registration.accountIdentity,
                attempt = attempt,
                expectedPresentationBytes = expectedPresentationBytes,
                presentationBytes = presentationBytes,
            )
        }

    /** Recovery may repair a known non-live row after the native cancellation barrier. */
    suspend fun reconcilePresentationBytes(
        record: DownloadRecord,
        presentationBytes: Long,
    ): Boolean =
        runnerMutex.withLock {
            if (registeredAttempt?.attempt?.let { attempt ->
                    attempt.downloadId == record.downloadId && attempt.attemptGeneration == record.attemptGeneration
                } == true
            ) {
                return@withLock false
            }
            repository.reconcilePresentationBytes(record, presentationBytes)
        }

    suspend fun updateOriginalSourceFacts(
        attempt: DownloadAttemptIdentity,
        expectedSourceBytes: Long,
        sourceValidator: String,
    ): Boolean =
        runnerMutex.withLock {
            repository.updateOriginalSourceFacts(
                downloadId = attempt.downloadId,
                expectedAttemptGeneration = attempt.attemptGeneration,
                expectedSourceBytes = expectedSourceBytes,
                sourceValidator = sourceValidator,
            )
        }

    /**
     * Closes the one registered writer, persists its final bounded facts, and settles a failure
     * or suspension state for the exact generation.  A missing/stale generation is update-only:
     * the writer registration is discarded and no newer row is touched.
     */
    suspend fun finishRegisteredAttempt(
        attempt: DownloadAttemptIdentity,
        nextState: DownloadState,
        failure: DownloadFailure? = null,
    ): Boolean =
        runnerMutex.withLock {
            val registration =
                registeredAttempt
                    ?: return@withLock false
            if (registration.attempt != attempt) return@withLock false
            val facts = registration.checkpointAndClose()
            if (!repository.updateRegisteredAttemptFacts(attempt, facts.physicalBytes, facts.checkpointBytes)) {
                registeredAttempt = null
                releaseClaimLocked(attempt)
                return@withLock false
            }
            val transitioned =
                repository.transitionAttempt(
                    downloadId = attempt.downloadId,
                    expectedAttemptGeneration = attempt.attemptGeneration,
                    nextState = nextState,
                    failure = failure,
                )
            registeredAttempt = null
            releaseClaimLocked(attempt)
            transitioned
        }

    /**
     * Closes a live writer after its lease has already gone stale without writing any durable
     * facts.  Boundary participants normally checkpoint first; this is the fail-closed cleanup
     * for a response callback that observes the boundary replacement after admission.
     */
    suspend fun closeRegisteredAttemptWithoutCommit(attempt: DownloadAttemptIdentity): Boolean =
        runnerMutex.withLock {
            val registration =
                registeredAttempt
                    ?: return@withLock false
            if (registration.attempt != attempt) return@withLock false
            registration.checkpointAndClose()
            registeredAttempt = null
            releaseClaimLocked(attempt)
            true
        }

    /** Fail-closed boundary cleanup when the live lease became stale during response admission. */
    suspend fun invalidateRegisteredAttemptAfterBoundary(attempt: DownloadAttemptIdentity): DownloadAttemptInvalidationResult =
        runnerMutex.withLock {
            val registration =
                registeredAttempt
                    ?: return@withLock DownloadAttemptInvalidationResult.StaleAttempt
            if (registration.attempt != attempt) return@withLock DownloadAttemptInvalidationResult.StaleAttempt
            val result =
                repository.checkpointAndInvalidateActiveAttempt(
                    accountIdentity = registration.accountIdentity,
                    registration = registration,
                    nextState = DownloadState.Queued,
                )
            registeredAttempt = null
            releaseClaimLocked(attempt)
            result
        }

    /**
     * Closes and checkpoints the writer, validates the exact staging shape, then publishes
     * Finalizing for the same attempt generation.  Validation is deliberately bounded local
     * artifact work and happens while the runner lock is held.
     */
    suspend fun finalizeRegisteredAttempt(
        attempt: DownloadAttemptIdentity,
        validationFailure: DownloadFailure,
        validate: suspend () -> Boolean,
    ): RegisteredAttemptFinalizationResult =
        runnerMutex.withLock {
            val registration =
                registeredAttempt
                    ?: return@withLock RegisteredAttemptFinalizationResult.StaleAttempt
            if (registration.attempt != attempt) {
                return@withLock RegisteredAttemptFinalizationResult.StaleAttempt
            }
            val facts = registration.checkpointAndClose()
            if (!repository.updateRegisteredAttemptFacts(attempt, facts.physicalBytes, facts.checkpointBytes)) {
                registeredAttempt = null
                releaseClaimLocked(attempt)
                return@withLock RegisteredAttemptFinalizationResult.StaleAttempt
            }
            if (!validate()) {
                val failed =
                    repository.transitionAttempt(
                        downloadId = attempt.downloadId,
                        expectedAttemptGeneration = attempt.attemptGeneration,
                        nextState = DownloadState.Failed,
                        failure = validationFailure,
                    )
                registeredAttempt = null
                releaseClaimLocked(attempt)
                return@withLock if (failed) {
                    RegisteredAttemptFinalizationResult.InvalidArtifact
                } else {
                    RegisteredAttemptFinalizationResult.StaleAttempt
                }
            }
            val transitioned =
                repository.transitionAttempt(
                    downloadId = attempt.downloadId,
                    expectedAttemptGeneration = attempt.attemptGeneration,
                    nextState = DownloadState.Finalizing,
                )
            registeredAttempt = null
            releaseClaimLocked(attempt)
            if (transitioned) {
                RegisteredAttemptFinalizationResult.Started
            } else {
                RegisteredAttemptFinalizationResult.StaleAttempt
            }
        }

    /** Runs one bounded local artifact operation without racing writer registration changes. */
    suspend fun <T> withRunnerLock(block: suspend () -> T): T = runnerMutex.withLock { block() }

    suspend fun clearRegisteredAttempt(attempt: DownloadAttemptIdentity): Boolean =
        runnerMutex.withLock {
            val registration = registeredAttempt ?: return@withLock false
            if (registration.attempt != attempt) return@withLock false
            registeredAttempt = null
            releaseClaimLocked(attempt)
            repository.clearRegisteredAttempt(attempt)
        }

    /** Called by a gate-held session participant; this does not reacquire the session gate. */
    suspend fun checkpointAndRequeueForBoundary(
        accountIdentity: AccountIdentity,
        gateHeldBoundaryCommit: GateHeldBoundaryCommit,
    ): DownloadAttemptInvalidationResult =
        runnerMutex.withLock {
            val registration = registeredAttempt
            if (registration == null) {
                val claim = pendingClaim
                if (claim != null) {
                    if (claim.accountIdentity == accountIdentity) {
                        return@withLock invalidateClaimLocked(claim, DownloadState.Queued)
                    }
                    logger.i {
                        "stage=download-claim event=boundary generation=${claim.attempt.attemptGeneration} " +
                            "result=Retained reason=DifferentAccount"
                    }
                }
                return@withLock repository.reconcileFinalizingForBoundary(accountIdentity = accountIdentity)
            }
            if (registration.accountIdentity != accountIdentity) {
                return@withLock repository.reconcileFinalizingForBoundary(accountIdentity = accountIdentity)
            }
            val result =
                repository.checkpointAndRequeueForBoundary(
                    accountIdentity = accountIdentity,
                    registration = registration,
                    gateHeldBoundaryCommit = gateHeldBoundaryCommit,
                )
            when (result) {
                is DownloadAttemptInvalidationResult.Invalidated,
                is DownloadAttemptInvalidationResult.Finalizing,
                DownloadAttemptInvalidationResult.RemovalInProgress,
                DownloadAttemptInvalidationResult.StaleAttempt,
                -> registeredAttempt = null
            }
            if (result !is DownloadAttemptInvalidationResult.StaleAttempt) {
                releaseClaimLocked(registration.attempt)
            }
            result
        }

    /** Only a missing capture permits discovery of a late claim after cancellation. */
    suspend fun checkpointAndSuspendForLifecycle(
        accountIdentity: AccountIdentity,
        attempt: DownloadAttemptIdentity?,
    ): DownloadCommandResult =
        runnerMutex.withLock {
            val target = attempt ?: activeAttemptLocked(accountIdentity) ?: return@withLock DownloadCommandResult.NotFound
            val record = repository.getDownload(accountIdentity, target.downloadId)
            if (record == null || record.state != DownloadState.Downloading) {
                // The repository checks ownership and pending removal without touching a writer.
                return@withLock repository.pause(accountIdentity, target.downloadId)
            }
            if (record.attemptGeneration != target.attemptGeneration) {
                return@withLock DownloadCommandResult.ActiveAttemptUnavailable
            }

            val registration = registeredAttempt
            if (registration != null) {
                if (registration.accountIdentity != accountIdentity || registration.attempt != target) {
                    return@withLock DownloadCommandResult.ActiveAttemptUnavailable
                }
                val result = repository.checkpointAndInvalidateActiveAttempt(accountIdentity, registration, DownloadState.Paused)
                registeredAttempt = null
                if (result == DownloadAttemptInvalidationResult.StaleAttempt) {
                    return@withLock DownloadCommandResult.ActiveAttemptUnavailable
                }
                return@withLock result.toCommandResult()
            }

            val claim = pendingClaim
            val result =
                if (claim != null) {
                    if (!claim.matches(record)) return@withLock DownloadCommandResult.ActiveAttemptUnavailable
                    invalidateClaimLocked(claim, DownloadState.Paused)
                } else {
                    repository.checkpointAndInvalidateUnregisteredAttempt(accountIdentity, target, DownloadState.Paused)
                }
            when (result) {
                is DownloadAttemptInvalidationResult.Invalidated -> DownloadCommandResult.Applied
                DownloadAttemptInvalidationResult.RemovalInProgress -> DownloadCommandResult.RemovalInProgress
                is DownloadAttemptInvalidationResult.Finalizing,
                DownloadAttemptInvalidationResult.StaleAttempt,
                -> DownloadCommandResult.ActiveAttemptUnavailable
            }
        }

    /**
     * Quiesces an app-active transfer back into the runnable FIFO. This is a lifecycle-only path:
     * user Pause continues through [pause], and an Android UIDT orphan continues through the
     * explicit-resume recovery action. The exact attempt captured before wake cancellation is
     * required so a pre-existing user-paused row is never resumed by a later lifecycle event.
     */
    suspend fun checkpointAndRequeueForLifecycle(
        accountIdentity: AccountIdentity,
        attempt: DownloadAttemptIdentity?,
    ): DownloadLifecycleRequeueOutcome =
        runnerMutex.withLock {
            // A claim can arrive between the initial capture and wake cancellation.
            val target =
                attempt
                    ?: activeAttemptLocked(accountIdentity)
                    ?: return@withLock DownloadLifecycleRequeueOutcome.NoActiveAttempt

            val registration = registeredAttempt
            if (registration != null) {
                if (
                    registration.accountIdentity != accountIdentity ||
                    registration.attempt != target
                ) {
                    return@withLock DownloadLifecycleRequeueOutcome.StaleAttempt
                }
                return@withLock when (
                    val result =
                        repository.checkpointAndInvalidateActiveAttempt(
                            accountIdentity = accountIdentity,
                            registration = registration,
                            nextState = DownloadState.Queued,
                        )
                ) {
                    is DownloadAttemptInvalidationResult.Invalidated -> {
                        registeredAttempt = null
                        releaseClaimLocked(target)
                        DownloadLifecycleRequeueOutcome.Requeued
                    }
                    DownloadAttemptInvalidationResult.RemovalInProgress ->
                        DownloadLifecycleRequeueOutcome.RemovalInProgress
                    is DownloadAttemptInvalidationResult.Finalizing ->
                        DownloadLifecycleRequeueOutcome.Finalizing
                    DownloadAttemptInvalidationResult.StaleAttempt ->
                        DownloadLifecycleRequeueOutcome.StaleAttempt
                }
            }

            val claim = pendingClaim
            if (claim?.attempt == target) {
                if (claim.accountIdentity != accountIdentity) return@withLock DownloadLifecycleRequeueOutcome.StaleAttempt
                return@withLock invalidateClaimLocked(claim, DownloadState.Queued).toLifecycleRequeueOutcome()
            }

            // Cancellation can release the slot or advance the generation before this read.
            val record =
                repository.getDownload(accountIdentity, target.downloadId)
                    ?: return@withLock DownloadLifecycleRequeueOutcome.StaleAttempt
            when {
                record.state == DownloadState.Queued &&
                    record.attemptGeneration == nextDownloadAttemptGeneration(target.attemptGeneration) ->
                    DownloadLifecycleRequeueOutcome.AlreadyQueued
                record.state == DownloadState.Downloading ->
                    repository
                        .checkpointAndInvalidateUnregisteredAttempt(
                            accountIdentity = accountIdentity,
                            attempt = target,
                            nextState = DownloadState.Queued,
                        ).toLifecycleRequeueOutcome()
                record.state == DownloadState.Finalizing -> DownloadLifecycleRequeueOutcome.Finalizing
                // A generic coroutine cancellation can close a registered writer through the
                // legacy Paused settlement without revoking its generation. Requeue only when
                // the row is the exact attempt captured before this lifecycle cancellation;
                // user Pause/UIDT recovery revokes the generation and therefore cannot match.
                record.state == DownloadState.Paused &&
                    record.attemptGeneration == target.attemptGeneration ->
                    if (
                        repository.transitionAttempt(
                            downloadId = target.downloadId,
                            expectedAttemptGeneration = target.attemptGeneration,
                            nextState = DownloadState.Queued,
                        )
                    ) {
                        DownloadLifecycleRequeueOutcome.Requeued
                    } else {
                        DownloadLifecycleRequeueOutcome.StaleAttempt
                    }
                else -> DownloadLifecycleRequeueOutcome.NoActiveAttempt
            }
        }

    /** Invalidates a claim that has not registered a writer yet. */
    suspend fun checkpointUnregisteredClaim(
        attempt: DownloadAttemptIdentity,
        nextState: DownloadState,
    ): DownloadAttemptInvalidationResult =
        runnerMutex.withLock {
            val claim = pendingClaim
            if (claim?.attempt != attempt || registeredAttempt != null) {
                return@withLock DownloadAttemptInvalidationResult.StaleAttempt
            }
            invalidateClaimLocked(claim, nextState)
        }

    private suspend fun invalidateClaimLocked(
        claim: PendingClaim,
        nextState: DownloadState,
    ): DownloadAttemptInvalidationResult {
        val generation = claim.attempt.attemptGeneration
        val result =
            try {
                repository.checkpointAndInvalidateUnregisteredAttempt(
                    accountIdentity = claim.accountIdentity,
                    attempt = claim.attempt,
                    nextState = nextState,
                )
            } catch (cancellation: CancellationException) {
                logger.i {
                    "stage=download-claim event=invalidation-cancelled generation=$generation state=${nextState.name} result=Retained"
                }
                throw cancellation
            } catch (throwable: Throwable) {
                logger.w {
                    formatSafeFailureDiagnostic("download-claim", "invalidation-failed", throwable) +
                        " generation=$generation result=Retained"
                }
                throw throwable
            }
        // A stale generation also retires this claim. An interrupted lookup does not.
        if (pendingClaim === claim) pendingClaim = null
        logger.i {
            val outcome =
                when (result) {
                    is DownloadAttemptInvalidationResult.Invalidated -> "Invalidated"
                    is DownloadAttemptInvalidationResult.Finalizing -> "Finalizing"
                    DownloadAttemptInvalidationResult.RemovalInProgress -> "RemovalInProgress"
                    DownloadAttemptInvalidationResult.StaleAttempt -> "StaleAttempt"
                }
            "stage=download-claim event=invalidate generation=$generation state=${nextState.name} result=$outcome"
        }
        currentCoroutineContext().ensureActive()
        return result
    }

    override suspend fun pause(
        accountIdentity: AccountIdentity,
        downloadId: DownloadId,
    ): DownloadCommandResult =
        runnerMutex.withLock {
            val record =
                repository.allDownloads().firstOrNull { candidate -> candidate.downloadId == downloadId }
                    ?: return@withLock DownloadCommandResult.NotFound
            if (record.businessKey.accountIdentity != accountIdentity) {
                return@withLock DownloadCommandResult.AccountNotOwned
            }
            if (record.state != DownloadState.Downloading) {
                return@withLock repository.pause(accountIdentity, downloadId)
            }

            val registration = registeredAttempt
            if (
                registration == null ||
                registration.accountIdentity != accountIdentity ||
                registration.attempt.downloadId != downloadId ||
                registration.attempt.attemptGeneration != record.attemptGeneration
            ) {
                val claim = pendingClaim
                if (registration == null && claim?.matches(record) == true) {
                    val invalidated = invalidateClaimLocked(claim, DownloadState.Paused)
                    if (invalidated is DownloadAttemptInvalidationResult.Invalidated) {
                        return@withLock DownloadCommandResult.Applied
                    }
                    if (invalidated == DownloadAttemptInvalidationResult.RemovalInProgress) {
                        return@withLock DownloadCommandResult.RemovalInProgress
                    }
                }
                return@withLock DownloadCommandResult.ActiveAttemptUnavailable
            }
            val result =
                repository.checkpointAndInvalidateActiveAttempt(
                    accountIdentity = accountIdentity,
                    registration = registration,
                    nextState = DownloadState.Paused,
                )
            registeredAttempt = null
            result.toCommandResult()
        }

    override suspend fun cancel(
        accountIdentity: AccountIdentity,
        downloadId: DownloadId,
    ): DownloadDeletionResult =
        runnerMutex.withLock {
            val record =
                repository.allDownloads().firstOrNull { candidate -> candidate.downloadId == downloadId }
                    ?: return@withLock DownloadDeletionResult.NotFound
            if (record.businessKey.accountIdentity != accountIdentity) {
                return@withLock DownloadDeletionResult.AccountNotOwned
            }
            if (record.state != DownloadState.Downloading) {
                return@withLock repository.cancel(accountIdentity, downloadId)
            }

            val registration = registeredAttempt
            if (
                registration == null ||
                registration.accountIdentity != accountIdentity ||
                registration.attempt.downloadId != downloadId ||
                registration.attempt.attemptGeneration != record.attemptGeneration
            ) {
                val claim = pendingClaim
                if (registration == null && claim?.matches(record) == true) {
                    val invalidated = invalidateClaimLocked(claim, DownloadState.Paused)
                    when (invalidated) {
                        is DownloadAttemptInvalidationResult.Invalidated -> {
                            return@withLock repository.cancel(accountIdentity, downloadId)
                        }
                        DownloadAttemptInvalidationResult.RemovalInProgress -> {
                            return@withLock DownloadDeletionResult.RemovalInProgress
                        }
                        is DownloadAttemptInvalidationResult.Finalizing,
                        DownloadAttemptInvalidationResult.StaleAttempt,
                        -> Unit
                    }
                }
                return@withLock DownloadDeletionResult.ActiveAttemptUnavailable
            }
            when (
                val result =
                    repository.checkpointAndInvalidateActiveAttempt(
                        accountIdentity = accountIdentity,
                        registration = registration,
                        nextState = DownloadState.Paused,
                    )
            ) {
                is DownloadAttemptInvalidationResult.Invalidated -> {
                    registeredAttempt = null
                    repository.cancel(accountIdentity, downloadId)
                }
                DownloadAttemptInvalidationResult.RemovalInProgress -> {
                    registeredAttempt = null
                    DownloadDeletionResult.RemovalInProgress
                }
                is DownloadAttemptInvalidationResult.Finalizing,
                DownloadAttemptInvalidationResult.StaleAttempt,
                -> {
                    registeredAttempt = null
                    DownloadDeletionResult.InvalidState
                }
            }
        }

    suspend fun resume(downloadId: DownloadId): Boolean = requeue(downloadId, setOf(DownloadState.Paused, DownloadState.BlockedByQuota))

    suspend fun retry(downloadId: DownloadId): Boolean = requeue(downloadId, setOf(DownloadState.Failed))

    suspend fun recordProgress(
        attempt: DownloadAttemptIdentity,
        physicalBytes: Long,
        checkpointBytes: Long,
    ): Boolean =
        runnerMutex.withLock {
            repository.updateAttemptProgress(
                downloadId = attempt.downloadId,
                expectedAttemptGeneration = attempt.attemptGeneration,
                physicalBytes = physicalBytes,
                checkpointBytes = checkpointBytes,
            )
        }

    suspend fun extendReservation(
        attempt: DownloadAttemptIdentity,
        requiredReservationBytes: Long,
    ): DownloadReservationExtensionResult =
        runnerMutex.withLock {
            repository.extendAttemptReservation(
                downloadId = attempt.downloadId,
                expectedAttemptGeneration = attempt.attemptGeneration,
                requiredReservationBytes = requiredReservationBytes,
            )
        }

    suspend fun beginFinalizing(attempt: DownloadAttemptIdentity): Boolean = transition(attempt, DownloadState.Finalizing)

    suspend fun completeFinalizing(attempt: DownloadAttemptIdentity): Boolean =
        runnerMutex.withLock {
            repository.completeFinalizing(attempt.downloadId, attempt.attemptGeneration)
        }

    suspend fun fail(
        attempt: DownloadAttemptIdentity,
        failure: DownloadFailure,
    ): Boolean = transition(attempt, DownloadState.Failed, failure)

    /** Settles only a claim that has not registered a writer, releasing the in-memory FIFO lock. */
    suspend fun failClaimedAttempt(
        attempt: DownloadAttemptIdentity,
        failure: DownloadFailure,
    ): Boolean =
        runnerMutex.withLock {
            if (registeredAttempt != null || pendingClaim?.attempt != attempt) return@withLock false
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                repository
                    .transitionAttempt(
                        downloadId = attempt.downloadId,
                        expectedAttemptGeneration = attempt.attemptGeneration,
                        nextState = DownloadState.Failed,
                        failure = failure,
                    ).also { releaseClaimLocked(attempt) }
            }
        }

    suspend fun requeueRecovered(attempt: DownloadAttemptIdentity): Boolean = transition(attempt, DownloadState.Queued)

    suspend fun pauseRecoveredUidt(attempt: DownloadAttemptIdentity): Boolean = transition(attempt, DownloadState.Paused)

    suspend fun reconcileFinalizingForBoundary(accountIdentity: AccountIdentity): DownloadAttemptInvalidationResult =
        runnerMutex.withLock {
            repository.reconcileFinalizingForBoundary(accountIdentity)
        }

    /** Reconciles the exact generation selected by startup recovery and proves it is terminal. */
    suspend fun reconcileFinalizing(attempt: DownloadAttemptIdentity): Boolean =
        runnerMutex.withLock {
            val before =
                repository.allDownloads().firstOrNull { record ->
                    record.downloadId == attempt.downloadId && record.attemptGeneration == attempt.attemptGeneration
                } ?: return@withLock true
            if (before.state != DownloadState.Finalizing) return@withLock false
            repository.reconcileFinalizingForBoundary(before.businessKey.accountIdentity)
            repository
                .allDownloads()
                .firstOrNull { record ->
                    record.downloadId == attempt.downloadId && record.attemptGeneration == attempt.attemptGeneration
                }?.state != DownloadState.Finalizing
        }

    private suspend fun requeue(
        downloadId: DownloadId,
        eligibleStates: Set<DownloadState>,
    ): Boolean =
        runnerMutex.withLock {
            val record =
                repository.allDownloads().firstOrNull { candidate -> candidate.downloadId == downloadId }
                    ?: return@withLock false
            if (record.state !in eligibleStates) return@withLock false
            repository.transitionAttempt(
                downloadId = downloadId,
                expectedAttemptGeneration = record.attemptGeneration,
                nextState = DownloadState.Queued,
            )
        }

    private suspend fun transition(
        attempt: DownloadAttemptIdentity,
        nextState: DownloadState,
        failure: DownloadFailure? = null,
    ): Boolean =
        runnerMutex.withLock {
            repository
                .transitionAttempt(
                    downloadId = attempt.downloadId,
                    expectedAttemptGeneration = attempt.attemptGeneration,
                    nextState = nextState,
                    failure = failure,
                ).also { transitioned ->
                    if (transitioned) releaseClaimLocked(attempt)
                }
        }

    private fun DownloadAttemptInvalidationResult.toCommandResult(): DownloadCommandResult =
        when (this) {
            is DownloadAttemptInvalidationResult.Invalidated -> DownloadCommandResult.Applied
            DownloadAttemptInvalidationResult.RemovalInProgress -> DownloadCommandResult.RemovalInProgress
            is DownloadAttemptInvalidationResult.Finalizing,
            DownloadAttemptInvalidationResult.StaleAttempt,
            -> DownloadCommandResult.InvalidState
        }

    private fun DownloadAttemptInvalidationResult.toLifecycleRequeueOutcome(): DownloadLifecycleRequeueOutcome =
        when (this) {
            is DownloadAttemptInvalidationResult.Invalidated -> DownloadLifecycleRequeueOutcome.Requeued
            DownloadAttemptInvalidationResult.RemovalInProgress -> DownloadLifecycleRequeueOutcome.RemovalInProgress
            is DownloadAttemptInvalidationResult.Finalizing -> DownloadLifecycleRequeueOutcome.Finalizing
            DownloadAttemptInvalidationResult.StaleAttempt -> DownloadLifecycleRequeueOutcome.StaleAttempt
        }
}
