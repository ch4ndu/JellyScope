# Documentation Map

## User guides

Start with [Using JellyScope](USAGE.md) for player instructions and platform limits.
The [Launcher guide](launcher/README.md) covers Android TV Home, top tabs,
local playback and the optional Jellyfin plugin for custom shelves.

## Engineering

Link to the guide that owns the rule. [Documentation maintenance](engineering/workflow.md#8-maintain-documentation)
covers audience, size and migration.

| Guide | Owns |
| --- | --- |
| [launcher contracts](engineering/launcher.md) | Independent launcher navigation, data, persistence and plugin integration |
| [launcher plugin](engineering/launcher-plugin.md) | Server schema, editor persistence and permission projection |
| [architecture](engineering/architecture.md) | Layers, state, DI, source sets and platform bridges |
| [accounts-and-persistence](engineering/accounts-and-persistence.md) | Credentials, account boundaries, settings and durable state |
| [api-and-caching](engineering/api-and-caching.md) | Jellyfin and Seerr requests, projections, discovery and caches |
| [playback-architecture](engineering/playback-architecture.md) | Playback pipeline and platform ownership |
| [playback-policy](engineering/playback-policy.md) | Quality, capabilities, wire profiles and server evidence |
| [playback-runtime](engineering/playback-runtime.md) | Session installation, activation, reporting and recovery |
| [subtitles](engineering/subtitles.md) | Track delivery, local assets and OpenSubtitles |
| [downloads](engineering/downloads.md) | Admission, storage, artifacts, offline playback and removal |
| [download-execution](engineering/download-execution.md) | Queue execution, retry, checkpoints and OS grants |
| [android-playback](engineering/android-playback.md) | Media3, LibVLC, mpv and Android transport integration |
| [apple-playback](engineering/apple-playback.md) | iOS and tvOS native playback integration |
| [desktop-playback](engineering/desktop-playback.md) | Desktop native playback and presentation |
| [player-interactions](engineering/player-interactions.md) | Player input, controls, overlay behavior and pickers |
| [diagnostics](engineering/diagnostics.md) | Safe collection, reporting, privacy and limits of the evidence |
| [ui](engineering/ui.md) | Compose, adaptive layout, shared screens, player overlay order and debug rows |
| [kids-viewing](engineering/kids-viewing.md) | Kids eligibility, single-asset playback and layout |
| [tvos-ui](engineering/tvos-ui.md) | Native tvOS presentation and navigation |
| [tv-ux-behaviors](engineering/tv-ux-behaviors.md) | Android TV focus kernel, navigation and playback links |
| [tv-screen-behavior](engineering/tv-screen-behavior.md) | Android TV screen and remote behavior |
| [workflow](engineering/workflow.md) | Development, tests, reviews and documentation maintenance |
| [audit](engineering/audit.md) | Architecture and code audit method |
| [compose-performance-audit](engineering/compose-performance-audit.md) | Compose correctness and performance audit method |

## Build, release and project records

- [Build](BUILD.md): toolchains, local artifacts, installation commands and module map.
- [Launcher qualification](engineering/launcher-verification.md): support limits and device verification checklist.
- [Release](RELEASE.md): signing, publication commands and acceptance gates.
- [Native dependencies](operations/android-native-dependencies.md): Android pins, binary verification and source/license obligations.
- [Licensing and distribution](operations/licensing-and-distribution.md): legal direction and distribution requirements.
- [Project overview](../README.md), [contributing](../CONTRIBUTING.md), and [release history](../CHANGELOG.md).
- `design/**`: retained design assets and provenance; not an engineering contract owner.
