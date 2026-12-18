# Subtitle Selection And Assets

See the [documentation map](../README.md) and [user guides](../USAGE.md).

## Direct OpenSubtitles And Local Subtitle Assets

<a id="why"></a>
<a id="subtitles-and-opensubtitles"></a>

### Authenticate search and downloads

- Call `https://api.opensubtitles.com/api/v1` through `OpenSubtitlesApi` in
  `transport` and the account-qualified repository/core clients. Send
  the consumer key and JellyScope client identification header. Use a
  separate credential-free download client.
- Keep downloads on HTTPS allowlisted OpenSubtitles hosts across at most
  three redirects. Search can follow one canonical redirect to the exact
  HTTPS API host and search path. Validate before sending the key.
- Log only the closed operation, identity-free query shape, numeric HTTP
  status, coarse content type, result/query counts and exception/immediate
  cause types. Omit URLs, keys, response bodies, titles and paths.
- Keep device-global settings across Jellyfin logout. Store the per-install
  consumer key, the only secret, using existing `SecureStore` with its
  platform limits. Persist `NoPreference`, `PreferHearingImpaired` or
  `PreferForced`. Unknown or absent preference means `NoPreference`.
  The ignored repo-root development property supplies a local runtime default
  only with no persisted key. Keep it out of the getter, settings, logs and
  distribution. A shared embedded key would expose quota and require rotation
  and revocation policy.

### Rank and display search results

- Search from movie or concrete episode Detail. Prefer IMDb and season/episode
  identity. Fall back to movie title/year or series title/season/episode.
  Omit the episode production year because the provider interprets it as
  the series year. Normalize preferred language to OpenSubtitles codes.
- Sort by query specificity (IMDb plus season/episode, IMDb alone, title),
  installability, requested hearing-impaired or forced match, normalized
  release-name similarity to the selected source basename, trusted flag,
  rating, downloads and original API encounter order. Missing preferences
  or basename evidence are neutral. Preference never filters.
- Default nullable provider flags to false at the DTO boundary and skip
  incomplete result/file rows independently. Reduce source path to basename
  at DTO mapping. Keep full paths out of requests, logs, diagnostics, UI and
  storage. The top candidate is ranked only. The user chooses whether to
  install it.
