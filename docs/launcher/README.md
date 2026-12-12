# JellyScope Launcher

JellyScope Launcher lets you open installed apps, browse Jellyfin, request
titles from Seerr and play media directly from Android TV Home. You can use it
without installing JellyScope TV. Each app has its own accounts and
[downloads](../user/downloads.md). The optional Jellyfin plugin controls
the custom shelves on the **Jellyfin** tab.

See [launcher engineering](../engineering/launcher.md) and the
[plugin reference](../engineering/launcher-plugin.md) for technical details.

## Requirements and current status

- Targets Android TV, Google TV and Android-based Fire OS on **Android API 25+**;
  ARMv7, ARM64 and x86_64 builds. Vega OS and Fire OS 5/API 22 are excluded.
- The optional plugin targets **Jellyfin Server 12.4**. Other versions are unqualified.
- There is no published launcher release. Local builds have limited device
  testing; setting the launcher as Home does not work on every firmware. See
  [support and verification limits](../engineering/launcher-verification.md).

Optional [Home-button helper setup](home-button-helper.md) covers firmware that ignores Home selection.

## Screens and everyday use

Use Left and Right to move along the header. Press Down to enter the selected
screen. The three grouped controls on the right are **Discover**, **Requests**
and **JellyScope Settings**. The separate gear opens Android system settings.

| Destination | What opens |
| --- | --- |
| Home | Installed apps first, followed by the usual JellyScope TV shelves when connected |
| Jellyfin | Custom shelves in server order or the seven built-in shelves listed below |
| A library | Its TV browsing screen, including Recommended and Library where available |
| Search, Favorites or Discover | Search your server, open favorite items or explore your library |
| Requests | Browse Seerr, search for titles and check My Requests |
| Downloads | Manage transfers and play local copies saved by this launcher |
| JellyScope Settings | Sign in, manage accounts and change playback and launcher preferences |

**Open or move an app.** Select an app to launch it. Long-press for Open or
Move. Use Left and Right to reorder it, then Select or Back to finish. The
launcher saves each move. New or reinstalled apps appear at the end.

**Connect to Jellyfin.** The launcher starts on Home without requiring sign-in.
Use **JellyScope Settings → Sign in** to return to Home after connecting,
or **Jellyfin → Connect to server** to open your custom shelves. Enter your
server address and use a password or Quick Connect. Back closes the keyboard
first. With the keyboard closed, Back cancels sign-in.

**Browse Jellyfin shelves.** The default shelves are Play Next, Up Next,
Recently Added, Recently Added Movies, Recently Added Series, Recently Added
Episodes and Favorites.

**Browse and play.** Select a title to see its details. Choose Play or Resume
there. When signed in, open a season and press OK on an episode to play
it. Back returns to that episode. See [playback controls](../user/playback.md)
for player, queue and track options.

**Request a title.** Open **Requests** and connect to your Seerr server.
You can do this before signing in to Jellyfin. With an active Jellyfin account,
Requests uses its linked connection and restrictions. Scroll down to load more
posters. Select a movie or choose seasons of a show, review the request and
confirm it. Check **My Requests** for updates. [Seerr guide](../user/seerr.md)

