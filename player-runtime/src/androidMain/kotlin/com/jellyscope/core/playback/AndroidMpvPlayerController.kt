// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.playback

import android.content.Context
import android.view.Surface
import android.view.View
import com.jellyscope.core.data.local.LocalSubtitleFileStore
import com.jellyscope.core.data.local.LogCollectionPreferenceStore
import com.jellyscope.core.domain.model.PlaybackTimingKind
import com.jellyscope.core.domain.model.Session
import com.jellyscope.core.domain.model.accountIdentity
import com.jellyscope.core.domain.playback.AndroidAudioRouteSource
import com.jellyscope.core.domain.playback.AndroidMpvAudioRouteOutput
import com.jellyscope.core.domain.playback.AudioActivationState
import com.jellyscope.core.domain.playback.DroppedFrameMeasurement
import com.jellyscope.core.domain.playback.EmbeddedAudioSelection
import com.jellyscope.core.domain.playback.EmbeddedSubtitleSelection
import com.jellyscope.core.domain.playback.LocalSubtitleKind
import com.jellyscope.core.domain.playback.NativeTrackMappingReason
import com.jellyscope.core.domain.playback.NativeTrackMappingResult
import com.jellyscope.core.domain.playback.OfflinePrepareResult
import com.jellyscope.core.domain.playback.PlaybackBackendConstructionStage
import com.jellyscope.core.domain.playback.PlaybackBufferPolicy
import com.jellyscope.core.domain.playback.PlaybackDiagnostic
import com.jellyscope.core.domain.playback.PlaybackDiagnosticEvent
import com.jellyscope.core.domain.playback.PlaybackDiagnosticPlatform
import com.jellyscope.core.domain.playback.PlaybackDiagnosticStage
import com.jellyscope.core.domain.playback.PlaybackDiagnosticTrackKind
import com.jellyscope.core.domain.playback.PlaybackError
import com.jellyscope.core.domain.playback.PlaybackHealthMeasurementCapabilities
import com.jellyscope.core.domain.playback.PlaybackNativeAudioOutput
import com.jellyscope.core.domain.playback.PlaybackNativeCommandShape
import com.jellyscope.core.domain.playback.PlaybackNativeFailureReason
import com.jellyscope.core.domain.playback.PlaybackNativePlayerMilestone
import com.jellyscope.core.domain.playback.PlaybackNativeSampleCause
import com.jellyscope.core.domain.playback.PlaybackNativeVideoFormat
import com.jellyscope.core.domain.playback.PlaybackNativeVideoOutput
import com.jellyscope.core.domain.playback.PlaybackOutputColor
import com.jellyscope.core.domain.playback.PlaybackPlan
import com.jellyscope.core.domain.playback.PlaybackRuntimeDiagnostics
import com.jellyscope.core.domain.playback.PlaybackState
import com.jellyscope.core.domain.playback.PlaybackStatus
import com.jellyscope.core.domain.playback.PlayerBackend
import com.jellyscope.core.domain.playback.PlayerController
import com.jellyscope.core.domain.playback.PlayerOperation
import com.jellyscope.core.domain.playback.SubtitleActivationFailureReason
import com.jellyscope.core.domain.playback.SubtitleActivationState
import com.jellyscope.core.domain.playback.SubtitleActivationTarget
import com.jellyscope.core.domain.playback.SubtitleAsset
import com.jellyscope.core.domain.playback.SubtitleStyle
import com.jellyscope.core.domain.playback.SystemAndroidAudioRouteSource
import com.jellyscope.core.domain.playback.VideoOutputEvidence
import com.jellyscope.core.domain.playback.VideoOutputMeasurementCapabilities
import com.jellyscope.core.domain.playback.formatPlaybackDiagnostic
import com.jellyscope.core.domain.playback.mpvDroppedFramePoll
import com.jellyscope.core.domain.playback.mpvOutput
import com.jellyscope.core.domain.playback.mpvVideoDecodingMode
import com.jellyscope.core.domain.playback.playbackExceptionType
import com.jellyscope.core.playback.AndroidMpvLifecycleDecision.Completed
import com.jellyscope.core.playback.AndroidMpvLifecycleDecision.Failed
import com.jellyscope.core.playback.AndroidMpvLifecycleDecision.Ready
import com.jellyscope.core.playback.AndroidMpvLifecycleEvent.EndFile
import com.jellyscope.core.playback.AndroidMpvLifecycleEvent.EofReached
import com.jellyscope.core.playback.AndroidMpvLifecycleEvent.FileLoaded
import com.jellyscope.core.playback.AndroidMpvLifecycleEvent.NativeFailure
import com.jellyscope.core.playback.AndroidMpvLifecycleEvent.Release
import com.jellyscope.core.playback.AndroidMpvLifecycleEvent.StartupTimeout
import com.jellyscope.core.playback.AndroidMpvLifecycleEvent.Stop
import com.jellyscope.core.playback.toMpvSubtitleProperties
import com.jellyscope.core.util.DiagnosticTag
import com.jellyscope.core.util.diagnosticLogger
import com.jellyscope.core.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class AndroidMpvInitializationException(
    val constructionStage: PlaybackBackendConstructionStage,
    val configurationKey: String? = null,
    val nativeFailureCode: Int? = null,
    cause: Throwable? = null,
) : IllegalStateException("mpv native initialization failed", cause)

internal fun androidMpvLoadCommand(
    streamUrl: String,
    startPositionMs: Long,
): Array<String> {
    val normalizedPositionMs = startPositionMs.coerceAtLeast(0L)
    val wholeSeconds = normalizedPositionMs / 1_000L
    val milliseconds = (normalizedPositionMs % 1_000L).toString().padStart(3, '0')
    return arrayOf(
        "loadfile",
        streamUrl,
        "replace",
        "-1",
        "start=$wholeSeconds.$milliseconds",
    )
}

internal fun androidMpvSurfaceOptionFailureDiagnostic(
    prepareSequence: Long?,
    nativeCode: Int,
): String =
    formatPlaybackDiagnostic(
        PlaybackDiagnostic(
            stage = PlaybackDiagnosticStage.NativePlayer,
            event = PlaybackDiagnosticEvent.NativeLifecycle,
            platform = PlaybackDiagnosticPlatform.Android,
            backend = PlayerBackend.Mpv,
            prepareSequence = prepareSequence,
            backendConfigurationKey = "force-window",
            nativeCode = nativeCode.toLong(),
        ),
    )

