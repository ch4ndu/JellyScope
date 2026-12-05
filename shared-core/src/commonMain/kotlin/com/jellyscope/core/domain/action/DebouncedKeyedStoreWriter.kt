// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.domain.action

import kotlinx.atomicfu.locks.ReentrantLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlinx.atomicfu.locks.withLock as withVisibilityLock

/**
 * Coalesces rapid per-key writes before they reach a store. Same-key calls are
 * debounced by [debounceMs]; a superseded pending write completes early; and the
 * enqueue/flush lane runs on `limitedParallelism(1)` so two rapid same-key calls
 * cannot acquire the mutex out of order on a multi-threaded dispatcher. [save] is
 * non-suspending so UI callers can invoke it from event handlers.
 *
 * [outstanding] exposes the latest value submitted per key from [save] until its write
 * terminates: the enqueue job retires it unless it was handed to a flush job, whose completion
 * retires it on success, failure, or cancellation. A newer same-key value is never retired by an
 * older request. Visibility is transient work state, not evidence of durable success, and a
 * superseded caller's Deferred still completes early.
 */
internal class DebouncedKeyedStoreWriter<K : Any, V : Any>(
    private val scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    private val debounceMs: Long,
    private val write: suspend (K, V) -> Unit,
) {
    private val mutex = Mutex()
    private val writeDispatcher = dispatcher.limitedParallelism(1)

    // Always dispatch ordered submissions so enqueue cannot run inline under visibilityLock.
    private val enqueueDispatcher =
        object : CoroutineDispatcher() {
            override fun dispatch(
                context: CoroutineContext,
                block: Runnable,
            ) = writeDispatcher.dispatch(context, block)
        }

    // Guards the latest completion, visible and pending requests, and handoff; never held across suspension, writes,
    // job cancellation, or Deferred completion. The coroutine mutex may take it, never the reverse.
    private val visibilityLock = ReentrantLock()
    private var latest: Deferred<Unit>? = null
    private val visible = mutableMapOf<K, PendingWrite<V>>()
    private val pending = mutableMapOf<K, PendingWrite<V>>()

    fun save(
        key: K,
        value: V,
    ): Deferred<Unit> {
        val completion = CompletableDeferred<Unit>()
        val request = PendingWrite(value, completion)
        // Publish and dispatch together so publication order matches enqueue order.
        val enqueue =
            visibilityLock.withVisibilityLock {
                latest = completion
                visible[key] = request
                scope.launch(enqueueDispatcher) {
                    mutex.withLock {
                        val flushJob =
                            scope.launch(writeDispatcher, start = CoroutineStart.LAZY) {
                                delay(debounceMs)
                                flush(key, request)
                            }
                        val superseded =
                            visibilityLock.withVisibilityLock {
                                request.flushJob = flushJob
                                pending.put(key, request)
                            }
                        // Replacing the pending entry transfers responsibility for settling the old request here.
                        superseded?.completion?.complete(Unit)
                        superseded?.flushJob?.cancel()
                        flushJob.invokeOnCompletion { cause ->
                            val abandoned =
                                visibilityLock.withVisibilityLock {
                                    retire(key, request)
                                    removePending(key, request)
                                }
                            if (abandoned && cause != null) completion.completeExceptionally(cause)
                        }
                        flushJob.start()
                    }
                }
            }
        // An already-cancelled scope can invoke this handler immediately.
        enqueue.invokeOnCompletion { cause ->
            if (cause == null) return@invokeOnCompletion
            val abandoned =
                visibilityLock.withVisibilityLock {
                    if (request.flushJob != null) return@withVisibilityLock false
                    retire(key, request)
                    true
                }
            if (abandoned) completion.completeExceptionally(cause)
        }
        return completion
    }

    /** Latest value submitted for [key] whose write has not yet terminated. */
    fun outstanding(key: K): V? = visibilityLock.withVisibilityLock { visible[key]?.value }

    fun latestWrite(): Deferred<Unit>? = visibilityLock.withVisibilityLock { latest }

    fun drainLatest(timeoutMs: Long): Job =
        scope.launch(writeDispatcher) {
            val deferred = latestWrite() ?: return@launch
            withTimeoutOrNull(timeoutMs) {
                try {
                    deferred.await()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    // Teardown is best-effort; save() reports persistence failures.
                }
            }
        }

    private suspend fun flush(
        key: K,
        request: PendingWrite<V>,
    ) {
        val claimed =
            mutex.withLock {
                visibilityLock.withVisibilityLock { removePending(key, request) }
            }
        if (!claimed) return
        try {
            write(key, request.value)
            request.completion.complete(Unit)
        } catch (cancellation: CancellationException) {
            request.completion.cancel(cancellation)
            throw cancellation
        } catch (throwable: Throwable) {
            request.completion.completeExceptionally(throwable)
        }
    }

    // Caller holds visibilityLock for both identity checks.
    private fun retire(
        key: K,
        request: PendingWrite<V>,
    ) {
        if (visible[key] === request) visible.remove(key)
    }

    private fun removePending(
        key: K,
        request: PendingWrite<V>,
    ): Boolean {
        if (pending[key] !== request) return false
        pending.remove(key)
        return true
    }

    // Identity, not value equality, distinguishes repeated submissions of the same value.
    private class PendingWrite<V>(
        val value: V,
        val completion: CompletableDeferred<Unit>,
    ) {
        var flushJob: Job? = null
    }
}
