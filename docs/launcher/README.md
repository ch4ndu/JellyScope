# JellyScope Launcher

JellyScope Launcher lets you open installed apps, browse Jellyfin, request
titles from Seerr and play media directly from Android TV Home. You can use it
without installing JellyScope TV. Each app has its own accounts and
[downloads](../user/downloads.md). The two apps share the navigation drawer,
media screens and player. You can open installed apps without signing in.

## Requirements and current status

- Targets Android TV, Google TV and Android-based Fire OS on **Android API 25+**;
  ARMv7, ARM64 and x86_64 builds. Vega OS and Fire OS 5/API 22 are excluded.
- There is no published launcher release. Local builds have limited device
  testing; setting the launcher as Home does not work on every firmware. See
  [support and verification limits](../engineering/launcher-verification.md).

Optional [Home-button helper setup](home-button-helper.md) covers firmware that ignores Home selection.

## Screens and everyday use

Press Left from the first app or press Back from Apps to open the drawer.
Move up or down to highlight a destination. Pause briefly or press OK to
select it. Press Right to return to the last item on the current screen.
Switching destinations follows JellyScope TV’s normal entry behavior. The
**System settings** gear is the last tile in Apps, separate from JellyScope’s
**Settings**.

| Destination | What opens |
| --- | --- |
| Home | Installed apps first, followed by the usual JellyScope TV shelves when connected |
| A library | Its TV browsing screen, including Recommended and Library where available |
| Search, Favorites or Discover | Search your server, open favorite items or explore your library |
| Requests | Browse Seerr, search for titles and check My Requests |
| Downloads | Manage transfers and play local copies saved by this launcher |
| Settings | Manage accounts, adjust playback and choose the default Home app |

**Open or move an app.** Select an app to launch it. Long-press for Open or
Move. The drawer stays closed while the menu is open. Use Left and Right
to reorder the app, then Select or Back to finish. The
launcher saves each move. New or reinstalled apps appear just before
the fixed gear. As you move through Apps, the background picks up an accent
from the focused banner or icon. Opening the gear takes you to Android settings.

**Connect to Jellyfin.** The launcher starts on Home without requiring sign-in.
Choose **Sign in** in the banner below Apps or open **Settings → Sign in**.
Select a server found on your network, choose **Scan again** or enter its
address manually. Use a password or Quick Connect. Back closes
the keyboard first. With the keyboard closed, Back cancels sign-in.
After sign-in the banner disappears and your libraries appear in the drawer.

**Browse and play.** Continue Watching and Next Up come directly from Jellyfin.
Press Down from Apps to browse the shelves. When the hero is enabled,
the highlighted title replaces Apps above the shelves. Press Up from the
first shelf or Back from any shelf to return to Apps.
Only JellyScope TV publishes to Android’s Watch Next feed.
Select a title to see its details. Choose Play or Resume
there. When signed in, open a season and press OK on an episode to play
it. Back returns to that episode. See [playback controls](../user/playback.md)
for player, queue and track options. To check the formats your device
supports, open **Settings → Advanced playback → Refresh capabilities**.

**Request a title.** Open **Requests** and connect to your Seerr server.
You can do this before signing in to Jellyfin. With an active Jellyfin account,
Requests uses its linked connection and restrictions. Scroll down to load more
posters. Select a movie or choose seasons of a show, review the request and
confirm it. Check **My Requests** for updates. [Seerr guide](../user/seerr.md)

**Try the demo.** Open **Settings** and choose **Try demo** in the Account row.
Browse the [sample library](../user/getting-started.md#try-the-demo) and try
Requests. Apps stay first on Home. Choose **Exit demo** to finish.

**Choose the default Home app.** In **Settings**, select **Choose default
Home app** in the Account row to check the current status. **Open Android
Home settings** opens the system selector when available.
Some firmware, including Fire TV variants, may prevent changing the Home app.

**Home and Back.** On Home, pressing Home again keeps your current row,
selection and scroll position. From another screen or app, Home returns to Apps.
From Continue Watching, another shelf or the sign-in banner, Back moves to Apps.
Back from Apps opens the drawer. Press Back once more to return to Apps.
During Move, Back finishes the move first.

## Build and install the launcher

Local APK build and installation commands are in the [launcher build guide](../engineering/launcher.md#build-and-install).

## Offline use and troubleshooting

- Open **Downloads** to play completed downloads offline, including after a
  restart.
- If Jellyfin rejects your sign-in, completed downloads stay available.
  Open **Settings → Sign in again**
  and reconnect with the same server and account.
- **Settings → Logout** signs out the active account. If you have another
  saved account, the launcher switches to it and keeps its downloads.
- Before deleting downloads during sign-out, the launcher shows how many
  downloads will be removed and their size. Cancel to keep them. If cleanup
  fails, choose **Retry sign out**. Your app order stays the same.

## Install the Jellyfin plugin

The current launcher loads libraries directly from Jellyfin. Installing the
old layout plugin has no effect on this version. For older clients, see
[legacy plugin installation](../engineering/launcher-plugin.md#legacy-plugin-installation).