- Keep raw results keyed by provider file ID in `LazyColumn.items`. Localize
  and build each row inside its composed item. See
  [picker actions and row data](player-interactions.md#controls-overlay).
- Use returned remaining-download and reset values and show quota after a
  download. Never hardcode authenticated quota. Anonymous guidance is
  five downloads per 24 h per IP under the provider policy at qualification.

### Install and apply a local asset

- Accept single-file SRT/WebVTT up to 5 MiB. Reject empty, HTML and unknown
  payloads. Decode supported UTF and normalize to UTF-8 WebVTT in persistent
  app-private storage. Run decode, canonicalization, final byte encoding,
  server-file canonicalization and upload Base64 on the injected worker.
  Keep network calls outside those CPU blocks and the mutation owner.
  Keep raw `ByteArray` as a data-owned carrier without stable domain annotation.
- Key metadata and selection by server, user, item and media source.
  Keep files and Room assets across logout until explicit deletion.
  Store opaque file/provider identifiers, display/format flags, usage and
  sync baseline/confirmation. Add fields only with a consumer. Generate
  paths locally and keep source FPS transient to search.
- Allow dismissal during install. The accepted install conditionally selects
  the durable asset for Play. Detail keys its selection owner by server,
  user, item and media source, and advances the revision on explicit selection
  changes. Dismissal or reopening alone leaves the choice current.
  `OpenSubtitleSearchDialog` captures the owner and revision in
  `DetailSubtitleSelectionToken` at Install. On acknowledgement, the dialog
  passes only the asset to the current callback when that token still matches
  the current token. A newer explicit choice keeps its selection even if the
  earlier asset was installed.
- Use `SubtitleSelectionIntent.LocalAsset` without a synthetic stream
  index. The sealed `SubtitleAsset` distinguishes authenticated
  `JellyfinRemote` from verified `LocalFile`. Resolve locals through
  Media3 configurations, AVFoundation WebVTT legible composition or desktop
  mpv `sub-add` without Jellyfin headers. Off immediately removes a local
  track. [Runtime](playback-runtime.md#apply-or-retire-a-track-recovery) owns
  nonfatal activation repair and server fallback.

### Serialize file and selection changes

- Use one app-scoped FIFO `LocalSubtitleMutationCoordinator` for files,
  assets and selections. Qualify raw Room storage in DI and expose the
  coordinator-backed `SubtitleSelectionStore` for ordinary writes and
  account/server/global cleanup. Immediate work reserves its monotonic
  ticket and submits under one short lock. FIFO governs persistence.
  Per-key tickets and key/account/server/global barriers qualify delayed work.
- Reserve install before download/normalize. Write file, asset, then
  conditional selection. A newer selection preserves the installed asset
  without auto-selecting it. A newer delete, clear, account, server, repair
  or reconciliation barrier prevents resurrection. Delete or repair clears
  matching selection before metadata and file. Reconcile snapshot and
  mutation in one request. Recreate a missing file when deduplication
  finds its metadata.
- File deletion succeeds if already absent. If deletion fails and the file
  remains, throw exactly `Unable to delete local subtitle file.` without
  path or identity.
- Cancellation before start skips persistence. After start, wait for
  non-cancellable in-actor compensation before rethrowing the original
  failure/cancellation. Attempt every applicable cleanup and clear only the
  matching selection. Failed/cancelled sync upsert restores its exact prior
  row only under the same asset generation and claim/order. Terminal or
  inapplicable updates give commit and compensation one finalization winner
  and only that winner releases. Shutdown and undelivered work settle without
  leaving FIFO gaps.

### Reconcile and sync with Jellyfin

- Sync uploads sequentially in the app. Check current-user permission.
  Jellyfin upload cannot name a source, so only a single or selected primary
  source is eligible. Alternate sources stay `LocalOnlyAlternateSource`.
- Compare canonical server WebVTT and language/forced/hearing-impaired flags
  before POST and after successful or ambiguous dispatch. Automatically
  reconcile stale Uploading and Reconciling without repeating POST. At each
  login boundary, one bounded current-account snapshot admits
  `UploadedUnconfirmed` through ordinary lease/reconciliation. Keep it out
  of the live pending query and automatic POST. Manual Retry posts only after
  reconciliation conclusively finds no match. Current playback stays local;
  later stored launch can prefer the confirmed server track with local fallback.
- Run network work outside the actor with one active asset-generation/order
  claim. Re-read and validate it inside the actor on each returned state update
  to reject results after delete, clear or reinstall. One startup owner
  awaits storage reconciliation before observing sessions or pending assets.
  Non-cancellation failure logs one fixed sanitized diagnostic before
  observation. Cancellation rethrows and stops observation.
- Run one network job at a time, cancel at account switch and resume stale
  work next launch. Keep subtitle sync off WorkManager, `BGTaskScheduler`
  and desktop daemons. Unrelated jobs such as Android TV Watch Next retain
  their own scheduling.

## Selection and delivery

### Resolve launch and stored choices

- Build selectable identities over the complete Subtitle list, including
  external and unsupported entries. Use a nonnegative actual index or the
  original list position when missing. Omit negative and all colliding
  identities, including collisions between actual and fallback. Keep
  positions and metadata intact across Detail, startup, queues, player
  pickers and download drafts. Off and local assets are separate.
- Position fallback is playback identity only. Original and Fixed download
  admission need a unique actual index; a fallback can fail as `SourceChanged`.
- Resolve `Unspecified`, explicit Off (`SubtitleStreamIndex=-1`),
  `Track(index)` and `LocalAsset(assetId)` in this order of precedence:
  valid explicit, durable server/user/item/source choice, preferred
  language, Jellyfin default, Off. Delete invalid stored tracks and ignore
  invalid route choices without writing them. Detail sends Off/Track explicitly
  and selects local assets through a separate action keyed by asset ID.
  On queue changes, including autoplay, match the outgoing audio and subtitle
  choices independently by exact, nonblank display name. A unique match on the
  new source takes priority for this session without updating saved choices.
  Otherwise resolve per item/source. Off and local assets have no track name.
- Persist explicit launch and player choices through serialized Room
  selection writes. Additive version-2-to-3-to-4 migration preserves rows.
  Logout clears Jellyfin Off/Track on that server. LocalAsset selections
  survive until explicit deletion. Process memory retains Audio only;
  session quality is separate.
- After asset deletion, re-read durable choice and reproject from current
  options with the shared resolver before refreshing the server. Deleting
  an unselected asset preserves selection and highlight.

### Negotiate and map delivery

- Send the resolved index in PlaybackInfo, including `-1` for Off/local
  asset and the real Jellyfin index for remote external. `PlannedSubtitle`
  carries Off, Unavailable or a track with optional embedded descriptor,
  Drop/Embed/External/HLS/Encode method, text/bitmap kind, optional external
  resource and activation target. The response
  `DefaultSubtitleStreamIndex` never becomes installed truth.
- Build embedded Audio and Subtitle descriptors from the selected response.
  Preserve approved detail-derived embedded Subtitle descriptors absent
  from response Embed, with unknown cohort size. A descriptor records stream
  index, filtered ordinal, nullable response cohort size, codec, normalized
  language and label. Exclude external Audio; count only approved Embed/HLS
  in response Subtitle ordinals. Never treat global `MediaStream.Index`
  (external SRT can be 0) as a native ordinal (probe-verified on Jellyfin 10.11).
- Compare raw source `Title` for both kinds. Synthesized DisplayTitle is
  UI-only and can cause TitleConflict. Canonicalize known Subtitle MIME
  and codec families including `mov_text`, `tx3g` and
  `application/x-quicktime-tx3g`. Canonical identity and parser support
  alone do not qualify raw TX3G sidecars or HLS. Normalize languages with
  the full ISO 639-1→639-2/T and B→T tables. Map `und`, `unknown`,
  `undetermined`, `mul`, `zxx` to null. Keep other unknown values
  isolated. Alias Audio codecs only during native mapping.
- Strip `SubtitleStreamIndex` and `SubtitleMethod` from the transcode URL
  when the server-attached index differs from requested intent, including
  Off or a local asset. Jellyfin `SubtitleMode` can attach
  `SubtitleStreamIndex=N&SubtitleMethod=Encode` even with omitted or `-1`
  input. Stripping avoids unintended burn-in and restores
  video copy on the same asset (probe-verified on Jellyfin 10.11). Retain
  matching user-selected bitmap burn-in.
- Disable native subtitle auto-selection before loading or playing new
  media. Activate response Embed/HLS regardless of DirectPlay, DirectStream
  or Transcode. Confirm local text before enabling style.
- Advertise `SubtitleProfiles` for every renderable format. Normal profiles
  list local methods before Encode. [Forced recovery](playback-runtime.md#apply-or-retire-a-track-recovery)
  advertises only Encode for the failed format and its aliases. Missing delivery
  for a default-flagged or auto-selected track can force burn-in and deny direct play for the whole
  item (probe-verified on Jellyfin 10.11). List exact Jellyfin aliases
  separately (`vtt`/`webvtt`, `srt`/`subrip`, `ass`/`ssa` and bitmap).
  Use canonical equivalence for local capability lookups.
- Media3 declares verified text and VTT HLS, and bitmap Embed only with
  `DefaultSubtitleParserFactory` MIME support. Its `mov_text` profile
  offers Embed when the factory supports TX3G, then Encode, with no
  External/HLS. Desktop libmpv supports broad embedded text/bitmap and
  authenticated external text.
- iOS AVPlayer and VLCKit advertise text Embed and Encode only. AVPlayer
  matches embedded container tracks by stable identity. Its server-external
  `AVMutableComposition` splice is unreliable; HLS text lacks stable index and can
  false-conflict on manifest language. VLCKit renders embedded text on
  direct play but cannot render an external slave over HLS/transcode.
  Both burn text into transcodes without native selection. ForceEncode
  can force transcode for direct-play video. VLCKit bitmap remains
  Embed + Encode.
- Resolve external `DeliveryUrl` against the active server. Missing or
  unknown MIME or URL is unsupported; never guess SubRip. Leave unsupported
  sidecars unselected, keep playing and log sanitized diagnostics.

### Change tracks in playback

- Switch response-approved Embed/HLS locally in any video mode. A DirectPlay
  plan with subtitles Off retains approved embedded text descriptors. Selecting
  one switches locally without a new PlaybackInfo request or reprepare.
  Off-to-track Bitmap, External, HLS, unsupported, missing-descriptor,
  DirectStream and Transcode cases replan.
  Off is immediate for locally selected tracks. Removing External or Encode
  replans with `SubtitleStreamIndex=-1`.
- Replan at the current position with the selected fields for non-direct
  Audio, External/Encode Subtitle, activation fallback and quality cap
  changes. Stop outgoing reporting once at the captured position before
  installing a successful replacement. Preserve play/pause. See the
  [proposal rules](playback-policy.md#quality-semantics).
- Keep requested subtitle memory separate from installed plan truth.
  A PGS/external/off proposal cannot fail just because it differs from the
  old plan. Cancel older work on a newer selection. See
  [picker behavior](player-interactions.md#controls-overlay) and
  [debug presentation](ui.md#player-overlay-layers).

## Response-authoritative delivery

- Successful PlaybackInfo response subtitle delivery is authoritative; detail
  metadata never overrides it. PlaybackInfo request failures propagate under
  the [runtime request-failure contract](playback-runtime.md#runtime-request-fallback);
  subtitle Off or a selected Track never permits an unverified local plan. If the
  selected subtitle is missing only from a successful PlaybackInfo response, its
  exact detail stream may supply a known format/kind for one Encode attempt;
  missing detail format disables the retry. A fallback response is accepted only
  when it returns Encode at the exact failed Jellyfin stream index. Embed,
  External, HLS, Off, missing, and wrong-index responses leave the subtitle
  unavailable without replacing the playing plan.

## Local activation identity

- Qualify the target by request ID, item, local kind and Jellyfin stream
  index or local asset ID. The plan owns expected identity and state publishes
  `Pending`, `Active` or `Unavailable`. Ignore mismatched callbacks and
  keep styling pending. Use exact target matching for diagnostics.
- Media3 confirms the embedded group or matches the complete configured
  activation ID in `Format.id` after the media-period delimiter. Reject partial IDs and suffix
  collisions. iOS maps response descriptors against ready AVFoundation
  groups and confirms the exact option. None clears the legible group.
  Compose only compatible legible assets and keep sidecar failure nonfatal.
- Start confirmation budgets at backend readiness. Expiry marks Unavailable.
  Apple VLC waits for external discovery without a timeout because early
  expiry caused Encode/reprepare loops during HLS loads. AVPlayer separately
  bounds asset/group loading. Desktop VLC accepted slave plus native Playing
  is weaker than selected-track readback. Active qualifies native acceptance;
  subtitle pixels need separate evidence. See
  [Apple recovery](apple-playback.md#ios-recovery) and
  [desktop playback](desktop-playback.md).
- [Runtime track recovery](playback-runtime.md#apply-or-retire-a-track-recovery)
  owns actions on installed failures. Reading a newly selected local asset
  instead follows [proposal admission](playback-policy.md#quality-semantics).
  A healthy rejection preserves selection. An unsafe held seek fails with
  its latest target retained and without committing Off.

## Timing offset contract

- Audio and subtitle timing offsets are signed, finite milliseconds, clamped to
  the shared ±20-second limit, and keyed by server/account/item/media source and
  stable track identity. The ViewModel loads an offset **before** the first
  prepare once the source/track is known (so the initial sink configure applies
  it without a post-start re-prepare), resets the previous key on source/track
  changes, applies it through the optional `PlayerTimingController`, and
  persists **the value the controller actually applied** (a negative subtitle
  request is stored as 0 on Media3), not the raw request. Unsupported platforms
  expose an explicit unsupported capability rather than a misleading applied
  value. Unsupported describes the installed adapter/route, not proof that the
  native SDK lacks an API. Available native APIs still require ownership,
  acknowledgement and restoration integration before a control can be enabled.
- The timing owner is the currently installed controller. Commands and restores
  do nothing while no concrete controller is installed or after disposal;
  Stop/release retain the last displayed values until a new observation.
  Replacement observation rejects emissions from the outgoing controller.
- Stored reads are qualified by the load generation, controller and timing
  controller identity, and both track keys after suspension. Finish all eligible
  reads before applying either restored offset, then recheck ownership, support
  and each kind's command revision without another storage suspension. A manual
  adjustment supersedes only its own kind's pending restore. New restores, Stop,
  release and disposal invalidate older loads; persistence still records the
  applied value.
- Before reading storage, a restore prefers the timing save owner's outstanding
  value for the same key when its account identity and boundary epoch match the
  current session. Visibility starts at submission and ends when the write
  finishes or can no longer start. This does not guarantee persistence or retain
  failed values; commands issued during the restore still take precedence.
- Normal startup owns the existing installation admission while restoring
  offsets, drains deferred Stop on exit, and rechecks request and controller
  ownership after unlocking before prepare. Offline preparation keeps its
  existing concurrent controls and post-prepare selection reconciliation;
  backend switches and replans keep their existing serialized preparation.

## Quality, tracks, and subtitles

See [track switching](#change-tracks-in-playback) and
[picker availability](player-interactions.md#controls-overlay).

- Burned-in subtitles are pixels and cannot be restyled. Android LibVLC
  reports `PlayerController.appliesSubtitleStyle` false because
  libvlc-android 3.7.8 exposes font size only at `LibVLC` construction.
- Keep mpv `sub-ass-override=force` so style and clearance affect native
  ASS as well as converted text. This can alter authored signs, colours
  and layout. Shared Compose exposes font size; Android TV also exposes
  foreground, background and edge controls. Keep their renderer mapping.
  Switching globally to `scale` would make TV appearance controls
  ineffective on native ASS. A preserve-authored mode needs explicit
  user intent and corresponding control availability.
