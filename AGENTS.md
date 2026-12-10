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

Use the installed upstream [TRIP Explorer Workflow](.agents/skills/trip-explorer-workflow/SKILL.md)
for TRIP planning and implementation. The legacy `TRIP-*` suite and its
`codex-*` helpers are retired. [Release actions](docs/RELEASE.md) require
explicit authorization.

Follow the [development workflow](docs/engineering/workflow.md) for scope-expansion
evidence, delegation approval, integration ownership, selective tests, Git
authority and when to stop.

Before handoff, [verify the final candidate](docs/engineering/workflow.md#7-verify-the-final-candidate)
and apply the [documentation policy](docs/engineering/workflow.md#8-maintain-documentation)
and its [concise writing rules](docs/engineering/workflow.md#concise-useful-documentation).
