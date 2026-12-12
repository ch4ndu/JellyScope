# Launcher plugin reference

[Launcher guide](../launcher/README.md#install-the-jellyfin-plugin) owns installation and
user-facing customization instructions. This page owns schema, authorization,
editor persistence and compatibility details.

## Plugin identity

Plugin ID: `29172c40-7d54-4d15-9673-a772a14d5f3c`. The assembly is
`Jellyfin.Plugin.Launcher.dll`; its embedded dashboard resource is
`Jellyfin.Plugin.Launcher.Configuration.configPage.html`. Build and runtime
compatibility limits are owned by the [installation guide](../launcher/README.md#install-the-jellyfin-plugin).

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

### Upgrade the launcher before the plugin

Plugin 0.3.0 accepts valid stored schema 1/2/3 and emits canonical schema 3,
preserving administrator rows and titles. The editor saves schema 3. Schema 1
permits the original five queries; schema 2 adds typed Recently Added; schema 3
adds Recently Released. Wire and nested-cache validation enforce these vocabularies.
Snapshot container version 2 is unchanged. Unknown future schemas are unsupported.
Install the updated launcher first: schema-1/2 clients reject schema 3 and retain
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

## Launcher behavior and remaining qualification

See [layout adoption](launcher.md#validate-layout-adoption) for client validation,
fallback and endpoint authorization. See
[launcher verification](launcher-verification.md#verification-checklist) for
authorized device and server checks. Exercise admin add/reorder/disable/save,
restricted-user projection, plugin absence, offline or invalid schema, account
switch/logout and TV focus across row changes. Host and source checks leave
live server behavior, browser rendering, installation and device geometry/focus
unqualified.

Owned source uses MPL-2.0. The separately built artifact follows the repository's
[licensing and distribution policy](../operations/licensing-and-distribution.md).
