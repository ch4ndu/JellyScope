// SPDX-License-Identifier: MPL-2.0

import Foundation
import SharedTv

struct LibraryGridItems {
    let cards: [TvMediaCard]
    let ids: [String]
    let firstIndexById: [String: Int]

    init(_ cards: [TvMediaCard]) {
        self.cards = cards
        ids = cards.map(\.id)
        firstIndexById = Dictionary(zip(ids, ids.indices), uniquingKeysWith: { first, _ in first })
    }
}

@MainActor
final class LibraryBrowseModel: ObservableObject {
    @Published private(set) var state: TvLibraryBrowseState
    private(set) var grid: LibraryGridItems
    private let presenter: TvLibraryBrowsePresenter
    private var handle: WatchHandle?

    init(session: Session, library: TvLibraryTile, demo: DemoVisit? = nil) {
        let presenter = demo?.presenters.libraryBrowsePresenter(library: library)
            ?? TvosEntry.shared.libraryBrowsePresenter(session: session, library: library)
        self.presenter = presenter
        let initial = presenter.state.value as! TvLibraryBrowseState
        self.state = initial
        self.grid = LibraryGridItems(initial.items)
        self.handle = presenter.watchState { [weak self] state in
            guard let self else { return }
            let cards = state.items
            if cards != grid.cards { grid = LibraryGridItems(cards) }
            self.state = state
        }
    }

    func load() {
        presenter.accept(intent: TvLibraryBrowseIntentLoad.shared)
    }

    func retry() {
        presenter.accept(intent: TvLibraryBrowseIntentRetry.shared)
    }

    func loadMoreIfNeeded(focusedIndex: Int) {
        presenter.accept(intent: TvLibraryBrowseIntentLoadMoreIfNeeded(focusedIndex: Int32(focusedIndex)))
    }

    func refreshSilently() {
        presenter.accept(intent: TvLibraryBrowseIntentRefreshSilently.shared)
    }

    func setSort(sortBy: LibrarySortBy, sortOrder: LibrarySortOrder) {
        presenter.accept(intent: TvLibraryBrowseIntentSetSort(sortBy: sortBy, sortOrder: sortOrder))
    }

    func beginEditingFilters() {
        presenter.accept(intent: TvLibraryBrowseIntentBeginEditingFilters.shared)
    }

    func toggleDraftFilter(group: TvLibraryFilterGroupKind, key: String) {
        presenter.accept(intent: TvLibraryBrowseIntentToggleDraftFilter(group: group, key: key))
    }

    func resetDraftFilters() {
        presenter.accept(intent: TvLibraryBrowseIntentResetDraftFilters.shared)
    }

    func applyFilters() {
        presenter.accept(intent: TvLibraryBrowseIntentApplyFilters.shared)
    }

    func cancelFilterEditing() {
        presenter.accept(intent: TvLibraryBrowseIntentCancelFilterEditing.shared)
    }

    func retryFilters() {
        presenter.accept(intent: TvLibraryBrowseIntentRetryFilters.shared)
    }

    deinit {
        handle?.close()
        presenter.close()
    }
}
