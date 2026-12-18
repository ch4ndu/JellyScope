# UI And Compose Rules

Use this guide for Compose layout, shared screens, and player rendering.

## Edge Insets: contentPadding, Not Margins

Give `LazyColumn`, `LazyRow`, and `LazyVerticalGrid` edge `contentPadding`,
including focus-scale reserve, so content fills and scrolls under the inset
without clipping the viewport with outer `Modifier.padding()`. Static content
may use matching padding.

<a id="why"></a>

## Focus Geometry

Put interaction, focus, and semantics before the animated layer in D-pad
`FocusableBox`. Use stable unscaled bounds for relocation, accessibility, and
pointer hits so zoom cannot retarget scrolling. Scale art, border, and glow
together. Clip touch and desktop indication to the control shape.

## Theme And Resources

- Use the dark Ocean, Midnight, and Ember palettes from `JellyScopeTheme`.
  Shared UI reads `MaterialTheme.colorScheme`; TV chrome reads
  `LocalJellyfinPalette`. Full-screen roots and `SafeAreaContent` paint
  `LocalAppBackgroundBrush` through the system bars.
- Ocean uses `JellyfinBackgroundBrush` (`#12293D` to `#081420`), cyan
  `#22B8D4`, navy surfaces, white primary text, and blue-gray secondary text.
  Midnight uses charcoal/violet, Ember black/white/orange. Keep colors,
  typography, shapes, and reusable dimensions in the theme.
- Wrap only migrated components in the TV Material adapter. Their TV Material
  colors come from `LocalJellyfinPalette`.
- Keep the app background full-bleed. The player may use black. Logged-in
  Settings may layer `SettingsBackdrop` with the active palette and launch art.
- Put shared and TV geometry in their dimension tokens. Reserve inline `dp`
  for local spacing, one-off hairlines, and preview containers. Tune app-owned
  `TvDimens` for 1080p at 320 dpi, with about 16 dp margins, a narrow drawer,
  about 116 dp posters, 26–28 sp headlines, and 14 sp body.
- Size media tiles with `tileScaled()` and `LocalTileScale`. Shared uses
  `WindowWidthTier` and `TileSizeId`; TV uses `tvTileScaleFor`. Keep overscan,
  focus chrome, spacing, and other non-tile geometry unscaled.
- Localize visible text in shared or owning platform resources. Reuse the
  shared lazy code-native Settings vectors from canonical SVGs. Avoid runtime
  parsing, bitmap copies, Material substitutes, and parallel TV mappings.
- Replace `@android:` values in ported vectors under
  `ui-foundation/src/commonMain/composeResources/` with literals such as
  `#00000000`. A successful build can miss runtime parser degradation.

### Ambient artwork

- Use ambient gradients on supported TV browse heroes and Detail, Series, or
  Season. Shared touch/pointer Home uses the theme without an artwork request
  for ambient color.
- Extract Shared Detail color off Main. Cache by account, item, and selected
  artwork URL, including poster fallback. On owner or source change, cancel
  extraction and reject stale callbacks. Use the theme brush while waiting or
  after failure.
- Android reuses the successful display request and exact loader for a separate
  software decode at `Scale.FIT`, capped at 96 pixels per dimension. Keep
  authentication and encoded-cache identity without copying the display bitmap.
  Other platforms sample decoded Skia images.

### Logged-out Ambient launch exception

Use bundled art and `AmbientLaunchTokens` for shared and TV server entry and
login, independent of the logged-in palette and brush. Paint full-bleed with
`AmbientLaunchScaffold` and inset only interactive content. When discovery is
unavailable, hide it and Scan again. Show the manual-entry heading only on Expanded.

### Logged-in Android TV Settings backdrop exception

In the full-screen drawer underlay, layer the theme brush, one static
`launch_backdrop_landscape`, uniform dim, and palette scrims. Settings and
the collapsed rail expose the same backdrop. The expanded drawer is opaque.
Decode with `rememberSettingsBackdropImage` once per process off Main, using the brush
until ready. Reuse the bitmap on re-entry. Keep launch tokens, server artwork,
ambient extraction, and focused-setting state out of the backdrop. Update the
brush and scrims on theme changes without resetting scroll or focus.

