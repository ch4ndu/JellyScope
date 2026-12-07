# Android Native Dependency and License Runbook

This runbook owns the Android mpv, Media3 FFmpeg, and LibVLC playback payloads.
It is a release-candidate checklist, not proof that a candidate has passed the
physical playback gate. Both Android applications install on API 25
(Android 7.1), including Fire OS 6; only the bundled mpv backend requires API
26 (Android 8.0) and is reported unavailable below that floor. ExoPlayer
remains the default on API-25 devices.

## Pinned inputs

The project-owned `:android-libmpv` module pins
`io.github.ch4ndu:libmpv-native:0.41.0-jellyscope.3`. It replaces libmpv and all
seven FFmpeg 8.1.3 shared libraries across arm64-v8a, armeabi-v7a and x86_64:
24 provider entries. The other 26 entries retain provider 1.0.0 bytes. ARM32
keeps the ImageReader/crop patches; every ABI keeps encoded AudioTrack carrier
rates and the registered SPDIF muxer. API 26, NDK r29 and the other native
component pins remain unchanged. Both GPU and Direct MediaCodec output remain
available through the existing TV output setting.

The public tag resolves to native source commit
`94dd29ce82399112cb161ffa23f9e55eb5913adc`. Anonymous AAR/source/notice downloads
matched the prepared SHA-256 digests on 2026-10-20. Ordinary Gradle resolution
downloaded the public AAR and extracted the exact 27 shipped input libraries.
Published `.1` and `.2` assets stay immutable. The manifest records the native
commit and source snapshot digest. Physical playback validation remains open
for the rebuilt `.3` bytes; earlier device acceptance does not qualify them.

Static audio qualification for this pin checked the configured and linked
`codec_list` registrations for 35 PCM decoders, ALAC, MLP and existing TrueHD
on all three ABIs. The inspected unstripped `libavcodec.so` files matched the
Gradle native inputs byte for byte. Exact metadata names came from the pinned
FFmpeg codec descriptors, with source version/revision owned by the
[source manifest](../../scripts/android-mpv-bundle/manifest-1.0.0.txt).
This establishes registered input decoders, not audible playback, sample-format
coverage, channel mapping or encoded passthrough. APK inventory checks and
runtime acceptance remain separate gates; release stripping removes the symbol
tables used to identify registrations, not the registration data.

The project still compiles its own bridge from the provider-based committed JNI
sources. Provider `libplayer.so` and x86 are excluded; the extracted mpv,
FFmpeg and NDK-29 C++ runtime provide link inputs. The manifest and wrapper
provenance distinguish the bridge from the native payload. The stable
`manifest-1.0.0.txt` filename is retained for packaged consumers.

Both Android applications consume the dependency through `androidMain` and
ship only these native ABIs:

```text
arm64-v8a, armeabi-v7a, x86_64
```

The upstream x86 payload is intentionally excluded. The module's CMake
configuration uses `ANDROID_STL=none` and imports the extracted NDK-29
`libc++_shared.so`, so the module does not generate a second STL runtime. Both
apps still declare their existing `pickFirst` rule for coexistence with
LibVLC; that packaging rule is not allowed to mask a duplicate inside the
project module. The manifest records the selected C++ runtime, every required
mpv/FFmpeg and LibVLC library, and the project bridge.

The project wrapper also owns stopped Surface retirement, attach-failure
cleanup, its single-observer INT64 event fence, process-lifetime FFmpeg Android
context registration, and confirmed native stop status; see
[wrapper provenance](../../android-libmpv/UPSTREAM.md). This rebuilds
`libplayer.so` only and does not replace the pinned mpv/FFmpeg payload.

### E-AC-3 encoded-output prerequisites

mpv E-AC-3 output requires FFmpeg's registered `spdif` muxer and an AudioTrack
backend that preserves the 192 kHz encoded carrier rate. Decoder availability
alone does not establish either prerequisite. The published `.1` bundle disables
FFmpeg muxers and retains mpv's PCM-rate cap. A missing muxer fails before the
first audio frame reaches output initialization, so that stage cannot use
mpv's later audio-output failure fallback to PCM.

The `.3` bundle retains `--enable-muxer=spdif` after `--disable-muxers` at
the pinned FFmpeg 8.1.3 revision. All FFmpeg libraries and patched libmpv come
from one fresh per-ABI build. Verify registration, imports against the complete
packaged graph and exact stripped APK bytes before physical playback checks.
Earlier Cube/Shield/TiVo results qualify only their original native bytes.

## License and corresponding source