**Try the demo.** Open **JellyScope Settings**. If signed out, choose
**Try demo**. If signed in, choose **Launcher preferences → Try demo**.
If Jellyfin rejected your sign-in, the same panel is labeled
**Sign-in and launcher preferences**.
Browse the [sample library](../user/getting-started.md#try-the-demo) and try
Requests. Apps stay first on Home. Choose **Exit demo** to finish.

**Choose the default Home app.** Open **JellyScope Settings**. If signed in,
open **Launcher preferences** to reach the account panel. From that panel,
choose **Launcher preferences → Choose default Home app** to check the current
status. **Open Android Home settings** opens the system selector when available.
Some firmware, including Fire TV variants, may prevent changing the Home app.

**Home and Back.** When the launcher receives Home, focus returns to Apps.
Back from Jellyfin shelves returns to the tab, then Home. Below Apps on Home,
Back focuses Apps. From Apps, Back exits unless Android reports the launcher
as the default Home app.

## Build and install the launcher

Local APK build and installation commands are in the [launcher build guide](../engineering/launcher.md#build-and-install).

## Install the Jellyfin plugin

The plugin is optional: without it, the launcher uses its default media layout.
There is **no published catalog entry, repository feed or installable release ZIP**.
Manual installation remains unverified.

**Update the launcher before installing plugin 0.3.0.** Older launchers cannot
use its layouts. The updated launcher also works with the previous plugin.

1. Obtain a matching plugin build using the [engineering build instructions](../engineering/launcher.md#build-the-server-plugin).
2. Locate the running server's actual plugins directory and stop that server or
   container. Common examples are `/var/lib/jellyfin/plugins` on Linux,
   `%ProgramData%\Jellyfin\Server\plugins` for Windows tray installs, and
   `%UserProfile%\AppData\Local\jellyfin\plugins` for direct Windows installs.
   Containers use the plugins directory in their persistent volume.
3. Use the existing plugin subdirectory, or create `JellyScopeLauncher_0.3.0.0`. Copy
   `Jellyfin.Plugin.Launcher.dll` and its generated `.deps.json` from the output.
   The `.pdb` is optional debugging information. Do not copy server/framework
   assemblies from NuGet; Jellyfin supplies those. Give the server service account
   access to the plugin directory and permission to maintain plugin metadata.
4. Restart Jellyfin. In its administrator dashboard, open **Plugins**, confirm
   **JellyScope Launcher** is loaded/enabled, then open its configuration page.
   If absent or failed, inspect server startup logs, version and file permissions.
   `meta.json` is not packaged; 12.4 loader behavior remains unqualified.
   Copying the DLL does not prove loading. Never force incompatible plugins Active.
5. Save a small layout, then open **JellyScope Settings → Launcher preferences →
   Refresh library**. Under **Connection details**, confirm the status reads
   **Layout: Current server configuration**. Check the rows on the Jellyfin
   tab and verify a restricted user's library access before deploying broadly.

Jellyfin documents its [manual plugin directory/restart procedure](https://jellyfin.org/docs/general/server/plugins/#manual).
For stale version/status after replacement, inspect `meta.json` and startup logs.
Folder names do not update manifest metadata.

To update, stop Jellyfin, back up the existing plugin/configuration, replace the
plugin build, restart and repeat the checks. To roll back, restore the previous
build/configuration. To remove, stop Jellyfin and remove only this plugin's folder;
retain configuration XML if settings should survive reinstall. A launcher may
retain its last-good layout after removal rather than immediately showing defaults.

## Customize the server layout

Open **Dashboard → Plugins → JellyScope Launcher** as an administrator. One layout
is shared by all launcher users/devices; inaccessible library rows are omitted per
user. Changes take effect after **Save** and **Refresh library** in the launcher.

| Control | Available customization |
| --- | --- |
| Add row / Remove | 0–12 custom rows, including hidden rows |
| Title | 1–80 characters; control characters/line separators are rejected |
| Visible | Show/hide a row without deleting its configuration |
| Tab | The launcher shows rows from both dashboard tabs together under Jellyfin |
| Query | Play Next, Up Next, Recently Added, Recently Added/Released Movies/Episodes/Series, Favorites or Newest items in library |
| Library | All available libraries or one accessible library; Library and Released queries require one |
| Aspect | Landscape, Poster or Square artwork |
| Limit | 1–20 cards per row |
| Up / Down | Set the order of the custom shelves |
| Playback app | The launcher uses its built-in JellyScope player |

**Play Next** uses resumable media; **Up Next** excludes resumable episodes.
Recently Added uses server addition dates; Recently Released uses the selected
library's premiere dates and excludes unknown/future dates. Series rows describe
series, not newly added/released child episodes. Released rows may underfill.
These are Jellyfin queries rather than Android's cross-app Watch Next feed; see
[query semantics](../engineering/launcher-plugin.md#wire-schema) for exact behavior.

New rows start on Jellyfin with Recently Added, landscape artwork and limit 20.
Changing Query preserves an explicitly selected Tab. **Refresh libraries** updates
choices while preserving the draft; **Reload saved layout** discards draft edits.
Save failures preserve the draft. Unavailable libraries remain selectable as
unavailable entries until replaced or removed. Saving zero rows clears the custom shelves. Home keeps Apps and the standard TV shelves.

The plugin cannot change app order, tab names/count, login, system settings,
wallpaper/theme, custom filters or links, or per-device/per-user layouts.

## Offline use and troubleshooting

- If the plugin is missing or returns an invalid layout, the launcher uses
  the last valid layout or its defaults. Check **JellyScope Settings →
  Launcher preferences → Connection details**.
- Open **Downloads** to play completed downloads offline, including after a
  restart. Posters on cached shelves can remain visible without a local video.
- If Jellyfin rejects your sign-in, completed downloads stay available.
  Open **JellyScope Settings → Sign-in and launcher preferences → Sign in**
  and reconnect with the same server and account.
- Before deleting downloads during sign-out, the launcher shows how many
  downloads will be removed and their size. Cancel to keep them. If cleanup
  fails, choose **Retry sign out**. Your app order stays the same.
- For an empty Jellyfin tab, check row visibility, library access and
  available media, then choose **Refresh library**.
- Recheck permissions when rows disappear. Offline data cannot discover new remote
  access restrictions until a server check succeeds.
