# Jellyfin API And Caching

`network` owns auth syntax, URL normalization and credential-origin policy.
`transport` owns HTTP execution, its auth-header interface and shared client
policies. `auth-session` supplies session identity. `shared-core` owns the client
factory and engine overloads. `jellyfin-api` owns wire DTOs, metadata and device-profile mapping,
typed API failures, and JSON and media-mapping tests. See
[architecture](architecture.md) for dependency and export rules.

<a id="why"></a>
## Jellyfin API

- Keep clients behind repositories or facades and expose domain values to
  ViewModels and UI. Map transport errors to project-owned failures before
  planning or presentation. ViewModels handle only domain failures. Planner
  diagnostics retain only safe retryability and allowlisted source types.
- Use the project KMP Ktor facade and kotlinx.serialization DTOs. Track
  supported Jellyfin releases manually. Any future SDK must stay behind the
  same repository boundary and meet target, wire compatibility and license needs.
- Normalize server URLs consistently before composing API and image endpoints,
  typically by trimming trailing slashes.
- TV and the launcher use the shared Jellyfin client's redirect policy.
  Ktor drops Authorization when the authority changes and refuses HTTPS to
  HTTP downgrades. Only the launcher opts into strict account checks. Its
  current-user lookup requires authorization on the final request before
  interpreting the response, including a 401 or 403.

### Discover servers and authenticate

- Automatic network discovery is a `ServerDiscovery.isAvailable` capability.
  Android mobile, TV, the launcher, desktop and tvOS use
  `KtorUdpServerDiscovery` for UDP broadcast. Run the whole discovery flow,
  including socket setup, on the I/O dispatcher.
- The three Android release builds preserve Ktor’s
  `DatagramSendChannel.trySendImpl(Datagram)`. An R8 optimization can drop the
  argument and make Android reject the class before the first broadcast.
  Recheck the minified APKs when upgrading Ktor or R8.
- iOS disables discovery. Its logged-out flow makes no automatic or retry
  UDP call. iOS deliberately does
  not request the multicast entitlement required for UDP broadcast/multicast.
  Keep `NSLocalNetworkUsageDescription` and `NSAllowsLocalNetworking`: manual
  server entry and restored sessions/accounts remain supported. The ATS
  local-network exception covers unqualified and `.local` hostnames; use HTTPS
  for qualified custom or public hostnames. Numeric-IP HTTP behavior depends on
  the Apple OS version and requires runtime validation. Do not broaden ATS
  exceptions or substitute Bonjour or a permission probe for discovery.
- For platform image requests, UI passes the complete Jellyfin `Authorization`
  value from the core auth provider. Core owns `MediaBrowser` formatting and
  app/device identity. Preserve passwords exactly, including trailing whitespace.
  Normalize username and server input separately.
- In both `MediaBrowser` forms, trim each value, remove CR/LF and UTF-8
  percent-encode all bytes except RFC 3986 unreserved characters. Use uppercase
  hex and `%20` for spaces. An empty normalized token produces no token-only header.
- Require a trimmed nonblank `Id` from `/System/Info/Public` before publishing
  or persisting authentication. For both password and Quick Connect, accept
  a blank or missing result `ServerId` and require a nonblank ID to match the
  public ID exactly. Persist the public ID. Optional server name falls back from
  trimmed display value to normalized URL authority, then URL. Missing product
  and version display values become empty strings.

### Fetch detail, episodes and watch state

- Detail item fetches request `People` in the default item fields so TV detail
  can render cast/crew and directed-by rows from domain `MediaPerson` values.
- Series/season browsing uses `/Shows/{seriesId}/Seasons` and
  `/Shows/{seriesId}/Episodes` through the shared API facade and media
  repository. Requests include `userId`, explicit item fields, image types, and
  episode `MediaSources` so TV season focus can show metadata, stream badges,
  progress, and watched state without exposing DTOs to UI.
- Season episode-list requests pass the selected season index when available.
  Shared repository filtering keeps Season 0 specials visible in the Specials
  season, but excludes confirmed specials from regular season episode lists.
- Shared player episode continuation uses the existing series seasons and season
  episodes repository/use-case paths. When an episode starts without a usable
  explicit playback queue, `PlayerViewModel` derives a chronological queue from
  `/Shows/{seriesId}/Seasons` and `/Shows/{seriesId}/Episodes` so player Up Next
  does not depend on `/Shows/NextUp` updating after playback completion.