/** Android in-process mpv controller. Native work is serialized off Main. */
internal class AndroidMpvPlayerController(
    context: Context,
    private val session: Session,
    private val localSubtitleFileStore: LocalSubtitleFileStore? = null,
    private val audioFocusCoordinator: AndroidAudioFocusCoordinator? = null,
    private val engineFactory: AndroidMpvEngineFactory = AndroidMpvDefaultEngineFactory,
    private val nativeDispatcher: CoroutineDispatcher = Dispatchers.IO,
    nativeDispatcherIsAlreadySerial: Boolean = false,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val startupTimeout: Duration = 15.seconds,
    private val seekConfirmationTimeout: Duration = 5.seconds,
    private val networkPolicy: AndroidMpvNetworkPolicyContract =
        AndroidMpvNetworkPolicy(
            context = context.applicationContext,
            session = session,
            localSubtitleFileStore = localSubtitleFileStore,
        ),
    private val enginePolicy: AndroidMpvEnginePolicy =
        androidMpvEnginePolicy(androidMpvDeviceFacts(context.applicationContext)),
    /** The capability provider's route owner; observed for this controller's lifetime. */
    private val audioRoutes: AndroidAudioRouteSource = SystemAndroidAudioRouteSource(context.applicationContext),
    /**
     * mpv's verbose log-file is written only while diagnostics collection is
     * enabled here; absent (tests, missed wiring) means never write to disk.
     */
    private val logCollectionPreferences: LogCollectionPreferenceStore? = null,
    /** Non-null only when construction is already running on the worker dispatcher. */
    initialCaBundlePath: String? = null,
) : PlayerController,
    AndroidPlayerSurfaceBridge {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val nativeScope =
        CoroutineScope(
            SupervisorJob() +
                if (nativeDispatcherIsAlreadySerial) {
                    nativeDispatcher
                } else {
                    nativeDispatcher.limitedParallelism(1)
                },
        )
    private val nativeMutex = Mutex()
    private val releasedFlag = AtomicBoolean(false)
    private val nativeEventGeneration = AtomicLong(NO_NATIVE_EVENT_GENERATION)

    /** Bumped whenever output color is cleared; a native color sample spanning a bump is discarded. */
    private val outputColorReconfiguration = AtomicLong(0L)
    private val nativeLoadOutstanding = AtomicBoolean(false)
    private val expectedReplacementEndFiles = AtomicInteger(0)
    private val hotClockSample = AtomicReference<AndroidMpvHotClockSample?>(null)
    private val hotDiagnosticSample = AtomicReference<AndroidMpvHotDiagnosticSample?>(null)
    private val hotClockSignal = Channel<Unit>(Channel.CONFLATED)
    private val hotDiagnosticSignal = Channel<Unit>(Channel.CONFLATED)
    private val hotSampleEpoch =
        AtomicReference<AndroidMpvHotSampleEpoch>(AndroidMpvHotSampleEpoch.Inactive)
    private val immediateClockGeneration = AtomicLong(NO_NATIVE_EVENT_GENERATION)
    private val immediateClockRequested = AtomicBoolean(false)

    private var engine: AndroidMpvEngine? = null

    // Destroy can throw after invalidating the wrapper handle. Keep the uncertain
    // engine and its leases without issuing another command against that handle.
    @Volatile
    private var unclosedEngine: AndroidMpvEngine? = null

    /** Written on the native queue, read from Main to gate the destroy barrier. */
    @Volatile
    private var engineAttachedSurface: Surface? = null

    /**
     * Surface attach/detach jobs enqueued but not yet completed. The destroy
     * barrier must also stand while an attach is still queued behind a busy
     * native queue — [engineAttachedSurface] only reflects executed attaches.
     */
    private val outstandingSurfaceOps = AtomicInteger(0)

    @Volatile
    private var nativeReady = false

    @Volatile
    private var generation = 0L
    private var lastPlan: PlaybackPlan? = null
    override val retainedPlan: PlaybackPlan?
        get() = lastPlan
    private var lastSubtitleAsset: SubtitleAsset? = null
    private var playIntent = false
    private var playbackFocusAdmitted = audioFocusCoordinator == null
    private var resumeConfirmationFromPositionMs: Long? = null
    private var pendingSeekFromPositionMs: Long? = null
    private var pendingSeekTargetPositionMs: Long? = null
    private var pendingSeekWatchdog: Job? = null
    private var resumeAfterTransientFocusLoss = false

    /**
     * Main-owned: set before a failure clears output color; only an admitted prepare lifts it.
     * The offline-artifact rejection leaves the previous lifecycle untouched, so this, not the
     * lifecycle outcome, keeps a still-running attempt from re-sampling a positive color.
     */
    private var outputColorFailed = false

    /** Changed on the native queue; release() clears both only as the engine is destroyed. */
    private val isDucked = AtomicBoolean(false)
    private val volumeBeforeDuck = AtomicReference<Double?>(null)

    /** Null when route changes cannot be observed; output then stays decoded PCM. */
    @Volatile
    private var audioRouteObservation: AutoCloseable? = null

    /**
     * Native-queue-owned: the latest route output and the audio options last written to the
     * current engine. The latter resets to mpv's defaults whenever a fresh engine initializes.
     */
    private var audioRouteOutput = AndroidMpvAudioRouteOutput()
    private var appliedAudioOutput = AndroidMpvAudioOutput()
    private var surfaceView: AndroidMpvSurfaceView? = null

    @Volatile
    private var attachedSurface: Surface? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var presentation = AndroidSurfacePresentation(AndroidSurfaceResizeMode.Fit)
    private var pendingAudioSelection: EmbeddedAudioSelection? = null
    private var pendingSubtitleSelection: EmbeddedSubtitleSelection? = null
    private var subtitleDisabledExplicitly = false
    private var pendingAudioSelectorId: Long? = null
    private var pendingSubtitleSelectorId: Long? = null
    private var trackDescriptors: List<MpvTrackDescriptor> = emptyList()
    private var trackListObserved = false
    private var externalSubtitleCommandAccepted = false
    private var externalSubtitleTrackTitle: String? = null
    private var networkRequest: AndroidMpvNetworkRequest? = null
    private var startupWatchdog: Job? = null
    private var offlineAdmission = 0L
    private val offlineLeaseHolder = OfflineArtifactLeaseHolder()

    // Guarded by offlineLeaseLock. A loadfile attempt transfers the active lease to native ownership.
    private var unsubmittedOfflineLease: OfflineArtifactLease? = null
    private val pendingNativeStopLeases = mutableListOf<OfflineArtifactLease>()
    private val offlineLeaseLock = Any()
    private var offlinePath: String? = null
    private var offlineArtifactResolver: OfflineArtifactResolver? = null
    private var offlineSidecarPath: String? = null

    /** Platform DI seam; the public controller construction remains remote-compatible. */
    internal fun setOfflineArtifactResolver(resolver: OfflineArtifactResolver) {
        offlineArtifactResolver = resolver
    }

    /** Written from construction/IO/Main paths, read from Main by the watchdog. */
    @Volatile
    private var diagnosticLogPath: String? = null
    private var diagnosticLogWatchdog: Job? = null
    private var diagnosticPreferenceJob: Job? = null
    private var initialAudioGate = false

    @Volatile
    private var tvSurfaceLossGeneration: Long? = null
    private var tvSurfaceReloadAttemptedGeneration: Long? = null

    private data class SurfacePresentationSnapshot(
        val presentation: AndroidSurfacePresentation,
        val width: Int,
        val height: Int,
    )

    private data class PendingEmbeddedSurfacePrepare(
        val generation: Long,
        val plan: PlaybackPlan,
        val subtitleAsset: SubtitleAsset?,
        val offlineLease: OfflineArtifactLease?,
        val surface: SurfacePresentationSnapshot,
        val playbackFacts: PlaybackFacts,
    )

    private val pendingEmbeddedSurfacePrepare = AtomicReference<PendingEmbeddedSurfacePrepare?>(null)
    private var playbackFacts = PlaybackFacts()
    private var outputDropBaseline: Long? = null
    private var decoderDropBaseline: Long? = null
    private var latestOutputDropCount: Long? = null
    private var latestDecoderDropCount: Long? = null
    private var dropBaselineNanos: Long? = null
    private val diagnosticControllerSequence = nextDiagnosticControllerSequence.incrementAndGet()
    private val diagnosticStartedNanos = System.nanoTime()
    private var dropDiagnosticJob: Job? = null
    private var lastDiagnosticDropCounts: Pair<Long?, Long?>? = null
    private val reportedNativeFailures = mutableSetOf<Pair<AndroidMpvLogCategory, PlaybackNativeFailureReason>>()
    private var lastNativeError: PlaybackError? = null
    private var pendingVideoFailure: PlaybackNativeFailureReason? = null
    private var nativeStartObserved = false
    private val reportedVideoFormats = mutableSetOf<PlaybackNativeVideoFormat>()
    private val lifecycle = AndroidMpvLifecycleKernel()
    private val timing = AndroidMpvTimingController(::enqueueTimingOffset)
    private val trackResolutionDiagnostics = TrackResolutionDiagnosticGate()
    private val seekCoalescer =
        SeekCoalescer(
            scope = scope,
            commit = ::commitSeek,
        )

    private val _playbackState =
        MutableStateFlow(
            PlaybackState(
                status = PlaybackStatus.Idle,
                positionMs = 0L,
                durationMs = null,
                bufferedPositionMs = 0L,
            ),
        )
    private val _runtimeDiagnostics = MutableStateFlow(PlaybackRuntimeDiagnostics.EMPTY)
    private val droppedFrameChannel = Channel<DroppedFrameMeasurement>(Channel.BUFFERED)
    private val videoOutputChannel = Channel<com.jellyscope.core.domain.playback.VideoOutputObservation>(Channel.BUFFERED)

    private val engineObserver =
        object : AndroidMpvEngineObserver {
            override fun onEvent(event: AndroidMpvEvent) {
                // Native callbacks must only enqueue.  They never read a
                // property, call a command, or wait for Main.
                val eventGeneration = nativeEventGeneration.get()
                if (event is AndroidMpvEvent.NativeEvent) {
                    when (event.id) {
                        AndroidMpvNativeEventIds.START_FILE -> activateReplacementHotSamples(eventGeneration)
                        AndroidMpvNativeEventIds.END_FILE -> {
                            if (consumeExpectedReplacementEndFile()) return
                            nativeLoadOutstanding.set(false)
                        }
                    }
                }
                if (offerHotNativeEvent(eventGeneration, event)) return
                scope.launch { handleNativeEvent(eventGeneration, event) }
            }
        }

    private val audioActivationConfirmation =
        AudioActivationConfirmation(
            scope = scope,
            platform = com.jellyscope.core.domain.playback.PlaybackDiagnosticPlatform.Android,
            currentState = { _playbackState.value.audioActivation },
            publish = { activation -> _playbackState.update { current -> current.copy(audioActivation = activation) } },
            onActivated = {
                initialAudioGate = false
                tryStartIfReady()
                publishDerivedState()
            },
        )

    private val subtitleActivationConfirmation =
        SubtitleActivationConfirmation(
            scope = scope,
            currentState = { _playbackState.value.subtitleActivation },
            publish = { activation -> _playbackState.update { current -> current.copy(subtitleActivation = activation) } },
            platform = com.jellyscope.core.domain.playback.PlaybackDiagnosticPlatform.Android,
        )

    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()
    override val runtimeDiagnostics: StateFlow<PlaybackRuntimeDiagnostics> = _runtimeDiagnostics.asStateFlow()
    override val droppedFrameMeasurements: Flow<DroppedFrameMeasurement> = droppedFrameChannel.receiveAsFlow()
    override val videoOutputObservations: Flow<com.jellyscope.core.domain.playback.VideoOutputObservation> =
        videoOutputChannel.receiveAsFlow()
    override val videoOutputMeasurementCapabilities = VideoOutputMeasurementCapabilities.Unsupported
    override val platformPlayer: Any? = this
    override val activeBackend: PlayerBackend = PlayerBackend.Mpv
    override val timingController: AndroidMpvTimingController = timing
    private val directVideoOutput = enginePolicy.videoOutput == "mediacodec_embed"
    override val appliesSubtitleStyle: Boolean = !directVideoOutput
    override val supportsVideoSizing: Boolean = !directVideoOutput
    override val playbackHealthMeasurementCapabilities = PlaybackHealthMeasurementCapabilities.BufferingAndDroppedFrames

    init {
        scope.launch { drainHotClockSamples() }
        scope.launch { drainHotDiagnosticSamples() }
        if (initialCaBundlePath != null) {
            try {
                initializeEngine(initialCaBundlePath)
            } catch (throwable: Throwable) {
                releasedFlag.set(true)
                nativeScope.cancel()
                scope.cancel()
                throw throwable
            }
        }
        audioRouteObservation = audioRoutes.observe(::onAudioRouteChanged)
    }

    override fun createSurfaceView(context: Context): View =
        AndroidMpvSurfaceView(
            context = context,
            callbacks =
                object : AndroidMpvSurfaceCallbacks {
                    override fun onSurfaceCreated(
                        owner: AndroidMpvSurfaceView,
                        surface: Surface,
                        width: Int,
                        height: Int,
                    ) {
                        handleSurfaceCreated(owner, surface, width, height)
                    }

                    override fun onSurfaceSizeChanged(
                        owner: AndroidMpvSurfaceView,
                        width: Int,
                        height: Int,
                    ) {
                        handleSurfaceSizeChanged(owner, width, height)
                    }

                    override fun onSurfaceDestroyed(owner: AndroidMpvSurfaceView) {
                        handleSurfaceDestroyed(owner)
                    }
                },
        )

    override fun attachSurface(view: View) {
        if (releasedFlag.get()) return
        val mpvView = view as? AndroidMpvSurfaceView ?: return
        if (surfaceView !== mpvView) {
            val replacingActiveHost = surfaceView != null
            surfaceView = mpvView
            attachedSurface = null
            surfaceWidth = 0
            surfaceHeight = 0
            if (replacingActiveHost) {
                armEmbeddedSurfaceRecovery()
                enqueueNativeSurfaceDetach()
            }
        }
        val currentSurface = mpvView.currentSurface()
        if (currentSurface != null && attachedSurface !== currentSurface) {
            handleSurfaceCreated(
                owner = mpvView,
                surface = currentSurface,
                width = mpvView.currentSurfaceWidth(),
                height = mpvView.currentSurfaceHeight(),
            )
            return
        }
        val surface = attachedSurface ?: return
        enqueueNativeSurfaceAttach(surface)
        tryStartIfReady()
    }

    override fun detachSurface() {
        if (releasedFlag.get()) return
        surfaceView = null
        detachActiveSurface()
    }

    override fun detachSurface(view: View) {
        if (releasedFlag.get()) return
        val mpvView = view as? AndroidMpvSurfaceView ?: return
        if (surfaceView !== mpvView) {
            logNativeMilestone(PlaybackNativePlayerMilestone.StaleSurfaceReleaseIgnored)
            return
        }
        surfaceView = null
        detachActiveSurface()
    }

    private fun detachActiveSurface() {
        attachedSurface = null
        if (enginePolicy.videoOutput == "mediacodec_embed") {
            armEmbeddedSurfaceRecovery()
        } else {
            tvSurfaceLossGeneration = null
        }
        enqueueNativeSurfaceDetach()
        if (enginePolicy.videoOutput != "mediacodec_embed") {
            logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceDetached)
        }
    }

    private fun armEmbeddedSurfaceRecovery() {
        if (enginePolicy.videoOutput != "mediacodec_embed" || releasedFlag.get()) return
        if (lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Active && lastPlan != null) {
            tvSurfaceLossGeneration = generation
            nativeEventGeneration.set(NO_NATIVE_EVENT_GENERATION)
            invalidateHotSamples()
            clearOutputColor()
            nativeReady = false
            startupWatchdog?.cancel()
            startupWatchdog = null
        }
    }

    override fun updatePresentation(presentation: AndroidSurfacePresentation) {
        if (this.presentation == presentation) return
        this.presentation = presentation
        enqueuePresentationUpdate()
    }

    internal fun simulateSurfaceCreatedForTest(
        surface: Surface,
        width: Int = 1_920,
        height: Int = 1_080,
        owner: View? = surfaceView,
    ) {
        val mpvView = owner as? AndroidMpvSurfaceView
        if (mpvView == null) {
            handleActiveSurfaceCreated(surface, width, height)
        } else {
            handleSurfaceCreated(mpvView, surface, width, height)
        }
    }

    internal fun simulateSurfaceDestroyedForTest(owner: View? = surfaceView) {
        val mpvView = owner as? AndroidMpvSurfaceView
        if (mpvView == null) {
            handleActiveSurfaceDestroyed()
        } else {
            handleSurfaceDestroyed(mpvView)
        }
    }

    private fun handleSurfaceCreated(
        owner: AndroidMpvSurfaceView,
        surface: Surface,
        width: Int,
        height: Int,
    ) {
        if (releasedFlag.get()) return
        if (surfaceView !== owner) {
            logNativeMilestone(PlaybackNativePlayerMilestone.StaleSurfaceCallbackIgnored)
            return
        }
        handleActiveSurfaceCreated(surface, width, height)
    }

    private fun handleActiveSurfaceCreated(
        surface: Surface,
        width: Int,
        height: Int,
    ) {
        if (releasedFlag.get()) return
        val shouldReloadForTvSurface =
            enginePolicy.deviceClass == AndroidMpvDeviceClass.Television &&
                tvSurfaceLossGeneration == generation &&
                tvSurfaceReloadAttemptedGeneration != generation &&
                (lifecycle.state.loaded || enginePolicy.videoOutput == "mediacodec_embed") &&
                lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Active &&
                lastPlan != null
        attachedSurface = surface
        surfaceWidth = width
        surfaceHeight = height
        val reloadGeneration = if (shouldReloadForTvSurface) beginTvSurfaceReload() else null
        if (reloadGeneration == null && enginePolicy.videoOutput == "mediacodec_embed") tvSurfaceLossGeneration = null
        val reloadInputs =
            if (reloadGeneration != null) {
                lastPlan?.let { prepareSnapshot(it.copy(startPositionMs = playbackFacts.positionMs), lastSubtitleAsset) }
            } else {
                null
            }
        enqueueNativeSurfaceAttach(surface, resumePending = reloadGeneration == null, reloadInputs = reloadInputs)
        logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceAttached)
        tryStartIfReady()
        publishDerivedState()
    }

    private fun handleSurfaceSizeChanged(
        owner: AndroidMpvSurfaceView,
        width: Int,
        height: Int,
    ) {
        if (surfaceView !== owner || width <= 0 || height <= 0) {
            if (surfaceView !== owner) {
                logNativeMilestone(PlaybackNativePlayerMilestone.StaleSurfaceCallbackIgnored)
            }
            return
        }
        if (surfaceWidth == width && surfaceHeight == height) return
        surfaceWidth = width
        surfaceHeight = height
        enqueuePresentationUpdate()
        logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceSizeChanged)
    }

    private fun handleSurfaceDestroyed(owner: AndroidMpvSurfaceView) {
        if (surfaceView !== owner) {
            logNativeMilestone(PlaybackNativePlayerMilestone.StaleSurfaceCallbackIgnored)
            // A logical attach or detach for this surface may still sit in the
            // serialized native queue. The framework disconnects the Surface as soon
            // as this callback returns, and mpv's VO racing that disconnect deadlocks
            // inside the GL driver against the main thread's buffer teardown (Shield
            // ANR). Hold the callback until the queue has drained past any pending
            // surface work — but only while such work exists or the engine still
            // holds a surface. Released MediaCodec controllers retain the reference
            // through native destruction; never wait behind full destroy on Main.
            if (!releasedFlag.get() && surfaceWorkPending()) {
                awaitNativeQueueBounded(nativeScope.launch { nativeMutex.withLock {} })
            }
            return
        }
        handleActiveSurfaceDestroyed()
    }

    private fun surfaceWorkPending(): Boolean = outstandingSurfaceOps.get() > 0 || engineAttachedSurface != null

    private fun handleActiveSurfaceDestroyed() {
        if (releasedFlag.get()) return
        armEmbeddedSurfaceRecovery()
        if (
            enginePolicy.deviceClass == AndroidMpvDeviceClass.Television &&
            lifecycle.state.loaded &&
            lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Active &&
            lastPlan != null
        ) {
            tvSurfaceLossGeneration = generation
        }
        attachedSurface = null
        if (releasedFlag.get()) return
        // Must complete before surfaceDestroyed returns; see handleSurfaceDestroyed.
        val workPending = surfaceWorkPending()
        val detach = enqueueNativeSurfaceDetach()
        if (workPending) awaitNativeQueueBounded(detach)
        if (enginePolicy.videoOutput != "mediacodec_embed") {
            logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceDetached)
        }
    }

    private fun awaitNativeQueueBounded(job: Job) {
        val released = CountDownLatch(1)
        job.invokeOnCompletion { released.countDown() }
        if (!released.await(NATIVE_SURFACE_RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceReleaseTimedOut, warning = true)
        }
    }

    /** Starts one bounded TV zero-copy recovery for the surface loss just observed. */
    private fun beginTvSurfaceReload(): Long? {
        if (releasedFlag.get() || enginePolicy.deviceClass != AndroidMpvDeviceClass.Television) return null
        val plan = lastPlan ?: return null
        if (
            lifecycle.state.outcome != AndroidMpvLifecycleOutcome.Active ||
            (!lifecycle.state.loaded && enginePolicy.videoOutput != "mediacodec_embed")
        ) {
            return null
        }

        val outgoingGeneration = generation
        val reloadGeneration = outgoingGeneration + 1L
        generation = reloadGeneration
        pendingEmbeddedSurfacePrepare.set(null)
        awaitReplacementHotSamples(reloadGeneration)
        nativeEventGeneration.set(NO_NATIVE_EVENT_GENERATION)
        clearOutputColor()
        tvSurfaceLossGeneration = null
        tvSurfaceReloadAttemptedGeneration = outgoingGeneration
        startupWatchdog?.cancel()
        startupWatchdog = null
        seekCoalescer.cancel()
        clearPendingSeekState()
        lifecycle.prepare(reloadGeneration)
        nativeReady = false
        pendingAudioSelectorId = null
        pendingSubtitleSelectorId = null
        trackDescriptors = emptyList()
        trackListObserved = false
        externalSubtitleCommandAccepted = false
        externalSubtitleTrackTitle = null
        lastNativeError = null
        pendingVideoFailure = null
        nativeStartObserved = false
        reportedVideoFormats.clear()
        playbackFacts = playbackFacts.copy(durationMs = null, paused = true, seeking = false)
        resumeConfirmationFromPositionMs = null
        audioActivationConfirmation.applyInitial(initialAudioActivationFor(plan))
        initialAudioGate = initialAudioActivationFor(plan) is InitialAudioActivation.AwaitNativeMapping
        pendingAudioSelection?.let { selection -> audioActivationConfirmation.begin(selection.target) }
        subtitleActivationConfirmation.beginForPlan(plan, lastSubtitleAsset)
        pendingSubtitleSelection?.let { selection -> subtitleActivationConfirmation.begin(selection.target) }
        publishState(PlaybackStatus.Loading)
        return reloadGeneration
    }

    private suspend fun reloadNativeSurface(
        inputs: PendingEmbeddedSurfacePrepare,
        surface: Surface,
        request: AndroidMpvNetworkRequest?,
        speed: Float,
    ) {
        val requestGeneration = inputs.generation
        val fullPrepare =
            nativeMutex.withLock {
                if (attachedSurface !== surface || !readyForNativeLoad(inputs)) return
                val native = engine
                if (native == null || (enginePolicy.videoOutput == "mediacodec_embed" && request == null)) {
                    return@withLock true
                }
                if (request == null) {
                    postLifecycleFailure(requestGeneration, PlaybackError.Network)
                    return
                }
                var replacementEndExpected = false
                val failure =
                    runCatching {
                        native.setPropertyString("http-header-fields", "")
                        native.setPropertyString("http-header-fields", request.authorizationHeader.orEmpty())
                        native.setPropertyBoolean("pause", true)
                        native.setPropertyDouble("speed", speed.toDouble())
                        refreshAudioRoute()
                        applyAudioOutput(native, desiredAudioOutput(native, speed))
                        applyTimingOffsets(native)
                        applyPresentation(native, inputs.surface)
                        if (attachedSurface !== surface || !readyForNativeLoad(inputs)) return
                        replacementEndExpected = markExpectedReplacementEndFile()
                        nativeReady = true
                        nativeEventGeneration.set(requestGeneration)
                        native.command(androidMpvLoadCommand(request.url, inputs.playbackFacts.positionMs))
                        logNativeMilestone(
                            milestone = PlaybackNativePlayerMilestone.LoadCommandDispatched,
                            commandShape = PlaybackNativeCommandShape.LoadFileUrlFlagsIndexOptions,
                        )
                    }.exceptionOrNull()
                if (failure != null) {
                    nativeReady = false
                    unwindFailedLoadCommand(replacementEndExpected)
                    nativeEventGeneration.compareAndSet(requestGeneration, NO_NATIVE_EVENT_GENERATION)
                    runCatching { native.setPropertyString("http-header-fields", "") }
                    postLifecycleFailure(requestGeneration, PlaybackError.Unknown)
                    return
                }
                postMain {
                    if (requestGeneration == generation && !releasedFlag.get()) {
                        armStartupWatchdog(requestGeneration)
                        request.subtitleRejection?.let { rejection ->
                            failRejectedExternalSubtitle(rejection, requestGeneration)
                        }
                    }
                }
                false
            }
        if (fullPrepare) prepareNative(inputs)
    }

    override fun prepare(
        plan: PlaybackPlan,
        subtitleAsset: SubtitleAsset?,
    ) {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.Prepare)
        offlineAdmission += 1L
        if (plan.streamMode != com.jellyscope.core.domain.playback.StreamMode.Offline) {
            synchronized(offlineLeaseLock) { detachAndRetireOfflineLeaseLocked() }?.release()
            offlinePath = null
            offlineSidecarPath = null
        } else if (offlinePath == null) {
            outputColorFailed = true
            clearOutputColor()
            _playbackState.update { current ->
                current.copy(status = PlaybackStatus.Failed, error = PlaybackError.OfflineArtifactUnavailable)
            }
            return
        }
        outputColorFailed = false
        startupWatchdog?.cancel()
        startupWatchdog = null
        seekCoalescer.cancel()
        nativeEventGeneration.set(NO_NATIVE_EVENT_GENERATION)
        val replacingCurrentPlan = lastPlan != null
        generation += 1L
        if (replacingCurrentPlan) {
            awaitReplacementHotSamples(generation)
        } else {
            activateHotSamples(generation)
        }
        lifecycle.prepare(generation)
        lastPlan = plan
        lastSubtitleAsset = subtitleAsset
        networkRequest = null
        nativeReady = false
        playIntent = false
        resumeConfirmationFromPositionMs = null
        clearPendingSeekState()
        resumeAfterTransientFocusLoss = false
        pendingAudioSelection = null
        pendingSubtitleSelection = null
        subtitleDisabledExplicitly = false
        pendingAudioSelectorId = null
        pendingSubtitleSelectorId = null
        trackDescriptors = emptyList()
        trackListObserved = false
        externalSubtitleCommandAccepted = false
        externalSubtitleTrackTitle = null
        tvSurfaceLossGeneration = null
        pendingEmbeddedSurfacePrepare.set(null)
        tvSurfaceReloadAttemptedGeneration = null
        playbackFacts = PlaybackFacts(positionMs = plan.startPositionMs.coerceAtLeast(0L))
        outputDropBaseline = null
        decoderDropBaseline = null
        latestOutputDropCount = null
        latestDecoderDropCount = null
        dropBaselineNanos = null
        dropDiagnosticJob?.cancel()
        dropDiagnosticJob = null
        lastDiagnosticDropCounts = null
        reportedNativeFailures.clear()
        lastNativeError = null
        pendingVideoFailure = null
        nativeStartObserved = false
        timing.clearForDiscontinuity()
        audioFocusCoordinator?.abandon()
        playbackFocusAdmitted = audioFocusCoordinator == null
        // Queued ahead of prepareNative, so the replacement loads at the unducked base volume.
        enqueueNative(action = ::restoreUnduckedVolume)
        audioActivationConfirmation.applyInitial(initialAudioActivationFor(plan))
        subtitleActivationConfirmation.beginForPlan(plan, subtitleAsset)
        initialAudioGate = initialAudioActivationFor(plan) is InitialAudioActivation.AwaitNativeMapping
        _runtimeDiagnostics.value =
            PlaybackRuntimeDiagnostics.EMPTY.copy(
                prepareEpoch = generation,
                bufferPolicy = PlaybackBufferPolicy.RegularCandidate,
                targetBufferBytes = enginePolicy.maxForwardCacheBytes,
            )
        _playbackState.update { current ->
            current.copy(
                playbackSpeed = plan.playbackSpeed.coerceIn(0.1f, 5f),
                subtitleStyle = plan.subtitleStyle,
                error = null,
                audioUnavailable = false,
            )
        }
        publishState(PlaybackStatus.Loading, positionMs = playbackFacts.positionMs, durationMs = null)
        val inputs = prepareSnapshot(plan, subtitleAsset)
        nativeScope.launch { prepareNative(inputs) }
    }

    override suspend fun prepareOffline(plan: PlaybackPlan): OfflinePrepareResult {
        val unavailable = OfflinePrepareResult.Unavailable(PlaybackError.OfflinePlayerUnavailable(PlayerBackend.Mpv))
        val resolver = offlineArtifactResolver ?: return OfflinePrepareResult.Unavailable(PlaybackError.OfflineArtifactUnavailable)
        val admission =
            withContext(mainDispatcher) {
                if (releasedFlag.get() || unclosedEngine != null) return@withContext null
                stop()
                offlineAdmission
            } ?: return unavailable
        return withContext(nativeDispatcher) {
            val lease =
                when (val resolution = resolver.acquireForOfflinePlan(plan, session.accountIdentity())) {
                    is OfflineArtifactResolution.Available -> resolution.lease
                    is OfflineArtifactResolution.Unavailable ->
                        return@withContext OfflinePrepareResult.Unavailable(PlaybackError.OfflineArtifactUnavailable)
                }
            var installed = false
            try {
                withContext(mainDispatcher) install@{
                    synchronized(offlineLeaseLock) {
                        if (releasedFlag.get() || unclosedEngine != null || admission != offlineAdmission) return@install unavailable
                        offlineLeaseHolder.replace(lease)
                        unsubmittedOfflineLease = lease
                        installed = true
                    }
                    offlinePath = lease.mainPathForController
                    offlineSidecarPath = lease.sidecarPathsForController.firstOrNull()
                    try {
                        prepare(plan)
                        OfflinePrepareResult.Started
                    } catch (_: Throwable) {
                        offlinePath = null
                        offlineSidecarPath = null
                        retireOfflineLeaseAndRetryStop(generation)
                        unavailable
                    }
                }
            } finally {
                if (!installed) lease.release()
            }
        }
    }

    override fun selectEmbeddedAudio(selection: EmbeddedAudioSelection) {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.SelectEmbeddedAudio)
        pendingAudioSelection = selection
        audioActivationConfirmation.begin(selection.target)
        applyPendingAudioSelection()
    }

    override fun selectEmbeddedSubtitle(selection: EmbeddedSubtitleSelection?) {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.SelectEmbeddedSubtitle)
        pendingSubtitleSelection = selection
        pendingSubtitleSelectorId = null
        syncPlanSubtitleTarget(selection?.target)
        if (selection == null) {
            subtitleDisabledExplicitly = true
            externalSubtitleCommandAccepted = false
            externalSubtitleTrackTitle = null
            subtitleActivationConfirmation.clear()
            enqueueNative { native -> native.setPropertyString("sid", "no") }
        } else {
            subtitleDisabledExplicitly = false
            subtitleActivationConfirmation.begin(selection.target)
            applyPendingSubtitleSelection()
        }
    }

    /** Keeps controller-owned reloads aligned with an in-player subtitle switch. */
    private fun syncPlanSubtitleTarget(target: SubtitleActivationTarget?) {
        val plan = lastPlan ?: return
        if (plan.subtitleActivationTarget != target || target?.kind != LocalSubtitleKind.ExternalText) {
            lastSubtitleAsset = null
        }
        lastPlan = plan.withLocalSubtitleTarget(target)
    }

    override fun setPlaybackSpeed(speed: Float) {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.SetPlaybackSpeed)
        val normalized = speed.coerceIn(0.1f, 5f)
        _playbackState.update { current -> current.copy(playbackSpeed = normalized) }
        enqueueNative { native ->
            writeAudioControl(native, normalized) { native.setPropertyDouble("speed", normalized.toDouble()) }
        }
    }

    override fun setSubtitleStyle(style: SubtitleStyle) {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.SetSubtitleStyle)
        _playbackState.update { current -> current.copy(subtitleStyle = style) }
        enqueueSubtitleStyle()
    }

    override fun play() {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.Play)
        playIntent = true
        val admitted =
            PlaybackFocusAdmission.admit(
                requestFocus = { audioFocusCoordinator?.request(generation, ::onAudioFocusEvent) ?: true },
                nativeStart = {
                    playbackFocusAdmitted = true
                    tryStartIfReady()
                },
            )
        if (!admitted) {
            playIntent = false
            playbackFocusAdmitted = false
            publishDerivedState()
            return
        }
        publishDerivedState()
    }

    override fun pause() {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.Pause)
        playIntent = false
        playbackFocusAdmitted = false
        resumeConfirmationFromPositionMs = null
        refreshImmediateClockGeneration()
        resumeAfterTransientFocusLoss = false
        seekCoalescer.flush()
        playbackFacts = playbackFacts.copy(paused = true)
        recordNativeSnapshot(PlaybackNativeSampleCause.PauseRequested)
        enqueueNative { native -> native.setPropertyBoolean("pause", true) }
        publishDerivedState()
    }

    override fun seekTo(positionMs: Long) {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.SeekTo)
        val target = positionMs.coerceAtLeast(0L)
        val origin = pendingSeekFromPositionMs ?: playbackFacts.positionMs
        pendingSeekFromPositionMs = origin
        pendingSeekTargetPositionMs = target
        refreshImmediateClockGeneration()
        logSeekDiagnostic(
            event = PlaybackDiagnosticEvent.SeekStarted,
            sampleCause = PlaybackNativeSampleCause.SeekRequested,
            originPositionMs = origin,
            targetPositionMs = target,
        )
        playbackFacts = playbackFacts.copy(positionMs = target, seeking = true)
        armPendingSeekWatchdog(generation, target)
        publishDerivedState()
        seekCoalescer.request(target)
    }

    private fun commitSeek(target: Long) {
        if (releasedFlag.get()) return
        enqueueNative { native ->
            // The seek watchdog also clears pending state when mpv rejects the command.
            runCatchingCancellable {
                native.command(arrayOf("seek", (target / 1_000.0).toString(), "absolute+exact"))
            }
        }
    }

    override fun stop() {
        pendingEmbeddedSurfacePrepare.set(null)
        if (releasedFlag.get()) return warnReleased(PlayerOperation.Stop)
        offlineAdmission += 1L
        playIntent = false
        resumeConfirmationFromPositionMs = null
        startupWatchdog?.cancel()
        startupWatchdog = null
        seekCoalescer.cancel()
        clearPendingSeekState()
        lifecycle.transition(Stop(generation))
        nativeEventGeneration.set(NO_NATIVE_EVENT_GENERATION)
        invalidateHotSamples()
        clearOutputColor()
        audioFocusCoordinator?.abandon(generation)
        playbackFocusAdmitted = false
        audioActivationConfirmation.clear()
        subtitleActivationConfirmation.clear()
        val (unsubmitted, coveredLeases) =
            synchronized(offlineLeaseLock) { detachAndRetireOfflineLeaseLocked() to pendingNativeStopLeases.toList() }
        unsubmitted?.release()
        nativeScope.launch {
            nativeMutex.withLock {
                val native = engine
                if (releasedFlag.get() && native != null) return@withLock
                native?.setPropertyString("http-header-fields", "")
                if (stopPlaybackOrConfirmAbsent(native)) settleNativeStopLeases(coveredLeases)
                if (native != null && !releasedFlag.get()) restoreUnduckedVolume(native)
            }
        }
        publishState(PlaybackStatus.Idle)
        offlinePath = null
        offlineSidecarPath = null
    }

    override fun retry() {
        if (releasedFlag.get()) return warnReleased(PlayerOperation.Retry)
        val plan = lastPlan?.snapshotForRetry(_playbackState.value) ?: return
        val shouldPlay = playIntent
        val audioSelection = pendingAudioSelection
        val subtitleSelection = pendingSubtitleSelection
        val subtitleOff = subtitleDisabledExplicitly
        val selectionDecision =
            retrySelectionDecision(
                audioSelection = audioSelection,
                subtitleIntent =
                    when {
                        subtitleOff -> RetrySubtitleIntent.ExplicitOff
                        subtitleSelection != null -> RetrySubtitleIntent.Selection(subtitleSelection)
                        else -> RetrySubtitleIntent.Unspecified
                    },
                planSubtitleTarget = plan.subtitleActivationTarget,
            )
        val timingState = timing.timingState.value
        prepare(
            plan,
            if (plan.streamMode == com.jellyscope.core.domain.playback.StreamMode.Offline) {
                null
            } else {
                lastSubtitleAsset ?: plan.subtitleAsset
            },
        )
        timing.restoreForRetry(timingState)
        selectionDecision.audioSelection?.let(::selectEmbeddedAudio)
        when (selectionDecision) {
            is RetrySelectionDecision.RestorePlan -> Unit
            is RetrySelectionDecision.ReassertSubtitleOff -> selectEmbeddedSubtitle(null)
            is RetrySelectionDecision.SelectSubtitle -> selectEmbeddedSubtitle(selectionDecision.selection)
        }
        if (shouldPlay) play()
    }

    override fun release() {
        if (!releasedFlag.compareAndSet(false, true)) return
        offlineAdmission += 1L
        pendingEmbeddedSurfacePrepare.set(null)
        startupWatchdog?.cancel()
        startupWatchdog = null
        diagnosticLogWatchdog?.cancel()
        diagnosticLogWatchdog = null
        seekCoalescer.cancel()
        lifecycle.transition(Release(generation))
        nativeEventGeneration.set(NO_NATIVE_EVENT_GENERATION)
        invalidateHotSamples()
        clearOutputColor()
        audioFocusCoordinator?.abandon(generation)
        audioRouteObservation?.close()
        audioRouteObservation = null
        playbackFocusAdmitted = false
        isDucked.set(false)
        volumeBeforeDuck.set(null)
        resumeConfirmationFromPositionMs = null
        clearPendingSeekState()
        audioActivationConfirmation.clear()
        subtitleActivationConfirmation.clear()
        val observer = engineObserver
        synchronized(offlineLeaseLock) { detachAndRetireOfflineLeaseLocked() }?.release()
        nativeScope.launch {
            nativeMutex.withLock {
                runCatching { engine?.setPropertyString("http-header-fields", "") }
                engine?.takeIf { enginePolicy.videoOutput != "mediacodec_embed" }?.let { native ->
                    runCatching {
                        logRuntimeSurfaceOptionResult(
                            nativeCode = native.setOptionString("force-window", "no"),
                        )
                    }
                    runCatching { native.detachSurface() }
                }
                runCatching { engine?.removeObserver(observer) }
                val destroyed = unclosedEngine == null && runCatching { engine?.destroy() }.isSuccess
                if (destroyed) {
                    engineAttachedSurface = null
                    engine = null
                    logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceEngineDestroyed)
                    val leases =
                        synchronized(offlineLeaseLock) {
                            pendingNativeStopLeases.toList().also { pendingNativeStopLeases.clear() }
                        }
                    leases.forEach(OfflineArtifactLease::release)
                }
            }
            nativeScope.cancel()
        }
        offlinePath = null
        offlineSidecarPath = null
        droppedFrameChannel.close()
        videoOutputChannel.close()
        scope.cancel()
    }

    override fun recordLaunchToFirstFrame(
        prepareEpoch: Long,
        durationMs: Long,
    ) = Unit

    private fun surfaceSnapshot() = SurfacePresentationSnapshot(presentation, surfaceWidth, surfaceHeight)

    private fun prepareSnapshot(
        plan: PlaybackPlan,
        subtitleAsset: SubtitleAsset?,
    ) = PendingEmbeddedSurfacePrepare(generation, plan, subtitleAsset, offlineLeaseHolder.current, surfaceSnapshot(), playbackFacts)

    // Called under nativeMutex. Surface creation takes the same mutex before consuming
    // the record, including when a failed detach destroyed the previous engine.
    private fun readyForNativeLoad(inputs: PendingEmbeddedSurfacePrepare): Boolean {
        val state = lifecycle.state
        if (
            releasedFlag.get() ||
            state.stopped ||
            state.outcome != AndroidMpvLifecycleOutcome.Active ||
            inputs.generation != generation
        ) {
            return false
        }
        if (unclosedEngine != null) {
            synchronized(offlineLeaseLock) {
                if (inputs.offlineLease != null && inputs.offlineLease === unsubmittedOfflineLease && inputs.generation == generation) {
                    detachAndRetireOfflineLeaseLocked()
                } else {
                    null
                }
            }?.release()
            postLifecycleFailure(inputs.generation, PlaybackError.Unknown)
            return false
        }
        if (
            enginePolicy.videoOutput == "mediacodec_embed" &&
            (attachedSurface?.isValid != true || tvSurfaceLossGeneration == inputs.generation)
        ) {
            pendingEmbeddedSurfacePrepare.set(inputs)
            return false
        }
        return true
    }

    private suspend fun prepareNative(inputs: PendingEmbeddedSurfacePrepare) {
        val requestGeneration = inputs.generation
        val plan = inputs.plan
        nativeMutex.withLock {
            if (!readyForNativeLoad(inputs)) return
            val coveredLeases =
                synchronized(offlineLeaseLock) {
                    if (requestGeneration != generation || lifecycle.state.stopped || releasedFlag.get()) return
                    pendingNativeStopLeases.toList()
                }
            val stopSucceeded = stopPlaybackOrConfirmAbsent(engine)
            if (stopSucceeded) {
                settleNativeStopLeases(coveredLeases)
            } else if (coveredLeases.isNotEmpty()) {
                retryNativeStop(requestGeneration)
                postLifecycleFailure(requestGeneration, PlaybackError.Unknown)
                return
            }
            runCatching {
                engine?.setPropertyBoolean("pause", true)
                engine?.setPropertyString("http-header-fields", "")
            }.onFailure {
                postLifecycleFailure(requestGeneration, PlaybackError.Unknown)
                return
            }
            if (plan.streamMode == com.jellyscope.core.domain.playback.StreamMode.Offline) {
                val lease =
                    inputs.offlineLease
                        ?: run {
                            postLifecycleFailure(requestGeneration, PlaybackError.OfflineArtifactUnavailable)
                            return
                        }
                val native =
                    runCatchingCancellable {
                        ensureEngine()
                        engine
                    }.getOrNull()
                if (native == null) {
                    postLifecycleFailure(requestGeneration, PlaybackError.OfflinePlayerUnavailable(PlayerBackend.Mpv))
                    return
                }
                var replacementEndExpected = false
                runCatching {
                    native.setPropertyString("http-header-fields", "")
                    native.setPropertyBoolean("pause", true)
                    val speed = plan.playbackSpeed.coerceIn(0.1f, 5f)
                    native.setPropertyDouble("speed", speed.toDouble())
                    refreshAudioRoute()
                    applyAudioOutput(native, desiredAudioOutput(native, speed))
                    applyTimingOffsets(native)
                    applyPresentation(native, inputs.surface)
                    attachedSurface?.takeIf(Surface::isValid)?.let { surface ->
                        ensureNativeSurfaceAttached(native, surface, inputs.surface, logRetained = true)
                    }
                    if (!readyForNativeLoad(inputs)) return
                    val command = androidMpvLoadCommand(lease.mainPathForController, plan.startPositionMs)
                    synchronized(offlineLeaseLock) {
                        if (
                            requestGeneration != generation ||
                            lifecycle.state.stopped ||
                            releasedFlag.get() ||
                            offlineLeaseHolder.current !== lease
                        ) {
                            return
                        }
                        unsubmittedOfflineLease = null
                    }
                    replacementEndExpected = markExpectedReplacementEndFile()
                    nativeReady = true
                    nativeEventGeneration.set(requestGeneration)
                    native.command(command)
                    logNativeMilestone(
                        milestone = PlaybackNativePlayerMilestone.LoadCommandDispatched,
                        commandShape = PlaybackNativeCommandShape.LoadFileUrlFlagsIndexOptions,
                    )
                }.onFailure {
                    nativeReady = false
                    unwindFailedLoadCommand(replacementEndExpected)
                    nativeEventGeneration.compareAndSet(requestGeneration, NO_NATIVE_EVENT_GENERATION)
                    runCatching { native.setPropertyString("http-header-fields", "") }
                    postLifecycleFailure(requestGeneration, PlaybackError.OfflinePlayerUnavailable(PlayerBackend.Mpv))
                    return
                }
                postMain {
                    if (requestGeneration == generation && !releasedFlag.get()) {
                        armStartupWatchdog(requestGeneration)
                    }
                }
                return
            }
            val request =
                runCatching { networkPolicy.loadRequest(plan, inputs.subtitleAsset) }
                    .getOrElse {
                        postLifecycleFailure(requestGeneration, PlaybackError.Network)
                        return
                    }
            val native =
                runCatchingCancellable {
                    ensureEngine()
                    engine
                }.getOrNull()
            if (native == null) {
                postLifecycleFailure(requestGeneration, PlaybackError.Decoder)
                return
            }
            if (request is AndroidMpvNetworkResult.Rejected) {
                runCatching { native.setPropertyString("http-header-fields", "") }
                postLifecycleFailure(requestGeneration, PlaybackError.Network)
                return
            }
            val accepted = request as AndroidMpvNetworkResult.Accepted
            postMain {
                if (requestGeneration == generation && !releasedFlag.get()) networkRequest = accepted.request
            }
            logNativeMilestone(PlaybackNativePlayerMilestone.NetworkRequestAccepted)
            var replacementEndExpected = false
            runCatching {
                native.setPropertyString("http-header-fields", "")
                native.setPropertyString("http-header-fields", accepted.request.authorizationHeader.orEmpty())
                native.setPropertyBoolean("pause", true)
                val speed = plan.playbackSpeed.coerceIn(0.1f, 5f)
                native.setPropertyDouble("speed", speed.toDouble())
                refreshAudioRoute()
                applyAudioOutput(native, desiredAudioOutput(native, speed))
                applyTimingOffsets(native)
                applyPresentation(native, inputs.surface)
                attachedSurface?.takeIf(Surface::isValid)?.let { surface ->
                    ensureNativeSurfaceAttached(native, surface, inputs.surface, logRetained = true)
                }
                if (!readyForNativeLoad(inputs)) return
                replacementEndExpected = markExpectedReplacementEndFile()
                nativeReady = true
                nativeEventGeneration.set(requestGeneration)
                native.command(androidMpvLoadCommand(accepted.request.url, plan.startPositionMs))
                logNativeMilestone(
                    milestone = PlaybackNativePlayerMilestone.LoadCommandDispatched,
                    commandShape = PlaybackNativeCommandShape.LoadFileUrlFlagsIndexOptions,
                )
            }.onFailure {
                nativeReady = false
                unwindFailedLoadCommand(replacementEndExpected)
                nativeEventGeneration.compareAndSet(requestGeneration, NO_NATIVE_EVENT_GENERATION)
                runCatching { native.setPropertyString("http-header-fields", "") }
                postLifecycleFailure(requestGeneration, PlaybackError.Unknown)
                return
            }
            postMain {
                if (requestGeneration == generation && !releasedFlag.get()) {
                    armStartupWatchdog(requestGeneration)
                    accepted.request.subtitleRejection?.let { rejection ->
                        failRejectedExternalSubtitle(rejection, requestGeneration)
                    }
                }
            }
        }
    }

    private suspend fun ensureEngine() {
        if (engine != null) return
        val trustBundle = networkPolicy.ensureTrustBundle()
        initializeEngine(trustBundle.absolutePath)
    }

    /**
     * mpv's own verbose log is the primary evidence for user-reported playback
     * defects; the in-process observer seam stays reduced to sanitized
     * categories on purpose. One file per engine instance with the previous
     * one retained, in app-internal storage. The RAW file contains secrets —
     * mpv echoes the Authorization header via `http-header-fields` at verbose
     * level (device-verified) — so it never enters client-log uploads and is
     * deleted when diagnostic collection is disabled.
     */
    private fun prepareMpvDiagnosticLog(): String? {
        if (logCollectionPreferences?.enabled?.value != true) return null
        val directory = androidMpvDiagnosticLogDirectory(appContext) ?: return null
        val current = File(directory, ANDROID_MPV_DIAGNOSTIC_LOG_NAME)
        runCatching {
            if (current.exists()) {
                val previous = File(directory, ANDROID_MPV_DIAGNOSTIC_LOG_PREVIOUS_NAME)
                previous.delete()
                current.renameTo(previous)
            }
        }
        diagnosticLogPath = current.absolutePath
        return diagnosticLogPath
    }

    /** Follows mid-session toggles: off closes and forgets the file, on reopens fresh. */
    private fun observeDiagnosticLogPreference() {
        val store = logCollectionPreferences ?: return
        if (diagnosticPreferenceJob != null) return
        diagnosticPreferenceJob =
            scope.launch {
                store.enabled.drop(1).collect { enabled ->
                    enqueueNative { native ->
                        val result = runCatching { requestDiagnosticLogMessages(native, enabled) }.getOrDefault(-1)
                        if (result < 0) {
                            postMain { logNativeMilestone(PlaybackNativePlayerMilestone.VideoFormatCaptureFailed, warning = true) }
                        }
                    }
                    if (enabled) {
                        val path =
                            withContext(Dispatchers.IO) { prepareMpvDiagnosticLog() }
                                ?: return@collect
                        enqueueNative { native -> native.setOptionString("log-file", path) }
                        startDiagnosticLogWatchdog()
                    } else {
                        diagnosticLogWatchdog?.cancel()
                        diagnosticLogWatchdog = null
                        diagnosticLogPath = null
                        enqueueNative { native -> native.setOptionString("log-file", "") }
                    }
                }
            }
    }

    /** Optional format capture must not prevent playback or replace ordinary error reporting. */
    private fun requestDiagnosticLogMessages(
        native: AndroidMpvEngine,
        enabled: Boolean,
    ): Int {
        if (enabled) {
            val result =
                runCatching { native.requestLogMessages(AndroidMpvLogRequestLevel.VideoFormat) }.getOrDefault(-1)
            postMain {
                logNativeMilestone(
                    if (result >= 0) {
                        PlaybackNativePlayerMilestone.VideoFormatCaptureEnabled
                    } else {
                        PlaybackNativePlayerMilestone.VideoFormatCaptureFailed
                    },
                    warning = result < 0,
                )
            }
            if (result >= 0) return result
        }
        val result = native.requestLogMessages(AndroidMpvLogRequestLevel.Error)
        if (!enabled && result >= 0) {
            postMain { logNativeMilestone(PlaybackNativePlayerMilestone.VideoFormatCaptureDisabled) }
        }
        return result
    }

    private fun initializeEngine(caBundlePath: String) {
        if (engine != null) return
        val native =
            try {
                engineFactory.create(appContext)
            } catch (throwable: Throwable) {
                throw AndroidMpvInitializationException(
                    constructionStage = PlaybackBackendConstructionStage.CreateNativeEngine,
                    cause = throwable,
                )
            }
        try {
            val diagnosticLogOptions =
                prepareMpvDiagnosticLog()?.let { path -> mapOf("log-file" to path) }.orEmpty()
            (enginePolicy.options(caBundlePath) + diagnosticLogOptions).forEach { (name, value) ->
                val result =
                    try {
                        native.setOptionString(name, value)
                    } catch (throwable: Throwable) {
                        throw AndroidMpvInitializationException(
                            constructionStage = PlaybackBackendConstructionStage.ApplyNativeOption,
                            configurationKey = name,
                            cause = throwable,
                        )
                    }
                if (result < 0) {
                    throw AndroidMpvInitializationException(
                        constructionStage = PlaybackBackendConstructionStage.ApplyNativeOption,
                        configurationKey = name,
                        nativeFailureCode = result,
                    )
                }
            }
            try {
                native.addObserver(engineObserver)
            } catch (throwable: Throwable) {
                throw AndroidMpvInitializationException(
                    constructionStage = PlaybackBackendConstructionStage.RegisterNativeObservers,
                    cause = throwable,
                )
            }
            try {
                observeProperties(native)
            } catch (throwable: Throwable) {
                throw AndroidMpvInitializationException(
                    constructionStage = PlaybackBackendConstructionStage.ObserveNativeProperty,
                    cause = throwable,
                )
            }
            val logRequestResult =
                try {
                    requestDiagnosticLogMessages(native, logCollectionPreferences?.enabled?.value == true)
                } catch (throwable: Throwable) {
                    throw AndroidMpvInitializationException(
                        constructionStage = PlaybackBackendConstructionStage.ApplyNativeOption,
                        configurationKey = "mpv-log-level",
                        cause = throwable,
                    )
                }
            if (logRequestResult < 0) {
                throw AndroidMpvInitializationException(
                    constructionStage = PlaybackBackendConstructionStage.ApplyNativeOption,
                    configurationKey = "mpv-log-level",
                    nativeFailureCode = logRequestResult,
                )
            }
            try {
                native.initialize()
            } catch (throwable: Throwable) {
                throw AndroidMpvInitializationException(
                    constructionStage = PlaybackBackendConstructionStage.InitializeNativeEngine,
                    cause = throwable,
                )
            }
            engine = native
            // A fresh engine starts at mpv's audio defaults, whatever the destroyed one last held.
            appliedAudioOutput = AndroidMpvAudioOutput()
            startDiagnosticLogWatchdog()
            observeDiagnosticLogPreference()
        } catch (throwable: Throwable) {
            runCatching { native.removeObserver(engineObserver) }
            runCatching { native.destroy() }
            throw throwable
        }
    }

    /**
     * mpv's log-file has no native size cap; a repeating per-frame error can
     * grow it by tens of MB per hour. Once the file crosses the cap, close it
     * (empty log-file option) and leave a final marker in app logs.
     */
    private fun startDiagnosticLogWatchdog() {
        val path = diagnosticLogPath ?: return
        diagnosticLogWatchdog?.cancel()
        diagnosticLogWatchdog =
            scope.launch {
                while (true) {
                    delay(DIAGNOSTIC_LOG_SIZE_POLL_MS)
                    val size =
                        withContext(Dispatchers.IO) {
                            runCatching { File(path).length() }.getOrDefault(0L)
                        }
                    if (size > DIAGNOSTIC_LOG_MAX_BYTES) {
                        enqueueNative { native -> native.setOptionString("log-file", "") }
                        androidMpvControllerLogger.w {
                            "mpv diagnostic log capped at $size bytes; further native logging disabled for this engine"
                        }
                        break
                    }
                }
            }
    }

    private fun observeProperties(native: AndroidMpvEngine) {
        native.observeProperty("track-list", AndroidMpvPropertyFormat.STRING)
        listOf(
            "pause",
            "paused-for-cache",
            "seeking",
            "core-idle",
            "idle-active",
            "eof-reached",
        ).forEach { name -> native.observeProperty(name, AndroidMpvPropertyFormat.FLAG) }
        listOf("time-pos", "duration", "demuxer-cache-time", "cache-speed", "speed", "container-fps").forEach { name ->
            native.observeProperty(name, AndroidMpvPropertyFormat.DOUBLE)
        }
        listOf(
            "aid",
            "sid",
            "width",
            "height",
            "frame-drop-count",
            "decoder-frame-drop-count",
        ).forEach { name -> native.observeProperty(name, AndroidMpvPropertyFormat.INT64) }
        (listOf("video-codec", "hwdec-current", "video-format") + OUTPUT_COLOR_PROPERTIES).forEach { name ->
            native.observeProperty(name, AndroidMpvPropertyFormat.STRING)
        }
    }

    private fun offerHotNativeEvent(
        eventGeneration: Long,
        event: AndroidMpvEvent,
    ): Boolean {
        val acceptsOffer =
            !releasedFlag.get() &&
                eventGeneration != NO_NATIVE_EVENT_GENERATION &&
                activeHotGeneration() == eventGeneration
        return when (event) {
            is AndroidMpvEvent.PropertyDouble ->
                when (event.name) {
                    "time-pos" -> {
                        if (acceptsOffer && event.value.isFinite()) {
                            if (
                                mergeHotClockSample(
                                    eventGeneration = eventGeneration,
                                    positionMs = (event.value * 1_000.0).roundToLong().coerceAtLeast(0L),
                                )
                            ) {
                                signalHotClock(eventGeneration, mayCompleteTransition = true)
                            }
                        }
                        true
                    }
                    "demuxer-cache-time" -> {
                        if (acceptsOffer && event.value.isFinite()) {
                            if (
                                mergeHotClockSample(
                                    eventGeneration = eventGeneration,
                                    bufferedPositionMs = (event.value * 1_000.0).roundToLong().coerceAtLeast(0L),
                                )
                            ) {
                                signalHotClock(eventGeneration, mayCompleteTransition = false)
                            }
                        }
                        true
                    }
                    "cache-speed" -> {
                        if (acceptsOffer && event.value.isFinite()) {
                            if (
                                mergeHotDiagnosticSample(eventGeneration) { current ->
                                    current.copy(cacheSpeedBytesPerSecond = event.value)
                                }
                            ) {
                                hotDiagnosticSignal.trySend(Unit)
                            }
                        }
                        true
                    }
                    "container-fps" -> {
                        if (acceptsOffer && event.value.isFinite()) {
                            if (
                                mergeHotDiagnosticSample(eventGeneration) { current ->
                                    current.copy(containerFps = event.value)
                                }
                            ) {
                                hotDiagnosticSignal.trySend(Unit)
                            }
                        }
                        true
                    }
                    else -> false
                }
            is AndroidMpvEvent.PropertyLong ->
                when (event.name) {
                    "frame-drop-count" -> {
                        if (
                            acceptsOffer &&
                            mergeHotDiagnosticSample(eventGeneration) { current ->
                                current.copy(outputDropCount = event.value)
                            }
                        ) {
                            hotDiagnosticSignal.trySend(Unit)
                        }
                        true
                    }
                    "decoder-frame-drop-count" -> {
                        if (
                            acceptsOffer &&
                            mergeHotDiagnosticSample(eventGeneration) { current ->
                                current.copy(decoderDropCount = event.value)
                            }
                        ) {
                            hotDiagnosticSignal.trySend(Unit)
                        }
                        true
                    }
                    else -> false
                }
            else -> false
        }
    }

    private fun signalHotClock(
        eventGeneration: Long,
        mayCompleteTransition: Boolean,
    ) {
        if (mayCompleteTransition && immediateClockGeneration.get() == eventGeneration) {
            immediateClockRequested.set(true)
        }
        hotClockSignal.trySend(Unit)
    }

    private fun signalBufferedAheadDiagnostic(eventGeneration: Long) {
        if (mergeHotDiagnosticSample(eventGeneration) { current -> current.copy(bufferedAheadDirty = true) }) {
            hotDiagnosticSignal.trySend(Unit)
        }
    }

    private fun mergeHotClockSample(
        eventGeneration: Long,
        positionMs: Long? = null,
        bufferedPositionMs: Long? = null,
    ): Boolean {
        while (true) {
            if (activeHotGeneration() != eventGeneration) return false
            val current = hotClockSample.get()
            if (current != null && current.generation > eventGeneration) return false
            val base =
                current?.takeIf { sample -> sample.generation == eventGeneration }
                    ?: AndroidMpvHotClockSample(generation = eventGeneration)
            val updated =
                base.copy(
                    positionMs = positionMs ?: base.positionMs,
                    bufferedPositionMs = bufferedPositionMs ?: base.bufferedPositionMs,
                )
            if (hotClockSample.compareAndSet(current, updated)) {
                if (activeHotGeneration() == eventGeneration) return true
                hotClockSample.compareAndSet(updated, null)
                return false
            }
        }
    }

    private fun mergeHotDiagnosticSample(
        eventGeneration: Long,
        transform: (AndroidMpvHotDiagnosticSample) -> AndroidMpvHotDiagnosticSample,
    ): Boolean {
        while (true) {
            if (activeHotGeneration() != eventGeneration) return false
            val current = hotDiagnosticSample.get()
            if (current != null && current.generation > eventGeneration) return false
            val base =
                current?.takeIf { sample -> sample.generation == eventGeneration }
                    ?: AndroidMpvHotDiagnosticSample(generation = eventGeneration)
            val updated = transform(base)
            if (hotDiagnosticSample.compareAndSet(current, updated)) {
                if (activeHotGeneration() == eventGeneration) return true
                hotDiagnosticSample.compareAndSet(updated, null)
                return false
            }
        }
    }

    private suspend fun drainHotClockSamples() =
        coroutineScope {
            var cooldown: Deferred<Unit>? = null
            var cadenceGeneration = NO_NATIVE_EVENT_GENERATION
            var pendingCadencedSample = false
            while (isActive) {
                val activeCooldown = cooldown
                if (activeCooldown == null) {
                    hotClockSignal.receive()
                    immediateClockRequested.set(false)
                    cadenceGeneration = activeHotGeneration()
                    val published = drainHotClockSample()
                    pendingCadencedSample = false
                    cooldown =
                        if (published) {
                            async { delay(HOT_CLOCK_PUBLICATION_INTERVAL_MS) }
                        } else {
                            null
                        }
                } else {
                    select<Unit> {
                        hotClockSignal.onReceive {
                            val signaledGeneration = activeHotGeneration()
                            if (signaledGeneration != cadenceGeneration) {
                                activeCooldown.cancel()
                                cadenceGeneration = signaledGeneration
                                immediateClockRequested.set(false)
                                val published = drainHotClockSample()
                                pendingCadencedSample = false
                                cooldown =
                                    if (published) {
                                        async { delay(HOT_CLOCK_PUBLICATION_INTERVAL_MS) }
                                    } else {
                                        null
                                    }
                            } else if (immediateClockRequested.compareAndSet(true, false)) {
                                activeCooldown.cancel()
                                val published = drainHotClockSample()
                                pendingCadencedSample = false
                                cooldown =
                                    if (published) {
                                        async { delay(HOT_CLOCK_PUBLICATION_INTERVAL_MS) }
                                    } else {
                                        null
                                    }
                            } else {
                                pendingCadencedSample = true
                            }
                        }
                        activeCooldown.onAwait {
                            cooldown = null
                            if (pendingCadencedSample) {
                                val published = drainHotClockSample()
                                pendingCadencedSample = false
                                cooldown =
                                    if (published) {
                                        async { delay(HOT_CLOCK_PUBLICATION_INTERVAL_MS) }
                                    } else {
                                        null
                                    }
                            }
                        }
                    }
                }
            }
        }

    private suspend fun drainHotDiagnosticSamples() =
        coroutineScope {
            var cooldown: Deferred<Unit>? = null
            var cadenceGeneration = NO_NATIVE_EVENT_GENERATION
            var pendingCadencedSample = false
            while (isActive) {
                val activeCooldown = cooldown
                if (activeCooldown == null) {
                    hotDiagnosticSignal.receive()
                    cadenceGeneration = activeHotGeneration()
                    val published = drainHotDiagnosticSample()
                    pendingCadencedSample = false
                    cooldown =
                        if (published) {
                            async { delay(HOT_DIAGNOSTIC_PUBLICATION_INTERVAL_MS) }
                        } else {
                            null
                        }
                } else {
                    select<Unit> {
                        hotDiagnosticSignal.onReceive {
                            val signaledGeneration = activeHotGeneration()
                            if (signaledGeneration != cadenceGeneration) {
                                activeCooldown.cancel()
                                cadenceGeneration = signaledGeneration
                                val published = drainHotDiagnosticSample()
                                pendingCadencedSample = false
                                cooldown =
                                    if (published) {
                                        async { delay(HOT_DIAGNOSTIC_PUBLICATION_INTERVAL_MS) }
                                    } else {
                                        null
                                    }
                            } else {
                                pendingCadencedSample = true
                            }
                        }
                        activeCooldown.onAwait {
                            cooldown = null
                            if (pendingCadencedSample) {
                                val published = drainHotDiagnosticSample()
                                pendingCadencedSample = false
                                cooldown =
                                    if (published) {
                                        async { delay(HOT_DIAGNOSTIC_PUBLICATION_INTERVAL_MS) }
                                    } else {
                                        null
                                    }
                            }
                        }
                    }
                }
            }
        }

    private fun drainHotClockSample(): Boolean {
        val sample = hotClockSample.getAndSet(null) ?: return false
        if (!acceptsHotSample(sample.generation)) return false
        sample.positionMs?.let(::handleObservedPosition)
        sample.bufferedPositionMs?.let { bufferedPositionMs ->
            playbackFacts = playbackFacts.copy(bufferedPositionMs = bufferedPositionMs)
        }
        // The diagnostic drain reads playbackFacts, so signal it after applying
        // this sample; paused playback may supply no later clock update.
        signalBufferedAheadDiagnostic(sample.generation)
        publishDerivedState()
        return true
    }

    private fun drainHotDiagnosticSample(): Boolean {
        val sample = hotDiagnosticSample.getAndSet(null) ?: return false
        if (!acceptsHotSample(sample.generation)) return false
        val droppedFrames =
            if (sample.outputDropCount != null || sample.decoderDropCount != null) {
                observeDroppedFrames(sample.outputDropCount, sample.decoderDropCount)
            } else {
                null
            }
        updateDiagnostics { current ->
            var next = current
            droppedFrames?.let { dropped ->
                next =
                    next.copy(
                        droppedVideoFrames = dropped.total,
                        outputDroppedVideoFrames = dropped.output,
                        decoderDroppedVideoFrames = dropped.decoder,
                        droppedVideoFramesPerSecond = dropped.ratePerSecond ?: next.droppedVideoFramesPerSecond,
                    )
            }
            sample.cacheSpeedBytesPerSecond?.let { speed ->
                next = next.copy(bandwidthEstimateBps = (speed * 8.0).roundToLong().takeIf { value -> value > 0L })
            }
            sample.containerFps?.let { fps ->
                next = next.copy(videoFrameRate = fps.takeIf { value -> value > 0.0 })
            }
            if (sample.bufferedAheadDirty) {
                next =
                    next.copy(
                        bufferedAheadMs =
                            (playbackFacts.bufferedPositionMs - playbackFacts.positionMs).coerceAtLeast(0L),
                    )
            }
            next
        }
        return true
    }

    private fun acceptsHotSample(sampleGeneration: Long): Boolean =
        !releasedFlag.get() &&
            !lifecycle.state.stopped &&
            sampleGeneration != NO_NATIVE_EVENT_GENERATION &&
            sampleGeneration == activeHotGeneration() &&
            sampleGeneration == generation

    private fun activateHotSamples(sampleGeneration: Long) {
        invalidateHotSamples()
        hotSampleEpoch.set(AndroidMpvHotSampleEpoch.Active(sampleGeneration))
    }

    private fun awaitReplacementHotSamples(sampleGeneration: Long) {
        invalidateHotSamples()
        hotSampleEpoch.set(AndroidMpvHotSampleEpoch.AwaitingStart(sampleGeneration))
    }

    private fun activateReplacementHotSamples(sampleGeneration: Long) {
        while (true) {
            val epoch = hotSampleEpoch.get()
            if (
                epoch !is AndroidMpvHotSampleEpoch.AwaitingStart ||
                epoch.generation != sampleGeneration ||
                expectedReplacementEndFiles.get() > 0
            ) {
                return
            }
            if (
                hotSampleEpoch.compareAndSet(
                    epoch,
                    AndroidMpvHotSampleEpoch.Active(sampleGeneration),
                )
            ) {
                return
            }
        }
    }

    private fun invalidateHotSamples() {
        hotSampleEpoch.set(AndroidMpvHotSampleEpoch.Inactive)
        hotClockSample.set(null)
        hotDiagnosticSample.set(null)
        immediateClockGeneration.set(NO_NATIVE_EVENT_GENERATION)
        immediateClockRequested.set(false)
        while (hotClockSignal.tryReceive().isSuccess) {
            // Drain obsolete wake-ups; an in-flight drain is still generation-checked.
        }
        while (hotDiagnosticSignal.tryReceive().isSuccess) {
            // Drain obsolete wake-ups; an in-flight drain is still generation-checked.
        }
        hotClockSignal.trySend(Unit)
        hotDiagnosticSignal.trySend(Unit)
    }

    private fun activeHotGeneration(): Long =
        (hotSampleEpoch.get() as? AndroidMpvHotSampleEpoch.Active)?.generation
            ?: NO_NATIVE_EVENT_GENERATION

    private suspend fun handleNativeEvent(
        eventGeneration: Long,
        event: AndroidMpvEvent,
    ) {
        if (
            releasedFlag.get() ||
            lifecycle.state.stopped ||
            eventGeneration == NO_NATIVE_EVENT_GENERATION ||
            eventGeneration != generation ||
            (enginePolicy.videoOutput == "mediacodec_embed" && tvSurfaceLossGeneration == generation)
        ) {
            return
        }
        when (event) {
            is AndroidMpvEvent.VideoFormat -> {
                if (
                    logCollectionPreferences?.enabled?.value != true ||
                    reportedVideoFormats.size >= 16 ||
                    !reportedVideoFormats.add(event.format)
                ) {
                    return
                }
                androidMpvControllerLogger.i {
                    formatPlaybackDiagnostic(
                        PlaybackDiagnostic(
                            stage = PlaybackDiagnosticStage.NativePlayer,
                            event = PlaybackDiagnosticEvent.NativeVideoFormat,
                            platform = PlaybackDiagnosticPlatform.Android,
                            backend = PlayerBackend.Mpv,
                            prepareSequence = eventGeneration,
                            nativeVideoFormat = event.format,
                            nativeSurfaceWidthPx = surfaceWidth.takeIf { it > 0 },
                            nativeSurfaceHeightPx = surfaceHeight.takeIf { it > 0 },
                        ),
                    )
                }
                return
            }
            is AndroidMpvEvent.PropertyBoolean -> handleBooleanProperty(event.name, event.value)
            is AndroidMpvEvent.PropertyLong -> handleLongProperty(event.name, event.value)
            is AndroidMpvEvent.PropertyDouble -> handleDoubleProperty(event.name, event.value)
            is AndroidMpvEvent.PropertyString -> {
                handleStringProperty(event.name, event.value)
                if (event.name == "track-list") confirmVideoFailure()
                if (event.name in setOf("video-codec", "hwdec-current", "video-format")) {
                    recordNativeSnapshot(PlaybackNativeSampleCause.VideoStateChanged)
                }
                if (event.name in OUTPUT_COLOR_PROPERTIES) resampleOutputColor()
            }
            is AndroidMpvEvent.PropertyCleared -> {
                when (event.name) {
                    "hwdec-current" -> updateDiagnostics { it.copy(videoDecodingMode = null, presentationPath = null) }
                    "video-codec" -> updateDiagnostics { it.copy(videoDecoderName = null) }
                    "width" -> updateDiagnostics { it.copy(videoWidth = null) }
                    "height" -> updateDiagnostics { it.copy(videoHeight = null) }
                    in OUTPUT_COLOR_PROPERTIES -> {
                        resampleOutputColor()
                        return
                    }
                    else -> return
                }
                recordNativeSnapshot(PlaybackNativeSampleCause.VideoStateChanged)
            }
            is AndroidMpvEvent.NativeEvent -> handleNativeEventId(eventGeneration, event.id)
            is AndroidMpvEvent.SanitizedLog ->
                if (event.severity == AndroidMpvLogSeverity.Error) {
                    lastNativeError = event.category.toPlaybackError()
                    if (event.reason != PlaybackNativeFailureReason.Other) {
                        pendingVideoFailure = event.reason
                        confirmVideoFailure()
                    }
                    if (reportedNativeFailures.add(event.category to event.reason)) {
                        androidMpvControllerLogger.w {
                            formatPlaybackDiagnostic(
                                PlaybackDiagnostic(
                                    stage = PlaybackDiagnosticStage.NativePlayer,
                                    event = PlaybackDiagnosticEvent.ErrorLog,
                                    platform = PlaybackDiagnosticPlatform.Android,
                                    backend = PlayerBackend.Mpv,
                                    prepareSequence = eventGeneration,
                                    nativeControllerSequence = diagnosticControllerSequence,
                                    nativeSampleElapsedMs = (System.nanoTime() - diagnosticStartedNanos) / 1_000_000L,
                                    errorCategory = lastNativeError,
                                    nativeFailureReason = event.reason,
                                ),
                            )
                        }
                        recordNativeSnapshot(PlaybackNativeSampleCause.NativeError)
                    }
                    return
                }
        }
        publishDerivedState()
    }

    private fun handleNativeEventId(
        eventGeneration: Long,
        id: Int,
    ) {
        when (id) {
            AndroidMpvNativeEventIds.START_FILE -> {
                nativeStartObserved = true
                logNativeMilestone(PlaybackNativePlayerMilestone.StartFile)
            }
            AndroidMpvNativeEventIds.FILE_LOADED -> {
                if (!nativeReady) return
                if (lifecycle.state.outcome != AndroidMpvLifecycleOutcome.Active) return
                lastNativeError = null
                applyLifecycle(FileLoaded(eventGeneration))
                logNativeMilestone(PlaybackNativePlayerMilestone.FileLoaded)
                recordNativeSnapshot(PlaybackNativeSampleCause.FileLoaded)
                confirmVideoFailure()
                startupWatchdog?.cancel()
                startupWatchdog = null
                applyPendingAudioSelection()
                applyPendingSubtitleSelection()
                if (subtitleDisabledExplicitly || lastPlan?.subtitleActivationTarget == null) {
                    enqueueNative { native -> native.setPropertyString("sid", "no") }
                }
                attachExternalSubtitleIfNeeded()
                tryStartIfReady()
            }
            AndroidMpvNativeEventIds.END_FILE -> {
                logNativeMilestone(PlaybackNativePlayerMilestone.EndFile, warning = true)
                nativeScope.launch {
                    val eof = nativeMutex.withLock { engine?.getPropertyBoolean("eof-reached") == true }
                    postMain {
                        if (eventGeneration == generation && eof) {
                            applyLifecycle(EofReached(eventGeneration, true))
                        }
                        if (eventGeneration == generation) {
                            if (eof) {
                                applyLifecycle(EndFile(eventGeneration))
                            } else {
                                applyLifecycle(NativeFailure(eventGeneration, lastNativeError ?: PlaybackError.Unknown))
                            }
                        }
                    }
                }
            }
            AndroidMpvNativeEventIds.SHUTDOWN -> {
                logNativeMilestone(PlaybackNativePlayerMilestone.Shutdown, warning = true)
                applyLifecycle(NativeFailure(eventGeneration, lastNativeError ?: PlaybackError.Unknown))
            }
            AndroidMpvNativeEventIds.VIDEO_RECONFIG -> resampleOutputColor()
        }
    }

    /**
     * Clears the published renderer-target color immediately, then reads one coherent sample on
     * the serialized native queue. It is published only if the generation, stopped/failed state and
     * every later clear are unchanged, so a stale input is never merged with a newer target and a
     * failed read or terminal failure never retains the last positive value. Independent of log
     * collection.
     */
    private fun resampleOutputColor() {
        clearOutputColor()
        if (
            outputColorFailed ||
            releasedFlag.get() ||
            lifecycle.state.stopped ||
            lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Failed
        ) {
            return
        }
        val sampleGeneration = generation
        if (sampleGeneration == NO_NATIVE_EVENT_GENERATION) return
        val sampleReconfiguration = outputColorReconfiguration.get()
        enqueueNative { native ->
            if (nativeEventGeneration.get() != sampleGeneration) return@enqueueNative
            val color =
                runCatching {
                    PlaybackOutputColor.fromMpv(
                        videoPresent = (native.getPropertyLong("video-params/w") ?: 0L) > 0L,
                        inputTransfer = native.getPropertyString("video-params/gamma"),
                        inputPrimaries = native.getPropertyString("video-params/primaries"),
                        targetTransfer = native.getPropertyString("video-target-params/gamma"),
                        targetPrimaries = native.getPropertyString("video-target-params/primaries"),
                    )
                }.getOrDefault(PlaybackOutputColor.Unknown)
            postMain {
                if (
                    !outputColorFailed &&
                    !releasedFlag.get() &&
                    sampleGeneration == generation &&
                    sampleReconfiguration == outputColorReconfiguration.get() &&
                    !lifecycle.state.stopped &&
                    lifecycle.state.outcome != AndroidMpvLifecycleOutcome.Failed
                ) {
                    updateDiagnostics { current -> current.copy(outputColor = color) }
                }
            }
        }
    }

    private fun clearOutputColor() {
        outputColorReconfiguration.incrementAndGet()
        updateDiagnostics { current -> current.copy(outputColor = PlaybackOutputColor.Unknown) }
    }

    private fun handleBooleanProperty(
        name: String,
        value: Boolean,
    ) {
        when (name) {
            "pause" -> {
                playbackFacts = playbackFacts.copy(paused = value)
                recordNativeSnapshot(
                    if (value) PlaybackNativeSampleCause.PauseObserved else PlaybackNativeSampleCause.ResumeObserved,
                )
            }
            "paused-for-cache" -> playbackFacts = playbackFacts.copy(pausedForCache = value)
            "seeking" ->
                playbackFacts =
                    playbackFacts.copy(
                        seeking = value || pendingSeekTargetPositionMs != null,
                    )
            "core-idle" -> playbackFacts = playbackFacts.copy(coreIdle = value)
            "idle-active" -> playbackFacts = playbackFacts.copy(idleActive = value)
            "eof-reached" -> applyLifecycle(EofReached(generation, value))
        }
    }

    private fun handleLongProperty(
        name: String,
        value: Long,
    ) {
        when (name) {
            "aid" ->
                if (pendingAudioSelectorId == value) {
                    pendingAudioSelection?.let { selection -> audioActivationConfirmation.confirm(selection.target) }
                }
            "sid" ->
                if (pendingSubtitleSelectorId == value) {
                    pendingSubtitleSelection?.let { selection -> subtitleActivationConfirmation.confirm(selection.target) }
                }
            "width" -> updateDiagnostics { current -> current.copy(videoWidth = value.toInt().takeIf { width -> width > 0 }) }
            "height" -> updateDiagnostics { current -> current.copy(videoHeight = value.toInt().takeIf { height -> height > 0 }) }
        }
    }

    private fun handleDoubleProperty(
        name: String,
        value: Double,
    ) {
        if (!value.isFinite()) return
        when (name) {
            "duration" ->
                playbackFacts =
                    playbackFacts.copy(durationMs = (value * 1_000.0).roundToLong().takeIf { duration -> duration > 0L })
            "speed" -> _playbackState.update { current -> current.copy(playbackSpeed = value.toFloat().coerceIn(0.1f, 5f)) }
        }
    }

    private fun handleObservedPosition(observedPositionMs: Long) {
        val pendingSeekOrigin = pendingSeekFromPositionMs
        val pendingSeekTarget = pendingSeekTargetPositionMs
        val seekConfirmed =
            if (pendingSeekOrigin != null && pendingSeekTarget != null) {
                seekReachedTarget(
                    originPositionMs = pendingSeekOrigin,
                    targetPositionMs = pendingSeekTarget,
                    observedPositionMs = observedPositionMs,
                )
            } else {
                true
            }
        val resumeConfirmed =
            resumeConfirmationFromPositionMs?.let { previous -> observedPositionMs != previous } ?: true
        if (seekConfirmed && pendingSeekOrigin != null && pendingSeekTarget != null) {
            // A position within tolerance of the target; not proof this request caused it.
            logSeekDiagnostic(
                event = PlaybackDiagnosticEvent.SeekPositionObserved,
                sampleCause = PlaybackNativeSampleCause.SeekPositionObserved,
                originPositionMs = pendingSeekOrigin,
                targetPositionMs = pendingSeekTarget,
                observedPositionMs = observedPositionMs,
            )
            clearPendingSeekState()
        }
        if (resumeConfirmed) resumeConfirmationFromPositionMs = null
        refreshImmediateClockGeneration()
        playbackFacts =
            playbackFacts.copy(
                positionMs = observedPositionMs.takeIf { seekConfirmed } ?: playbackFacts.positionMs,
                seeking = !seekConfirmed,
            )
    }

    private fun handleStringProperty(
        name: String,
        value: String,
    ) {
        when (name) {
            "track-list" -> {
                trackListObserved = true
                trackDescriptors = parseTrackList(value)
                applyPendingAudioSelection()
                applyPendingSubtitleSelection()
                confirmExternalSubtitleIfSelected()
            }
            "video-codec" -> updateDiagnostics { current -> current.copy(videoDecoderName = value.takeIf(String::isNotBlank)) }
            "hwdec-current" ->
                updateDiagnostics { current ->
                    current.copy(
                        videoDecodingMode = mpvVideoDecodingMode(value),
                        presentationPath = value.takeIf(String::isNotBlank),
                    )
                }
        }
    }

    private fun parseTrackList(value: String): List<MpvTrackDescriptor> =
        runCatching {
            val array = org.json.JSONArray(value)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    add(
                        MpvTrackDescriptor(
                            selectorId = item.optLong("id", -1L),
                            type = item.optString("type").takeIf(String::isNotBlank),
                            external = item.optBoolean("external", false),
                            ffIndex = item.optInt("ff-index", -1).takeIf { candidate -> candidate >= 0 },
                            codec = item.optString("codec").takeIf(String::isNotBlank),
                            language = item.optString("lang").takeIf(String::isNotBlank),
                            label = item.optString("title").takeIf(String::isNotBlank),
                            selected = item.optBoolean("selected", false),
                        ),
                    )
                }
            }.filter { track -> track.selectorId >= 0L }
        }.getOrDefault(emptyList())

    private fun applyPendingAudioSelection() {
        if (!lifecycle.state.loaded) return
        val selection = pendingAudioSelection ?: return
        val candidateCount =
            trackDescriptors.count { descriptor ->
                !descriptor.external &&
                    descriptor.type.equals(MPV_TRACK_TYPE_AUDIO, true)
            }
        val resolution = resolveMpvTrackDescriptor(selection.descriptor, trackDescriptors, MPV_TRACK_TYPE_AUDIO)
        logMpvTrackResolution(
            trackKind = PlaybackDiagnosticTrackKind.Audio,
            operation = PlayerOperation.SelectEmbeddedAudio,
            target = selection.target,
            candidateCount = candidateCount,
            result = resolution.result,
            reason = resolution.reason,
        )
        when (resolution.result) {
            NativeTrackMappingResult.Active -> {
                val candidate = resolution.candidate ?: return
                pendingAudioSelectorId = candidate.selectorId
                if (candidate.selected) {
                    logMpvTrackResolution(
                        trackKind = PlaybackDiagnosticTrackKind.Audio,
                        operation = PlayerOperation.SelectEmbeddedAudio,
                        target = selection.target,
                        candidateCount = candidateCount,
                        result = NativeTrackMappingResult.Active,
                        reason = NativeTrackMappingReason.AlreadySelected,
                    )
                    audioActivationConfirmation.confirm(selection.target)
                    return
                }
                enqueueNative { native -> native.setPropertyLong("aid", candidate.selectorId) }
                audioActivationConfirmation.armTimeout(selection.target, candidateCount)
            }
            NativeTrackMappingResult.Ambiguous,
            NativeTrackMappingResult.Unsupported,
            -> audioActivationConfirmation.fail(selection.target, resolution.result, candidateCount)
            NativeTrackMappingResult.NotFound,
            NativeTrackMappingResult.Timeout,
            -> if (trackListObserved) audioActivationConfirmation.armTimeout(selection.target, candidateCount)
        }
    }

    private fun applyPendingSubtitleSelection() {
        if (!lifecycle.state.loaded) return
        val selection = pendingSubtitleSelection ?: return
        if (rejectDirectOutputSubtitle(selection.target)) return
        val candidateCount =
            trackDescriptors.count { descriptor ->
                !descriptor.external &&
                    descriptor.type.equals(MPV_TRACK_TYPE_SUBTITLE, true)
            }
        val resolution = resolveMpvTrackDescriptor(selection.descriptor, trackDescriptors, MPV_TRACK_TYPE_SUBTITLE)
        logMpvTrackResolution(
            trackKind = PlaybackDiagnosticTrackKind.Subtitle,
            operation = PlayerOperation.SelectEmbeddedSubtitle,
            target = selection.target,
            candidateCount = candidateCount,
            result = resolution.result,
            reason = resolution.reason,
        )
        when (resolution.result) {
            NativeTrackMappingResult.Active -> {
                val candidate = resolution.candidate ?: return
                pendingSubtitleSelectorId = candidate.selectorId
                if (candidate.selected) {
                    logMpvTrackResolution(
                        trackKind = PlaybackDiagnosticTrackKind.Subtitle,
                        operation = PlayerOperation.SelectEmbeddedSubtitle,
                        target = selection.target,
                        candidateCount = candidateCount,
                        result = NativeTrackMappingResult.Active,
                        reason = NativeTrackMappingReason.AlreadySelected,
                    )
                    subtitleActivationConfirmation.confirm(selection.target)
                    return
                }
                enqueueNative { native -> native.setPropertyLong("sid", candidate.selectorId) }
                subtitleActivationConfirmation.armTimeout(selection.target, candidateCount)
            }
            NativeTrackMappingResult.Ambiguous,
            NativeTrackMappingResult.Unsupported,
            ->
                subtitleActivationConfirmation.fail(
                    target = selection.target,
                    result = resolution.result,
                    candidateCount = candidateCount,
                )
            NativeTrackMappingResult.NotFound,
            NativeTrackMappingResult.Timeout,
            -> if (trackListObserved) subtitleActivationConfirmation.armTimeout(selection.target, candidateCount)
        }
    }

    private fun logMpvTrackResolution(
        trackKind: PlaybackDiagnosticTrackKind,
        operation: PlayerOperation,
        target: Any,
        candidateCount: Int,
        result: NativeTrackMappingResult,
        reason: NativeTrackMappingReason,
    ) {
        if (
            !trackResolutionDiagnostics.admit(
                kind = trackKind,
                target = generation to target,
                candidateCount = candidateCount,
                result = result,
                reason = reason,
            )
        ) {
            return
        }
        val diagnostic =
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.Mapping,
                    event =
                        when (result) {
                            NativeTrackMappingResult.Active -> PlaybackDiagnosticEvent.Resolved
                            NativeTrackMappingResult.Timeout -> PlaybackDiagnosticEvent.Timeout
                            else -> PlaybackDiagnosticEvent.Failed
                        },
                    platform = PlaybackDiagnosticPlatform.Android,
                    backend = PlayerBackend.Mpv,
                    prepareSequence = generation.takeIf { value -> value > 0L },
                    trackKind = trackKind,
                    candidateCount = candidateCount,
                    mappingResult = result,
                    mappingReason = reason,
                    operation = operation,
                ),
            )
        if (result == NativeTrackMappingResult.Active) {
            androidMpvControllerLogger.i { diagnostic }
        } else {
            androidMpvControllerLogger.w { diagnostic }
        }
    }

    private fun logSeekDiagnostic(
        event: PlaybackDiagnosticEvent,
        sampleCause: PlaybackNativeSampleCause,
        originPositionMs: Long,
        targetPositionMs: Long,
        observedPositionMs: Long? = null,
    ) {
        recordNativeSnapshot(sampleCause)
        androidMpvControllerLogger.i {
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = event,
                    platform = PlaybackDiagnosticPlatform.Android,
                    backend = PlayerBackend.Mpv,
                    prepareSequence = generation.takeIf { value -> value > 0L },
                    operation = PlayerOperation.SeekTo,
                    seekOriginPositionMs = originPositionMs,
                    seekTargetPositionMs = targetPositionMs,
                    seekObservedPositionMs = observedPositionMs,
                ),
            )
        }
    }

    private fun seekReachedTarget(
        originPositionMs: Long,
        targetPositionMs: Long,
        observedPositionMs: Long,
    ): Boolean =
        when {
            targetPositionMs > originPositionMs ->
                observedPositionMs >= (targetPositionMs - SEEK_CONFIRMATION_TOLERANCE_MS).coerceAtLeast(0L)
            targetPositionMs < originPositionMs ->
                observedPositionMs <= seekUpperBound(targetPositionMs)
            else -> {
                val lowerBound = (targetPositionMs - SEEK_CONFIRMATION_TOLERANCE_MS).coerceAtLeast(0L)
                observedPositionMs in lowerBound..seekUpperBound(targetPositionMs)
            }
        }

    private fun seekUpperBound(positionMs: Long): Long =
        if (positionMs > Long.MAX_VALUE - SEEK_CONFIRMATION_TOLERANCE_MS) {
            Long.MAX_VALUE
        } else {
            positionMs + SEEK_CONFIRMATION_TOLERANCE_MS
        }

    private fun clearPendingSeekState() {
        pendingSeekWatchdog?.cancel()
        pendingSeekWatchdog = null
        pendingSeekFromPositionMs = null
        pendingSeekTargetPositionMs = null
        refreshImmediateClockGeneration()
    }

    private fun refreshImmediateClockGeneration() {
        immediateClockGeneration.set(
            if (pendingSeekTargetPositionMs != null || resumeConfirmationFromPositionMs != null) {
                generation
            } else {
                NO_NATIVE_EVENT_GENERATION
            },
        )
    }

    /**
     * Confirmation is tolerance-based, so a seek mpv refuses or clamps (an
     * unseekable or cache-bounded stream) would otherwise pin `seeking` and a
     * frozen position for the rest of the session. Abandon confirmation after
     * a bounded wait and let the next `time-pos` tick republish observed truth.
     */
    private fun armPendingSeekWatchdog(
        requestGeneration: Long,
        targetPositionMs: Long,
    ) {
        pendingSeekWatchdog?.cancel()
        pendingSeekWatchdog =
            scope.launch {
                kotlinx.coroutines.delay(seekConfirmationTimeout)
                if (generation != requestGeneration || pendingSeekTargetPositionMs != targetPositionMs) return@launch
                logSeekDiagnostic(
                    event = PlaybackDiagnosticEvent.Timeout,
                    sampleCause = PlaybackNativeSampleCause.SeekTimeout,
                    originPositionMs = pendingSeekFromPositionMs ?: playbackFacts.positionMs,
                    targetPositionMs = targetPositionMs,
                    observedPositionMs = playbackFacts.positionMs,
                )
                playbackFacts = playbackFacts.copy(seeking = false)
                publishDerivedState()
                // Last statement: cancels this running job, so nothing may follow.
                clearPendingSeekState()
            }
    }

    private fun rejectDirectOutputSubtitle(target: SubtitleActivationTarget): Boolean {
        if (!directVideoOutput) return false
        if (_playbackState.value.subtitleActivation != SubtitleActivationState.Unavailable(target)) {
            subtitleActivationConfirmation.fail(
                target = target,
                reason = SubtitleActivationFailureReason.MpvDirectOutputUnavailable,
            )
        }
        return true
    }

    private fun attachExternalSubtitleIfNeeded() {
        if (subtitleDisabledExplicitly) return
        val plan = lastPlan ?: return
        val target = plan.subtitleActivationTarget ?: return
        if (target.kind != LocalSubtitleKind.ExternalText) return
        if (rejectDirectOutputSubtitle(target)) return
        val resource =
            if (plan.streamMode == com.jellyscope.core.domain.playback.StreamMode.Offline) {
                offlineSidecarPath ?: return
            } else {
                val request = networkRequest ?: return
                request.subtitleUrl ?: request.localSubtitlePath ?: return
            }
        val title = "jellyscope-external-${target.requestId}-$generation"
        val requestGeneration = generation
        externalSubtitleTrackTitle = title
        externalSubtitleCommandAccepted = false
        enqueueNative { native ->
            try {
                native.command(arrayOf("sub-add", resource, "select", title))
                postMain {
                    if (
                        requestGeneration == generation &&
                        !releasedFlag.get() &&
                        externalSubtitleTrackTitle == title
                    ) {
                        externalSubtitleCommandAccepted = true
                        subtitleActivationConfirmation.armTimeout(target)
                    }
                }
            } catch (_: Throwable) {
                postMain {
                    if (requestGeneration == generation && !releasedFlag.get()) {
                        subtitleActivationConfirmation.fail(
                            target = target,
                            reason = SubtitleActivationFailureReason.SubtitleAttachRejected,
                        )
                    }
                }
            }
        }
    }

    private fun tryStartIfReady() {
        if (!playIntent || !playbackFocusAdmitted || !nativeReady || !lifecycle.state.loaded) return
        if (lifecycle.state.outcome != AndroidMpvLifecycleOutcome.Active) return
        if (attachedSurface?.isValid != true) return
        if (initialAudioGate) return
        if (pendingAudioSelection != null && _playbackState.value.audioActivation is AudioActivationState.Pending) return
        if (!playbackFacts.paused && resumeConfirmationFromPositionMs == null) return
        if (resumeConfirmationFromPositionMs != null) return
        resumeConfirmationFromPositionMs = playbackFacts.positionMs
        refreshImmediateClockGeneration()
        recordNativeSnapshot(PlaybackNativeSampleCause.ResumeRequested)
        enqueueNative { native -> native.setPropertyBoolean("pause", false) }
        logNativeMilestone(PlaybackNativePlayerMilestone.PlayUnpauseDispatched)
    }

    private fun onAudioFocusEvent(
        eventGeneration: Long,
        event: AndroidAudioFocusEvent,
    ) {
        if (releasedFlag.get() || eventGeneration != generation) return
        val initialAdmissionBuffering = playIntent && initialAudioGate && !resumeAfterTransientFocusLoss
        when (event) {
            AndroidAudioFocusEvent.Gained -> {
                enqueueNative(action = ::restoreUnduckedVolume)
                if (resumeAfterTransientFocusLoss && playIntent) {
                    resumeAfterTransientFocusLoss = false
                    resumeConfirmationFromPositionMs = playbackFacts.positionMs
                    refreshImmediateClockGeneration()
                    enqueueNative { native -> native.setPropertyBoolean("pause", false) }
                }
            }
            AndroidAudioFocusEvent.Duck ->
                enqueueNative { native ->
                    // A duck queued before stop or a replacement prepare must not attenuate what follows.
                    if (eventGeneration != generation || lifecycle.state.stopped) return@enqueueNative
                    // Never save a guessed base volume: the restore would overwrite the user's own.
                    val volume = native.getPropertyDouble("volume")?.takeIf(Double::isFinite) ?: return@enqueueNative
                    if (isDucked.compareAndSet(false, true)) {
                        volumeBeforeDuck.set(volume)
                        writeAudioControl(native, _playbackState.value.playbackSpeed) {
                            native.setPropertyDouble("volume", volume * 0.2)
                        }
                    }
                }
            AndroidAudioFocusEvent.TransientLoss -> {
                resumeAfterTransientFocusLoss = playIntent
                resumeConfirmationFromPositionMs = null
                refreshImmediateClockGeneration()
                enqueueNative { native -> native.setPropertyBoolean("pause", true) }
            }
            AndroidAudioFocusEvent.PermanentLoss,
            AndroidAudioFocusEvent.BecomingNoisy,
            -> {
                resumeAfterTransientFocusLoss = false
                playIntent = false
                resumeConfirmationFromPositionMs = null
                refreshImmediateClockGeneration()
                enqueueNative(action = ::restoreUnduckedVolume)
                enqueueNative { native -> native.setPropertyBoolean("pause", true) }
                playbackFocusAdmitted = false
                audioFocusCoordinator?.abandon(eventGeneration)
            }
        }
        // Native pause is already true during initial audio admission, so no pause callback republishes this.
        if (initialAudioGate && initialAdmissionBuffering != (playIntent && !resumeAfterTransientFocusLoss)) {
            publishDerivedState()
        }
    }

    private fun onAudioRouteChanged() {
        if (releasedFlag.get()) return
        val routeGeneration = generation
        enqueueNative { native ->
            // A replacement prepare reads the route itself before loading.
            if (routeGeneration != generation) return@enqueueNative
            refreshAudioRoute()
            applyAudioOutput(native, desiredAudioOutput(native, _playbackState.value.playbackSpeed))
        }
    }

    private fun refreshAudioRoute() {
        audioRouteOutput = audioRouteObservation?.let { audioRoutes.route().mpvOutput() } ?: AndroidMpvAudioRouteOutput()
    }

    /** Native queue. Unity gain is mpv's actual volume reading exactly 100 while unducked; unknown is PCM. */
    private fun desiredAudioOutput(
        native: AndroidMpvEngine,
        speed: Float,
    ): AndroidMpvAudioOutput {
        val volume = runCatching { native.getPropertyDouble("volume") }.getOrNull()
        val unityGain = !isDucked.get() && volume == 100.0
        return audioRouteOutput.mpvAudioOutput(speed = speed, unityGain = unityGain)
    }

    /**
     * Native queue: puts back the base volume a duck saved, then forgets it. Stop, prepare and
     * focus gain/loss all queue this, so a duck never carries into the next item.
     */
    private fun restoreUnduckedVolume(native: AndroidMpvEngine) {
        if (!isDucked.getAndSet(false)) return
        val volume = volumeBeforeDuck.getAndSet(null) ?: return
        writeAudioControl(native, _playbackState.value.playbackSpeed) { native.setPropertyDouble("volume", volume) }
    }

    /**
     * Writes only changed options, so unchanged evaluations never rebuild audio.
     * `audio-spdif` is an mpv decoder option (UPDATE_AD). Config files are off
     * (`config=no`), so its change is never coalesced: the synchronous property
     * write runs the callback before returning, rebuilding the audio chain for
     * the selected track. The fresh chain keeps pause and delay, clears a sticky
     * passthrough failure, and opens its output at the current volume, without a
     * refresh seek; the audible gap of that rebuild is unmeasured on hardware.
     * `audio-channels` reloads the output with mpv's own refresh seek.
     */
    private fun applyAudioOutput(
        native: AndroidMpvEngine,
        output: AndroidMpvAudioOutput,
    ) {
        if (output.channels != appliedAudioOutput.channels) native.setPropertyString("audio-channels", output.channels)
        if (output.spdifCodecs != appliedAudioOutput.spdifCodecs) native.setPropertyString("audio-spdif", output.spdifCodecs)
        appliedAudioOutput = output
    }

    /**
     * Speed and gain writes: PCM is selected before a non-1x or non-unity write
     * so mpv opens its next output with that gain and speed; encoded output is
     * chosen only from the volume read back after the write, so a restore
     * enables it after reaching unity, never from the pre-write gain.
     */
    private fun writeAudioControl(
        native: AndroidMpvEngine,
        speed: Float,
        write: () -> Unit,
    ) {
        val before = desiredAudioOutput(native, speed)
        if (before.spdifCodecs.isEmpty()) applyAudioOutput(native, before)
        write()
        applyAudioOutput(native, desiredAudioOutput(native, speed))
    }

    private fun confirmVideoFailure() {
        val reason = pendingVideoFailure ?: return
        if (lastPlan?.videoExpected != true ||
            !lifecycle.state.loaded ||
            lifecycle.state.outcome != AndroidMpvLifecycleOutcome.Active ||
            releasedFlag.get()
        ) {
            return
        }
        val failureGeneration = generation
        enqueueNative { native ->
            if (nativeEventGeneration.get() != failureGeneration) return@enqueueNative
            // An init error alone can precede a successful decoder fallback. Only
            // mpv explicitly disabling video in a live file makes this terminal.
            if (native.getPropertyString("vid") != "no" ||
                native.getPropertyBoolean("eof-reached") != false ||
                native.getPropertyBoolean("idle-active") != false
            ) {
                return@enqueueNative
            }
            native.setPropertyBoolean("pause", true)
            postMain {
                if (failureGeneration != generation ||
                    lifecycle.state.outcome != AndroidMpvLifecycleOutcome.Active ||
                    releasedFlag.get()
                ) {
                    return@postMain
                }
                androidMpvControllerLogger.w {
                    formatPlaybackDiagnostic(
                        PlaybackDiagnostic(
                            stage = PlaybackDiagnosticStage.NativePlayer,
                            event = PlaybackDiagnosticEvent.Failed,
                            platform = PlaybackDiagnosticPlatform.Android,
                            backend = PlayerBackend.Mpv,
                            prepareSequence = failureGeneration,
                            nativeControllerSequence = diagnosticControllerSequence,
                            nativeSampleElapsedMs = (System.nanoTime() - diagnosticStartedNanos) / 1_000_000L,
                            nativeFailureReason = reason,
                            nativeVideoTrackSelected = false,
                            errorCategory = PlaybackError.UnsupportedMedia,
                        ),
                    )
                }
                playIntent = false
                resumeConfirmationFromPositionMs = null
                resumeAfterTransientFocusLoss = false
                playbackFocusAdmitted = false
                audioFocusCoordinator?.abandon(failureGeneration)
                seekCoalescer.cancel()
                clearPendingSeekState()
                enqueueNative { currentNative ->
                    if (nativeEventGeneration.get() == failureGeneration) {
                        runCatchingCancellable { currentNative.command(arrayOf("stop")) }
                    }
                }
                applyLifecycle(NativeFailure(failureGeneration, PlaybackError.UnsupportedMedia))
            }
        }
    }

    private fun applyLifecycle(event: com.jellyscope.core.playback.AndroidMpvLifecycleEvent) {
        val transition = lifecycle.transition(event)
        when (val decision = transition.decision) {
            Completed -> publishState(PlaybackStatus.Completed, positionMs = playbackFacts.durationMs ?: playbackFacts.positionMs)
            is Failed -> {
                outputColorFailed = true
                clearOutputColor()
                androidMpvControllerLogger.w {
                    formatPlaybackDiagnostic(
                        PlaybackDiagnostic(
                            stage = PlaybackDiagnosticStage.NativePlayer,
                            event = PlaybackDiagnosticEvent.TerminalError,
                            platform = PlaybackDiagnosticPlatform.Android,
                            backend = activeBackend,
                            prepareSequence = generation,
                            sessionSequence = lastPlan?.diagnosticSessionSequence,
                            nativeControllerSequence = diagnosticControllerSequence,
                            nativeFailureReason = pendingVideoFailure,
                            errorCategory = decision.error,
                        ),
                    )
                }
                startupWatchdog?.cancel()
                startupWatchdog = null
                if (lastPlan?.streamMode == com.jellyscope.core.domain.playback.StreamMode.Offline) {
                    retireOfflineLeaseAndRetryStop(generation)
                    offlinePath = null
                    offlineSidecarPath = null
                }
                publishState(PlaybackStatus.Failed, error = decision.error)
            }
            Ready -> publishDerivedState()
            else -> Unit
        }
    }

    private fun armStartupWatchdog(requestGeneration: Long) {
        startupWatchdog?.cancel()
        startupWatchdog =
            scope.launch {
                kotlinx.coroutines.delay(startupTimeout)
                if (generation == requestGeneration && lifecycle.state.loaded.not()) {
                    logNativeMilestone(PlaybackNativePlayerMilestone.StartupTimeout, warning = true)
                    applyLifecycle(StartupTimeout(requestGeneration, lastNativeError ?: PlaybackError.Unknown))
                }
            }
    }

    private fun failRejectedExternalSubtitle(
        rejection: AndroidMpvNetworkRejection,
        requestGeneration: Long,
    ) {
        if (requestGeneration != generation) return
        val target =
            lastPlan
                ?.subtitleActivationTarget
                ?.takeIf { candidate -> candidate.kind == LocalSubtitleKind.ExternalText }
                ?: return
        subtitleActivationConfirmation.fail(
            target = target,
            reason =
                when (rejection) {
                    AndroidMpvNetworkRejection.CrossOrigin -> SubtitleActivationFailureReason.ResourceOriginRejected
                    AndroidMpvNetworkRejection.MissingLocalSubtitle -> SubtitleActivationFailureReason.MissingExternalResource
                    else -> SubtitleActivationFailureReason.SubtitleAttachRejected
                },
        )
    }

    private fun confirmExternalSubtitleIfSelected() {
        val target =
            lastPlan
                ?.subtitleActivationTarget
                ?.takeIf { candidate -> candidate.kind == LocalSubtitleKind.ExternalText }
                ?: return
        if (!externalSubtitleCommandAccepted || _playbackState.value.subtitleActivation != SubtitleActivationState.Pending(target)) return
        val expectedTitle = externalSubtitleTrackTitle ?: return
        if (
            trackDescriptors.any { descriptor ->
                descriptor.external && descriptor.selected && descriptor.label == expectedTitle
            }
        ) {
            subtitleActivationConfirmation.confirm(target)
        }
    }

    private fun postLifecycleFailure(
        eventGeneration: Long,
        error: PlaybackError,
    ) = postMain { if (eventGeneration == generation) applyLifecycle(NativeFailure(eventGeneration, error)) }

    private fun logNativeMilestone(
        milestone: PlaybackNativePlayerMilestone,
        commandShape: PlaybackNativeCommandShape? = null,
        warning: Boolean = false,
        nativeCode: Int? = null,
    ) {
        val diagnostic =
            formatPlaybackDiagnostic(
                PlaybackDiagnostic(
                    stage = PlaybackDiagnosticStage.NativePlayer,
                    event = PlaybackDiagnosticEvent.NativeLifecycle,
                    platform = PlaybackDiagnosticPlatform.Android,
                    backend = PlayerBackend.Mpv,
                    prepareSequence = generation.takeIf { value -> value > 0L },
                    nativePlayerMilestone = milestone,
                    nativeCommandShape = commandShape,
                    nativeCode = nativeCode?.toLong(),
                    nativeReady = nativeReady,
                    nativeLoadOutstanding = nativeLoadOutstanding.get(),
                    nativeStartObserved = nativeStartObserved,
                    nativeFileLoaded = lifecycle.state.loaded,
                    nativeSurfaceAttached = attachedSurface?.isValid == true,
                    nativeSurfaceWidthPx = surfaceWidth.takeIf { value -> value > 0 },
                    nativeSurfaceHeightPx = surfaceHeight.takeIf { value -> value > 0 },
                    nativePlayIntent = playIntent,
                    nativeAudioGatePending = initialAudioGate,
                ),
            )
        if (warning) {
            androidMpvControllerLogger.w { diagnostic }
        } else {
            androidMpvControllerLogger.i { diagnostic }
        }
    }

    private fun recordNativeSnapshot(cause: PlaybackNativeSampleCause) {
        if (releasedFlag.get() || lifecycle.state.stopped || logCollectionPreferences?.enabled?.value != true) return
        val sampleGeneration = generation
        if (sampleGeneration == NO_NATIVE_EVENT_GENERATION) return
        val context =
            PlaybackDiagnostic(
                stage = PlaybackDiagnosticStage.NativePlayer,
                event = PlaybackDiagnosticEvent.NativeSnapshot,
                platform = PlaybackDiagnosticPlatform.Android,
                backend = PlayerBackend.Mpv,
                prepareSequence = sampleGeneration,
                nativeControllerSequence = diagnosticControllerSequence,
                nativeSampleCause = cause,
                nativeRequestedVideoOutput = diagnosticVideoOutput(enginePolicy.videoOutput),
                nativePlayIntent = playIntent,
                nativeFileLoaded = lifecycle.state.loaded,
                streamMode = lastPlan?.streamMode,
                firstVideoOutputAvailable = false,
                firstVideoOutputEvidence = VideoOutputEvidence.Unsupported,
                // The currently published observation; this log-only path never samples color itself.
                outputColor = _runtimeDiagnostics.value.outputColor,
            )
        enqueueNative { native ->
            if (nativeEventGeneration.get() != sampleGeneration) return@enqueueNative
            val sampled =
                runCatching {
                    val width = native.getPropertyLong("width")?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
                    val height = native.getPropertyLong("height")?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
                    val decoder = native.getPropertyString("video-codec")?.takeIf(String::isNotBlank)
                    val position = native.getPropertyDouble("time-pos")?.takeIf { it.isFinite() && it >= 0.0 }
                    val cachedUntil = native.getPropertyDouble("demuxer-cache-time")?.takeIf { it.isFinite() && it >= 0.0 }
                    context.copy(
                        nativeSampleElapsedMs = (System.nanoTime() - diagnosticStartedNanos) / 1_000_000L,
                        nativeActiveVideoOutput = diagnosticVideoOutput(native.getPropertyString("current-vo")),
                        nativeActiveAudioOutput =
                            when (native.getPropertyString("current-ao")) {
                                "audiotrack" -> PlaybackNativeAudioOutput.AudioTrack
                                "aaudio" -> PlaybackNativeAudioOutput.AAudio
                                "opensles" -> PlaybackNativeAudioOutput.OpenSles
                                null, "" -> PlaybackNativeAudioOutput.Unavailable
                                else -> PlaybackNativeAudioOutput.Other
                            },
                        nativeAvSyncMs =
                            native.getPropertyDouble("avsync")?.takeIf(Double::isFinite)?.let { (it * 1_000.0).roundToLong() },
                        nativeTotalAvSyncChangeMs =
                            native
                                .getPropertyDouble("total-avsync-change")
                                ?.takeIf(Double::isFinite)
                                ?.let { (it * 1_000.0).roundToLong() },
                        nativePaused = native.getPropertyBoolean("pause"),
                        nativePositionMs = position?.let { (it * 1_000.0).roundToLong() },
                        nativeVideoTrackSelected =
                            when (val track = native.getPropertyString("vid")) {
                                "no" -> false
                                else -> track?.toLongOrNull()?.let { it > 0L }
                            },
                        nativeDecoderAvailable = decoder != null,
                        nativeVideoFormatAvailable = width != null && height != null,
                        videoDecoderName = decoder,
                        videoDecodingMode = mpvVideoDecodingMode(native.getPropertyString("hwdec-current")),
                        codec = native.getPropertyString("video-format"),
                        runtimeVideoWidth = width,
                        runtimeVideoHeight = height,
                        outputDroppedVideoFrames = native.getPropertyLong("frame-drop-count"),
                        decoderDroppedVideoFrames = native.getPropertyLong("decoder-frame-drop-count"),
                        bufferedAheadMs =
                            if (position != null && cachedUntil != null) {
                                ((cachedUntil - position).coerceAtLeast(0.0) * 1_000.0).roundToLong()
                            } else {
                                null
                            },
                    )
                }.getOrElse { context.copy(exceptionType = it.playbackExceptionType()) }
            postMain {
                if (!releasedFlag.get() &&
                    sampleGeneration == generation &&
                    !lifecycle.state.stopped &&
                    logCollectionPreferences?.enabled?.value == true
                ) {
                    androidMpvControllerLogger.i { formatPlaybackDiagnostic(sampled) }
                }
            }
        }
    }

    private fun enqueueNative(action: (AndroidMpvEngine) -> Unit): Job =
        nativeScope.launch {
            nativeMutex.withLock {
                if (!releasedFlag.get()) engine?.let(action)
            }
        }

    private fun stopPlaybackOrConfirmAbsent(native: AndroidMpvEngine?): Boolean =
        if (native == null) unclosedEngine == null else runCatchingCancellable { native.stopPlayback() == 0 }.getOrDefault(false)

    // Returns a never-submitted lease for release outside the lock.
    private fun detachAndRetireOfflineLeaseLocked(): OfflineArtifactLease? {
        val lease = offlineLeaseHolder.detach() ?: return null
        if (lease === unsubmittedOfflineLease) {
            unsubmittedOfflineLease = null
            return lease
        }
        pendingNativeStopLeases += lease
        return null
    }

    private fun retireOfflineLeaseAndRetryStop(requestGeneration: Long) {
        synchronized(offlineLeaseLock) { detachAndRetireOfflineLeaseLocked() }?.release()
        retryNativeStop(requestGeneration)
    }

    private fun retryNativeStop(requestGeneration: Long) {
        nativeScope.launch {
            nativeMutex.withLock {
                if (releasedFlag.get() || requestGeneration != generation) return@withLock
                val coveredLeases = synchronized(offlineLeaseLock) { pendingNativeStopLeases.toList() }
                if (coveredLeases.isNotEmpty() && stopPlaybackOrConfirmAbsent(engine)) settleNativeStopLeases(coveredLeases)
            }
        }
    }

    private fun settleNativeStopLeases(coveredLeases: List<OfflineArtifactLease>) {
        val settled = synchronized(offlineLeaseLock) { coveredLeases.filter(pendingNativeStopLeases::remove) }
        settled.forEach(OfflineArtifactLease::release)
    }

    private fun enqueueNativeSurfaceAttach(
        surface: Surface,
        resumePending: Boolean = false,
        reloadInputs: PendingEmbeddedSurfacePrepare? = null,
    ): Job {
        val requestGeneration = generation
        val snapshot = surfaceSnapshot()
        val request = networkRequest
        val speed = _playbackState.value.playbackSpeed
        return trackSurfaceOp(
            nativeScope.launch {
                val pending =
                    nativeMutex.withLock {
                        if (releasedFlag.get() || attachedSurface !== surface || !surface.isValid) return@launch
                        runCatchingCancellable {
                            engine?.let { ensureNativeSurfaceAttached(it, surface, snapshot) }
                        }.onFailure {
                            val pending = pendingEmbeddedSurfacePrepare.get()
                            if (pending?.generation == requestGeneration) {
                                pendingEmbeddedSurfacePrepare.compareAndSet(pending, null)
                            }
                            postLifecycleFailure(requestGeneration, PlaybackError.Unknown)
                            return@launch
                        }
                        if (requestGeneration != generation || lifecycle.state.stopped) return@launch
                        if (!resumePending) return@withLock null
                        pendingEmbeddedSurfacePrepare.getAndSet(null)?.takeIf { it.generation == requestGeneration }
                    }
                if (reloadInputs != null) {
                    reloadNativeSurface(reloadInputs, surface, request, speed)
                } else if (pending != null) {
                    prepareNative(pending.copy(surface = snapshot))
                }
            },
        )
    }

    /** Keep the destroy barrier active through the attach and any dependent reload. */
    private fun trackSurfaceOp(job: Job): Job {
        outstandingSurfaceOps.incrementAndGet()
        job.invokeOnCompletion { outstandingSurfaceOps.decrementAndGet() }
        return job
    }

    private fun ensureNativeSurfaceAttached(
        native: AndroidMpvEngine,
        surface: Surface,
        snapshot: SurfacePresentationSnapshot,
        logRetained: Boolean = false,
    ) {
        if (engineAttachedSurface === surface) {
            if (snapshot.width > 0 && snapshot.height > 0) applyPresentation(native, snapshot)
            if (logRetained) {
                logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceAlreadyAttached)
            }
            return
        }

        applyPresentation(native, snapshot)
        native.attachSurface(surface)
        engineAttachedSurface = surface
        logRuntimeSurfaceOptionResult(
            nativeCode = native.setOptionString("force-window", "yes"),
        )
    }

    private fun markExpectedReplacementEndFile(): Boolean =
        nativeLoadOutstanding.getAndSet(true).also { expected ->
            if (expected) expectedReplacementEndFiles.incrementAndGet()
        }

    private fun unwindFailedLoadCommand(replacementEndExpected: Boolean) {
        if (replacementEndExpected) {
            consumeExpectedReplacementEndFile()
        } else {
            nativeLoadOutstanding.set(false)
        }
    }

    private fun consumeExpectedReplacementEndFile(): Boolean {
        while (true) {
            val current = expectedReplacementEndFiles.get()
            if (current <= 0) return false
            if (expectedReplacementEndFiles.compareAndSet(current, current - 1)) return true
        }
    }

    private fun enqueueNativeSurfaceDetach(): Job {
        val detachGeneration = generation
        return trackSurfaceOp(
            enqueueNative { native ->
                if (engineAttachedSurface != null) {
                    if (enginePolicy.videoOutput == "mediacodec_embed") {
                        nativeEventGeneration.set(NO_NATIVE_EVENT_GENERATION)
                        logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceDetachRequested)
                        val (coveredLeases, activeLeaseBeforeDetach) =
                            synchronized(offlineLeaseLock) { pendingNativeStopLeases.toMutableList() to offlineLeaseHolder.current }
                        val result =
                            runCatching { native.detachSurfaceAfterStop(releasedFlag::get) }
                                .getOrDefault(-20)
                        if (result == 0) {
                            val settled =
                                synchronized(offlineLeaseLock) {
                                    if (activeLeaseBeforeDetach != null) {
                                        if (offlineLeaseHolder.current === activeLeaseBeforeDetach) {
                                            // The download stays leased for reload, but native has closed its reader.
                                            unsubmittedOfflineLease = activeLeaseBeforeDetach
                                        } else {
                                            coveredLeases += activeLeaseBeforeDetach
                                        }
                                    }
                                    coveredLeases.filter(pendingNativeStopLeases::remove)
                                }
                            settled.forEach(OfflineArtifactLease::release)
                            if (releasedFlag.get()) return@enqueueNative
                            nativeLoadOutstanding.set(false)
                            expectedReplacementEndFiles.set(0)
                            engineAttachedSurface = null
                            logNativeMilestone(PlaybackNativePlayerMilestone.SurfaceDetached)
                        } else {
                            if (releasedFlag.get()) return@enqueueNative
                            logNativeMilestone(
                                PlaybackNativePlayerMilestone.SurfaceDetachFailed,
                                warning = true,
                                nativeCode = result,
                            )
                            // Failed probes/timeouts retain the reference. Destroy,
                            // rather than weakening the predicate to clear wid.
                            runCatching { native.removeObserver(engineObserver) }
                            if (runCatching { native.destroy() }.isSuccess) {
                                engineAttachedSurface = null
                                if (unclosedEngine == null) {
                                    val retiredLeases = synchronized(offlineLeaseLock) { pendingNativeStopLeases.toList() }
                                    settleNativeStopLeases(retiredLeases)
                                }
                            } else {
                                synchronized(offlineLeaseLock) { unclosedEngine = native }
                            }
                            engine = null
                            nativeLoadOutstanding.set(false)
                            expectedReplacementEndFiles.set(0)
                            postLifecycleFailure(detachGeneration, PlaybackError.Unknown)
                        }
                    } else {
                        logRuntimeSurfaceOptionResult(
                            nativeCode = native.setOptionString("force-window", "no"),
                        )
                        native.detachSurface()
                        engineAttachedSurface = null
                    }
                }
            },
        )
    }

    private fun logRuntimeSurfaceOptionResult(nativeCode: Int) {
        if (nativeCode < 0) {
            androidMpvControllerLogger.w {
                androidMpvSurfaceOptionFailureDiagnostic(
                    prepareSequence = generation.takeIf { value -> value > 0L },
                    nativeCode = nativeCode,
                )
            }
        }
    }

    private fun enqueuePresentationUpdate() {
        val snapshot = surfaceSnapshot()
        val requestGeneration = generation
        enqueueNative { native -> if (requestGeneration == generation) applyPresentation(native, snapshot) }
    }

    private fun enqueueSubtitleStyle() {
        val snapshot = surfaceSnapshot()
        val requestGeneration = generation
        enqueueNative { native -> if (requestGeneration == generation) applySubtitleStyle(native, snapshot) }
    }

    private fun enqueueTimingOffset(
        kind: PlaybackTimingKind,
        offsetMs: Long,
    ) = enqueueNative { native ->
        native.setPropertyDouble(
            when (kind) {
                PlaybackTimingKind.Audio -> "audio-delay"
                PlaybackTimingKind.Subtitle -> "sub-delay"
            },
            offsetMs / 1_000.0,
        )
    }

    private fun applyTimingOffsets(native: AndroidMpvEngine) {
        timing.timingState.value.let { state ->
            native.setPropertyDouble("audio-delay", state.audio.offsetMs / 1_000.0)
            native.setPropertyDouble("sub-delay", state.subtitle.offsetMs / 1_000.0)
        }
    }

    private fun applySubtitleStyle(
        native: AndroidMpvEngine,
        snapshot: SurfacePresentationSnapshot,
    ) {
        if (directVideoOutput) return
        val scaledMargin =
            when {
                snapshot.height <= 0 -> 180
                snapshot.presentation.subtitleBottomInsetPx <= 0 -> MPV_DEFAULT_SUBTITLE_BOTTOM_MARGIN_PX
                else -> maxOf(180, (snapshot.presentation.subtitleBottomInsetPx * 720f / snapshot.height).roundToInt())
            }
        native.setPropertyString("sub-font-size", ANDROID_MPV_SUBTITLE_BASE_FONT_SIZE.toString())
        _playbackState.value.subtitleStyle
            .toMpvSubtitleProperties(scaledPixelMargin = scaledMargin)
            .forEach { (name, value) -> native.setPropertyString(name, value) }
    }

    private fun applyPresentation(
        native: AndroidMpvEngine,
        snapshot: SurfacePresentationSnapshot,
    ) {
        if (snapshot.width > 0 && snapshot.height > 0) {
            native.setPropertyString("android-surface-size", "${snapshot.width}x${snapshot.height}")
        }
        if (directVideoOutput) return
        when (snapshot.presentation.resizeMode) {
            AndroidSurfaceResizeMode.Fit -> {
                native.setPropertyDouble("video-aspect-override", -1.0)
                native.setPropertyDouble("video-zoom", 0.0)
                native.setPropertyDouble("panscan", 0.0)
            }
            AndroidSurfaceResizeMode.Fill -> {
                val aspect =
                    if (snapshot.width > 0 && snapshot.height > 0) snapshot.width.toDouble() / snapshot.height else -1.0
                native.setPropertyDouble("video-aspect-override", aspect)
                native.setPropertyDouble("video-zoom", 0.0)
                native.setPropertyDouble("panscan", 0.0)
            }
            AndroidSurfaceResizeMode.Zoom -> {
                native.setPropertyDouble("video-aspect-override", -1.0)
                native.setPropertyDouble("video-zoom", 0.0)
                native.setPropertyDouble("panscan", 1.0)
            }
        }
        applySubtitleStyle(native, snapshot)
    }

    private fun publishDerivedState() {
        val status =
            when {
                lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Completed -> PlaybackStatus.Completed
                lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Failed -> PlaybackStatus.Failed
                lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Stopped ||
                    lifecycle.state.outcome == AndroidMpvLifecycleOutcome.Released -> PlaybackStatus.Idle
                !lifecycle.state.loaded -> PlaybackStatus.Loading
                playbackFacts.pausedForCache ||
                    playbackFacts.seeking ||
                    resumeConfirmationFromPositionMs != null ||
                    (playbackFacts.coreIdle && !playbackFacts.paused && !playbackFacts.idleActive) -> PlaybackStatus.Buffering
                playIntent && initialAudioGate && !resumeAfterTransientFocusLoss -> PlaybackStatus.Buffering
                playbackFacts.paused -> PlaybackStatus.Paused
                playIntent -> PlaybackStatus.Playing
                else -> PlaybackStatus.Paused
            }
        publishState(status)
    }

    private fun publishState(
        status: PlaybackStatus,
        positionMs: Long = playbackFacts.positionMs,
        durationMs: Long? = playbackFacts.durationMs,
        error: PlaybackError? = if (status == PlaybackStatus.Failed) _playbackState.value.error else null,
    ) {
        val current = _playbackState.value
        val next =
            current.copy(
                status = status,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs?.takeIf { value -> value > 0L },
                bufferedPositionMs = playbackFacts.bufferedPositionMs.coerceAtLeast(positionMs),
                error = error.takeIf { status == PlaybackStatus.Failed },
            )
        if (next != current) _playbackState.value = next
    }

    private fun updateDiagnostics(transform: (PlaybackRuntimeDiagnostics) -> PlaybackRuntimeDiagnostics) {
        _runtimeDiagnostics.update(transform)
    }

    private fun observeDroppedFrames(
        outputCount: Long?,
        decoderCount: Long?,
    ): AndroidMpvDroppedFrameDiagnostics? {
        if (outputCount != null) latestOutputDropCount = outputCount
        if (decoderCount != null) latestDecoderDropCount = decoderCount
        val currentOutputCount = latestOutputDropCount ?: return null
        val currentDecoderCount = latestDecoderDropCount ?: return null
        val previousOutputCount = outputDropBaseline
        val previousDecoderCount = decoderDropBaseline
        val now = System.nanoTime()
        val result =
            mpvDroppedFramePoll(
                previousOutputCount = previousOutputCount,
                previousDecoderCount = previousDecoderCount,
                previousTimeNanos = dropBaselineNanos,
                currentOutputCount = currentOutputCount,
                currentDecoderCount = currentDecoderCount,
                nowNanos = now,
            )
        dropBaselineNanos = result.baselineTimeNanos
        outputDropBaseline = result.outputBaselineCount
        decoderDropBaseline = result.decoderBaselineCount
        result.measurement?.let(droppedFrameChannel::trySend)
        val diagnosticCounts = currentOutputCount to currentDecoderCount
        if (diagnosticCounts != lastDiagnosticDropCounts && logCollectionPreferences?.enabled?.value == true) {
            lastDiagnosticDropCounts = diagnosticCounts
            if (dropDiagnosticJob?.isActive != true) {
                val sampleGeneration = generation
                dropDiagnosticJob =
                    scope.launch {
                        delay(HOT_DIAGNOSTIC_PUBLICATION_INTERVAL_MS)
                        if (sampleGeneration == generation) recordNativeSnapshot(PlaybackNativeSampleCause.CountersChanged)
                    }
            }
        }
        return AndroidMpvDroppedFrameDiagnostics(
            total = listOfNotNull(outputDropBaseline, decoderDropBaseline).maxOrNull(),
            output = outputDropBaseline,
            decoder = decoderDropBaseline,
            ratePerSecond = result.measurement?.ratePerSecond,
        )
    }

    private fun postMain(block: () -> Unit) {
        scope.launch { block() }
    }

    private fun warnReleased(operation: PlayerOperation) = Unit

    private data class AndroidMpvHotClockSample(
        val generation: Long,
        val positionMs: Long? = null,
        val bufferedPositionMs: Long? = null,
    )

    private data class AndroidMpvHotDiagnosticSample(
        val generation: Long,
        val bufferedAheadDirty: Boolean = false,
        val cacheSpeedBytesPerSecond: Double? = null,
        val containerFps: Double? = null,
        val outputDropCount: Long? = null,
        val decoderDropCount: Long? = null,
    )

    private sealed interface AndroidMpvHotSampleEpoch {
        data object Inactive : AndroidMpvHotSampleEpoch

        data class AwaitingStart(
            val generation: Long,
        ) : AndroidMpvHotSampleEpoch

        data class Active(
            val generation: Long,
        ) : AndroidMpvHotSampleEpoch
    }

    private data class AndroidMpvDroppedFrameDiagnostics(
        val total: Long?,
        val output: Long?,
        val decoder: Long?,
        val ratePerSecond: Double?,
    )

    private data class PlaybackFacts(
        val positionMs: Long = 0L,
        val durationMs: Long? = null,
        val bufferedPositionMs: Long = 0L,
        val paused: Boolean = true,
        val pausedForCache: Boolean = false,
        val seeking: Boolean = false,
        val coreIdle: Boolean = false,
        val idleActive: Boolean = false,
    )

    private companion object {
        val nextDiagnosticControllerSequence = AtomicLong()
        const val NO_NATIVE_EVENT_GENERATION = 0L
        const val SEEK_CONFIRMATION_TOLERANCE_MS = 250L
        const val HOT_CLOCK_PUBLICATION_INTERVAL_MS = 250L
        const val HOT_DIAGNOSTIC_PUBLICATION_INTERVAL_MS = 1_000L

        /** Decoded input and renderer target; video-out-params is filter output, not target proof. */
        val OUTPUT_COLOR_PROPERTIES =
            setOf(
                "video-params/gamma",
                "video-params/primaries",
                "video-target-params/gamma",
                "video-target-params/primaries",
            )

        /** Well below the 5s input-dispatch ANR threshold; a normal detach takes milliseconds. */
        const val NATIVE_SURFACE_RELEASE_TIMEOUT_MS = 3_000L

        const val DIAGNOSTIC_LOG_MAX_BYTES = 32L * 1024L * 1024L
        const val DIAGNOSTIC_LOG_SIZE_POLL_MS = 30_000L
    }
}

private const val ANDROID_MPV_SUBTITLE_BASE_FONT_SIZE = 41.25f

private val androidMpvControllerLogger = diagnosticLogger(DiagnosticTag.AndroidMpvPlayerController)

private fun AndroidMpvLogCategory.toPlaybackError(): PlaybackError =
    when (this) {
        AndroidMpvLogCategory.Decoder -> PlaybackError.Decoder
        AndroidMpvLogCategory.Network -> PlaybackError.Network
        AndroidMpvLogCategory.Unsupported -> PlaybackError.UnsupportedMedia
        AndroidMpvLogCategory.Unknown -> PlaybackError.Unknown
    }

private fun diagnosticVideoOutput(value: String?): PlaybackNativeVideoOutput =
    when (value) {
        "gpu" -> PlaybackNativeVideoOutput.Gpu
        "gpu-next" -> PlaybackNativeVideoOutput.GpuNext
        "mediacodec_embed" -> PlaybackNativeVideoOutput.MediaCodecEmbed
        null, "" -> PlaybackNativeVideoOutput.Unavailable
        else -> PlaybackNativeVideoOutput.Other
    }
