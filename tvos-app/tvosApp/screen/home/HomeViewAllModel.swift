// SPDX-License-Identifier: MPL-2.0

import SwiftUI
import SharedTv

@MainActor
final class HomeViewAllModel: ObservableObject {
    @Published private(set) var state: TvHomeViewAllState
    private let presenter: TvHomeViewAllPresenter
    private var handle: WatchHandle?
    private var hasAppeared = false

    init(session: Session, row: TvHomeRowKind, demo: DemoVisit? = nil) {
        let presenter = demo?.presenters.homeViewAllPresenter(row: row)
            ?? TvosEntry.shared.homeViewAllPresenter(session: session, row: row)
        self.presenter = presenter
        self.state = presenter.state.value as! TvHomeViewAllState
        self.handle = presenter.watchState { [weak self] state in
            self?.state = state
        }
        presenter.accept(intent: TvHomeViewAllIntentLoad.shared)
    }

    func retry() {
        presenter.accept(intent: TvHomeViewAllIntentRetry.shared)
    }

    func viewAppeared() {
        if hasAppeared {
            presenter.accept(intent: TvHomeViewAllIntentRefresh.shared)
        } else {
            hasAppeared = true
        }
    }

    func retryRefresh() {
        presenter.accept(intent: TvHomeViewAllIntentRefresh.shared)
    }

    deinit {
        handle?.close()
        presenter.close()
    }
}
