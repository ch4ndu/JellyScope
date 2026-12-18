# Android TV Screen Behavior

See the [documentation map](../README.md) and [user guides](../USAGE.md).

<a id="why"></a>

## Detail / series screens

- Entry focuses primary Play/Resume. Version, audio, and subtitle dialogs trap
  focus on the current or first option and restore the opener on Back.
- Download dialog options scroll at full row height; Cancel and confirmation
  stay outside the scroll region.
- Detail subtitle search follows Off, Jellyfin tracks, and installed assets.
  Language, results, progress, errors, quota, close, delete, and retry are
  D-pad-reachable. Search replaces the track dialog and restores the subtitle
  action when closed. Player pickers contain installed rows only; passive notices
  are not focus targets.
- Detail action buttons use 12/6 dp padding, wrap width, pill shape, and one fixed
  row height whose children fill it. Labels do not clip. D-pad Version/track
  choices with at least two options are compact action buttons that expand to a
  capped, ellipsized current label plus arrow; the modal shows full labels.
  Version is omitted with zero/one source; track omission/static-text rules stay.
- If refresh removes the active Version choice or action, close the dialog and
  restore the surviving Version action or Play/Resume. This applies to movie,
  concrete episode, series, and season.
- Buttons are dark raised surfaces at rest and solid white with dark content only
  while focused. TV Material setting toggles are one focusable `ListItem` with a
  non-interactive trailing `Switch`, using the JellyScope palette.
- Play reads "Play"; Resume reads `Resume from <pos>` with time-left below.
  Favorite/Watched toggle labels and icons with state and remain focusable during
  an in-flight write, while click is gated.
- Episode metadata starts with series and S/E label in Detail, Home hero, and the
  player top bar.
- When available, Detail may show clear-logo title, italic tagline, studio,
  Trailer, IMDb/TMDb, and resume progress. External-link chips stay
  compact/desktop-only. Person cards keep poster width with a 3:4 portrait.
- TV lazy text containers use wrap content, bounded lines, and padding, never a
  fixed height. Hero title uses at most two lines and overview three. The
  Detail/Series list uses `heroTopInset`; entry and the rising edge of any action
  row focus animate to item zero so the complete hero remains visible.

### Related shelf focus

On D-pad entry, vertically center the Cast or Related ribbon, including its
title. Leave enough space below the last ribbon to center it. Moving between
cards in the same ribbon keeps the vertical position steady. On return,
reveal an offscreen ribbon before restoring its card.

