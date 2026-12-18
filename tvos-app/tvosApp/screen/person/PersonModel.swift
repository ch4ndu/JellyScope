// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

struct PersonMediaFocusTarget: Hashable {
    enum Section: Hashable { case movies, shows }

    let section: Section
    let itemId: String
}

struct PersonMediaIndex {
    let movies: [TvMediaCard]
    let shows: [TvMediaCard]
    let targets: [PersonMediaFocusTarget]
    let firstIndex: [PersonMediaFocusTarget: Int]

    init(movies: [TvMediaCard], shows: [TvMediaCard]) {
        self.movies = movies
        self.shows = shows
        targets = movies.map { PersonMediaFocusTarget(section: .movies, itemId: $0.id) }
            + shows.map { PersonMediaFocusTarget(section: .shows, itemId: $0.id) }
        firstIndex = Dictionary(zip(targets, targets.indices), uniquingKeysWith: { first, _ in first })
    }
}

@MainActor
final class PersonModel: ObservableObject {
    @Published private(set) var state: TvPersonState
    private(set) var media: PersonMediaIndex
    private let presenter: TvPersonPresenter
    private var handle: WatchHandle?

    init(session: Session, personId: String, demo: DemoVisit? = nil) {
        let presenter = demo?.presenters.personPresenter(personId: personId)
            ?? TvosEntry.shared.personPresenter(session: session, personId: personId)
        self.presenter = presenter
        let initial = presenter.state.value as! TvPersonState
        self.state = initial
        self.media = PersonMediaIndex(movies: initial.movies, shows: initial.shows)
        self.handle = presenter.watchState { [weak self] state in
            guard let self else { return }
            let movies = state.movies
            let shows = state.shows
            if movies != media.movies || shows != media.shows {
                media = PersonMediaIndex(movies: movies, shows: shows)
            }
            self.state = state
        }
    }

    func load() {
        presenter.accept(intent: TvPersonIntentLoad.shared)
    }

    func retryHeader() {
        presenter.accept(intent: TvPersonIntentRetryHeader.shared)
    }

    func retry() {
        presenter.accept(intent: TvPersonIntentRetry.shared)
    }

    func loadMoreIfNeeded(_ index: Int) {
        presenter.accept(intent: TvPersonIntentLoadMoreIfNeeded(focusedIndex: Int32(index)))
    }

    deinit {
        handle?.close()
        presenter.close()
    }
}
