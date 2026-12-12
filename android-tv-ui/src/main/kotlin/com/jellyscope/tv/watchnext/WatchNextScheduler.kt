// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.jellyscope.core.data.local.ServerScopedStoreRegistry
import com.jellyscope.core.domain.model.AccountIdentity
import com.jellyscope.core.domain.model.SessionState
import java.util.concurrent.TimeUnit

private const val UNIQUE_PERIODIC_WORK_NAME = "WatchNextPeriodicSync"
private const val UNIQUE_IMMEDIATE_WORK_NAME = "WatchNextImmediateSync"
private const val PERIODIC_INTERVAL_HOURS = 1L
private const val BACKOFF_DELAY_MINUTES = 10L

class WatchNextScheduler(
    context: Context,
    activity: Class<out Activity>,
    internal val isEligible: (SessionState.LoggedIn) -> Boolean = { true },
) {
    private val appContext = context.applicationContext
    internal val receiver = ComponentName(appContext, activity)

    fun registerStores(
        registry: ServerScopedStoreRegistry,
        retainDismissalsFor: suspend (AccountIdentity) -> Boolean = { false },
    ) {
        registry.register(WatchNextAccountCacheClearableStore(appContext))
        registry.register(WatchNextDismissalStore(appContext, retainDismissalsFor))
    }

    fun schedulePeriodic() {
        val request =
            PeriodicWorkRequestBuilder<WatchNextSyncWorker>(
                PERIODIC_INTERVAL_HOURS,
                TimeUnit.HOURS,
            ).setBackoffCriteria(
                BackoffPolicy.LINEAR,
                BACKOFF_DELAY_MINUTES,
                TimeUnit.MINUTES,
            ).build()

        WorkManager
            .getInstance(appContext)
            .enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
    }

    fun enqueueImmediate() {
        val request = OneTimeWorkRequestBuilder<WatchNextSyncWorker>().build()
        WorkManager
            .getInstance(appContext)
            .enqueueUniqueWork(
                UNIQUE_IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
    }
}
