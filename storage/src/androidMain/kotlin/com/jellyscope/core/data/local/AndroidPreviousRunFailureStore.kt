// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.data.local

import android.content.Context

internal class AndroidPreviousRunFailureStore(
    context: Context,
) : PreviousRunFailureStore {
    private val preferences =
        context.applicationContext.getSharedPreferences(
            PREVIOUS_RUN_FAILURE_PREFS_NAME,
            Context.MODE_PRIVATE,
        )

    @Synchronized
    override fun write(
        throwable: Throwable,
        platform: PreviousRunFailurePlatform,
    ) {
        val marker = previousRunFailureMarker(throwable, platform)
        runCatching {
            preferences
                .edit()
                .putInt(PREVIOUS_RUN_FAILURE_SCHEMA_KEY, PREVIOUS_RUN_FAILURE_SCHEMA_VERSION)
                .putString(PREVIOUS_RUN_FAILURE_EXCEPTION_TYPE_KEY, marker.exceptionType)
                .putString(PREVIOUS_RUN_FAILURE_PLATFORM_KEY, marker.platform.wireValue)
                .commit()
        }
    }

    @Synchronized
    override fun consume(): PreviousRunFailureMarker? {
        val values = preferences.all
        if (values.isEmpty()) return null
        val marker =
            decodePreviousRunFailureMarker(
                schemaVersion = values[PREVIOUS_RUN_FAILURE_SCHEMA_KEY] as? Int,
                exceptionType = values[PREVIOUS_RUN_FAILURE_EXCEPTION_TYPE_KEY] as? String,
                platform = values[PREVIOUS_RUN_FAILURE_PLATFORM_KEY] as? String,
            )
        // apply removes the marker from memory now. A later crash commit waits for the queued write.
        runCatching { preferences.edit().clear().apply() }
        return marker
    }

    @Synchronized
    override fun clear() {
        // Opt-out also uses this path, so persist deletion before returning.
        runCatching {
            if (preferences.all.isEmpty()) return
            preferences.edit().clear().commit()
        }
    }
}

private const val PREVIOUS_RUN_FAILURE_PREFS_NAME = "previous_run_failure"
private const val PREVIOUS_RUN_FAILURE_SCHEMA_KEY = "schema_version"
private const val PREVIOUS_RUN_FAILURE_EXCEPTION_TYPE_KEY = "exception_type"
private const val PREVIOUS_RUN_FAILURE_PLATFORM_KEY = "platform"
