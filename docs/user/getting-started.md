# Getting Started

[All user guides](../USAGE.md)

## Install and upgrade

Use the build supplied for your platform; a source checkout does not imply a
public download or store listing. Android phone and TV packages share an app ID
and cannot coexist on one device. Updating requires the same variant and signing
key. Uninstalling to change signing deletes local data and downloads. Old builds
using `com.jellyscope` are a separate app and do not migrate automatically.

[JellyScope Launcher](../launcher/README.md#screens-and-everyday-use) has its own
app ID. You can use it alone or alongside JellyScope TV. Sign in separately in
each app. Downloads stay in the app that saved them.

On macOS, quit JellyScope before replacing the app in Applications. iPhone/iPad
updates follow the supplied TestFlight or provisioned-install route; an arbitrary
IPA or simulator build is not a general installer. Apple TV remains an unsupported
preview. See [build artifacts and installation](../BUILD.md#installing-and-upgrading)
for local build paths and developer install commands, and [supported platforms](../../README.md#platforms)
before choosing a package.

## Try the demo

Choose **Try demo** on the opening server screen. In the launcher, open
**JellyScope Settings** and choose **Try demo** if signed out, or
**Launcher preferences → Try demo** if signed in. If Jellyfin rejected
your sign-in, open **Sign-in and launcher preferences → Try demo**.

The usual Home, library, search and detail screens use a bundled snapshot
of 60 movies and 20 series from TMDB.
Explore seasons, episodes and listed specials, look up a cast member or save
a favorite. Some episodes use numbered labels.
Featured titles and shelves shuffle when you enter and keep their order as
you browse. **Play** displays a short message. Artwork loads while you browse.
TMDB credits appear at the bottom of demo details, after the recommendations.

Open **Requests** to try discovering a title, selecting seasons and confirming
a sample request. Choose **Exit demo** to finish. Your sample requests
and favorite changes last only for that visit.

## Connect, browse, and find content

Add a server by discovery where available or enter its URL, then use a password
or Quick Connect. For multiple accounts, use **Switch** on phones, tablets, and
macOS; **Switch Users** on Android TV; or **Settings → Manage Accounts** on
Apple TV. The TV tile opens **Switch account**.

Choose a library from the **Library** title on phones, tablets, and macOS, or
from the JellyScope TV drawer or the launcher's top tabs.
Movie and show libraries offer **Recommended** and
**Library**. In **Library**, use **Sort** and **Filters**; deselect filters and
choose **Apply**, or use Android TV's **Clear filters**. Available choices vary
by library. Touch/desktop layouts also offer grid and list modes.
**Appearance → Remember last library view** controls restoration.

Detail pages provide **Favorite** or **Unfavorite** and **Mark watched** or
**Mark unwatched**. Favorites appear on Home and through the library's favorite
filter. Apple TV also has a dedicated **Favorites** tab. Changing watched state
can change whether a title appears in **Continue Watching**.

**Find** searches titles, collections, and people on shared layouts and Android
TV. Phones, tablets, and macOS also offer mood/genre, runtime, watched, and
person filters; cast links open person pages. **Discover** contains genres,
studios, collections, suggestions, and upcoming episodes. Apple TV instead has
Home, Favorites, Libraries, Search, Downloads, and Settings tabs; Libraries
includes sort/filter views, Search accepts text/year, person, genre, runtime,
and watched filters, and there is no separate Discover tab.

### Choose a media version

On phones, tablets, macOS, Android TV, and Apple TV, a movie or episode with at
least two valid sources shows **Version** on its detail page. Choose the version
before **Play** or **Download**, then check the audio tracks, subtitle tracks,
and media information for that source. The choice applies to the current detail
and playback session; it is not a global preferred-version setting. The picker
is hidden when only one source is available. For a series or season, make the
choice on the concrete episode where it is offered.

## Kids viewing

JellyScope selects Kids viewing on Android/iOS phones and tablets from the
account's parental rating. It plays one chosen video at a time: recommendations
are choices, not an autoplay queue. The watch page supports selecting another
title, fullscreen, and permitted downloads.

Swipe down on the watch-page video, or use its minimize button, to keep watching
in a small window while browsing. From fullscreen, swipe up or down to return to
the watch page, then down to minimize. The window scales with the available space
on phones and tablets, with a practical minimum size. It starts at the bottom-right;
drag it to any corner. Tap it to reopen the watch page, use its play/pause or
Replay control, or close it. Back navigates the app while the window is small.
Choosing another video opens its watch page with your selected playback options.

The normal player's queue, Up Next, and automatic episode advance do not apply.
See [Kids engineering](../engineering/kids-viewing.md) for eligibility and
lifecycle details.

## Account changes and saved files

Switching accounts preserves their downloads. Removing an account or signing out
can remove downloaded media after confirmation; see [download removal](downloads.md).
Refreshing download permission requires authenticating the same account again,
not removing it. Downloaded OpenSubtitles files have a separate lifecycle and
remain until explicitly cleared through subtitle settings.

Image quality is available under **Settings → Appearance → Image quality**.
**High** is the default. **Medium** and **Low** reduce artwork resolution where
possible; compare sharpness and scrolling on your screen before choosing.
The choice is saved on this device and does not change video quality.
