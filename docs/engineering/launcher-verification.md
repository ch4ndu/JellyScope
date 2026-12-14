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
2. Check Apps first on Home, the fixed gear last, Move persistence and return
   from Android settings. Verify the sign-in banner only appears when signed out.
   Try sign-in from the banner and Settings, then compare the drawer with TV.
   Play a movie and select a signed-in season episode with OK. Check that
   playback stays in the launcher and Back restores the episode.
3. After a confirmed rejection, restart offline and resume a completed
   download. Verify sign-in stays available and new transfers stay blocked.
   Reconnect with the same account. Check download removal and cancellation.
4. Check rapid drawer traversal, long library names and large fonts. Return to a
   repeated title on its original shelf. Test Requests with standalone, linked
   and demo accounts. On a later My Requests page, request another season
   and check Back restores the selected poster. Continue scrolling. Confirm
   a new parental restriction clears the catalog and any pending confirmation.
5. From a Home ribbon, enter the drawer with Left and press Right to restore
   the same item. Check Back from Continue Watching to Apps, then to the drawer,
   then back to Apps. Try rapid reversals and a single short shelf. Check the
   accent on a multicolor banner and the fallback on a single-color icon.
   Check the neutral gear and poster tint after returning to media. Press Home
   twice on a later app, a scrolled media row and the signed-out banner.
   Verify no reload, scroll or focus change. In demo, press Play on a Home
   poster and confirm Home dismisses the unavailable-action dialog.
   From details, playback, Settings and another app, Home should return to Apps.
   Verify cold Home, selector
   return, process recreation and reboot.
   Saved selection alone is insufficient.
6. Test offline startup, restoration and reconnect. Check empty and removed
   libraries, download permission changes and account recovery. Confirm the
   launcher sends no layout-plugin requests.
7. Check **Advanced playback → Refresh capabilities** in Settings. Test a
   same-server redirect and a redirect to another host's sign-in page. The
   latter must leave the saved account and download permission unchanged.
8. Resume the launcher and stop playback. Check the Home rows still load and
   only JellyScope TV updates Android Watch Next.
9. With two saved accounts, log out of the active one. Verify that the
   download prompt covers only that account, the second account becomes
   active and its downloads remain available after restart.
10. For the optional helper, test physical Home from another app and the stock launcher,
   held/repeated presses, normal Back and behavior after disabling the helper.

Check that signed-in Account tiles switch, add and sign out of launcher accounts.
Verify row memory between Account and Appearance, and check that the sign-in
form for both standalone and linked Seerr rejects an empty Jellyfin password.

### Sign-in and remote Back

Open sign-in from both the banner and Settings. Check that a network scan
starts, a discovered server is selectable and a late reply leaves manual
entry focused. Retry after a scan failure and after a scan with no replies.
Check that focus remains visible in both cases.

Check the password field with the keyboard visible, then with it dismissed
while the field still has focus. Include API 25–29 where possible. The first
Back closes a visible keyboard. With it hidden, one Back should cancel and
return focus to the Home banner or the initiating Account tile in Settings.
Check Quick Connect cancellation and held Back for duplicate navigation. Press Home during each pending sign-in method and verify Apps
regains focus. Compare the ordinary TV app against its existing login behavior.

Device installation, settings changes and runtime checks require authorization
under the [development workflow](workflow.md#manual-and-platform-validation).
Record detailed results with the task evidence rather than extending this guide
with dated execution logs.
