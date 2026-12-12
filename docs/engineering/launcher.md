# Launcher engineering contracts

See the [Launcher guide](../launcher/README.md) for setup and administration.
Both apps implement the [playback link contract](tv-ux-behaviors.md#playback-links)
in their own activities.

## Component ownership

| Component | Responsibility |
| --- | --- |
| `android-launcher-home-helper` | Optional SDK-only APK; physical Home filtering and explicit launcher entry |
| `android-launcher-app` | Separate APK, Android Home entry, Compose UI and local app management |
| `auth-session` | Reused authentication/session and account cleanup contracts; separate launcher credentials |
| `transport` | Reused guarded HTTP transport; launcher composes its own client/session scope |
| `jellyfin-launcher-plugin` | Independent .NET server build and dashboard layout; no Android server dependency |
| `android-tv-ui` | Shared media routes, focus, screens and TV player controls |
| `android-tv-app` | JellyScope TV entry, navigation drawer and external media receiver |

Each APK configures its own account store, playback engines and download
storage. Both depend on the shared TV presentation and feature modules.
The launcher supplies Android Home integration, its top bar, installed apps
and custom rows.

<a id="why"></a>
## Independent Android launcher

Apps is the first row in the existing TV Home scroll. Keep it usable before
login and during media failures. The Jellyfin tab owns eligible custom shelves
in configuration order, including repeated queries. Library tabs open their
own screens directly. Preserve the server's tab field for wire compatibility.

### Order and launch local apps

Show every launchable package once using its resolved component. On Open,
resolve the preferred Leanback or ordinary launch intent again. Verify the same
enabled, exported component and preserve the category and new-task flag. Apps is inline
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
on return. Modal account controls suppress background focus and actions.

Back dismisses dialogs before ending Move. In the launcher credential screen,
let a visible keyboard handle Back first. If it has already dismissed itself,
intercept Back before the focused field can consume another press. Cancel the
current login visit once on the matching, uncancelled key release. Ignore
repeats. Keep this handler on the launcher caller of `TvLoginScreen` so the
TV app retains its existing field behavior. On Home, Back below Apps focuses Apps.
At Apps, only exact public default-Home resolution suppresses ordinary exit.
See [device qualification](launcher-verification.md#evidence-levels).

### Open TV details or a sample preview

Validate the visit, visible row, item and account epoch before selection and
again after any asynchronous kind lookup. Open the typed route in the current
host. Keep the row and item keys together when returning to a duplicated title.
The same detail, collection, person and player destinations serve both apps.
OK on a signed-in season episode starts local playback. Demo episodes open
details through the active demo visit.

### Launcher tabs and connection flow

Left and Right traverse the main strip, the three individually focusable
Discover, Requests and JellyScope Settings controls, and the Android gear.
Keep the main strip horizontally scrollable and the gear pinned. Focus alone
cannot open system settings. Down enters the selected route using the same
registered action or requester that TV uses for Right. Up at the top edge
returns to the header. Separate the focus registration from the drawer inset.
Each screen owns its scrolling, and nested details and playback fill the screen.
See [TV focus and route behavior](tv-ux-behaviors.md#focus-group-traversal-contract).

Requests uses the shared Seerr screen and ViewModel. Discover, Search and My
Requests each retain their own grid position and continuation. Keep a single
near-end load per feed. The signed-out launcher uses public artwork and a
[standalone connection](accounts-and-persistence.md#seerr-connection-lifecycle).
Linked accounts use their own restrictions and matching Jellyfin library.
Follow the [request and pagination rules](api-and-caching.md#seerr-requests).
Demo requests stay in the visit.

### Follow media focus with the hero

Home follows the [TV shelf and hero rules](tv-ux-behaviors.md#home-scrolling).
On custom shelves, wait 220 ms for focus to settle before updating artwork
and copy. Select still opens details immediately. Reserve space for enlarged
text and let the focused row scroll below the copy. Header focus preserves
the scene. Modals suspend updates.

**Show cinematic hero** controls custom-shelf artwork. Persist it device-wide
across logout and publish only after IO commits. Unknown or loading state
suppresses artwork. Failed writes retain the published value and report an error.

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

### Return to the selected row

Closing Settings restores its invoker. Back unwinds the shared TV route
history. Restore an offscreen card by revealing its saved position and waiting
for attachment. New D-pad input cancels a pending restore. Returning from an
installed app recalls its component. A real Home delivery takes precedence
over restored navigation and returns to Apps.

### Connect or recover a session

Signed-out Home opens on Apps. **JellyScope Settings → Sign in** and
**Jellyfin → Connect to server** use the shared TV server and login screens.
Allow password and Quick Connect login. A successful sign-in from Jellyfin
opens custom shelves. Sign-in from Settings opens Home. An accepted external
link takes precedence over that initial destination. Cancel stops pending
work, clears the password and restores Jellyfin Connect, the Settings tab
or the recovery panel. A committed login still wins. Android Home clears
pending navigation and returns to Apps.

On a confirmed rejection, clear online content and mark the current sign-in
in the [session store](accounts-and-persistence.md#store-and-restore-credentials).
Check the account and session epoch before applying the result. Keep
**JellyScope Settings → Sign-in and launcher preferences** available after
restart, even offline. Failed or cancelled sign-in leaves the restriction in
place. A temporary outage alone keeps the usual cache and retry behavior.

Keep completed downloads available to their owner after restart, including
when online access or permission for new transfers is lost. While checking
local records, preserve the Downloads entry and a restored download route.
Apply the [download policy](downloads.md) separately to new transfers.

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

The launcher uses the same demo visit for the TV screens, Requests and
[local detail selection](#open-tv-details-or-a-sample-preview). Real account
snapshots and scheduled work have their own lifetime.

Default custom shelves include Play Next, Up Next, Recently Added, separate
recent movie, series and episode rows and Favorites. Keep administrator-authored titles. Use bounded typed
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
never starts a refresh by itself. Scope rejection to the active account and
epoch. Retry failed persistence or account cleanup with online access blocked.
Cleanup status exposes failed logout. WorkManager handles rescheduling without
a custom boot receiver.

### Validate layout adoption

Fetch the [plugin endpoint](launcher-plugin.md#wire-schema) only after the
durable refresh marker. Use full session headers, origin validation, no
redirects, strict UTF-8 and a 64 KiB limit. On invalid, unsupported or unavailable
configuration, use the last validated layout or the built-in rows.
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
The account layout has a combined 12-row limit. Read existing tab values and
query defaults from both the wire and v2 snapshots. Display eligible configured
rows together on Jellyfin without changing the standard TV Home shelves.
Landscape uses backdrop then primary. Poster and square use primary or a
placeholder. Honor the recorded type of legacy tags.

### Handle scoped denial and cache artwork

The launcher opts into preserving HTTP 403 as `ServerError(403)` for ordinary
authenticated reads. Default transport behavior for existing callers is
unchanged. A scoped denial clears the rejected row. Confirm an account-wide rejection
against the current-user endpoint before retiring that account’s cached media. Temporary probe
failure never proves invalid credentials. A policy fingerprint uses only maximum
parental rating and sorted accessible user-view IDs; confirmed changes invalidate
cached media and artwork. Invalidate a confirmed rating change before loading
library views. A failed or cancelled refresh must keep those old shelves hidden
across restarts. Offline caches cannot discover remote policy changes.

Artwork uses an explicit account-owned Coil loader, not the player UI singleton.
Disk keys include account identity, the parental limit and tagged URL. Runtime epochs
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

Both launcher sign-out controls open the shared TV Settings confirmation.
When downloads are affected, show their count and size before deletion.
Cancel releases the preview. If its records change, require fresh confirmation.
Follow the [download removal contract](downloads.md#offline-playback-progress-and-removal)
for durable cleanup. A signed-out launcher with pending cleanup offers
**Retry sign out**, including after restart. App order survives sign-out.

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
