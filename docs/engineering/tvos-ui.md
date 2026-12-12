# Native tvOS UI

[Documentation map](../README.md) · [User guides](../USAGE.md)

<a id="why"></a>

## Native tvOS screens

Use SwiftUI `TabView`/`NavigationStack`: a sidebar on tvOS 18 and tabs on
tvOS 17, ordered Home, Favorites, Libraries, Search, Requests, Downloads, Settings.
Favorites owns history and reuses View All. On refresh, retain cards and surviving
focus, report failures inline and supersede older re-entry refreshes. System Back
pops the current destination. Follow the [shared account lifecycle](accounts-and-persistence.md#account-boundary-and-lifecycle).

Watch Ocean, Midnight and Ember colors and Small/Medium/Large card sizes outside
the account subtree. Pass them to browse and Settings through the native
environment. Preserve aspect ratio, clipping, focus reserve and media identity
when resizing. Keep player video black.

### Requests and Seerr

Requests owns its history and uses the current account epoch. Use
`TvSeerrPresenter` for connection, discovery/search, detail, explicit request
confirmation and My Requests. Browse uses Library card geometry. Detail replaces the
header and retains independent season, cast and similar ribbon positions.
Back from Similar returns to the previous detail before the feed. Load external
artwork with unauthenticated `AsyncImage`. Open verified matches in the existing
library destination. See the [Seerr API contract](api-and-caching.md#seerr-requests).

### Home ribbons

Home orders Continue Watching, Favorites, Next Up, Recently Added. Ribbons load
and retry independently; empty rows collapse and refresh retains cards. The hero
follows settled media focus, remains above the clipped shelves, preserves its
last item during control focus, and respects Reduce Motion.

### Library views and focus

Libraries opens a collection-specific hub with Recommended and Library views
where supported. Recommendation sections load and retry independently. The
Library view retains a paged grid, collection-specific sort choices, and draft
filters with Apply, Reset, and Cancel. Sort and the optional last inner view use
shared preferences. Paging tracks consumed server offsets independently of
card deduplication; re-entry refresh is bounded to 200 consumed items. A newer
query or page invalidates older refresh results. The grid clips beneath its
controls and the fixed hero; horizontal ribbons reserve room for focus scaling.

Media focus identity is `(ribbon, item)`. Return reveals the saved target before
focus, falling back within its ribbon. Select opens detail; Play/Pause starts a
movie/episode at resume. View All uses the bounded query. Swift owns rendering
and native focus; Kotlin owns business projection. Android focus belongs to the
TV UX guide.

### Detail and episode actions

Item detail presents readable metadata, source-qualified version/audio/subtitle
choices, media information, people, and related titles. Play, Resume, and
Restart follow the shared resume decision. Watched applies to movies and
episodes; an explicit change clears the launch bookmark, and a failed change
restores the confirmed watched status and progress. Series exposes favorite.
Explicit track choices travel with the
playback route and are validated against its original item and source. Local
subtitle handoff keeps Play, Restart, and Download mounted but disabled until
selection settles; failures require a new subtitle or source choice. A person
credited in both Cast and Crew remains in both sections, with distinct role
labels preserved within each section.

Series opens seasons and Next Up; an explicit season keeps precedence over
Next Up. Account-qualified final Stop settlement refreshes retained detail,
relevant episodes and Next Up, including when settlement follows the initial
return refresh. Refresh preserves visible content and explicit choices.
Episode Select opens detail, while Play/Pause and row actions target
that episode. Season errors and item-action failures remain visible and
retryable. Person links open a header and paged Movies/Shows filmography.
Detail headers scroll with content; the fixed browsing hero is specific to
Home and Libraries.

### Find and recent queries

Use the system field and keyboard for text/year, person, genre, runtime and
watched status. Accept person and filter-only queries. Typing clears person
selection and keeps questionnaire filters. All, Movies, Shows and Episodes
select cached sections. Retain query, filters, results, focus and navigation
across detail/player return and tab changes. Record recents per account on
submit, recent selection or person selection. Typing and filter changes
replace the search while accepted history writes stay ordered. Clear
invalidates older writes. Filter edits add no blank recents.
Keep useful results and offer Retry after failure.

### Image quality

Image quality is available in Appearance and follows the shared High/Medium/Low
policy in [UI](ui.md); remote and downloaded artwork use measured bounds for
reduced quality.

### Settings and accounts

Settings uses native forms and navigation-link pickers for supported playback,
language, segment, browsing, appearance, subtitles, diagnostics, and account
controls. A failed playback-preference load shows Retry and keeps only playback,
language, and segment controls disabled until a successful read; recovery retains
the last confirmed values. Remember Library Tab uses the
shared preference; autoplay-next controls automatic advancement while keeping
manual Next available. Delay and still-watching preferences use the shared
playback writer. Diagnostics disclosure and open-source notices remain
reachable. Account information and Manage Accounts show each configured server
URL, including its base path. Account switching and confirmed removal use shared Actions; removal
shows the captured account's download count/bytes, refreshes stale previews,
blocks leased artifacts, and releases canceled previews. Native dismissal cannot
cancel a consumed confirmation; Cancel and Back still release an unconfirmed
preview. Add Account presents
the same login flow, with cancellation preserving the session.

### Login and discovery

Keep manual entry available during capability-gated discovery and its failures.
Offer Search Again when idle and Retry on failure. Sign in with Quick Connect
or password. Back cancels sign-in, clears the password and retains discovered
rows. Route after success from shared session state.

### Player panels and Back

Keep the native host mounted separately from transport and panels. Queue shows
the current item and offers direct selection, previous/next and shuffle. Next Up
shows item identity and artwork with Play Now and Dismiss. Follow countdown and
Still Watching policy in
[native tvOS playback](apple-playback.md#tvos-native-player). Modal precedence is
action/error, still-watching, a user-opened panel, then next-up. Back closes the
topmost panel and returns focus to its invoker. When a passive playback notice
is actually visible, Back dismisses it before closing playback; otherwise
unobscured Back closes playback. Passive notices do not alter modal precedence
or player mounting and remain available after a higher surface is dismissed.
The top-right launcher ends with a minute-updating wall clock while the
device-wide Player Clock setting (read at playback start) is on.
Progress updates do not steal focus or rebuild AVKit menus. Controls expose
speed, supported subtitle style, AVKit video sizing and sanitized diagnostics.
Timing and VLC video sizing are explicitly unavailable.

When VLC reloads a downloaded subtitle, keep the latest accepted audio,
speed, position and play or pause choice. Apply them after preparation.

### OpenSubtitles

OpenSubtitles settings provide a masked consumer-key editor, result preference
and confirmed local-asset clearing. Movie/episode detail and online playback
open account/item/source-qualified search. Results show loading, empty, failure,
unsupported, quota and installation states; local rows offer Select, Delete and
Retry Sync. Off clears selection. Offline playback has no remote subtitle-search
entry or arbitrary file import.

### Offline downloads

Downloads has its own tab and navigation path. Movie/episode detail previews the
current version and track selection for Original or supported converted quality
before enqueue. The local list groups completed, active, queued, paused and
failed records and provides guarded playback, pause/resume/retry, Resume All,
explicit Resume Queued Downloads with pending and retryable failure states,
Cancel/Delete and storage allocation controls. Destructive actions confirm and
respect active leases. Retained-account access survives server failure; the UI
explains Apple TV's reclaimable storage and app-active transfer limit. The
[download contract](downloads.md#downloads-and-offline) owns those rules.
