# Licensing And Store Distribution

This policy covers source and third-party licenses, platform distribution,
source availability, trademarks, and binary-release gates. Exact Android native
inputs and source packaging: [`android-native-dependencies.md`](android-native-dependencies.md).

The recorded Android, iOS, and macOS arm64 inputs use upstream license and
source declarations without a separate legal-review blocker. Pin inputs,
preserve notices and source routes, and inspect final packages; a changed
artifact or dependency graph requires a new review. These are engineering
release requirements, not a legal opinion.

## Current Source-License Status

JellyScope-owned source and non-brand assets are licensed under `MPL-2.0`. The
root [`LICENSE`](../../LICENSE) contains the exact unmodified MPL-2.0 text, and
eligible JellyScope-owned source files carry `SPDX-License-Identifier:
MPL-2.0`. This source-only cutover does not change any imported or third-party
license, notice, or obligation.

The active MPL coverage is limited to material whose copyright is owned by, or
validly relicensable by, the JellyScope project under the recorded rights
declaration below.
Third-party code, generated wrappers derived from third-party sources, fonts,
media, native binaries, and imported assets keep their existing terms. Official
identity assets remain subject to the separate trademark gate.

The demo’s Credits section uses TMDB’s approved blue short logo, rasterized
from its official SVG. TMDB’s attribution terms apply to the logo and notice.
Movie and TV artwork belongs to its respective rights holders.
[TMDB logos](https://www.themoviedb.org/about/logos-attribution) ·
[TMDB attribution terms, section 3](https://www.themoviedb.org/api-terms-of-use)

No per-file copyright line was added as part of the cutover. Copyright notices,
when present, must remain accurate for generated, imported, adapted, and
third-party files and must not be added or rewritten mechanically.

The source license alone does not establish binary readiness. Android, Apple,
and desktop applications combine JellyScope source with separately licensed
dependencies and native artifacts, so each release target has its own gate.

Recipients of earlier GPL-3.0-only copies retain the rights already conveyed to
them. The current source-license cutover does not revoke those rights.

The repository prepares release-license metadata for each release target.
[`distribution/OPEN_SOURCE_NOTICES.md`](../../distribution/OPEN_SOURCE_NOTICES.md)
and [`distribution/THIRD_PARTY_COMPONENTS.tsv`](../../distribution/THIRD_PARTY_COMPONENTS.tsv)
are packaged with release artifacts together with the exact source revision,
project tree, dependency inputs, native notices, source manifests, the Android
and iOS runtime notice in
[`distribution/MOBILE_RUNTIME_NOTICES.md`](../../distribution/MOBILE_RUNTIME_NOTICES.md),
and the macOS arm64 JVM inventory and notices in
[`distribution/DESKTOP_JVM_RUNTIME_LICENSE_INVENTORY.tsv`](../../distribution/DESKTOP_JVM_RUNTIME_LICENSE_INVENTORY.tsv)
and [`distribution/DESKTOP_JVM_RUNTIME_NOTICES.md`](../../distribution/DESKTOP_JVM_RUNTIME_NOTICES.md).
Existing settings surfaces identify the source revision and route users to the
matching repository tree. A `review-required` entry blocks only its named
platform. Passing a scoped gate records technical readiness under this policy;
it is not a legal opinion.

MPL-2.0 provides file-level reciprocity rather than whole-program copyleft. A
distributor must make MPL-covered source available as the license requires;
independent files may use other terms in a larger work. Paid use and compliant
commercial redistribution remain permitted. Product-identity protection must
therefore come from trademark and store policy, not a noncommercial restriction
added to MPL.

## Current Native And Packaging Inputs

These are source-checked boundaries, not compliance conclusions. A release must
inspect the final artifacts because a dependency name or top-level project
license does not establish the packaged native graph.

### Android

The Android apps package the project-owned `android-libmpv` bridge over a
pinned AAR input, Jellyfin's GPL-3.0 Media3 FFmpeg decoder, and VideoLAN's
LGPL-2.1 LibVLC runtime. Exact versions, ABIs, libraries, license texts, patches,
and source routes are owned by
[`android-native-dependencies.md`](android-native-dependencies.md) and its
linked manifests.

The combined Android application is distributed under GPL-3.0 terms.
JellyScope-owned files remain available under MPL-2.0 and are additionally
distributed under GPL-3.0 for this Larger Work through MPL-2.0 Section 3.3.
The pinned upstream GPL/LGPL declarations and source routes are accepted under
this policy. The scoped gate checks the inventory, and the Android bundle verifier
checks the final APKs for the recorded native libraries and release metadata.

### Launcher server plugin

Owned `jellyfin-launcher-plugin` source remains MPL-2.0. Its independently built
artifact depends on `Jellyfin.Controller` 12.4.0 and is treated as a GPL Larger
Work under this distribution policy, with owned files additionally available
under the applicable GPL terms through MPL-2.0 Section 3.3. This does not add
server dependencies to the Android launcher or change third-party licensing.
Local builds do not establish release compliance, installation compatibility,
or completion of distribution notices/source obligations.

### iOS And tvOS

The iOS and tvOS builds use the same pinned VLCKit 4 pre-release
XCFramework fetched by [`scripts/fetch-vlckit.sh`](../../scripts/fetch-vlckit.sh)
and linked through the local binary Swift package in
[`ios-app/VLCKitLocal/Package.swift`](../../ios-app/VLCKitLocal/Package.swift).
Each target links its matching dynamic framework slice. The exact archive,
upstream LGPL-2.1 declaration and license text, official build revision,
libVLC base revision, patch set, and source routes are recorded in
[`scripts/vlckit-bundle/manifest-4.0.0a25.txt`](../../scripts/vlckit-bundle/manifest-4.0.0a25.txt).
That published provenance is accepted for this pinned input.

VLCKit may be replaced with a compatible build of the recorded revision
using VideoLAN's upstream tools. Follow the preparation and replacement order
in [iOS release artifacts](../RELEASE.md#ios-release-artifacts), including the
existing fetch stamp and required slices. The local Swift package and Kotlin
cinterop use that prepared path. JellyScope does not mirror VLCKit or maintain
a duplicate build script.

tvOS consumes its own device/simulator VLCKit cinterop and links the matching
XCFramework slice through the same local package. Online tvOS playback supports
both AVPlayer and VLCKit, while offline tvOS playback requires VLCKit. Its
managed dependency graph remains `review-required`; successful compilation and
the pinned native source record do not constitute tvOS distribution approval.

The iOS release gate requires the exact source/notices record and a clean source
revision. App signing, App Store metadata, privacy declarations, and final
archive inspection remain ordinary release tasks in [`../RELEASE.md`](../RELEASE.md).
Distribution terms must not restrict rights granted by the included FOSS
licenses.

### Desktop

The macOS arm64 desktop JVM inventory groups every resolved external
`desktop-app` runtime component by exact Gradle group, module, and resolved
version. `verifyDesktopJvmRuntimeLicenseInventory` resolves the runtime
classpath and rejects an absent or unreviewed coordinate; the scoped
`verifyMacosArm64BinaryLicenseMetadataReadiness` gate and DMG packaging depend
on that task. The inventory records each family's published license and
upstream source route, while its companion notice preserves the scope and JNA's
published dual-license choice. A dependency or version change requires
inventory review rather than an automatic catalog-derived approval. Other
release targets remain blocked in the global inventory until their own runtime
graphs are reviewed.

The macOS 15+ arm64 package builds mpv 0.42.0, FFmpeg 9.1, dav1d 1.5.5 and
their complete selected dependency graph from pinned upstream source. The
same-repository recipe, exact source/patch inputs, library inventory and original
component notices are owned by
[`scripts/desktop-mpv-bundle/`](../../scripts/desktop-mpv-bundle). The build records
its toolchain and actual configuration, including FFmpeg's GPL/version3 options
and disabled nonfree components. Cache reuse, staging and app packaging validate
the complete graph. Non-system dependencies resolve inside the bundle through
`@loader_path`; staged libraries receive ad-hoc signatures before optional
release signing. Build tools may come from a package manager, but installed
package-manager runtime libraries are not inputs.

Each upstream component retains its own license. Published licensing and source
declarations remain the accepted provenance basis. JellyScope-owned files remain
MPL-2.0; under Section 3.3, the combined macOS distribution is made available
under GPL-compatible terms while preserving MPL terms for covered files. This
is not an LGPL-only runtime. The approved graph and source-build route require
no separate legal-review blocker; a changed version, architecture, inventory or
native graph requires a new recorded decision.

Apple Silicon macOS packages additionally carry the selected VLC 3.0.24 arm64
runtime with its GPL/LGPL and component notices. Its exact files, exclusions and
matching contrib source inputs are owned by
[`scripts/vlc-bundle/`](../../scripts/vlc-bundle). Release output retains the
JellyScope commit archive, official VLC source archive, all selected mpv source
archives and patches with the recipe/build records, and the VLC contrib source
archives beside the DMG. The source manifest binds these inputs to the packaged
runtimes. Publishable output requires clean-source checks before and after
packaging; direct dirty-tree packages remain local test artifacts. Commands and
artifact names are owned by [the release runbook](../RELEASE.md#manual-macos-stages).

Intel macOS packages are unsupported. Windows and Linux packages, and any future
architecture, require their own artifact-level audit rather than an inference
from the macOS manifest.

## Source Provenance And Product Identity

The recorded rights declaration confirms ownership or written relicensing
permission for all JellyScope-owned source and non-brand assets, including
employment/client work and adapted material. Git author aliases do not establish
additional copyright ownership. This declaration supports the source-license
cutover; it excludes third-party material and does not alter existing notices
or terms.

Outside contributions require a contribution policy before acceptance. Future
dual licensing or relicensing may require an agreement; a provenance declaration
is not a copyright assignment.

The code license does not grant a fork the right to impersonate the official
JellyScope product. A future trademark policy may cover the name, logo, app
icon, store artwork, bundle identifiers, domains, and endorsement claims, but
it must not restrict MPL rights. JellyScope must also follow Jellyfin's current
third-party branding rules and avoid implying official Jellyfin status.

Trademark and store enforcement can address confusing impersonation; they
cannot prohibit a properly rebranded commercial fork that complies with MPL and
all dependency licenses. That limitation is accepted.

## Binary Distribution Technical Gate

Before publishing a platform artifact:

1. Keep the exact source revision, dependency inputs, native manifests, license
   texts, notices, and upstream source routes in its release metadata.
2. Run the platform-scoped readiness gate. Android and iOS may pass while tvOS
   or unsupported desktop targets remain blocked.
3. Verify the final APK, app archive, or desktop package rather than relying on
   dependency names alone.
4. Repeat the review when a pinned artifact, version, license, source route,
   linkage mode, runtime family, platform, or architecture changes.

Contribution and trademark policies are separate governance work. Signing,
notarization, store terms, privacy declarations, and device smoke tests remain
release operations; they are not third-party license-inventory entries.
The documented Apple application credential-persistence policy is owned by
the [accounts and persistence guide](../engineering/accounts-and-persistence.md#persistence-and-account-isolation).
Its accepted plaintext-at-rest tradeoff is not a project licensing or binary
inventory blocker and must not be reopened by these gates; a newly applicable
external store requirement remains a separate release review.

## Rejected Alternatives

- **Remain GPL-3.0-only for JellyScope-owned source:** preserves stronger
  whole-program copyleft and aligns naturally with the current Android mpv
  graph, but leaves the Apple store-distribution conflict to a custom legal
  path and does not prevent paid forks.
- **MIT or Apache-2.0:** lowers integration friction but permits proprietary
  modifications without the desired source reciprocity.
- **LGPL as the application license:** protects covered library changes rather
  than providing the selected file-level application reciprocity.
- **GPL or AGPL with a custom store exception:** creates a nonstandard legal
  surface that still permits paid forks and must track changing store terms.
- **MPL plus a no-sale clause:** is no longer standard MPL or OSI open source,
  adds compatibility and scanning risk, and can conflict with dependency terms.
- **Noncommercial or proprietary source-available terms:** may reserve future
  commercial distribution but are not open source and cannot retroactively
  remove rights already conveyed with GPL copies.

## Why

- **MPL-2.0 is the approved balance between distribution flexibility and
  reciprocal source.** Its standardized file-level source obligations and
  Secondary Licenses mechanism fit the selected direction better than a custom
  store exception.
- **Brand protection is separate from source licensing.** Trademark, bundle
  identity, and store copycat rules address impersonation without taking away
  MPL rights.
- **Source licensing and binary readiness are separate decisions.** MPL-2.0
  governs JellyScope-owned files. Each release gate records the additional
  platform graph and its licenses.
- **Pinned native graphs use accepted upstream FOSS provenance.** The project
  records official artifacts, license texts, source routes, and final package
  contents. The desktop recipe invokes upstream build systems and retains their
  source inputs; it does not maintain upstream forks or a second checksum
  database. Keeping the recipe in this repository coordinates its single
  consumer, runtime pins and source obligations. The accepted macOS 15 floor
  allows the current decoder graph without preserving older runtime bundles.
  A changed graph still requires a new recorded decision.
- **Desktop runtime approval is exact and source artifacts stay beside the
  binary.** A generated dependency report was rejected because it records what
  resolved without recording which families, versions, licenses, and source
  routes were reviewed. The checked-in family inventory gates the resolved
  classpath. The clean-commit JellyScope archive, complete native source inputs,
  patches and actual build records stay beside the DMG so source availability
  does not depend on a historical release workstation.
