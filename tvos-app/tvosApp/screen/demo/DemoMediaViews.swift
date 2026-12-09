// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

struct DemoShelfPosition: Equatable {
    let shelf: String
    let card: String
}

struct DemoShelfRow: View {
    let shelf: DemoShelf
    @Binding var lastCard: DemoShelfPosition?
    let onOpen: (String) -> Void
    @FocusState private var focused: String?
    @Environment(\.tvAppearance) private var appearance

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(shelf.title).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            if shelf.cards.isEmpty {
                Text("No titles in this shelf.").foregroundStyle(appearance.secondaryText)
            } else {
                ScrollViewReader { proxy in
                    ScrollView(.horizontal) {
                        LazyHStack(alignment: .top, spacing: TvDimensions.ribbonCardSpacing) {
                            ForEach(shelf.cards, id: \.id) { card in
                                let episode = card.kind == .episode
                                let width = episode ? appearance.cards.episodeWidth : appearance.cards.posterWidth
                                DemoMediaTile(card: card, width: width, style: episode ? .landscape : .poster,
                                              focus: $focused, focusID: card.id) {
                                    lastCard = DemoShelfPosition(shelf: shelf.id, card: card.id)
                                    onOpen(card.id)
                                }
                                .id(card.id)
                            }
                        }
                        .padding(TvDimensions.ribbonFocusReserve)
                    }
                    .focusSection()
                    .onAppear {
                        guard let lastCard, lastCard.shelf == shelf.id,
                              let target = shelf.cards.first(where: { $0.id == lastCard.card }) ?? shelf.cards.first else { return }
                        proxy.scrollTo(target.id, anchor: .center)
                        Task { @MainActor in
                            await Task.yield()
                            focused = target.id
                        }
                    }
                }
            }
        }
    }
}

struct DemoMediaTile: View {
    let card: DemoCard
    let width: CGFloat
    var style = MediaCardStyle.poster
    let focus: FocusState<String?>.Binding
    let focusID: String
    let onOpen: () -> Void
    @Environment(\.tvAppearance) private var appearance

    var body: some View {
        VStack(alignment: .leading, spacing: 15) {
            Button(action: onOpen) {
                MediaCardContent(title: card.title, subtitle: card.subtitle, width: width, isHomeVariant: true) {
                    ZStack(alignment: .bottomLeading) {
                        DemoArtworkView(artwork: card.artwork, label: card.artworkLabel, fallback: card.title,
                                        width: width, height: style.height(for: width))
                        if card.progress > 0 {
                            Rectangle()
                                .fill(appearance.accent)
                                .frame(width: width * CGFloat(card.progress), height: TvDimensions.progressHeight)
                        }
                        if card.favorite || card.played {
                            HStack {
                                if card.favorite { Image(systemName: "heart.fill").accessibilityLabel("Favorite") }
                                if card.played { Image(systemName: "checkmark.circle.fill").accessibilityLabel("Played") }
                            }
                            .padding(8)
                            .background(.black.opacity(0.65), in: Capsule())
                            .padding(8)
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                        }
                    }
                    .frame(width: width, height: style.height(for: width))
                }
            }
            .buttonStyle(.card)
            .focused(focus, equals: focusID)

            if let artwork = card.artwork {
                DemoArtworkCredit(artwork: artwork, label: card.artworkLabel)
            }
        }
        .frame(width: width, alignment: .leading)
    }
}
