# Downloads And Offline Storage

## Downloads And Offline

`core-model` owns download transitions, quota arithmetic, estimates and queue
selection. `shared-core` applies them and owns account authorization, removal,
database construction and lifecycle hosts. `storage` owns the database and
artifact stores. `transport` executes Original, Fixed and artwork requests
through core-configured engines and redirect, timeout and logging policies.
See [Download Execution](download-execution.md#queue-quota-and-recovery)
for claims, retry, platform execution and recovery.

## Scope and identity

- Downloads support individual Movies and Episodes on Android mobile, Android
  TV, iOS, tvOS, and JVM desktop. tvOS installs the existing download graph
  with shared Apple adapters; Original and converted/HLS copies use VLC offline.
- `DownloadId` and `DownloadArtifactKey` are opaque device-local identities.
  The one retained-download business identity is
  `(serverId, userId, itemId, mediaSourceId)`: enqueueing the same identity
  returns its existing record instead of creating a second copy. UI/player
  routes carry only the opaque download identity, never a raw server URL,
  credential, `Session`, or absolute artifact path. Package checkpoint
  manifests and diagnostics omit account/media/download identity as well as
  tokens, remote URLs, and paths; only the trusted resolver may turn an opaque
  artifact key into a lease-owned controller resource.
- Lists and commands expose the current account's records only. Device usage
  may show that account's physical bytes and one aggregate for all other
  accounts, without their identities or titles. Switching accounts checkpoints
  work and keeps artifacts. Only the current account may claim work.
- Title detail observes all versions of the current item in that account.
  Downloads list and detail share a record owner when opened together.
  Check playback leases by completed record ID and generation, including on
  return from playback. These hints never authorize deletion.
- Password and Quick Connect project Jellyfin `EnableContentDownloading` into
  the effective `Session` and `StoredSession` permission. Missing policy or stored
  values default to false. The launcher refreshes and saves this permission
  during its foreground and periodic account checks. The
  [parental-rating refresh](kids-viewing.md#kids-account-playback) alone
  preserves the existing download permission.

<a id="why"></a>
## Admission, quality, and artifacts

- Start each request at Original. The user can choose a canonical Fixed rung
  for that request. Downloads offers no Auto, custom bitrate or remembered
  quality.
- Require an authenticated session with effective download permission before
  matching accounts, acquiring a lease, calling preflight, enqueueing or waking
  execution.
- During preflight and immediately before each start or resume, revalidate the
  current Jellyfin user, raw policy, item and exact source. The static stream
  route supplies bytes only. The client must enforce permission.
- Match the captured account-boundary lease at final admission and each bounded
  durable attempt commit. Keep body I/O outside the mutation gate.

### Validate Original bytes and track identity

- Original downloads the exact selected static source. Preflight sends a
  one-byte Range request and accepts only a truthful `206 Partial Content` with
  a complete `Content-Range` total and `Last-Modified` validator. Start and
  resume use Range plus `If-Range`; a `200` fallback, changed total/validator,
  invalid range, missing selected track, or changed source fails as
  `SourceChanged` instead of appending incompatible bytes. The resulting private
  artifact preserves all embedded tracks from the source, and its snapshot
  remembers the selected audio/subtitle intent for offline playback.
- Select only actual nonnegative Audio indexes unique across all Audio entries,
  including external tracks. Derive the selected index, metadata and draft
  backend codec from the same stream. Keep embedded entries in source order,
  with null identities for ineligible entries so
  [native mapping](playback-runtime.md#audio-activation-and-native-mapping) preserves
  their slots. Original stores no external Audio. A uniquely selected external
  codec can still describe the saved backend and influence Apple Auto.
- Compose rejects invalid explicit Audio choices for both qualities. With no
  explicit choice, try the eligible projected default, raw default and first
  eligible stream in order. tvOS tries raw default then first eligible for
  absent or invalid requests. Audio without an eligible choice prevents a
  draft. Original can draft a genuine no-Audio source. Fixed requires a resolved
  Audio choice.
- Original preflight requires exactly one actual nonnegative selected Audio index
  across embedded and external entries. Missing or repeated identity fails
  as `SourceChanged`. Null is valid only for a no-Audio source. Build the
  authenticated backend descriptor from the selected stream without substituting
  defaults or draft metadata.
- Admission checks snapshot kind, index and codec. Every attempt compares the
  fresh selected codec with the saved backend and track, then revalidates against
  preflight before opening the body. A contradiction fails as `SourceChanged`.
  Ignore case and outer whitespace. Null and blank both mean unknown and match
  each other only. These checks complement byte validators but cannot prove
  unchanged labels, cohort order or semantic identity at the same index and codec.
- Count all Subtitle entries before classifying delivery or format. Only actual,
  unique nonnegative indexes enter embedded, supported-external or
  unsupported-external sets. Reject newly ambiguous selections as
  `SourceChanged`; Retry preserves the choice. Retain null-identity embedded
  metadata for native slots, but omit it from Compose offline pickers. Number
  the entire Subtitle list before excluding external entries. Leave older
  embedded-only fallback positions unmigrated.
- The authenticated descriptor drives offline backend selection. Audio codec
  can influence Apple Auto selection; admission then compares video codec,
  dimensions and frame rate with that backend's probed finite video bounds.
  A proven excess is rejected with guidance to choose a converted download.
  Unknown facts or limits are not evidence of incompatibility. This does not
  establish audio decoder support or native playback correctness.
- Older queued requests with missing selection or contradictory saved facts
  may be refused. Retry keeps the same request and remains refused while the
  contradiction persists; another Detail submission also reuses the row. To
  replace it, Cancel the failed download (removing its row and local files),
  refresh Detail, then request it again. Delete/Remove is for completed
  downloads. Completed artifacts are not migrated or rewritten.
- Original localizes one selected external text subtitle into the same private
  package, whether it came from a bounded Jellyfin subtitle response or an
  installed local OpenSubtitles asset. It cannot copy an external bitmap
  subtitle: the user must explicitly continue without it or choose a compatible
  embedded text subtitle for confirmed Fixed burn-in. Manual download deletion
  never deletes the separately installed subtitle asset.

### Validate and localize Fixed HLS

- Request finite HLS-TS VOD for the exact source and canonical rung, with H.264
  video and AAC audio. Disable direct play, direct stream and stream copy.
  Package only the selected Audio track. Preflight retains source
  default/fallback for callers that omit a choice. Keep subtitles Off or burn
  in one compatible embedded text track after explicit confirmation. Fixed
  writes no selectable sidecar. Estimate bitrate × duration plus 10% for
  admission. Actual size may differ and the estimate does not cap the record.
- Emit identity-free rejection diagnostics before mapping to a UI decision.
  Distinguish session/policy, source/track, PlaybackInfo request/decode, response
  source count, transcode capability, HLS protocol/container, trusted URL,
  required device/session facts, estimate, post-preflight consistency and
  snapshot failures. Record preview, enqueue and transfer as distinct request
  kinds. In transfer, distinguish master/media fetch and parse, source/duration,
  package preparation and start. Keep the closed transport/body cause through
  causal logging before mapping fetch failure. Log bounded completion markers
  and only closed reasons/results, bounded counts and exception classes.
- Accept a bounded master with one relative variant, or the finite relative
  `.ts` media playlist directly. Require `PLAYLIST-TYPE:VOD` and `ENDLIST`.
  Limit master, media and credential-free checkpoint to 1 MiB, 4 MiB and
  2 MiB respectively. Limit media to 8,192 segments and every line to 8,192
  characters. Both URL shapes produce the same deterministic package with
  local relative names. Round bounded sub-millisecond `EXTINF` precision to
  millisecond package identity.
- Accept but discard master metadata-only `VERSION`, `INDEPENDENT-SEGMENTS`,
  session-data, trickplay image variants and inert comments. Media also accepts
  `INDEPENDENT-SEGMENTS`, validated `ALLOW-CACHE` and inert comments. Reject
  encryption/key, map/init-segment, absolute or cross-origin resources,
  traversal, live or low-latency HLS, and other rendition/resource-bearing or
  unknown shapes.
- Scale periodic checkpoints by segment count and reserved bytes, targeting
  roughly 128 routine full-manifest rewrites at most, plus final and interruption
  checkpoints. Write and sync the bounded manifest in a fixed private-root
  sibling replacement directory before atomic replacement. Keep stale replacement
  data out of package and staging/completed enumeration. Writers own media and
  segment truncation.
- On every admitted Fixed preflight or transfer exit, attempt cleanup of the exact
  active encoding. Cleanup failure leaves the authoritative outcome in place.
  [Execution settlement](download-execution.md#settle-work-when-the-app-leaves-the-foreground)
  defines when to await it.

### Resolve local resources

- Android and desktop mpv receive resolver-owned absolute local paths for offline
  media and sidecars. Do not convert them to Java `file:/` URIs: mpv treats that
  spelling as a filename and fails before loading the media.

## Saved metadata and artwork

- New downloads save credential-free metadata after media preflight; preview and
  existing downloads never fetch or enrich it. Missing facts are omitted.
- Poster, backdrop and logo references store role, owning item and image tag.
  Episodes prefer series posters. Missing backdrops use saved primary artwork;
  offline reads never fetch server images.
- Optional artwork capture runs after media/sidecars and before Finalizing.
  Network failures omit images without failing media; cancellation propagates.
- A private presentation area keeps artwork outside media completeness checks.
  Images are capped at 2 MiB each, 6 MiB total; lazy, account-qualified reads
  return bounded bytes, never paths or payloads embedded in observed records.
- Actual `presentationBytes` counts toward usage, allocation and removal without
  another reservation. Capture respects the safety reserve; publication checks
  account, generation and allocation under the mutation owner, without network
  I/O. Migration 2-to-3 defaults the count to zero and preserves existing records.
- Recovery cleans known rows and temporary members after cancelling stale work,
  skips live writers, and reconciles retained bytes. Retry resets accounting with
  deletion; Cancel, Delete and account removal retain row/tombstone ownership
  until both media and artwork cleanup succeeds. No arbitrary directory sweeps.

## Offline playback, progress, and removal

- Local playback is entered only from the explicit Download Play action. Normal
  remote Play never silently substitutes a local copy. The offline branch reads
  a persisted snapshot before any detail, PlaybackInfo, image, trickplay,
  segment, or autoplay request, and admits only a current-account, Completed,
  current-generation artifact whose exact package is complete.
- Controllers receive only a generation-bound `OfflineArtifactRef` and must
  acquire a project-owned artifact lease before resolving a local resource.
  Delete and account cleanup return `ArtifactInUse` while that generation is
  leased. Android and JVM preserve the normally resolved platform backend. On
  iOS and tvOS, every offline artifact requires VLCKit for that playback session
  without changing the stored backend preference; missing, wrong, or failed VLCKit
  returns `OfflinePlayerUnavailable`, never falls back to AVPlayer, and retains
  the artifact. Apple VLC preparsing uses local-only flags for offline plans;
  network metadata and cover fetching remain enabled only for online plans.
- An Original package's retained subtitle is a separate artifact-qualified
  sidecar choice, including imported subtitles with no Jellyfin stream index.
  Initial selection and reselection carry a non-null ExternalText activation
  target; trusted lease contents supply the bytes, and native confirmation still
  determines whether the subtitle is active. Off and embedded rows remain
  mutually exclusive with that choice. Reselection uses the offline prepare
  lifecycle, preserving position, audio, speed, timing, style, play/pause intent
  and reporting generation; it never resolves a local-asset ID or remote URL.
  Missing or stale package members fail Offline without remote fallback.
- Offline playback durably coalesces the latest local resume position onto the
  download record first. Only a genuine controller `Completed` state marks the
  record watched; an ordinary stop or near-end position cannot, and an ordinary
  stop never clears an already watched record. When the same
  account is currently online, the existing Jellyfin Start/Progress/Stopped
  calls may also run in the independent remote drain and failures remain best
  effort; a slow remote call cannot delay newer local resume/completion writes.
  There is deliberately no
  reachability monitor, outbox, delayed synchronization,
  server-progress overlay, cross-device conflict claim, or guarantee that local
  progress ever reaches Jellyfin. Native tvOS offline playback is local-only:
  it updates the download record and performs no Jellyfin reporting. Subtitle
  replacement retains the content checkpoint through native teardown and
  preparation; temporary reset positions cannot overwrite local resume progress.
- Manual Cancel/Delete never marks the server item unplayed and never rewrites
  Jellyfin watch history. If the server item is deleted after completion, the
  verified local artifact and snapshot remain usable; there is no periodic
  reconciliation. If the item/source disappears before completion, the next
  admission or resume fails visibly.
- Account removal and full logout quiesce affected attempts, show the exact
  affected record count and bytes, and require explicit permanent-deletion
  confirmation. The authorization is bound to that quiesced membership
  snapshot, so membership change causes a stale-confirmation re-prompt. A
  durable removal operation is written before credential deletion and replayed
  before session restore until both account absence and artifact/row cleanup are
  verified. Ordinary account switch uses no deletion path.

## Offline resolution branch

See [offline playback, progress and removal](#offline-playback-progress-and-removal)
for the trusted-local branch, required Apple VLC backend and artifact leases.
