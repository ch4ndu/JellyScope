# Playback Runtime And Recovery

Engineering contract. See the [documentation map](../README.md) for related
owners and the [user guides](../USAGE.md) for usage instructions.

## Backend selection

### Resolve the initial backend

- `PlayerBackendPolicy` owns order, defaults and normalization. iOS keeps
  Auto/AVPlayer/VlcKit and defaults to AVPlayer. Desktop exposes mpv/LibVLC
  and maps foreign or legacy values to mpv. Android and Android TV default
  Auto, null and unknown to ExoPlayer. Mobile order is ExoPlayer, Mpv,
  LibVlc. TV offers [mpv outputs](android-playback.md#android-mpv-backend)
  in the streaming player picker. Use `LibVLC (beta)`
  on Android/desktop and `VLCKit` on iOS. Desktop mpv and tvOS keep native
  defaults.
- `GetAvailablePlayerBackendsUseCase` reads `DeviceProfileProvider.availableBackends`
  for Settings and playback. `SettingsViewModel` resolves on work and
  publishes ordered rows and safe effective selection. Android mpv checks
  bundled ABI at this point. Reserve native create/init for requested
  construction, outside composition. Show unavailable choices disabled
  with reasons and preserve stored values. While probing or on error show
  the full policy list. An empty result uses the policy default.
- `resolvePlayerBackend` pins one concrete backend from server settings,
  compatible item override, source and availability. Shared online Apple Auto
  uses container, first video codec/range and effective launch Audio.
  Use an actual nonnegative index unique across all Audio, including external.
  Fall back to the first default then first eligible track. A missing codec
  or track stays unknown. Pass the pinned backend through
  `PlaybackInfoRequestPolicy.backend` and reuse across queue changes
  until an accepted session switch.

### Replace a backend in the player

Retire controller observations before release. Compose groups diagnostics,
frame measurements, video output, transitions and volume under one lifetime.
Playback reporting drains separately. tvOS reconnects diagnostics to the
new controller only while the panel is visible. Capture failure facts on
Main and check the owner after capability lookup.

- For an eligible remote session, preflight an explicit switch with a
  clean target plan while the
  original controller, playback and reporting remain installed. Carry
  explicit source/track/quality intent, play/pause, speed, style, resize,
  queue and installed-plan/reporting identity. Discard outgoing decoder,
  health, drop, recovery and runtime bitrate facts. Planning or explicit-intent
  rejection keeps playback without Stop or release. See
  [backend picker](player-interactions.md#choose-a-backend-or-track).
- Compose final commit revalidates in the installer, pauses if playing,
  refreshes confirmed position and makes a final target plan before
  teardown. Failure here restores prior play/pause. After success, replace
  release-first, rechecking ownership after committed suspensions and before
  reporting, prepare and play/pause. Use a clean plan for the actual
  factory backend. Only explicit target construction failure can fall
  back once to the concrete platform default. Android automatic-health
  fallback has no such allowance. Offline, queue changes, Stop, disposal,
  current/unavailable choices, later plan/reporting install and stale switch
  generations cannot commit. Release installation ownership and record the
  switch outcome before installed Audio fallback. A later Audio replan cannot
  change a completed switch report.
- tvOS online AVPlayer/VLC uses the same quality, resolver, capability
  preflight and explicit-intent rules. Own the candidate before Stop.
  Pause before planning to pin the immutable transcode offset and reject
  a changed timeline before admission. Planning/construction failure
  retains an eligible installed owner. After Stop admission the guarded
  transfer replaces reporting and native-host identity, carries latest
  play/pause and releases outgoing once. Failed prepare after transfer
  is playback failure. Both shells keep switches session-only and preserve
  required-engine offline policy.

- Android decoder, extension and profile qualifications belong to
  [Android playback](android-playback.md) and [wire policy](playback-policy.md).
  FFmpeg is an ExoPlayer decoder extension, not another player backend.
- Android's LibVLC path is the in-process libvlc 3.7.8 controller/surface bridge
  and is used only when selected and available. An eligible startup/prepare
  failure in mpv or LibVLC
  while streaming from Jellyfin can end that controller session and request a
  fresh ExoPlayer-qualified plan at the last confirmed position. Installed
  offline playback never enters that recovery. Where offline policy permits,
  controller construction may fall back before preparation using the existing
  offline plan; a required offline backend cannot fall back.
- Android phone and TV startup warm LibVLC’s fontconfig disk cache once per
  process on `Dispatchers.IO`. First LibVLC prepare joins that same attempt
  before opening media. A dedicated temporary engine stays alive until the
  blocking `buildFontCache()` call returns and is released afterward; controller
  teardown cannot race that engine. Failure or an unwritable cache falls back
  to normal text-renderer initialization without retrying for every item.
  Release diagnostics record Started and Ready/NotWritten/Failed, with only a
  sanitized exception class. This does not establish a measured startup gain.
- Android mpv uses the project-owned controller and SurfaceView bridge described
  in the [Android mpv contract](android-playback.md#android-mpv-backend). Its source/native input and package/runtime
  gates are owned by the
  [Android native dependency runbook](../operations/android-native-dependencies.md).
- Android LibVLC's MediaCodec-bound projection and dav1d resource policy are
  owned by [Android playback](android-playback.md#android-mobile). A projected
  bound is a conservative source-copy safety input, not measured software-decoder
  capacity or visual-output acceptance. The planner owns compatibility before
  prepare; Auto/Original remain uncapped quality policies even when a decoder
  bound rejects a source.

## Player Control And State

- Give the UI project-owned player contracts. `PlayerController` exposes
  `StateFlow<PlaybackState>`, `prepare(plan)`, commands, tracks and style.
  Keep the nullable `platformPlayer` escape hatch for native surfaces.
- `prepare(plan)` installs paused. `play()` records intent, honored after
  initial DirectPlay Audio mapping subject to native exceptions. `pause()`
  clears intent. Subtitle activation never holds startup.
- `PlaybackState` reports Idle, Loading, Playing, Paused, Buffering, Failed
  and Completed with current/duration/buffered positions and activation facts.
  `PlaybackError` is optional and only present for Failed.
  `audioUnavailable` is nonfatal video-only continuation.
  `healthStatusOverride` applies only while public status is Buffering.
  Null uses public status. UI, reporting, failure and terminal handling
  always use public status.
- An accepted seek requiring a replacement server stream immediately pauses
  old playback and displays Loading at the requested absolute position. Both
  shells retain Play/Pause intent separately from this internal pause; a newer
  Pause wins over automatic resume. Native progress and outgoing Stopped reports
  retain the actual played position, and the hold suspends health evaluation.
  Before outgoing reporting Stop, a newer seek can cancel planning and return
  to the old stream window. After Stop admission, the installer completes while
  retaining only the newest requested target; intermediate playback stays paused
  until that target is handled against the installed plan. Fatal failure remains
  visible with the requested target retained. Stop, close and owner replacement
  revoke the hold. Shared controls, desktop shortcuts, Kids controls and TV
  transport labels use the retained intent while loading, so Pause remains
  available. A failed local subtitle lookup, immediate subtitle Off or accepted
  backend switch settles the abandoned seek only while the installed owner is
  still healthy; otherwise the requested target remains available for Retry.
  Terminal reporting captures the actual outgoing position before asynchronous
  diagnostics. Server preparation and native seek arrival can still take time.
- Lifecycle outcomes are shared: explicit Pause revokes automatic resume;
  Stop/close settles reporting and releases ownership; retired callbacks cannot
  restart playback. Android Activity Stop, iOS background/PiP admission, and
  tvOS scene background reach those outcomes through their native lifecycle
  owners. Desktop window deactivation retains playback for multitasking and is
  not a mobile background-close event. iOS keeps the screen awake for the
  player-screen lifetime because auto-lock previously interrupted playback;
  desktop holds display sleep only during Playing/Buffering. Revisit the iOS
  exception only with paused/playing/background/PiP device evidence that avoids
  that failure; host compilation does not qualify a replacement policy.
- AVPlayer derives buffered position from the loaded range covering its native
  playhead. Ready-item state preserves explicit pause intent and native Playing
  ahead of predictive buffer flags or stale stall notifications. Waiting,
  unresolved seeks/audio activation, and genuine zero-rate stall recovery under
  play intent remain Buffering. Seek lifecycle and deadlines are owned by
  [iOS recovery](apple-playback.md#ios-recovery).
- VLCKit publishes `bufferedPositionMs` equal to its published position, so
  buffer-ahead is unavailable, not a measured empty buffer. Its Buffering
  combines native buffering progress under play intent with the transport hold
  owned by [iOS recovery](apple-playback.md#ios-recovery). Once target arrival
  and clock advancement settle transport, UI and health use ordinary native
  status and the timeline follows native time while best-effort picture
  readiness may remain pending. Native buffering still takes precedence.
- Direct-play planning uses `/Videos/{itemId}/stream?static=true` with
  `mediaSourceId` and `deviceId` query parameters. Auth tokens stay out of
  stream URLs for header-capable players. Android and desktop mpv use the
  modern token-only Authorization line and strip auth query parameters before
  loading media or same-server external subtitles; guarded VLC-family URLs use
  the modern `ApiKey` query spelling because those transports cannot inject the
  header.
- Playback planning and track/subtitle URL paths use the shared playback URL
  helpers for direct-play stream URL construction and server-relative URL
  resolution. Do not reconstruct a server base URL by parsing an already-built
  stream URL.
- PlaybackInfo uses the concrete backend's capability snapshot. The
  [policy guide](playback-policy.md#3-wire-and-persistence-boundaries) owns bitrate
  encoding, the Jellyfin 10.11 8/40 Mbps defaults, per-codec channel ceilings,
  source-copy preflight and server authority. [Apple playback](apple-playback.md#ios)
  owns its launch HDR snapshot and distinct AVPlayer/VLCKit conditions;
  [subtitle delivery](subtitles.md#selection-and-delivery) owns text/bitmap policy.
  Capability provenance is diagnostic evidence, never a DTO field or output proof.

## Playback health and guidance

`PlaybackHealthEvaluator` interprets native facts. Slow startup starts at
10 seconds and clears at first `Playing`, with a separate message-only
budget. VLCKit transport `Playing` can end startup accounting after a target
clock advance while picture readiness remains pending. Post-start guidance
uses one shared slot for the first admitted signal:

- One buffering interval of at least 5 seconds.
- 10 seconds of buffering in a rolling 60-second window.
- Three post-start `Playing`→`Buffering` stalls in 60 seconds.
- Sustained dropped frames at 2 fps or more for 20 seconds within 60 seconds.

Dropped-frame evidence accumulates qualifying measured duration, never report
count or wall-clock polling. Each occurrence spans
`[arrival - intervalMs, arrival]`; its average rate must be at least 2 fps while
Playing, and its whole span must postdate reset and the two-second exclusion
after seek, prepare, re-plan, resume or backend replacement. Reject stale batches
and spans crossing those boundaries; clip accepted spans only to the rolling
60-second window. Clear evidence on leaving Playing, a new session, retry,
replan, queue change or controller replacement. This prevents Media3's 50-frame
batches from counting
like LibVLC's roughly one-second polls or attributing pre-seek drops to later
playback.

`PlaybackHealthSessionCoordinator` owns generation-scoped timer evaluation.
Failure, completion, Stop, item switch and disposal cancel its jobs.
Reject stale callbacks. [Installation admission](#installation-admission)
defines when Compose suspends evaluation and cancels all three timers.
Matching prepare identity, positive output and Started/Presented transitions
remain admissible, spend no warning/signal slots and may have no replay.

Settlement restarts rolling buffering, stall, dropped-frame and no-output
waiting evidence before lifting suspension. It preserves previously spent
signal/guidance slots, Auto recovery budgets and current-prepare positive facts.
Health receives the current owned, prepared controller's state only when the
installing launch still owns it. An ended session stays ended. Without a
qualified snapshot, the next prepare admission or observed state can rearm
timers. Slow-startup timing still counts from launch: an unstarted session may
show that message immediately after settlement, without automatic recovery.

A typed TimedOut delivered during suspension is discarded before its transition
or no-output slot is spent. A fact delivered afterward still follows existing
prepare/transition identity checks, including a retained transition whose
fact was produced while busy. Native observation timestamps do not share the
coordinator's clock and are not compared to an installation cutoff. The current
VLCKit producer lacks reliable first-output capability, so it cannot enter this
health signal path; a future reliable producer needs an explicit clock or
identity contract before promising stronger stale-fact rejection.

First-video-output is evaluated only when video is expected, playback is actively Playing or
progressing, a reliable current-prepare observation has been armed, and the
session is outside seek/replan/resume/surface/backend/background/PiP-transition
exclusions. A positive Media3 first-frame fact, mpv software-frame publication,
VLC displayed-picture counter, or AVPlayer ready-for-display bridge is
sufficient; mpv OpenGL, Vout, and surface
attachment is not. The deadline begins at active playback, not request launch.
The ViewModel reads both capability sets from the same installed concrete
controller on each evaluation. It reports no measurement capabilities while
pending or between release and replacement. Capability is checked when the
deadline is armed and again when it fires; capability loss or an unsupported
backend cancels the signal rather than manufacturing a no-video recovery.

The no-video-output deadline additionally requires an **advancing playback
clock**: a clock progressing with no displayed picture is the black-video
symptom, while a frozen clock is ordinary slow startup and is already reported as
`SlowStartup`. The position at deadline arm is compared against the position at
fire; if it has not moved, no signal is emitted. The threshold is
backend-qualified — 20 seconds for VLC-family backends, 5 seconds elsewhere —
because LibVLC reports `Playing` well before its first displayed picture. The
diagnostic threshold class records the bound that actually applied. These
qualifications prevent a slow or frozen startup from triggering a false
`NoVideoOutput` compatibility replan.

App-owned seek and play/pause commands **restart the evidence window**:
accumulated buffering intervals, stall events, and dropped-frame spans are cleared
so evidence gathered under previous conditions cannot reach a threshold.
Restarting during an active buffering episode reopens the interval at the boundary — the retained status is
unchanged, so the ongoing wait remains measurable. Once-per-session emission
latches survive a restart, so a signal kind reports at most once in an item
session. Auto's compatibility and quality budgets also survive and remain
one-per-item-session.

VLCKit PiP supplies separate snapshots for accepted seeks and owner-admitted
play/pause commands. Play publishes before the verb when it starts a playback
attempt, including from Failed or Completed with retained play intent; Pause
publishes when it clears play intent. These command facts do not prove native
acceptance or output. Repeated Play while intent is true and status is Playing
or Buffering, and Pause while intent is false, publish nothing. Another Play
before VLC leaves Stopped can qualify again, matching ordinary app Play.

Before evaluating a status sample or deadline, the coordinator independently
acknowledges each snapshot with a matching prepare epoch and increasing
sequence, then restarts evidence once if either is new. Pending commands may
coalesce; the existing two-second exclusion begins at consumption. Reading the
same snapshot again does not extend it. An app-owned restart also acknowledges
both pending facts. Session start resets both watermarks; within that session,
only an actual new prepare or controller admission resets them. Native teardown
clears published snapshots without resetting their lifetime sequence counters.

This restart contract covers VLCKit PiP. AVPlayer native PiP play/pause/skip and
Apple audio interruption/route-loss intent changes remain unassessed here.
Snapshot admission, rejection and consumption are not separately logged.

The bounded health summary records diagnostic suppression reasons for would-be
warnings, because gates that emit no signal are invisible to signal-scoped
logging.

The shared health evaluator supplies evidence and
`AutoPlaybackRecoveryCoordinator` supplies the bounded decision. The policy,
including every Original trigger and prompt action, is owned by
[quality policy](playback-policy.md#quality-semantics). PiP
suppresses interactive recovery until it is safe to show the consequence.

## Runtime request fallback

- Runtime player failures may retry PlaybackInfo with stricter request policy
  before surfacing a fatal error. `AutoPlaybackRecoveryCoordinator` owns one
  policy-gated compatibility attempt for eligible decoder, unsupported-media,
  or no-output evidence on a direct-play/direct-stream plan. It disables direct
  play, direct stream and video stream copy together, retaining the audio-copy
  policy. Original prompts instead of automatically replanning; transcode and
  offline plans cannot enter this compatibility path. The current quality and
  recovery policy is owned by
  [Error and audio recovery](#error-and-audio-recovery). Fallback requests
  preserve the incoming backend and its capability data. PlaybackInfo request
  failures propagate for every backend and quality mode, including uncapped
  AVPlayer Auto. A failed request never installs an unverified local direct-play
  plan or initiates the source-capability forced-transcode retry. Successful
  responses still undergo source-copy preflight and its policy-bounded recovery.

## Audio activation and native mapping

- Source audio choices, initial codec lookup and response-derived embedded Audio
  descriptors require actual nonnegative indexes occurring once across all
  case-insensitive Audio streams, including external entries. Missing, negative
  and repeated identities are omitted. Choice ordinals remain relative to all
  Audio; native descriptor ordinals and cohort sizes remain relative to embedded
  Audio before omissions. External entries can disqualify a duplicate identity
  without adding an embedded slot. Both descriptor overloads retain the same
  identities and positions; a false DirectPlay-switch admissibility stamp does
  not remove an eligible descriptor for the server-approved initial track.
  A nonnegative response-selected audio index remains authoritative even without
  a descriptor or Audio metadata, including sparse DirectStream/Transcode
  responses. An unmappable DirectPlay target uses the existing bounded Audio
  recovery, which may convert delivery or fail on a constrained server; an absent
  target creates no synthetic recovery obligation. Download drafts and offline
  descriptors retain their separate rules.
- Requested and installed audio are separate. Detail/Series accept a remembered
  default only when its Audio index is offered by the current source; otherwise
  they use preferred language, Jellyfin default, then first track. This does not
  change remembered records or memory-tier precedence. Their track state records
  explicit audio provenance at the UI boundary: an untouched resolved default
  routes `null`, while touch or D-pad selection routes the chosen non-null
  stream index even when it equals the displayed default. The state is keyed by
  item plus media source, and a source replacement or invalid selection clears
  that explicit provenance. A fresh launch resolves valid explicit route value,
  remembered explicit value, preferred language, Jellyfin default, then first
  track. A [queue match](subtitles.md) keeps the outgoing track's selection
  mode. Backend switches may substitute automatic audio and must preserve a
  user's explicit choice. Durable writes contain only an explicit route value, remembered
  explicit value, or an in-player audio action; response/native substitution is
  never persisted. The latest explicit/default request still drives PlaybackInfo
  and process-local memory, while picker selection and debug metadata use only a
  response-selected DirectStream/Transcode track or an exact native DirectPlay
  activation. A pending DirectPlay switch leaves the previous installed row
  selected. A response that authoritatively selects another audio stream
  replaces both requested memory and installed truth. Same-target Kids
  Retry/Replay can retain playback independently of explicit intent under the
  [recovery contract](#error-and-audio-recovery).
- Native embedded mapping filters to the correct type and embedded/external
  class, prefers exact stable source identity, then tries the filtered ordinal
  in deterministic native order and validates available metadata. Conflicting
  ordinal metadata may fall back only to one unique codec/language/label match;
  zero matches are not found and multiple matches are ambiguous. Neither result
  permits a closest-language or closest-title guess. Media3 sorts fully numeric
  colon-delimited ids numerically and excludes JellyScope sidecars/external
  groups. Those extractor IDs are ordering hints, not Jellyfin stream indexes;
  Media3 resolves audio and subtitles by ordinal with metadata validation, then
  unique metadata fallback. AVPlayer uses ready media-selection-group order and
  confirms the exact option identity; mpv prefers `ff-index` and sets `aid`/`sid` to the resolved
  `track-list/N/id`, never `ordinal + 1`. Subtitle codec comparison uses the
  canonical alias families. Audio comparison lowercases and trims, strips an
  `audio/` MIME prefix, then maps `eac3-joc`/`ec-3`/`ec+3` to `eac3`, `ac-3` to
  `ac3`, `dca`/`vnd.dts` to `dts`, `vnd.dts.hd` to `dtshd`,
  `mp4a.40.*`/`mp4a-latm` to `aac`, and `mpeg` to `mp3`; `dts`, `dtshd`, and
  `truehd` remain distinct. Before this comparison, Media3 maps raw audio's
  PCM encoding to its exact qualified `pcm_*` name, preserving `codecs` or the
  MIME fallback for other formats and unknown encodings. Unsupported Media3 text groups retain ordinal slots
  and are rejected only after exact resolution; **Media3** audio preserves
  supported-only ordering. Mapping outcomes carry a fixed, allowlisted reason for
  release-safe diagnostics. Native elementary-stream selection is **not proof of
  decoding**: the libvlc-family and mpv backends accept a `set*Track` and read the
  index back for any stream present in the container, whether or not they own a
  decoder for it, so they have no decode-capability signal at selection time.
  Desktop LibVLC Audio uses the original response cohort size or complete saved
  offline Audio count for its positional shortcut. DirectPlay and Offline with
  an equal native count keep the original ordinal without waiting for Playing;
  a known count mismatch in either direction permits only a unique comparable
  label match. Unknown cohorts retain descriptor-list count shortcuts and the
  shared resolver.
  One matching sole planned track with an effective source count of one may
  confirm after current-generation Playing when VLC exposes at most one track,
  without a setter or readback; a known cohort also requires DirectPlay or Offline.
  Other Audio confirmation requires exact native selector readback.
  Offline Audio count mismatch never uses positional fallback, even for complete valid
  downloads. Outside the true-singleton exception above, lack of a unique
  comparable label makes bounded attempts end in Audio Unavailable with no
  automatic session recovery; an already-playing backend can continue its
  default audio. Saved labels prefer display titles while VLC
  supplies its own track names, so label matching cannot be relied on. Unavailable
  does not force a stop or guarantee a visible error.
  Desktop embedded subtitles retain a separate shortcut: DirectPlay in the
  current native Playing generation with an equal known response cohort may use
  the original ordinal without comparable labels. Their unchanged shared fallback
  can also accept an ordinal when no available metadata conflicts. A successful
  subtitle setter alone is not activation; Active requires exact native readback.
- DirectPlay audio switches use the negotiated effective policy, stamped by
  `admitsDirectPlayAudioSwitch` on response-derived descriptors. A known codec
  must occur in a matching container profile after effective codec filtering;
  comma-separated container names match by token. Known positive channel counts
  must fit the effective ceiling, using the exact codec spelling first and the
  strictest family-alias ceiling otherwise. A rejected descriptor becomes
  `Unavailable` without a native attempt and takes the existing
  [single DirectPlay-disabled recovery](#error-and-audio-recovery).
  Unknown codec metadata and missing or non-positive channel counts retain
  compatibility in every audio mode; absent policy/profiles also remain
  admissible, and unknown containers do not narrow profiles. This deliberate
  unknown-metadata behavior does not prove native downmix or mirror required
  server channel conditions. `allowAudioStreamCopy=false` alone adds no local
  rejection: compatible AAC/MP3 stereo tracks can still switch natively in
  Stereo PCM mode. The server-approved initial track remains exempt.
  Recovery may end in terminal `UnsupportedMedia` if transcoding is denied or
  the response remains DirectPlay. For example, AVPlayer's six-channel ceiling
  now sends known 7.1 switches through recovery; it cannot guarantee playback
  on a server that disallows the required conversion.
- Initial and in-player-switched DirectPlay audio publishes `Pending`. Its single non-extending
  three-second deadline begins only after Ready or a non-empty native track
  list, not during network preparation. Android LibVLC is the startup exception:
  it may begin playback while initial audio remains Pending because elementary
  stream discovery requires playback. Exact activation publishes `Active`.
  `Unavailable` triggers one independent re-plan at the captured position with
  DirectPlay disabled, preserving play/pause and ordered Stop then Start
  reporting. A DirectPlay response is rejected for that recovery, stale targets
  are ignored, and decoder/subtitle fallback budgets are unchanged. DirectStream
  and Transcode publish their response-selected audio as Active without native
  mapping.

A seek replacement's target, outgoing Stop position and queued target clear
independently. Cancelling a proposal cannot undo an admitted reporting Stop.

## Progress Reporting

- Use `PlaybackProgressReporter` for Jellyfin start, periodic progress,
  pause, seek, stop, completion and failure.
- A per-owner `PlaybackReportingCoordinator` owns Start/pending state and
  ready-state retry, pause/unpause edges, periodic sampling, progress/Stop
  eligibility, stale Start rejection, duplicate Stop suppression, and final
  disposal for both `PlayerViewModel` and the tvOS playback presenter. Compose
  supplies its stable shared playback-state projection across controller
  replacement; the coordinator never retains a replaceable controller flow.
  tvOS creates reporting only after concrete installation and observes that
  controller flow. Both shells retain completion, queue, navigation and
  native command authority. The coordinator distinguishes installed, starting, started, Stop-admitted and
  disposed phases. Stop admission precedes synchronous enqueue; the independent
  receipt attaches afterward and remains awaitable after disposal. Reentrant
  calls before attachment see admission without a receipt. Pending Start still
  admits progress, and stale Start completion cannot reopen a stopped session.
- `PlaybackReportingQueue` owns ordered ingress and local settlement, plus a
  separate ordered remote drain. Offline Start/Progress/Stopped acknowledge the
  durable local write without waiting for optional Jellyfin reporting. Online
  reports retain the existing primary-reporter result semantics. Each guarded
  remote call rechecks the
  current matching account, and local rejection never forwards a remote report.
- Start must succeed at the applicable local or primary-reporter boundary before that
  route accepts Progress or Stopped. A failed Start may retry on a later ready
  sample. Periodic TimeUpdate coalesces within a session/control segment; Start,
  Pause, Unpause and Stop preserve their order and the captured Stop position.
  The front drain settles an old Offline Stop before forwarding a new Online
  Start. Idempotent Close rejects new ingress, finishes accepted local work,
  then closes the remote drain after its forwarded work; owner cancellation
  cannot strand the final Stop.
- Offline Stop publishes an app-scoped settlement only after local persistence
  succeeds. Online Stop retains settlement after a successful or terminally failed
  primary-report attempt. The replayable settlement registry is
  keyed by `(serverId, userId, itemId)` and assigns its own app-global sequence
  (never a player-local reporting generation). Shared detail screens consume it
  through `ObservePlaybackStopSettlementUseCase` and silently refresh relevant
  data with sequence-deduped, trailing-edge coalescing; Series re-evaluates
  retained settlements as its displayed episode IDs arrive.
- Progress reporting posts JSON to `/Sessions/Playing`,
  `/Sessions/Playing/Progress`, and `/Sessions/Playing/Stopped` through the
  shared `JellyfinApi`; Jellyfin timestamps use 10,000,000 ticks per second, so
  positions use the shared `ticks / 10_000 = milliseconds` conversion.
- Playback progress `PlayMethod` comes from the active `PlaybackPlan` stream
  mode: online DirectPlay, DirectStream, and Transcode retain their matching
  values; the optional matching-account Offline side effect reports DirectPlay
  because Jellyfin knows the original item, not JellyScope's private artifact.
  PlaybackInfo `PlaySessionId` is used when the server returns one.
- Online playback restores Jellyfin progress. Explicit offline playback restores
  and updates the local download record under the contract in
  [Downloads And Offline](downloads.md#downloads-and-offline); it does not treat server
  progress as authoritative for that local session.
- Offline reporting to a matching currently online account is best effort only.
  There is no offline reporting outbox, durable delayed-sync queue, remote
  acknowledgement guarantee, server overlay, cross-device conflict resolution,
  or eventual-delivery guarantee.

## Error and audio recovery

<a id="why"></a>

### Check recovery admission

- Compose closes recovery at the first Stop request, even when native Stop
  waits for installation, and at disposal. Clear retained PiP work. Drop a
  Failed sample first handled while closed before Error or suspended diagnostic
  capture. Reopening does not replay it. This gate uses delivery-time
  ownership, with generation/controller checks on delayed captures.
- Only accepted Play, Retry, Kids selection/Replay, manual queue selection
  or Still Watching confirmation reopens recovery. Reject starts while disposed,
  installing, install-locked or pending Stop. Software Continue uses Play and
  keeps the prompt if refused. Invalid choices, automatic Next, Pause and
  seek-only Previous leave admission unchanged. Obsolete-replan Stop may leave
  the route and projection in place with recovery closed. Direct settings,
  track, backend and transcode-seek replans can prepare in that state.
- Compose automatic and session recovery require settled queue identity.
  During installation, drop automatic triggers before decisions, budgets,
  quality, notices or the PiP slot change. Health facts or diagnostics may
  already be recorded. Initial switch preflight keeps its recovery arbitration.
  A replan refused during installation leaves switch authority intact.
- After awaited session recovery, drop a Failed result before publishing
  terminal outcome, Error, Stop or last status if recovery closed, queue
  identity became unsettled or launch/selection generation changed. Earlier
  metadata, health and diagnostic work can already have run.
- Android alternate-backend fallback rechecks launch/item, queue and
  Stop/disposal after installation, before replanning, Applied diagnostics or
  recovered guidance. A waiter that has yet to acquire or declines the lock
  leaves ownership intact. The fallback may replace its own controller and
  cancel its collector. Check the captured launch after that replacement.

### Installation admission

Reject overlapping mutation even for the same launch. Jobs, install mutex,
deferred Stop, switch state, queued receipts and health suspension have
independent lifetimes. A current launch waits for the installer and rechecks
item and generation before proceeding. Compose suspends health during timing
restore, construction, switch commit and replacement, including final planning
under install ownership. Initial preflight stays outside. tvOS suspends for
replacement-seek holds and switch commit. An ordinary tvOS replan record alone
does not suspend health.

### Apply activation checks before failure recovery

`PlaybackSessionRecoveryPolicy` takes immutable item/generation state. A missing
or wrong-item plan and Offline exit before any activation, server replan or
backend fallback. For an admitted plan, use this order:

1. Recover an exact current DirectPlay Audio `Unavailable` target once per
   target. A missing embedded descriptor for selected external Audio or
   ambiguous response identity is a mapping gap, with no codec verdict. The
   request disables DirectPlay, preserves current quality and position, and
   rejects a DirectPlay response.
2. Recover once per exact Subtitle request when `Unavailable` matches both
   plan and planned-delivery targets. Respect `allowEncodeFallback`.
   [Local activation identity](subtitles.md#local-activation-identity) defines
   the target and backend acceptance. Apply the subtitle outcomes below.
3. For a later Failed on the exact installed Audio target, return
   `Deferred` while its launched job/request generation owns the replan
   slot. This prevents competing network/automatic recovery and Original
   prompts without spending a budget. An unresolved target alone grants no
   pending authority. On silent exit, release the slot and reconsider the
   still-current Failed once if no replacement owns it. Other triggers and
   callback ownership keep their own rules.
4. Send typed decoder/unsupported failure through
   [quality policy](playback-policy.md#quality-semantics). Online `Network` gets
   one position-preserving default-policy replan, retaining selected quality
   without spending compatibility credit. A repeated failure is fatal, and a
   still-down server can fail that replan during planning. Terminal
   `NoAction` is distinct from `Deferred`.

Reset the independent Audio, Subtitle and network facts on new item,
playback-session start or explicit Retry. Keep them across same-session plan
replacement. Carry a typed `PlaybackClientTrigger` on every replan. Compose and
tvOS execute decisions and own commands, notices, diagnostics and cancellation.

### Distinguish prepare failure from a later Failed

- During Compose synchronous startup `prepare()` or same-plan native
  `retry()`, a launch-owned marker defers Failed recovery. Non-Failed state,
  health and [reporting](#progress-reporting) continue. Clear the marker in `finally` and recheck
  caller authority. Reentrant Stop can abandon startup before install or Play.
  Startup captures its request token after its plan becomes authoritative.
- A still-current synchronous Failed revokes installed authority and restarts
  the state collector, creating one if needed. Queue identity may already be
  settled despite the null installed plan.
- A replan or accepted backend switch can publish Failed after prepare from a
  later command. After releasing the lease, run planned activation first.
  Refresh observation for unhandled Failed only while request/switch, actual
  controller, prepared-plan identity and admission remain current. Keep
  prepared authority in this case.
- If a switch rejects preparation after transferring its replacement, keep
  the replacement controller with null installed authority. After software
  switch outcome reporting, refresh unhandled Failed only with current
  switch/reporting ownership, replacement logical item/source and concrete
  controller. Retained outgoing, aborted, stale, already handled and
  already-published Error paths need no refresh.

### Hand off a newly prepared activation target

- Compose takes one current controller snapshot and overlays eligible missing
  Audio mapping and unavailable Subtitle together. Startup and post-replan can
  supply both. Explicit switch validation excludes planned-unavailable
  Subtitle, so its handoff supplies installed Audio. Require captured
  controller and prepared identity, current caller and released install
  ownership including the unlocked mutex.
- tvOS combines missing DirectPlay Audio and eligible planned-unavailable
  Subtitle at startup, post-replan and same-plan Retry. Require exact installed
  plan, controller, item, selected source and open startup/recovery admission
  before spending an allowance. Use installed start position at startup and
  replan, and the bounded pre-retry snapshot for Retry unless a current owner
  and changed prepare epoch qualify the retained Retry target. Native arrival
  still needs its own evidence.
- Startup and accepted same-item Error Retry reconsider current non-Failed
  unavailability alongside planned gaps after binding the returned epoch and
  arming health. Retry uses logical activation facts even with a null captured
  installed identity. Leave matching native selections to the adapter.
  Immediate handoffs apply one decision without replaying the whole handler
  or serializing later collector recovery. Compose leaves
  terminal RetryScheduled capture to the collector, which may observe the
  already-spent fact later.
- Ordinary Error Retry also treats a present switch-inadmissible Audio
  descriptor as a gap only for an exact executed, unresolved fallback. Exact
  current native Audio confirmation resolves it, even when the installed
  index is unchanged or the collector has yet to run. Sample confirmation
  before native retry can replace it with Pending. A server-approved initial
  track without that record stays exempt. Startup and post-install admission
  retain their own rules.

### Apply or retire a track recovery

- Initial DirectPlay Audio mapping gates startup subject to the
  [native mapping exceptions](#audio-activation-and-native-mapping). A
  nonfatal `audioUnavailable` keeps video playing, shows a transient
  explanation and retains the audio-off glyph until recovery.
- Both shells recover a failed installed Jellyfin Subtitle at the same
  position once. Disable the selection and show the six-second token-keyed
  passive notice “Local subtitles unavailable; switching to server-rendered subtitles.”
  Request ForceEncode for that normalized format only with DirectPlay and
  DirectStream disabled. Accept Encode only for the exact failed index.
  Otherwise keep video and leave subtitles unavailable. New selection, item or
  Stop/Close cancels stale work. Local-file activation failure instead disables
  the asset, shows its unavailable notice and keeps video. Neither path takes
  focus, adds a scrim, appears in PiP or becomes fatal.
- On tvOS an installed local asset failure or deletion can wait behind a
  current user proposal or exact Audio recovery without inheriting pending
  choices. Repair with installed choices, persist Off and show the unavailable
  notice. On repair failure republish native state. Completion during repair
  can project Loading. A newly requested unreadable asset follows owned
  proposal admission, including exceptional reads with sanitized diagnostics.
  Cancellation/staleness drops its outcome. Local files never request
  ForceEncode. Native ordering and output still require qualification.
- On tvOS reject any subsequent DirectPlay replan while the unresolved Audio
  target remains recorded, even after its fallback fails. A new item,
  explicit Audio selection, non-DirectPlay installation or exact native
  confirmation on the recorded current-plan item retires it. An immediate
  native change settles only the recovery it retires. Exact current-plan Audio
  confirmation also clears its matching displacement record. Keep unrelated
  Audio and Subtitle recovery records.
- tvOS captures each fallback's target. Changed target/item, exact resolution
  (including before collector delivery) or closed/start admission rejects its
  late error, DirectPlay response or replacement before and after reporting
  Stop. If resolution or supersession drops a replacement after Stop, the
  old stream may continue from its captured resume position without progress,
  pause/unpause or final disposal Stop reports. A plan-epoch change or an
  immediate native change cancelling a proposal can leave the same boundary.
  Reporting resumes only on install, explicit Retry or item change.
- Apply the [proposal contract](playback-policy.md#quality-semantics) to
  quality, Audio, Subtitle, local-subtitle and replacement-seek choices.
  tvOS keeps installed presentation during planning, inherits unresolved
  recovery displacement across superseding proposals, and preserves fatal
  Retry after native prepare failure, a recovery-displacing planner failure or
  a planner/local-read failure after outgoing reporting Stop. A healthy
  non-displacing rejection keeps installed intent and shows a typed passive
  notice. AVPlayer can remain Audio-gated beneath the failure presentation.

### Retry the current playback

- All adapters capture absolute current position (nonnegative, bounded by a
  known positive duration), speed and subtitle style before same-session
  `retry()`. Restore admitted Audio and local Subtitle intent, including Off.
  Restore an embedded Subtitle selection only for its complete activation
  target. Retain a remote subtitle asset only when the complete activation
  target is unchanged and its kind is `LocalSubtitleKind.ExternalText`.
  Preserve server delivery and offline sidecar ownership. Native restart and
  play/pause order remain adapter-owned.
  Automatic network replan uses its own path.
- Compose settled, matching-item Retry uses native retry. Recheck logical
  plan, selection generation and replan request before health binding and
  again before activation. If prepared authority is missing, restore it
  only from the actual controller `retainedPlan` after a changed non-null
  epoch, non-Failed snapshot and a matching item and source. Require a
  nonblank source. Advance
  the captured expected identity and refresh immediately so seekability,
  backend and quality changes use the prepared plan. Recheck ownership before
  fallback. Keep existing non-null authority. ViewModel diagnostic/speed/style
  copies, absent or unchanged epochs, unknown retained plans, failures and
  mismatches cannot restore authority. Admitted prepare establishes neither
  readiness nor output. A silent native Retry can rehandle the old Failed
  with fresh budgets.
- tvOS same-plan Retry cancels pending replans and pre-planning local reads
  before resetting allowances and reporting. Uncommitted choices stay
  unsaved. Retry starts a new reporting session and carries captured pause
  intent through Audio and Subtitle replacements. Newer explicit commands win.
  Close/Back exits. Remote Play/Pause can still act beneath Failed.
- Android LibVLC applies retained timing offsets once at current-generation
  native Playing, when the input thread exists. A paused Retry waits.
  Disable timing commands during prepare or pending restore and keep writes
  off the outgoing player. Failed application clears only that displayed
  channel. Replacement, Stop, release and failure invalidate the restore.
- VLCKit Retry captures position before native prepare temporarily publishes
  Paused at zero. Compose immediate fallback uses the admitted retained
  target or that captured position and follows ViewModel play intent, ignoring
  the transitional pause. A newer ViewModel revision wins. A prior native-only
  PiP/interruption/route-loss pause is not carried into that replacement.
  See [reporting settlement](#report-vlckit-retry) for Stopped position.

### Retry or change an unsettled queue item

- Compose gives Kids its own Retry selector first. Ordinary Retry refuses an
  active unsettled launch, even a cancelled child still winding down after
  Error or a repeated full Retry. Refuse before reopening recovery or changing
  Loading, generations, budgets or the player. Disposal, Stop and installation
  retain their guards.
- Once that job ends, unsettled identity requires full startup even if the
  retained item matches. Full Retry replaces the launch job and remains
  cancellable by Stop, disposal and newer launches. Failure before the
  stabilizing install retains typed Error and unsettled identity. Failure
  after settlement can recover with a null installed plan.
- Record the raw online start request (item, source, Audio, Subtitle and
  position) before resolution. Full Retry snapshots it after admission.
  Queue handoffs, including selection of the current row, record omitted
  source/track choices and zero. Returning to the original item uses that new
  request. Resolve omitted or invalid inputs from fresh detail and
  source-qualified choices under [selection and delivery](subtitles.md#selection-and-delivery).
  Offline full Retry keeps artifact-track retention.
- Kids online Retry/Replay uses a separate attempt-local hint from current
  choices. Use it only on the same resolved source after fresh track or
  local-asset validation. The hint steers playback, adds no explicit Audio
  constraint and never persists. A Retry/Replay subtitle fallback can win
  for playback even when refreshed metadata now validates the raw explicit
  choice. Only the validated explicit choice is saved. Missing local files
  cannot make fallback Off explicit. A changed source discards the hint and
  resolves explicit, stored and default choices by membership. Equal indices
  alone establish no cross-version identity. Keep source selection, played
  position proof, Replay zero and offline restart with their owners.
- Block in-item commands at the [queue identity boundary](player-interactions.md#hold-to-seek-tv-d-padmedia-keys-desktop-keyboard)
  before switch invalidation, selection/proposal, health, progress, native,
  reporting or persistence work. This covers Audio, Subtitle including Off,
  local asset, both offset adjust/reset commands, quality and seeks. Recheck
  identity and installation after local asset reads. Entry refusal and job
  cancellation protect the outgoing context. Pickers and notice dismissal
  remain available. Failed launch keeps the gate until a stabilizing launch
  installs. Installing a retained plan or cleaning up a job cannot settle it.
- Recheck cancellation and launch authority before publishing detail/planning
  failure and offline record, context, backend or install results. An obsolete
  install failure after deferred Stop preserves the projection. Current
  failures retain errors and diagnostics. These checks qualify the named
  boundaries.

### Publish a fatal result

- Compose and tvOS startup/replan classifiers use the immediate cause of
  `SourceVideoCopyUnsupported`. No cause, `SourceVideoCopyRejected` or
  `NoSupportedStream` maps to deterministic Unsupported Media. Compose
  uses `retryable = false` and Close. A forced-transcode
  `RemoteRequestFailed` with `isNetworkFailure = true` remains retryable
  Network. Bare copy rejection/no-supported-stream and other unknown or
  non-planning causes remain Unknown. Update both classifier helpers. tvOS
  preserves the typed result in its Audio-fallback catch, where Compose's
  Audio-fallback catch differs. tvOS UnsupportedMedia retains Retry.
- Compose typed `PlayerUiState.Error` keeps the first cause and Retry
  eligibility across later failures and Content projections. Full Retry
  can retain that native cause and eligibility if it fails before prepare. Retry, accepted queue change or explicit Loading
  can reopen it. Non-forced replan clears at guarded install only. Reused
  startup clears at the final owned prepare after timing restoration.
  Forced-play recovery uses early Loading. Stop/ownership loss after reset
  leaves Loading until the next native update without restoring old Error.
- During restoration Compose can show Error with Retry refused and Close
  deferred to Stop. Native observation, reporting and recovery continue.
  Error keeps display-mode reset on TV, pins Kids playback and hides Up Next;
  final completion can still close. Software recovery can overlay Error
  and refuse Retry. Content projections are built before reduction.
- tvOS Failed keeps its first cause, including a missing native cause,
  while native fields update. Accepted start/item or recovery Loading
  clears it. An owned installation can clear a failure received during
  planning. Failure presentation alone issues no native Stop.

### Report VLCKit Retry

Both shells retain pre-retry position and intended play/pause for one
reporting installation and its prior prepare epoch. Forward the installed
controller epoch on admitted samples. Buffering/Playing at a new known
epoch or explicit seek/play/pause settles the handoff. Null or unchanged
epochs leave it in place. Transitional Paused emits no Pause edge when Play
was intended. Failed and Completed retain the target until Stop,
`stopNow` or disposal reports and consumes it. Installation resets it.
Ordinary Start/Pause and post-replan zero are valid outside the handoff.
The corrected Stopped position establishes no native seek arrival.

## 4. Runtime evidence and recovery ownership

Serialize potentially blocking native reads with native transitions off
Main. Publish cached state, reject retired media/generations and reduce hot
clocks at the source without delaying lifecycle, seek confirmation, reporting
or recovery.

- State and diagnostics are `StateFlow` snapshots. Optional owner-lane
  `retainedPlan` can include controller position, speed, style and subtitle
  target copies. Stop/release leave it intact. Read it immediately after an
  owned Retry with changed non-null epoch. Unknown adapters default to no
  snapshot.
- Dropped frames and first output are prepare-scoped event flows. VLCKit
  prepare/resume/seek facts also carry a transition sequence, so Started,
  Presented and TimedOut settle only the exact transition.
- Owner-lane latest accepted native-host seek carries epoch and sequence.
  VLCKit PiP also publishes that identity for qualifying play/pause intent;
  ordinary verbs and `recordHostPlaybackIntent` do not. Other controllers
  default to no snapshot. Verify acceptance or presentation independently.
- Measurement capabilities report reliability and evidence class
  (`NativeFirstOutput`, `DisplayedPictureCounter`, `ReadyForDisplayBridge`,
  or unsupported). See [health and guidance](#playback-health-and-guidance)
  for timer and summary ownership and [diagnostics](diagnostics.md#debug-overlay)
  for evidence and privacy.

### Mandatory mpv recovery

Android mpv sustained slow-software recovery pauses playback and requires
Switch to ExoPlayer, Keep playing with mpv, or Stop playback. Back and outside
taps cannot dismiss it. Warnings and diagnostic preferences cannot suppress it.
Continue consumes the prompt for that prepare. Fresh prepare can measure again.
Switch preserves current quality, origin and cap through the explicit switch
planner, including Original. It immediately replaces the dialog with the
loading spinner. Planning failure keeps playback paused and restores the dialog
with the cause and retry/continue/stop choices. Stop/disposal/new playback
invalidate old actions. See [Android mpv thresholds](android-playback.md#android-mpv-backend)
and [player overlay layers](ui.md#player-overlay-layers).

### Recovery coordinator ownership

The `playback-policy` module owns the pure coordinators and request-policy
values. `PlayerViewModel` and `TvPlaybackSessionPresenter` supply scope,
clock and callbacks and own position, persistence, notices and stale-work
cancellation. `AutoPlaybackRecoveryCoordinator`
owns one compatibility and one quality budget. It returns
`CompatibilityReplan`, `LowerTo`, prompt, recovered notice or no action.
`LowerTo` requires typed explicit-session Auto, while inherited Auto prompts
without spending quality credit. Keep coroutines, controllers, persistence,
navigation and strings in the presentation/execution owners.

Compose PiP retains one strongest admitted trigger while installation is
released and queue identity settled. Use this order from strongest to weakest:
DecoderFailure, UnsupportedMedia, NoVideoOutput, CumulativeBuffering,
RepeatedStalls, DroppedFrames. First wins ties. Exit consumes it once and
discards it if blocked by installation or queue identity. New item or queue
launch, Retry, actual controller release, Stop and session end clear it.
Rejected/cancelled switch planning that keeps the controller also keeps its
evidence unless PiP exit consumed it. Settlement preserves evidence retained
for the replacement. Presentation deferral leaves measurement active.
Replay through the same coordinator with Original and inherited Auto
permissions intact.

### Credit a recovery and offer actions

- Compose arms Compatibility, quality or Android alternate-backend credit
  only after prepare and lease release with current request/controller/plan,
  open recovery and non-Failed state. Use the installed Auto session limit for
  quality. A current Playing snapshot after activation can credit without
  replaying failure, completion or reporting. Ordinary replan entry and
  rejected quality proposals preserve credit. It can survive ordinary installs
  and activation continuations. Accepted quality commit, same-item Retry, full
  start and Stop clear it. PromptUser clears armed quality credit while an
  in-flight LowerTo may still install, Play and replace the prompt.
  Compatibility carrying a retained cap grants Compatibility credit only.
- tvOS arms credit after an owned recovery replacement is installed and
  prepared and consumes it on later Playing. Use the request's original
  recovery intent and the installed Auto limit. Planner-internal forced retry,
  failed, cancelled or rejected replacement and a carried cap give no new
  applied notice. An admitted ordinary replan clears unconsumed credit.
  Subtitle encode continuation and native Retry preserve it. Same-plan Retry
  clears a stored action notice before the next publication and leaves a
  visible overlay, budgets, cap and intent intact.
- The notice can offer Auto, Keep current quality, Try higher quality, Choose
  lower quality, Try Original, Retry, Settings, Close or Dismiss. Forward only
  the supplied actions.
- Prepare plus Playing establishes no audible or native video readiness.
  Manual Auto notices offer **Choose lower quality**, remaining stream actions
  and dismissal. A successful quality recovery offers **Keep current quality**,
  **Try higher quality**, **Choose lower quality**, and **Dismiss**. Failed Fixed
  offers **Choose lower quality**, **Try higher quality**, **Try Original**, and
  **Dismiss**. Keep these actions in the current player. Lower opens its picker.
  Fresh playback resolves defaults. See [quality semantics](playback-policy.md#quality-semantics)
  for each action's authority.

### Qualify diagnostics and resource limits

Diagnostics are allowlisted. Record policy, constraint/client limiter, wire
representation, capability result/reason, effective transcode cap, VLC
default state, recovery intent/result and backend-qualified first-output
evidence. Render disabled and no-cap explicitly. A readiness record may name
the closed resource policy and bound applied. Only claim a decoder module if
its API exposes it. Omit URLs, headers, tokens, server/user IDs, titles, paths
and raw native errors. Keep debug-row presentation and layering in
[UI](ui.md#player-overlay-layers).

Media3 time/byte load control and Android mpv forward/backward cache bound
different allocations. Desktop mpv keeps engine defaults. Qualify bounded
memory, startup and rebuffer separately from quality/capability and
cross-engine performance. The [Android contracts](android-playback.md) own
the dav1d frame-thread limit for a recorded resource-failure candidate and the
TV mpv GPU route for a recorded shader-link failure. Retire either only after
the affected route demonstrates memory, startup, rebuffer and output without
the original failure. A common source plan supplies no such proof.

## VLC terminal policy

Use the pure commonMain `resolveVlcTerminalStatus` and
`hasVlcPlaybackProgressed` with cached evidence. At `EndReached` the native
clock already returns -1.

- Arm `VlcEndOfStreamEvidence` only from playing progress beyond its
  durable prepared/resume `progressBaselineMs`, with no seek pending.
  `isVlcEndedNearCompletion` accepts unknown duration and a near-end resume
  can start above zero without playback. Neither establishes progress.
- On every pending-seek clearance, call
  `VlcEndOfStreamEvidence.ignoreNextSample()`, including the native position
  handler and fallback probe. The seek-resolving sample can overshoot by
  seconds. Only later playback-driven evidence can arm completion.
- On qualified `EndReached`, publish `Completed` at duration so reporting
  preserves watched state. The trailing `Stopped` keeps `Completed` so the
  Up Next countdown survives.
- On rejected `EndReached`, publish `Paused` at the preserved position,
  stop the progress ticker and skip automatic recovery. A one-shot flag
  preserves Paused through the immediately trailing `Stopped`. Later
  unrelated `Stopped` events map normally.
