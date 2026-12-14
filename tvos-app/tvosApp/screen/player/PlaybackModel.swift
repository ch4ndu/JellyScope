// SPDX-License-Identifier: MPL-2.0

import AVFoundation
import Foundation
import SharedTv
import SwiftUI
import UIKit

@MainActor
final class PlaybackModel: ObservableObject {
    @Published private(set) var onlineState: TvPlaybackUiState?
    @Published private(set) var offlineState: TvOfflinePlaybackUiState?
    @Published private(set) var avPlayer: AVPlayer?
    @Published private(set) var vlcSurface: UIView?
    @Published var videoSizing: PlayerVideoSizing = .fit

    let session: Session
    let isOffline: Bool
    let startWithPlaybackInfoOverlay: Bool
    let showsClock: Bool

    private let onlinePresenter: TvPlaybackSessionPresenter?
    private let offlinePresenter: TvOfflinePlaybackPresenter?
    private var handle: WatchHandle?
    private var installedPlayerIdentity: Int64?
    private var closed = false

    init(session: Session, route: PlaybackRoute) {
        self.session = session
        self.isOffline = false
        let presenter = TvosEntry.shared.playbackPresenter(
            session: session,
            itemId: route.itemId,
            mediaSourceId: route.mediaSourceId,
            startPositionTicks: route.startPositionTicks,
            audioStreamIndex: route.audioStreamIndex.map { KotlinInt(int: $0) },
            subtitleMode: route.subtitleMode,
            subtitleStreamIndex: route.subtitleStreamIndex.map { KotlinInt(int: $0) },
            subtitleAssetId: route.subtitleAssetId
        )
        self.onlinePresenter = presenter
        self.offlinePresenter = nil
        self.startWithPlaybackInfoOverlay = presenter.startWithPlaybackInfoOverlay
        self.showsClock = presenter.showsClock
        self.onlineState = presenter.state.value as? TvPlaybackUiState
        self.offlineState = nil
        self.handle = presenter.watchState { [weak self] state in
            guard let self else { return }
            self.onlineState = state
            self.refreshNativeHost()
        }
        refreshNativeHost()
    }

    init(session: Session, offlineRoute: OfflinePlaybackRoute) {
        self.session = session
        self.isOffline = true
        let presenter = TvosEntry.shared.offlinePlaybackPresenter(
            session: session,
            downloadId: offlineRoute.downloadId,
            restart: offlineRoute.restart
        )
        self.onlinePresenter = nil
        self.offlinePresenter = presenter
        self.startWithPlaybackInfoOverlay = presenter.startWithPlaybackInfoOverlay
        self.showsClock = presenter.showsClock
        self.onlineState = nil
        self.offlineState = presenter.state.value as? TvOfflinePlaybackUiState
        self.handle = presenter.watchControls { [weak self] state in
            guard let self else { return }
            self.offlineState = state
            self.refreshNativeHost()
        }
        refreshNativeHost()
    }

