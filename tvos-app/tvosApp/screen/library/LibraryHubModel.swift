// SPDX-License-Identifier: MPL-2.0

import Foundation
import SharedTv

@MainActor
final class LibraryHubModel: ObservableObject {
    @Published private(set) var state: TvLibraryHubState
    private let presenter: TvLibraryHubPresenter
    private var handle: WatchHandle?

    init(session: Session, library: TvLibraryTile, demo: DemoVisit? = nil) {
        let presenter = demo?.presenters.libraryHubPresenter(library: library)
            ?? TvosEntry.shared.libraryHubPresenter(session: session, library: library)
        self.presenter = presenter
        self.state = presenter.state.value as! TvLibraryHubState
        self.handle = presenter.watchState { [weak self] state in
            self?.state = state
        }
    }

    func selectView(_ view: LibraryInnerView) {
        presenter.accept(intent: TvLibraryHubIntentSelectView(view: view))
    }

    func retryRecommendation(_ section: LibraryRecommendationSection) {
        presenter.accept(intent: TvLibraryHubIntentRetryRecommendation(section: section))
    }

    func refreshRecommendedSilently() {
        presenter.accept(intent: TvLibraryHubIntentRefreshRecommendedSilently.shared)
    }

    deinit {
        handle?.close()
        presenter.close()
    }
}
