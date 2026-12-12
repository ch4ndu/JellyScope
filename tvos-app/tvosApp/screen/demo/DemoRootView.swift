// SPDX-License-Identifier: MPL-2.0

import SharedTv
import SwiftUI

@MainActor
final class DemoVisit {
    let session: DemoSession
    let presenters: TvDemoPresenters
    let artwork: DemoArtworkLoader
    private let showMessage: (String) -> Void
    private let onExit: () -> Void
    private var closed = false

    init(
        session: DemoSession,
        showMessage: @escaping (String) -> Void,
        onExit: @escaping () -> Void
    ) {
        self.session = session
        self.presenters = TvosEntry.shared.demoPresenters(visit: session)
        self.artwork = DemoArtworkLoader(visit: session)
        self.showMessage = showMessage
        self.onExit = onExit
    }

    func explainPlayback(_ itemId: String) {
        guard !closed, let message = session.playbackMessage(id: itemId) else { return }
        showMessage(message)
    }

    func close() {
        guard !closed else { return }
        closed = true
        session.close()
        artwork.close()
    }

    func exit() {
        guard !closed else { return }
        close()
        onExit()
    }
}

private struct DemoVisitKey: EnvironmentKey {
    static let defaultValue: DemoVisit? = nil
}

extension EnvironmentValues {
    var demoVisit: DemoVisit? {
        get { self[DemoVisitKey.self] }
        set { self[DemoVisitKey.self] = newValue }
    }
}

// AppRoot owns this lifetime across navigation, full-screen sheets and retries.
@MainActor
final class DemoEntry: ObservableObject {
    @Published private(set) var visit: DemoVisit?
    @Published private(set) var loadFailed = false
    @Published var message: String?
    private var closed = false

    func load(onExit: @escaping () -> Void) async {
        guard !closed, visit == nil else { return }
        loadFailed = false
        let task = Task.detached(priority: .userInitiated) { () -> DemoSession? in
            guard !Task.isCancelled, let url = Bundle.main.url(forResource: "catalog", withExtension: "json"),
                  let json = try? String(contentsOf: url, encoding: .utf8), !Task.isCancelled else { return nil }
            return DemoSession.companion.open(json: json)
        }
        let loaded = await withTaskCancellationHandler { await task.value } onCancel: { task.cancel() }
        guard !closed, !Task.isCancelled, visit == nil else {
            loaded?.close()
            return
        }
        if let loaded {
            visit = DemoVisit(
                session: loaded,
                showMessage: { [weak self] in self?.message = $0 },
                onExit: onExit
            )
        } else {
            loadFailed = true
        }
    }

    func close() {
        closed = true
        visit?.close()
        visit = nil
        message = nil
    }
}

struct DemoRootView: View {
    @ObservedObject var entry: DemoEntry
    let onExit: () -> Void
    @State private var loadAttempt = 0
    @Environment(\.tvAppearance) private var appearance

    var body: some View {
        ZStack {
            if let visit = entry.visit {
                MainTabView(demo: visit)
                    .environment(\.demoVisit, visit)
                    .id(visit.session.presentationSession.serverId)
            } else {
                VStack(spacing: 32) {
                    if entry.loadFailed {
                        Text("The demo catalog could not be loaded.").font(.title2)
                        Button("Retry") { loadAttempt += 1 }
                    } else {
                        ProgressView("Loading demo…")
                    }
                    Button("Exit demo", action: onExit)
                }
                .onExitCommand(perform: onExit)
            }
        }
        .foregroundStyle(appearance.primaryText)
        .tint(appearance.accent)
        .background(appearance.background.ignoresSafeArea())
        .alert(entry.message ?? "", isPresented: Binding(get: { entry.message != nil }, set: { if !$0 { entry.message = nil } })) {
            Button("Done") { entry.message = nil }
        }
        .task(id: loadAttempt) { await entry.load(onExit: onExit) }
    }
}