    var playerInstalled: Bool { onlineState?.playerInstalled ?? offlineState?.playerInstalled ?? false }
    var playerIdentity: Int64 { onlineState?.playerIdentity ?? offlineState?.playerIdentity ?? 0 }
    var phase: TvPlaybackPhase { onlineState?.phase ?? offlineState?.phase ?? .loading }
    var status: PlaybackStatus { onlineState?.status ?? offlineState?.status ?? .idle }
    var itemId: String { onlineState?.itemId ?? offlineState?.itemId ?? "" }
    var mediaSourceId: String? { onlineState?.mediaSourceId ?? offlineState?.mediaSourceId }
    var title: String? { onlineState?.title ?? offlineState?.title }
    var seriesName: String? { onlineState?.seriesName ?? offlineState?.seriesName }
    var episodeLabel: String? { onlineState?.episodeLabel ?? offlineState?.episodeLabel }
    var durationMs: Int64? { (onlineState?.durationMs ?? offlineState?.durationMs)?.int64Value }
    var bufferedPositionMs: Int64 { onlineState?.bufferedPositionMs ?? currentOfflineState?.bufferedPositionMs ?? 0 }
    var chapters: [TvChapter] { onlineState?.chapters ?? offlineState?.chapters ?? [] }
    var audioTracks: [TvTrackChoice] { onlineState?.audioTracks ?? offlineState?.audioTracks ?? [] }
    var subtitleTracks: [TvTrackChoice] { onlineState?.subtitleTracks ?? offlineState?.subtitleTracks ?? [] }
    var speedChoices: [TvPlaybackSpeedChoice] { onlineState?.playbackSpeedChoices ?? offlineState?.playbackSpeedChoices ?? [] }
    var playbackSpeed: Float { onlineState?.playbackSpeed ?? offlineState?.playbackSpeed ?? 1 }
    var subtitleStyle: SubtitleStyle? { onlineState?.subtitleStyle ?? offlineState?.subtitleStyle }
    var subtitleStyleSupported: Bool { onlineState?.subtitleStyleSupported ?? offlineState?.subtitleStyleSupported ?? false }
    var diagnostics: [TvPlaybackDiagnosticRow] { onlineState?.diagnostics ?? offlineState?.diagnostics ?? [] }
    var error: PlaybackError? { onlineState?.error ?? offlineState?.error }
    var queue: TvPlaybackQueueState {
        onlineState?.queue ?? TvPlaybackQueueState(items: [], currentIndex: -1, shuffled: false, isPending: false)
    }
    var nextEpisode: TvMediaCard? { onlineState?.nextEpisode }
    var upNextVisible: Bool { onlineState?.upNextVisible ?? false }
    var countdownSeconds: Int? { onlineState?.nextUpCountdownSeconds.map { Int($0.int32Value) } }
    var stillWatchingVisible: Bool { onlineState?.stillWatchingVisible ?? false }
    var keepsPlayerMounted: Bool { onlineState?.keepsPlayerMounted ?? false }
    var playbackActionNotice: PlaybackActionNotice? { onlineState?.playbackActionNotice }
    var playbackActions: [PlaybackAction] { onlineState?.playbackActions ?? [] }
    var qualityChoices: [TvQualityChoice] { onlineState?.qualityChoices ?? [] }
    var backendChoices: [PlayerBackend] { onlineState?.backendChoices ?? [] }
    var backend: PlayerBackend? { onlineState?.backend }
    var backendSwitchPending: Bool { onlineState?.backendSwitchPending ?? false }
    var playbackGuidance: PlaybackHealthGuidance? { onlineState?.playbackGuidance }
    var subtitleNotice: TvPlaybackNotice? { onlineState?.subtitleNotice }
    var localSubtitleSelected: Bool { onlineState?.localSubtitleSelected ?? false }
    var canOpenLocalSubtitles: Bool { !isOffline && !itemId.isEmpty && mediaSourceId != nil }
    var pendingReplacementSeek: Bool { onlineState?.pendingReplacementSeek ?? false }
    var hostTransportEpoch: Int64 { onlineState?.hostTransportEpoch ?? 0 }
    var desiredPlayWhenReady: Bool { onlineState?.desiredPlayWhenReady ?? false }
    var isPlaying: Bool { pendingReplacementSeek ? desiredPlayWhenReady : status == .playing || status == .buffering }
    var playbackActionIdentity: PlaybackActionIdentity? {
        guard let state = onlineState else { return nil }
        return PlaybackActionIdentity(
            playerIdentity: state.playerIdentity,
            planEpoch: state.planEpoch,
            itemId: state.itemId
        )
    }
    var subtitleContext: PlaybackSubtitleContext? {
        guard let state = onlineState, let mediaSourceId = state.mediaSourceId else { return nil }
        return PlaybackSubtitleContext(
            itemId: state.itemId,
            mediaSourceId: mediaSourceId,
            launchIdentity: PlaybackActionIdentity(
                playerIdentity: state.playerIdentity,
                planEpoch: state.planEpoch,
                itemId: state.itemId
            )
        )
    }

