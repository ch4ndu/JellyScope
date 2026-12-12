// SPDX-License-Identifier: MPL-2.0

import SwiftUI
import SharedTv

struct HomeView: View {
    private let demo: DemoVisit?
    @StateObject private var model: HomeModel
    @Binding private var path: NavigationPath

    init(session: Session, demo: DemoVisit? = nil, path: Binding<NavigationPath>) {
        self.demo = demo
        _model = StateObject(wrappedValue: HomeModel(session: session, demo: demo))
        _path = path
    }

    var body: some View {
        HomeContent(
            state: model.state,
            onRetry: model.retry,
            onViewAll: { row in
                path.append(HomeViewAllRoute(row: row))
            },
            onPlay: { card in path.play(card, demo: demo) }
        )
        .onAppear {
            model.reload()
        }
    }
}
