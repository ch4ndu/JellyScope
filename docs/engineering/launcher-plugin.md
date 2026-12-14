# Launcher plugin reference

The current [Android launcher](../launcher/README.md) uses the same library
screens as JellyScope TV. It does not query the layout plugin. The following
schema, query and compatibility notes describe the separate server project
and older launcher versions that consumed its layouts.

## Plugin identity

Plugin ID: `29172c40-7d54-4d15-9673-a772a14d5f3c`. The assembly is
`Jellyfin.Plugin.Launcher.dll`; its embedded dashboard resource is
`Jellyfin.Plugin.Launcher.Configuration.configPage.html`. Build and runtime
compatibility limits are owned by the [legacy installation notes](#legacy-plugin-installation).

## Dashboard editing

Use an elevated user session for both editor requests. `GET /Launcher/Libraries`
returns visible libraries, the full layout and stored status.
`POST /Launcher/Configuration` saves only when `baseStatus` and `baseRevision`
match the stored snapshot. A save returns canonical layout and revision.
HTTP 409 keeps the draft across page shows and library refreshes.
**Reload saved layout** discards it and loads the current layout.

Semantic invalidity shows safe defaults and an admin warning. Saving the
recovery draft replaces invalid settings. Malformed XML is overwritten with
defaults by Jellyfin's base loader before the plugin can observe or report it.
Failed updates restore the previous in-memory reference and report failure.
Persistence uses the host's XML mechanism without a crash journal. Plugin
controller reads return detached snapshots. The generic host GET returns its
base configuration object.

## Wire schema

`GET /Launcher/Configuration` requires a real user session without an API key
or user-ID override. Custom routes require real user sessions and send
`Cache-Control: no-store` with camelCase JSON. The generic host API uses PascalCase.
The launcher owns account-scoped last-good caching.

| Field | Contract |
| --- | --- |
| `schemaVersion` | Integer `3`; launcher also accepts legacy `1` and `2` |
| `revision` | 64 hexadecimal characters; server SHA-256 of canonical content |
| `playbackPreference` | `jellyscope` selects the launcher's built-in JellyScope player |
| `rows` | Ordered array of 0–12 rows with unique IDs |
| Row `id` | `[a-z0-9][a-z0-9_-]{0,63}` |
| Row `title` | 1–80 characters, without controls or line separators |
| Row `visible` | Boolean |
| Row `aspect` | `landscape`, `poster`, or `square` |
| Row `tab` | Optional `essentials` or `jellyfin`; absent/null uses the query default |
| Row `query` | `resume`, `nextUp`, `latest`, `favorites`, `library`, `latestMovies`, `latestEpisodes`, `latestSeries`, `releasedMovies`, `releasedEpisodes`, or `releasedSeries` |
| Row `libraryId` | Required nullable field; otherwise 32 lowercase hex GUID, Jellyfin N format |
| Row `limit` | Integer 1–20 |

The dashboard keeps **Essentials** (`essentials`) and **Jellyfin** (`jellyfin`)
for compatibility. The launcher displays eligible rows from both together on
**Jellyfin** in configuration order. **Home** starts with installed apps and
uses the standard TV shelves.

All listed fields except `tab` are required. Unknown additional fields are ignored, but an
unknown schema, query, aspect or playback preference rejects the complete layout.
`library` and all three Released queries require a library ID; other queries may optionally be scoped to one.
No arbitrary URL, intent, script, filter program, credential or user override is
accepted. The defaults are Play Next, Up Next, Recently Added, three separate
Recently Added rows for movies, series and episodes, and Favorites.
The 12-row limit applies across both dashboard tabs. Existing stored
titles are preserved, including older Continue Watching/Next Up labels.

Absent/null placement maps Resume, Next Up and Favorites to Essentials, and
Latest/Library and the typed Added/Released queries to Jellyfin. Canonical responses emit explicit placement. The optional tab field remains readable in legacy schema-1 configurations and
snapshots. Explicit unknown placement
is invalid. Moving a row changes the canonical revision but not its media-query
identity, so compatible cards remain cached. Revisions may change across plugin
versions as canonical fields expand; they are not stable cross-version IDs.

### Legacy client compatibility

Plugin 0.3.0 accepts valid stored schema 1/2/3 and emits canonical schema 3,
preserving administrator rows and titles. The editor saves schema 3. Schema 1
permits the original five queries; schema 2 adds typed Recently Added; schema 3
adds Recently Released. Wire and nested-cache validation enforce these vocabularies.
Snapshot container version 2 is unchanged. Unknown future schemas are unsupported.
Schema-1/2 clients reject schema 3 and retain
cached/default layouts. An older client cannot decode a schema-3 cache and falls
back to defaults.

### Build row queries and project access

`latestMovies`, `latestEpisodes` and `latestSeries` use recursive `/Items` requests
with exactly Movie, Episode or Series, DateCreated descending, the configured
limit and optional parent library. Episodes are individual items; Series orders
series creation, not the addition of episodes to an existing series. Their query
identities isolate their card caches from the original mixed `latest` query.

`releasedMovies`, `releasedEpisodes` and `releasedSeries` use the same exact-type
recursive `/Items` shape with a required selected library, `PremiereDate` descending
and a UTC `maxPremiereDate` captured once per refresh. The client excludes missing,
unparseable or later premiere dates using the existing domain mapper. Series
means its own premiere, not a newly released child episode. Filtering a bounded
page may yield fewer cards than the limit; no pagination fills the difference.
The nullable transport cutoff is omitted for every existing query.

`library` queries recursive Movie/Episode items ordered by DateCreated descending.
`latest` uses Jellyfin's Latest endpoint, including its episode grouping. Next Up
excludes resumable episodes; Favorites adds the IsFavorite filter. Responses
omit inaccessible library-scoped rows, including their titles, and hash the
projected content. Media requests still execute with the signed-in user's token.

## Legacy plugin installation

The plugin targets Jellyfin Server 12.4. Manual installation and live behavior
remain unverified. There is no published catalog entry or installable ZIP.

1. Obtain a matching plugin build using the [engineering build instructions](launcher.md#build-the-server-plugin).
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
5. Save a small layout in the dashboard, reload it and check the stored settings.
   Only a client that implements this legacy protocol can display these rows.

Jellyfin documents its [manual plugin directory/restart procedure](https://jellyfin.org/docs/general/server/plugins/#manual).
For stale version/status after replacement, inspect `meta.json` and startup logs.
Folder names do not update manifest metadata.

To update, stop Jellyfin, back up the existing plugin/configuration, replace the
plugin build, restart and repeat the checks. To roll back, restore the previous
build/configuration. To remove, stop Jellyfin and remove only this plugin's folder;
retain configuration XML if settings should survive reinstall. A launcher may
retain its last-good layout after removal rather than immediately showing defaults.

### Customize the server layout

Open **Dashboard → Plugins → JellyScope Launcher** as an administrator. One layout
is shared by all launcher users/devices; inaccessible library rows are omitted per
user. These controls apply to legacy clients only.

| Control | Available customization |
| --- | --- |
| Add row / Remove | 0–12 custom rows, including hidden rows |
| Title | 1–80 characters; control characters/line separators are rejected |
| Visible | Show/hide a row without deleting its configuration |
| Tab | The legacy launcher shows rows from both dashboard tabs together under Jellyfin |
| Query | Play Next, Up Next, Recently Added, Recently Added/Released Movies/Episodes/Series, Favorites or Newest items in library |
| Library | All available libraries or one accessible library; Library and Released queries require one |
| Aspect | Landscape, Poster or Square artwork |
| Limit | 1–20 cards per row |
| Up / Down | Set the order of the custom shelves |
| Playback app | The legacy launcher uses its built-in JellyScope player |

**Play Next** uses resumable media; **Up Next** excludes resumable episodes.
Recently Added uses server addition dates; Recently Released uses the selected
library's premiere dates and excludes unknown/future dates. Series rows describe
series, not newly added/released child episodes. Released rows may underfill.
These are Jellyfin queries rather than Android's cross-app Watch Next feed; see
[query semantics](#wire-schema) for exact behavior.

New rows start on Jellyfin with Recently Added, landscape artwork and limit 20.
Changing Query preserves an explicitly selected Tab. **Refresh libraries** updates
choices while preserving the draft; **Reload saved layout** discards draft edits.
Save failures preserve the draft. Unavailable libraries remain selectable as
unavailable entries until replaced or removed. Saving zero rows clears the custom shelves. Home keeps Apps and the standard TV shelves.

The plugin cannot change app order, tab names/count, login, system settings,
wallpaper/theme, custom filters or links, or per-device/per-user layouts.

Owned source uses MPL-2.0. The separately built artifact follows the repository's
[licensing and distribution policy](../operations/licensing-and-distribution.md).
