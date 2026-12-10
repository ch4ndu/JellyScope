# Apple Playback Backends

<a id="ios-recovery"></a>

## Apple transport and audio session

### Release AVPlayer seeks and startup

- Dispatch the first ready-item seek immediately. Keep only the newest queued
  target while a seek runs. Clamp to a known positive duration, including in
  iOS Now Playing before its reporting callback. Explicit seeks disable
  automatic wait-to-minimize-stalling and use a small tolerance. Prepare
  restores the native waiting default.
- Bind initial, queued and active seeks to the installed generation.
  Completion, interruption or a ten-second dispatch deadline returns position
  to the native clock. The existing poll checks the monotonic deadline, subject
  to scheduling latency. Sidecar loading does not consume it. Replacement,
  stop, release and terminal handling invalidate work before cancellation.
- Release native playback only with current play intent, the matching ready
  item, an open audio gate and no unresolved seek. Apply that guard from Play,
  audio activation, polling and seek completion. Pause keeps the target,
  prevents resume and reports `Paused` even on immediate seek reporting.
- Native Playing overrides predictive buffer flags and stale stall
  notifications. Native waiting or stalled zero rate with play intent remains
  buffering/recovery. The shared Play/Pause toggle uses durable intent during
  Loading/Buffering. Playing pauses. Idle/Paused/Failed/Completed plays. Now
  Playing uses that same [player control](player-interactions.md#controls-overlay).

### Keep the display and audio session active

- Hold `UIApplication.idleTimerDisabled = true` while iOS player content is
  composed and restore it on disposal. Auto-lock can otherwise close non-PiP
  playback when the app backgrounds.
- `PlaybackAudioSession` serves AVPlayer and VLCKit across Apple targets.
  Set category `.playback` and movie mode. Activate off Main on every
  prepare. Serialize all mutations, including delayed release
  `setActive(false, NotifyOthersOnDeactivation)`. Only the actual activation
  owner can deactivate, and newer activation invalidates the delayed work.
- Keep interruption and route observers only while activated. Deliver to the
  captured owner on Main. Interruption begin captures intent once and pauses
  internally while clearing active intent. Public Pause or output loss revokes
  that capture. Repeated begin cannot restore it. End consumes it once and
  resumes only with `shouldResume`. Replacement and release clear it.
  `oldDeviceUnavailable` uses normal pause, so reconnection cannot auto-resume.

### Confirm VLCKit tracks, seeks and completion

- Unified VLCKit 4 drives buffering from its typed progress callback and maps
  audio/text tracks from typed ordered lists with stable native IDs. Jellyfin
  identity remains ordinal/language/readback based; external subtitle IDs are
  excluded from embedded candidates, and requested activation is confirmed only
  by selected-track readback.
- Apply the [shared VLC terminal policy](playback-runtime.md#vlc-terminal-policy)
  to VLCKit 4's sticky `Stopped`. Completion requires active play intent,
  progress beyond the prepare/resume/seek baseline, and the greater of native
  and last-published position within 2 s of known duration. Otherwise an active
  session pauses at its honest position. Explicit stop emits no replacement
  status. Live or unknown duration cannot auto-advance or mark watched.
  Admit the sticky edge once through `VlcTerminalEventLatch` and reseed it to
  the initial stopped level on teardown. Failure retains
  its separate, looser native-output latch.
- Synchronously advance generation, detach delegate and drawable, and clear
  session fields before dispatching native stop to IO. Native stop joins input
  and decoder threads and destroys vout on Main. Calling it on Main can stall
  live HLS/transcode teardown or deadlock with the vout.
- Keep ordinary seeks uncoalesced. Pin the target until native arrival near it
  (at or beyond it for fresh resume), then later clock advance under play
  intent. Paused seeks settle on arrival. The twenty-second timeout also
  settles transport and Pause cannot re-pin it. Genuine native buffering
  stays authoritative. Arrival alone does not qualify as natural-end progress.
- Require clock and picture evidence for `Ready`/`Presented`. Keep one
  timeout observation per generation-local transition sequence. Stale
  callbacks cannot clear a newer hold or initiate recovery. See
  [VLCKit transition evidence](diagnostics.md#apple-vlckit-transition-evidence).
- PiP admission normally follows Ready. A zero-counter timeout admits PiP
  only with active native video output. Neither proves shared first output.
  AVKit reads a cached native VLC clock and duration independently of the
  target-pinned timeline. Bound relative skips against that clock and
  canonical duration, then use `jumpWithOffset`.
- Publish an accepted PiP skip's prepare-scoped host-seek snapshot before its
  state update. Publish a separate generation-qualified command snapshot
  before PiP Play/Pause dispatch when starting an attempt or clearing play
  intent. Both qualify [shared health exclusion](playback-runtime.md#playback-health-and-guidance)
  by ownership. Neither proves native success.
- Allow one PiP skip in flight until matching native seek-finished callback.
  Check token and session, refresh the native clock, and complete AVKit once.
  A pending UI transition does not block the next native skip. Rejection,
  deadline, stop/release, Play replacement and source replacement release the
  completion on Main.

- VLCKit failures are classified `Network` only when the media parse failed or
  timed out before playback ever progressed; everything ambiguous stays
  `Unknown` (fallback-ladder eligible). Never guess Decoder/UnsupportedMedia.
- Apple controllers supply buffering/startup state and supported first-output
  evidence, with no shared dropped-frame measurements. See
  [VLCKit counter limits](diagnostics.md#apple-vlckit-transition-evidence) and
  [runtime health](playback-runtime.md#playback-health-and-guidance) for the
  identity, budget and output gates on actionable guidance. Controllers never
  change quality. Host checks do not establish device acceptance.

### Publish Now Playing metadata and commands

- iOS and macOS share the Now Playing snapshot publication policy:
  title/series/duration/status and configured playback-speed changes push full
  metadata, while ordinary position ticks remain suppressed. A speed change in
  either direction republishes even while paused, where the exported playback
  rate remains zero. On iOS, `PlayerNowPlayingEffects` also installs
  play/pause/toggle/skip±15s/change-position commands; they hop to the main queue
  and route through ViewModel callbacks so remote seeks honor transcode-window
  restart and reporting rules. Android and non-macOS desktop actuals are no-ops.
- Use the independent AVPlayer and VLCKit [capability profiles](#ios).
  Unsupported extreme sources should fail cleanly.

### Qualify the VLCKit pin

The [VLCKit 4.0.0a25 pin](../../scripts/vlckit-bundle/manifest-4.0.0a25.txt)
provides compiled avcodec routes for ALAC and declared `pcm_*` names except
`pcm_dvd`, across four required iOS/tvOS frameworks and six architectures.
The route establishes registered decoder availability. Selected module,
container/demuxer routing, sample format, channels and audible output require
separate evidence. The server profile imposes no channel ceiling for these
inputs. Other entries and native `pcm_dvd` remain unqualified. On pin changes,
recheck the module list, audio fourcc table, codec list and descriptors on every
required slice. WatchOS and visionOS are outside this evidence.

### Select the iOS backend

- On iOS, AVPlayer is the recommended fresh-install default. Auto remains an
  explicit user choice and may route a source to VLCKit when AVPlayer cannot
  direct play it. VLCKit is labeled beta in Settings; its Picture in Picture
  integration is experimental and seeking may close PiP or interrupt playback.
  This disclosed limitation does not change foreground playback planning or
  silently disable the user's PiP preference.

### Bind iOS Picture in Picture

- Restore sessions from the persistent Apple plaintext store. AVPlayer uses
  its player-layer PiP controller. VLCKit uses the public drawable, PiP
  drawable, media-controller and window-controller protocols, without private
  layer discovery or app-owned AVKit sample-buffer control. Bind the current
  generation even when Compose creates the drawable after prepare.
- Suppress background shutdown only on confirmed native PiP start.
  Enabled/supported/controller availability, denial and failure are insufficient.
  The shared identity-bound coordinator keeps the route on restore, closes it
  on un-restored close, and invalidates stale window callbacks on replacement.
- Use native VLCKit play/pause, completion-safe relative skip through the
  canonical absolute transition, cached duration/time and linear playback for
  non-seekable media. Direct-play subtitle subpictures remain in UIKit outside
  PiP. Burned-in subtitles remain visible.
- Rebind AVPlayer/PiP only when the exact controller, native player or prepare
  epoch changes. Keep gravity, PiP enabled and linear-policy updates on that
  binding. Retired immutable delegates retain their captured epoch.
- Require linear AVPlayer PiP for installed Transcode plans that restart on
  seek. Apply before automatic registration, update on the retained binding
  and clear on disposal. This disables native transcode seeking. Direct-play
  seek and play/pause remain available.
- Capture only sanitized player/wait/buffer/error/access state. See
  [diagnostic privacy](diagnostics.md#diagnostics-logging-and-privacy).

## tvOS native player

- The app-global playback-info-at-start setting is snapshotted when either an
  online or offline presenter is created. The first installed/Active native
  player opportunity opens diagnostics once when no panel, sheet, error, or
  higher-priority prompt owns interaction. A blocked opportunity is consumed;
  dismissal, retry, reprepare, and queue advance never reopen it automatically.
- Native device settings expose Audio Auto/Stereo PCM and HDR Auto/Prefer SDR
  through the existing shared device policy for the next online play/replan.
  Effective formats/channels and fallback reasons describe the cached Apple
  capability snapshot; unsupported saved passthrough is shown as Auto without
  rewriting it. No capability re-probe is offered. Serialized writes preserve
  unexposed fields from the latest observed settings; the shared store's
  asynchronous startup/default-state semantics remain unchanged. These controls
  do not modify offline VLC's saved plan or an already prepared player.
- Resolve online AVPlayer or VLCKit through [backend selection](playback-runtime.md#backend-selection).
  The Apple-family controller implements `PlayerController`. The shared-tvos
  `TvPlaybackSessionPresenter` owns plan, prepare, play, transcode-seek restart,
  and applies `PlaybackSessionRecoveryPolicy`, including the one-shot network
  retry and typed activation fallbacks. See
  [session recovery](playback-runtime.md#error-and-audio-recovery) and
  [ordered reporting](playback-runtime.md#progress-reporting).

- `TvPlaybackSessionPresenter` keeps native position and buffer samples for
  reporting and recovery. Its outward state displays the requested position
  during a replacement-seek hold. The Swift watch projection suppresses changes
  limited to clock fields; semantic boundaries emit the complete current state.

### Route native tvOS transport and menus

- `AVPlayerViewController` drives AVPlayer directly. Forward explicit
  rate-change notifications to controller intent only for the current
  player/item/plan and captured transport epoch, without sending another
  native command. Ignore interruption/background reasons and unchanged intent.
  Advance the epoch before internal native commands to reject queued old events.
- During replacement-seek loading, keep the host and spinner visible and block
  AVKit interaction. Physical Play/Pause updates durable intent and the transport
  label. Publish explicit Pause as `Paused` and retain it through startup or
  stalls until Play. Keep active-intent readiness/stall recovery and
  pause-qualified seek completion. Set `requiresLinearPlayback` on transcodes
  so system scrubbing cannot bypass Kotlin's stream restart.
- Build `transportBarCustomMenuItems` from shared
  `audioOptions`/`subtitleOptions`/`qualityOptions` and use the ViewModel's
  local-switch/replan rules. Validate stored device-local subtitle intent
  against the options and delete invalid entries. Then use preferred language,
  default track or Off. Render confirmed activation. Keep Off available
  through separate local intent while activation is pending. Rebuild only when
  the menu key changes. It includes player identity, plan epoch, track lists
  and confirmed selections, quality choices and selected bitrate, active
  segment, Up Next visibility and local subtitle selection. Position ticks alone
  leave menus intact. Settings and in-player menus share the same quality ladder.

- Healthy remote changes use the proposal contract in
  [playback policy](playback-policy.md#quality-semantics), retaining
  installed playback on eligible planner rejection. A passive typed notice
  explains the rejected operation and stays until dismissed or superseded.
  It does not block interaction or unmount AVPlayer, and waits behind higher
  priority surfaces. Retry, item start and close clear it; a local-subtitle
  unavailable notice created by startup or repair survives its own install.

### Advance the tvOS queue

- Reapply item-scoped AVKit decorations on each plan epoch. Render chapters on
  the player item as `AVNavigationMarkersGroup`. Use the segment type's
  `SegmentSkipPolicy`. Ask uses `contextualActions`. AutoSkip seeks once per
  segment per item while Playing, after the presenter reports Start.
- Start next-up on verified natural completion only. Use the shared 0–60
  second delay (default 10). If the chronological queue is pending, retain
  the host until the identity-qualified result arrives. A next item starts
  next-up. Empty or failed results end playback.
- Qualify countdown and dismissal with item, queue-order and launch-generation
  identity. Manual selection, queue change, close or background cancels.
  Read autoplay at item start. Disable the countdown when autoplay is off.
  Dismiss suppresses that completion's auto-advance and preserves manual Next.
- Keep the host mounted during countdown or still-watching. Use
  `PlayerStillWatchingState` to gate three consecutive automatic advances.
  Manual navigation resets the gate.
- Queue changes invalidate loads/replans and clear outgoing track menus.
  Committed manual navigation stops the engine and retains its final position
  for ordered Stop. Keep a failed replacement authoritative until valid
  prepare. Stale controller state cannot replace it.

### Close or recover the native tvOS session

- A failed detail fetch surfaces `PlaybackError.Network`; `UnsupportedMedia` is
  reserved for a successful detail response with no usable media version.
- Backgrounding closes the playback presenter (final Stop report + release) via
  SwiftUI scene phase; route dismissal does the same via `onDisappear`.
- Use the shared Apple audio session for interruption and route changes.
  SwiftUI renders the persistent dismissible action above AVKit controls and
  preserves Siri Remote focus. The presenter owns typed quality, current
  playback choices, Auto recovery and the output bridge. Now Playing stays
  system-player owned. See [overlay layering](ui.md#player-overlay-layers).
- Use the shared exact-stream one-shot Encode decision for initial missing
  response and runtime subtitle activation. Preserve position, play intent
  and ordered Stop reporting. Invalidate on stale work or stop. Final failure
  is nonfatal with no selected subtitle. See
  [shared recovery](playback-runtime.md#error-and-audio-recovery).

### Keep offline playback local

- `TvOfflinePlaybackPresenter` loads the account-qualified download, builds
  the shared offline plan with `buildOfflinePlaybackPlan`, and requires VLC.
  Use persisted metadata, local tracks/chapters and local progress only.
  No detail, PlaybackInfo, image, segment, queue, reporting or online fallback.
  Apply saved track targets before playback, reassert embedded selections and
  Off, and retain the downloaded sidecar's artifact-qualified identity.
  Attach only through the validated lease. A trusted leased sidecar starts
  pending without a remote subtitle asset. Menus show confirmed activation.

### Expose supported advanced controls

- Advanced controls expose confirmed speed, supported text subtitle style,
  AVKit surface sizing, and sanitized diagnostics. Timing and VLC surface sizing
  are unavailable. Apple VLC timing and sizing are unimplemented adapter
  integrations: VLCKit exposes native delay and sizing APIs, so these are not
  native API limitations. Its live font-scale API alone does not establish the
  full shared text-style contract; `appliesSubtitleStyle=false` remains truthful.
  Local
  subtitle selection carries asset identity through detail and online playback;
  missing/purged files fail nonfatally without remote Encode fallback.
- Custom trickplay scrubber thumbnails remain deferred; online transcodes retain
  the system HLS I-frame preview path.

## iOS

Apple capability reads use a launch-frozen, Main-captured
`UIScreen.mainScreen.potentialEDRHeadroom > 1.0` snapshot (failed/unavailable is
false). A true snapshot permits HDR10/HLG only for Apple-claimed HEVC and
hardware-decodable AV1; H.264 stays SDR and Dolby Vision stays false. Later
reference-mode, mirroring or external-display changes do not refresh it.
AVPlayer advertises AV1 direct play only with hardware decode support. It
rejects interlacing for every codec and requires HEVC `hvc1|dvh1` at
no more than 60 fps. H.264/AV1 do not inherit those HEVC conditions. VLCKit's
separate engine profile accepts `hev1`/`dvhe` and deinterlacing without importing
AVPlayer's probe or conditions; it claims no HDR. Multichannel declarations do
not establish Apple hardware output acceptance. Subtitle delivery belongs to
[selection and delivery](subtitles.md#selection-and-delivery).

iOS Compose selects AVPlayer or VLCKit before initial planning and also exposes
the shared explicit remote session switch. AVPlayer uses the narrow
ready-for-display bridge from its native presentation surface. VLCKit uses
best-effort transition counters but does not advertise reliable shared
first-output measurement; see the [iOS recovery contract](#ios-recovery).
AVPlayer/VideoToolbox capability facts and
VLCKit engine facts are separate: one backend's hardware probe cannot erase a
codec from the other. Capability provenance likewise keeps the AV1 hardware
probe, static codec declarations, documented finite ceilings, and unknown
VLCKit limits distinct. Both receive the shared policy/notice model, while
Apple audio session, PiP, native track mapping, and authenticated URL handling
stay in Apple-owned code.

Standard compatibility applies the same app-owned 4K30 frame-area/throughput
input envelope to both AVPlayer and VLCKit. Only finite width/height conditions
reach the server profile; frame area and proportional throughput remain local
source-copy limits. Unrestricted removes only this marked envelope from the
profile and preflight, preserving backend codec, container, range, explicit
quality, and runtime-health constraints. This is product policy, not shared
decoder evidence.

## tvOS native playback

<a id="why"></a>

Qualify AVPlayer layer availability and ready-for-display observations by player,
item, plan and native prepare. Availability admits first-output observations,
while presentation requires a ready-for-display signal. Missing or retired
layers remain unavailable. Keep the transport callback epoch independent.
Simulator success leaves Apple TV decode, PiP, remote and presentation unverified.

tvOS publishes `playerInstalled` only after Main installs the concrete
controller, creates reporting from that controller state flow, and attaches
output observation. Swift re-reads `platformPlayer` from that readiness update
instead of retaining an initialization snapshot. A close before installation
reports nothing and leaves any late candidate to startup ownership for one
release; a close after installation retains final reporting settlement and one
native release.

Online sessions resolve the intended audio and source before concrete backend
selection, then use that backend for default quality and every planning request.
Playback Controls exposes a session-only Player menu for available AVPlayer/VLC
choices. Switching retains the old owner through candidate/planning validation,
then transfers native host, reporting and health ownership under the installation
guard; see [backend switching](playback-policy.md).
The MainActor model watches one presenter and mounts the installed backend.
AVPlayer uses AVKit. Online and offline VLC use the controller-owned retained
drawable with native play/pause, seek, progress and supported controls. The
Apple engine owns leases and teardown. Swift never resolves artifact paths.
See [queue, countdown and panels](#tvos-native-player) and
[native tvOS screens](tvos-ui.md#native-tvos-screens).