## Product Layout

- Show available artwork, progress, watched state, availability, and selection
  metadata before Detail. Avoid nested cards and unrelated decoration.
- Fit text on phone, TV, and desktop. Support mobile labels and descriptions,
  scalable text, contrast, and usable touch targets. Keep actions available
  without hover.

## Adaptive layout and navigation

- Shared shells use edge-to-edge with `SafeAreaContent`. Android TV uses
  `TvSafeAreaContent` for fixed overscan. Keep full-bleed hero and player
  controls clear of system bars, cutouts, and home indicators. See
  [native tvOS layout](tvos-ui.md#native-tvos-screens) and
  [platform strategy](architecture.md#platform-strategy).
- Resolve `WindowWidthTier` once from actual width.

  | Tier | Shared layout |
  | --- | --- |
  | Compact, below 600 dp | Bottom bar |
  | Medium, 600–839 dp and Expanded, 840–1239 dp | Persistent rail, capped content, adaptive padding, wider heroes |
  | XLarge, 1240 dp and above | Persistent rail, full remaining width, and TV-style composition without D-pad behavior. Home starts with shelves and skips the touch featured carousel. |

- Reuse bottom-bar destinations on the rail. Toggle icons-only and
  icons-with-titles. Reserve the rail width and consume the start safe inset
  once so content padding cannot double the landscape cutout. Keep its state
  on navigation, scrim tap, pointer exit, and Back.
- Use adaptive TV-style bodies for Detail, Series, and Season where specified in
  [TV Layout](#tv-layout). Stack Person on Compact. From Medium, put the portrait
  or initial beside bounded name and overview at the adaptive inset.

## Keyboard and pointer input

- Use capability locals for input, fullscreen, resize, and transport. Keep OS
  checks out of common composables.
- Offer `softKeyboardDismissal` on Android mobile and iOS. The iPhone keyboard
  has no dedicated hide key. In Find, logged-out forms, and Add account, use
  IME Next before the last field. Go/Search submits
  after `rememberSoftKeyboardDismissal()`. Add account requires every field
  and prefills the first account's server URL, falling back to the current server.
- Apply `dismissKeyboardOnTap()` in the logged-in shell, logged-out scaffold,
  and Add account. An outside tap clears a focused `keepKeyboardOnTap()` field,
  including taps on buttons and the rail. Drags, cancelled touches, and
  unmarked fields keep focus.
- Desktop preserves click focus and uses Enter for the IME action. In Find and
  logged-out fields, `clearFocusOnEscape()` clears focus on the first Escape,
  leaving Back for the next Escape.
- Keep desktop popups, menus, and dialogs in the merged Compose canvas. Use
  the native OS save picker for document export.

## Settings layout and accessibility

- Fill shared Settings with one to four equal staggered columns after
  horizontal padding, using a 320 dp minimum and the shared gap.
- Use `themeSwatchColors` in the Compact modal sheet, wider dialog, and
  D-pad-focusable TV list.
- Show switch descriptions and spoken state with one toggle target. Omit
  visible On/Off values on switches and retain values on other rows.
- Fit consent text at larger font scales and in longer translations.
  Include it in the shared row and merged spoken label, or below the TV dialog
  title. Keep buffer size, preference errors, and save/upload results as status.
- Show only whether a secret is stored in row text and speech. Mask edits.
- Classify rows with a pure exhaustive `when` and give click semantics to
  actionable rows only. Settings has Back and title. Other screens keep the
  Settings shortcut.

## Detail actions and related shelves

- Keep the Series Audio picker and omit static Audio text beneath Start Now.
  Reload episodes alone when changing season. Preserve header, overview, scroll,
  and tab focus without repeating initial focus setup.
- Show Version on movie, concrete-episode, series, and season Detail only with
  at least two distinct valid sources. Use nonblank server names or localized
  `Version N` in stable server order. Use `TouchTrackDropdown` on touch and
  [TV focus behavior](tv-screen-behavior.md#detail--series-screens) on D-pad.
  Update the marker and source-owned fields together.
- Give external-link chips a decorative browser-handoff icon inside the centered
  label and touch target. Center the group on wider touch layouts, preserve
  Compact placement, and omit it on D-pad.
- Silent refresh retains overlapping Favorite/Watched changes, including
  completed writes, while updating unrelated metadata.

### Detail subtitle picker

See [picker rows and actions](player-interactions.md#choose-a-backend-or-track)
and [dismissal and late selection after install](subtitles.md#install-and-apply-a-local-asset).

### Related shelves

Render up to four projected non-empty groups (`RELATED_GROUP_DISPLAY_LIMIT`).
Follow [Cast-first data order and priorities](api-and-caching.md#related-shelves)
for rendering, focus, and scroll. Keep Episode's Next Up then Similar and
Series' flattened Related shelf. Follow [TV shelf focus](tv-screen-behavior.md#related-shelf-focus).

## Library views and actions

- Persist the content-sized library dropdown per server/user. If the saved
  library is unavailable, select and persist the first available one.
- Movies and shows default to Recommended and offer Library. Other types
  offer Library alone. Discover owns Genres/Collections. Create and load each
  inner owner on selection, retain scroll, and leave 16 dp below the Detail-style pills.
- Movies offer Shuffle All and Bitrate, shows Last Episode Added. Shuffle
  respects filters, reports empty/failure in a passive snackbar, and retries
  on another press. Jellyfin provides no timestamp for date-favorited sorting.
- Shared Library omits the TV grid hero. `Remember last library view` defaults
  on and restores per server/user/library on next entry.
- Overlay the shared grid/list end-edge scrollbar with a 48 dp interaction
  lane, 96 by 8 dp thumb, hidden track, proportional item/row progress, drag,
  jump, and accessibility actions. Keep it positional and omit it on TV.

## Browse refresh and pagination

- Silently refresh server-backed roots on re-entry. Retain content and
  deduplicate work. `OnResumeEffect` follows the current lifecycle owner,
  invokes the latest callback on `ON_RESUME`, and removes its observer.
  New loads or filters invalidate older refreshes.
- On later page errors, Library, Collection, and Person keep cards and offset.
  Stop automatic paging from viewport, focus, and restore until Retry, which
  reuses the failed offset. Keep first-page error behavior.
- Count consumed Library rows separately from unique cards, including
  discarded rows. Advance through at most three consecutive full pages
  without new cards, then offer Retry at the next offset. Keep failure on re-entry.

## Seerr Requests

- Follow Library header, inner navigation, and card geometry. Hide Requests'
  top-level chrome in detail. Use an adaptive artwork-led detail and explicit
  multi-season selection, with standard Cast and Similar ribbons.
- Use shared semantic symbols in every theme. Solid green means available,
  half orange partial, white outline absent, and question mark unknown.
  Label symbols for accessibility and explain them in detail text. Keep focus
  and selection distinct, including season checkmarks.
- On TV, use Jellyfin's expanded backdrop and left fade at every width. Keep
  availability explanations white. Left on the first season retains focus.
  See the [Seerr user guide](../user/seerr.md).

## Image sizing and quality

- Decode cards near draw size with scaled tokens, density, shared buckets, and
  the canonical cap. Match request and decode geometry.
- Default to High on all platforms. Bound small Compose cards and avatars by
  tokens and Detail hero logos by layout. Keep explicit poster/wide targets
  and canonical 1280×720 hero art.
- Medium uses 75% of measured bounds per dimension and Low uses 60% (20% below
  Medium), capped at High. Apply reduced targets to downloaded art too. Use one
  `MeasuredAsyncImage` request with a layout-aware resolver in Compose and
  measured pixel ImageIO downsampling on native tvOS.
- Lower existing Jellyfin `maxWidth` to the reduced decode width when smaller.
  Follow the [size-qualified memory and encoded disk cache rules](api-and-caching.md#cache).
  Match TV Home prefetch to quality and measured hero bounds. Preserve trickplay
  sprites. Verify visual and performance acceptance on a physical device.

## Kids watch page

See [Kids viewing](kids-viewing.md#kids-watch-page).

## Downloads navigation and presentation

- With effective session permission, show Downloads after Find in the Compact
  Android/iOS bottom bar or wider shared rail. Follow the [TV drawer rule](tv-screen-behavior.md#downloads) on TV.
- Show Download on permitted movie and concrete-episode Detail. Start the dialog
  at Original and show valid Fixed rungs and track confirmations under the
  [download contract](downloads.md#admission-quality-and-artifacts). Review
  validates and shows the server estimate. Start queues. Replace failed preview
  or enqueue content with the specific reason.
- Open offline playback from completed Detail Download, offline details Play,
  or artifact-qualified Kids cards. Normal Play stays remote. See
  [offline admission and removal](downloads.md#offline-playback-progress-and-removal).
- Key account cards and actions by `DownloadId`. Use standard cards and normal
  platform detail layouts with saved metadata/artwork, local progress, and
  allowed actions. Show playback progress on completed cards. Restore card and
  scroll on Back. Exit safely on deletion or lost access. Wrap narrow actions and
  omit empty logo space. Use
  [saved artwork fallbacks](downloads.md#saved-metadata-and-artwork).
- Clear system navigation or the Compact bar with bottom content padding and
  follow the adaptive horizontal safe area.
- Distinguish Completed, Downloading/Finalizing, Queued, Paused/Blocked, and
  Failed. A Queued row only offers Cancel and advances through one transfer slot.
  Other rows expose valid Play/Resume/Restart, Pause, Retry, Cancel, or Delete.
  Confirm Delete, disable it during a lease, and surface `ArtifactInUse` on stale
  requests. Show a Resume-all interruption notice when any row is paused.
- With permission, Settings and Downloads show allocation, physical and reserved
  bytes, safe free capacity, over-allocation, current-account usage, and one
  anonymous aggregate for other accounts. Hide their identities and titles,
  avoid raw byte/bit units and cleanup promises. Edit allocation in
  whole GB. Label TV's action “Custom allocation…” and explain whole numbers.
  Manage opens Downloads.
- Refresh usage immediately and through one conflated worker with a 500 ms
  trailing request. Complete each I/O call without waiting for quiet. Compute
  sections sequentially on the injected work dispatcher and publish records
  and sections atomically while retaining command state.

## Player layout and fullscreen

- Android mobile hides bars for the entire normal player route, including
  loading and errors. Kids uses its actual fullscreen flag on toggle, resume,
  and PiP exit. Restore the captured window state on disposal.
- On iOS, forward that flag through the per-window SwiftUI status-bar and
  home-indicator bridge and clear it on disposal. Base fullscreen on the
  actual state, independent of loading, errors, and controls. Keep native gestures.
- Size normal Android video directly from its bounds. iOS centers its 500 ms
  viewport animation and lays out controls at the new safe bounds. PiP, TV,
  and desktop resize directly. Preserve the selected resize mode.
- Expose Kids fullscreen control only on its Android mobile and iOS watch
  page. Retain other iOS defaults and normal mobile/desktop control policy.

## Mobile subtitle clearance

- Normal Android mobile adds 160 dp (144 dp of controls plus a 16 dp gap)
  and the safe bottom inset while controls or pickers need clearance.
  Android TV uses its own geometry.
- Kids measures the bottom overlay inside video bounds. Clamp to the surface
  and count safe insets once. Both Android mobile paths add zero when hidden
  or in PiP. iOS/JVM accept the input without changing native placement.
- Apply user size to the renderer's local-text base.

  | Renderer | Base |
  | --- | --- |
  | Mobile Media3 | 16 sp |
  | Android TV Media3 | Existing fractional base |
  | Android mpv | 41.25 native scaled pixels |
  | Desktop mpv | 28.5 native scaled pixels |

  See [subtitle styling](subtitles.md#quality-tracks-and-subtitles) for authored
  ASS and Android TV appearance controls.

## Desktop player controls

- Use TV-style transport only at Expanded/XLarge with desktop capability.
  Compact uses the shared horizontal strip.
- Reserve measured group widths. Center Play/Pause while it fits, shift it
  clear of the sides, and scroll overflow horizontally without overlap.
- Keep separate resting/active seek and volume thumb sizes in `Dimensions`.

<a id="player-overlay-layers"></a>

## Player overlay rendering

Shared Compose and TV use `PlayerOverlayLayer` from back to front.

| Layer | Surfaces |
| --- | --- |
| Video | Native video |
| Debug | Debug only |
| Chrome | Controls, metadata, Skip, Up Next |
| Popup | Passive banners, notices, status glyphs |
| Modal | Pickers, menus, fatal errors, mandatory mpv recovery |

- Shared PlayerScreen hosts [mandatory mpv recovery](playback-runtime.md#mandatory-mpv-recovery)
  for normal and Kids playback. TV owns its
  [D-pad modal](tv-screen-behavior.md#mandatory-mpv-playback-recovery).
- Slide the top and bottom controls in from their respective edges and back
  out on hide. Show title, year, and series/episode metadata in the top bar.
  Android TV also shows the [video badge](tv-screen-behavior.md#player).
  With device-wide player clock on (default), end the
  bar with `rememberPlayerClockText()` in platform short style at minute
  boundaries. Desktop follows JVM locale, which may miss macOS's 24-hour
  setting. Kids omits the clock.
- Show Queue only with a playlist. Library Shuffle All's movie queue qualifies.
  Show Quality only with rungs. Reserve disabled
  styling for temporary unavailability. See [controls](player-interactions.md#controls-overlay)
  and [backend and track pickers](player-interactions.md#choose-a-backend-or-track).

### Player playback notices

- Dispatch supplied `PlaybackActionNotice` events through the ViewModel or
  presenter. Follow [runtime recovery admission](playback-runtime.md#error-and-audio-recovery)
  and [action policy](playback-runtime.md#credit-a-recovery-and-offer-actions).
  **Choose lower quality** opens the current player's quality picker. Show
  Settings only when supplied and keep Dismiss available. Hide interactive
  notices in PiP while runtime defers interactive recovery replans. Keep policy and
  persistence out of rendering.
- Beta playback warnings default off, including existing installs after
  migration. Server-scoped `playbackWarningsEnabled` applies at next start
  to advisory and actionable recovery notices. Bounded automatic recovery and
  fatal errors remain active.
- Use translucent black/white notice chrome. Keep existing audio, subtitle,
  fallback, and timed kept-playback banner styling. Distinguish failed
  planning from successful construction fallback.
- Keep health and recovery notices until dismissal, replacement, item/session
  end, or explicit lifecycle removal. Anchor them above safe insets when controls
  are hidden and above measured controls when visible. Bound their width and
  wrap actions. On Compact, give text and actions separate rows.
  Keep lists and placement inputs stable across playback and diagnostic ticks.
  Read live values at leaves.
- Double the Compact buffering spinner and stroke with player-specific tokens.

### Debug rows

- Desktop card uses 60% width and 60% height. Compact removes the 320 dp cap
  and fills player width. Wrap values without ellipsis and show bitrate in Mbps.
- Keep debug independent of notices. Use `playerDebugSections` as the sole
  shared/TV projection for ordering, labels, emphasis, and unavailable values.
  Render playback method/backend and server reasons, tracks/rendering,
  startup/rebuffer/audio, decode/buffer/bandwidth, and policy/cap origin.
  With no playback info, show only Unavailable and live Status. Keep richer
  facts out of the panel and follow [debug privacy](diagnostics.md#debug-overlay).
- Separate mpv codec description, observed engine path, unknown decoder
  component, and native decoded size. Use observed facts instead of configured
  hardware preference or surface dimensions. Label the target HDR, SDR,
  SDR with HDR input observed, or Unknown. These labels describe the renderer,
  while physical display remains unverified. Follow the
  [renderer evidence limits](diagnostics.md#renderer-color-evidence).

### Input diagnostics

Use optional, no-op-by-default `LocalInputDiagnosticsSink` with closed enums and
numeric coordinates. Observe `PressInteraction` through `InteractionSource`
outside the pointer chain. Release/Cancel have no coordinate. Normalize both
spaces to the same window origin and unit before comparing.

## TV Layout

- Follow [TV UX](tv-ux-behaviors.md) for geometry, drawer, focus, and remote
  behavior. Keep focus visible and support D-pad, Back, Select, and Play/Pause.
  See [TV Settings](tv-screen-behavior.md#settings-and-authentication).
- Android TV and non-Compact shared Detail, Series, and Season use
  `LocalDetailInteractionMode`. `Dpad` owns focus requesters/groups, outer
  sections without auto-scroll, Mario shelves, and season routing. `Touch`
  owns tap/click, desktop scroll, visible hero Back, and tap-to-select episode
  metadata. Compact Detail/Series keep inline season chips and omit the Season route.
- Use outlined Favorite/Watched buttons with coral active icons in shared
  Compose and TV. Native tvOS owns its SwiftUI buttons.
- Assert focus in key-input tests and drive them with keys.

## Composable Architecture

Separate state/effects from plain immutable content and callbacks where
practical. Keep orchestration in screen entry points and reusable parts in
named siblings or shared packages. Search `component/`, `screen/`, and
`theme/` first. Apply the [cohesion review trigger](architecture.md#source-layout-target)
around 500 lines. Split only when ownership becomes clearer.

## State And Performance

- Project filtering, sorting, grouping, ranking, and display rows in domain or
  ViewModels. Collect at the lowest practical scope and only in active branches.
- Use narrow `LaunchedEffect` keys, `snapshotFlow` for hot state, and
  `derivedStateOf` for composition reads of `layoutInfo`.
- Read placement and drawing values in layout/draw lambdas such as `offset`,
  `graphicsLayer`, `drawBehind`, and `drawWithCache`. Pass leaf providers.
  A false branch drops its subscription. Effects can read the latest value untracked.
- Collect position at drawing leaves and give controls a distinct Boolean.
  Read TV focus identity only where needed, including entry-only reads.
  Mirror seek position in a seek-local `LaunchedEffect` to preserve iOS seek release.
- Suspend auto-hide throughout `isScrollInProgress`. Per-frame keep-alives
  waste work, and start/end pulses can expire mid-drag. Cache and batch repeated
  draw geometry, deduplicating same-pixel shapes such as chapter ticks.
- Coalesce gestures in their handler. Publish volume on a bounded cadence and
  at completion. Keep the drag-local value until release. Apply each key or
  remote step immediately so repeated presses advance the volume. Mute and
  programmatic updates also bypass coalescing.
- Keep unique, stable lazy keys. Qualify duplicates within one list by section
  or position and use `(container, item)` across lists for focus, selection,
  and scroll. Preserve existing unique keys and their state and animation.
- Use content types for different row shapes. Emit repeated content as keyed
  lazy items where virtualization matters. See [Compose audit](compose-performance-audit.md).

## Previews

Preview plain content with sample data, null image URLs or local assets, and
no live dependencies. Use other images only when previewing loading itself.
Keep shared previews in `shared-ui/src/androidMain` and TV previews in the TV app.
Update previews for material visual changes at relevant Compact, landscape,
Medium, Expanded, XLarge, and TV sizes.

## Native tvOS screens

See [native tvOS UI](tvos-ui.md#native-tvos-screens).
