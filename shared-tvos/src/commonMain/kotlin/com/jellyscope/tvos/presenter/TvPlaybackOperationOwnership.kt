// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tvos.presenter

internal data class TvInstallationAttempt(
    val launchGeneration: Long,
    val itemId: String,
    val operation: TvInstallationOperation,
)

internal enum class TvInstallationOperation {
    BackendSwitch,
    Replan,
}
