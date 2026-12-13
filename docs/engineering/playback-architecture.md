# Playback Architecture

Use the [documentation map](../README.md) for the detailed contracts and the
[architecture guide](architecture.md) for module dependencies.

Keep `PlaybackPlan` immutable. Add fields only with the capability that
consumes them. Controllers translate DirectPlay, DirectStream, Transcode and
Offline plans to native APIs and report what the backend observes. Jellyfin
metadata and stream selection belong to the repository and planner. Controller
readiness settings apply only after installation. They cannot change the plan,
DirectPlay eligibility, user quality, decoder claims, device profile or wire request.

`core-model` defines plans, launch inputs and subtitle intents. `player`
defines controller, timing, volume, subtitle-file, offline lease/deletion,
observation and reporting contracts. `playback-policy` owns pure capability
factories, backend/device policy and its settings port, stream/track/URL
decisions, typed planner failures, diagnostic vocabulary and formatting, and
health and recovery decisions. Compose and tvOS share `PlaybackSessionQuality`,
launch audio selection and PlaybackInfo request policy in `playback-policy`.
Each host validates the source, owns the recovery budget and decides when to
commit a proposed selection. Derive the requested subtitle index from the
proposal's intent when present, otherwise from the installed intent. Off and
local files have no index. Keep native confirmation separate.

Each host recorder uses its own
`PlaybackTrackDiagnostics` to suppress repeated track facts within a session
and prepare attempt. The host checks controller ownership again after an
asynchronous failure probe. `diagnostics-runtime` captures safe reports and
prepares timelines. `player-runtime` owns native probes, controllers, surfaces,
Android factory bindings and Apple interop. `storage` implements persistence.
`transport` handles API calls and bounded HTTP reads with core-configured
clients. Session identity belongs to `auth-session` and configured client
lifetimes to app composition. `shared-core` runs the planner, repositories,
account-qualified offline validation, uploads and reporting. `playback`
owns Compose presentation. Its offline projection resolves retained tracks and
builds replacement plans. The player host validates the active download and
selection before applying a replacement. Root DI binds implementations.

Compose keeps queue order, the current index and playlist rows together in
`PlayerQueueState`. Late metadata fills rows by ID in the current order.
Each host checks its own countdown and queue identity before asking
`PlayerStillWatchingState` whether to advance or show the prompt.

## 2. End-to-end decision pipeline

1. Pin a concrete backend before PlaybackInfo. Compose production starts with
   an inert pending controller. Both hosts use shared version selection
   and subtitle fallback rules. Each checks which launch choices belong
   to the selected source. Once detail, preferences and item override are
   known, construct the resolved backend on work and install on Main.
   Direct/test injection stays concrete unless marked pending. Compose
   retains release-first controller replacement and its existing ExoPlayer
   fallback. A launch waiting for an installer rechecks item and generation
   before release or construction.
   tvOS resolves preferences, source and intended audio with the same policy,
   then constructs on work before Main installation, reporting and planning.
2. Resolve current-playback quality over the applicable backend default. Keep
   explicit Auto authorization and derive `PlaybackBitrateConstraint`
   separately from `PlaybackQualityPolicy`. The [wire policy](playback-policy.md#3-wire-and-persistence-boundaries)
   defines the no-limit sentinel, first-request VLC Fixed default and tighter
   user/device bounds.
3. Build the request from the concrete backend's capability snapshot. Keep
   constraint, cap origin, resolution policy, recovery intent and capability
   conclusion in the plan and diagnostics. `PlaybackInfoPlanner` applies
   [server authority](playback-policy.md#server-response-and-container-authority)
   and source-copy preflight to choose the stream.
4. Install the plan and publish native facts. Apply embedded audio before
   subtitles. Off and Unavailable clear the embedded subtitle. A missing
   target or descriptor on a track leaves the current selection alone.
   The shared health coordinator evaluates sanitized observations.
   Shared policy maps health signals to triggers, checks for missing audio
   and builds compatibility and quality requests. The Auto coordinator
   chooses a notice or bounded replan, including manual choices for inherited Auto.
   The ViewModel or presenter owns lifecycle, position, reporting and when the
   recovery can run. See [runtime recovery](playback-runtime.md#error-and-audio-recovery).

## 5. Platform and backend ownership

Create an empty `PlayerControllerCandidate` before dispatching construction.
Register the controller inside the factory block so cancellation on the
return to Main cannot lose it. The host takes ownership after installation
succeeds. The caller releases any untransferred controller in `finally`.

Compose and tvOS use `SeekReplacementState` to retain the original Stop
position and replay the newest held seek. They share subtitle activation
and `SegmentAutoSkip` decisions. A backend switch must preserve the item,
source, explicit audio and subtitle intent. Each host checks admission,
position and ownership before installing the replacement and settling
reporting and recovery. tvOS also checks the returned quality policy.

Share identical decisions in a tested `commonMain` kernel. Controllers own
native verbs, event wiring, play intent, timing, offline leases and lifecycle.
Use `RetrySelectionPolicy` for the
[current-position and retained-track Retry contract](playback-runtime.md#retry-the-current-playback).
Record local subtitle intent at the adapter setter, including explicit Off.

Keep one `initialAudioActivationFor(plan)` decision. No target returns
`None`. DirectPlay waits for native mapping as `Pending`. Other modes,
including Offline, start Active because the track is already fixed. Publish
this state so the ViewModel can update installed audio and recover unmappable
DirectPlay.

| Call sites | Handling of `None` |
| --- | --- |
| `applyInitial` in Media3, AVPlayer, VLCKit, mpv and desktop VLC | Clear confirmation. |
| `applyInitialWithoutClearing` in Android LibVLC | Leave the existing timeout intact. Its state projection already publishes `None`; apply only with no pending user audio choice. |

Four controllers use `initialAudioGate` after prepare. Media3, AVPlayer and
desktop mpv check it at native resume entries, including Play and recovery
callbacks. Android mpv checks it before issuing native unpause. Exact
matching activation releases it.
`Pending` and `Unavailable` leave it held for activation, shared recovery or
explicit failure. VLCKit starts before discovery.

Keep `PlaybackInterruptionIntent` in common code with Apple-only consumers.
Capture one resume intent, revoke explicitly and consume once. Apple separates
internal interruption pause from public Pause. Android follows audio focus.
See [iOS recovery](apple-playback.md#ios-recovery).

## 6. Verification boundary

Host tests cover policy normalization, schema migration, request/profile
encoding, permissions, recovery bounds, generation-safe observations,
presenter/ViewModel state and diagnostics. Qualify decoder behavior, native
presentation and remote/PiP interaction on the affected target, and
forced-transcode arithmetic on Jellyfin. Physical iPhone validation is pending.
Use a minified release build for Android runtime checks and follow the shortest
owning-guide procedure. The [Android native dependency runbook](../operations/android-native-dependencies.md)
owns wrapper, native inventory, license/source, package and coexistence checks.
