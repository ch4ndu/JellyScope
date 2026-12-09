// SPDX-License-Identifier: MPL-2.0

import ImageIO
import SharedTv
import SwiftUI
import UIKit

@MainActor
final class DemoArtworkLoader {
    @MainActor
    private final class Flight {
        let url: URL
        var consumers: [UUID: CheckedContinuation<UIImage?, Never>] = [:]
        var task: Task<Void, Never>?

        init(url: URL) { self.url = url }

        func resolve(_ image: UIImage?) {
            for consumer in consumers.values { consumer.resume(returning: image) }
            consumers.removeAll()
        }
    }

    private let transport: URLSession
    private let images = NSCache<NSURL, UIImage>()
    private let maxActive = 4
    private var flights: [URL: Flight] = [:]
    private var pending: [Flight] = []
    private var active = 0
    private var closed = false

    init() {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.urlCredentialStorage = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.httpAdditionalHeaders = ["User-Agent": "JellyScopeDemo/1.0 (https://github.com/ch4ndu/JellyScope)"]
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        transport = URLSession(configuration: config, delegate: DemoArtworkRedirects(), delegateQueue: nil)
        images.totalCostLimit = 40 * 1024 * 1024
        images.countLimit = 100
    }

    func image(for artwork: DemoArtwork) async -> UIImage? {
        guard !closed, !Task.isCancelled, let url = URL(string: artwork.imageUrl), url.scheme == "https",
              url.host != nil, url.user == nil, url.password == nil else { return nil }
        let consumer = UUID()
        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                guard !closed, !Task.isCancelled else {
                    continuation.resume(returning: nil)
                    return
                }
                if let image = images.object(forKey: url as NSURL) {
                    continuation.resume(returning: image)
                } else if let flight = flights[url] {
                    flight.consumers[consumer] = continuation
                } else {
                    let flight = Flight(url: url)
                    flight.consumers[consumer] = continuation
                    flights[url] = flight
                    pending.append(flight)
                    startPending()
                }
            }
        } onCancel: {
            Task { @MainActor in self.cancel(consumer, url: url) }
        }
    }

    private func cancel(_ consumer: UUID, url: URL) {
        guard let flight = flights[url], let waiter = flight.consumers.removeValue(forKey: consumer) else { return }
        waiter.resume(returning: nil)
        guard flight.consumers.isEmpty else { return }
        flights.removeValue(forKey: url)
        if let task = flight.task {
            task.cancel()
        } else {
            pending.removeAll { $0 === flight }
        }
    }

    private func startPending() {
        while !closed, active < maxActive, !pending.isEmpty {
            let flight = pending.removeFirst()
            active += 1
            flight.task = Task.detached(priority: .utility) { [weak self, transport, url = flight.url] in
                let image = await Self.fetch(url, using: transport)
                await self?.finished(flight, image: image)
            }
        }
    }

    private func finished(_ flight: Flight, image: UIImage?) {
        // A canceled fetch/decode keeps its slot until it actually returns.
        active -= 1
        defer { startPending() }
        guard flights[flight.url] === flight else { return }
        flights.removeValue(forKey: flight.url)
        if let image, let bitmap = image.cgImage {
            images.setObject(image, forKey: flight.url as NSURL, cost: bitmap.bytesPerRow * bitmap.height)
        }
        flight.resolve(image)
    }

    nonisolated private static func fetch(_ url: URL, using transport: URLSession) async -> UIImage? {
        guard !Task.isCancelled, let (data, response) = try? await transport.data(from: url),
              let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
              !Task.isCancelled, let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: 1280,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true
        ]
        guard let bitmap = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary), !Task.isCancelled else { return nil }
        return UIImage(cgImage: bitmap)
    }

    func close() {
        closed = true
        transport.invalidateAndCancel()
        for flight in flights.values {
            flight.task?.cancel()
            flight.resolve(nil)
        }
        flights.removeAll()
        pending.removeAll()
        images.removeAllObjects()
    }
}

// Publishers can serve the catalog rendition through a CDN.
private final class DemoArtworkRedirects: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession, task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        guard let url = request.url, url.scheme == "https", url.host != nil,
              url.user == nil, url.password == nil else {
            completionHandler(nil)
            return
        }
        completionHandler(request)
    }
}

struct DemoArtworkView: View {
    let artwork: DemoArtwork?
    let label: String
    let fallback: String
    let width: CGFloat
    let height: CGFloat
    @EnvironmentObject private var visit: DemoVisit
    @Environment(\.tvAppearance) private var appearance
    @State private var loaded: (url: String, image: UIImage)?

    var body: some View {
        ZStack {
            appearance.surface
            if let loaded, loaded.url == artwork?.imageUrl {
                Image(uiImage: loaded.image).resizable().scaledToFit()
            } else {
                Text(fallback)
                    .font(.headline)
                    .multilineTextAlignment(.center)
                    .padding()
            }
        }
        .frame(width: width, height: height)
        .accessibilityLabel([fallback, label, artwork?.title].compactMap { $0 }.joined(separator: ", "))
        .task(id: artwork?.imageUrl) {
            loaded = nil
            guard let artwork, let image = await visit.artwork.image(for: artwork), !Task.isCancelled else { return }
            loaded = (artwork.imageUrl, image)
        }
        .onDisappear { loaded = nil }
    }
}
