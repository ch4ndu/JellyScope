// SPDX-License-Identifier: MPL-2.0

import SwiftUI
import SharedTv

struct MainTabView: View {
    let session: Session
    let boundaryEpoch: Int64
    private let demo: DemoVisit?
    private enum Tab: Hashable {
        case home, favorites, libraries, search, requests, downloads, settings
    }

    @State private var selectedTab: Tab = .home
    @State private var homePath = NavigationPath()
    @State private var favoritesPath = NavigationPath()
    @State private var librariesPath = NavigationPath()
    @State private var searchPath = NavigationPath()
    @State private var requestsPath = NavigationPath()
    @State private var downloadsPath = NavigationPath()

    init(session: Session, boundaryEpoch: Int64) {
        self.session = session
        self.boundaryEpoch = boundaryEpoch
        self.demo = nil
    }

    init(demo: DemoVisit) {
        self.session = demo.session.presentationSession
        self.boundaryEpoch = demo.session.seerrOwner.boundaryEpoch
        self.demo = demo
    }

    var body: some View {
        if #available(tvOS 18.0, *) {
            tabs.tabViewStyle(.sidebarAdaptable)
        } else {
            tabs
        }
    }

    private var tabs: some View {
        TabView(selection: $selectedTab) {
            NavigationStack(path: $homePath) {
                HomeView(session: session, demo: demo, path: $homePath)
                    .demoTabExit(demo, atRoot: homePath.isEmpty, showsButton: true)
                    .navigationDestination(for: HomeViewAllRoute.self) { route in
                        HomeViewAllView(session: session, row: route.row, demo: demo) { card in
                            homePath.play(card, demo: demo)
                        }
                    }
                    .mediaDestinations(session: session, path: $homePath, demo: demo, onOpenPlaybackSettings: openPlaybackSettings)
            }
            .tabItem { Label("Home", systemImage: "house") }
            .tag(Tab.home)

            NavigationStack(path: $favoritesPath) {
                HomeViewAllView(session: session, row: .favorites, demo: demo) { card in
                    favoritesPath.play(card, demo: demo)
                }
                .demoTabExit(demo, atRoot: favoritesPath.isEmpty)
                .mediaDestinations(session: session, path: $favoritesPath, demo: demo, onOpenPlaybackSettings: openPlaybackSettings)
            }
            .tabItem { Label("Favorites", systemImage: "heart") }
            .tag(Tab.favorites)

            NavigationStack(path: $librariesPath) {
                LibrariesView(session: session, demo: demo)
                    .demoTabExit(demo, atRoot: librariesPath.isEmpty)
                    .navigationDestination(for: LibraryRoute.self) { route in
                        LibraryTabView(session: session, library: route.library, demo: demo, path: $librariesPath)
                    }
                    .mediaDestinations(session: session, path: $librariesPath, demo: demo, onOpenPlaybackSettings: openPlaybackSettings)
            }
            .tabItem { Label("Libraries", systemImage: "rectangle.stack") }
            .tag(Tab.libraries)

            NavigationStack(path: $searchPath) {
                SearchView(session: session, demo: demo, path: $searchPath)
                    .demoTabExit(demo, atRoot: searchPath.isEmpty)
                    .mediaDestinations(session: session, path: $searchPath, demo: demo, onOpenPlaybackSettings: openPlaybackSettings)
            }
            .tabItem { Label("Search", systemImage: "magnifyingglass") }
            .tag(Tab.search)

            NavigationStack(path: $requestsPath) {
                SeerrView(session: session, boundaryEpoch: boundaryEpoch, demo: demo, path: $requestsPath)
                    .mediaDestinations(session: session, path: $requestsPath, demo: demo, onOpenPlaybackSettings: openPlaybackSettings)
            }
            .tabItem { Label(SeerrCopy.text("seerr.title"), systemImage: "text.badge.plus") }
            .tag(Tab.requests)

            NavigationStack(path: $downloadsPath) {
                if let demo {
                    serverRequired("Downloads", demo: demo)
                } else {
                    DownloadsView(session: session) { downloadId, restart in
                        downloadsPath.append(OfflinePlaybackRoute(downloadId: downloadId, restart: restart))
                    }
                    .mediaDestinations(session: session, path: $downloadsPath, onOpenPlaybackSettings: openPlaybackSettings)
                }
            }
            .tabItem { Label("Downloads", systemImage: "arrow.down.circle") }
            .tag(Tab.downloads)

            NavigationStack {
                if let demo {
                    serverRequired("Settings", demo: demo)
                } else {
                    SettingsFormView(session: session)
                }
            }
            .tabItem { Label("Settings", systemImage: "gearshape") }
            .tag(Tab.settings)
        }
    }

    private func serverRequired(_ title: LocalizedStringKey, demo: DemoVisit) -> some View {
        VStack(spacing: 32) {
            Text(title).font(.title)
            Text("Connect to your server to use this action.")
            Button("Exit demo", action: demo.exit)
        }
        .onExitCommand(perform: demo.exit)
    }

    private func openPlaybackSettings() {
        selectedTab = .settings
    }
}

extension View {
    @MainActor
    @ViewBuilder
    func demoTabExit(_ demo: DemoVisit?, atRoot: Bool, showsButton: Bool = false) -> some View {
        if let demo {
            let exit: () -> Void = { demo.exit() }
            let menuAction: (() -> Void)? = atRoot ? exit : nil
            if showsButton {
                self.safeAreaInset(edge: VerticalEdge.bottom, alignment: .trailing, spacing: 0) {
                    Button("Exit demo", action: exit)
                        .padding(.horizontal, TvDimensions.screenInset)
                }
                .onExitCommand(perform: menuAction)
            } else {
                self.onExitCommand(perform: menuAction)
            }
        } else {
            self
        }
    }
}
