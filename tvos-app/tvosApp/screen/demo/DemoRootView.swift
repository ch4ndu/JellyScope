// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

@MainActor
final class DemoVisit: ObservableObject {
    @Published private(set) var session: DemoSession?
    @Published private(set) var loadFailed = false
    let artwork = DemoArtworkLoader()
    private var closed = false

    func load() async {
        loadFailed = false
        let loaded = await Task.detached(priority: .userInitiated) { () -> DemoSession? in
            guard let url = Bundle.main.url(forResource: "catalog", withExtension: "json"),
                  let json = try? String(contentsOf: url, encoding: .utf8) else { return nil }
            return DemoSession.companion.open(json: json)
        }.value
        guard !Task.isCancelled, !closed else { return }
        session = loaded
        loadFailed = loaded == nil
    }

    func close() {
        guard !closed else { return }
        closed = true
        artwork.close()
        session?.reset()
        session = nil
    }

    func refresh() {
        objectWillChange.send()
    }
}

struct DemoRootView: View {
    let onExit: () -> Void
    @StateObject private var visit = DemoVisit()
    @State private var loadAttempt = 0
    @Environment(\.tvAppearance) private var appearance

    var body: some View {
        ZStack {
            appearance.background.ignoresSafeArea()
            if let session = visit.session {
                DemoTabs(session: session, onExit: exit)
            } else {
                VStack(spacing: 32) {
                    if visit.loadFailed {
                        Text("The demo catalog could not be loaded.").font(.title2)
                        Button("Retry") { loadAttempt += 1 }
                    } else {
                        ProgressView("Loading demo…")
                    }
                    Button("Exit demo", action: exit)
                }
                .onExitCommand(perform: exit)
            }
        }
        .environmentObject(visit)
        .foregroundStyle(appearance.primaryText)
        .tint(appearance.accent)
        .task(id: loadAttempt) { await visit.load() }
        .onDisappear { visit.close() }
    }

    private func exit() {
        visit.close()
        onExit()
    }
}

private enum DemoTab: CaseIterable, Hashable {
    case home, movies, tvShows, discover, search, requests

    var title: String {
        switch self {
        case .home: String(localized: "Home")
        case .movies: String(localized: "Movies")
        case .tvShows: String(localized: "TV Shows")
        case .discover: SeerrCopy.text("seerr.discover")
        case .search: String(localized: "Search")
        case .requests: SeerrCopy.text("seerr.title")
        }
    }

    var symbol: String {
        switch self {
        case .home: "house"
        case .movies: "film"
        case .tvShows: "tv"
        case .discover: "safari"
        case .search: "magnifyingglass"
        case .requests: "text.badge.plus"
        }
    }

    func shelves(_ session: DemoSession, query: String) -> [DemoShelf] {
        switch self {
        case .home: session.browse(section: .home)
        case .movies: session.browse(section: .movies)
        case .tvShows: session.browse(section: .tvshows)
        case .discover: session.browse(section: .discover)
        case .search: session.search(query: query)
        case .requests: []
        }
    }
}

private struct DemoTabs: View {
    let onExit: () -> Void
    @State private var selection = DemoTab.home
    @State private var paths: [DemoTab: [String]] = [:]
    @State private var query = ""
    @State private var requests: DemoRequestBrowser

    init(session: DemoSession, onExit: @escaping () -> Void) {
        self.onExit = onExit
        _requests = State(initialValue: DemoRequestBrowser(hideAvailable: session.requestInfo.hideAvailableByDefault))
    }

    var body: some View {
        if #available(tvOS 18.0, *) {
            tabs.tabViewStyle(.sidebarAdaptable)
        } else {
            tabs
        }
    }

    private var tabs: some View {
        TabView(selection: $selection) {
            ForEach(DemoTab.allCases, id: \.self) { tab in
                let path = Binding(get: { paths[tab, default: []] }, set: { paths[tab] = $0 })
                NavigationStack(path: path) {
                    Group {
                        if tab == .requests {
                            DemoRequestsView(browser: $requests, onExit: onExit) { path.wrappedValue.append($0) }
                        } else {
                            DemoLibraryView(tab: tab, query: $query, onExit: onExit) { path.wrappedValue.append($0) }
                        }
                    }
                    .onExitCommand(perform: onExit)
                    .navigationDestination(for: String.self) { id in
                        DemoDetailView(id: id, onExit: onExit) { path.wrappedValue.append($0) }.id(id)
                    }
                }
                .tabItem { Label(tab.title, systemImage: tab.symbol) }
                .tag(tab)
            }
        }
    }
}

struct DemoBrowseHeader: View {
    let title: String
    let onExit: () -> Void

    var body: some View {
        HStack {
            Text(title).font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
            Spacer()
            Button("Exit demo", action: onExit)
        }
    }
}

private struct DemoLibraryView: View {
    let tab: DemoTab
    @Binding var query: String
    let onExit: () -> Void
    let onOpen: (String) -> Void
    @EnvironmentObject private var visit: DemoVisit
    @State private var lastCard: DemoShelfPosition?

    var body: some View {
        let shelves = visit.session.map { tab.shelves($0, query: tab == .search ? query : "") } ?? []
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: TvDimensions.ribbonSpacing) {
                    DemoBrowseHeader(title: tab.title, onExit: onExit)
                    if tab == .search {
                        TextField("Search titles and people", text: $query)
                            .submitLabel(.search)
                        if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && shelves.isEmpty {
                            Text("No matching titles or people.")
                        }
                    }
                    ForEach(shelves, id: \.id) { shelf in
                        DemoShelfRow(shelf: shelf, lastCard: $lastCard, onOpen: onOpen).id(shelf.id)
                    }
                }
                .padding(TvDimensions.screenInset)
            }
            .onAppear {
                if let lastCard { proxy.scrollTo(lastCard.shelf, anchor: .center) }
            }
        }
    }
}
