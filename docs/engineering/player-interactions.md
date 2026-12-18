# Shared Player Interaction Contracts

These rules cover the shared Android mobile, iOS and desktop player.
Touch rules also apply to desktop pointer input where relevant.
See [Android TV player input](tv-screen-behavior.md#player), the
[documentation map](../README.md) and [user guides](../USAGE.md).

## Transcode seeking and completion

<a id="transcode-seeking"></a>

- For AVPlayer only, `PlayerController.transcodeSeekRestartsStream` is true.
  A transcode seek outside `[plan.startPositionMs, bufferedPositionMs]`
  replans at the target to avoid wedging on unproduced HLS. DirectPlay and
  in-window seeks stay in-stream. Other controllers default the capability
  to false. Guard concurrent restarts.
- The seek reuses the quality/track default request policy. After forced
  subtitle fallback, it can return to DirectPlay and repeat native subtitle
  failure and its one-shot fallback. Apply the
  [replacement seek hold](playback-runtime.md#player-control-and-state).
- See [End of playback](#end-of-playback) for completion and closure.

## Autoplay, queues, and timing controls

- `PlaybackPreferences.autoPlayNext` defaults to enabled with a 10-second delay. Normalize persisted
  delay to 0–60 seconds. Disabled leaves manual Play Next available without
  a countdown. Zero advances once immediately. Bind the policy to the active
  item, queue identity and generation to reject stale Completed.
- `PlaybackPreferences.stillWatchingPrompt` defaults to enabled and interrupts
  after three consecutive automatic advances. Disabling skips the gate and its
  counter; re-enabling starts fresh. Resolve preferences once per start.
  Resume remains the default. Only the per-launch Start over action
  bypasses saved position.
- `playNext` returns false for no next item, a stale generation or Still
  Watching takeover. Dismiss Up Next or hide controls only on acceptance.
- Open timing from the track picker's single **Offset** row. Show its value
  there only when nonzero. Lead the offset panel with the cumulative value
  and return to the track picker on close. See [timing restores](subtitles.md#timing-offset-contract).
- Desktop mpv applies both signs through `audio-delay` and `sub-delay`.
  Retain normalized values without an engine, and restore on construction
  and before `loadfile`. Desktop LibVLC has no `PlayerTimingController`;
  keep Offset hidden there.

## Controls overlay

<a id="why"></a>
<a id="player-ux"></a>

- Auto-hide controls after 4s while playing. Control, seek, picker, gesture,
  pointer-move and controls-scroll activity reset the timer. Loading,
  Buffering and Paused reveal controls. BACK dismisses picker, then
  controls even while paused, then leaves the player.
- Only POINTER movement reveals hidden controls. Touch movement keeps an
  open overlay alive without revealing it during a system back gesture.
- `playerTapAction` toggles immediately on a centre tap and swallows a
  second centre tap within the double-tap window. Side taps wait because
  left/right double-tap seeks. Double-tap seeks and long-press temporary
  speed boost show transient HUDs.
- Exclude edge taps and swipes by the larger of the screen-size ratio and
  `WindowInsets.systemGestures`. Desktop insets are zero. On iOS the root
  margins fall within the ratios at realistic sizes.
- Normal Android vertical swipes adjust brightness/volume. Begin from the
  current window brightness override or clamped system value and restore
  the exact ownership-time override on disposal. The shared formatter
  renders one percent sign. iOS and desktop return no adjustment values
  and skip the HUD. Kids disables both and uses
  [fullscreen drag](kids-viewing.md#kids-watch-page).
- Buffering shows a plain spinner without a scrim. Controllers publish
  Buffering on seek stalls; desktop does so immediately after `seekTo`
  and while mpv reports `seeking`.
- Desktop window bridges deliver Space, Left/Right, Esc, fullscreen
  double-click and cursor visibility even with focused inner controls.
  Fullscreen inactivity hides the cursor after its configured delay in
  play or pause. Movement reveals it and restarts the delay. Pickers keep
  it visible. Use root-focus shortcuts only without a bridge. Apply cursor
  visibility to embedded Compose AWT children as well as the window.
  See [desktop presentation](desktop-playback.md#desktop-libmpv-boundary).
- Place picker sheets bottom-centred with a wide-window cap, dark flat rows,
  a title divider and selection checkmarks. See
  [overlay layer order](ui.md#player-overlay-layers) for rendering and
  [debug evidence](diagnostics.md#debug-overlay) for diagnostics.
- Stack Up Next above the measured bottom controls while visible, otherwise
  at the bottom safe area. Preview during the end window, but start the
  countdown only on `Completed`. **Not Now** dismisses the card and
  cancels its countdown for that item. BACK remains the exit. Derive shared
  immutable dismissal identity from target item, queue index and countdown
  key. Shared and TV own mutable dismissal and focus separately. Re-arm on
  target, queue position or generation change.
- Hide Chapters for an empty list. Select the last timestamp at or before
  the live position, including while the picker is open. Before the first
  timestamp there is no selection.

### Choose a backend or track

- Show the shared backend picker for eligible remote playback when policy
  contains a non-current concrete target, even if all targets are unavailable.
  Use policy order and resource labels, omit Auto, disable current/unavailable
  rows and disable the picker during switching. Use the check mark's theme
  accent for **Current backend**. Offline has no picker.
  Close after replacement or pre-teardown refusal. On preflight failure, show
  the persistent, dismissible rejection reason and confirm playback was kept
  only if the same controller and plan were active when requested and remain
  active (Playing, Paused or Buffering).
  [Runtime](playback-runtime.md#backend-selection) owns switch admission.
- Show Audio for two or more real tracks or supported timing, including
  single-track Offset access on shared and Android TV. Show Subtitle for
  any selectable real track or local asset because Off adds a choice.
  Use `hasSubtitlePickerChoice` for CC and availability-based auto-close.
  Android reports subtitle timing support even without a track; use the
  actual options. Close invalid Subtitle/style pickers and close on
  External, transcoded or burned-in transitions.
- Keep installed rows selected during pending DirectPlay Audio and pending
  subtitle replans. Audio advances on exact native activation or
  response-selected DirectStream/Transcode. Subtitle None means installed Off;
  local selection and style need exact activation. Style also requires
  `PlayerController.appliesSubtitleStyle`. Use the ViewModel's
  `subtitleStyleable` for shared and TV controls, picker auto-close and the debug row.
  See [subtitle delivery](subtitles.md#selection-and-delivery) and
  [styling](subtitles.md#quality-tracks-and-subtitles).
- Keep **Use playback default** separate from explicit **Auto**. The
  former clears only the player choice and names the effective policy
  and general/VLC setting on a second line. Explicit Auto alone authorizes
  automatic quality lowering. Inherited Auto offers manual player choices.
  Use a dedicated inherited-row sentinel and mode/bitrate identities for
  explicit Auto, Original, canonical Fixed and off-ladder Custom Fixed.
  Keep row order, selection, replanning and dismissal independent of identity.
  New playback resolves defaults again.
- Movie and concrete-episode Detail lists OpenSubtitles search after Off,
  Jellyfin tracks and installed assets. Show release name, language, format,
  hearing-impaired/forced flags, trusted status, rating, downloads,
  availability, progress, errors and quota/reset data. Keep dismissal
  available during install. Detail supports switch, replacement, deletion
  and sync retry. In-player pickers list installed assets and omit search.
  See [install and late selection](subtitles.md#direct-opensubtitles-and-local-subtitle-assets).

## Seek bar

Keep approximate constant-bitrate seeking disabled without a demonstrated need.

- **[all]** Taps/scrubs commit on release (`onValueChangeFinished`), not
  continuously.
- **[Android LibVLC]** `Event.Buffering` is a cache-fill percentage over a
  dynamic native duration, not milliseconds. Keep `bufferedPositionMs` at the
  playhead and draw no secondary track; the raw percentage is diagnostic-only.
  Never substitute a `--network-caching` estimate.
- **[all]** Draw buffered progress and show a trickplay thumbnail only while a
  user-driven scrub or pending seek target is active, and only after that
  target's current sprite sheet loads successfully. Merely focusing the seek bar
  or displaying the live playback position never requests or shows a preview.
  Missing or invalid metadata, loading, and image failure render no preview
  chrome; a later scrub session or tile identity may retry the request. A
  successful sprite is drawn at its full tile-grid extent through a clipped
  one-thumbnail viewport; parent layout constraints must not shrink the sheet
  before applying the crop. Release diagnostics distinguish unavailable
  metadata, loading, success, failure type, decoded dimensions/source, and crop
  coordinates without media, account, server, URL, or credential identity.
- **[tv]** A committed seek retains its exact target thumbnail until the
  player's resulting loading/buffering recovery ends. If the target was already
  buffered and no recovery transition begins, a short bounded handoff clears
  the retained preview. The thumbnail is horizontally centered over the target
  where space permits and clamps within the seek-bar width near either edge. A
  shallow pointer uses three quarters of a player option button as its maximum
  width and bends from the clamped thumbnail toward the exact seek position.
  Its base narrows near a hard endpoint so the edge-facing side remains compact
  instead of curling into a broad hook, without materially increasing the scrub
  section's height. When recovery releases the target, the thumbnail and
  pointer fade out in place before the preview space disappears.
  Non-null target changes share one animation identity so held D-pad steps move
  immediately; an item identity change disposes the old animation immediately.

## Hold-to-seek (TV D-pad/media keys, desktop keyboard)

- `HoldSeekAggregator` keeps a UI-local pending target. Initial press
  steps 10 s; every second repeat advances. Start with 10 s steps, then
  grow geometrically after the ramp threshold with a duration-scaled cap.
  Unknown duration never accelerates. Skipped repeats count as activity.
  Show the pending position, label and thumbnail. Key-up commits one
  `seekTo` and one `TimeUpdate`.
- `HoldSeekTimers` final-commits and closes a lost-key session after 600 ms
  before first repeat (Android starts around 400 ms), then after 300 ms of
  repeat silence. No cadence tick follows final commit. A session-keyed
  2 s cadence catches up during holds, rebasing at the commit and keeping
  the ramp.
- Direction reversal rebases at the pending target and restarts the ramp.
  Play/Pause, SELECT and Space commit before acting. BACK/Escape cancels.
- `HoldSeekController` reads `playbackItemId` synchronously from the
  ViewModel on start. Null refuses the hold. Final, watchdog and cadence
  commits require the same item. Leaving Content or disposing cancels.
- `startQueueSwitch` clears `Content.playbackItemId` before planning
  suspends and cancels `replanJob`. Only playback-start `installPlan`
  with `stabilizesQueueSwitch = true` restores it. While unset, refuse
  in-item seeks and [other in-item changes](playback-runtime.md#retry-or-change-an-unsettled-queue-item).
  Previous at or past five seconds is seek-to-zero, including on refusal.
  Previous below that threshold, Next and queue rows keep traversal.
- On desktop, `pointerScrubActive` from `SeekSlider` press/release/cancel
  disables keyboard seek. A pointer press cancels a hold without committing.
  The window bridge reveals and keeps controls alive from first LEFT/RIGHT
  key-down.

## Segment skip policies

- Each known media-segment type (Intro, Outro, Recap, Preview, Commercial) has a
  per-server `SegmentSkipPolicy` in `PlaybackPreferences`
  (`AutoSkip`/`Ask`/`Ignore`, default Ask; unknown persisted names fall back to
  Ask). Unknown segment types are always Ignore. Preferences resolve once per
  playback start; mid-session settings changes apply from the next start.
- `Ask` surfaces the segment through the derived `Content.skipPromptSegment`;
  both players render the Skip button from it while `currentSegment` remains the
  unfiltered truth (the Outro-based Up Next window logic is unaffected by
  policy).
- `AutoSkip` seeks in-item to the segment end through the normal `seekTo` path,
  **once per segment identity (type+start+end) per item playback session**, only
  while `Playing` with settled queue identity. Queue refusal happens before
  recording the once-per-segment key. Resuming or seeking into an auto segment skips it once;
  seeking back into an already-skipped segment never re-yanks; the session set
  clears on each playback start (including queue advancement). Auto-skip never
  calls `playNext`, never opens Up Next early, and cannot bypass the Still
  Watching gate — completion always arrives through the normal path.

## End of playback

- `PlayerViewModel` emits `playbackEnded` only at true end-of-queue
  `Completed`. Close once through the guarded path. Mid-queue completion
  advances through the queue policy. Derive chronological season/episode Up
  Next when episodic playback lacks a usable explicit queue.
- Mobile [Kids single-asset playback](kids-viewing.md#single-asset-kids-playback)
  skips queue derivation and auto-advance. Keep the completed asset displayed
  for explicit Replay or another card selection.
- Failed or aborted playback that never started preserves Continue Watching.
