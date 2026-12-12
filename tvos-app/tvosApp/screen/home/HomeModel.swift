// SPDX-License-Identifier: MPL-2.0

import SwiftUI
import SharedTv

@MainActor
final class HomeModel: ObservableObject {
    @Published private(set) var state: TvHomeState
    private let presenter: TvHomePresenter
    private var handle: WatchHandle?

    init(session: Session, demo: DemoVisit? = nil) {
        let presenter = demo?.presenters.homePresenter()
            ?? TvosEntry.shared.homePresenter(session: session)
        self.presenter = presenter
        self.state = presenter.state.value as! TvHomeState
        self.handle = presenter.watchState { [weak self] state in
            self?.state = state
        }
    }

    func reload() {
        presenter.accept(intent: TvHomeIntentLoad.shared)
    }

    func retry(_ row: TvHomeRowKind) {
        presenter.accept(intent: TvHomeIntentRetry(row: row))
    }

    deinit {
        handle?.close()
        presenter.close()
    }
}
