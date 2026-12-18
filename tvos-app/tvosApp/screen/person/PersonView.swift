// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

struct PersonView: View {
    let session: Session
    let onPlay: (PlaybackRoute) -> Void

    @Environment(\.demoVisit) private var demo
    @Environment(\.tvAppearance) private var appearance
    @StateObject private var model: PersonModel

    init(session: Session, personId: String, demo: DemoVisit? = nil, onPlay: @escaping (PlaybackRoute) -> Void) {
        self.session = session
        self.onPlay = onPlay
        _model = StateObject(wrappedValue: PersonModel(session: session, personId: personId, demo: demo))
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.vertical) {
                LazyVStack(alignment: .leading, spacing: TvDimensions.ribbonSpacing) {
                    PersonHeaderView(
                        header: model.state.header,
                        isLoading: model.state.headerLoading,
                        onRetry: model.retryHeader
                    )

                    PersonMediaGrid(
                        state: model.state,
                        media: model.media,
                        scrollProxy: proxy,
                        onRetry: model.retry,
                        onLoadMore: model.loadMoreIfNeeded,
                        onPlay: onPlay
                    )
                    if demo != nil, model.state.header != nil {
                        TmdbCredits().padding(.horizontal, TvDimensions.screenInset)
                    }
                }
                .padding(.bottom, TvDimensions.screenBottomInset)
            }
        }
        .background(appearance.background.ignoresSafeArea())
        .onAppear(perform: model.load)
    }
}
