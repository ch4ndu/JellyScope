# Desktop Playback

## Desktop recovery and system integration

### Confirm desktop playback state

- Advance mpv's generation and disarm completion under the lifecycle lock
  before `loadfile`. Matching `START_FILE` and `FILE_LOADED` events arm the
  resolved replacement entry. Under the same lock, revalidate the observed
  generation before setting `loaded`, applying tracks or publishing state.
  Stop, release, load failure, engine replacement and supersession invalidate it.
- If the replacement entry ID is unavailable, require explicit
  `eof-reached=false` before allowing a later EOF. Null proves nothing.
  Emit one safe fallback record with allowlisted reason and candidate count.
- Desktop VLC uses the shared `AudioActivationConfirmation` and
  `SubtitleActivationConfirmation` kernels. Its native
  retry loop drives selection up to ten times at 250 ms intervals because
  elementary streams exist only during playback. Keep one non-extending
  three-second deadline. Repeated `TracksChanged` cannot restart it, and
  exhaustion can publish only while still pending and cannot overwrite a newer
  `Active`. Log track mapping with the allowlisted fixed grammar. A slave-attached
  plan target confirms on Playing. Stop and release clear both targets.
- Serialize desktop native events and poll publications through one consumer
  on the state scope. Use an unlimited `Channel` and non-blocking callback
  `trySend` to preserve native arrival order and one writer for seek and EOF
  evidence. See [safe probe capture](diagnostics.md#desktop-playback-probes).

### Retire an mpv engine

- Run `mpv_terminate_destroy` asynchronously for every surface, including
  Windows/Linux software. Take a refcounted lease atomically with the context
  read. Null the context under the same lock before waiting for leases.
- If the bounded wait expires, destroy when the final lease closes. Keep the
  surface and detach callbacks until actual destruction, then report
  `Terminated`. Quarantine an undrained Render API executor. On Metal, keep
  resources when destruction throws and completion is unknown.
- Run `sub-add` outside the lifecycle lock. While it holds up libmpv, dispatch
  stop and seek off the UI thread. Order replacement `loadfile` after the
  pending stop or admitted seek. Publish the new prepare epoch immediately
  and replay its controls only on the matching load. A failed stop retains
  the outgoing offline lease until destruction.

### Classify mpv errors and initialize tracks

- Fail the current entry on `END_FILE reason=ERROR` before returning for
  pending subtitles. Ignore stale entries, STOP and REDIRECT for failure.
  Outside Metal, map `MPV_ERROR_LOADING_FAILED (-13)` to Network and
  `NOTHING_TO_PLAY (-16)`/`UNKNOWN_FORMAT (-17)`/`UNSUPPORTED (-18)` to
  UnsupportedMedia before the `mpv_error_string` keyword classifier.
- Metal reports Unknown, including failure to identify the replacement entry
  after load acceptance. Its startup errors can precede `FILE_LOADED`.
  Online typed failures enter [shared recovery](playback-runtime.md#error-and-audio-recovery)
  independently of health guidance. Network can trigger the one-shot retry.
  Metal keeps its presentation path. Android alone uses alternate-backend
  replacement. Desktop uses Actionable health guidance with the installed
  evidence and quality gates.

- Buffering derivation includes `core-idle` (gated on loaded/not-paused/not-
  completed) alongside `paused-for-cache` and `seeking`.
- `track-auto-selection=no` is a required init option: mpv never auto-picks
  tracks. On `FILE_LOADED` the controller performs deferred default selection
  (first video track's selector id → `vid`; resolved pending audio target, else
  first embedded audio → `aid`; `sid` stays off until selected). The explicit
  selection paths remain authoritative and overwrite defaults.
- Init options are split REQUIRED (abort init on failure) vs BEST_EFFORT
  (`tone-mapping=bt.2390`, `target-peak=auto` for the software render path;
  rejected options log one sanitized diagnostic and continue). A desktop-only
  Settings caption under the HDR picker (`isDesktopHdrToneMapNoticeVisible()`)
  explains mpv's software tone mapping and LibVLC's server HDR-to-SDR
  conversion; neither necessarily matches native HDR presentation.

### Keep display, volume and media keys in sync

- On macOS, `DesktopDisplaySleep` owns one idempotent IOKit
  `IOPMAssertionCreateWithName` PreventUserIdleDisplaySleep assertion while
  Playing or Buffering. Release on pause, stop or disposal. Other platforms
  no-op. `vo=libmpv` has no window and cannot inhibit display sleep.
- Both desktop controllers implement `PlayerVolumeController` with a 0–100
  clamp. Without that interface, `Content.volumeControl` is null, the
  mute button and adjacent slider stay hidden, and ArrowUp/ArrowDown/M
  remain unconsumed. See [controls](player-interactions.md#controls-overlay).
- Publish volume/mute immediately and submit to `DesktopPlayerVolumeStore`.
  Its `JvmFileVolumeStore` uses one `SerializedLatestValueWriter` on
  NonCancellable IO with a 500 ms trailing debounce on a monotonic clock.
  Controllers use no second timer. This is a controller-owned persistence
  exception to the UseCase/Action rule.
- Suppress equal submissions against `latestState`, including held input
  at the clamp. One failed-write retry bypasses suppression. Keep all writes
  serialized without direct write, flush or close-path drain. App state owns
  volume including on engine attach. Poll readback cannot overwrite it.
- The accepted loss window is 500 ms before exiting either backend's app.
  Closing only the player leaves in-process persistence running.

- macOS Now Playing loads MediaPlayer before Objective-C lookup and uses exported
  framework key objects, never equal-valued replacement strings. Preserve typed
  per-signature dispatch and main-queue publication (`dispatch_get_main_queue`
  is a macro). Targets live for the process; per-session gates route commands
  through the ViewModel's seek/reporting authority. Load, install, async publish
  and clear fail independently to no-op playback behavior, emitting only closed
  events and safe exception class through the common formatter.

## Desktop player presentation

<a id="why"></a>
<a id="desktop-playback-embedding"></a>

### Choose the macOS mpv presentation path

- Standard defaults to an app-owned `NSView` and IOSurface scoped to the
  current attachment generation. A private CGL context renders into three
  buffers and the render executor publishes
  completed surfaces through disabled-actions `CATransaction` on the app
  sublayer. IOSurface requests `videotoolbox-copy`.
- IOSurface construction or FBO self-check failure falls back to a
  generation-scoped `NSOpenGLView`. Engine init failure falls back to the
  frame-ready, double-buffered software bridge before item load. Windows and
  Linux use that bridge normally. OpenGL and non-macOS use `auto-safe`. The native Standard routes supply
  neither `wid` nor `gpu-context=macvk`.
- IOSurface removes shared-context overhead. At high resolutions the OpenGL-only
  Render API can still drop output during sustained pointer movement. Retire this
  limit only after a replacement shows continuous embedded video under that input.
  The software bridge has no high-resolution acceptance claim.

- Metal uses a separate source-built
  runtime with MPVKit's caller-owned-layer patch and an app-owned `CAMetalLayer`. It supplies that layer as `wid`
  to the patched `gpu-next`/Vulkan/`moltenvk` output, with `hwdec=no` for software decoding. It creates no Render API context or OpenGL
  scheduler. Host, initialization and current output failures are terminal
  rather than selecting another presentation path.
  [BUILD.md](../BUILD.md#macos-metal-runtime) owns preparation and launch.
  The runtime must refresh mpv's cached video/subtitle rectangles and request
  redraw when the layer's drawable size changes, including while paused. The
  unmodified MPVKit context omits these resize/expose events; changing only the
  swapchain size leaves a small or incorrectly cropped picture. The source-build
  recipe applies a context patch that supplies these events and
  bounds the existing VO wait to 50 ms for paused resize detection. In-app
  geometry and subtitle acceptance remain separate from native checks.
  Both runtimes are bundled.
- Supported macOS builds expose Settings → Playback → mpv presentation.
  The app-global `desktop_mpv.presentation` preference defaults to Standard;
  unknown values also resolve to Standard. The eager desktop store freezes one
  runtime/presentation pair before native access. Saving publishes only after
  disk replacement succeeds and never changes that process's active pair.
  The store owns pending-save status across Settings recreation and rejects
  overlapping selections until that non-cancellable write settles.
  A restart notice compares the saved and active choices; save failures keep
  the prior choice. The preference survives account changes.
  Packaged Metal loads `mpv-metal/libmpv.2.dylib` and its isolated, validated
  adjacent native graph, including its decoder and MoltenVK runtime.
  Missing Metal files retain the saved preference but activate Standard and
  disable the Metal option. Explicit debug overrides never persist and disable
  the selector; a Metal override conflicting with forced OpenGL fails startup.
  Standard/IOSurface remains a temporary comparison option pending acceptance.

### Select and discover macOS LibVLC

- Settings → Playback → Default player offers independent `mpv` and
  `LibVLC` choices for the next session. LibVLC requires file-based discovery
  of `lib/libvlc.dylib`, `lib/libvlccore.dylib` and `plugins/`. Prefer the
  bundled root. Development can use `/Applications/VLC.app`.
- Freeze discovery, including absence, for Settings, profiles and engine
  creation without loading native code. Restart after a later install.
  Removing the selected runtime fails initialization. Validate VLC 3 at
  engine creation and use the existing backend-fallback notice on incompatibility.
- LibVLC's AppKit child surface avoids mpv's pointer-movement limitation
  but can independently lose output at unsustainable resolutions. Respect
  the [compatibility envelope](playback-policy.md#1-product-policy-and-invariants).
  Unrestricted permits a deliberate unchanged attempt.
- See [fetch, cache and offline use](../BUILD.md#desktop-jvm),
  [packaging and signing](../RELEASE.md#manual-macos-stages), and
  [provenance and source obligations](../operations/licensing-and-distribution.md#desktop).

### Admit video and audio on LibVLC resume

- Desktop player hosts and native video surfaces start black. For a non-zero
  LibVLC start, the controller supplies a per-media `:start-time` input option
  before playback and retains its bounded post-start seek as a compatibility
  fallback. The native view stays transparent and audio stays suppressed until
  the requested position arrives and two pictures beyond the startup baseline
  have displayed. When picture statistics are unavailable or stall, twenty
  seconds of native Playing permits surface/audio admission only after target
  arrival and a fresh forward clock sample. This transport fallback does not
  publish first-frame evidence. A target never reached fails with the requested
  position retained for recovery; genuine buffering remains buffering. A new
  seek before admission resets the target and its evidence. Admission restores
  the user's mute state, and later real picture evidence may confirm output.
- Use the [Compose overlay contract](ui.md#player-overlay-layers). Only the
  full-player parent scene renders controls above native surfaces. No separate
  controls window or synchronized window lifecycle.

### Reproduce desktop launches

- For a stored authenticated session, `jellyscope.desktop.initialPlaybackItemId`
  opens playback. `jellyscope.desktop.initialDetailItemId` or
  `jellyscope.desktop.deepLink` with `jellyscope://details/<itemId>` opens
  details. An explicit detail target wins over the player target. Packaged
  macOS apps register `jellyscope` and handle it through the running app's
  open-URI callback.
- `jellyscope.desktop.playbackProbeLog=true` forces the
  [typed diagnostics probe](diagnostics.md#desktop-playback-probes).
  `jellyscope.desktop.forceMpvOpenGlSurface=true` skips IOSurface for the macOS
  OpenGL path and is development only. These flags leave planning, credentials,
  backend policy and default navigation unchanged.
- Pass normal macOS interop/layer module-open arguments and the development
  native-library path to `hotRun`. Without them AppKit cannot attach and VLC
  stays pre-play with black video and suppressed audio. Restart Hot Reload
  after native bridge or JVM argument changes.

<a id="desktop"></a>

## Qualify desktop capability claims

Desktop defaults to mpv and offers LibVLC when its runtime is available. mpv and
LibVLC use separately owned immutable declarations and capability snapshots.
The mpv loader and profile share one launch-frozen library choice. Bundled macOS
Standard and packaged Metal, including Gradle development runs, use pinned-engine
evidence and add 35 exact PCM names. Explicit development Metal overrides and
non-macOS/system libraries use static evidence with no PCM declaration. A missing
Standard bundle remains a load-time error rather than preventing startup.
The bundled FFmpeg 9.1 qualification establishes static decoder registration,
not container demuxing, audible output, channel mapping or runtime acceptance.
Requalify the PCM names when the FFmpeg version or shared configure line changes.
LibVLC keeps static evidence and unknown finite limits. The bundled
[VLC 3.0.24 runtime](../../scripts/vlc-bundle/manifest-3.0.24-arm64.txt), with
FFmpeg 8.1.2, adds 23 exact PCM names through a compiled avcodec route to
registered libavcodec decoders. This does not establish which plugin VLC selects,
container demuxing, channel mapping or audible playback. Requalify those routes
when VLC, FFmpeg or their build configuration changes. The installed-VLC fallback
retains the 11 non-PCM audio names; it receives no bundled PCM claims.
On macOS only, Standard compatibility
intersects every locally advertised LibVLC video codec with one app-owned,
user-overridable input envelope: 3840x2160, 8,294,400 pixels per frame, and
497,664,000 pixels per second. Width and height shape the server profile;
frame-area and throughput remain local source-copy preflight facts because the
wire profile cannot express them. Unrestricted removes only this marked product
envelope. It does not broaden codec, container, HDR, audio, output, or
explicit-quality facts, and it never affects mpv or non-macOS LibVLC.

Auto and eligible Fixed retain the existing single forced-re-encode recovery
when source-copy preflight refuses the source. Original never takes that
stream-changing request and fails closed before native prepare. Neither window
nor screen size is a decode limit. mpv's software path reports an app-published
frame; its production macOS OpenGL path explicitly reports first-output
measurement unsupported until it has a trustworthy compositor-presentation
callback. Desktop LibVLC reports a positive displayed-picture counter.
Render/presentation telemetry remains diagnostic evidence, not a capability or
quality policy. Desktop presents the same persistent actionable notice contract
through shared Compose, with its pinned runtime supply, surface, and lifecycle
ownership left intact.

## Desktop libmpv boundary

Normal macOS launches load the selected bundled mpv graph; the explicit
development Metal override loads its separate candidate. Linux uses system
lookup and Windows packages supply `mpv-2.dll`. Apple Silicon packages also bundle the
audited VLC runtime. Acquisition and offline behavior belong to
[BUILD](../BUILD.md#desktop-jvm), and signing, provenance, and package checks to
the [release runbook](../RELEASE.md#manual-macos-stages). Android mpv is a
separate integration.

Desktop sets `LC_NUMERIC=C` before using the loaded libmpv interface, and
release shrinking preserves runtime-loaded providers and native entry points.

Keep the JVM-only mpv surface, native handles, callbacks, Skia types and
generations out of common contracts. Core owns the context, callbacks and render
executor. Serialize initialization and release under `engineLock`, join
outside it and complete detach after callbacks and context stop.
Standard never supplies `wid` or lets mpv create or focus a window.
Metal passes its caller-owned layer as `wid`. Keep that layer and AWT peer
alive through init, command leases and real destruction. Retain them until
process exit if destruction is uncertain. Teardown works without Render API.

The software path renders into two UI-owned BGRA buffers off Main, publishes a
complete front buffer on Main, and waits one frame before reuse. Compose owns
input and controls. A clear cutout exposes the native view and the peer rejects
hit testing. Desktop LibVLC owns its own AppKit surface. Use the
[presentation rules](#desktop-player-presentation) for backend limits and
runtime checks. Package success establishes no runtime acceptance.

### Apply desktop subtitles and timing

- mpv uses scaled `sub-margin-y` `34` without bottom chrome and in PiP.
  Controls or bottom picker add `146` (total `180`). Set live without
  reprepare or selection/style changes. VLC 3.0.24 has a construction-time
  integer margin before dimensions exist. Keep native placement until per-media
  geometry is available. See [Android placement and subtitle sizing](ui.md#tv-layout)
  and [ASS overrides](subtitles.md#quality-tracks-and-subtitles). iOS ignores the
  surface input. The mpv margins do not guarantee authored ASS placement.
- Preserve the independent base and user size. Resolve non-external
  `track-list` rows to selector IDs. Confirm embedded selection with
  `aid`/`sid` and external selection with the request-specific title.
- After `loadfile replace`, wait for matching start-file and file-loaded events
  before external/local `sub-add`. One background consumer correlates lifetime-unique playlist ID
  and prepare generation. Prepare, stop/release, matching end/load failure and
  queue overflow invalidate pending work.
- Set a resume offset for every `loadfile`. For zero start, reset persistent
  `start` to `none` first. Abort on failed reset.

Desktop LibVLC timing remains an adapter integration gap: native delay APIs
exist but the JNA bridge does not bind them. No timing control may claim an
applied value merely because a command was queued. Runtime changes require
restart to avoid mixing native graphs; promotion needs visible cadence/resize
observations and separate distribution readiness.

Content scale opens a Fit/Crop picker. Crop maps to mpv fill/crop.
See [shared controls](player-interactions.md#controls-overlay).