- Watched toggles use Jellyfin `/UserPlayedItems/{itemId}`. POST marks
  watched and DELETE marks unwatched. Watched and favorite writes carry the
  initiating account through any queue. The repository checks it before
  dispatch and sends the captured session's request. Switching accounts
  cannot redirect a write or turn a successful response into a rollback.

## Seerr requests

[Seerr requests](../user/seerr.md) target API v3.5.1. `SeerrApi` in `transport` owns
DTOs and protocol. `SeerrServiceRepository` in `auth-session` validates
connections, requests and library matches. `DefaultSeerrRepository` supplies
the active Jellyfin account and library lookup. `LauncherSeerrConnection`
selects a [linked or standalone owner](accounts-and-persistence.md#seerr-connection-lifecycle)
and rejects results from a superseded screen or account.

### Verify and scope a connection

- Use the dedicated nonlogging client with redirects disabled. Keep Jellyfin
  tokens, headers, API keys and administrator impersonation out of Seerr.
  Editing the address clears transient credentials and requires revalidation.
  Scope cookies to one validated origin and deployment subpath. Rejected
  redirects cannot replace cookies. Bootstrap CSRF and send its current token
  on unsafe methods. Secure cookies require HTTPS. Keep cookie and server
  protections intact.
- Verify login and restore with `/auth/me`. Its 401/403 proves expiry. Probe
  once with guarded `/auth/me` for an ambiguous 403 elsewhere. Preserve a verified
  connection after permission or quota denial. Report an unavailable probe as a
  verification failure. Never replay the mutation.
- Capture account, boundary epoch and connection generation per operation.
  Revalidate before saving cookies, publishing content or navigating to the
  library. Deny external browsing and requests to restricted Jellyfin accounts.
  Observe live parental policy even at the same epoch and clear external content
  and pending confirmations on restriction.

### Page results and refresh detail

- Advance Discover/search by server page metadata and My Requests by received
  offsets. Deduplication leaves transport progress intact. Use the authenticated
  Seerr user and hydrate metadata only for the bounded My Requests page.
- For submissions from the launcher's My Requests list, merge the receipt
  by request ID. Preserve selection, scroll position and next server offset.
- Filter Discover by scan status without changing raw rows or pagination.
  Filtered-empty pages may have successors. Search, My Requests and Similar
  stay inclusive.
- Treat cast as optional and tolerate malformed credits. Similar reads one
  bounded page with its own attempt and retry. Foreground submission,
  reconciliation, library resolution and detail refresh cancel Similar before
  acquiring the connection lock. Hiding a screen cancels Similar without
  invalidating submission. Keep display history and revalidate admission on
  return to a previous detail.

### Submit or reconcile a request

- Check selected-quality availability, active requests, capabilities, permissions
  and quota. Standard and 4K grants are independent. 4K also needs server
  configuration. Use explicitly returned TV seasons, with specials only when
  enabled. Partial seasons and active failed requests block another request.
  Completed history alone allows a new request for deleted content. Unknown
  metadata fails conservatively.
- Treat valid `restricted=false` quota without `limit` or `remaining`, and explicit
  zero limits, as unlimited. Missing, malformed or failed quota is unavailable.
  Movies consume one unit. TV consumes the eligible selected season count.
- Send media type, TMDB ID, quality and explicit TV seasons only. Honor server
  defaults and approval policy. A valid 201 creates the request. For TV, retain
  the actual nonempty subset returned. Empty or unrequested seasons and lost or
  malformed success responses leave an uncertain intent for read reconciliation.
  202 `NoSeasonsAvailable` means no creation. Never queue, automatically retry or
  silently resend a request.

### Open an existing Jellyfin copy

- The launcher rechecks the Seerr user's linked Jellyfin ID against the
  active user before lookup. Standalone connections cannot open library items.
- Treat Seerr's Jellyfin item ID as a candidate. Check access for the active
  Jellyfin user and verify exact TMDB identity and Movie/Series kind before
  opening the normal library route. Missing or inaccessible matches remain
  unavailable. Never match titles, open external media URLs or play from an
  external ID. Selecting an existing standard or 4K copy needs no request grant
  or acquisition configuration. Use validated public TMDB artwork without
  Jellyfin credentials.

## Collection and Person pagination

Collection and Person advance by the server response's received row count,
independently of discarded rows and duplicate display IDs. Person preserves
that count through `PersonFilmography` for shared and native tvOS presentation.
A zero-row response or reaching the reported total ends paging. Pages that add
no cards continue automatically for at most three consecutive responses; the
existing error/retry controls then resume from the consumed offset, even when
no cards are visible. Failed requests retry their unconsumed offset.

## Related shelves

- `DefaultMediaRepository.getRelatedGroups` owns related-source selection,
  cross-shelf deduplication, and publication order. Non-episode detail starts
  up to two Cast jobs first, then Similar, the first Genre, and the first
  Studio; empty results are dropped. Jobs may run concurrently, but results
  are awaited and emitted in that priority order, so a completed lower-priority
  job never publishes ahead of an unresolved higher-priority job.
- `RELATED_GROUP_DISPLAY_LIMIT` in the shared media model is the cross-platform
  visible maximum of four shelves. Shared Detail and tvOS apply it at their
  presenter/ViewModel boundaries. Episode detail keeps its separate Next Up
  then Similar sequence; Series detail intentionally flattens its related
  groups into one Related shelf. There is no related-source Director job.
- Shared Series detail loads Related independently. Seasons and episodes can
  become usable while Related is pending. A late result may update only the
  matching series load.
- General Home, TV Home, the Fire TV Watch Next provider, and the generic Next
  Up ribbon request `enableResumable=false` because those surfaces already own
  or merge Continue Watching. Series-detail and other series-scoped Next Up
  requests retain the compatible resumable-inclusive default.
- Find sends one bounded 60-item request for each selected Movies, Shows, or
  Episodes category. The repository starts at most those three requests in one
  structured scope, joins them in the requested category order, de-duplicates
  by item ID, and then applies `FindProjection`. Any request failure fails the
  whole search; partial category results are never published.

## Cache

Keep refetchable cache separate from durable user data. Use explicit
[migrations and deletion scopes](accounts-and-persistence.md#persist-preferences-and-migrate-room).
Replace cache transactionally where tables or relationship rows must agree.
Build image URLs from current server settings and item IDs where practical.

### Scope cached loads to the active account

- Qualify media, images, playback memory, Watch Next, recent searches and non-local
  subtitle selections with `AccountIdentity`. Capture one immutable session and
  its process-local `SessionState.LoggedIn` epoch for the work lease.
- `DiscoveryCache` and `DetailRelatedCache` acquire a matching account/epoch
  lease on a miss and commit successful results only through the registry's
  guarded mutation gate. A retired snapshot cannot start a new guarded load or
  repopulate a cache after a transition. Full logout clears runtime stores;
  account transitions clear the retired account and server-wide state only when
  the final account for that server is removed.
- On the first Discover resume, skip a section's extra request only if its
  initial load fetched fresh data. Refresh cached or unconfirmed results.
  Returning to Discover refreshes all five sections through the account lease.
  A failed refresh keeps the last successful result. The related-title cache
  retains the 64 most recently used successful entries across accounts.
- Native tvOS artwork snapshots a cache generation with its request context.
  Account-scope replacement and logout advance that generation while purging
  the cache. Completion validates the generation and cancellation under the
  same lock as insertion, so retired requests cannot repopulate the cache.

### Cache authenticated artwork

Watch Next stores outage fallback art separately from tagged remote posters.
Retry remote art on later syncs. Only successful remote bytes satisfy its
versioned key, which excludes older fallback entries.

- Authenticated Coil keys use a length-qualified server/user namespace and never
  include authorization headers or access tokens. Memory keys also distinguish
  source URLs and decode variants. Disk keys contain the account namespace and
  effective image URL after any `maxWidth` lowering, without decode dimensions:
  identical URLs share encoded bytes across sizes, while different URLs remain
  isolated. Existing size-qualified disk entries age out through normal eviction.
  The logged-in composition owns the loader
  installation; the serialized runtime-cache boundary clears and shuts down the
  retired loader on platform I/O before the replacement composition explicitly
  installs a fresh Coil singleton and reuses the single disk-cache owner.

### Read and write playback selections

- `PlaybackSelectionMemory` and the Room-backed, server/account/item/media-
  source keyed `PlaybackSelectionStore` retain audio choice only. Player quality
  is session-only; legacy quality columns remain for schema compatibility but
  are ignored on read and cleared on write. Account/server cleanup removes
  durable audio rows, while a source change isolates them. Subtitle intent and
  timing offsets remain separate records. Subtitle-only changes update subtitle
  intent and session memory without rewriting durable audio selection.
- Selection and timing saves capture the current account and boundary epoch
  when submitted, require matching key identity, and guard the physical write
  with that captured lease. A delayed write cannot become valid again after an
  account switch away and back; immediate selection writes use the same gate.
- `GetPlaybackLaunchContextUseCase` is the single read owner for normalized
  playback preferences, normalized durable audio selection, and durable
  subtitle intent once an exact item/media-source pair is known. It constructs
  both selection keys once and runs the three reads independently in the
  caller's work-dispatcher context: one non-cancellation failure defaults only
  that field, while cancellation aborts the whole call. Its closed
  `Present`/`Missing`/`Failed`/`Unavailable` outcomes contain no identifiers or
  exception text. Only `Unavailable` means no durable reader exists and permits
  legacy item-memory fallback; `Missing` and `Failed` retain durable-store
  precedence. Detail, Series, Player, and tvOS resolve explicit intent, process
  memory, available options, and local subtitle assets after receiving this raw
  context. Player maps the audio-selection outcome into its existing
  allowlisted persistence diagnostic at the same point in the backend/read
  sequence; the other owners do not publish persistence diagnostics.

### Refresh library recommendations

- Library Recommended rows are user-specific and library-scoped. Continue
  Watching, Recently Added, and Next Up pass the library parent and matching
  item type to Jellyfin; movie recommendation categories use
  `/Movies/Recommendations`. Do not put these personalized rows in
  `DiscoveryCache`; refresh them independently while retaining successful rows
  if a silent refresh fails. Genre and collection discovery may use parent-aware
  refetchable cache keys.

## Discovery Data

- Discovery browse data remains behind `MediaRepository` and shared use-cases:
  collections use `/Items` with `includeItemTypes=BoxSet`; collection contents,
  genre browse, studio browse, and person filmography use `/Items` with scoped
  query parameters; upcoming TV uses `/Shows/Upcoming`.
- The recommendations endpoint is intentionally not assumed. Shared
  `getSuggestions()` currently implements "because you watched" by seeding from
  the first continue-watching item and fetching `/Items/{itemId}/Similar`.
  Replace this only after confirming a stable Jellyfin recommendations endpoint.

## Date/Time

- Use `kotlinx-datetime` or `kotlin.time.Clock.System.now()` for time.
- Avoid raw day-millis literals such as `86400000L`; use date/time utilities or
  named constants.
- Keep server UTC values and local display conversion at explicit boundaries.

## Media-source projection

- List-style item requests for home rows, grids, search, similar items, and
  season lists use the lighter default field set without `People` or
  `MediaSources`. Detail and episode fetches use the detail/media-source field
  set because those screens need cast/crew and playable version metadata.

- Detail projection keeps valid, distinct media-source IDs in server order and
  maps every source's name, release basename, badges, size-backed media info,
  track options, and launch identity before UI. A blank server source name stays
  blank in the domain; presentation assigns the localized fallback `Version N`
  after invalid and duplicate IDs are removed. The selected source owns every
  top-level source-derived field rather than borrowing a mixed projection from
  another version.

- Media-version choice is session-only state in the existing Detail and Series
  ViewModels. Selection resolves the existing playback launch context for the
  exact source off Main, commits only the latest item/source generation, and
  atomically reprojects metadata, track defaults, and play/restart IDs. Series
  updates matching current, cached, focused, next-up, and series-play episode
  aliases without changing season or queue order. Refresh preserves a selected
  source that still exists and otherwise falls back to the first valid source;
  local-subtitle observation and installed state are keyed by source so one
  version cannot leak into another. No preference, Room row, refetch, new
  repository, or new use case is introduced.

- Multi-server support should not be added accidentally; treat it as an explicit
  product decision.

## Android launcher queries and artwork

See the dedicated [launcher data and artwork contract](launcher.md#android-launcher-queries-and-artwork).
