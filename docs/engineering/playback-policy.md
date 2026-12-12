# Playback Policy And Wire Contracts

Engineering contract. See the [documentation map](../README.md) for related
owners and the [user guides](../USAGE.md) for usage instructions.

## 1. Product policy and invariants

<a id="why"></a>
<a id="server-contract-and-capability-modeling"></a>

JellyScope prefers DirectPlay, then DirectStream when a remux suffices.
Apply [source-copy preflight](#3-wire-and-persistence-boundaries) to both.
Keep concrete-backend compatibility separate from user quality. Resolve
`Auto`, `Original` or `Fixed(exact bitrate)` from the current playback choice,
then an active VLC-family default, then the general per-server default.

- Qualify codec, container, profile, bit depth, range, dimensions, throughput,
  subtitle delivery and audio/output claims with an active probe, pinned
  engine declaration or platform-vendor documentation. Label conservative
  shared product envelopes as app policy. Display geometry and limited local
  measurements cannot create decoder claims; resize, fullscreen and monitor
  changes never replan quality.
- Carry closed decode and finite-limit provenance per advertised codec. Keep
  multiple sources when needed and label weaker or absent facts `Unknown`.
  Static fallbacks remain static. Provenance stays out of Jellyfin DTOs and
  leaves capability unchanged.
- Share capability objects only when each claim holds for every consumer.
  Unknown resolution is distinct from unavailable decoding. A finite low
  bound is usable. Check the particular source against it.
- Follow [playback architecture](playback-architecture.md) for controller and
  readiness ownership, [runtime](playback-runtime.md#backend-selection) for
  session-only backend switches and
  [picker behavior](player-interactions.md#choose-a-backend-or-track) for their UI.

## Quality semantics

<a id="quality-policy"></a>

Record the effective policy and its origin directly. A nullable bitrate cannot
distinguish Auto from Original.

| Policy | Initial wire request | Automatic stream-changing recovery | Persistence |
| --- | --- | --- | --- |
| `Original` | No client quality/performance limit; DirectPlay/DirectStream enabled | No automatic quality recovery. Source-copy incompatibility fails closed; decoder/health failures prompt. Independent Audio activation recovery below can change delivery mode while retaining this policy and its limits. | Server default, or current playback only when selected in the player. |
| `Auto` | The same no-client-limit, DirectPlay-first request as Original | Auto may take one compatibility replan. Only an explicit in-player Auto choice may take one strictly lower canonical quality recovery; an inherited Playback-default Auto policy instead presents manual in-player choices. | Server default; a runtime recovery cap and player choice never persist. |
| `Fixed` | The exact selected bitrate, plus the canonical rung resolution when applicable | Compatibility recovery may stay inside the selected cap; it never lowers the user's fixed choice. | Server default, VLC-family default, or current playback only. |

Original adds no finite quality/performance limiter. Authoritative decoder
facts can still lead Jellyfin to choose a compatible stream.

Shared Compose and tvOS treat remote quality, Audio, Subtitle, local-subtitle
and out-of-window seek changes as proposals. Requested fields, durable track
preferences and recovery resets commit only at the owned replacement install.
Immediate native track switches still commit directly. A rejected proposal
keeps the installed stream, applied quality and its origin, tracks, reporting
and latest play intent, with a typed passive notice.

Preservation requires the same healthy installed owner, intact reporting, no
fatal presentation and no unresolved recovery displaced by this proposal or
its predecessor. A still-Playing native status alone does not establish those
conditions. Stale results are ignored. Startup, native prepare failure and
failure after outgoing reporting Stop retain their fatal/recovery semantics.
Planning is cancellable before Stop admission; the installation owner completes
its reporting obligations afterward. Replacement seeks additionally use the
[pause and loading contract](playback-runtime.md#player-control-and-state).
An accepted user seek supersedes pending quality and track choices before
Stop. A delayed response must not restore the old position or save the
superseded choice. A later backend switch inherits applied choices.

`Original` decoder/health recovery is a single prompt contract. Every trigger below returns
`OriginalPlaybackFailed` with exactly `AcceptAuto`, `OpenPlaybackSettings`,
`Dismiss`, and `Close`; it creates no replan, recovery budget use, or runtime
quality cap.

| Trigger | Evidence class |
| --- | --- |
| `DecoderFailure` | Typed decoder failure |
| `UnsupportedMedia` | Typed unsupported-media failure |
| `NoVideoOutput` | Reliable missing-video-output observation |
| `CumulativeBuffering` | Cumulative buffering evidence |
| `RepeatedStalls` | Repeated-stall evidence |
| `DroppedFrames` | Sustained dropped-frame evidence |

Auto can use one compatibility recovery for decoder/unsupported failure or
reliable no-video-output evidence. Repeated/cumulative buffering and sustained
dropped frames qualify for one quality step only with explicit in-player Auto.
Inherited Auto presents manual choices for those symptoms. Slow startup is
message-only. Automatic quality steps go strictly down the canonical ladder.

**Try higher quality** clears the cap, grants explicit session Auto authority
and replans uncapped with spent budgets intact. **Keep current quality** makes
the applied rung Fixed for this playback. A Fixed failure leaves quality changes
to the user through the [player actions](playback-runtime.md#credit-a-recovery-and-offer-actions).

A same-plan network retry and qualified backend replacement are independent of
quality recovery. Replan from the new backend's facts and discard old controller
observations. [Audio activation recovery](playback-runtime.md#audio-activation-and-native-mapping)
disables only DirectPlay, retaining policy and limits including Original's
`NoClientLimit`. It spends no prompt, compatibility or quality budget and can
change delivery and rendered quality.

## 3. Wire and persistence boundaries

`PlaybackBitrateConstraint` is internal planner/wire intent, not UI policy:

| Constraint | Meaning and encoding |
| --- | --- |
| `NoClientLimit` | Encode `Int.MAX_VALUE.toLong()` in PlaybackInfo and the DeviceProfile streaming/static fields. Omit `TranscodingProfile.MaxBitrate` and codec `VideoBitrate` conditions. The sentinel is a protocol maximum, never a displayed quality rung. |
| `ExactUserLimit` | The Fixed exact value in request/profile output fields and the required `VideoBitrate` condition. A canonical rung also supplies its resolution box; Custom is bitrate-only. |
| `AutoSessionLimit` | A temporary Auto recovery value encoded like an exact quality output limit. It is held only for the active session and is never silently written to preferences. |

The no-client-limit sentinel exists because omitting these Jellyfin fields lets
the server assume its own finite default. It is not a claim that every decoder
can play every source. A forced-transcode sentinel probe must be recorded in
the server-behavior evidence before release promotion; an unsafe result blocks
promotion rather than authorizing a hidden finite replacement.

Jellyfin 10.11 probes established two server defaults that must remain qualified
by that version: omitted streaming/static bitrate fields deserialize to 8 Mbps,
which can deny direct play (`ContainerBitrateExceedsLimit`) and cap transcodes;
unknown item bitrate is substituted with 40 Mbps, so a lower numeric cap can force
conversion even when the real source would fit. Neither is learned client capacity.
Re-probe these behaviors for a new server major.

Quality has exactly two durable settings and one ephemeral scope:

- `PlaybackPreferences.defaultQualityPolicy` is a local installation's default
  for a Jellyfin server (therefore server + device/app-profile in practice).
- `PlaybackPreferences.vlcTranscodeMaxBitrateBps` is the legacy storage name for
  an optional VLC-family Fixed default on that server. It uses the same
  bitrate-plus-canonical-resolution semantics as any other Fixed quality.
- An in-player choice is held only by the active presenter/ViewModel. It is not
  written to `PlaybackSelection`, process memory, or preferences.

Settings offers Auto, Original, canonical Fixed and Custom. The
[player picker](player-interactions.md#controls-overlay) also offers an inherited
default; clearing the player choice preserves Audio and Subtitle. Ignore
legacy per-source quality columns on read and clear them on write for Room
compatibility. Durable Audio stays source-keyed. Quality has no account-wide
fallback, per-asset memory or persisted learned capacity.

- Derive the canonical Fixed or Auto recovery rung's absolute resolution cap
  centrally using `qualityRungForBitrate`. Callers supply bitrate only. Carry
  the cap in `PlaybackInfoRequestPolicy` to the codec `Width`/`Height`
  conditions and transcode URL. Use `reconcileVideoResolutionBounds` for the
  tightest of the device bound, quality rung and independent user resolution
  limit. A source can exceed the rung dimensions even at a matching bitrate.
  Uncapped Auto and Original omit the rung but still honor device and user limits.

- Preflight server-approved DirectPlay and DirectStream against box, area
  and throughput. On refusal, prefer an available transcode in the response,
  then at most one backend-preserving re-request disabling DirectPlay and
  DirectStream for Auto or eligible Fixed, otherwise surface the typed
  error/action. Original never authorizes the automatic request.
- Unknown source codec or dimensions refuse source copy only. Transcode emits
  a declared, condition-bounded codec. Missing frame rate under a finite
  throughput ceiling still fails closed after recovery. Profiles cannot
  express throughput and the recovery `MaxFramerate` pin awaits
  [server verification](#verifying-server-behavior).
- Borrow missing detail metadata only for the same media-source version. When
  PlaybackInfo omits the requested source and selects the first response
  source, qualify it with its own metadata. Rebind tracks, container and local
  subtitles to the installed source before the next selection or replan.
  Never save a choice made for the requested version against its replacement.
- Keep Audio Auto/Stereo/Passthrough and HDR Auto/Prefer SDR in player-device
  settings. Show unsupported values and their reasons, retain storage and
  use a safe effective policy. Android re-probes current route/display.

## VLC-family PlaybackInfo policy

Resolve an enabled per-server VLC default to Fixed before the first LibVLC
or VLCKit request, with the exact bitrate and canonical box. Disabled inherits
the general default. A current-playback choice takes precedence. The setting
leaves Media3/ExoPlayer, AVPlayer, mpv and decoder capabilities unchanged.
Compatibility failures never activate or lower it. Combination-test values
including 8 Mbps establish no built-in cap, default or decoder rule.

Android seeds 8 Mbps for NULL rows in a one-time gated data migration and
supplies it for no row, because higher VLC bitrates can crash the app or
device. The seed can be cleared to inherit. NULL also covers explicit inherit,
logout reapplies the seed and downgrade/upgrade replays data-only migrations
once. Desktop and iOS have no seed or observed crash class.

## Device profiles and server stream-copy policy

The planner captures effective settings and backend capabilities once per plan.
Production injects both providers; bounded retries reuse that snapshot for the
wire profile and local audio admission. Each new plan discards an incoming
snapshot and captures current values. When either planner dependency is absent,
the repository retains its own policy resolution. An installed plan's audio
admission stamps remain fixed until the next plan; a route or capability refresh
does not re-evaluate them.

- Include effective device policy in PlaybackInfo. Stereo PCM requests
  at most 2 channels, advertises AAC/MP3 and disables audio copy.
  Advertise passthrough codecs only for the active route. Prefer a codec's
  local-decode ceiling over the positive legacy global fallback and apply
  the route ceiling only to passthrough codecs. Bundled-FFmpeg Media3 E-AC-3
  accepts eight input channels even on a stereo PCM route and makes no
  passthrough claim.
- Prefer SDR uses SDR-only range conditions and leaves video copy allowed.
  Non-SDR sources tone-map; SDR still remuxes with audio-only transcode
  (probe-verified on Jellyfin 10.11). Reserve `AllowVideoStreamCopy=false`
  for intended re-encoding on the [runtime fallback ladder](playback-runtime.md#runtime-request-fallback).
  Jellyfin can re-encode at the same codec and bitrate without a new
  `TranscodeReasons` entry. An original reason such as
  `AudioCodecNotSupported` can remain the only entry. Look for `IsVideoDirect=false` in `/Sessions`
  TranscodingInfo (probe-verified on Jellyfin 10.11). Auto HDR falls back to
  SDR when display/HDR support is unknown.
- Cache Android decoder enumeration and re-probe anticipated media audio
  route and primary app display at every capability read. API 33+ uses
  media `AudioAttributes`; older Android/Fire OS uses HDMI plug state.
  Unknown routes use stereo without passthrough. Duplicated active routes
  advertise common encoded formats and the conservative passthrough-channel
  bound. Use Media3 1.9's effective MediaCodec input-channel adjustment.
- Device profiles model video range capabilities per advertised codec. The
  mapper emits exactly one required `EqualsAny VideoRangeType` condition for
  each codec, using a pipe-joined supported allowlist; unknown or newly added
  server range strings therefore transcode rather than leaking through an
  exclusion rule. `NotEquals` range conditions are never used: the server's
  condition processor treats subtype ranges as satisfying their base type
  (`HDR10Plus` satisfies an `HDR10` condition), so a `NotEquals` denial list
  leaks ranges it was meant to exclude — only a pipe-joined `EqualsAny`
  allowlist admits and denies exactly the listed ranges (probe-verified on
  Jellyfin 10.11). `SDR` and `DOVIWithSDR` are always allowed. The remaining
  entries are derived as follows:

  | Capability | Additional advertised range types |
  | --- | --- |
  | HDR10 | `HDR10`, `HDR10Plus`, `DOVIWithHDR10`, `DOVIWithHDR10Plus` |
  | HDR10+ | `HDR10Plus`, `DOVIWithHDR10Plus` |
  | HLG | `HLG`, `DOVIWithHLG` |
  | Dolby Vision base | `DOVI`, `DOVIWithHDR10`, `DOVIWithHDR10Plus`, `DOVIWithHLG` (a DV decoder renders the DV layer regardless of fallback-range display flags) |
  | Dolby Vision enhancement layer | `DOVIWithEL`, `DOVIWithELHDR10Plus` |

  `DOVIInvalid` is never advertised. Base Dolby Vision and its enhancement layer
  are independent capabilities: the latter is reported only when Android detects
  profile 7 and multi-instance HEVC decode. Android maps profiles 5 and 8 to
  HEVC base Dolby Vision and profile 10 to AV1 base Dolby Vision; a Dolby Vision
  MIME with no enumerable profiles falls back only to HEVC base. Non-HDR codecs
  therefore advertise exactly `SDR|DOVIWithSDR`, and Prefer SDR uses that same
  two-member allowlist for every codec.
- Explicit per-codec range exclusions are stronger than that derived positive
  set and are subtracted after canonical, case-insensitive normalization. The
  Android provider attaches only the HEVC exclusions
  `DOVIWithHDR10Plus` and `DOVIWithELHDR10Plus` for exact device models
  `AFTKRT`, `AFTKA`, `AFTKM`, and `AFTMM`; blank, case-different, near-match,
  and other model IDs infer nothing. The DTO still emits one positive
  `EqualsAny` allowlist. Local source-copy preflight applies the same explicit
  exclusion before server-approved DirectPlay or DirectStream,
  so local copy cannot bypass the wire subtraction. Auto and eligible Fixed may
  use the existing bounded forced-re-encode request; Original fails closed, and
  Unrestricted never removes a hardware exclusion. An empty exclusion map is
  behavior-preserving for every other provider and model.
- Android's named `VideoProfile` list must be **ordered best-first** (high,
  main, main 10, high 10, baseline, constrained baseline; unknown names last):
  Jellyfin uses the first listed profile as its transcode **encode target**, so
  an enumeration-ordered `baseline|main|high` list can select a systematically
  dropped-frame-prone constrained-baseline transcode. `EqualsAny` direct-play
  eligibility is order-insensitive, so keep the transcode encode-target order
  explicit rather than inheriting decoder-enumeration order.
- Device profiles must equally not **under-claim** from unreliable decoder
  enumerations. Android's named `VideoProfile` and `VideoLevel` conditions are
  derived only from the selected decoder and advertised only when its mapped
  `profileLevels` contain the codec's trust-anchor set (`h264: main|high`,
  `hevc: main|main 10`, `av1: main|main 10`) — defense-in-depth for vendor
  decoders that under-report profiles. When the selected decoder gives
  different maximum levels to its advertised profiles, JellyScope emits the
  minimum of those per-profile maxima because Jellyfin applies one level
  condition to the entire profile set. A
  degenerate enumeration drops the profile and level claims but retains the
  conservative `VideoBitDepth <= 8` condition, so the server keeps its default
  encode profile (High) while 10-bit sources still transcode instead of direct
  playing. Accepted residual risk: degenerate-reporting hardware that truly
  cannot decode Main/High transcodes fails fatally, because transcode failures
  deliberately bypass the runtime fallback ladder. The omission is logged once
  per decoder enumeration as sanitized fixed-label Info
  (`codec-constraints-untrusted codec=<name> mappedProfiles=<count>`).
- Advertised `VideoProfile` values use Jellyfin's lowercase space-form
  spellings ("main 10", "constrained baseline"), never MediaCodec underscore
  forms — the server compares them case-insensitively but not
  punctuation-insensitively. `VideoLevel` conditions use Jellyfin's numeric
  encodings: H.264 levels ×10 (4.1 → 41), HEVC levels ×30 (5.1 → 153), and
  AV1's raw level index (e.g. 15, 19). Wrong spellings or scales silently fail
  the condition and change direct-play/transcode decisions (probe-verified on
  Jellyfin 10.11; the spellings and scales are an ecosystem-wide convention).
- Fit transcode output to the target decoder box with aspect-preserving
  integer math. Jellyfin's width-tier scaler can ignore profile `Height`
  on portrait content and exceed decoder limits. Replace both
  `MaxWidth`/`MaxHeight` and append `Width`/`Height` in
  `TranscodingUrl`. The lower-than-source bitrate path ignores explicit
  dimensions and uses `min(tier, MaxWidth)`; the non-normalized path honors
  explicit dimensions. Log only dimensions because the URL carries ApiKey.
- The transcode URL query is unsigned job input. The server builds the
  ffmpeg job at segment fetch from its current fields (probe-verified on
  Jellyfin 10.11). Requalify both resolution edits and
  [subtitle stripping](subtitles.md#selection-and-delivery) if a server
  release signs or ignores those fields.

## Server response and container authority

- PlaybackInfo decisions are server-authoritative. Select the requested media
  source when returned, otherwise the first source. Prefer `SupportsDirectPlay`
  with the static URL, then `SupportsDirectStream` with a usable response
  container and a `/Videos/{itemId}/stream.{container}` URL carrying the media
  source, device, play-session, response audio/subtitle indices, and subtitle
  method. Use a nonblank `TranscodingUrl` only when transcoding is supported. A
  malformed direct-stream response falls through to valid transcode before a
  typed planning failure. Response container/subprotocol determines stream MIME;
  HLS always uses the HLS MIME. Runtime recovery follows the separate bounded
  policy above; response preference order is not a decoder-retry ladder.
- Device profiles are platform/container-qualified, not one global container
  list. They intersect platform containers/codecs with the effective audio/HDR
  policy and mirror a non-null bitrate cap into request, device-profile, and
  transcoding-profile bitrate fields. Android also maps available H.264, HEVC,
  and AV1 codec profile/level/bit-depth data. Named video profiles are
  advertised as Jellyfin `EqualsAny` sets (for example `main|main 10`), never
  ordered comparisons; keep detected resolution limits and do not invent
  reference-frame constraints. The HLS-TS transcoding profile advertises the
  best-first intersection of `aac,mp3,ac3,eac3` and effective audio codecs
  (falling back to `aac` when empty) so aac remains the re-encode target while
  compatible ac3/eac3 sources can copy; Stereo PCM retains its narrower policy
  codecs.

## Playback metadata

- Playback metadata extensions stay shared: item detail maps Jellyfin
  `Chapters`, `Trickplay`, and `RemoteTrailers`; media segments come from `GET
  /MediaSegments/{itemId}` with segment types `Intro`, `Outro`, `Recap`,
  `Preview`, and `Commercial`. Legacy Intro-Skipper endpoints are not part of
  the shared contract unless a later feature adds an explicit fallback.
- Jellyfin trickplay metadata is retained as media-source ID → nullable
  resolution map. After playback planning selects a source, Player resolves the
  exact outer entry, falling back only when the server supplied exactly one
  outer entry, and chooses the largest valid inner resolution for that source.
  The selected source ID is part of both tile URLs and tile-cache identity, so a
  source switch cannot reuse another version's thumbnails.
- `PlaybackPlan` carries chapters, trickplay info, media segments, playback
  speed, and subtitle style so platform players can consume them at prepare
  time. `PlayerViewModel` enriches `PlaybackState` with the current segment and
  exposes playback-speed/subtitle-style updates through `PlayerController`.
- `PlaybackPlan.videoPresentation` is passive response-derived video metadata
  (width, height, frame rate, and range). It supports debug presentation,
  Android TV panel presentation, and Android mobile's stable coded PiP
  aspect. The dimensions remain rotation- and pixel-aspect-blind; they must
  never change a device profile, PlaybackInfo request, or the selected stream
  mode.

## Verifying server behavior

Server-behavior facts in this guide carry a "(probe-verified on Jellyfin
10.11)" stamp; a new server major requires re-probing every stamped fact
rather than porting code. When probing a live server:

- A transcode job only starts when a SEGMENT is fetched: GET the master
  playlist, then the child `main.m3u8`, then at least one `.ts` segment.
  Fetching only the master playlist never starts an encode, so `/Sessions`
  will show no `TranscodingInfo` and the verification silently observes
  nothing.
- The PlaybackInfo response's standalone `TranscodeReasons` list is often
  empty; when it is, URL-decode the `TranscodeReasons=` query value from the
  returned `TranscodingUrl` instead. The authoritative record of what the
  server actually did for a session is `/Sessions` — `PlayState.PlayMethod`
  plus `TranscodingInfo` — not the PlaybackInfo response the client planned
  from.
- Any PlaybackInfo replay used to verify direct-play decisions MUST include
  the client's real `SubtitleProfiles`. A profile without them makes the
  server plan burn-in for a default-flagged or auto-selected subtitle and deny
  direct play for the whole item, producing false direct-play denials that do
  not reproduce the app's actual behavior.

## Request and effective caps

- `PlaybackPlan.maxStreamingBitrate` is the exact PlaybackInfo **request cap**
  for every final stream mode. Its typed origin survives planning. An
  effective-transcode cap is populated only when the installed result is
  `Transcode`; DirectPlay and DirectStream may retain a request cap without
  claiming that it limited the delivered stream. App policy never modifies the
  server's `transcodeReasons`.

### PCM declaration qualifications

- **Media3 PCM admission is container-specific.** Media3 1.9.0's Matroska
  extractor and PCM output pipeline qualify unsigned 8-bit, signed 16/24/32-bit
  little- and big-endian, and little-endian float32 input names. Only the MKV
  profile advertises these eight names. MOV/MP4 codec names cannot distinguish
  supported sample entries from unsupported ones; TS has no LPCM reader and
  WebM excludes PCM. Signed 8-bit, wider unsigned integers, float64, planar and
  special PCM families remain unadvertised. Requalify extraction and output
  paths when the Media3 pin changes; source support does not establish audible
  playback or channel mapping on a device.
  Qualification covers supported explicit-width `A_PCM/INT/LIT`,
  `A_PCM/INT/BIG` and `A_PCM/FLOAT/IEEE` routes. A_MS/ACM IEEE-float tracks
  and absent or unsupported Matroska BitDepth can share these codec names
  while Media3 rejects extraction; MKV plus codec name cannot distinguish
  these variants.

Android mpv's exact FFmpeg metadata names and compiled registrations are owned
by the [native runbook](../operations/android-native-dependencies.md#pinned-inputs);
`pcm` is not a wildcard and decoder symbols are not necessarily wire names (DTS
uses dca). Desktop's separately qualified declarations belong to
[desktop provenance](desktop-playback.md#desktop). Media3 DTS still requires a
confirmed decoder or active passthrough route; FFmpeg E-AC-3 augments Media3 only.
Registered decoders do not establish audible output or channel mapping.

## Representative direct-play declarations

See the [format compatibility table](../user/formats.md).
