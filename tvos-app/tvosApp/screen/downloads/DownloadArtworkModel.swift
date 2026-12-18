// SPDX-License-Identifier: MPL-2.0

import Foundation
import SharedTv
import UIKit

@MainActor
final class DownloadArtworkModel: ObservableObject {
    @Published private(set) var image: UIImage?

    private let presenter: TvDownloadArtworkPresenter
    private var handle: WatchHandle?
    private var sourceTask: Task<Data?, Never>?
    private var decodeTask: Task<Void, Never>?
    private var latestReadGeneration: Int64 = -1
    private var closed = false
    private var active = true
    private var pixelSize: CGSize?
    private var hasTarget = false

    init(session: Session, row: TvDownloadRow, role: OfflineArtworkRole) {
        let presenter = TvosEntry.shared.downloadArtworkPresenter(
            session: session,
            downloadId: row.id,
            attemptGeneration: row.attemptGeneration,
            role: role
        )
        self.presenter = presenter
        self.handle = presenter.watchState { [weak self] state in
            self?.consume(state)
        }
    }

    func setPixelSize(_ size: CGSize?) {
        guard !hasTarget || size != pixelSize else { return }
        hasTarget = true
        pixelSize = size
        decode()
    }

    func activate() {
        guard !closed, !active else { return }
        active = true
        presenter.accept(intent: TvDownloadArtworkIntentLoad.shared)
    }

    func deactivate() {
        guard !closed, active else { return }
        active = false
        clearSource()
        presenter.accept(intent: TvDownloadArtworkIntentCancel.shared)
    }

    func close() {
        guard !closed else { return }
        deactivate()
        closed = true
        handle?.close()
        handle = nil
        presenter.close()
    }

    private func consume(_ state: TvDownloadArtworkState) {
        guard active, !closed, state.readGeneration >= latestReadGeneration else { return }
        let bytes = state.imageBytes
        if state.readGeneration != latestReadGeneration || bytes == nil {
            clearSource()
            latestReadGeneration = state.readGeneration
        }
        guard sourceTask == nil, let bytes else { return }
        sourceTask = Task.detached(priority: .userInitiated) { Self.data(from: bytes) }
        decode()
    }

    private func clearSource() {
        sourceTask?.cancel()
        sourceTask = nil
        decodeTask?.cancel()
        decodeTask = nil
        if image != nil { image = nil }
    }

    private func decode() {
        decodeTask?.cancel()
        guard hasTarget, let sourceTask else { return }
        if image != nil { image = nil }
        let size = pixelSize
        let generation = latestReadGeneration
        decodeTask = Task.detached(priority: .userInitiated) { [weak self] in
            guard let data = await sourceTask.value, !Task.isCancelled else { return }
            let decoded = decodeArtwork(data, pixelSize: size)
            await self?.publish(decoded, generation: generation, size: size)
        }
    }

    private func publish(_ decoded: UIImage?, generation: Int64, size: CGSize?) {
        guard !Task.isCancelled, active, !closed, generation == latestReadGeneration, size == pixelSize else { return }
        image = decoded
    }

    nonisolated private static func data(from bytes: KotlinByteArray) -> Data? {
        guard !Task.isCancelled else { return nil }
        var data = Data(count: Int(bytes.size))
        let copied = data.withUnsafeMutableBytes { (buffer: UnsafeMutableRawBufferPointer) -> Bool in
            let output = buffer.bindMemory(to: UInt8.self)
            for index in output.indices {
                if index.isMultiple(of: 4096), Task.isCancelled { return false }
                output[index] = UInt8(bitPattern: bytes.get(index: Int32(index)))
            }
            return true
        }
        return copied ? data : nil
    }

    deinit {
        if !closed {
            sourceTask?.cancel()
            decodeTask?.cancel()
            handle?.close()
            presenter.close()
        }
    }
}
