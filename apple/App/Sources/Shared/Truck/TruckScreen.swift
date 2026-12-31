import SwiftUI
import WarehouseCubeKit

/// How much stands beside each other in the Truck section, by the width there is.
private enum TruckLayout {
    /// One column at a time.
    case narrow
    /// The 3D view and one side panel.
    case medium
    /// The 3D view between both side panels.
    case wide

    static func of(_ width: CGFloat) -> TruckLayout {
        return width >= 1040 ? .wide : width >= 700 ? .medium : .narrow
    }
}

enum TruckPart: Hashable {
    case setup
    case view
    case results
}

/// The Truck section: truck and freight at the left, the 3D view in the middle, the results at the
/// right. On a narrow screen one of them at a time.
struct TruckScreen: View {
    @EnvironmentObject private var app: AppModel
    /// What a narrow screen shows.
    #if DEBUG
    @State private var part: TruckPart = Look.part
    #else
    @State private var part: TruckPart = .setup
    #endif
    /// The panel beside the 3D view when there is room for one only: `setup`, `results` or none.
    @State private var side: TruckPart? = .setup
    @State private var advanced: Bool = false

    var body: some View {
        GeometryReader { geo in
            workspace(TruckLayout.of(geo.size.width))
        }
        .background(Color.page)
        .onChange(of: app.state.job != nil) { running in
            if !running {
                showNewPlan()
            }
        }
    }

    // The 3D view keeps its place in the tree in every layout, and stays there under the panels of
    // a narrow screen: the reports take their pictures from it.
    private func workspace(_ layout: TruckLayout) -> some View {
        VStack(spacing: 0) {
            if layout == .narrow {
                parts
            }
            HStack(spacing: 0) {
                if leftShown(layout) {
                    setup(false).frame(width: 320)
                    Divider()
                }
                if layout != .narrow {
                    rail(leftButton(layout))
                    Divider()
                }
                middle(layout)
                if layout != .narrow {
                    Divider()
                    rail(rightButton(layout))
                }
                if rightShown(layout) {
                    Divider()
                    results.frame(width: 340)
                }
            }
        }
    }

    /// The strip beside the 3D view with the button that opens and closes the panel next to it.
    private func rail<B: View>(_ button: B) -> some View {
        VStack(spacing: 0) {
            button
                .labelStyle(.iconOnly)
                .buttonStyle(.plain)
                .foregroundStyle(Color.faded)
                .frame(width: TruckSize.touch, height: TruckSize.touch)
            Spacer(minLength: 0)
        }
        .frame(width: TruckSize.touch)
        .background(Color.card)
    }

    private var parts: some View {
        Picker("Shown", selection: $part) {
            Text("Setup").tag(TruckPart.setup)
            Text("3D view").tag(TruckPart.view)
            Text("Results").tag(TruckPart.results)
        }
        .pickerStyle(.segmented)
        .labelsHidden()
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    private func middle(_ layout: TruckLayout) -> some View {
        let covered: Bool = layout == .narrow && part != .view
        return ZStack {
            TruckCenter()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .allowsHitTesting(!covered)
                .accessibilityHidden(covered)
            if covered && part == .setup {
                setup(true)
            }
            if covered && part == .results {
                results
            }
        }
    }

    private func setup(_ compact: Bool) -> some View {
        TruckSetupPanel(compact: compact, advanced: $advanced)
            .frame(maxHeight: .infinity)
            .sidePanel()
    }

    private var results: some View {
        TruckResultsPanel(showView: { part = .view })
            .frame(maxHeight: .infinity)
            .sidePanel()
    }

    // ---- the side panels

    private func leftShown(_ layout: TruckLayout) -> Bool {
        switch layout {
        case .narrow: return false
        case .medium: return side == .setup
        case .wide: return app.state.leftOpen
        }
    }

    private func rightShown(_ layout: TruckLayout) -> Bool {
        switch layout {
        case .narrow: return false
        case .medium: return side == .results
        case .wide: return app.state.rightOpen
        }
    }

    private func leftButton(_ layout: TruckLayout) -> some View {
        let open: Bool = leftShown(layout)
        let words: String = open ? "Hide the truck and freight panel" : "Show the truck and freight panel"
        return Button {
            if layout == .wide {
                app.store.setPanels(!open, nil)
            } else {
                side = open ? nil : .setup
            }
        } label: {
            Label(words, systemImage: "sidebar.left")
        }
        .help(words)
    }

    private func rightButton(_ layout: TruckLayout) -> some View {
        let open: Bool = rightShown(layout)
        let words: String = open ? "Hide the results panel" : "Show the results panel"
        return Button {
            if layout == .wide {
                app.store.setPanels(nil, !open)
            } else {
                side = open ? nil : .results
            }
        } label: {
            Label(words, systemImage: "sidebar.right")
        }
        .help(words)
    }

    /// An optimization that was watched from the left panel has ended with a plan: show what came out.
    private func showNewPlan() {
        let s: AppState = app.state
        let plan: PyDict? = calmly { try Store.activePlan(s) }
        if s.jobError != nil || s.outdated || plan == nil {
            return
        }
        if part == .setup {
            part = .results
        }
        if side == .setup {
            side = .results
        }
    }
}
