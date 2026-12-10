# Diagnostic Collection And Privacy

## Module ownership

`diagnostics` owns safe vocabulary, formatting, capture admission and the
collection preference interface. `diagnostics-runtime` owns bounded capture,
reports, timelines, collection toggles, previous-run marker contracts and process
hooks. `storage` supplies persistence. `shared-core` owns account-scoped
failure context, upload and DI.

## Diagnostics, logging, and privacy

<a id="why"></a>
<a id="diagnostic-privacy-rationale"></a>

### Admit structured records

- Use Kermit `Logger.withTag(...)` everywhere, including Android apps.
  Do not use `android.util.Log` or `println`. Ktor HTTP logging is debug-build
  only through `CoreConfig.enableHttpLogging`. Keep `Authorization` in
  `sanitizeHeader`. Never log passwords, tokens, auth headers or credentialed URLs.
- Use `formatSafeFailureDiagnostic` for general failures and
  `formatPlaybackDiagnostic` for playback failures. Emit fixed stage/event
  labels and allowlisted exception class. Keep Throwable objects, messages,
  causes, stacks and raw payloads out of every writer.
- `LogScrubber` rejects ordinary lines unless the tag is audited, the
  `stage=`/`event=` grammar matches and **every field name is allowed**.
  Drop HTTP, free-form or unknown-field records before URL/token/path/address
  scrubbing. Desktop probes use their [own exact schema](#desktop-playback-probes).
  Keep `LogScrubber.allowedFields` a superset of formatter fields. The common
  schema test enforces this. Add only closed tokens or bounded numbers.
- All five settings shells default collection off for absent or invalid
  preferences and honor an explicit persisted value. The isolated disposable
  `DiagnosticDatabase` stores app-global `LogBufferStore` safe history, capped
  at 4,000 entries, 500,000 UTF-8 bytes and 4,096 bytes per line. Turning off
  collection deletes history. Leaving the app requires explicit save or send.

### Record cause before fallback

- Correlate planning, admission, construction, prepare, native state, reporting,
  recovery and outcome with process-local session/prepare sequences. Record
  prepare request before synchronous dispatch.
- Before a user-facing fallback or fatal error, log requested/active backend,
  availability or policy gate, construction/runtime stage, result and safe
  exception class if available. Record request versus effective transcode cap,
  requested versus confirmed tracks, and persistence cancellation versus
  failure. Use bounded resolution/rate/buffer/drop facts to distinguish
  delivery, decoding and rendering. Keep capability provenance separate from
  observed output.
- Media3 can report safe exception class/code. LibVLC EncounteredError stays
  Unknown. Use shared health summaries when native aggregates are absent.
- Use closed reasons for stale/preempted proposals, pending-Audio deferral and
  Retry reporting settlement/refusal. tvOS change rejection uses operation and
  `CurrentPlaybackKept`. Original membership refusals keep typed admission and
  transfer results. Log at recorder boundaries, never from pure rendering
  projections. This vocabulary adds no fields, raw metadata or native timing,
  PiP or admission evidence.

### Preserve the failure that the report explains

- Snapshot the loaded backend preference before Settings upload dispatch.
  Normalize by platform policy. Concrete preference wins. `Auto` can use a
  recent supported concrete failure backend, then falls back to the default.
  Use failure capability and source fields only for a matching report backend.
  Otherwise omit stale metadata and probe the resolved backend.
- `PlaybackInfoPlanner` saves the last sanitized primary PlaybackInfo failure
  before propagation for every backend and quality mode, including rejected
  replans that keep playback running. Nested forced-transcode request failures
  retain separate attribution and never write this snapshot. The active
  `PlayerViewModel` or `TvPlaybackSessionPresenter` records controller failures. Success cannot
  replace the last failure snapshot.

### Capture prior process failures

- On Android 11+ with collection enabled, record the newest unreported
  historical process exit at startup. Include only closed reason/importance,
  clamped peak PSS/RSS in MiB and age bucket. Exclude descriptions, traces,
  signals, status, identities and exact timestamps. Keep one exact timestamp
  privately for deduplication and never upload it. Older Android/Fire OS can
  lack the record. Legacy low-memory kills need filtered external logcat.
- App-owned uncaught Kotlin/JVM and Kotlin/Native failures can leave one marker
  with sanitized exception class and closed platform token. On enabled startup,
  consume it before installing the process hook. Disabling collection clears it.
  Coverage excludes Swift/Objective-C signals, player crashes and OS kills.

## Platform logging

- Release writes admitted structured diagnostics to safe history and a
  bounded platform writer (Android logcat, Apple unified logging and desktop
  stdout). Drop ordinary and Throwable payloads. Debug builds or an explicit
  verbose-log preference install the raw platform writer. Android uses
  `BuildConfig.DEBUG`, desktop its debug JVM flag and iOS Xcode
  `CONFIGURATION`. Keep safe-history admission unchanged.
- Verbose on-device logging is persisted, off by default and reinstalls the
  writer live. `adb shell setprop log.tag.<TAG> <LEVEL>` only filters existing
  writers and cannot restore raw release output.
- Fire OS can omit Debug/Verbose logcat lines. Use Info or higher for TV
  evidence and limit emission to item/session boundaries instead of frames.

## Capture timing and playback timelines

`LogBufferStore` adds this envelope only after a line passes the scrubber:

```text
[jst1 diagEpoch=<32 lower-case hex digits> diagSegment=<nonnegative Long> diagElapsedMs=<nonnegative Long>] <severity> <tag> <safe message>
```

Use a random per-process epoch, monotonic elapsed time and a new segment after
clear or disable. Reserve envelope fields for the store. Persist the original
envelope and leave legacy lines untimed. Session allocation is process-global
and independent of launch/recovery counters. Entry IDs, upload acknowledgements
and hydration epochs keep their own meanings.

Text uploads keep the envelope and can share epoch tokens if history overlaps.
The token correlates a process without identifying account, device or install.
Timeline JSON substitutes file-local numeric lanes and a capture-local zero.
Both exclude wall-clock time, URLs, paths, identities and raw native values.

`PreparePlaybackTimelineAction` encodes the sanitized snapshot off Main as
Chrome trace-event JSON with allowed stages, events and arguments. The 2 MiB
limit includes framing. Drop whole events for valid truncation. Report missing,
evicted, malformed, legacy or uncorrelated coverage. Without timed playback
events, show no-data and save nothing.

Match capture, session, backend and prepare at both interval boundaries.
Lost or ambiguous endpoints, seeks and tvOS output without proven prepare
identity remain instants. Prepare dispatch alone cannot measure startup.
mpv first-frame timing is unavailable. Preparing, saving or sending a timeline
never clears or acknowledges safe history.

### Seek evidence

Seek records describe the boundary observed by each backend. AVPlayer emits
`SeekCompleted` only for a successful native callback admitted after the final
Main-lane release/sequence guard. Ordinary VLCKit emits `SeekDeferred` when it
stores an initial target, or `SeekDispatched` after assigning native time; neither
proves arrival. Its later deferred execution and separate PiP path retain their
existing coverage.

Android mpv emits `SeekPositionObserved` when the existing directional tolerance
accepts a position sample. That sample is not a request-correlated native
acknowledgement. Native snapshot causes distinguish `SeekRequested`,
`SeekPositionObserved` and `SeekTimeout`; a timeout never implies completion.
The new event wire names use the existing lowercase fallback. Retained reports
can contain older labels, which must not be reinterpreted as stronger evidence.
Seek records remain instants; other backends may lack parts of this sequence.

### Explicit delivery

| Platform | Settings → Diagnostics action and destination |
| --- | --- |
| Android mobile, iOS, desktop | Save playback timeline through the native document/save picker |
| Android TV | Save through an available document provider, or separately choose Send playback timeline to server |
| tvOS | Send playback timeline to server; no document picker |

- Android uses `CreateDocument(application/json)` without broad storage
  permission. Missing TV providers produce a visible result. Desktop runs the
  JDK save dialog on AWT and writes on IO.
- iOS retains the picker delegate and serializes staging, presentation and
  cleanup across exporters in one bounded private directory. Clean up on
  terminal paths and re-entry after interruption. Report failure without a
  path, block dirty staging reuse, and surface failure even if a user copy exists.
- TV send uses the existing `MediaRepository.uploadClientLogs` permission and
  authenticated `/ClientLog/Document` boundary. Send JSON as `text/plain`
  even if the server assigns a `.log` suffix. There is no converter or automatic
  upload, including network fallback after a failed save.
- Allow one preparation, saving or sending operation per Settings owner.
  Keep payload in memory outside saved state. Disabling collection finishes
  preparation, or drops the save payload and stays busy until picker return.
  Disposal cancels current work. Check live collection and segment before
  handing bytes to the OS or server. Report the actual result of an issued upload.
- A restored Android picker without a live payload reports interruption and
  writes nothing. Never regenerate or delete the selected document. The
  provider may have created an empty file and failed writes can leave partial
  files. Stale callbacks cannot finish a newer operation.
- Bytes handed off cannot be recalled. Disabling collection deletes app history
  only. Later cancellation is best effort. Log closed stage/event/result
  tokens without JSON, destination, filename or raw error.

## PlaybackInfo diagnostic fields

Prefer standalone PlaybackInfo `TranscodeReasons`. Otherwise URL-decode the
query value from `TranscodingUrl`. Missing or malformed data yields an empty
list and cannot fail playback or leak a credentialed URL. Preserve plan
container and the existing `PlayerDebugInfo` facts (play method, codecs and
bitrates, source/max bitrate, session, URL and planned video). Only the
[compact projection](#debug-overlay) reaches the panel.

## Validation artifacts

Scrub retained validation evidence like release logs. Exclude credentialed URLs,
tokens, item/source/session IDs, server identity, titles and device serials.
Release-equivalent validation defaults to scrubber-admitted records.

## Crash Report Scrubbing

- Exclude tokens, headers, server URLs, media/local paths, media titles,
  usernames and raw responses. Send only sanitized feature, stream mode,
  capability flags, HTTP status class, exception type and app/platform version.
  Use shared formatters at repositories, native players, PiP, mapping, subtitles,
  sync and presentation boundaries. Keep iOS and tvOS tokens distinct.
- JellyScope never uploads crash/playback diagnostics automatically or to a
  third party. Users choose local timeline export or sending to their Jellyfin
  server. **Send Client Logs** posts the report and bounded scrubber-admitted
  history to `/ClientLog/Document`. With empty history, send capability and
  failure snapshots alone. Report `UploadDisallowed` if the server refuses
  client logs. Exclude raw player files and free-form excerpts. Timeline
  delivery requires admitted timed events.

## Runtime playback diagnostics

- Keep `PlayerController.runtimeDiagnostics` in a dedicated
  `StateFlow<PlaybackRuntimeDiagnostics>` separate from `PlaybackState`. Reset to `EMPTY` on prepare/release.
  Use Media3 analytics, iOS access-log/presentation observations on its existing
  cadence, and desktop mpv's existing poll.
- Use null for unavailable or invalid decoder, dimensions/rate, cumulative
  drops, bandwidth, path and cadence. Zero cumulative drops is a measurement.
  Report bandwidth in bits/second only when the native unit is known. Health
  requires duration-qualified occurrences. Retained snapshots establish no
  new occurrence.
- Use one locked `TrackResolutionDiagnosticGate` with per-kind deduplication
  across commands and polling. Single-threaded Media3 and Apple reset at
  prepare. mpv retains bounded outcomes for its lifetime. Monotonic `requestId`
  distinguishes sessions. Use epoch-aware admission if targets are reused:
  `reset()` does not order callbacks. Compare targets only for equality.
  Never format or log them.
- Desktop `frame-drop-count` supplies output drops and compatible
  `droppedVideoFrames`. `decoder-frame-drop-count` is separate. Native
  macOS labels the active `OpenGL Render API` or `LibVLC native NSView` path.
  Leave software render p95, app-published rate and app-presentation gaps absent.
- On Software, merge bounded presentation evidence into the low-rate poll.
  Compute p95 from a fixed 120-sample duration ring and rate from the last two
  seconds. Gaps exceed two nominal frame intervals plus 8 ms with a 24 ms
  minimum. Use 75 ms without a positive finite installed frame rate. Exclude
  startup, pause, buffering, resize, stop, release and first publication after reset.
- Keep presentation diagnostics out of dropped-frame occurrences, native
  health facts, planning, profiles, backend selection and transcode policy.
  Copy only bounded allocation, buffer, cache, output and health facts to
  correlated `PlaybackDiagnostic` health/terminal records. Limit volume and exclude identity,
  headers, URLs and tokens.
- Include closed per-codec decode and finite-limit provenance. Android video
  records add `probeClassificationEvidence` and `probeProjection` for the
  selected probe, even when incomplete limits are omitted. Missing or
  non-platform probe facts are Unknown. Keep provider projection separate
  from later policy copies and opened components.
- At the planner's source-copy rejection, record codec, dimensions/rate,
  effective bounds, finite-limit provenance and first binding reason before
  generic failure handling. Preserve them across Original rejection and
  compatibility recovery. These fields explain the enforced policy. Native
  decoder performance needs separate measurement. Use Unknown for missing
  facts and exclude raw decoder names and unrecognized codecs.
- Media3 records audio-decoder initialization once when the media-item prepare
  epoch matches. Use `BundledFfmpeg`, `Platform` or `Unknown`. Map
  `ffmpeg<version>-eac3` to `eac3` without emitting the name. Correlate
  `prepareSequence` and `sessionSequence` with the immutable acceptance plan.
- Record health backend, stream mode, sanitized server reason, signal,
  threshold, duration/count, effective cap and cap origin. Exclude URLs,
  tokens, IDs, titles, paths and native exception text. Do not persist
  learned server capacity. First admissible post-start decision owns guidance.
  Later evidence can enter the bounded session summary without another surface.

## Debug overlay

The bug-report control toggles a persistent non-modal panel. Follow
[UI overlay layering and debug-row rendering](ui.md#player-overlay-layers)
and the [compact row rules](ui.md#player-playback-notices) for ordering,
emphasis and unavailable values. Collect the diagnostics flow only while the
panel is visible. Show only the documented rows. Exclude credentials, URLs,
identities, paths and raw native errors.

## Renderer color evidence

- Keep source and target transfer/primaries, renderer range, evidence
  provenance and conversion separate in `PlaybackRuntimeDiagnostics.outputColor`.
  Physical-display confirmation stays Unknown.
- Android and desktop mpv sample `video-params` and
  `video-target-params/gamma` plus primaries on their native queue or
  background poll. `video-out-params` alone is insufficient. PQ/HLG means
  HDR target. Recognized SDR curves mean SDR. Linear, unrecognized, absent or
  audio-only remain Unknown. An unrecognized target can still use
  NativeTarget provenance. Report HDR-to-SDR only when both sides are known
  in one valid sample. This proves no algorithm or quality. Unverified desktop
  Render API/Metal properties stay Unknown without renderer repair.
- Media3 codec/frame metadata cannot establish compositor output. AVPlayer HDR
  eligibility establishes no current output. VLC native-window/VLCKit lack
  equivalent target observations. Custom rendering callbacks require different
  ownership and cannot provide readback here. Keep Unknown for these backends.
- Clear on prepare, release, backend change, terminal failure and reconfiguration.
  Qualify publication by current prepare/reconfiguration and failure state.
  Failed attempts cannot restore positive evidence until valid prepare.
- Update the shared row independently of collection. Capture closed changes and
  selected health/terminal facts in safe logs and timelines. Native tvOS
  remains Unknown with no new screen. Do not feed observations into planning,
  profiles, quality, health, recovery, backend or display policy.
  Compilation and mapper tests establish neither native property availability
  nor physical HDR output.

## Native and execution observations

- Map mpv `hwdec-current` `no` to Software, `-copy` drivers to
  HardwareCopyBack, other active drivers to Hardware and unavailable to
  Unknown. Keep requested `hwdec` and renderer separate. Engine path
  establishes neither physical acceleration, full-resolution output nor
  active component identity. `video-codec` is a description and Android's
  `nativeDecoderAvailable` means that description exists. Clear mode/size on
  property-unavailable and prepare. Keep component identity Unknown across
  fallback, reinit and delayed callbacks. Verbose init logs cannot establish
  it. Use closed retained categories without raw names or new parsing/capture.
- Identify backend and prepare attempt, plus shared session sequence on Apple
  and desktop when available. Preserve typed terminal error and safe native
  code or exception class. Desktop VLC failures use the ordinary sanitized
  logger independently of probe collection. Android mpv reports terminal
  lifecycle failures even before playable initialization.
- Record download claims, transitions, finalization, recovery, app-active
  wake completion/cancellation, checkpoints and Android scheduler failures.
  Emit generation, closed state/failure/outcome and exception class. Distinguish
  rejected durable transition from settlement. Generation identifies attempt
  revision and serialized breadcrumbs show ordering. Avoid per-chunk progress
  records. Native termination can lose the last queued line. Managed restart
  markers cannot substitute for native crash evidence.
- Keep Jellyfin `Transcode reasons` separate from `App trigger`. The compact
  desktop/TV overlay shows server reasons only. Keep app recovery, Android TV
  LibVLC capability preflight and requested start position in structured
  planning evidence to diagnose unintended restart across track/fallback replans.

### Android mpv verbose files

- Use `Context.noBackupFilesDir/mpv-logs/mpv-verbose.log` as primary local
  defect evidence. Keep `mpv-verbose.prev.log` and rotate for each engine
  instance and mid-session re-enable. A 30-second watchdog closes the file
  after it crosses 32 MiB.
- Write only while **Collect diagnostic logs** is enabled. Toggle the file
  live and delete both files when collection stops, even without an active
  player. Remove the legacy `files/mpv-logs` on use or disable. Both app
  shells exclude it from cloud backup and device transfer.
- Raw verbose output can echo Authorization through `http-header-fields`.
  Keep it in private no-backup storage and out of every client-log upload.
  Upload only the structured report and scrubber-admitted bounded history.

### Android mpv transition evidence

- Mandatory recovery records `software-progress` with closed admission/window
  results, session/prepare, active decode, dimensions, buffer and
  elapsed/actual/expected progress. `software-recovery` records Prompted,
  SwitchRequested, SwitchPrepared, SwitchFailed, ContinueRequested, Stopped
  and Superseded. Use release platform logs and admitted history. Collection
  and optional health guidance never gate detection or UI.
- With collection enabled, retain allowlisted `native-snapshot` records at
  file load, pause/resume request and observation, seek, video-state change,
  and drop-counter change (at most once per second for counters). Include
  controller/prepare sequence, monotonic time, requested/active output driver,
  active audio output, signed A/V difference and cumulative correction,
  native pause/position, decoder/format availability, both drop counters and
  buffered-ahead time. Use the Send Logs capture filter.
- Record closed native error category and failure reason immediately, once per
  category/reason per prepare, even while audio continues. Playing and
  decoder/format presence establish no frame. Diagnostic sampling governs
  neither backend selection nor transcode policy.

### Android LibVLC evidence

Publish codec label, dimensions, frame rate and lost pictures at low rate.
Before media assignment emit one Info `backend-readiness` record with the
closed bounded-dav1d policy and frame-thread value. LibVLC Android 3.7.8 has no
public API for the opened decoder module. Applied options and stream codec
cannot prove dav1d opened. Leave bandwidth unknown because `inputBitrate`
has no documented unit.

### Apple VLCKit transition evidence

At transition boundaries record allowlisted native clock/state, buffering
boundary, vout presence, decoded/displayed/lost counters, published timeline,
progress latch and terminal classification. Collection governs safe
retention/upload. Verbose system logging governs the raw release sink.

Cumulative lost pictures can include pre-queue failures. Keep this generic
best-effort total separate from the unknown output-only count. Sample every
fourth state update at a variable cadence. Assigning media to a fresh native
player creates a zeroed snapshot. The wrapper has no availability result and
allocation-failure handling is unqualified. Initial zeros and repeated totals
prove neither freshness, output nor drop rate. Shared first-output
measurement remains unreliable.

### Desktop playback probes

Use one JVM `DesktopPlaybackProbe` gate and typed Kermit sink across mpv,
LibVLC, native surfaces, hierarchy and input/window sources. Keep callbacks
installed for the app/window lifetime and check the gate before emission.
**Collect diagnostic logs** takes effect live. The compatible
`jellyscope.desktop.playbackProbeLog=true` forces the same typed probe without
restoring legacy stdout/free-form output. OpenGL presentation forcing is CLI-only.

The `JellyScopePlaybackProbe` schema requires exact event fields and admits
closed enums, booleans, bounded numbers/lists and normalized technical tokens.
Reject unknown, duplicate, malformed, credential-like, URL/path and free-form
values before safe-history storage. Exclude track labels and media identity.
