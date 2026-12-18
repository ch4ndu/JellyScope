// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

private struct PersonMediaFocusOwnerKey: FocusedValueKey {
    typealias Value = Bool
}

private extension FocusedValues {
    var personMediaFocusOwner: Bool? {
        get { self[PersonMediaFocusOwnerKey.self] }
        set { self[PersonMediaFocusOwnerKey.self] = newValue }
    }
}

struct PersonMediaGrid: View {
    let state: TvPersonState
    let media: PersonMediaIndex
    let scrollProxy: ScrollViewProxy
    let onRetry: () -> Void
    let onLoadMore: (Int) -> Void
    let onPlay: (PlaybackRoute) -> Void

    @Environment(\.tvAppearance) private var appearance
    @FocusedValue(\.personMediaFocusOwner) private var focusedMediaOwner
    @FocusState private var focusedTarget: PersonMediaFocusTarget?
    @State private var mediaOwnsFocus = false
    @State private var lastFocusedTarget: PersonMediaFocusTarget?
    @State private var lastFocusedIndex: Int?
    @State private var restoreTask: Task<Void, Never>?
    @State private var focusDepartureTask: Task<Void, Never>?
    @State private var focusRestorePending = false
    @State private var isVisible = false

    var body: some View {
        LazyVStack(alignment: .leading, spacing: TvDimensions.ribbonSpacing) {
            if media.targets.isEmpty {
                emptyContent
                    .focusedValue(\.personMediaFocusOwner, true)
            } else {
                if !media.movies.isEmpty {
                    section(title: String(localized: "Movies"), key: .movies, cards: media.movies)
                }
                if !media.shows.isEmpty {
                    section(title: String(localized: "Shows"), key: .shows, cards: media.shows)
                }
                if state.isLoadingMore {
                    ProgressView()
                        .padding(24)
                } else if state.error != nil {
                    MediaStatusView(
                        status: .error,
                        title: String(localized: "Could not load more titles."),
                        actionTitle: String(localized: "Retry"),
                        action: onRetry
                    )
                    .focusedValue(\.personMediaFocusOwner, true)
                }
            }
        }
        .onChange(of: media.targets) { _, _ in
            guard isVisible, mediaOwnsFocus || focusRestorePending else { return }
            if focusedMediaOwner == true,
               let focusedTarget,
               let index = media.firstIndex[focusedTarget] {
                lastFocusedIndex = index
                return
            }
            focusRestorePending = true
            restoreFocus()
        }
        .onAppear {
            isVisible = true
            if lastFocusedTarget != nil {
                focusRestorePending = true
                restoreFocus()
            }
        }
        .onDisappear {
            isVisible = false
            restoreTask?.cancel()
            focusDepartureTask?.cancel()
            focusRestorePending = false
        }
        .onChange(of: focusedTarget) { _, target in
            guard let target, let index = media.firstIndex[target] else { return }
            lastFocusedTarget = target
            lastFocusedIndex = index
            onLoadMore(index)
        }
        .onChange(of: focusedMediaOwner) { _, owner in
            focusDepartureTask?.cancel()
            if owner == true {
                mediaOwnsFocus = true
                focusRestorePending = false
            } else if mediaOwnsFocus {
                focusDepartureTask = Task { @MainActor in
                    await Task.yield()
                    guard !Task.isCancelled,
                          focusedMediaOwner != true,
                          !focusRestorePending
                    else { return }
                    mediaOwnsFocus = false
                    restoreTask?.cancel()
                }
            }
        }
        .padding(.horizontal, TvDimensions.screenInset)
    }

    private func section(
        title: String,
        key: PersonMediaFocusTarget.Section,
        cards: [TvMediaCard]
    ) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(title)
                .font(.title2.weight(.semibold))
            LazyVGrid(
                columns: [GridItem(.adaptive(minimum: appearance.cards.posterWidth), spacing: TvDimensions.ribbonCardSpacing)],
                spacing: TvDimensions.ribbonSpacing
            ) {
                ForEach(cards, id: \.id) { card in
                    let target = PersonMediaFocusTarget(section: key, itemId: card.id)
                    MediaCardView(
                        card: card,
                        width: appearance.cards.posterWidth,
                        style: .poster,
                        onPlay: { selected in
                            guard selected.isDirectlyPlayable else { return }
                            onPlay(
                                PlaybackRoute(
                                    itemId: selected.id,
                                    mediaSourceId: nil,
                                    startPositionTicks: selected.playbackPositionTicks
                                )
                            )
                        }
                    )
                    .id(target)
                    .focused($focusedTarget, equals: target)
                    .focusedValue(\.personMediaFocusOwner, true)
                    .defaultFocus($focusedTarget, media.targets.first)
                    .onAppear {
                        if let index = media.firstIndex[target] { onLoadMore(index) }
                    }
                }
            }
            .padding(.vertical, TvDimensions.ribbonFocusReserve)
        }
        .focusSection()
    }

    @ViewBuilder
    private var emptyContent: some View {
        if state.isLoading {
            MediaStatusView(status: .loading, title: String(localized: "Loading…"))
        } else if state.error != nil {
            MediaStatusView(
                status: .error,
                title: String(localized: "Could not load filmography."),
                actionTitle: String(localized: "Retry"),
                action: onRetry
            )
        } else {
            MediaStatusView(status: .empty, title: String(localized: "No filmography found."))
        }
    }

    private func restoreFocus() {
        restoreTask?.cancel()
        restoreTask = Task { @MainActor in
            for _ in 0..<3 {
                await Task.yield()
                guard !Task.isCancelled, isVisible, let target = restoredTarget else { return }
                scrollProxy.scrollTo(target, anchor: .center)
                await Task.yield()
                guard !Task.isCancelled, isVisible else { return }
                if restoredTarget == target, media.firstIndex[target] != nil {
                    focusedTarget = target
                    return
                }
            }
        }
    }

    private var restoredTarget: PersonMediaFocusTarget? {
        if let lastFocusedTarget, media.firstIndex[lastFocusedTarget] != nil {
            return lastFocusedTarget
        }
        guard let lastFocusedIndex, !media.targets.isEmpty else { return media.targets.first }
        return media.targets[min(lastFocusedIndex, media.targets.count - 1)]
    }
}
