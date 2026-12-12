// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

internal data class PlayerInstallationAttempt(
    val launchGeneration: Long,
    val itemId: String,
    val operation: PlayerInstallationOperation,
)

internal enum class PlayerInstallationOperation {
    TimingRestore,
    Controller,
    BackendSwitch,
    Replan,
}