Give each rendered non-empty Related shelf a stable D-pad focus and scroll group.
Traverse them in render order and use the Detail-family dead zone for horizontal
visibility. Follow the [shared order and four-shelf cap](api-and-caching.md#related-shelves)
and [UI layout](ui.md#related-shelves).

## Season screen

- Keep season tabs visible. Initial entry may focus the first episode at item
  zero; season changes preserve tab focus and vertical scroll.
- Reserve stable lines for focused episode metadata: title two lines and overview
  three, ellipsized. This is not a fixed-height lazy text container.
- Up from episodes targets the selected season tab, which scrolls into composition.
  Horizontal episode/cast motion uses the shared dead zone and does not move the
  vertical list.
- Episode strip, episode actions, and cast focus are keyed per selected season.
  Season changes reset that state and the next action target to Play. Loading
  stays in the episode area; the header and overview remain composed without
  a route transition or new entry.

## Player

- Controls auto-hide after five seconds of idle playback; every key press resets
  the timer. Reveal focus is Play/Pause, except Left/Right seek reveals the scrub
  bar and picker return restores its opener. Hiding clears that return target.
  Up or Down reveals controls without navigating the exiting overlay.
- Consume dedicated media keys at the root in every player state, including
  pickers and loading/error. Rewind/Fast-forward seek. Play and Pause set
  playback, Play/Pause toggles, and Next advances. Previous seeks to zero at or
  past five seconds. Below that threshold it can select the prior item. Stop follows
  stop-and-back. These keys never activate Skip. Browse Play starts a playable
  tile at its resume position. Other tiles ignore Play.
- Pickers own normal navigation while root transport keys remain active. Closing
  track, quality, Chapters, Speed, Subtitle Style, Resize, or backend menus restores
  an attached opener, otherwise Play/Pause.
- Audio is available with at least two tracks or timing support, keeping Offset
  reachable for one track. Subtitle is available with at least one track because
  Off is another choice. Chapters appears only with chapters. On menu open,
  focus and reveal the currently playing chapter once; distinct chapter-index updates change
  selection without moving focus. Invalid open menus close and fall back safely.
- Subtitle Style appears only for active local-text rendering, never Off, Unknown,
  or burned/transcoded subtitles. Installed subtitle selection is response/native
  confirmation-authoritative, not inferred from codec. Replans retain installed
  plan truth until replacement; stale confirmations remain pending. Exact late
  confirmation may activate. Local activation failure shows a token-keyed,
  passive six-second server-rendered fallback banner without focus or scrim.
- Keep health and recovery notices bottom-center above overscan or visible
  controls. Leave focus in place and keep every action reachable. When a
  focused notice is removed, reveal controls and return focus to Play/Pause
  (the root if a modal is open) after a short delay. One `withFrameNanos` is
  insufficient. An invoked action waits for that handoff if focused and runs
  immediately otherwise. Re-arm auto-hide afterward. PiP defers
  interactive recovery replans.
- Recovery actions and stream-change authority follow
  [runtime policy](playback-runtime.md#error-and-audio-recovery). Send the
  supplied semantic events to the ViewModel. See [quality semantics](playback-policy.md#quality-semantics)
  and [native tvOS presentation](tvos-ui.md#native-tvos-screens).
- TV follows the shared
  [player overlay-layer order](ui.md#player-overlay-layers); each TV surface
  selects the layer assigned by that UI contract.
- <a id="player-trickplay-preview"></a>The seek bar shows buffering and a gray thumb at 75% size.
  Focus thickens the bar and shows a full-size white thumb. Down returns to Play/Pause.
  Trickplay starts only for a pending seek. Show a frame only after the current sprite tile loads. Draw the full
  sheet with uniform aspect-fit scaling, centered and clipped to the selected
  frame. Keep that frame through seek loading/buffering, then fade it in place. Clamp horizontal tracking and use
  a shallow pointer that narrows near edges. Item changes dispose old preview.
- Play/Pause and overlay controls use translucent dark circles at rest and white
  with dark glyphs when focused.
- Align the video badge below the clock at the top right, or at the top when
  the clock is off. Offset Skip below either without reparenting its focus node.
- Debug toggles a persistent, non-modal, non-focusable top band. It has no scrim,
  close row, or Back behavior and stays above transport controls. It renders only
  shared [debug rows](ui.md#debug-rows) in two columns. Keep refresh matching
  out of the projection.
- Back closes the innermost local menu, picker, or Up Next before the main overlay.
  Back hides the main overlay in every playback state; the next Back exits.
- Loading/Buffering use a white arc without text or scrim. `AdaptiveSpinner` uses
  `withInfiniteAnimationFrameMillis`, not tween-based infinite transition, so TV
  system animation scale zero cannot freeze functional loading feedback.
- LibVLC seek and non-zero-resume buffering remain until the clock advances after
  its initial target jump. A delayed probe does not clear a stalled spinner;
  repeated native buffering callbacks are coalesced.
- Non-fatal audio loss shows a passive six-second notice and persistent audio-off
  glyph without focus/input changes. Fatal errors retain Retry/Cancel and primary
  focus.
- Lifecycle `ON_STOP` stops playback, reports progress, and pops Player; relaunch
  returns to its origin. `MainActivity` remains `singleTask`. True queue-end
  `playbackEnded` exits once; raw Completed may advance queue or wait for Still
  Watching.
- Display refresh matching is default-off and uses plan frame-rate metadata only.
  It preserves resolution, classifies exact/integer/2.5x matches, and resets mode
  on stop/back, lifecycle stop, queue end, fatal error, setting disable, invalid
  metadata, or disposal. It never changes Jellyfin planning or becomes a debug row.
- With a queue, exactly one page below the scrubber shows controls plus Up Next
  hint or the Up Next ribbon. Down/Up swaps pages and focus; Back dismisses the
  whole overlay. Each reveal starts on controls. Selecting a queue tile stops the
  current item before planning the selected item; mark the current tile. Page
  visibility follows authoritative `controlsVisible` state. Episode badges use
  Jellyfin season/episode numbers, and metadata never falls back to a raw ID.
- Segment Skip appears only for matching Ask policy: Intro/Recap use Skip Intro,
  Outro/Preview Skip Credits, Commercial Skip. Ignore hides; AutoSkip seeks once
  per segment/item while Playing; unknown types hide. With hidden controls,
  Select/Enter/Space activates Skip; dedicated Play/Pause remains transport.
- Left/Right and Rewind/Fast-forward hold-to-seek maintain an item-bound pending
  target with duration-scaled acceleration. Each second repeat advances it;
  key-up commits one seek through the shared watchdog/cadence contract. Mid-hold
  Play/Pause/Select commits first; Back cancels then dismisses; item change drops
  the hold. Root preview handling owns key-up. Up Next has no pending-target UI,
  so Rewind/Fast-forward commit per press there.
- Up Next may appear near the end, but countdown starts only at Completed. Play
  Now hides controls before switching. Not Now dismisses/cancels only the current
  item. New item, queue position, or generation re-arms it. After the auto-advance
  threshold, Completed waits for Still Watching. Snapshotted autoplay uses
  disabled, immediate zero, or configured positive delay (default ten seconds);
  stale identity cancels countdown.
- Audio/subtitle Offset is one row inside its track picker and appears only when
  supported. The nested panel returns to that picker, shows cumulative value,
  uses 50/250/1000 ms steps and Reset, clamps to +/-20 seconds, and preserves
  focus. ExoPlayer, mpv, and LibVLC audio support both signs; mpv and LibVLC
  subtitles support both signs. Media3 subtitle is positive-only with negative
  controls hidden and an explanation. Persist the applied post-clamp value per
  key/source when the latest adjustment flushes.
- Trap focus in the remote backend modal. Follow policy order, omit Auto and
  disable current/unavailable rows. Focus the first selectable row or Close if
  none. Back and planning failure restore the opener. Update every exhaustive
  branch when adding a `PlayerPicker` value.

## Grid (View All) screens

- Stable IDs preserve focus, while click/Play callbacks capture current complete
  card data so same-ID refreshes update playability and resume state.
- Entry and return request grid focus. Back restores the exact card across View
  All, Library, Collection, Discover, and Find. Reveal an off-screen target; a
  missing target uses saved semantic position then first child in the same group.
- Restore paging stops when saved position is covered or no more items exist; it
  does not page indefinitely for a missing ID. Library, Collection, and Person
  pause automatic restore paging on page error while preserving target and
  `hasMore`.
- Focus-memory reads are entry-only and untracked inside entry effects. D-pad
  movement must not invalidate the grid. Entry targets a real card, never only a
  `focusGroup` node.
- Down from Shuffle/Sort enters the grid; Right from drawer enters the grid.
  Root Back closes sort first, otherwise leaves the screen.
- Picker selection restores its button synchronously, then applies sort/filter
  while keeping that button focusable through reload. A grid-scope reset opens a
  no-autofocus window so recreated content cannot steal focus. Sort application
  returns content to the top. Back restoration occurs through root interception
  and the picker-open effect.
- Movie Library offers focus-stable Shuffle All and conditionally exposes
  Bitrate; shows expose Last Episode Added. Passive text reports empty/failure.
  Sort persists per server/row or server/library; filters do not. TV shuffle
  queues are route-local and clear when Player exits.
- Grids use center-pivot vertical Mario scrolling and four-edge focus-scale
  padding. `TvGridFocusNav` routes Up/Down by index and column count, clamps
  partial rows, consumes movement past the last row, and excludes loading/Retry
  from media indices. Top-row Up leaves toward the explicit header target.
  Approaching the end pages unless latched by error; error navigation reveals
  Retry and returns to the originating media item. Person ribbons follow the
  same Retry-return rule.

## Library

- Drawer library tiles open Library, never Detail. Library cards are kind-aware:
  movie -> Detail, series -> Series, folder -> nested Library; Play starts a
  playable card.
- Movie/show hubs expose Recommended and Library, defaulting to Recommended.
  Other types expose Library only; Discover owns Genres and Collections. Right
  from rail enters the selected view's content, including on first entry; Up
  from its top content row reaches the selected Recommended/Library button.
  Down from that button enters the view's content.
- The selected library name is not repeated. Library view uses one persistent
  chrome row for inner tabs, count, optional Shuffle All, Sort, and Filter.
  Sort/Filter exist only in Library view. Chrome draws only for chrome/first-row
  focus, but remains composed, measured, semantic, focusable, and space-reserving
  while visually hidden for lower rows or rail focus.
- Tabs are one stable focus group while only the body swaps. Entry and dismissal
  resolve current actions at invocation. Down enters first card, Retry, or status;
  content autofocus never overrides a tab/control. Sort/Filter use opaque focus
  traps and retain opener focus throughout reload.
- **Show library grid hero** controls media previews in Home, Recommended,
  Library/Favorites, Collections, View All, Discover media and Requests feeds.
  Find, facets and connection/setup screens have no preview. Detail and person
  headers remain independent.
  Preview selection starts with actual card focus, not the first loaded asset;
  subsequent changes settle before updating artwork. An unselected title stays
  empty. Artwork and ambient tint extend behind foreground content without
  adding height. Disabling previews removes artwork, tint and reserved height
  without resetting focus or scroll. Constrained grids reserve room for the
  complete card and labels before allocating hero height.
- Recommended reserves title-to-card focus room and uses one vertical scroll
  owner with horizontal Mario rows. Hero-constrained Library uses one indexed
  scroll owner to center the full card, including labels, in the viewport;
  its offset accounts for content padding and automatic focus scrolling is
  disabled. New navigation cancels the previous reveal and pending focus.
  Hero-disabled/full-height grids use base poster-centered Mario behavior.
- Library focus regions are inner tabs, Library-only actions, and grid. Tabs
  restore selected view; actions restore their stable key or leftmost available;
  grid restores stable item or first card. Right from the last tab enters actions;
  Up from actions returns to selected tab; top grid row Up returns to selected
  tab, never Sort. `TvGridFocusNav` consumes held-repeat overflow. Full-height
  grids explicitly reveal unattached targets and otherwise use their row policy.
- Remember last library view defaults on and restores an available view per
  server/user/library on next entry. Disabling it does not move the active screen.
  Loading/error states retain a route back to always-composed tabs.

## Find

- The on-screen keyboard drives query; tabs are All, Movies, Shows, Episodes.
  Empty query shows recent searches and Clear history with disjoint saveable keys.
- Explicit IME/recent submission cancels debounce and captures the complete
  request. Result focus waits for that request's terminal success; stale visible
  results cannot satisfy it. Error/empty/replacement consumes the pending intent;
  typing, clear, person selection, or tab navigation cancels it.
- Field focus only highlights/restores. Select/click opens the keyboard.
- The results container owns row-aware vertical focus scrolling. Result and chip
  rows explicitly own horizontal scrolling, so moving within a visible row
  preserves vertical position; Up/Down reveals the destination row.

## Downloads

- With permission, Downloads is a top-level drawer destination between Favorites
  and libraries. One session-keyed shared `DownloadsViewModel` lives in route
  scope; TV adds no queue, policy, or rail.
- Movie/concrete Episode Detail places Download in the primary actions. It opens
  the request dialog, existing transfer, or completed offline Player route.
- One focus scope owns Manage, conditional Resume, and each stable `DownloadId`.
  Resume is preferred while present. Initial loading parks focus; restore reveals
  its semantic target and falls through remaining controls when a row disappears.
  Left opens the drawer only from the first grid column; other columns move
  to the preceding card. Back opens the selected drawer destination.
- Standard asset cards open offline details with the normal hero and actions.
  Source, track, credit and chapter facts are display-only; Up/Down scrolls them.
  Back restores the card or nearest survivor after deletion.
- Delete requires confirmation and is disabled while leased; routine cleanup
  shows no in-use error. Queued offers Cancel only; Completed Play starts offline
  playback. Allocation accepts presets and bounded whole-GB input; Back leaves
  nested text editing before dismissal.

Transfer and storage semantics belong to
[Downloads And Offline](downloads.md#downloads-and-offline).

## Discover, People, And Collections

- Genres, Studios, Collections, Suggestions, and Upcoming tabs share one grid.
  Down enters and Up returns; right-from-drawer/re-entry uses the first visible
  composed card with tabs as fallback, never a lazy item-zero requester.
- Genre/studio opens filtered Library, collection opens Collection, and person
  opens Person with paged films.
- Person uses a fully composed `Column`: portrait plus first non-empty ribbon is
  section one, remaining ribbon section two. One explicit vertical scroll owner
  keeps section one at offset zero and minimally reveals section two. Ribbons use
  minimal horizontal visibility. At Large tile size, the portrait takes priority
  over first-row labels below the fold.

## Settings And Authentication

- Advanced playback includes **mpv video output** with **GPU (default)** and
  **Direct MediaCodec** choices when mpv is available. The dialog describes
  capabilities and next-session application without device-test anecdotes.
  Selection persists through the device settings store and restores focus to the
  opening tile; Back dismisses without changing the preference. The Resize menu
  for direct output explains its limitation and offers Close instead of ineffective
  Fit/Fill/Zoom choices. See the [output policy](android-playback.md#android-mpv-backend).

- Quick Connect shows a large code and polls without rendering/logging its
  Secret. Settings supports switch/add account, Logout, and playback preferences;
  TV has no per-account Sign out.
- `TvSettingsTileId` owns inventory/order. Account, Appearance, Playback, Skip
  segments, Advanced playback, Services & About and Diagnostics remain fully
  composed horizontal rows in one vertical scroller, without a separate page
  title. The vertical progress indicator is non-focusable. Every tile, including
  read-only details, is focusable; do not duplicate inventory in rendering code
  or guides.
- Fixed-size focusable tile circles hold only the glyph; stationary centered
  single-line title/value sit below. Each row owns its horizontal scroll state.
  Focused overflow marquees; unfocused text ellipsizes. Border/glow/zoom affect
  only the circle, with fixed reserve so metadata does not move or clip.
- Rail entry retries the last focused tile, using Server before any tile has
  received focus. Each ribbon remembers its last focused tile for the lifetime
  of the screen. Up/Down restores the adjacent ribbon's remembered tile, or its
  first tile before any item has received focus there. Memory updates only on
  actual focus. A pure grid resolver moves exactly one column horizontally,
  sends Left from column zero to rail, and consumes other outer boundaries.
  Row-aware and horizontal Mario policies own scrolling; geometric search does not.
- <a id="settings-scroll-preservation"></a>Preference updates preserve the live Settings scroll position when content
  height or label measurements change. Clamp to current bounds. Apply initial
  scroll fractions only when positioning inspection previews.
- Trap focus in one centered window-backed dialog. Focus the current enabled
  choice, primary action, or text-only content fallback. Consume boundaries,
  apply Select once, and cancel without writing on Back. Use a non-focusable
  `Back to cancel` footer in place of Close/Cancel. Restore the exact opener on
  disposal. Keep unavailable choices focusable with explanations. Show missing
  capability as Unknown.
- Switch Users lists accounts and marks active, or instructs adding an account.
  Add account opens credentials with the first account's server URL prefilled;
  Logout is the only sign-out surface. TV signs out all accounts. The
  [launcher removes the active account](launcher.md#finish-logout-and-account-removal)
  when another account is saved. Account, clear-subtitle, and refresh
  actions gate duplicates and keep progress/error in their dialog.
- All TV text fields use click-to-edit: focus highlights a non-editable display;
  Select mounts `BasicTextField` and opens IME; Done/Search/Next/Go or Back returns
  to display and hides IME. In login, server entry, and Add account, Next moves
  display focus to the following field without opening its IME; the last
  field's Go focuses the submit action, then submits. Password fields use the
  password keyboard; server URLs use the URL keyboard.
- Mask the device-global OpenSubtitles key and retain it across Jellyfin logout.
  Clear downloaded subtitles independently of watch state.
- Follow shared settings and resources. [Android backend policy](playback-runtime.md#backend-selection)
  owns order and availability. Omit Auto and apply changes next session.
  In-player quality also offers Use playback default with its inherited source.
  Read-only tiles open details.
- Settings chrome is palette-driven: cyan focus/selection and error for
  destructive confirmations. Focus zoom follows the preference (1.1 or 1.0).
  Theme glow matches launch/login at 4 dp spread and 14% accent opacity; theme
  choices show shared swatches. `TvDimens` owns geometry, TV resources own text,
  and the shared Settings vector set owns glyphs.

## Watch Next

- Only JellyScope TV publishes to Android Watch Next. Reconcile rows by
  Jellyfin item ID in WorkManager off Main on eligible foreground entry
  and playback stop. Target the TV Activity explicitly and
  [handle clicks on cold and warm entry](tv-ux-behaviors.md#playback-links).
- Launcher Home loads Continue Watching and Next Up directly from Jellyfin.
  A leftover launcher sync job cancels itself without touching TV's feed.
- On passive sync, stamp only new inserts so unchanged programs keep their
  engagement time and are not promoted as new activity.
- Persist Home dismissals per Jellyfin account across sync and switches. Clear
  them when erasing that account's data.
- JellyScope TV serves posters under `${applicationId}.watchnext.poster`.
  Only JellyScope TV and the current default Android Home app may open
  its files. Changing the default changes access.

## Mandatory mpv playback recovery

The [mandatory recovery decision](playback-runtime.md#mandatory-mpv-recovery)
uses a window-backed modal. Initial focus goes to the first enabled action in
Switch, Continue, Stop order. Transport keys cannot resume playback beneath it;
normal player Back navigation is available once Switch closes the dialog and
starts planning. Preserve the shared action and failure semantics.

<a id="home-media-card-geometry"></a>

See [Home card shapes](tv-ux-behaviors.md#tiles-and-cross-cutting-rules).
