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
| `android-tv-ui` | Shared drawer, media routes, focus, screens and TV player controls |
| `android-tv-app` | JellyScope TV entry and external media receiver |

Each APK configures its own account store, playback engines and download
storage. Both depend on the shared TV presentation and feature modules.
The launcher supplies Android Home integration, the Apps row and signed-out access.

<a id="why"></a>
## Independent Android launcher

Use the [TV drawer](tv-ux-behaviors.md#navigation-drawer-contract-all-screens-with-the-drawer)
and registered content-entry actions in both apps. Signed-in and demo visits use
`TvLoggedInApp`, its media destinations, navigation history and focus restoration.
Apps and the hero share the header above the Home shelves. Demo uses the shared
catalog and exits from the drawer. No launcher-specific media tab or layout
query participates in navigation.

Signed-out Home shows Apps and a sign-in banner after session restoration.
Suppress the banner during pending account cleanup. Keep Settings and
Requests reachable. Hide only the drawer when signed-out Requests opens
a detail, preserving the route owner and its view model.

### Order and launch local apps

Show every launchable package once using its resolved component. On Open,
resolve the preferred Leanback or ordinary launch intent again. Verify the same
enabled, exported component and preserve the category and new-task flag. Apps is inline
with no pins prerequisite, plus tile, picker, 24-app cap or routine hint.
Long-press for Open or Move. Keep the focused tile attached under the menu
so the drawer stays closed. Each Left/Right step saves synchronously.
Select/Back ends Move. Missing focus targets fall back to a surviving app, then
the fixed System settings tile.

Store order in `app-order-v1`. When absent, seed from surviving legacy pins,
preserve their key and append other catalog entries. Refresh removes missing
or duplicate IDs, keeps surviving order and appends new, reinstalled, pruned
or renamed components on return to the launcher or manual refresh. Commit under the IO mutex
before changing durable authority. Failed refresh shows non-durable apps
with save status and retry on refresh. Failed Move shows the error and keeps
visible order. Use the captured durable order after failed SharedPreferences
commits, since the in-memory map may already have changed.

### Focus and Back

Keep the Android system gear after the last app, even when the catalog is empty.
Exclude it from app persistence and Move. Left from the first tile opens the
drawer. Right returns to the remembered item on the current screen. A fresh
Home entry starts in Apps. Back from a media ribbon or the signed-out banner
moves to Apps, Back from Apps opens the drawer, and Back from the Home
drawer returns to content. A dialog or Move handles Back first.

Sample the displayed banner or, when absent, the app icon off the UI thread.
Prefer a distinct secondary hue when the artwork has one. Otherwise use
TV's standard color selection. Keep TV's focus settling delay and gradient
fade. Clear the tint for the gear. Fade between full-size Apps and the hero
without moving the first shelf. Keep Apps available while all shelves load.
With the hero disabled or only errors left, give focused shelves the full
viewport. Up from the first shelf or Back from any shelf restores Apps.

Other drawer destinations follow TV exit behavior unless the launcher is the
default Home app, in which case Back returns to Apps.

Use TV's Settings grid and its account controls with the launcher's session.
Add refresh or sign-in recovery, demo and Home selection to Account. Signed-out
Settings uses the same tiles for sign-in or cleanup, connection details, demo
and Home selection. Apply TV D-pad mode to the whole launcher, including dialogs.
Sign-in replaces the current content in the same Activity. Start server discovery
on entry. Distinguish a scan failure from a successful scan with no replies.
Keep focus in the URL field if a discovery reply arrives during manual entry.
Back closes the keyboard first. With it closed, Back cancels sign-in and
restores the invoking tile or banner.

Requests uses the shared Seerr screen and ViewModel. Discover, Search and My
Requests each retain their own grid position and continuation. Keep a single
near-end load per feed. The signed-out launcher uses public artwork and a
[standalone connection](accounts-and-persistence.md#seerr-connection-lifecycle).
Linked accounts use their own restrictions and matching Jellyfin library.
Follow the [request and pagination rules](api-and-caching.md#seerr-requests).
Demo requests stay in the visit.

### Connect or recover a session

Both the Home banner and Settings open the shared TV server and login screens.
Prefill an editable saved URL for ordinary sign-in. Recovery validates the saved
server against the rejected account. A successful login opens Home unless an
accepted link takes precedence. Cancelling retires pending work. A login that
already committed remains authoritative.

On a confirmed rejection, clear online content and mark the current sign-in
in the [session store](accounts-and-persistence.md#store-and-restore-credentials).
Check the account and session epoch before applying the result. Keep
**Settings → Sign in again** available after
restart, even offline. Failed or cancelled sign-in leaves the restriction in
place. A temporary outage alone keeps the usual cache and retry behavior.

Keep completed downloads available to their owner after restart, including
when online access or permission for new transfers is lost. While checking
local records, preserve the Downloads entry and a restored download route.
Apply the [download policy](downloads.md) separately to new transfers.

### Standard Home integration

The independent launcher declares a separate MAIN/HOME/DEFAULT filter and uses
singleTask. Ignore repeated MAIN+HOME while the launcher already shows unobstructed
Home in the foreground. Keep the current focus, scroll position and artwork.
Skip both app and media refreshes on the associated resume. Signed-in and demo
visits use the shared TV route to identify Home. Signed-out visits use the launcher tab.

From another screen or app, a MAIN+HOME intent without data returns to Apps.
It also dismisses a dialog or app edit. Cold handling runs only without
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
Return restores focus to the Home settings action and rechecks the default using public
intent resolution with exact component equality. Resolver/unknown/error results
show conservative not-selected status. Missing/blocked selectors produce a focused
message; System settings remains separately available. Firmware may not expose or
honor third-party Home selection. See the
[qualification record](launcher-verification.md) for evidence
levels and the unrun device checks.

## Launcher startup, queries and artwork

On the first signed-in foreground entry, warm the Jellyfin client and device
capability profile off the main thread, as in JellyScope TV. Signed-out Home
and demo visits skip this work.

The shared TV host loads account libraries through `GetUserLibrariesUseCase`.
Home fetches Continue Watching and Next Up from Jellyfin. Only JellyScope TV
publishes [Android Watch Next](tv-screen-behavior.md#watch-next).
Use the shared TV image loader for account media and the demo visit for sample
artwork. Signed-out Requests uses a separate public image loader with no
account credentials or disk cache.

`LauncherMediaRepository` refreshes account policy on foreground entry, manual
refresh and periodic work. Verify the current user, session and account epoch
before saving parental limits and download permission. Confirm a denial with a
second account check before marking a session rejected. Preserve transfer
checkpoints and offline copies. If a redirect strips authorization, retry
the account check without applying permissions or rejecting the account.

## Independent Android launcher state

The launcher has its own application sandbox and Keystore credentials. It uses
`auth-session` for login, restoration and logout; it never imports credentials
from the player application. Apps and settings remain usable while restoration
or authentication is pending. Passwords are transient editor values, not saved
instance state or preferences.

Older installations may retain files under `launcher-rows` and `launcher-artwork`.
The account cleaner removes matching files on account or server cleanup.
The launcher never reads those snapshots or writes replacement files.

### Finish logout and account removal

Use the shared TV Settings logout confirmation. With multiple saved accounts,
remove only the active account matching the displayed server and user. The
session store selects the first remaining account. Only the final account
uses full logout. Block removal while account identity is uncertain.
When downloads are affected, show their count and size before deletion.
Cancel releases the preview. If its records change, require fresh confirmation.
Follow the [download removal contract](downloads.md#offline-playback-progress-and-removal)
for durable cleanup. A signed-out launcher with pending cleanup offers
**Retry sign out**, including after restart. App order survives sign-out.

## Launcher configuration ownership

The TV app and launcher use the same library and Home data sources. Installed
app order and default-Home selection remain local to the launcher. The
[legacy plugin](launcher-plugin.md#wire-schema) is built separately.

## Optional Home helper boundary

The separate helper targets the existing launcher Activity with explicit MAIN,
CATEGORY_HOME and NEW_TASK, following the same Home behavior. Its service is exported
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
web-page deployment. Follow the [legacy installation guide](launcher-plugin.md#legacy-plugin-installation).

## Build the Home helper

```sh
./gradlew :android-launcher-home-helper:assembleRelease
adb -s DEVICE_SERIAL install -r android-launcher-home-helper/build/outputs/apk/release/android-launcher-home-helper-release.apk
```

Replace `DEVICE_SERIAL` with the selected development device. This local minified
APK uses debug signing and is not included in the main release-artifact or aggregate
verification scripts. Setup belongs to the [helper guide](../launcher/home-button-helper.md).
