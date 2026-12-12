// SPDX-License-Identifier: MPL-2.0

import SwiftUI

struct TmdbCredits: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("TMDB credits").font(.headline)
            Image(decorative: "tmdb_logo")
                .resizable()
                .scaledToFit()
                .frame(width: 160)
            Text("This product uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.").font(.body)
        }
        .accessibilityElement(children: .combine)
        .focusable()
    }
}
