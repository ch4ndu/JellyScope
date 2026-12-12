// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.ui.screen.player

import com.jellyscope.core.domain.playback.PlaybackHealthSessionCoordinator
import com.jellyscope.core.domain.playback.PlaybackRuntimeDiagnostics
import com.jellyscope.core.domain.playback.PlayerController
import com.jellyscope.core.domain.playback.PlayerVolumeController
import com.jellyscope.core.domain.playback.PlayerVolumeState
import com.jellyscope.core.domain.playback.VideoOutputObservation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Owns one controller's Main-confined observations. Register this owner before [start] because
 * initial values can run inline and retire the controller before all collectors have started.
 * Playback reporting can itself install a replacement and has a separate handoff.
 */
internal class PlayerControllerObservations(
    parent: CoroutineScope,
    val controller: PlayerController,
    private val health: PlaybackHealthSessionCoordinator,
) {
    private val lifetime = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(parent.coroutineContext + lifetime)
    val isActive: Boolean
        get() = lifetime.isActive
    var volumeControl: PlayerVolumeState? = null
        private set

    fun start(
        onDiagnostics: (PlaybackRuntimeDiagnostics) -> Unit,
        onVideoOutput: (VideoOutputObservation) -> Unit,
        onVolumeChanged: () -> Unit,
    ) {
        scope.launch {
            controller.runtimeDiagnostics.collect { diagnostics ->
                if (isActive) onDiagnostics(diagnostics)
            }
        }
        scope.launch {
            controller.droppedFrameMeasurements.collect { measurement ->
                if (isActive) health.recordDroppedFrameMeasurement(measurement)
            }
        }
        scope.launch {
            controller.videoOutputObservations.collect { observation ->
                if (!isActive) return@collect
                health.observeVideoOutput(observation)
                if (isActive) onVideoOutput(observation)
            }
        }
        scope.launch {
            controller.playbackTransitionObservations.collect { observation ->
                if (isActive) health.observePlaybackTransition(observation)
            }
        }
        if (!isActive) return
        val volumeController = controller as? PlayerVolumeController ?: return
        volumeControl = volumeController.volumeState.value
        scope.launch {
            volumeController.volumeState.collect { state ->
                if (!isActive) return@collect
                volumeControl = state
                onVolumeChanged()
            }
        }
    }

    fun cancel() {
        lifetime.cancel()
    }
}
