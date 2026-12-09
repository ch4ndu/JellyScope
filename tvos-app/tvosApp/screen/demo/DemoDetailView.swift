// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

private enum DemoDetailDialog {
    case review(DemoRequestReview)
    case saved(DemoRequestReceipt)
    case playback(String)
}

struct DemoDetailView: View {
    let id: String
    let onExit: () -> Void
    let onOpen: (String) -> Void
    @EnvironmentObject private var visit: DemoVisit
    @Environment(\.dismiss) private var dismiss
    @Environment(\.tvAppearance) private var appearance
    @FocusState private var focusedAction: String?
    @State private var lastCard: DemoShelfPosition?
    @State private var returnAction: String?
    @State private var selectedSeasons: Set<Int32> = []
    @State private var dialog: DemoDetailDialog?

    var body: some View {
        if let session = visit.session, let detail = session.detail(id: id) {
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: TvDimensions.ribbonSpacing) {
                        HStack {
                            Button("Back") { dismiss() }
                            Spacer()
                            Button("Exit demo", action: onExit)
                        }
                        hero(detail)
                        actions(detail, session: session)
                        if let request = detail.request {
                            let quota = detail.card.kind == .series ? session.requestInfo.tvQuota : session.requestInfo.movieQuota
                            requestOptions(request, quota: quota, session: session)
                        }
                        ForEach(detail.shelves, id: \.id) { shelf in
                            DemoShelfRow(shelf: shelf, lastCard: $lastCard) { id in
                                returnAction = nil
                                onOpen(id)
                            }
                            .id(shelf.id)
                        }
                        if !detail.sourceLinks.isEmpty {
                            Text("Sources").font(.title2.bold())
                            ForEach(detail.sourceLinks, id: \.url) { link in
                                DemoSourceButton(title: link.label, address: link.url)
                            }
                        }
                    }
                    .padding(TvDimensions.screenInset)
                }
                .onAppear {
                    if let lastCard {
                        proxy.scrollTo(lastCard.shelf, anchor: .center)
                    } else if let returnAction {
                        restore(returnAction, proxy: proxy)
                    }
                }
                .onExitCommand { dismiss() }
                .onChange(of: detail.request?.seasons.filter(\.eligible).map(\.number) ?? [], initial: true) { _, eligible in
                    selectedSeasons.formIntersection(eligible)
                }
                .sheet(isPresented: Binding(get: { dialog != nil }, set: { if !$0 { closeDialog(session) } }), onDismiss: {
                    let current = session.detail(id: id)
                    let target = returnAction == "play" ? "play" : (canReview(current?.request) ? "review" : "heading")
                    restore(target, proxy: proxy)
                }) {
                    switch dialog {
                    case .review(let review):
                        DemoReviewDialog(review: review, onCancel: { closeDialog(session) }, onConfirm: { confirm(review, session: session) })
                    case .saved(let receipt):
                        DemoResultDialog(title: receipt.heading, message: receipt.body, row: receipt.row) { closeDialog(session) }
                    case .playback(let message):
                        DemoResultDialog(title: message, message: detail.card.title, row: nil) { closeDialog(session) }
                    case nil:
                        EmptyView()
                    }
                }
            }
        }
    }

    private func hero(_ detail: DemoDetail) -> some View {
        HStack(alignment: .top, spacing: 44) {
            VStack(alignment: .leading, spacing: 14) {
                let width = appearance.cards.detailPosterWidth
                DemoArtworkView(artwork: detail.card.artwork, label: detail.card.artworkLabel, fallback: detail.card.title,
                                width: width, height: MediaCardStyle.poster.height(for: width))
                if let art = detail.card.artwork { DemoArtworkCredit(artwork: art, label: detail.card.artworkLabel) }
            }
            .frame(width: appearance.cards.detailPosterWidth, alignment: .leading)
            VStack(alignment: .leading, spacing: 18) {
                Text(detail.card.title).font(.largeTitle.bold())
                    .focusable().focused($focusedAction, equals: "heading").id("heading")
                    .accessibilityAddTraits(.isHeader)
                Text(detail.card.subtitle).foregroundStyle(appearance.secondaryText)
                ForEach(detail.metadata, id: \.self) { Text($0).font(.callout) }
                if !detail.overview.isEmpty { Text(detail.overview) }
                if detail.card.progress > 0 {
                    ProgressView(value: detail.card.progress)
                    Text(detail.card.progress, format: .percent).font(.caption)
                }
                if detail.card.played { Label("Played", systemImage: "checkmark.circle.fill") }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let art = detail.backdrop, art.id != detail.card.artwork?.id {
                let width = appearance.cards.landscapeWidth * 1.45
                VStack(alignment: .leading, spacing: 14) {
                    DemoArtworkView(artwork: art, label: detail.backdropLabel, fallback: detail.card.title,
                                    width: width, height: MediaCardStyle.landscape.height(for: width))
                    DemoArtworkCredit(artwork: art, label: detail.backdropLabel)
                }
                .frame(width: width, alignment: .leading)
            }
        }
    }

    private func actions(_ detail: DemoDetail, session: DemoSession) -> some View {
        HStack(spacing: 24) {
            if detail.canPlay {
                Button(detail.card.progress > 0 ? String(localized: "Resume") : String(localized: "Play")) {
                    if let message = session.playbackMessage(id: id) {
                        returnAction = "play"
                        dialog = .playback(message)
                    }
                }
                .focused($focusedAction, equals: "play").id("play")
            }
            if detail.canFavorite {
                Button {
                    session.toggleFavorite(id: id)
                    visit.refresh()
                } label: {
                    Label(detail.card.favorite ? String(localized: "Remove from favorites") : String(localized: "Add to favorites"),
                          systemImage: detail.card.favorite ? "heart.fill" : "heart")
                }
            }
            if let match = detail.libraryMatch {
                Button(SeerrCopy.text("seerr.library.open")) {
                    returnAction = "library"
                    lastCard = nil
                    onOpen(match.id)
                }
                .focused($focusedAction, equals: "library").id("library")
            }
        }
        .focusSection()
    }

    private func requestOptions(_ request: DemoRequestOptions, quota: String, session: DemoSession) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            Text("\(request.status) · \(request.quality)").font(.title2.bold())
            LabeledContent("Request quota", value: quota)
                .frame(maxWidth: 720, alignment: .leading)
            if !request.seasons.isEmpty {
                Text(SeerrCopy.text("seerr.seasons.choose")).font(.headline)
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: TvDimensions.ribbonCardSpacing) {
                        ForEach(request.seasons, id: \.number) { season in seasonCard(season) }
                    }
                    .padding(TvDimensions.ribbonFocusReserve)
                }
                .focusSection()
            }
            Button("Review request") {
                let numbers = selectedSeasons.sorted().map { KotlinInt(int: $0) }
                if dialog == nil, let review = session.reviewRequest(id: id, seasonNumbers: numbers) {
                    returnAction = "review"
                    dialog = .review(review)
                }
            }
            .disabled(!canReview(request))
            .focused($focusedAction, equals: "review").id("review")
        }
    }

    private func seasonCard(_ season: DemoSeason) -> some View {
        let width = appearance.cards.landscapeWidth
        let selected = selectedSeasons.contains(season.number)
        return VStack(alignment: .leading, spacing: 12) {
            Button {
                if selected { selectedSeasons.remove(season.number) } else { selectedSeasons.insert(season.number) }
            } label: {
                MediaCardContent(title: season.displayTitle, subtitle: season.status, width: width, isHomeVariant: true) {
                    ZStack(alignment: .topTrailing) {
                        DemoArtworkView(artwork: season.artwork, label: season.artworkLabel, fallback: season.displayTitle,
                                        width: width, height: MediaCardStyle.landscape.height(for: width))
                        if selected {
                            Image(systemName: "checkmark.circle.fill").font(.title)
                                .foregroundStyle(.white, appearance.accent).padding(10)
                        }
                    }
                }
            }
            .buttonStyle(.card)
            .disabled(!season.eligible)
            .accessibilityAddTraits(selected ? .isSelected : [])
            Text(String(format: SeerrCopy.text("seerr.season.episodes"), Int(season.episodeCount)))
            if let basis = season.countBasis { Text(basis).font(.caption) }
            if let art = season.artwork { DemoArtworkCredit(artwork: art, label: season.artworkLabel) }
        }
        .frame(width: width, alignment: .leading)
    }

    private func canReview(_ options: DemoRequestOptions?) -> Bool {
        guard let options, options.canRequest else { return false }
        if options.seasons.isEmpty { return true }
        let eligible = Set(options.seasons.filter(\.eligible).map(\.number))
        return !selectedSeasons.isEmpty && selectedSeasons.isSubset(of: eligible)
    }

    private func confirm(_ review: DemoRequestReview, session: DemoSession) {
        guard case .review(let pending) = dialog, pending === review else { return }
        let receipt = session.confirm(review: review)
        let seasons = session.detail(id: id)?.request?.seasons ?? []
        selectedSeasons.formIntersection(seasons.filter(\.eligible).map(\.number))
        dialog = receipt.map { .saved($0) }
        visit.refresh()
    }

    private func closeDialog(_ session: DemoSession) {
        if case .review(let review) = dialog { session.cancelReview(review: review) }
        dialog = nil
    }

    private func restore(_ target: String, proxy: ScrollViewProxy) {
        proxy.scrollTo(target, anchor: .center)
        Task { @MainActor in
            await Task.yield()
            focusedAction = target
        }
    }
}

