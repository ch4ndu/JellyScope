# Architecture And Code Quality Audit

Inspect current source against its owning contracts and report findings first.
Recheck inherited findings before planning. Edit only when fixes are explicitly
authorized, and keep fixes within the accepted findings.

## Route The Audit

Choose contracts from the [documentation map](../README.md). For a whole-project
audit, inspect these areas in order.

1. Shared-core data, domain, DI, state, and tests.
2. Shared UI and Compose behavior.
3. Android mobile and Android TV shells, services, playback, and packaging.
4. iOS, tvOS presenter/SwiftUI, and desktop platform boundaries.
5. Build configuration, release packaging, tests, and source-to-doc contracts.

<a id="why"></a>

## Evidence Discipline

- Trace the reachable path. For a screen or interaction, follow state production,
  collection, rendering, effects, platform callbacks, and persistence as applicable.
- A defect needs a reachable failure mechanism. Keep accepted prerequisites,
  documented gaps, deliberate non-goals, and pending manual or device checks
  out of defect totals.
- Use one evidence level per finding.
  - `Confirmed` requires proof from source or a project contract.
  - `Risk` requires a concrete unmeasured mechanism.
  - `Measurement needed` means runtime evidence must establish impact.
- Rate impact independently of evidence.
  - **Critical** means reachable security breach, destructive loss, or widespread unusability.
  - **Major** means a broken important supported flow or release contract.
  - **Minor** means bounded correctness, documentation, or maintenance harm.
  - **Suggestion** means no demonstrated defect.
- Apply the [review gates](workflow.md#6-review-the-integrated-diff) only when the task invokes them.
- Propose the smallest fix that preserves behavior, layering, platform support, and scope.

## Required Checks

### Architecture, State, And Code Quality

- ViewModels and presenters use UseCases and Actions. Repositories, stores,
  DAOs, native services, and Jellyfin queries stay below presentation.
- DTOs and vendor/platform types stay within their owning boundaries.
- DI covers every affected entry point and target.
- Flow replay, fan-out, buffering, cancellation, lifetime, and synchronous
  `.value` reads match their consumers.
- Read/modify/write is atomic.
- Reject stale results and verify callback ordering. Preserve cancellation
  and bound retries and parallel work.
- Use owned background dispatchers for I/O, heavy projection, and decode.
  StateFlow writes and cheap bounded transforms stay on Main.
- Check changed implementation and tests against the
  [clarity rules](workflow.md#4-write-clear-maintainable-code).
- Use roughly 500 lines as a cohesion review trigger. Flag duplication,
  indirection, or complexity when it has a concrete cost.
- Flag Kotlin `!!` and raw day-millis literals.

### Data, Security, Playback, And Platforms

- Use centralized URL normalization, auth headers, and sanitized logging
  and diagnostics. Keep Jellyfin credentials away from untrusted absolute URLs.
- Accept Apple's documented plaintext-at-rest policy. Flag concrete boundary
  violations or newly applicable external requirements. See [credential persistence](accounts-and-persistence.md#persistence-and-account-isolation).
- Verify server/user cache and store isolation, logout cleanup registration,
  and stale-work rejection.
- Keep API, cache, and settings details below repositories and focused domain
  operations. Check mappings against transport and fallback contracts.
- Shared playback owns strategy, selection, reporting, recovery, and
  player-visible state. Native players consume plans and emit app-owned typed state.
- Use the highest valid source set. Keep interfaces and `expect`/`actual`
  seams narrow, lifecycle-safe, replaceable, and testable with shared fakes where practical.

### UI, Interaction, And Tests

- Plain composables render supplied state and callbacks. Project, filter,
  sort, group, build rows, and decide playback outside composition.
- Check localized text, theme tokens, icon-only semantics, and usable touch targets.
- Trace adaptive content and insets across supported widths.
- Compare first entry, return and resume. Which optional work delays the first
  usable action? Which requests or observers repeat while hidden?
- Follow one focus move, drag or progress tick. Count the rows, owners and
  native calls it touches as the collection grows. See the [Compose audit](compose-performance-audit.md).
- Trace a second action before the first finishes. Check who owns late results,
  what invalidates cached state and whether missing metadata blocks navigation or playback.
- Trace D-pad, BACK, SELECT, media keys, focus restoration, and stable keys
  on the affected TV route.
- Check observable behavior and state in tests. Keep shared tests independent
  of platform APIs and check platform behavior in its source set or runtime path.

### Documentation

Apply [workflow §8](workflow.md#8-maintain-documentation) to changed prose.
Check findability, single ownership, and source accuracy. Flag lost contracts,
unsupported claims, and broken links. Report optional style changes separately.

## Report Format

Use a searchable rule label and the primary evidence line. Add path/line
references for mechanisms that cross files.

```text
**[RULE] Severity - short title** - path/to/File.kt:123
Evidence: Confirmed | Risk | Measurement needed
Impact: concrete correctness, performance, security, or maintenance mechanism.
Fix: smallest project-compatible correction.
```

Order by severity, confidence, and impact. Give totals by severity, evidence,
and category. Note significant compliant areas and any unverified click, key,
route, playback, lifecycle, package, or platform paths. Report build and
behavior evidence separately. If no findings remain, say so and stop.
