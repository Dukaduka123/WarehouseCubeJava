import SwiftUI
import WarehouseCubeKit

/// The sections of the program, as the desktop program has them.
enum AppSection: String, CaseIterable, Identifiable {
    case truck = "Truck"
    case freight = "Freight"
    case pallets = "Pallets"
    case consolidation = "Consolidation"
    case planner = "Load Planner"
    case loading = "Loading Mode"
    case results = "Results"

    var id: String { rawValue }

    var symbol: String {
        switch self {
        case .truck: return "truck.box"
        case .freight: return "shippingbox"
        case .pallets: return "square.stack.3d.up"
        case .consolidation: return "arrow.triangle.merge"
        case .planner: return "square.grid.3x3.topleft.filled"
        case .loading: return "list.number"
        case .results: return "chart.bar.doc.horizontal"
        }
    }
}

/// The frame of the app: the sections at the side (a list on a phone), the chosen one beside it.
struct RootView: View {
    @State private var section: AppSection? = nil

    var body: some View {
        NavigationSplitView {
            List(AppSection.allCases, selection: $section) { s in
                NavigationLink(value: s) {
                    Label(s.rawValue, systemImage: s.symbol)
                }
            }
            .navigationTitle("WarehouseCube")
        } detail: {
            if let s = section {
                SectionView(section: s)
            } else {
                Text("Choose a section")
                    .foregroundStyle(.secondary)
            }
        }
    }
}

/// One section. The sections are being built one after the other; one that is not there yet says so.
struct SectionView: View {
    let section: AppSection

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: section.symbol)
                .font(.system(size: 44))
                .foregroundStyle(.secondary)
            Text(section.rawValue)
                .font(.title2)
            Text("This section is not built yet.")
                .foregroundStyle(.secondary)
            #if os(iOS)
            if section == .freight {
                ScanButton()
            }
            #endif
        }
        .padding()
        .navigationTitle(section.rawValue)
    }
}
