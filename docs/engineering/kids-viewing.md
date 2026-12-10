# Kids Viewing Engineering

<a id="why"></a>
## Kids Account Playback

- `Session.maxParentalRating` and its stored projection retain Jellyfin's nullable
  `MaxParentalRating` from the shared password/Quick Connect mapper. Values 0..7
  enable the mobile Kids presentation; null, negative, and higher values use
  normal playback. The US TV-Y7 and TV-Y7-FV limits both use score 7. This selects
  presentation only: library assignment and content restrictions remain server
  responsibilities, and `EnableContentDownloading` remains independent.
- On mobile account-subtree entry, one best-effort current-user read captures
  the session and boundary epoch and validates response identity. Failure keeps
  the saved rating; successful null clears it. The guarded same-boundary commit
  is owned by [account lifecycle](accounts-and-persistence.md#account-boundary-and-lifecycle).
  There is no polling. Eligibility is captured at the next Player route entry,
  so a refresh never changes an active video's layout. Old envelopes default to
  null offline until a successful refresh or login.
<a id="kids-catalogue-and-history"></a>
### Build the watch catalogue

- Capture one session and epoch for accessible video libraries. Exclude Music
  and system views. Request only Movie/Episode card fields in bounded
  recursive pages ordered by SortName ascending. Stop on raw page size and
  deduplicate IDs.
  Concurrent edits and equal sort names remain best effort. Discard partial
  loads on failure. `DiscoveryCache` stores only complete successful
  catalogues in a distinct account-scoped RAM key. Callers reject stale
  returns. No recommendation, Similar, Suggestions, Next Up or random
  endpoint feeds the page.
- Shuffle off Main. Keep the current video in the pool but hide its card.
  Preserve order through playback and layout changes in one list. Skip history
  requests, history shelves and inferred recommendation categories. Only
  artifact-unavailable errors remove a local card. Decoder and backend failures
  leave downloaded files valid.
- An accepted external Play request selects remote or offline mode. Same-mode
  requests keep the shuffled pool. Entering offline mode invalidates and cancels remote loading
  and projection. Returning to remote mode reloads the catalogue.
- For explicit offline entry, use current-account Completed Movie/Episode
  records whose artifacts pass `GetOfflinePlaybackPlanUseCase`. Recheck tap
  and explicit retry, and invalidate missing or changed generations. Use the
  newest valid download per item and keep surviving cards ordered as progress
  changes. Snapshots carry no artwork. Make no catalogue or history request.
  A failed remote catalogue may show this qualified local pool if download
  permission allows it. There is no connectivity monitor or remote fallback.

## Single-asset Kids playback

`PlayerLaunchPolicy` defaults to normal playback. Qualifying mobile routes
choose `KidsSingleAsset` and suppress incoming/derived queues, playlist metadata,
Next/Previous/Shuffle, Up Next, auto-advance and still-watching countdowns.
Recommendations stay outside the queue. Completion settles reporting and leaves
the video ready for Replay.

### Retain the player across browsing

The account shell owns one Kids session and its ViewModel store. A Player
route transfers the complete request once and pops its own entry. Browsing,
minimizing and restoring keep the same PlayerScreen, native surface and
platform effects. Constructor arguments describe the first request. Later Play
actions use explicit acceptance, even for the same title with new options.
Close or account exit clears the store. A new session has a fresh identity so
stale callbacks cannot close it. A normal Player route clears Kids first.

### Install or replay the selected asset

Use release-first installation. An external request waits cancellably at the
installer mutex, releases it, then checks freshness and dispatches without
another suspension. New requests, accepted selections, stop and disposal
invalidate older waiters. Invalidate outgoing seek, plan, source and track state
and settle reporting before installation. Preserve accepted resume, source,
audio, subtitle and offline restart intent through planning failure and Retry.
Use controller position on Retry only after that asset has played.

Start remote cards at zero and ordinary local cards at saved resume. Replay
starts from zero, including the effective input to offline planning, without
erasing durable progress. Preserve that intent through Retry until the matching
asset plays. A new target or disposal clears it. Online Replay keeps meaningful
source and track choices without making them [explicit preferences](playback-runtime.md#error-and-audio-recovery).
Offline Replay retains valid audio and subtitle choices from the download,
including a matching sidecar.

## Kids watch page

- Eligibility and account freshness follow [Kids account playback](#kids-account-playback).
  Presentation is selected at Player route entry and retained for the active
  session on Android/iOS phones and tablets; TV and desktop keep normal playback. There is no app toggle, Kids
  home redesign, parent approval, or viewing timer.

### Size and animate the video

- Follow the [touch mockups](../design/kids-mode/player-mockups/README.md) for
  video and control placement. Use the grid below in place of carousels or a
  featured first card. Portrait gives video the full width above the grid.
  Landscape puts video left of a fixed, vertically scrolling recommendation
  region based on window orientation, independent of the 840 dp tier.
- Fit source aspect inside a 16:9 viewport. Center it in fullscreen/PiP
  without replacing the native owner. Animate fullscreen entry/exit over
  250 ms with recommendations sliding/fading away and back. Rotate over
  500 ms around the destination pane center, with recommendations moving
  beneath the video. Animate center and size separately and retarget rapid
  toggles from visible geometry. Read animation and drag values during
  placement. PiP places directly. Geometry changes never restart or replan.
- Consume the top safe-drawing inset once above inline video. Apply cutout
  and navigation insets to controls and recommendations without widening video
  margins. Leave landscape bottom system space clear. Fullscreen hides native
  bars and keeps safe control insets. Follow live system-bar spacing.

### Render the watch grid and controls

- Show a compact single-line title below portrait video and below landscape
  video when height permits. Put one More to watch heading over one vertically
  scrolling adaptive grid. Project the shuffled pool off Main. Adapt columns
  to width and tile-size preference. Give equal-width tiles 16:9 art and one
  ellipsized title line. Show the duration badge only when known. Extra metadata
  rows must not increase tile height. Keep scroll position through orientation
  and fullscreen changes.
- Center a compact preparation/buffering indicator even with hidden controls.
  Show Play/Pause/Replay there only after loading. Use shared typed recovery
  for terminal failures without a Play action. Omit custom center controls
  in PiP. Media buttons follow shared play-intent and Replay rules.
- Overlay Back/options at the top and elapsed time, seek, duration and
  fullscreen in one bottom row. Use the theme accent for the primary button,
  readable timestamps on bright video and targets of at least 48 dp.
  Keep existing Audio, Subtitles, Quality, recovery and permitted Downloads
  actions. Open options suspend auto-hide. Inline gestures leave grid
  scrolling alone. Avoid social and duplicate below-video controls.
- Use shared audio, subtitle and backend banners/timeouts. Dismissed audio
  warnings return on control interaction and leave a glyph with hidden
  controls. Gesture HUDs use the shared timeout.

### Change watch mode with a drag

- On inline video, drag up for fullscreen or down to minimize. The minimize
  button does the same. Drag fullscreen up or down to return. Latch direction
  after touch slop. Follow the finger up to 50% of watch-screen height, even
  when that moves video off-screen.
  Commit at 20% of the pointer-down viewport height in the active direction
  using final release displacement. Short or cancelled drags animate back.
- Start on video only. System edges and overlay controls keep input ownership.
  Rotation, PiP and external fullscreen changes cancel dragging. Inline taps
  toggle controls, with no double-tap seek or hold speed. Fullscreen keeps
  tap, double-tap seek and hold speed. Disable brightness/volume swipes
  on both sides and leave the native brightness controller unacquired.

### Dock and restore the mini-player

- The 16:9 mini-player first docks bottom-right and later retains the chosen
  corner. Every phone and tablet prefers 40% of the usable width, with a soft
  limit of 50% of the usable height. The minimum width is 240 dp, never below
  the width needed for two 48 dp touch targets and their 8 dp insets. This minimum
  overrides the soft height limit; the usable window bounds always take precedence.
  A 360 dp phone with 336 dp usable width produces 240 × 135 dp of video,
  about 71% of that usable width. Proportional growth starts above 600 dp usable
  width when height permits, with no fixed maximum. Play/pause moves from center
  to start when needed to avoid the inset close target, including during the
  minimize animation. The close
  target sits 8 dp inside the video; native visibility still needs device validation.
  Drag follows the finger and settles to the nearest corner; rotation
  and keyboard changes clamp it inside safe drawing, rail and bottom-bar bounds,
  taking the largest inset at each edge. Placement reads drag/animation values.
  Only the video rectangle receives player input while minimized. Tap restores
  the watch page without relaunching; local controls provide play/pause, Replay
  and close. Loading stays visible. Expanded playback covers the browse screen
  and excludes it from accessibility and focus; minimizing makes it available.

### Leave the watch page or enter PiP

- Expanded Back returns within or closes a picker, exits fullscreen, then stops
  and clears the hosted session. Minimized Back belongs to browsing. Close and
  background/PiP stop never pop a browsing destination. Settings/Downloads
  actions stop and clear the session before opening their existing destinations.
  Blocking errors and mandatory recovery reopen the watch page. System PiP uses
  the full video canvas without custom controls, restoring the prior in-app mode
  on exit unless recovery requires the watch page. Native PiP/background policy
  remains unchanged; small-layer iOS auto-PiP needs device validation.
- Offline cards use saved snapshot metadata and artwork. Legacy downloads and
  missing images use placeholders; cached remote thumbnails do not imply offline
  availability. Download permission and artifact qualification remain governed by the [download contract](downloads.md#downloads-and-offline).
