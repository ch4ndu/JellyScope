// SPDX-License-Identifier: MPL-2.0

import SwiftUI
import SharedTv

struct AppRootView: View {
    @StateObject private var sessionModel = SessionModel()
    @StateObject private var appearanceModel = TvAppearanceModel()
    @State private var demo: DemoEntry?

    var body: some View {
        Group {
            if sessionModel.state.phase == .restoring {
                ProgressView()
            } else if let session = sessionModel.state.session, sessionModel.state.phase == .loggedin {
                MainTabView(session: session, boundaryEpoch: sessionModel.state.boundaryEpoch)
                    .id(sessionScopeKey(session, epoch: sessionModel.state.boundaryEpoch))
            } else if let demo, sessionModel.state.phase == .loggedout {
                DemoRootView(entry: demo) { [weak demo] in
                    if let demo { leaveDemo(demo) }
                }
            } else {
                LoginFlowView(onTryDemo: sessionModel.state.phase == .loggedout ? { demo = DemoEntry() } : nil)
            }
        }
        .environment(\.tvAppearance, appearanceModel.appearance)
        .environmentObject(appearanceModel)
        .onChange(of: sessionModel.state) { previous, state in
            if let demo, state.phase != .loggedout || previous.boundaryEpoch != state.boundaryEpoch {
                leaveDemo(demo)
            }
            if let session = state.session, state.phase == .loggedin {
                ImageFetcher.shared.configure(
                    scopeKey: sessionScopeKey(session, epoch: state.boundaryEpoch),
                    authHeader: TvosEntry.shared.imageAuthHeader(session: session)
                )
            } else if state.phase == .loggedout {
                ImageFetcher.shared.reset()
            }
        }
    }

    private func leaveDemo(_ entry: DemoEntry) {
        entry.close()
        if demo === entry { demo = nil }
    }

    private func sessionScopeKey(_ session: Session, epoch: Int64) -> String {
        "\(session.serverId)/\(session.userId)/\(epoch)"
    }
}
