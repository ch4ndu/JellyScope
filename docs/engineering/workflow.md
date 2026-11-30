# Development Workflow

Setup and commands: [`BUILD.md`](../BUILD.md). Contract ownership:
[documentation map](../README.md). Formal review: [`audit.md`](audit.md).

## 1. Define The Change

Before editing, record behavior, affected platforms, observable success, and
relevant edge cases; one or two sentences suffice for a small task.
Resolve behavior-changing interpretations and obtain
approval before weakening a contract. Check Git status, preserve unrelated work, and read the current
implementation, tests, owning guide, and known issues. A clean checkout must
remain understandable without local artifacts.

Where relevant to the changed flow, consider empty/single and first/last states,
extremes, clamping, missing data, rapid input, cancellation, stale callbacks,
focus restoration, dismissal, Back, and platform differences. Do not rely on
incidental callback timing or assume
every case needs an automated test. Expand handling only for a supported input,
reachable failure, or documented contract; hypothetical cases alone do not
justify work.

## 2. Bound Scope And Coordination

Implement the smallest complete solution for reachable application states.
Reuse existing domain operations, UI, resources, utilities, and fixtures. Extract
repeated knowledge, not merely similar syntax; keep responsibilities cohesive
and avoid forwarding wrappers, speculative options, and unrelated cleanup.
Remove code and documentation made obsolete by the change.

Treat solution size and maintenance cost as acceptance criteria. Before adding
scope, identify the concrete failure or dependency that makes it necessary for
the requested outcome. Do not add abstractions, configuration, fallback layers,
or infrastructure for hypothetical future needs. Remove unnecessary expansion;
seek approval for necessary expansion under the gate below.

### Complexity Expansion Decision Gate

Outcome approval does not establish the value of permanent maintenance cost.


Unplanned permanent frameworks, analyzers, linters, parsers, generators,
background subsystems, modules, dependencies, harnesses, duplicated bootstraps,
or disproportionately large support code require separate approval. Before
planning review or affected edits, record:

- the required outcome and evidence for the gap;
- the smallest adequate solution and focused verification;
- why a larger solution is needed;
- its files, approximate implementation/test size, dependencies, runtime, and
  maintenance cost; and
- the recommendation and explicit scope decision.

