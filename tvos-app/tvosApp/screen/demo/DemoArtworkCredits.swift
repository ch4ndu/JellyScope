// SPDX-License-Identifier: MPL-2.0

import CoreImage.CIFilterBuiltins
import SharedTv
import SwiftUI

struct DemoArtworkCredit: View {
    let artwork: DemoArtwork
    let label: String
    @State private var showingCredits = false
    @Environment(\.tvAppearance) private var appearance

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).font(.caption.weight(.medium))
            Text(artwork.creditLines.joined(separator: " · "))
                .font(.caption2)
                .foregroundStyle(appearance.secondaryText)
                .fixedSize(horizontal: false, vertical: true)
            Button("Image credits") { showingCredits = true }
                .font(.caption)
                .accessibilityLabel(String(format: String(localized: "Image credits for %@"), artwork.title))
        }
        .sheet(isPresented: $showingCredits) {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    Text(artwork.title).font(.title.bold())
                    Text(label)
                    ForEach(artwork.creditLines, id: \.self) { Text($0) }
                    Text(artwork.license).font(.headline)
                    if let restrictions = artwork.restrictions { Text(restrictions) }
                    ForEach(Array(artwork.creditLinks.enumerated()), id: \.offset) { _, link in
                        DemoSourceButton(title: link.label, address: link.url)
                    }
                    DemoSourceButton(title: String(localized: "Image file"), address: artwork.imageUrl)
                    DemoSourceButton(title: String(localized: "Source record"), address: artwork.sourceUrl)
                    DemoSourceButton(title: artwork.license, address: artwork.licenseUrl)
                    DemoSourceButton(title: String(localized: "Publisher rights"), address: artwork.rightsUrl)
                    Button("Done") { showingCredits = false }
                }
                .frame(maxWidth: 1050, alignment: .leading)
                .padding(TvDimensions.screenInset)
            }
            .onExitCommand { showingCredits = false }
        }
    }
}

struct DemoSourceButton: View {
    let title: String
    let address: String
    @State private var showingAddress = false
    @Environment(\.openURL) private var openURL

    var body: some View {
        if let url = URL(string: address), let scheme = url.scheme,
           ["http", "https"].contains(scheme), url.host != nil, url.user == nil, url.password == nil {
            Button {
                openURL(url) { accepted in
                    if !accepted { showingAddress = true }
                }
            } label: {
                Label(title, systemImage: "link")
            }
            .sheet(isPresented: $showingAddress) {
                VStack(spacing: 24) {
                    Text(title).font(.title.bold())
                    if let image = qrCode(for: url) {
                        Text("Scan to open on another device.")
                        Image(decorative: image, scale: 1)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 330, height: 330)
                            .padding(22)
                            .background(.white)
                    }
                    Text(verbatim: address)
                        .font(.caption)
                        .multilineTextAlignment(.center)
                    Button("Done") { showingAddress = false }
                }
                .padding(TvDimensions.screenInset)
                .onExitCommand { showingAddress = false }
            }
        }
    }

    // Apple TV may have no application registered for a web link.
    private func qrCode(for url: URL) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(url.absoluteString.utf8)
        guard let output = filter.outputImage else { return nil }
        return CIContext().createCGImage(output, from: output.extent)
    }
}
