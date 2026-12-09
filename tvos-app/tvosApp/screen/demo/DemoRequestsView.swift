// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

enum DemoRequestSection: CaseIterable, Hashable {
    case discover, search, history, information

    var title: String {
        switch self {
        case .discover: SeerrCopy.text("seerr.discover")
        case .search: SeerrCopy.text("seerr.search.submit")
        case .history: SeerrCopy.text("seerr.my_requests")
        case .information: String(localized: "Session information")
        }
    }
}

struct DemoRequestBrowser {
    var section = DemoRequestSection.discover
    var category = SeerrCatalog.trending
    var query = ""
    var hideAvailable: Bool
    var pages: [SeerrCatalog: Int32] = [:]
    var positions: [String: String] = [:]

    var feed: SeerrCatalog { section == .search ? .search : category }
    var context: String {
        switch section {
        case .discover: "discover/\(category.name)/\(hideAvailable)"
        case .search: "search"
        case .history: "history"
        case .information: "information"
        }
    }
}

struct DemoRequestsView: View {
    @Binding var browser: DemoRequestBrowser
    let onExit: () -> Void
    let onOpen: (String) -> Void
    @EnvironmentObject private var visit: DemoVisit
    @Environment(\.tvAppearance) private var appearance
    @FocusState private var focused: String?

    var body: some View {
        if let session = visit.session {
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 30) {
                        DemoBrowseHeader(title: SeerrCopy.text("seerr.title"), onExit: onExit)
                        HStack(spacing: 20) {
                            ForEach(DemoRequestSection.allCases, id: \.self) { section in
                                Button {
                                    browser.section = section
                                } label: {
                                    if section == browser.section {
                                        Label(section.title, systemImage: "checkmark")
                                    } else {
                                        Text(section.title)
                                    }
                                }
                                .accessibilityAddTraits(section == browser.section ? .isSelected : [])
                            }
                        }
                        .focusSection()
                        if browser.section == .information {
                            sessionInfo(session.requestInfo)
                        } else {
                            if browser.section == .discover {
                                filters
                            } else if browser.section == .search {
                                HStack {
                                    TextField(SeerrCopy.text("seerr.search.prompt"), text: $browser.query)
                                        .submitLabel(.search)
                                    Button(SeerrCopy.text("seerr.search.clear")) { browser.query = "" }
                                        .disabled(browser.query.isEmpty)
                                }
                                .onChange(of: browser.query) { _, _ in
                                    browser.pages[.search] = 1
                                    browser.positions["search"] = nil
                                }
                            }
                            Button(SeerrCopy.text("seerr.refresh"), action: visit.refresh)
                            if browser.section == .history {
                                history(session.history())
                            } else {
                                catalog(session, proxy: proxy)
                            }
                        }
                    }
                    .padding(TvDimensions.screenInset)
                }
                .onAppear { restoreFocus(proxy) }
                .onChange(of: browser.context) { _, _ in restoreFocus(proxy) }
            }
        }
    }

    private var filters: some View {
        HStack(spacing: 30) {
            Picker(SeerrCopy.text("seerr.catalog"), selection: $browser.category) {
                Text(SeerrCopy.text("seerr.trending")).tag(SeerrCatalog.trending)
                Text(SeerrCopy.text("seerr.movies")).tag(SeerrCatalog.movies)
                Text(SeerrCopy.text("seerr.tv")).tag(SeerrCatalog.tv)
            }
            Toggle(SeerrCopy.text("seerr.hide_available"), isOn: $browser.hideAvailable)
                .onChange(of: browser.hideAvailable) { _, _ in
                    for category: SeerrCatalog in [.trending, .movies, .tv] { browser.pages[category] = 1 }
                    browser.positions = browser.positions.filter { !$0.key.hasPrefix("discover/") }
                }
        }
        .focusSection()
    }

    private var columns: [GridItem] {
        [GridItem(.adaptive(minimum: appearance.cards.posterWidth + 28), spacing: TvDimensions.ribbonCardSpacing,
                  alignment: .topLeading)]
    }

    @ViewBuilder
    private func catalog(_ session: DemoSession, proxy: ScrollViewProxy) -> some View {
        let feed = browser.feed
        let count = browser.pages[feed, default: 1]
        let page = session.requestPage(category: feed, query: browser.query, hideAvailable: browser.hideAvailable, page: count)
        if page.cards.isEmpty {
            Text(SeerrCopy.text(browser.section == .search && browser.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                ? "seerr.search.help" : "seerr.results.empty"))
        } else {
            Text(String(format: String(localized: "%lld of %lld titles"), page.cards.count, Int(page.total)))
                .font(.callout).foregroundStyle(appearance.secondaryText)
            LazyVGrid(columns: columns, alignment: .leading, spacing: 42) {
                ForEach(page.cards, id: \.id) { card in
                    tile(card, position: card.id)
                }
            }
            .padding(TvDimensions.ribbonFocusReserve)
            if page.hasMore {
                Button(SeerrCopy.text("seerr.load_more")) {
                    browser.pages[feed] = count + 1
                    let next = session.requestPage(category: feed, query: browser.query, hideAvailable: browser.hideAvailable, page: count + 1)
                    if let card = next.cards.dropFirst(page.cards.count).first {
                        browser.positions[browser.context] = card.id
                        restoreFocus(proxy)
                    }
                }
            }
        }
    }

    private func history(_ rows: [DemoHistoryRow]) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(String(format: String(localized: "%lld requests"), rows.count)).font(.headline)
            LazyVGrid(columns: columns, alignment: .leading, spacing: 42) {
                ForEach(rows, id: \.requestId) { row in
                    VStack(alignment: .leading, spacing: 10) {
                        Text("\(row.status) · \(row.quality)").font(.headline)
                        ForEach(row.seasons, id: \.number) { season in
                            Text(season.displayTitle).font(.callout)
                        }
                        tile(row.card, position: "request/\(row.requestId)")
                    }
                    .frame(width: appearance.cards.posterWidth, alignment: .leading)
                }
            }
            .padding(TvDimensions.ribbonFocusReserve)
        }
    }

    private func tile(_ card: DemoCard, position: String) -> some View {
        DemoMediaTile(card: card, width: appearance.cards.posterWidth, focus: $focused, focusID: position) {
            browser.positions[browser.context] = position
            onOpen(card.id)
        }
        .id(position)
    }

    private func restoreFocus(_ proxy: ScrollViewProxy) {
        let context = browser.context
        guard let position = browser.positions[context] else { return }
        Task { @MainActor in
            await Task.yield()
            guard browser.context == context else { return }
            proxy.scrollTo(position, anchor: .center)
            await Task.yield()
            focused = position
        }
    }

    private func sessionInfo(_ info: DemoRequestInfo) -> some View {
        VStack(alignment: .leading, spacing: 18) {
            Text(info.displayName).font(.title.bold())
            LabeledContent("Connection", value: info.connection)
            LabeledContent("Quality", value: info.quality)
            LabeledContent("Movie quota", value: info.movieQuota)
            LabeledContent("TV quota", value: info.tvQuota)
            if info.requiresApproval { Text("Requests require approval.") }
            LabeledContent("Catalog date", value: info.snapshot)
        }
        .frame(maxWidth: 1000, alignment: .leading)
    }
}
