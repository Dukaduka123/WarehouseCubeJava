import ARKit
import SwiftUI
import UIKit

/// The scan screen of the scan app, shown inside this app.
struct ScanScreen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> ScanViewController {
        return ScanViewController()
    }

    func updateUIViewController(_ controller: ScanViewController, context: Context) {
    }
}

/// Opens the scanner over the whole screen. Only where the device can follow its own movement.
struct ScanButton: View {
    @State private var scanning = false

    var body: some View {
        if ARWorldTrackingConfiguration.isSupported {
            Button {
                scanning = true
            } label: {
                Label("Scan a box", systemImage: "viewfinder")
            }
            .buttonStyle(.borderedProminent)
            .fullScreenCover(isPresented: $scanning) {
                ZStack(alignment: .topTrailing) {
                    ScanScreen()
                        .ignoresSafeArea()
                    Button {
                        scanning = false
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 30))
                            .symbolRenderingMode(.hierarchical)
                            .foregroundStyle(.white)
                    }
                    .padding(.trailing, 16)
                    .padding(.top, 8)
                    .accessibilityLabel("Close the scanner")
                }
            }
        } else {
            Text("This device cannot scan boxes.")
                .foregroundStyle(.secondary)
        }
    }
}