private struct DemoReviewDialog: View {
    let review: DemoRequestReview
    let onCancel: () -> Void
    let onConfirm: () -> Void
    @FocusState private var cancelFocused: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                Text("Review request").font(.largeTitle.bold())
                Text(review.title).font(.title)
                LabeledContent("Quality", value: review.quality)
                ForEach(review.seasons, id: \.number) { Text($0.displayTitle) }
                if review.requiresApproval { Text("Requests require approval.") }
                HStack(spacing: 30) {
                    Button("Cancel", action: onCancel).focused($cancelFocused)
                    Button("Confirm", action: onConfirm)
                }
            }
            .frame(maxWidth: 950, alignment: .leading)
            .padding(TvDimensions.screenInset)
        }
        .onAppear { cancelFocused = true }
        .onExitCommand(perform: onCancel)
    }
}

private struct DemoResultDialog: View {
    let title: String
    let message: String
    let row: DemoHistoryRow?
    let onDone: () -> Void
    @FocusState private var doneFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            Text(title).font(.largeTitle.bold())
            if let row {
                Text(row.card.title).font(.title)
                LabeledContent("Quality", value: row.quality)
                ForEach(row.seasons, id: \.number) { Text($0.displayTitle) }
            }
            Text(message)
            Button("Done", action: onDone).focused($doneFocused)
        }
        .frame(maxWidth: 1000, alignment: .leading)
        .padding(TvDimensions.screenInset)
        .onAppear { doneFocused = true }
        .onExitCommand(perform: onDone)
    }
}