The wrapper base is MIT-licensed, but the project-owned bridge and the native
graph still require the complete license record. The distributed graph
includes mpv, FFmpeg with GPL and version-3 code enabled, dav1d, libplacebo,
libass, font/subtitle libraries, mbedTLS, Lua, and the NDK C++ runtime. The apps
also package the GPL-3.0 Jellyfin Media3 FFmpeg decoder `1.9.0+1` and LGPL-2.1
LibVLC `3.7.8`. Their records stay in the same Android manifest so the release
has one native notice set. The exact component, version, license, source URL, wrapper patch, and
corresponding-source route are listed in
[`ATTRIBUTION.md`](../../scripts/android-mpv-bundle/ATTRIBUTION.md) and
[`android-libmpv/UPSTREAM.md`](../../android-libmpv/UPSTREAM.md).
The [license-file coverage section](../../scripts/android-mpv-bundle/ATTRIBUTION.md#license-file-coverage)
describes which license texts and component notices the packaged directory
contains. Review the applicable component notices and license choices for the
candidate; the directory is not a complete component-owner inventory.

For every release candidate, publish the exact corresponding-source routes,
patches, native configuration, and upstream build instructions described by
[`SOURCE_MANIFEST.md`](../../scripts/android-mpv-bundle/SOURCE_MANIFEST.md).
Do not treat the Maven POM, a library name, or the top-level project
license as a substitute for the native bill of materials and source offer.

## Candidate verification

From the repository root, after both minified Android release APKs have been
assembled, run:

```bash
bash scripts/verify-android-native-bundle.sh \
  android-app/build/outputs/apk/release/android-app-release.apk \
  android-tv-app/build/outputs/apk/release/android-tv-app-release.apk
```

The verifier must pass for both APKs. It checks the package inventory:

- API-26-compatible packaging retains exactly the three shipped mpv ABIs and
  no x86 entry.
- Every required mpv/FFmpeg, Media3 FFmpeg, and LibVLC library is present for
  every shipped ABI.
- The packaged manifest identifies `android-libmpv`, and `libplayer.so` is
  present for each shipped ABI.
- `libc++_shared.so` is present for each shipped ABI.
- `ATTRIBUTION.md`, `SOURCE_MANIFEST.md`, the native manifest, and every
  manifest-listed license asset are present in both APKs.
- The packaged native manifest is byte-for-byte equal to the reviewed source
  manifest.
- The release-license metadata set is present, and its project license, source
  revision/URL, dependency inputs,
  native notices, and source manifests agree with the repository candidate.

Package filenames alone do not prove which bridge implementation was compiled.
Before native packaging, run
`bash scripts/check-android-mpv-wrapper-source.sh` to check the committed source
boundary. Review the extraction exclusions and CMake build route in
[`android-libmpv/build.gradle.kts`](../../android-libmpv/build.gradle.kts) to
confirm the upstream bridge is excluded and the project bridge is built.
Together these provide source/build provenance and package-inventory evidence;
the APK verifier does not inspect the binary's patch implementation.
Its success message about complete license metadata refers to required files
and record consistency, not component-by-component notice completeness or a
legal-compliance determination. Apply the separate notice review above.

The same verifier is invoked by [`scripts/verify.sh`](../../scripts/verify.sh)
after the release assemblies. When the AAR, POM, native payload, source tag,
ABI set, or C++ runtime changes, update the manifest, attribution/source
records, and license audit together. Requalify the Android mpv audio declaration
against the new FFmpeg descriptors and linked decoder registrations on each
shipped ABI; retained declarations must not rely on an older payload's evidence.
Never hide
a coexistence failure by changing `pickFirst` order; stop for an audited
rebuilt/forked dependency or an explicit ABI/backend scope decision.

## Runtime and security gate

Package inspection is necessary but does not prove native coexistence. The
physical gate must start and stop both mpv and LibVLC on every exercised shipped
ABI without a crash, ANR, unbounded native growth, or a stale callback after
release. Android mpv uses `tls-verify=yes` with a private PEM bundle generated
from Android's default trust managers; invalid certificates outside that trust
policy must fail safely. The controller attaches the modern token-only header
only for the trusted same-origin request, rejects cross-origin remote subtitle
sidecars, and keeps URLs, headers, tokens, paths, titles, and raw native errors
out of shared/exported diagnostics and native message forwarding to logcat.
When **Collect diagnostic logs** is enabled, mpv can retain a sensitive raw log
in app-private storage; it is excluded from crash upload and bounded client-log export. The
[Android mpv diagnostic policy](../engineering/android-playback.md#android-mpv-backend) owns that
exception and its collection controls.

The remaining native residuals are explicit: mpv/FFmpeg does not inherit
Android network-security-config domain pins/rules from the exported CA roots,
and native redirect handling cannot intercept credential forwarding across an
HTTP redirect. This is a trusted-initial-authority residual, not permission to
disable TLS verification or use a tokenized URL.

## Why

- **A project-built bridge preserves the native logging boundary:** the upstream
  bridge forwarded credential-bearing verbose messages outside the scrubber.
  Compiling the small patched bridge preserves the extracted native graph;
  silencing app loggers would leave the native writer active. The separate
  native patch bundle does not replace this project-owned bridge.
