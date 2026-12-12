// SPDX-License-Identifier: MPL-2.0

import SwiftUI
import SharedTv

struct MediaRoute: Hashable {
    let itemId: String
}

struct PlaybackRoute: Hashable {
    let itemId: String
    let mediaSourceId: String?
    let startPositionTicks: Int64
    let audioStreamIndex: Int32?
    let subtitleMode: TvPlaybackSubtitleMode
    let subtitleStreamIndex: Int32?
    let subtitleAssetId: String?

    init(
        itemId: String,
        mediaSourceId: String?,
        startPositionTicks: Int64,
        audioStreamIndex: Int32? = nil,
        subtitleMode: TvPlaybackSubtitleMode = .unspecified,
        subtitleStreamIndex: Int32? = nil,
        subtitleAssetId: String? = nil
    ) {
        self.itemId = itemId
        self.mediaSourceId = mediaSourceId
        self.startPositionTicks = startPositionTicks
        self.audioStreamIndex = audioStreamIndex
        self.subtitleMode = subtitleMode
        self.subtitleStreamIndex = subtitleStreamIndex
        self.subtitleAssetId = subtitleAssetId
    }
}

struct OfflinePlaybackRoute: Hashable {
    let downloadId: String
    let restart: Bool
}

struct SeasonRoute: Hashable {
    let seriesId: String
    let seasonId: String
}

struct PersonRoute: Hashable {
    let personId: String
}

struct LibraryRoute: Hashable {
    let library: TvLibraryTile

    static func == (lhs: LibraryRoute, rhs: LibraryRoute) -> Bool {
        lhs.library.id == rhs.library.id
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(library.id)
    }
}

struct HomeViewAllRoute: Hashable {
    let row: TvHomeRowKind
}

extension NavigationPath {
    @MainActor
    mutating func play(_ card: TvMediaCard, demo: DemoVisit?) {
        guard card.isDirectlyPlayable else {
            append(MediaRoute(itemId: card.id))
            return
        }
        play(PlaybackRoute(itemId: card.id, mediaSourceId: nil, startPositionTicks: card.playbackPositionTicks), demo: demo)
    }

    @MainActor
    mutating func play(_ route: PlaybackRoute, demo: DemoVisit?) {
        if let demo {
            demo.explainPlayback(route.itemId)
        } else {
            append(route)
        }
    }
}

extension View {
    @ViewBuilder
    func mediaDestinations(
        session: Session,
        path: Binding<NavigationPath>,
        demo: DemoVisit? = nil,
        onOpenPlaybackSettings: @escaping () -> Void
    ) -> some View {
        let browse = self
            .navigationDestination(for: MediaRoute.self) { route in
                ItemDetailView(
                    session: session,
                    itemId: route.itemId,
                    demo: demo,
                    onPlay: { path.wrappedValue.play($0, demo: demo) }
                )
            }
            .navigationDestination(for: SeasonRoute.self) { route in
                ItemDetailView(
                    session: session,
                    itemId: route.seriesId,
                    initialSeasonId: route.seasonId,
                    demo: demo,
                    onPlay: { path.wrappedValue.play($0, demo: demo) }
                )
            }
            .navigationDestination(for: PersonRoute.self) { route in
                PersonView(
                    session: session,
                    personId: route.personId,
                    demo: demo,
                    onPlay: { path.wrappedValue.play($0, demo: demo) }
                )
            }
        if demo == nil {
            browse
                .navigationDestination(for: OfflinePlaybackRoute.self) { route in
                    PlayerScreen(session: session, offlineRoute: route, onOpenPlaybackSettings: onOpenPlaybackSettings)
                }
                .navigationDestination(for: PlaybackRoute.self) { route in
                    PlayerScreen(session: session, route: route, onOpenPlaybackSettings: onOpenPlaybackSettings)
                }
        } else {
            browse
        }
    }
}
