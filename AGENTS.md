# JellyScope Project Instructions

JellyScope is a Kotlin Multiplatform and Compose Multiplatform Jellyfin client.
Read the current implementation and only the guides relevant to the task.
[`docs/README.md`](docs/README.md) maps the complete documentation set.

## Contract Routing

| Area | Guide |
| --- | --- |
| Layers, state/events, source sets, DI, threading, platform bridges | [`architecture.md`](docs/engineering/architecture.md) |
| Shared playback pipeline and backend ownership | [`playback-architecture.md`](docs/engineering/playback-architecture.md) |
| Scope, coordination, code clarity, tests, verification, documentation | [`workflow.md`](docs/engineering/workflow.md) |
| Code and architecture review | [`audit.md`](docs/engineering/audit.md) |
| Compose, layout, resources, accessibility, previews | [`ui.md`](docs/engineering/ui.md) |
| Compose correctness and performance review | [`compose-performance-audit.md`](docs/engineering/compose-performance-audit.md) |
| Android TV focus, navigation, remote/D-pad behavior | [`tv-ux-behaviors.md`](docs/engineering/tv-ux-behaviors.md) |
| API and caches | [`api-and-caching.md`](docs/engineering/api-and-caching.md) |
| Accounts, credentials and settings | [`accounts-and-persistence.md`](docs/engineering/accounts-and-persistence.md) |
| Playback policy and runtime | [`playback-policy.md`](docs/engineering/playback-policy.md), [`playback-runtime.md`](docs/engineering/playback-runtime.md) |
| Downloads and execution | [`downloads.md`](docs/engineering/downloads.md), [`download-execution.md`](docs/engineering/download-execution.md) |
| Subtitles and diagnostic privacy | [`subtitles.md`](docs/engineering/subtitles.md), [`diagnostics.md`](docs/engineering/diagnostics.md) |
| Release and signing | [`RELEASE.md`](docs/RELEASE.md) |
| Android native dependencies and source obligations | [`android-native-dependencies.md`](docs/operations/android-native-dependencies.md) |
| Licensing, distribution, and product identity | [`licensing-and-distribution.md`](docs/operations/licensing-and-distribution.md) |

## Required Gates

TRIP planning and implementation use the installed
[`trip-explorer-workflow`](.agents/skills/trip-explorer-workflow/SKILL.md),
maintained from the upstream `trip-explorer-workflow` package. The legacy
`TRIP-*` suite and its `codex-*` helpers are retired. Release actions require
explicit authorization and follow [`RELEASE.md`](docs/RELEASE.md).

All implementation follows the [development workflow](docs/engineering/workflow.md),
including its scope-expansion and delegation approval rules, single integration
responsibility, selective-test policy, and limits on Git/release authority.
Keep changes proportional to the request; follow its evidence requirements for
scope expansion and its stopping rule.
Completion requires its [final candidate verification](docs/engineering/workflow.md#7-verify-the-final-candidate)
and [documentation update rule](docs/engineering/workflow.md#8-maintain-documentation),
including its [concise writing guidance](docs/engineering/workflow.md#concise-useful-documentation).

Documentation additions must justify a useful task, contract, rationale, external
constraint or evidence boundary, update the existing owner, and avoid code-derived
README narration. Follow the mandatory [documentation policy](docs/engineering/workflow.md#8-maintain-documentation).
