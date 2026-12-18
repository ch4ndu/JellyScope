// SPDX-License-Identifier: MPL-2.0

import Foundation
import SharedTv

@MainActor
final class DownloadsModel: ObservableObject {
    @Published private(set) var state: TvDownloadsState {
        didSet { cachedRows = nil }
    }
    private var cachedRows: (rows: [TvDownloadRow], firstIndexById: [String: Int])?

    var indexedRows: (rows: [TvDownloadRow], firstIndexById: [String: Int]) {
        if let cachedRows { return cachedRows }
        let rows = state.sections.flatMap(\.rows)
        var firstIndexById: [String: Int] = [:]
        for (index, row) in rows.enumerated() where firstIndexById[row.id] == nil {
            firstIndexById[row.id] = index
        }
        cachedRows = (rows, firstIndexById)
        return (rows, firstIndexById)
    }

    private let presenter: TvDownloadsPresenter
    private var handle: WatchHandle?
    private var closed = false

    init(session: Session, storageOnly: Bool = false) {
        let presenter = storageOnly
            ? TvosEntry.shared.downloadStoragePresenter(session: session)
            : TvosEntry.shared.downloadsPresenter(session: session)
        self.presenter = presenter
        self.state = presenter.state.value as! TvDownloadsState
        self.handle = presenter.watchState { [weak self] state in
            self?.state = state
        }
    }

    func refresh() {
        presenter.accept(intent: TvDownloadsIntentRefresh.shared)
    }

    func refreshStorage() {
        presenter.accept(intent: TvDownloadsIntentRefreshStorage.shared)
    }

    func configureQuota(wholeGb: Int64) {
        presenter.accept(intent: TvDownloadsIntentConfigureQuota(wholeGb: wholeGb))
    }

    func pause(_ row: TvDownloadRow) {
        presenter.accept(intent: TvDownloadsIntentPause(downloadId: row.id))
    }

    func resume(_ row: TvDownloadRow) {
        presenter.accept(intent: TvDownloadsIntentResume(downloadId: row.id))
    }

    func resumeAll() {
        presenter.accept(intent: TvDownloadsIntentResumeAll.shared)
    }

    func resumeQueuedDownloads() {
        presenter.accept(intent: TvDownloadsIntentResumeQueuedDownloads.shared)
    }

    func retry(_ row: TvDownloadRow) {
        presenter.accept(intent: TvDownloadsIntentRetry(downloadId: row.id))
    }

    func cancel(_ row: TvDownloadRow) {
        presenter.accept(intent: TvDownloadsIntentCancel(downloadId: row.id, expectedAttemptGeneration: row.attemptGeneration))
    }

    func delete(_ row: TvDownloadRow) {
        presenter.accept(intent: TvDownloadsIntentDelete(downloadId: row.id, expectedAttemptGeneration: row.attemptGeneration))
    }

    func row(downloadId: String) -> TvDownloadRow? {
        let indexed = indexedRows
        guard let index = indexed.firstIndexById[downloadId] else { return nil }
        return indexed.rows[index]
    }

    func close() {
        guard !closed else { return }
        closed = true
        handle?.close()
        handle = nil
        presenter.close()
    }

    deinit {
        if !closed {
            handle?.close()
            presenter.close()
        }
    }
}