General implementation authority, plan approval, file assignment, or review
findings do not authorize an expansion that was not presented this way. Pause
only the affected work while that decision is pending; clarify uncertain cases.
An ordinary local helper within approved scope does not trigger this gate. Tests
also follow the [test expansion gate](#test-expansion-decision-gate).

### Coordination

Keep bounded work under one implementation responsibility. Delegating edits
requires explicit approval. Parallel edits also need independent outcomes,
exact owned/protected paths, acceptance checks, dependencies, and integration
order.
Complete shared contracts before dependent edits; never overlap concurrent write
ownership. Keep shared wiring, documentation, integration, final verification,
and the completion decision under one responsibility. Reports, retained context,
and review verdicts are evidence; completion requires the final gate below.

Use one build slot per checkout and batch shared-state commands at coherent
checkpoints. Record starting `HEAD` and status once, track owned/protected inputs,
and inspect the integrated candidate. Preserve unrelated drift; unexpected
protected-input changes pause dependent work.

Permission to edit does not authorize staging, committing, merging, tagging,
versioning, publishing, or releasing.

## 3. Apply The Owning Contracts

[`architecture.md`](architecture.md) owns layering, domain operations, state and
events, DI, dispatchers, cancellation, persistence boundaries, and source sets.
[`ui.md`](ui.md) and [`tv-ux-behaviors.md`](tv-ux-behaviors.md) own rendering,
resources, navigation, layout, and input. Playback changes follow the [pipeline](playback-architecture.md),
[policy](playback-policy.md), and [runtime](playback-runtime.md) owners before
platform mappings. [Accounts](accounts-and-persistence.md),
[downloads](downloads.md), [subtitles](subtitles.md), and
[diagnostics](diagnostics.md) own their respective contracts.
The [documentation map](../README.md) routes platform and feature detail.

Third-party source, structure, and assets require file-level license review
before copying. Dependency and distribution decisions follow
[`licensing-and-distribution.md`](../operations/licensing-and-distribution.md).

## 4. Write Clear, Maintainable Code

Names and structure explain ordinary paths. Reserve brief comments and KDoc for
non-obvious contracts, invariants, rationale, lifecycle/concurrency constraints,
security boundaries, and platform limitations. In the final diff:

- Every helper, type, abstraction, and defensive branch represents repeated
  knowledge, an owning boundary, or a reachable state. Inline one-use wrappers
  that only rename expressions or forward unchanged arguments.
- Use concise, accurate names; avoid restating the containing type or owner.
- Preserve typed, actionable failures at the boundary that understands them.
- Tests assert observable behavior, not formatting, forwarding, incidental call
  order, logger strings, or implementation shape.
- Kotlin contains no `!!`, hardcoded UI text, raw day-millis constants, or
  UI-side filtering, sorting, and grouping. Apply consistent formatting.

Explain any necessary unusual abstraction or defensive branch in the change
description; do not substitute helper counts or comment quotas for review.

### Recomposition Is An Implementation Requirement

For every task that adds or changes Compose UI or its state production,
actively minimize avoidable recomposition while implementing, not only during
review. Apply [UI rules](ui.md#state-and-performance) and the
[Compose performance checklist](compose-performance-audit.md) to the changed path:

- Identify frequent updates and the composition scopes that read them. Collect
  state at the lowest practical scope; read placement/draw-only values in the
  appropriate phase rather than invalidating composition.
- Pass each child only the values and callbacks it needs. Do not pass an entire
  screen state to a component that uses a small subset. A coherent screen state
  may remain the single source of truth; narrow inputs before introducing
  separately collected projections or additional state holders.
- Preserve unchanged value/list references and stable item identity. Keep
  expensive transformations outside composition and avoid recreating unchanged
  inputs on hot paths. Use the actual compiler stability/skipping configuration;
  do not add stability annotations, manual memoization, or `derivedStateOf`
  without their required semantics and a concrete reason.
- Trace an unrelated state update through child inputs and check whether it can
  invalidate unrelated content. Preserve rendering, interaction, accessibility,
  lifecycle, and state consistency while reducing unnecessary work.

Before completion, report the changed recomposition boundaries and distinguish
source-backed skipping opportunities from measured runtime improvements. Use
authorized profiling when a performance claim requires measurement; compilation
and recomposition counts alone do not establish smoother frames. This rule does
not require zero recompositions, new tests, or a repository-wide optimization.

### First-Capture Diagnostics

Changed failure-prone request, persistence, background, platform, lifecycle,
admission, and recovery boundaries need structured release diagnostics that
distinguish causes in the first captured session.

Record stage, terminal outcome, and closed rejection reason before generic
projection; catches record exception class only. Add bounded start/handoff/
success markers when needed, and correlate overlapping, cancelled, retried, or
stale flows with identity-free sequences or closed state.

Use existing tags, the scrubber allowlist, and safe failure formatter. Never log
credentials, URLs, account/media identity, titles, paths, raw responses,
throwable messages, or free-form external data. Trace both the release platform
route and bounded client-log capture; debug-only or filtered-out fields do not
qualify. Repair a missing decision boundary or record its follow-up, without
routine noise.

## 5. Selective Tests

The default is zero new tests. Add at most one causal automated test per bounded
feature, fix, or accepted finding without separate approval, and only when:

- a meaningful deterministic application contract has a costly, unsafe,
  recurrent, or hard-to-notice regression risk;
- existing tests, source tracing, compilation, and planned manual checks provide
  insufficient confidence; and
- the case fits existing suites, fixtures, fakes, and production seams.

State the protected regression and why cheaper evidence is insufficient before
adding it. Repair expectations made stale by intentional behavior changes
without multiplying cases. Authentication, account isolation, deletion,
persistence, security/request shape, durable state transitions, causal
concurrency, recurring bugs, and complex pure policy warrant consideration, not
automatic coverage.

Hypothetical edge cases, coverage increases alone, and tests that merely mirror
the implementation do not justify new tests or fixtures.

Native tvOS SwiftUI code in `tvos-app` has no automated test target. Do not add
SwiftUI unit, UI, or snapshot tests. Use source tracing and platform builds;
device checks still require authorization. Preserve the existing Kotlin
presenter suite in `shared-tvos`.

### Test Expansion Decision Gate

Manual validation complements selective tests: native output and physical interaction
cannot be established by compilation or shared fakes.


Pause for explicit approval before:

- a second new test for one bounded outcome or more than three across a program;
- roughly more than 100 lines of test/support code for one outcome;
- a production seam primarily for testing;
- a new fake/helper framework, harness, app/server bootstrap, scheduler model,
  simulator, emulator, device flow, or exhaustive matrix; or
- test/support growth materially larger than the protected production change.

Record the additional guarantee, projected files/tests/lines, runtime and
maintenance cost, and smallest adequate alternative. These are decision triggers,
not quotas; manual validation may remain the chosen approach even for high risk.
General outcome approval or review recommendations do not override this gate.
Reduce scope when fixture or scheduler setup outweighs the assertions, when
hooks exist solely for testing, or when several cases prove the same contract.

### Manual And Platform Validation

Plans and handoffs name the shortest manual path: platform, setup, actions, and
expected result. Run devices, emulators, simulators, or other live runtime checks
only when the current request authorizes them; otherwise report the checklist as
unperformed. Compose layout, styling, formatting, localization, navigation, focus,
buttons, icons, interaction, and screenshots do not require new unit tests by
default. Trace source, compile affected platforms, and supply the manual path.

Host/fake tests cannot validate native decoder selection, rendered output, HDR,
tone mapping, A/V sync, frame pacing, hardware capability, native PiP/remotes,
startup/teardown performance, or TV focus/input. Android physical playback and
performance require a minified release APK on representative hardware; debug
LibVLC is degraded and cannot select a playback candidate or close validation.

Playback tests protect deterministic application planning, request/profile
encoding, persistence, reporting, recovery, track/subtitle activation, or one
small causal/resource-ownership contract. Keep shared planning separate from
platform mapping. Extend existing coverage only for a meaningful case that fails
before the fix. Do not approximate native confidence with fake-player bootstraps,
scheduler choreography, or exhaustive permutations.

### Existing Suites

Tests follow their production owner without widening internal APIs: standalone HTTP
API suites follow transport; client-factory/original-download integration stays in
core. Authentication/session common tests retain real core cache integration, and
storage Android host tests retain their core registry case through test-only
dependencies. Run authentication JVM/Android host suites rather than native binaries
with the player-runtime test closure.


Reuse the nearest small handwritten fake and injected clock, dispatcher,
factory, or storage root. No MockK or Turbine. Shared tests use `kotlin.test`
and `kotlinx-coroutines-test` (`runTest`); Android host tests use JUnit 4 and
Robolectric only where Android APIs are required. Instrumented tests are for
runtime-only behavior and remain subject to authorization above.

| Suite | Location | Focus |
| --- | --- | --- |
| Domain values | `core-model/src/commonTest` | Existing value invariants, selection/launch inputs, image URLs, playback metadata and download quota/queue decisions |
| Safe diagnostics | `diagnostics/src/commonTest` | Existing log-writer configuration and formatter/capture field parity |
| Diagnostic runtime | `diagnostics-runtime/src/commonTest`, `src/androidHostTest`, `src/jvmTest`, `src/iosTest` | Existing capture, timeline preparation, report, previous-run marker and platform hook cases |
| Platform services | `platform/src/commonTest` | Existing cancellation propagation and ordinary-failure result handling |
| Network policy | `network/src/commonTest` | Existing authorization encoding, server-URL normalization and credential-origin rules |
| Player contracts | `player/src/commonTest`, `src/jvmTest` | Existing timing/support, offline lease/deletion guards and JVM generation rules |
| Playback policy | `playback-policy/src/commonTest` | Existing capability/backend, stream/track/URL, diagnostic, recovery/health/session and Watch Next decisions |
| Jellyfin wire contract | `jellyfin-api/src/commonTest` | Existing DTO encoding, media projections, transcode-reason parsing and device-profile mapping |
| HTTP transport | `transport/src/commonTest` | Existing Jellyfin API, fixed-download HTTP and OpenSubtitles API cases with private MockEngine helpers |
| Authentication/session | `auth-session/src/commonTest`, `src/androidHostTest`, `src/jvmTest` | Session envelope, account boundaries, cleanup and credential adapters; common tests depend on core production for real cache integration, but only JVM/Android host suites run |
| Shared domain/data | `shared-core/src/commonTest` | Planning, policy projections, repositories, client-configuration integration, discovery and account coordination |
| Native player runtime | `player-runtime/src/commonTest`, `src/androidHostTest`, `src/jvmTest`, `src/iosTest` | Existing activation/timing, native controllers, runtime probes, decoder/route mapping and Apple transition cases |
| Persistence | `storage/src/commonTest`, `src/androidHostTest`, `src/jvmTest`, `src/iosTest` | Existing codecs, Room migrations/recovery, preference/artifact/subtitle stores; Apple cases compile on the build host |
| Android host | `shared-core/src/androidHostTest` | Retained application execution |
| JVM | `shared-core/src/jvmTest` | Retained application composition |
| Shared UI | `shared-ui/src/commonTest` | Navigation |
| UI foundation | `ui-foundation/src/commonTest` | Adaptive layout, media cards, image/account caches, and playback-selection memory |
| Settings/Account | `settings-account/src/commonTest`, `src/jvmTest` | Settings/account state, persistence actions, desktop availability |
| Browsing | `browse/src/commonTest` | Browse state, layout policy, and pagination |
| Playback presentation | `playback/src/commonTest`, `src/androidHostTest`, `src/iosTest`, `src/jvmTest` | Player state, presentation policy, and platform UI bridge ownership |
| Media details | `detail/src/commonTest` | Detail/series state, focus containers and restoration, track/subtitle selection, download drafts, layout and ambient-color policy |
| Authentication | `auth/src/commonTest` | Login, Quick Connect, server entry and discovery state |
| Downloads presentation | `downloads/src/commonTest` | Download list/detail state, commands and account/lease projections |
| Android TV | `android-tv-app/src/test` | Persistence, account/cache boundaries, business state |
| Desktop | `desktop-app/src/test` | Shell behavior, including the cursor bridge |

Apple/native and desktop tests cover bridge mapping/lifecycle beyond shared
fakes; desktop persistence checks cover missing/corrupt data and cross-instance
restore. Security cases use credential- or identity-shaped inputs to exercise
scrubbing and cleanup. Name files `<Subject>Test.kt` in the production package
and methods as descriptive camelCase behavior sentences, without backticks or
given/when/then scaffolding.

There is no coverage percentage target. Preserve applicable existing coverage.
Record debt only for a high-risk deterministic application contract that merits
automation but lacks a proportionate seam. Follow the
[open-work ledger rule](#8-maintain-documentation) with one Coverage debt row,
`path | why hard | escape plan`, removed when covered. Choosing manual validation
does not itself create debt.

## 6. Review The Integrated Diff

Apply the [clarity rules](#4-write-clear-maintainable-code) only to changed
hunks, including staged/untracked work, using the agreed merge base for branch
reviews. Remove obsolete code/docs, redundant narration, forwarding wrappers,
unsafe casts, and speculative defenses only when behavior-neutral. Preserve
reachable failure handling, cancellation, diagnostics, compatibility paths, and
unrelated work; send uncertain cases to correctness review. Cleanup precedes
correctness review and authorizes no functional change. Apply the
[writing rules](#concise-useful-documentation) to changed prose.
Use [`audit.md`](audit.md); Compose-sensitive work also uses
[`compose-performance-audit.md`](compose-performance-audit.md).

Actionable defect findings name a concrete trigger, reachable path, and
meaningful consequence. Separate defects introduced by the change from
pre-existing issues and optional improvements. Check whether the remedy's
maintenance cost is proportionate to the demonstrated risk. Ask what can be
removed while preserving the requested behavior and existing contracts.

Review one stable integrated candidate. Separate defect/reachability from remedy
proportionality, apply accepted findings in one pass, rerun invalidated checks,
then perform one focused recheck. Material blockers or new scope require a
decision, not an open-ended cycle; small changes may use proportional self-review.

## 7. Verify The Final Candidate

After review convergence, verify the exact candidate:

1. Re-read the request and later constraints; trace every named action, key,
   screen, route, lifecycle, and platform path through the final implementation.
2. Check the final diff for clarity and scope.
   For UI/state changes, verify the recomposition requirement above against the
   final state reads and child parameters, and report any measurement gap.
3. Run applicable existing and explicitly justified tests; compile each affected
   platform. Broad changes use `./scripts/verify.sh` for lint, shared Android host
   and TV route tests, minified Android releases, and packaged-resource checks.
4. New shared code must link with
   `./gradlew :shared-ui:linkDebugFrameworkIosSimulatorArm64`.
5. Run `./gradlew --stop` after Gradle work.

Build success does not prove behavior. Report request verification separately
from builds/tests and manual UI, playback, device, and server checks. State
incomplete or descoped paths explicitly and continue until completed or the gap
is explicitly accepted. Reuse evidence only while its relevant inputs remain
unchanged. Broad tasks run the aggregate matrix after integrated review and its
focused recheck; later repairs rerun invalidated dimensions, or the aggregate
matrix when shared/build/dependency/package/release inputs invalidate it. Do not
reopen an unbounded review after that matrix.

Once the requested behavior is verified and applicable checks pass, stop.
Further hardening, cleanup, or test expansion requires new evidence of a defect
against the request or an existing contract, or explicit user authorization.
Do not turn speculative concerns into mandatory follow-up work.

### Platform-Specific Final Checks

- **Android mpv:** run `bash scripts/check-android-mpv-wrapper-source.sh` before
  native packaging, then `scripts/verify-android-native-bundle.sh` for source
  records, ABIs, libraries, license records, and metadata. Coverage limits live in
  [`android-native-dependencies.md`](../operations/android-native-dependencies.md).
- **iOS dependencies:** link the framework and build the full app to resolve
  dependency `*.kotlin_resources.zip` bundles; a successful link alone is
  insufficient.
- **Desktop releases:** run `:desktop-app:verifyDesktopMpvBundle` and
  `:desktop-app:packageReleaseDistributionForCurrentOS`, then follow the
  [manual macOS packaging checks](../RELEASE.md#manual-macos-stages).

## 8. Maintain Documentation

Documentation is a current contract. Before adding prose, identify the useful task,
normative contract, rationale, external interoperability constraint or evidence
qualification it preserves. A code change does not automatically need a new
paragraph. Update the existing authoritative owner and remove superseded text in
the same change; link rather than repeat facts. Keep rationale beside its rule,
not in a detached Why log. Do not relocate deleted narration into a giant appendix.

README files are entry points: product or section overview, essential setup/use
links, high-level architecture where useful, support boundaries and license
pointers. Do not add code-derived implementation inventories, class/member/event
lists, full directory trees, constants/timers, callback sequences, transient work
status or refactor history. A README may retain practical setup instructions;
implementation prose elsewhere must earn its place through the value above.
Update the root overview when capabilities or support boundaries change, routing
detailed controls and qualifications to their existing owners.

Keep plans, scratch work, automation configuration and review reports local and
ignored. Task/refactor/review history belongs in local evidence or appropriate
Git/release records; `CHANGELOG.md` records releases at release time. Never commit
credentials, server URLs or `.local/`. The optional `.local/KNOWN-ISSUES.md` is the
sole open-work ledger: delete closed rows in the closing change, close validation
rows when observed and coverage rows when covered, and keep it near or below
150 rows and shrinking.

Apply this policy to changed prose without expanding a feature change into a
repository-wide rewrite. Report documentation disposition: owner and useful reason,
or `No docs updated; behavior/rules unchanged.` For materially expanded pages,
record before/after whitespace-delimited word counts. Size guidance triggers review,
not forced splitting or deletion, an equal-word deletion quota or a ban on useful
growth. Include verification and outstanding gaps in the handoff.

### Concise, Useful Documentation

- Lead with the answer, action, or contract. Use descriptive headings that help
  readers find a real task or question; keep prerequisites and limitations nearby.
- State each fact once in its owning guide and link to it elsewhere. Merge
  repetition and remove stale text before substantial additions. User guides
  target 750–1,000 words; review those over 1,500. Engineering guides retain
  necessary detail; prefer 1,500–2,500 words per cohesive topic and review pages
  over 3,000 for clearer ownership or a useful split, without forcing one. Record a cohesive-ownership reason when
  retaining a larger engineering page. Indexes target at most 500 words.
- Count whitespace-delimited words, including tables and code. Release history,
  license text, generated/reference data and design provenance are exempt;
  narrative must not be moved into a nominal reference appendix to evade size.
- User guides own actions, choices and limitations; engineering guides own
  implementation contracts and rationale. Codec, audio, video and HDR compatibility
  are user information, not implementation detail. Keep tool orchestration, generated
  authorship commentary and experiment diaries out of committed documentation.
  Remove generic streaming-app
  explanations and duplication, while preserving product-specific exceptions,
  safety constraints and useful controls. Keep one user index and one engineering
  map. On relocation, update first-party links and retain valuable legacy
  anchors as brief forwarding links.
- Use concrete actors, precise technical terms, and direct sentences. Cut filler,
  promotional claims, rhetorical questions, formulaic contrasts, and repeated
  introductions or summaries. Keep uncertainty and evidence qualifiers intact.
- Use lists, tables, emphasis, and examples only when they improve comprehension.
  Avoid decorative formatting and prose that narrates obvious code. Do not impose
  punctuation bans, sentence patterns, or arbitrary score targets.
- Add an example only when it answers a practical question better than prose.
  Include the necessary context, working directory, prerequisites, and expected
  result; label code fences with the language. Verify commands against current
  source and report whether they were run. Keep unsafe actions clearly marked.
- Preserve behavioral contracts, exceptions, safety and approval gates, platform
  limits, licensing, source citations, and relevant historical qualifications.
  Before removing unique information, confirm it is obsolete or link its surviving
  owner. Brevity must not change the meaning or conceal an unverified claim.
- Before handoff, check that the affected questions remain answerable, links and
  anchors resolve, and the text matches the implementation. Report the changes
  and remaining gaps briefly; a docs-only edit needs no application build.

## Dependency And Release Changes

Clean source binding does not prove native license or publication readiness; a dirty
local package does not satisfy release gates. Displayed SemVer and native package
versions remain distinct because macOS package versions reject prerelease text.


Trust pinned versions and source revisions from declared repositories. Do not
add a second checksum/digest/hash/file-size/expected-byte allowlist for downloaded
dependencies, native runtimes, source archives, Gradle distributions, or packages,
including `gradle/verification-metadata.xml` or fingerprint fields in manifests.
Compatibility, structure, provenance, signing/notarization, and license/source
checks remain required. Dependency/toolchain changes must preserve relevant
Android Studio source/Javadoc or Gradle-source imports and platform builds.

The [release metadata runbook](../RELEASE.md#source-and-license-metadata) owns its
output-path safety rules. `scripts/test-prepare-release-license-metadata.sh` runs
first in `scripts/verify.sh`. Package builds record revision and dirty state
without blocking local Release builds; release-artifact creation requires a
clean Git candidate. Binary inventory readiness remains a separate platform gate.

`gradle.properties` carries independent release versions; update only those in
scope:

| Property | Purpose | Constraint |
| --- | --- | --- |
| `jellyscope.versionName` | Android displayed version | SemVer, including prereleases |
| `jellyscope.versionCode` | Android mobile build number | See the [coordinated Android version-code rule](../RELEASE.md#android-release-checklist) |
| `jellyscope.desktop.version` | Desktop displayed version | Independent SemVer, including prereleases |
| `jellyscope.desktop.packageVersion` | Native desktop package version | macOS requires 1–3 integers, first positive |

<a id="why"></a>
Rationale now accompanies its owning rules above.