    func start() {
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentStart.shared)
        offlinePresenter?.accept(intent: TvOfflinePlaybackIntentStart.shared)
    }

    func close() {
        guard !closed else { return }
        closed = true
        handle?.close()
        handle = nil
        onlinePresenter?.close()
        offlinePresenter?.close()
        avPlayer = nil
        vlcSurface = nil
    }

    func play() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentPlay.shared); offlinePresenter?.accept(intent: TvOfflinePlaybackIntentPlay.shared) }
    func pause() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentPause.shared); offlinePresenter?.accept(intent: TvOfflinePlaybackIntentPause.shared) }
    func togglePlayPause() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentTogglePlayPause.shared); offlinePresenter?.accept(intent: TvOfflinePlaybackIntentTogglePlayPause.shared) }

    func watchVlcPosition(for identity: PlaybackActionIdentity?, onChange: @escaping (Int64) -> Void) -> WatchHandle? {
        guard !closed, identity == playbackActionIdentity else { return nil }
        if let offlinePresenter {
            let expectedPlayer = playerIdentity
            return offlinePresenter.watchState { state in
                guard state.playerInstalled, state.playerIdentity == expectedPlayer else { return }
                onChange(state.positionMs)
            }
        }
        guard let identity else { return nil }
        return onlinePresenter?.watchVlcPosition(playerIdentity: identity.playerIdentity, planEpoch: identity.planEpoch) {
            onChange($0.int64Value)
        }
    }

    func transportPosition(for identity: PlaybackActionIdentity?) -> Int64? {
        guard !closed, identity == playbackActionIdentity else { return nil }
        if isOffline { return currentOfflineState?.positionMs }
        return currentOnlineState?.positionMs
    }

    func seek(to positionMs: Int64, identity: PlaybackActionIdentity? = nil) {
        guard accepts(identity) else { return }
        if isOffline && currentOfflineState == nil { return }
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentSeekTo(positionMs: positionMs))
        offlinePresenter?.accept(intent: TvOfflinePlaybackIntentSeekTo(positionMs: positionMs))
    }
    func selectAudio(_ streamIndex: Int32, identity: PlaybackActionIdentity? = nil) {
        guard accepts(identity) else { return }
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentSelectAudio(streamIndex: streamIndex))
        offlinePresenter?.accept(intent: TvOfflinePlaybackIntentSelectAudio(streamIndex: streamIndex))
    }
    func selectSubtitle(_ streamIndex: Int32?, identity: PlaybackActionIdentity? = nil) {
        guard accepts(identity) else { return }
        let value = streamIndex.map { KotlinInt(int: $0) }
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentSelectSubtitle(streamIndex: value))
        offlinePresenter?.accept(intent: TvOfflinePlaybackIntentSelectSubtitle(streamIndex: value))
    }
    func selectLocalSubtitle(_ assetId: String?, context: PlaybackSubtitleContext) {
        guard context == subtitleContext else { return }
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentSelectLocalSubtitle(assetId: assetId))
    }
    func selectQuality(_ choice: TvQualityChoice, identity: PlaybackActionIdentity? = nil) {
        guard accepts(identity) else { return }
        guard let presenter = onlinePresenter else { return }
        if choice.inheritsPlaybackDefault {
            presenter.accept(intent: TvPlaybackSessionIntentHandlePlaybackAction(action: PlaybackAction.clearqualityoverride))
        } else {
            presenter.accept(intent: TvPlaybackSessionIntentSelectQualityChoice(modeName: choice.mode.name, maxBitrateBps: choice.maxBitrateBps))
        }
    }
    func setPlaybackSpeed(_ speed: Float) { onlinePresenter?.accept(intent: TvPlaybackSessionIntentSetPlaybackSpeed(speed: speed)); offlinePresenter?.accept(intent: TvOfflinePlaybackIntentSetPlaybackSpeed(speed: speed)) }
    func selectBackend(_ backend: PlayerBackend) {
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentSelectBackend(backend: backend))
    }
    func setSubtitleStyle(fontScale: Float, foreground: String?, background: String?, edgeStyleName: String) {
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentSetSubtitleStyle(
            fontScale: fontScale,
            foregroundColor: foreground,
            backgroundColor: background,
            edgeStyleName: edgeStyleName
        ))
    }
    func setDiagnosticsVisible(_ visible: Bool) { onlinePresenter?.accept(intent: TvPlaybackSessionIntentSetDiagnosticsVisible(visible: visible)); offlinePresenter?.accept(intent: TvOfflinePlaybackIntentSetDiagnosticsVisible(visible: visible)) }
    func seekToChapter(_ index: Int) {
        if let offlinePresenter {
            offlinePresenter.accept(intent: TvOfflinePlaybackIntentSeekToChapter(index: Int32(index)))
        } else {
            let chapters = self.chapters
            guard chapters.indices.contains(index) else { return }
            seek(to: chapters[index].startMs)
        }
    }
    func selectQueueItem(_ index: Int) { onlinePresenter?.accept(intent: TvPlaybackSessionIntentSelectQueueItem(index: Int32(index))) }
    func playPreviousEpisode() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentPlayPreviousEpisode.shared) }
    func playNextEpisode(identity: PlaybackActionIdentity? = nil) {
        guard accepts(identity) else { return }
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentPlayNextEpisode.shared)
    }
    func shuffleQueue() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentShuffleQueue.shared) }
    func dismissNextUp() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentDismissNextUp.shared) }
    func continueStillWatching() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentContinueStillWatching.shared) }
    func dismissStillWatching() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentDismissStillWatching.shared) }
    func skipActiveSegment(identity: PlaybackActionIdentity? = nil, segment: TvActiveSegment? = nil) {
        guard accepts(identity) else { return }
        if let segment, currentOnlineState?.activeSegment != segment { return }
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentSkipActiveSegment.shared)
    }
    func handlePlaybackAction(_ action: PlaybackAction) { onlinePresenter?.accept(intent: TvPlaybackSessionIntentHandlePlaybackAction(action: action)) }
    func dismissSubtitleNotice() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentDismissSubtitleNotice.shared) }
    func retry() { onlinePresenter?.accept(intent: TvPlaybackSessionIntentHandlePlaybackAction(action: PlaybackAction.retry)); offlinePresenter?.accept(intent: TvOfflinePlaybackIntentRetry.shared) }
    func acceptsOutputHost(_ identity: VideoOutputHostIdentity, player: AVPlayer, item: AVPlayerItem) -> Bool {
        !closed && avPlayer === player && player.currentItem === item &&
            playbackActionIdentity == identity.playback && onlineState?.prepareEpoch == identity.prepareEpoch
    }
    func recordVideoOutputReady(_ identity: VideoOutputHostIdentity) {
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentRecordVideoOutputReady(
            generation: identity.prepareEpoch, playerIdentity: identity.playback.playerIdentity,
            planEpoch: identity.playback.planEpoch, itemId: identity.playback.itemId
        ))
    }
    func recordVideoOutputAvailability(_ identity: VideoOutputHostIdentity, available: Bool) {
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentRecordVideoOutputAvailability(
            generation: identity.prepareEpoch, playerIdentity: identity.playback.playerIdentity,
            planEpoch: identity.playback.planEpoch, itemId: identity.playback.itemId, available: available
        ))
    }
    func recordNativePlaybackIntent(isPlaying: Bool, identity: PlaybackActionIdentity, hostTransportEpoch: Int64) {
        guard accepts(identity) else { return }
        onlinePresenter?.accept(intent: TvPlaybackSessionIntentRecordNativePlaybackIntent(
            playerIdentity: identity.playerIdentity,
            planEpoch: identity.planEpoch,
            itemId: identity.itemId,
            isPlaying: isPlaying,
            hostTransportEpoch: hostTransportEpoch
        ))
    }

    // Clock ticks bypass the published control states. A replacement can arrive before SwiftUI redraws.
    private var currentOfflineState: TvOfflinePlaybackUiState? {
        guard !closed, let visible = offlineState,
              let current = offlinePresenter?.state.value as? TvOfflinePlaybackUiState,
              current.playerInstalled, current.playerIdentity == visible.playerIdentity else { return nil }
        return current
    }

    private var currentOnlineState: TvPlaybackUiState? {
        guard !closed, let visible = onlineState,
              let current = onlinePresenter?.state.value as? TvPlaybackUiState,
              current.playerIdentity == visible.playerIdentity,
              current.planEpoch == visible.planEpoch,
              current.itemId == visible.itemId else { return nil }
        return current
    }

    private func accepts(_ identity: PlaybackActionIdentity?) -> Bool {
        !closed && (identity == nil || (identity == playbackActionIdentity && currentOnlineState != nil))
    }

    private func refreshNativeHost() {
        guard playerInstalled else {
            installedPlayerIdentity = nil
            if avPlayer != nil { avPlayer = nil }
            if vlcSurface != nil { vlcSurface = nil }
            return
        }
        guard playerIdentity > 0 else { return }
        if let onlinePresenter {
            let player = onlinePresenter.platformPlayer as? AVPlayer
            guard installedPlayerIdentity != playerIdentity || avPlayer !== player else { return }
            installedPlayerIdentity = playerIdentity
            avPlayer = player
            vlcSurface = player == nil ? TvosEntry.shared.playbackSurface(presenter: onlinePresenter) : nil
        } else if let offlinePresenter {
            guard installedPlayerIdentity != playerIdentity else { return }
            installedPlayerIdentity = playerIdentity
            vlcSurface = TvosEntry.shared.offlinePlaybackSurface(presenter: offlinePresenter)
            avPlayer = nil
        }
    }

    deinit {
        if !closed {
            handle?.close()
            onlinePresenter?.close()
            offlinePresenter?.close()
        }
    }
}

enum PlayerVideoSizing: String, CaseIterable, Identifiable {
    case fit
    case fill
    case zoom

    var id: String { rawValue }
}

struct PlaybackActionIdentity: Hashable {
    let playerIdentity: Int64
    let planEpoch: Int64
    let itemId: String
}

struct VideoOutputHostIdentity: Equatable {
    let playback: PlaybackActionIdentity
    let prepareEpoch: Int64
}

struct PlaybackSubtitleContext: Equatable {
    let itemId: String
    let mediaSourceId: String
    let launchIdentity: PlaybackActionIdentity
}
