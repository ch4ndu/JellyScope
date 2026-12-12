# Launcher support and verification

The launcher targets Android TV, Google TV and Android-based Fire OS at API 25+,
with ARMv7, ARM64 and x86_64 builds. Vega OS and Fire OS 5/API 22 are excluded.
These are targets, not a list of qualified devices. Local APKs use debug signing
and are not published releases. Plugin installation and live server behavior
remain unqualified.

## Evidence levels

Earlier TiVo Stream 4K checks on Android 12 covered installation, cold launch,
the former external media handoff, focus restoration and a physical Home-helper
path. Local playback, Downloads and the shared TV screens need fresh device checks.

| Area | Remaining limits |
| --- | --- |
| Installation | Firmware-specific restrictions remain possible; TiVo testing required removal of CoreService. This is not a general recommendation to remove system software. |
| Ordinary app | Full login/IME, sustained playback, physical-remote timing, process death, large-font layouts and lifecycle combinations remain unqualified. |
| Replacement Home | Saved Home selection has disagreed with effective system routing; full replacement-Home behavior and reboot persistence remain unqualified. |
| Optional Home helper | Held/repeated Home, all originating apps, fallback and reboot persistence remain unqualified. |

## Verification checklist

Record device model, firmware, API/ABI, remote, APK hash and results for each
check. Host builds and source inspection do not establish device behavior.

1. Verify install, update, restart and ordinary launch.
2. Check Apps inventory and Move persistence. Sign in from Jellyfin and
   verify custom shelves open. Repeat from Settings and expect Home.
   Play a movie and select a signed-in season episode with OK. Check that
   playback stays in the launcher and Back restores the episode.
3. After a confirmed rejection, restart offline and resume a completed
   download. Verify sign-in stays available and new transfers stay blocked.
   Reconnect with the same account. Check download removal and cancellation.
4. Check rapid tab traversal, long library names and large fonts. Return to a
   repeated title on its original shelf. Test Requests with standalone, linked
   and demo accounts. On a later My Requests page, request another season
   and check Back restores the selected poster. Continue scrolling. Confirm
   a new parental restriction clears the catalog and any pending confirmation.
5. Compare ordinary Back with default-Home Back. Verify cold/repeated physical Home,
   selector return, process recreation and reboot. Saved selection alone is insufficient.
6. Start offline, reconnect and refresh the library tabs. Check empty shelves,
   plugin save/reorder/hide, restricted-user visibility, invalid configuration
   and plugin absence on a matching development server.
7. For the optional helper, test physical Home from another app and the stock launcher,
   held/repeated presses, normal Back and behavior after disabling the helper.

### Sign-in and remote Back

Check the password field with the keyboard visible, then with it dismissed
while the field still has focus. Include API 25–29 where possible. The first
Back closes a visible keyboard. With it hidden, one Back should cancel and
return focus to the originating Jellyfin Connect action, Settings tab or
recovery panel. Check Quick Connect cancellation and held Back for duplicate
navigation. Press Home during each pending sign-in method and verify Apps
regains focus. Compare the ordinary TV app against its existing login behavior.

Device installation, settings changes and runtime checks require authorization
under the [development workflow](workflow.md#manual-and-platform-validation).
Record detailed results with the task evidence rather than extending this guide
with dated execution logs.
