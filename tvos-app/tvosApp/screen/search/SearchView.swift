// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

struct SearchView: View {
    private let demo: DemoVisit?
    @StateObject private var model: SearchModel
    @Binding private var path: NavigationPath
    init(session: Session, demo: DemoVisit? = nil, path: Binding<NavigationPath>) {
        self.demo = demo
        _model = StateObject(wrappedValue: SearchModel(session: session, demo: demo))
        _path = path
    }

    var body: some View {
        SearchContentView(
            state: model.state,
            query: Binding(
                get: { model.displayedQuery },
                set: model.userQueryChanged
            ),
            onSubmit: model.submit,
            onSelectRecent: model.selectRecent,
            onRetry: model.retry,
            onClearRecents: model.clearRecents,
            onToggleGenre: model.toggleGenre,
            onSetRuntimeBucket: model.setRuntimeBucket,
            onSetWatchedFilter: model.setWatchedFilter,
            onSelectPerson: model.selectPerson,
            onClearPerson: model.clearPerson,
            onSelectResultCategory: model.selectResultCategory,
            onPlay: { card in path.play(card, demo: demo) }
        )
        .onAppear(perform: model.viewAppeared)
    }
}
