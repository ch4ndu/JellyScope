# Launcher engineering contracts

See the [Launcher guide](../launcher/README.md) for setup and administration.
The TV receiver owns the [playback link contract](tv-ux-behaviors.md#playback-links).

## Component ownership

| Component | Responsibility |
| --- | --- |
| `android-launcher-home-helper` | Optional SDK-only APK; physical Home filtering and explicit launcher entry |
| `android-launcher-app` | Separate APK, Android Home entry, Compose UI and local app management |
| `auth-session` | Reused authentication/session and account cleanup contracts; separate launcher credentials |
| `transport` | Reused guarded HTTP transport; launcher composes its own client/session scope |
| `jellyfin-launcher-plugin` | Independent .NET server build and dashboard layout; no Android server dependency |
| `android-tv-app` | Separate JellyScope playback receiver and native player ownership |

Give launcher entry, presentation, layout/media snapshots and app order
separate owners. All four stay independent of TV player UI and native playback.
Launcher code lives under
`android-launcher-app/src/main/kotlin/com/jellyscope/launcher/`.

<a id="why"></a>
## Independent Android launcher

Home starts with Apps. Jellyfin contains only media. Server rows may use either
tab. Apps, launcher settings and System settings work before login and during
media errors.

### Order and launch local apps

Show every launchable package once using its resolved component. Apps is inline
with no pins prerequisite, plus tile, picker, 24-app cap or routine hint.
Long-press for Open or Move. Each Left/Right step saves synchronously.
Select/Back ends Move. Missing focus targets fall back to a surviving app, then
the attached Home tab.

Store order in `app-order-v1`. When absent, seed from surviving legacy pins,
preserve their key and append other catalog entries. Refresh removes missing
or duplicate IDs, keeps surviving order and appends new, reinstalled, pruned
or renamed components on resume/manual refresh. Commit under the IO mutex
before changing durable authority. Failed refresh shows non-durable apps
with save status and retry on refresh. Failed Move shows the error and keeps
visible order. Use the captured durable order after failed SharedPreferences
commits, since the in-memory map may already have changed.

### Restore row focus and handle Back

Render visible server rows in declared order with their titles and shape:
landscape 156×88, poster 105×158 or square 160×160. Match standard TV
poster/landscape sizes, 16 dp spacing, 8 dp title gap and 1.1× zoom. At full
zoom adjacent square cards meet without overlap. Suppress default D-pad
indication and show focus on the artwork border without shading the title.
Keep `row:<id>` and `row:<id>:<itemId>` distinct from local focus keys.
Settings distinguishes current, cached, default, unavailable, invalid and
unsupported configuration.

Remember stable item ID and semantic index per row. Vertical movement restores
the destination row. Missing items use the clamped index. Removed or empty rows
use their clamped vertical position among survivors on the active tab, then
Apps on Home or a reachable Jellyfin action/tab. Horizontal movement reveals
the card without changing row identity. Modals trap then restore invoker focus.
The gear opens System settings directly without changing tabs and regains focus
on return. The Jellyfin icon opens a right-side account panel and disables the
background header.

Back dismisses dialogs before ending Move. In Login it hides the keyboard
first, then cancels work, clears the password and restores Settings or Jellyfin
Connect. A committed login still wins. On Home, Back below Apps focuses Apps.
At Apps, only exact public default-Home resolution suppresses ordinary exit.
See [device qualification](launcher-verification.md#evidence-levels).

### Open TV details or a sample preview

- `JellyScopePlaybackContract.kt` defines the launcher's unversioned compatibility intent
  `ACTION_VIEW jellyscope://play/ITEM_ID?serverId=SERVER_ID&userId=USER_ID`
  targeting `com.udnahc.jellyscope` / `com.jellyscope.tv.MainActivity`
  with `FLAG_ACTIVITY_SINGLE_TOP`. Keep the builder in sync with
  `android-tv-app/TvPlaybackLink.kt` and the
  [TV playback link contract](tv-ux-behaviors.md#playback-links).
- Cards use `jellyscope://details/ITEM_ID?serverId=SERVER_ID&userId=USER_ID`
  with the same rules. Require one path segment and exactly one of each query
  parameter. Each identifier is 1–128 ASCII letters, digits, hyphens or
  underscores. Reject extras (including a version parameter), duplicates,
  port, user info and fragment. Check the package-limited implicit details
  capability with `MATCH_DEFAULT_ONLY` before explicit dispatch. Older
  receivers show update guidance.
- Validate the current account/epoch and visible item again before dispatch.
  The TV receiver opens standalone Series or Detail, which owns metadata and
  Resume. Dispatch acknowledges handoff only. The [receiver contract](tv-ux-behaviors.md#playback-links)
  owns lookup, loading, Back and lifecycle rules.
- Anonymous demo cards send `ACTION_VIEW jellyscope://demo/ITEM_ID` with a
  bundled catalog ID and no query. Use the [guest preview contract](tv-ux-behaviors.md#launcher-guest-previews)
  for visit checks, the separate `GuestDetailActivity` and return behavior.

### Launcher tabs and connection flow

Keep tab selection in the ViewModel and preserve the header focus owner
across tab, route, account and Home resets. Reset both content focus owners and
saved pages on a tab change, a Home reset or a change of account or demo visit.
Restart ribbons, Apps and vertical scroll without remembered row/item focus.
Same-tab selections, dialog returns and data updates retain state.
Use the local `focusRequester`,
`focusProperties.onEnter` and `focusGroup` pattern without importing the TV
coordinator. On entry, try attached children from the current candidate list.
Keep explicit deferred targets separate. Forward header keys through Home
content owners, which track actual
header focus. Settings/Login own
dialog focus without header binding and suppress background focus, actions,
dwell and restoration while Home remains composed.

The account panel wraps a scrolling body in a fixed header and Close footer
with safe-drawing insets and 16 dp overscan. Connection details and Launcher
preferences initially target Back to account, which restores the invoker.
Long read-only text remains focusable for D-pad scrolling. Main entry
targets cleanup Retry, signed-in Refresh, signed-out Sign in, or Close while
restoring/busy. Keep Refresh focusable during the request and preserve focus on
completion. Show stored-session status only. Confirmation disables underlying
nodes. Login stays centered, enters Server URL, opens its keyboard on Select
and uses IME insets for scrolling.

Focused inactive tabs select after 250 ms; blur, route/modal/move/Home/account
changes cancel stale dwell. Center selects immediately. Down-before-dwell selects
and requests content in one state update. Signed-out Jellyfin enters Connect;
restoring with no action stays on the tab. Right from Jellyfin traverses account
then gear; content Up returns to its tab. Focus uses text/underlines for tabs and
quiet scaling/outline for app tiles over the centralized Dusk plum-to-coral gradient.

### Follow media focus with the hero

Use shared Android hero rendering on both tabs. Media focus settles for
220 ms before selecting cached title, metadata and overview. Select opens
Details immediately, including during that delay. Home uses one title and two overview
lines, Jellyfin two and three, and both one metadata line. Keep a minimum
200 dp hero zone that grows for larger copy. Clip scrolling shelves below
copy and overlap only the lower backdrop. Apps focus uses Dusk without
changing the viewport. Faded Apps stay reachable. One measured-row scroll
owner aligns focus, with trailing space for short content. Header focus
preserves the scene, modals suspend updates, and tab/Home/account resets clear it.

**Jellyfin account → Launcher preferences → Show cinematic hero** defaults on.
Persist it device-wide across logout and publish only after IO commits. Unknown
or loading state suppresses artwork. Failed writes keep the published value
and report an error. Off removes imagery on both tabs.

Use `selectJellyfinHeroArtwork` to choose a nonblank backdrop, then a nonblank
primary tag. Keep tag and endpoint type paired, including legacy tags. Reload
on artwork identity changes, including fallback changes, without reloading for
copy alone. Use the account-authenticated loader and a bounded 1280×720 decode.
Extract the palette off Main from that bitmap using TV swatch rules.
`android-hero-ui` supplies backdrop masks, palette normalization and crossfades
(650 ms artwork, 600 ms copy, 1200 ms gradient). Retain at most two displayed
layers and reject stale owners. A fresh untinted scene shows Dusk. Pending or
failed palette work within a scene keeps its preceding tint until explicit clear.
Bounded optional card metadata remains snapshot-version-2 compatible.

### Restore tabs and return from external details

Jellyfin Back moves content focus to its tab, then switches to Home. Closing
Settings restores its invoker. External Details return requests the recorded
media key once, ahead of incidental header focus; newer Home/reset or modal
requests take precedence. Missing items use the remembered row/index fallback.
Media ribbons share `CenteredLazyRibbon` with TV: native Left/Right traversal,
center-pivot scrolling and a restoration handoff. Offscreen targets are revealed
before attachment fulfills focus; new D-pad input cancels stale pending work.
Apps keep their separate reorder and launch behavior.
The Activity saves the selected tab and restores it before first composition.
Restoration is one-shot for a new ViewModel; a retained ViewModel or any live tab
mutation takes precedence over an older Bundle. Restoration does not refresh or
increment focus/ribbon reset generations. Actual device Home still selects Home
and targets Apps through the Home reset.
Logout keeps the selected tab and chooses a reachable disconnected landing.

### Connect or recover a session

Signed-out Home shows Apps without repeated media sign-in prompts.
Signed-out Jellyfin offers **Connect to Jellyfin → Connect to server**. Session
restoration shows a waiting state; pending cleanup directs users to the existing
Settings recovery action. Busy cancellation does not pretend a connection is
available. Signed-in empty content offers Refresh/Settings; offline content uses
the existing cached/stale or retry state rather than showing a login prompt.

Login started from Jellyfin returns to that tab after success or cancellation;
cancel targets Connect without a Home-reset generation bump. Settings-origin
cancel still returns Settings. Session publication and login-action completion
consume the same login origin once, so either arrival order gives the same
result. Actual Home clears origin and wins over a cancelled attempt's UI result;
a committed session remains authoritative. Password/IME disposal is unchanged.

### Standard Home integration

The independent launcher declares a separate MAIN/HOME/DEFAULT filter and uses
singleTask. A new MAIN+HOME intent without data returns to the Apps content entry, clears
a modal/auth error and replaces Home focus state. Cold handling runs only without
saved instance state, so configuration recreation does not replay the original
Home reset. Ordinary app/Leanback intents and external-app return preserve normal
navigation. The core launcher has no Home key interception, vendor redirect, accessibility
service or boot receiver.

Home while Login is visible routes directly to Apps and disposes the password/IME
UI. The existing cancellation fence invalidates the attempt and joins the old job;
a login commit that already won remains authoritative. Account actions can remain
briefly busy while that fence finishes; Apps and System settings stay accessible.

Settings offers **Choose default Home app** in a centered opaque dialog with
current status, Cancel and **Open Android Home settings**. The latter launches
Android's external selector, whose appearance is controlled by firmware.
Return restores the settings button's focus and rechecks the default using public
intent resolution with exact component equality. Resolver/unknown/error results
show conservative not-selected status. Missing/blocked selectors produce a focused
message; System settings remains separately available. Firmware may not expose or
honor third-party Home selection. See the
[qualification record](launcher-verification.md) for evidence
levels and the unrun device checks.

## Android launcher queries and artwork

### Refresh real accounts or enter demo

Demo builds four shelves from the bundled catalog. Each visit owns presentation
identity and an anonymous artwork memory cache. Real account snapshots and
scheduled work keep their own lifetime. Use the [guest route](#open-tv-details-or-a-sample-preview)
for sample selection.

Defaults are Play Next (resume), Up Next (non-resumable Next Up), Recently Added
and Favorites. Keep administrator-authored titles. Use bounded typed
`JellyfinApi` queries for up to 12 rows total, 20 cards per row and two concurrent
requests. Publish cached rows at activation before network work. Startup and
actual tab changes refresh the shared layout. Concurrent callers join one
refresh, and each row publishes independently. Successful empty rows replace
cached rows. Transient failures keep stale rows. Manual Refresh and external-app
return may queue one follow-up. Ordinary resume and timer skip a durable success
less than 30 seconds old.

Request refresh every 30 minutes via a foreground timer and one
network-constrained WorkManager job, which Android may defer. Update the job
on sign-in and cancel it on sign-out. Store no credentials or account IDs.
Wait for restored account/cache readiness and the exact refresh outcome.
Worker cancellation detaches its waiter and stops only background-only work.
Foreground-attached work continues.
Account changes cancel and fence all stale work. Headless cache activation
never starts a refresh by itself. The app-owned invalid-session consumer
uses the auth mutex and exact account/epoch. Cleanup status exposes failed
logout. WorkManager handles rescheduling without a custom boot receiver.

### Validate layout adoption

Fetch the [plugin endpoint](launcher-plugin.md#wire-schema) only after the
durable refresh marker. Use full session headers, origin validation, no
redirects, strict UTF-8 and a 64 KiB limit. On invalid, unsupported or unavailable
configuration, retain validated last-good settings or use the four defaults.
Accept a valid empty layout. Configuration 401/403 alone cannot invalidate a
session. Apply the [schema compatibility rules](launcher-plugin.md#wire-schema)
to both wire and cache. Snapshot container version 2 is unchanged.

Normalize library IDs to lowercase 32-hex GUIDs and intersect fresh and
cached layouts with current user views. The server excludes external views.
The client probe may include them as a conservative superset. A pruned
library row returns only after a successful configuration fetch.

Durably prune hidden, removed and query-changed snapshots before publishing
layout. Freeze one effective layout and check lease, generation, row ID and
query fingerprint on commit. Fingerprint query, library and limit. Presentation
changes (title, order, aspect or tab) and server revision can reuse cards.
Both tabs use one account layout and combined 12-row limit. Derive absent/null
tab placement from the query on wire and cache reads, including v2 snapshots.
Landscape uses backdrop then primary. Poster and square use primary or a
placeholder. Honor the recorded type of legacy tags.

### Handle scoped denial and cache artwork

The launcher opts into preserving HTTP 403 as `ServerError(403)` for ordinary
authenticated reads. Default transport behavior for existing callers is
unchanged. A scoped denial clears the rejected row; an unauthorized response is
checked against the current-user endpoint before signing out. Temporary probe
failure never proves invalid credentials. A policy fingerprint uses only maximum
parental rating and sorted accessible user-view IDs; confirmed changes invalidate
cached media and artwork. Offline caches cannot discover remote policy changes.

Artwork uses an explicit account-owned Coil loader, not the player UI singleton.
Disk keys use stable account identity and effective tagged URL; runtime epochs
isolate loaders and may appear in memory keys, but do not invalidate disk hits on
cold restart. Logout retires requests/loaders and clears account artwork. Image
path/query components are encoded and the credential-origin guard validates the
final URL before attaching authorization. Redirects and HTTP logging are off;
tokens never enter URLs or cache keys. Missing artwork leaves a focusable local
placeholder. Account cleanup is owned by the
[account persistence contract](#independent-android-launcher-state).

## Independent Android launcher state

The launcher has its own application sandbox and Keystore credentials. It uses
`auth-session` for login, restoration and logout; it never imports credentials
from the player application. Apps and settings remain usable while restoration
or authentication is pending. Passwords are transient editor values, not saved
instance state or preferences.

### Restore and retire account snapshots

Use bounded atomic JSON snapshots in `noBackupFilesDir`, keyed by
credential-free server/user identity. Register for both refetchable and
account-scoped cleanup before restoration. Require a current account lease
and query generation for commits and publication. Take the registry gate
before the store mutex and keep network work outside the gate. Cold restore
may load cache, and account transitions invalidate refetchable state.

Write version 2 with validated last-good layout and up to 12 row snapshots.
The bounded v1 reader preserves default row IDs/query keys and legacy
artwork tags. Configuration uses the same cache participant and cleanup.
Unknown or corrupt snapshots use empty cache and defaults. Credentials and
app order need no migration.

Sync a pending-refresh marker before configuration, policy or row requests.
Startup refuses marked snapshots, including AtomicFile backups. Remove the
marker only after durably writing and verifying a safe complete snapshot or
empty tombstone, or verifying removal of all snapshot artifacts. Cleanup status
reports snapshot persistence and removal failures. After interruption, withhold
potentially revoked offline rows until safe refresh or cleanup.
Ordinary transient failures with healthy storage retain prior allowed rows.

### Finish logout and account removal

The launcher durable cleaner includes `SessionStore`: logout clears the session
first and clears the pending flag only after credential removal succeeds. It
attempts remaining cleanup and aggregates failures. A failed cleanup exposes
Retry sign out even when the shared session is already logged out, including
pending-logout recovery at cold start. Application-owned authentication ordering
serializes login, logout and confirmed-invalid-session handling across Activity
recreation. Server/account removal calls
the matching session-store operations. Registry cleanup is idempotent and never
reacquires its gate. App order is a device preference keyed by component
and survives logout.

## Launcher configuration ownership

The [plugin](launcher-plugin.md#wire-schema) owns dashboard layout and
authenticated projection. In the launcher, `LauncherConfigurationRepository`
fetches the bounded response, `LauncherLayout` validates it, and
[`LauncherSnapshotStore`](#restore-and-retire-account-snapshots) adopts layout and
media per account. Reuse the existing shared transport and authentication contracts.
See the [server baseline](../launcher/README.md#requirements-and-current-status).

## Optional Home helper boundary

The separate helper targets the existing launcher Activity with explicit MAIN,
CATEGORY_HOME and NEW_TASK, reusing the normal Home reset. Its service is exported
only under BIND_ACCESSIBILITY_SERVICE, requests key filtering and no window content,
and subscribes to no accessibility events. A synchronous initial Home-down launch
owns consumption of matching repeats/up; other keys pass through. No shared SDK,
network/player dependency or core-launcher manifest change is required. Setup and
removal belong to the [helper guide](../launcher/home-button-helper.md).

## Build and install

Use the repository's [Android toolchain](../BUILD.md#toolchain). From its root:

```sh
./gradlew :android-launcher-app:assembleDebug
./gradlew :android-launcher-app:assembleRelease
```

Outputs are `android-launcher-app/build/outputs/apk/debug/android-launcher-app-debug.apk`
and `android-launcher-app/build/outputs/apk/release/android-launcher-app-release.apk`.
Application ID: `com.udnahc.jellyscope.launcher`.

For a chosen development device with ADB authorized, install the local Release APK:

```sh
adb -s DEVICE_SERIAL install -r android-launcher-app/build/outputs/apk/release/android-launcher-app-release.apk
```

Replace `DEVICE_SERIAL` with that device's serial, open **JellyScope Launcher** from
its apps list, then connect. Select it as Home only if desired and supported.

## Build the server plugin

The plugin targets Jellyfin Server 12.4 (`Jellyfin.Controller` 12.4.0) and .NET 10.
Other server versions and live installation remain unqualified. From the repository root:

```sh
dotnet build jellyfin-launcher-plugin/Jellyfin.Plugin.Launcher.csproj --configuration Release --artifacts-path .local/launcher-plugin-artifacts
```

Output: `.local/launcher-plugin-artifacts/bin/Jellyfin.Plugin.Launcher/release/`.
The dashboard is embedded in `Jellyfin.Plugin.Launcher.dll`; there is no separate
web-page deployment. Follow the [installation guide](../launcher/README.md#install-the-jellyfin-plugin).

## Build the Home helper

```sh
./gradlew :android-launcher-home-helper:assembleRelease
adb -s DEVICE_SERIAL install -r android-launcher-home-helper/build/outputs/apk/release/android-launcher-home-helper-release.apk
```

Replace `DEVICE_SERIAL` with the selected development device. This local minified
APK uses debug signing and is not included in the main release-artifact or aggregate
verification scripts. Setup belongs to the [helper guide](../launcher/home-button-helper.md).
