# Accounts And Persistence

## General settings

- Route server URL, token, selected user and preferences through settings
  repositories and UseCases/Actions. Define values in `domain.model` and expose
  them from `data.local` stores. Keep persisted enum names stable and default
  safely on unknown values.
- Serialize whole-snapshot writes per family. Queued snapshots may coalesce to
  the newest. Room player-device settings publish the submitted value and
  suppress delayed initialization only after a successful DAO upsert.
- Resolve Audio and HDR values from `PlayerDeviceSettingsStore` through
  `resolvePlayerDevicePolicy` before forming PlaybackInfo. Android stores them
  in SharedPreferences. iOS and JVM desktop use Room KMP.
- Persist `matchDisplayRefreshRate` in the same snapshot as a default-off
  presentation preference, surfaced only on Android TV. Keep it out of device
  policy, profiles, PlaybackInfo and stream-mode selection.
- Persist image quality as a device/app preference independent of account and
  video quality. Use the serialized preference path with SharedPreferences,
  NSUserDefaults and desktop file preferences. Missing and unknown values are High.

## Seerr connection lifecycle

`SeerrSessionStore` keeps one validated service address and cookie record per
`AccountIdentity` in [SecureStore](#store-and-restore-credentials). Never persist
passwords or Quick Connect secrets. API admission belongs to [Seerr requests](api-and-caching.md#seerr-requests).

`SeerrServiceRepository` registers runtime state at the account boundary.
Switching retires the in-memory connection. Returning restores only the saved
connection for that account and verifies it with Seerr. Disconnect invalidates
its generation, deletes the record and signs out remotely on a best-effort basis.
Retired responses cannot restore cookies.

`PersistentAccountStoreCleaner` takes the linked Seerr store explicitly for
cold cleanup. Remove one record on account removal and all linked records
on full logout. Secondary cleanup failure keeps `logoutPending` for retry
even if the primary envelope already cleared.

The launcher keeps its standalone Seerr record in a separate secure store
under `launcher_standalone_seerr`. Only the signed-out launcher can use it.
Changing Jellyfin sessions retires the active connection and invalidates
pending results. Never copy standalone credentials into a Jellyfin account.

<a id="why"></a>
<a id="persistence-and-transfer-recovery"></a>
<a id="persistence"></a>
## Persistence and account isolation

`storage` owns files, preferences and Room schemas/migrations. `auth-session`
owns credentials, session/auth repositories, the boundary registry and
`PersistentAccountStoreCleaner`. `shared-core` owns feature caches and composes
cleanup membership. Root composition constructs databases and installs the
lower store bindings. See [Download Execution](download-execution.md#recover-artifacts-from-checkpoints)
for transfer checkpoints and artifact recovery.

### Store and restore credentials

- Use `SecureStore`. Android uses Keystore-backed `secure-store.bin` in
  `Context.noBackupFilesDir`, outside Auto Backup. Delete unreadable or
  undecryptable data and return an empty store.
- Persist the secure-store map as plaintext JSON in application `NSUserDefaults`
  on iOS/tvOS and `~/.jellyscope/secure-store.json` on macOS. This supports restore
  across launches and avoids app-triggered Keychain prompts. Readable app storage,
  backups and copied files may expose Jellyfin tokens, account/device/logout
  state, Seerr cookies and the OpenSubtitles key and preference. Never persist
  passwords or use Apple Keychain/Security.framework for reading, writing,
  migration or cleanup. Ignore existing Keychain entries.
- On desktop, atomically quarantine malformed JSON or invalid UTF-8 to a unique
  owner-only sibling before returning empty. Propagate other read and quarantine
  failures. Create replacement files with POSIX `0600` or verify an owner-only ACL
  while the file is empty. Fail closed without either protection.
- `SessionStore` keeps ordered accounts, active account, envelope-era marker
  and logout-pending state in one versioned envelope. Keep the device ID in a
  separate durable key that survives clearing. Only envelope absence permits
  one import of legacy session/account/active/pending keys. Commit the envelope
  before best-effort alias cleanup. A valid empty envelope is a logout tombstone.
  Malformed, incomplete and unsupported envelopes fail closed without alias fallback.
- Only the launcher marks a saved sign-in as rejected. Store the flag on the
  affected account in the existing session envelope. A missing flag defaults
  to false. Restore it before admitting online work and preserve it across
  account switches. If saving fails, keep the rejection in memory and retry
  on the next envelope write for the same credentials. Successful sign-in
  replaces the rejected credentials.
  Rejection never authorizes logout or file removal.

### Clear an account or recover logout

- Stop authenticated reads before clearing credentials or cached library data.
  Commit pending logout before publishing logged-out state. During credential
  clearing, commit the empty authoritative envelope first. Clear the pending
  marker only after required credential cleanup, including Seerr, succeeds.
  Attempt all persistent and runtime clears independently under
  `NonCancellable`, aggregate failures and reconcile cancellation at the outer
  boundary. Cold restore with a pending marker clears in-memory accounts inside
  the gate and retries cleanup without restoring a session.
- `AccountIdentity` is the canonical `(serverId, userId)` boundary key. Runtime
  refetchable caches register with `ServerScopedStoreRegistry`; persistent
  session, playback-preference, recent-search, Watch Next, subtitle-selection,
  player-backend override, and sort/view stores are explicit dependencies of
  `PersistentAccountStoreCleaner`, so cold-process logout does not depend on
  feature-store resolution order. Player-backend overrides are server/item
  state, are never registered with the runtime cache registry, survive removal
  of a sibling account on the same server, and clear only on full logout or
  removal of the last account for that server.
- Once a new account boundary is installed, a refetchable-cache cleanup failure
  still publishes the committed session and its new epoch before reporting the
  failure. Credential, subtitle-barrier, and participant failures before that
  point remain fail-closed. Removal replay attempts every target credential
  change first, then verifies durable checkpoints and actual account absence.
  Only settled credential removal permits surviving sessions to restore while
  artifact cleanup remains pending; its durable removal records remain for retry.

### Persist preferences and migrate Room

- Persist every shipped user-visible setting on each supported platform even
  where credential hardening is deferred. Theme, PiP, player clock, library
  sort and grid sort use Android SharedPreferences, Apple `NSUserDefaults` and
  JVM desktop JSON preferences under `~/.jellyscope`.
- Key playback preferences by `AccountIdentity`. Account deletion removes its
  row only. Server and global deletion retain their wider scopes. Migrate a
  schema-10 server-only row under an empty-user sentinel. The first authenticated
  reader for that server claims it transactionally. Later users get platform
  defaults, including Android's seeded VLC transcode bitrate.
- Enable account playback edits only after a successful read. A failed read
  requires a reload. A failed save keeps the edited snapshot for retry.
  Device settings remain independent.
- Expose commonMain persistence interfaces with plain data classes. Room KMP
  with bundled SQLite stores playback preferences, backend overrides, recent
  searches and Watch Next state on Android, iOS and JVM desktop. iOS and desktop
  also store player-device settings there.
- Schema 11 has explicit migrations 1→2 through 10→11. On a higher
  `user_version`, bundled-driver recovery recreates only `recent_searches` and
  `watch_next_sync` before Room validation. Preserve playback preferences,
  device settings, subtitle selections and local subtitle assets. Never use
  blanket destructive fallback for durable user data.
- Scope recent searches and Watch Next sync state by server/user. Assign the
  durable recent-search sequence and trim in one Room transaction to preserve
  order across process recreation without timestamp ordering.

### Store library choices

- Library browse sort memory is a lightweight preference behind
  `LibrarySortStore`: only sort (`sortBy`/`sortOrder`) is remembered per
  server/library key. Grid and library sort store implementations are
  server-scoped clearable so logout removes persisted sort memory for the
  affected server. Do not use in-memory sort stores for shipped platform paths;
  unknown persisted enum names must return `null`/defaults rather than crashing
  startup.
- Library inner-view memory is a lightweight preference behind
  `LibraryViewPreferencesStore`. The global remember toggle defaults to enabled,
  while selections are keyed by server, user, and library and are removed by
  server-scoped logout cleanup. Persist enum names defensively: unknown values
  fall back to the library type's default view.
- Library browse sort options are collection-aware: movie libraries may sort by
  Jellyfin `VideoBitRate`, show libraries may sort by `DateLastContentAdded`,
  and an incompatible persisted sort falls back to name ascending. Both
  media-specific sorts initially select descending order.
- Movie-library Shuffle All resolves the complete filtered queue with one
  recursive `/Items` request for movies sorted by `Random`. The request has no
  page limit, fields, image types, user data, or total count; the repository
  returns distinct item ids in server order. Playback starts the first id with
  normal media-version selection and keeps the process-local queue only for the
  active player session.

## Resource authentication

- Build Jellyfin auth headers with injected device identity and client version.
  Keep `Device` and `Version` out of hardcoded UI, bridge and API values.
- Before attaching platform-player credentials, require the URL to pass the
  active session's `CredentialOriginGuard`. Check HTTP(S), case-insensitive host,
  effective port and server base path. Reject userinfo, IDN, punycode, traversal
  and HTTPS downgrade. Header-capable players use `decideResourceCredentials`
  on the original candidate. It strips HTTP(S) credential query parameters
  and returns no credential material.
- App API/images send credentials only in Ktor's `Authorization` header.
  Ktor drops it on cross-authority redirects and refuses HTTPS→HTTP.
- Media3 uses the decision on the initial resource and every OkHttp hop. Strip
  inherited credential headers case-insensitively, then attach only the current
  Authorization header when trusted.
- AVFoundation uses the decision for initial media and external subtitle URLs.
  Its lack of a supported per-asset redirect hook leaves subsequent redirects
  from initially trusted URLs as a runtime residual. Per-hop enforcement needs
  a separately approved transport.
- Android and desktop mpv authenticate trusted resources with the same modern,
  comma-free token-only `Authorization: MediaBrowser Token="..."` line. The
  token-only value comes from `AuthHeaderBuilder`; the full comma-bearing
  client/device Authorization form remains the API/image contract. Desktop mpv
  writes `http-header-fields` on every prepare and writes an empty value for a
  blank token or untrusted resource so a reused native context cannot retain a
  credential. Do not add a legacy-header fallback or server-version branch.
- Desktop mpv secure construction exports the JVM default trust manager's
  accepted issuers to an atomically replaced PEM file under JellyScope's
  existing application-data subtree, then requires both `tls-verify=yes` and
  that `tls-ca-file` before `mpv_initialize`. This is exactly the JVM trust set,
  not a separate macOS Keychain query. Export or mandatory-option failure fails
  typed engine construction; it never downgrades verification. The current
  account/server may explicitly allow insecure desktop certificates in
  Playback Settings; that warning-gated choice sets `tls-verify=no`, omits the
  CA file, and applies only to newly constructed desktop mpv engines.
- VLC-family backends cannot inject auth headers, so they are the deliberate
  query-auth exception and use the modern `ApiKey` spelling. Android and desktop
  consume `CredentialOriginGuard.authorizedUrl`, which returns a credentialed URL
  only for a trusted resource. The iOS VLCKit backend (`VlcKitPlayerController`,
  unified VLCKit 4) keeps its separate guarded path because it may load an
  untrusted HTTP(S) resource after stripping credentials. Per URL (main media
  and each remote Jellyfin subtitle playback child), every VLC path strips
  inbound auth query params first; non-HTTP(S) or userinfo-bearing URLs fail
  closed. Exactly one current-session `ApiKey` is appended only after the
  original candidate passes the active-session origin guard; the iOS path
  otherwise loads the stripped, token-free URL. Local subtitle assets never
  receive a token. Native VLC redirects can carry the query string across
  authorities — an accepted trusted-initial-authority residual, parallel to the
  AVPlayer same-origin subtitle-redirect residual above. No other credential
  (header or cookie) is attached on the VLC path.

<a id="accounts-and-lifecycle"></a>
## Account Boundary And Lifecycle

- `AccountIdentity(serverId, userId)` keys account-owned caches, activity,
  playback memory, and provider state. Replaceable connection URLs are session
  metadata, not identity.
- `SessionTransitionCoordinator` serializes restore, login/add, switch, removal,
  and logout through `ServerScopedStoreRegistry`. Authentication runs outside
  the mutation gate; its opaque token must still be current at commit.
- Cold restore publishes LoggedIn only after installing exact identity and
  boundary epoch under the gate. Background work captures one immutable snapshot
  and acquires an account lease; stale leases cannot begin or commit work.
  Search owners capture their account epoch at construction. Recent-history writes
  validate that captured owner under the registry gate, so delayed results cannot
  recreate removed history or adopt a later login epoch.
- Shared, Android TV, and native tvOS logged-in roots are keyed by identity plus
  epoch, so same-account token rotation receives a fresh lifecycle. `accounts`
  and `SessionState` derive from one committed snapshot, including active markers.
- Login, switch and reauthentication validate admission and the outgoing
  participant while cancellable. Check cancellation before the single
  `NonCancellable` tail. Persist/load the envelope, advance the required outgoing
  subtitle barrier and registry epoch, then publish the exact committed snapshot.
  Surface returned cleanup failure and caller cancellation after publication.
  Removal also carries its committed snapshot. No transition rereads secure
  storage after commit.
- Parental-rating refresh uses a narrow same-boundary update under the existing
  mutation gate. Both the full live Session/epoch and the persisted active
  account/row must match the captured request, with no pending logout. Changed
  ratings persist then publish in one non-cancellable tail; unchanged ratings
  skip publication. This neither changes the epoch nor invalidates login
  attempts or runs account/cache cleanup. The existing idempotent subtitle-sync
  `collectLatest` consumer may restart when the changed Session is published.
  Refresh triggers and offline behavior belong to
  [Kids account playback](kids-viewing.md#kids-account-playback).
- Prepare removal authorization under the boundary gate and compute all values
  needed after mutation before the first write. Remove credentials and attempt
  all cleanup outside caller cancellation. Aggregate failures across phases,
  complete the boundary and publish the carried snapshot before surfacing
  failure or cancellation.
- `PersistentAccountStoreCleaner` directly owns persistent full/server/account
  cleanup; correctness does not depend on lazy feature resolution. App-global
  theme, tile, PiP, logging, OpenSubtitles key, device policy, and subtitle
  file/asset policies remain outside it.
- Registry filters do not overlap: switch calls only `RefetchableServerCache`,
  removal calls only `AccountScopedClearableStore`. A runtime store that must
  clear at both boundaries implements both and has a focused check for each.
  `PlaybackDiagnosticsContext`, `DiscoveryCache`, and `DetailRelatedCache` do so.

For single-account removal, closing Accounts cancels a pending preview. Capture
the preview before returning to the UI dispatcher so cancellation can release
it even if the dialog never appears. Close confirmation and keep removal busy
until the preview is consumed or released.

For full logout, the Settings job holds its preview through confirmation.
Dismissal or owner teardown releases an unconsumed preview, even after the
dialog appears. A new owner waits for cancelled cleanup before acquisition.
tvOS detaches its preview before asynchronous release and handles cancellation,
close and failure independently. The committed session remains authoritative.

## Independent Android launcher state

See the dedicated [launcher persistence contract](launcher.md#independent-android-launcher-state).
