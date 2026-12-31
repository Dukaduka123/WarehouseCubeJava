import ARKit
import SwiftUI
import UIKit
import WarehouseCubeKit

/// Opens the scanner over the whole screen: for new lines of the freight list, one box after the
/// other, or for the size of one pallet or of one freight line. Only where the device can follow its
/// own movement.
struct ScanButton: View {
    @EnvironmentObject private var app: AppModel
    private let target: ScanTarget

    /// New freight lines.
    init() {
        target = .new
    }

    /// The measured size of a pallet.
    init(palletLabel: String) {
        target = .pallet(palletLabel)
    }

    /// Length, width and height of a freight line that is there already; `title`: what it is called.
    init(lineId: String, title: String) {
        target = .line(lineId, title)
    }

    var body: some View {
        if ARWorldTrackingConfiguration.isSupported {
            if case .new = target {
                button.buttonStyle(.borderedProminent)
            } else {
                button.buttonStyle(.bordered)
            }
        } else {
            Text("This device cannot scan boxes.")
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
    }

    private var button: some View {
        Button {
            ScanOpening.open(app.store, target)
        } label: {
            Label(words, systemImage: "viewfinder")
                .frame(minHeight: 32)
        }
    }

    private var words: String {
        switch target {
        case .new: return "Scan a box"
        case .pallet: return "Scan the size"
        case .line: return "Scan the size"
        }
    }
}

/// Puts the scanner on the screen. It is presented by UIKit, not as a cover of SwiftUI, because only
/// then a phone keeps it upright, which the drawing over the camera's picture relies on.
enum ScanOpening {
    static func open(_ store: Store, _ target: ScanTarget) {
        guard let top = DeviceFiles.top(), !(top is ScanViewController) else {
            return
        }
        let screen = ScanViewController()
        screen.receiver = ScanDesk(store, target)
        switch target {
        case .new:
            screen.palletLabel = nil
        case .pallet(let label):
            screen.palletLabel = label
        case .line(_, let title):
            screen.palletLabel = title
        }
        screen.onClose = { [weak screen] in
            screen?.dismiss(animated: true)
        }
        screen.modalPresentationStyle = .fullScreen
        top.present(screen, animated: true)
    }
}
