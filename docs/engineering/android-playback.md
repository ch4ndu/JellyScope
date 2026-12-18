# Android Playback Backends

## Media3 audio-output recovery

When transient AudioTrack initialization retries are exhausted and video can
continue, disable Media3 audio, reprepare at the saved position, and report
`audioUnavailable = true`. Re-enable audio on a fresh item or explicit
audio-track selection. See [shared recovery](playback-runtime.md#error-and-audio-recovery).

## Android mpv backend

### Admit an mpv controller

- Use the [shared backend policy](playback-runtime.md#backend-selection) for defaults,
  `Auto` normalization and choice order. The TV dialog is explicit opt-in. The
  persisted server choice drives initial PlaybackInfo and queue items until an
  explicit session-only switch.
- Check Android API 26+ (`ANDROID_MPV_MIN_OS_API`) first. Older devices return
  `OsApiBelowMinimum`. The cached `AndroidMpvRuntimeAvailability` check verifies
  class-loader paths and matches the running ABI to the bundle
  (`arm64-v8a`, `armeabi-v7a`, `x86_64`) without loading JNI. ExoPlayer
  performs no mpv native work. Create and initialize only for requested mpv, on
  the work dispatcher. Transfer the initialized context to the controller,
  destroy rejected candidates, and end ownership at release.
- Before fallback, record availability, stage, result and exception class in
  safe history and platform logs. Distinguish store/network/trust/focus setup,
  engine/options/observers and initialization. Record rejected options by fixed
  key and result code only. See [safe capture](diagnostics.md#diagnostics-logging-and-privacy).
- Wrappers start with logging disabled. Controllers request Error before init,
  or Verbose during collection. Failed Verbose falls back to Error. Failed init
  Error is a construction failure. Admit only allowed categories and fixed numeric
  crop/texture messages. Generation and collection guards bound the distinct
  decoder-crop, imported-texture and surface observations to 16 per prepare.
  Missing size-change output establishes no size.
- Optional ImageReader evidence requires an instrumented bundle. Record allocation,
  image and mapper source/destination dimensions, valid crop and closed
  `Success`/`Failed`/`Unavailable` query results. Omit values for unsuccessful
  queries. ImageReader crop right/bottom are exclusive and FFmpeg `DecoderCrop`
  endpoints are inclusive. Missing stock-bundle evidence establishes neither
  hardware availability nor image size.

### Load, seek and bind surfaces

- mpv 0.41 load syntax is versioned: `loadfile`, opaque URL, `replace`, playlist
  index `-1`, per-file `start=`. Sanitized lifecycle milestones distinguish command
  admission, START_FILE, FILE_LOADED, surface/readiness, unpause and terminal/timeout
  boundaries. A timeout uses only an available safe native error category; absent
  cause remains Unknown, never an inferred Network failure. Omit the singular
  `script` option rather than sending an empty value; failed native return/readback
  is failure. `sub-add` title is positional, not a `title=` option.
- Android mpv retains the current engine-bound native surface across same-host
  prepares, including in-player quality replans. A replacement `loadfile` must
  not reattach the identical `Surface`: doing so can rebuild the zero-copy TV
  video output and block before command dispatch. The sanitized
  `SurfaceAlreadyAttached` milestone distinguishes the intentional reuse from
  a missing surface callback without exposing a handle.
- Embedded MediaCodec final release keeps its JNI Surface reference until
  `mpv_terminate_destroy` completes. Temporary detach first stops playback with
  `force-window=no`, then requires native idle state, zero tracks and unavailable
  file path before changing `wid`. It confirms the VO is gone before releasing
  the reference and drains old events through a private INT64 user-data marker
  before resetting playback-end accounting. Failed probes/timeouts retire the
  engine and publish the current generation's failure; they never waive these
  checks. Active owner replacement, logical view release and physical Surface
  loss arm the same bounded TV recovery, which loads only after a valid new
  Surface. Initial embedded loads also wait for that Surface. GPU output keeps
  its existing bounded physical-disconnect barrier.
- Retain the seek origin across coalescing and replace only the target. Publish
  it until current-generation `time-pos` reaches or passes it in the seek
  direction, allowing 250 ms of position error for clock quantization.
  A small tick from the old position proves nothing.
  Prepare, stop, Retry, release and TV surface reload cancel coalescing and clear
  pending state. After 5 s by default, a watchdog guarded by generation and target
  records `Timeout`, clears `seeking`, and lets the next native tick publish
  the observed position.
  Log only bounded origin, target, observed position, generation and operation.

- Android mpv embedded audio and subtitle mapping treats an exact
  `track-list` row with `selected=true` as authoritative activation for the
  requested selector. It confirms that target immediately and does not wait
  for mpv's same-value `aid`/`sid` property callback, which may be omitted.
  An exact row that is not selected keeps the existing setter, exact readback,
  and non-extending three-second deadline. Mapping resolution and the
  already-selected confirmation use bounded, deduplicated structured records
  (`mappingResult`, `mappingReason`, track kind, candidate count, and
  operation); raw mpv output and track identity never enter diagnostics.
  External `sub-add` passes JellyScope's generated track title as mpv's raw
  positional title argument, then requires an exact selected external
  `track-list` title readback before activation. Prefixing that positional value
  with `title=` changes the native title itself and is invalid.

### Choose decode and output policy

- Interpret active decoding through [Diagnostics](diagnostics.md#native-and-execution-observations).
  Decoder path, codec, surface dimensions and actual rendered output are distinct.
- Use `AndroidMpvCapabilityMatrix` for the pinned mpv/FFmpeg container, video,
  audio and text/bitmap delivery declarations, with up to eight audio channels.
  Keep HDR, Dolby Vision, passthrough and display-derived claims out of that
  projection. Encoded runtime eligibility is separate. Import only complete
  MediaCodec bounds for delegated video families. Leave incomplete facts unknown.

- `AndroidMpvEnginePolicy` is deterministic and controller-owned: per-class
  video output (`gpu-next` for the copy/software classes, classic `gpu` by default for TV;
  the renderer rationale is owned by
  [`playback-architecture.md`](playback-architecture.md)),
  Android/OpenGL ES, no mpv config/scripts/ytdl/cookies/autoloaded resources or
  native UI/input bindings, disabled subtitle auto-selection (`sid=no`), `idle=yes`,
  `keep-open=always`, TLS verification, and cache pause. Audio starts with
  `aid=auto`; the controller separately applies the pending exact audio mapping
  after FILE_LOADED and gates activation confirmation. The initial cache policy
  is a 10-second target with 64 MiB forward and 16 MiB backward caps. Mobile
  uses `mediacodec-copy`, emulators use software decode, and TV uses zero-copy
  `mediacodec` with the `fast` profile in its explicitly selected opt-in
  path.
- `AndroidAudioOutputPolicy` supplies one route snapshot owner for capability
  PCM channel ceilings and mpv output. Server-facing mpv passthrough remains
  empty pending physical qualification. The controller
  requests E-AC-3 passthrough only on
  TV with one exclusive HDMI sink advertising E-AC-3, at 1× speed, while not
  ducked and with native volume exactly 100. Unknown, competing, mobile and
  unsupported routes retain decoded PCM; a two-channel HDMI sink requests
  stereo PCM. Route observers are closed on release. Output changes run on the
  native queue and are applied only when eligibility changes. Speed changes and
  focus ducking withdraw encoded audio before software processing; focus gain,
  stop and item replacement restore the saved volume. Timing and track owners
  remain unchanged.
  **Native prerequisites adopted; physical acceptance open:** the
  [native dependency runbook](../operations/android-native-dependencies.md#e-ac-3-encoded-output-prerequisites)
  records the pinned `.3` bundle, registered SPDIF muxer, encoded carrier-rate
  support and dated anonymous public resolution. These package/source facts do
  not qualify audible surround on the rebuilt bytes. The synchronous
  `audio-spdif` callback rebuilds the audio chain without a refresh seek;
  receiver reacquisition and continuity still require the Shield comparison.
- Android TV exposes **Settings → Advanced playback → mpv video output** as a
  device-local preference, defaulting to **GPU**. Streaming sessions can override
  it from **Player backend**. Changing output replaces the mpv controller through
  the [backend switch](playback-runtime.md#replace-a-backend-in-the-player)
  without changing Settings. **Direct MediaCodec** selects `vo=mediacodec_embed`
  with the existing hardware-decoding policy. Mobile and emulator output policies are unchanged. Selection is explicit;
  subtitle or sizing requests do not silently change renderers.
  Direct output requires hardware decoding and bypasses mpv subtitle/OSD and
  Fit/Fill/Zoom rendering. Embedded or external local subtitle activation reports
  `mpv-direct-output-unavailable`, allowing the existing subtitle recovery policy
  to request server-rendered subtitles where available. Burned-in subtitles remain
  visible. Sizing changes are refused and the TV menu explains how to select GPU.
  Both drivers are already present in the pinned native bundle.

### Capture logs and authenticate requests

- Follow the [private mpv log rules](diagnostics.md#android-mpv-verbose-files).
  Keep in-process observations structured and sanitized.

- `AndroidMpvNetworkPolicy` strips auth-query parameters before native loading,
  attaches only the modern token-only `Authorization: MediaBrowser
  Token="..."` header on the trusted same-origin HTTP(S) request, clears stale
  header state before a load, and never logs the URL, header, or token. Cleartext
  is allowed only for a same-origin host permitted by Android's
  `NetworkSecurityPolicy`. Remote subtitle sidecars must be same-origin; a
  cross-origin sidecar fails closed into the existing unavailable/Encode path.
  Project-owned local subtitle files are resolved through
  `LocalSubtitleFileStore` and never receive credentials.
- mpv/FFmpeg does not inherit Android network-security-config domain pins or
  per-domain rules from the exported CA roots, and the native stack cannot
  intercept credential forwarding across an HTTP redirect. This is the
  documented trusted-initial-authority residual; HTTPS verification remains
  enabled with an atomically replaced PEM bundle built from Android's default
  trust managers. Android has no `tls-verify=no` fallback or user exception;
  the explicit [account/server desktop exception](accounts-and-persistence.md#resource-authentication) is desktop-only.

### Bind the Android surface

- Vendor types stay in the adapter. Controllers own serialized native lifecycle,
  generations, tracks, focus, timing and safe diagnostics. The shared mobile/TV
  surface host assigns a process-monotonic owner to each exact binding: detach
  before replacement attach, ignore retired callbacks/releases/presentation work,
  and attach only at view creation. Style/resize/inset updates never reattach.
  Media3 likewise has one cue consumer per binding. Native window dimensions
  follow rotation. FILE_LOADED establishes readiness even without duration;
  ignore EOF before current load and keep EOF readable after natural end.
  Embedded-subtitle changes update retained activation so Retry/surface reload
  cannot restore old Off. Startup fallback replaces ownership rather than changing
  a live controller in place.

### Fail a loaded session with disabled video

- Android mpv treats a loaded, video-expected plan as `UnsupportedMedia` when
  a native decoder/output initialization or video-conversion failure is followed
  by confirmed `vid=no` in a non-idle, non-EOF session. Both native error and
  video-selection changes trigger confirmation, independent of diagnostic
  collection. It pauses native playback before publishing failure, stops that
  prepare, and enters the existing bounded backend recovery at the retained
  position. Audio-only plans, successful internal decoder fallback, unavailable
  properties, natural EOF, and stopped/replaced/released prepares do not trigger
  this path. A structured failure records the closed native reason and disabled
  video track. Existing quality policy and offline recovery exclusions remain
  authoritative; this does not enable direct-surface presentation.

### Detect sustained slow software playback

- Admit only online Android mpv outside PiP with current Software decoding,
  explicit play intent, Playing and at least 3 seconds buffered. After 10 seconds
  of prepare grace, require 20 seconds below half the selected speed across
  consecutive windows of at least 5 seconds.
- Discard partial evidence on pause, seek, resume, replan, speed or PiP changes,
  low buffer, decoder changes, position discontinuities or gaps over 10 seconds.
  Use existing observations without polling. Enter the
  [mandatory recovery decision](playback-runtime.md#mandatory-mpv-recovery)
  independently of diagnostic collection and health settings. An explicit
  switch preserves confirmed position. Detection makes no automatic switch or
  quality replan.

### Preserve wakefulness and limit callback traffic

- Mobile/TV playback views hold `keepScreenOn` for their composition lifetime.
  TV additionally owns the Activity window flag for the entire mounted player
  route, including Paused, Loading, dialogs and backend replacement; disposal
  clears it. Missing Activity safely retains the view safeguard. This avoids a
  wakefulness gap without a service, CPU wake lock or screensaver change.
  Physical acceptance remains open.
- Hot mpv clock/cache facts remain disarmed across retiring callbacks until the
  awaited replacement START_FILE follows the consumed retiring END_FILE. Disarmed
  callbacks cannot be retagged to satisfy new seek/resume confirmation. Armed
  samples conflate before Main: clock about 250 ms, cache/frame/drop diagnostics
  at most once per second; lifecycle, errors, selection and confirmation remain
  immediate. Prepare/reload/stop/release invalidate samples and cadence. First-output
  measurement remains unsupported: attachment/configuration is no displayed-frame
  proof. Safe surface geometry, native-window rejection, current/stale detach and
  option rejection records must diagnose black video without exposing handles.
- Android mpv uses the project-owned `android-libmpv` module. Its source/build
  provenance, native inventory, license/source obligations, package verification,
  and separate runtime gate are owned by the
  [Android native dependency runbook](../operations/android-native-dependencies.md).
  Desktop libmpv remains a separate integration.

## Audio delay, focus, and buffering

### Apply delay and manage audio focus

- Media3 PCM audio delay inserts silence for positive offsets and drops leading
  frames for negative ones. At zero the processor is inert and preserves passthrough/offload. Non-zero
  forces encoded passthrough through a decoder. Do not compensate the media
  clock: counting inserted silence or advancing over dropped frames shifts
  audible audio against clock-slaved video. Reported position and Jellyfin
  progress follow video. The accepted audible discrepancy is at most 20 s.
- Outside native `IDLE`, including paused `READY` and `ENDED`, coalesce delay
  changes into one reprepare at about 400 ms and keep position, speed and style.
  Stop cancels it. Reject `IDLE` at scheduling and execution. Offsets set while
  idle apply on the next prepare, without retrying a failed item. Explicit Retry
  retains the plan.
- Media3 subtitle timing is `PositiveOnly`. Clamp negative values to zero and
  hide negative controls. Cue callbacks cannot move earlier than decode.
  Both signs would require replacing the final TextRenderer and remain deferred.
  LibVLC supports both signs via native delay. Downloaded OpenSubtitles assets
  use the same controls as server tracks.
- Render Media3 cues in the owned overlay `SubtitleView` and hide PlayerView's
  built-in view. Keep a bounded source-time timeline including cue ends and
  one speed-aware callback. Seed from current cues on attach and clear on
  seek/discontinuity/release. Listener registration order must not affect output.
- Follow the [single audio-focus owner rule](architecture.md#platform-bridge-rules).
  Loss pauses or ducks. Gain resumes only the current generation with play
  intent. Focus callbacks cannot restart a stopped generation. Noisy output
  or headphone loss pauses. Delayed Media3 recovery checks job and
  generation, liveness, source and play intent before reprepare or play.
- LibVLC prepare abandons focus. New focus may issue another Duck. Keep the
  cached pre-duck level through the transition. Only completion replay may
  restore it with rate during prepare. If `setVolume` returns `-1` before
  audio output exists, keep the saved value for a later focus event.

### Qualify Media3 buffer changes

- Media3 streaming keeps fixed 8–20 second buffer durations, 1 second initial
  startup, and 2 seconds after a rebuffer. It explicitly prioritizes streaming
  time thresholds, so reaching the byte target cannot stop loading below the
  8-second floor or start playback below the applicable startup duration.
  `ActivityManager.isLowRamDevice` is resolved once when the controller is
  created; missing or failed classification is conservatively low-RAM. Low-RAM
  and regular devices currently use the 16 MiB control target. A regular-device
  `min(Runtime.maxMemory()/3, 384 MiB)` target exists only as an A/B candidate.
  It must not become the default until a controlled comparison uses the same
  high-bitrate DirectPlay, HLS DirectStream, and server Transcode fixtures for
  five cold-process runs per policy with server, route, quality, start position,
  and duration fixed. Retain the candidate only if it eliminates a reproducible
  rebuffer or improves median post-start rebuffer duration by at least 20%, while
  median launch-to-first-frame regresses by no more than the larger of 500 ms or
  20%, peak total PSS grows by no more than the larger of 64 MiB or 20%, and no
  OOM, process kill, critical trim, or sustained GC thrash occurs. An API-26+
  low-RAM TV baseline must also keep the 1-second initial, 2-second rebuffer, and
  8-second loading floors despite reaching 16 MiB. Otherwise retain 16 MiB and
  do not weaken the time floors.
- The Media3 byte value is a **load-decision target**, not a Java-heap or
  process-memory ceiling. Time priority may allocate beyond it while reaching
  the duration floor, and codec, decoder, audio, graphics, and other native
  allocations are outside Media3's allocator. The existing one-second position
  ticker samples buffered-ahead and allocator bytes while Playing, Buffering,
  and Paused, because loading can continue with a stationary playhead. Idle,
  completion, failure, stop, and release stop that sampling. Android mpv instead
  publishes buffer diagnostics after applying its observed clock/cache sample,
  so a final cache update while paused cannot race ahead of the values it reads.
  Neither path invents buffer growth after the backend stops loading.
  Media3 callbacks aggregate first
  frame, true post-start rebuffers, and audio underruns once per prepare epoch.
  Process PSS and memory-pressure evidence are sampled externally.

## LibVLC and platform transport

- Android LibVLC attaches its `VLCVideoLayout` only after the Compose view is
  attached to a window. The vout callback re-enables the video track and
  re-issues a pending play request, which prevents an initial attach from
  leaving audio running with no video surface. Android uses LibVLC's
  `SurfaceView` output path as the backend presentation contract.

### Confirm LibVLC startup and seeks

- Use `SeekCoalescer` over 250 ms before `setTime()`, keeping the newest target.
  Pause flushes it. Prepare, stop and release cancel it. Publish the target
  until native arrival.
- Keep startup and seeks in `Buffering` until the native clock advances.
  A non-zero start or explicit seek requires arrival followed by advance.
  Early `Playing`, immediate `setTime()` readback and a stalled stream
  cannot clear the hold. A delayed probe can confirm real progress. Coalesce
  buffering callbacks to protect Main on Fire OS.
- Feed every accepted `TimeChanged` or `PositionChanged` sample into seek and
  end-of-stream checks. Deduplicate position/duration/status publication at
  about 250 ms, with immediate seek-completion and status/duration edges.
  The one-second ticker refreshes diagnostics and publishes progress only when
  callbacks are missing or stale. Reset freshness on pause, terminal, prepare,
  stop and release.

- Detach retained VLC views before quality replan. Serialize blocking
  `MediaPlayer.stop()` and media assignment on platform IO. Coalesce
  superseding transitions and gate completion by generation. The current one
  reapplies retained surface, latest tracks/speed, seek and play/pause intent
  and the bounded resume output re-lock. Keep the seam inside Android LibVLC.
- On the reproduced safe capped H.264 black start, keep Buffering after applying
  deferred resume. Arm one output/decoder re-lock after
  `STARTUP_RESYNC_MIN_LAG_MS` without a displayed picture. Sample a
  fresh-media picture baseline at arrival and again after the delay so a healthy
  session need not wait for two one-second ticker intervals. First picture
  evidence cancels re-lock, and Playing still requires position advance.
  User seek, pause, stop, prepare, surface replacement, release and stale
  generation cancel or consume it. This safeguard is neither a repeated seek
  loop nor visual acceptance.
- Remove the old native-media listener before generation advance or teardown.
  Assign and publish new media, install a listener capturing the new generation,
  then attach subtitle slaves. Stop/release follow the same detach-first rule.
  Handle events directly on LibVLC's documented Main callback. Drop stale
  generations. Genuine paused errors become Failed. Detached events cannot
  overwrite Idle or a replacement session.
- Read periodic runtime/progress off Main under the transition mutex. Check
  exact native media before read and Main generation before publication.
  During transitions publish requested/cached position and cached duration.
  Buffering alone cannot restart polling. Snapshot cancellation need not
  interrupt JNI. Old media events delivered to a new listener still require
  device validation.

### Requalify LibVLC capabilities

- Android LibVLC declares ALAC, MLP, TrueHD and exact `pcm_*` input names
  qualified against members of the pinned `libvlc-all` 3.7.8 AAR on arm64-v8a,
  armeabi-v7a and x86_64. Static module registration, VLC audio fourcc mappings
  and libavcodec decoder registration establish compiled avcodec routes for
  this subset; the other seven audio declarations were not requalified.
  This does not establish fourcc alias handling, container/demuxer support,
  sample-format or channel handling, successful decoder opening, or audible
  playback. Runtime module identity has the diagnostic limit described below.
  Recheck these routes when the [native dependency pin](../operations/android-native-dependencies.md)
  changes. The existing eight-channel policy and empty passthrough set remain.

### Confirm LibVLC track activation

- Resolve native IDs through the shared index/metadata/ordinal resolver.
  Subtitle Disable maps to `-1`. `ESAdded` and `ESSelected` drive embedded
  activation. Clock and position ticks never do. Playing or non-empty candidates
  arm one non-extending three-second deadline.
  Empty candidates before Playing do not count. Ambiguous or unsupported
  mapping fails immediately. Not-found waits for another ES event or timeout.
- Retry rejected setters every 250 ms for at most ten attempts. Confirm
  `Active` only on exact native ID readback or matching `ESSelected`.
  Before `addSlave(select=true)`, snapshot text IDs. Confirm only a new
  selected text ID read back from `spuTrack`. Leave ambiguity pending until
  timeout. Off, replacement, stop and release cancel the target, retry and timeout.
- Apply the pinned dav1d resource policy at the native-media boundary. Its
  options are scoped to dav1d by module ownership and independent of source
  compatibility and quality. See [LibVLC evidence](diagnostics.md#android-libvlc-evidence).

### Route platform commands

- Android mobile PiP and AndroidX MediaSession use the active ViewModel's
  `PlayerPlatformCommandCallbacks`. `BackendMediaSessionPlayer` adapts all
  three backends through `SimpleBasePlayer` without passing native players or
  controllers to MediaSession. Revoke retiring callbacks before release.
  Monotonic publication ownership prevents outgoing composition from restoring
  or clearing newer ownership.
- Expose and accept default-position, in-item, media-item-position, back and
  forward seeks only for an installed `BoundedVod` plan. A normal prepare
  return with synchronous `Failed` state, on initial or same-item prepare,
  leaves no installed plan and permits neither seeks, selection nor play.
  Keep queue next/previous, queue-boundary variants and restart-or-previous separate.
- Normalize positive planned dimensions for stable coded PiP aspect.
  Fall back to 16:9 for absent/invalid metadata. Deduplicate and record
  aspect/action/auto-enter signatures before calling Android. Deduplicate
  Compose bounds separately and send aspect-free partial `sourceRectHint`
  updates to guide transitions without spending aspect-change quota.

- Android TV's root player key bridge handles dedicated Play, Pause, Play/Pause,
  Next, Previous, and Stop keys in the controls, queue/Up Next, picker, loading,
  buffering, and error states. Play only starts, Pause only pauses, Toggle
  inverts, Next advances through the ViewModel queue, Previous seeks to item
  start after five seconds or moves to the prior queue item, and Stop follows
  the existing stop-and-back contract. Space remains the TV toggle/skip
  affordance where the current state already owns it.
- The Jellyfin Media3 FFmpeg extension is consumed as a published Maven artifact
  (`org.jellyfin.media3:media3-ffmpeg-decoder`, version-matched to Media3
  1.9.0), depended on unconditionally (fail-closed); no in-repo native build is
  required. Adopting a newer decoder is a `libs.versions.toml` version bump.
  Device/runtime FFmpeg-decode validation remains
  a release gate. Capability probing calls the shipped runtime's availability
  and E-AC-3 support checks behind a non-throwing process cache. An unavailable,
  unsupported, linkage-failing, or throwing probe leaves Media3 on its prior
  platform-only audio profile.
- Android LibVLC 3.7.8 receives only `CredentialOriginGuard.authorizedUrl`
  output: same-origin HTTP(S), no userinfo, inbound auth-query stripping, and
  exactly one current `ApiKey`. Legacy inbound spellings such as `api_key` are
  still stripped before the current value is appended. Local subtitle files
  never receive a token.
  LibVLC's native same-origin redirect cannot be intercepted reliably; this
  documented redirect residual is limited to a trusted initial authority and is
  not a reason to attach headers or add external-player intents.

## Android TV display refresh-rate matching

- Android TV owns display refresh-rate matching through
  `TvDisplayModeController`; Jellyfin and the shared planner own what is
  streamed. The controller consumes `PlaybackPlan.videoPresentation` after
  planning and must never feed display results back into device profiles,
  PlaybackInfo, or stream-mode decisions.
- The persisted `matchDisplayRefreshRate` preference defaults to false. When it
  is enabled with a usable content frame rate, matching considers only modes at
  the current display resolution, preferring exact refresh, then an integer
  multiple, then the reported 2.5× fallback tier. While it owns a mode, the
  controller disables Media3 frame-rate switching so there is exactly one mode
  owner.
- `TvDisplayModeTelemetry` remains TV-owned runtime state for active and
  requested modes, match tier, result, and switch duration. `Off` means the
  setting is disabled; `Unavailable` means no usable target or display
  capability is available; `Applied`, `Switched`, and `TimedOut` retain the
  observed request outcome. A 2.5× decision is a fallback tier, not an exact
  cadence match; these display facts are not rows in the shared overlay.
- Releasing display control restores preferred display mode id `0` and Media3's
  normal frame-rate strategy. It is required when the setting turns off, plan
  metadata is absent or invalid, a fatal playback error occurs, the player
  ends/stops or routes back, lifecycle `ON_STOP` fires, and the player
  composition is disposed. This cleanup must happen before leaving the player;
  the default must remain off until physical Android TV validation confirms
  exact, integer-multiple, and 2.5× fallback choices plus restoration on every
  listed exit, with no stranded display-mode request or Media3 strategy.

## Android mobile

Both Settings shells use the [shared backend policy](playback-runtime.md#backend-selection).
Android mobile owns MediaSession. All three backends consume the immutable plan
and share [recovery](playback-runtime.md#error-and-audio-recovery), including the
separate offline construction-fallback boundary, while owning their native
lifecycle, tracks, surfaces and error mappings.

### Project Android capabilities

- Probe Media3 video decoders through MediaCodec and qualify HDR against the
  active display. Keep each candidate's resolution, throughput, profiles, levels,
  bit depth, acceleration and ordinary/secure eligibility together. Exclude
  secure-required candidates and prefer hardware, then unclassified, then
  software. Project limits from that one decoder.
- Combine platform audio with the fail-closed, process-cached FFmpeg E-AC-3
  probe. Keep decode-input channel ceilings per codec and derive PCM output and
  passthrough separately from the active route.
- Keep pinned LibVLC and mpv declarations separate. For intersecting declared
  and probed video codecs with an entirely unknown declared resolution tuple,
  LibVLC accepts partial MediaCodec width, height, area and throughput bounds.
  mpv requires complete bounds. Preserve existing declaration limits and keep
  Media3 audio, profiles and other capabilities out of both projections.
- Retain sources for decode and finite-limit claims. Pre-29 name classification
  and unclassified platform facts stay weaker evidence than a hardware probe.
  Media3 emits native first frame, LibVLC a positive displayed-picture counter.
  Android mpv has no first-output measurement. Surface attachment proves no frame.

## Android TV

TV owns the D-pad, focus and native surface shell. It has no MediaSession.
The server-scoped dialog and session-only switch use the
[shared backend policy](playback-runtime.md#backend-selection). Use classic GPU
with zero-copy by default to avoid the recorded external-sampler failure and
copy-back drift. Direct MediaCodec remains opt-in.

Use the [overlay layering rules](ui.md#player-overlay-layers) for the persistent
dismissible bottom notice above controls. Actions must be D-pad-reachable.
Appearance preserves focus and dismissal restores a safe player focus owner.
PiP can defer automatic replan until interaction is safe. TV binds shared
`Actionable` guidance and can take the one-shot Auto recovery path on qualified
evidence, as can desktop and tvOS.

## Health and audio evidence

<a id="why"></a>

- Media3, LibVLC and mpv expose `BufferingAndDroppedFrames`. Emit occurrences
  through `PlayerController.droppedFrameMeasurements`, using
  `DroppedFrameMeasurement.create` and the shared `droppedFrameRatePerSecond`.
  Reject a non-positive interval, negative count or non-finite rate. Media3
  uses `onDroppedVideoFrames` callback `elapsedMs`, LibVLC a `lostPictures` delta over a real interval
  while Playing, and mpv native deltas and poll interval. Use
  `Channel(Channel.BUFFERED).receiveAsFlow()` for reliable single-consumer handoff
  without novelty inference. See [architecture](architecture.md).

- **[Android]** Ready Media3 and mpv items held by initial audio admission report
  `Buffering` while play intent is active. Recovery can then preserve the request
  to play instead of treating native startup pause as a user pause. mpv excludes
  transient focus loss from this rule and republishes admission state when focus
  changes it, even if native pause is unchanged. Explicit user pauses and later
  native or focus pauses retain their existing behavior. This also applies when Direct
  MediaCodec subtitle recovery requests a server-rendered replacement.
  mpv clears its initial gate on successful audio mapping; clearing on mapping
  failure or timeout remains a follow-up, with shared audio recovery unchanged.

- See [Android native records](diagnostics.md#android-mpv-transition-evidence)
  for mandatory software-recovery and transition evidence, and the
  [terminal evidence rule](playback-runtime.md#vlc-terminal-policy) for LibVLC.
