import SwiftUI
import WarehouseCubeKit

/// The 3D view with everything that stands over it: views, display options, layers, legend, the text
/// labels, the count and the details of the selected unit. (Java: TrailerViewer)
struct ViewerPanel: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var stage: ViewerStage
    let feed: ViewerFeed
    /// What VoiceOver calls the picture.
    let label: String
    let keys: Bool
    let onSelect: (Int?) -> Void
    let onKey: (ViewerKey) -> Bool

    @State private var layersOn = false
    @State private var optionsOn = false

    init(stage: ViewerStage, feed: ViewerFeed, label: String, keys: Bool = false, onSelect: @escaping (Int?) -> Void,
         onKey: @escaping (ViewerKey) -> Bool = { _ in false }) {
        self.stage = stage
        self.feed = feed
        self.label = label
        self.keys = keys
        self.onSelect = onSelect
        self.onKey = onKey
    }

    var body: some View {
        if ViewerStage.supported {
            GeometryReader { (g: GeometryProxy) in
                ZStack {
                    picture
                    ViewerTags(stage: stage, pulse: stage.cameraPulse, theme: feed.theme)
                    over(g.size)
                        .padding(8)
                }
                .onAppear { stage.begin(g.size.width < ViewerSize.wide) }
            }
            .clipped()
        } else {
            EmptyNote("cube.transparent", "No 3D view", [ViewerStage.UNSUPPORTED])
                .frame(maxHeight: .infinity)
        }
    }

    private var picture: some View {
        ViewerSceneView(stage: stage, feed: feed, keys: keys, onSelect: onSelect, onKey: onKey)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
            .accessibilityValue(stage.summary())
            .accessibilityAddTraits(.isImage)
    }

    // ---- over the picture

    @ViewBuilder private func over(_ size: CGSize) -> some View {
        let narrow: Bool = size.width < ViewerSize.wide
        let card: InspectorLogic.Card? = calmly { try stage.model.inspector() }
        VStack(alignment: .leading, spacing: 8) {
            ViewerTools(stage: stage, feed: feed, narrow: narrow, layersOn: $layersOn, optionsOn: $optionsOn)
            HStack(alignment: .top, spacing: 8) {
                if layersOn {
                    ViewerLayers(stage: stage)
                        .frame(maxWidth: 280)
                }
                Spacer(minLength: 0)
                if !narrow, let c = card {
                    ViewerInspector(card: c, limit: Swift.max(80, size.height - 210)) { onSelect(nil) }
                        .frame(width: 280)
                }
            }
            Spacer(minLength: 0)
            if narrow {
                small(size, card)
            } else {
                HStack(alignment: .bottom, spacing: 8) {
                    ViewerLegend(stage: stage, narrow: false, limit: Swift.max(60, size.height * 0.45))
                    Spacer(minLength: 0)
                    ViewerCount(stage: stage, pulse: stage.hoverPulse)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    /// On a phone the details take the place of the legend.
    @ViewBuilder private func small(_ size: CGSize, _ card: InspectorLogic.Card?) -> some View {
        if let c = card {
            ViewerInspector(card: c, limit: Swift.max(60, size.height * 0.32)) { onSelect(nil) }
        } else {
            VStack(alignment: .leading, spacing: 4) {
                if !layersOn || size.height > 420 {
                    ViewerLegend(stage: stage, narrow: true, limit: Swift.max(60, size.height * 0.4))
                }
                ViewerCount(stage: stage, pulse: stage.hoverPulse)
            }
        }
    }
}

/// The row of tools at the top.
private struct ViewerTools: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var stage: ViewerStage
    let feed: ViewerFeed
    let narrow: Bool
    @Binding var layersOn: Bool
    @Binding var optionsOn: Bool

    var body: some View {
        if narrow {
            HStack(spacing: 0) {
                viewMenu
                rest
            }
            .viewerCard(2)
        } else {
            HStack(spacing: 8) {
                HStack(spacing: 2) { viewButtons }
                    .viewerCard(2)
                HStack(spacing: 2) { rest }
                    .viewerCard(2)
                if feed.paint == nil {
                    HStack(spacing: 4) {
                        Text("Colour by")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        ViewerColourChoice()
                    }
                    .padding(.leading, 6)
                    .viewerCard(2)
                }
            }
        }
    }

    private var viewMenu: some View {
        Menu {
            ForEach(Array(ViewerModel.VIEWS.a.enumerated()), id: \.offset) { item in
                Button {
                    stage.look(item.element.key)
                } label: {
                    if stage.view == item.element.key {
                        Label(item.element.label, systemImage: "checkmark")
                    } else {
                        Text(item.element.label)
                    }
                }
            }
            Divider()
            Button("Reset camera") { stage.look("iso") }
        } label: {
            Image(systemName: "view.3d")
                .font(.body.weight(.medium))
                .frame(width: ViewerSize.press, height: ViewerSize.press)
                .contentShape(Rectangle())
        }
        .tint(.primary)
        .fixedSize()
        .accessibilityLabel("View from")
    }

    private var viewButtons: some View {
        ForEach(Array(ViewerModel.VIEWS.a.enumerated()), id: \.offset) { item in
            viewButton(item.element)
        }
    }

    private func viewButton(_ v: ViewerModel.View) -> some View {
        let on: Bool = stage.view == v.key
        return Button {
            stage.look(v.key)
        } label: {
            Text(v.label)
                .font(.subheadline.weight(on ? .semibold : .regular))
                .foregroundStyle(on ? Color.accentColor : Color.primary)
                .padding(.horizontal, 8)
                .frame(minWidth: ViewerSize.press, minHeight: ViewerSize.press)
                .background(Color.accentColor.opacity(on ? 0.18 : 0.001), in: RoundedRectangle(cornerRadius: 7))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help(v.hint)
        .accessibilityHint(v.hint)
        .accessibilityAddTraits(on ? [.isSelected] : [])
    }

    @ViewBuilder private var rest: some View {
        let options: PyDict = app.state.viewer
        let through: Bool = Docs.bool(options, "seeThrough")
        let labels: Bool = Docs.bool(options, "labels")
        let layers: ViewerModel.Layers? = calmly { try stage.model.layers() }
        if !narrow {
            ViewerIconButton(symbol: "arrow.counterclockwise", label: "Reset camera") { stage.look("iso") }
        }
        if !feed.pallet {
            ViewerIconButton(symbol: through ? "eye" : "eye.slash", label: "See-through walls",
                             tip: ViewerModel.wallsTip(through), on: through) { toggle("seeThrough") }
        }
        ViewerIconButton(symbol: labels ? "tag.fill" : "tag", label: "Labels", tip: ViewerModel.labelsTip(labels), on: labels) {
            toggle("labels")
        }
        ViewerIconButton(symbol: "square.3.stack.3d", label: "Layer by layer", on: layersOn || (layers?.active ?? false)) {
            layersOn.toggle()
        }
        ViewerIconButton(symbol: "slider.horizontal.3", label: "Display options", on: optionsOn) { optionsOn = true }
            .popover(isPresented: $optionsOn) {
                ViewerOptions(pallet: feed.pallet, colours: narrow && feed.paint == nil) { optionsOn = false }
                    .environmentObject(app)
            }
    }

    private func toggle(_ key: String) {
        if let patch: PyDict = calmly({ try ViewerModel.togglePatch(app.state.viewer, key) }) {
            app.store.setViewer(patch)
        }
    }
}

/// What the freight is coloured by.
private struct ViewerColourChoice: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        let choice = Binding<String>(
            get: { calm("sku") { try ViewerModel.colorBy(app.state.viewer) } },
            set: { (key: String) in app.store.setViewer(Docs.of("colorBy", key)) })
        return Picker("Colour by", selection: choice) {
            ForEach(Array(WarehouseCubeKit.Colors.COLOR_BY.a.enumerated()), id: \.offset) { item in
                Text(item.element.label).tag(item.element.key)
            }
        }
        .pickerStyle(.menu)
        .labelsHidden()
        .fixedSize()
        .frame(minHeight: ViewerSize.press)
    }
}

private struct ViewerOptions: View {
    @EnvironmentObject private var app: AppModel
    let pallet: Bool
    let colours: Bool
    let close: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("Display options")
                        .font(.headline)
                    Spacer()
                    Button("Done", action: close)
                        .frame(minHeight: ViewerSize.press)
                }
                if colours {
                    HStack {
                        Text("Colour by")
                        Spacer()
                        ViewerColourChoice()
                    }
                }
                group("Freight", ViewerModel.FREIGHT_OPTIONS) { key in option(key) }
                if !pallet {
                    group("Truck", ViewerModel.WALL_OPTIONS) { key in wall(key) }
                }
                heading("Camera")
                Toggle(ViewerModel.FLAT_OPTION, isOn: flat)
            }
            .toggleStyle(.switch)
            .padding(16)
        }
        .frame(minWidth: 300, idealWidth: 330, minHeight: 320, idealHeight: 480)
        .presentationDetents([.medium, .large])
    }

    private func heading(_ words: String) -> some View {
        Text(words)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(.secondary)
            .accessibilityAddTraits(.isHeader)
    }

    private func group(_ title: String, _ switches: JList<ViewerModel.Switch>, _ value: @escaping (String) -> Binding<Bool>) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            heading(title)
            ForEach(Array(switches.a.enumerated()), id: \.offset) { item in
                Toggle(item.element.label, isOn: value(item.element.key))
            }
        }
    }

    private func option(_ key: String) -> Binding<Bool> {
        return Binding<Bool>(
            get: { Docs.bool(app.state.viewer, key) },
            set: { (on: Bool) in app.store.setViewer(Docs.of(key, on)) })
    }

    private func wall(_ key: String) -> Binding<Bool> {
        return Binding<Bool>(
            get: { calm(false) { Docs.bool(try Docs.map(app.state.viewer, "walls"), key) } },
            set: { (on: Bool) in app.store.setWall(key, on) })
    }

    private var flat: Binding<Bool> {
        return Binding<Bool>(
            get: { calm(false) { try ViewerModel.isFlat(app.state.viewer) } },
            set: { (on: Bool) in app.store.setViewer(ViewerModel.flatPatch(on)) })
    }
}

/// The load from the floor up to a height.
private struct ViewerLayers: View {
    @ObservedObject var stage: ViewerStage

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Layer by layer")
                .font(.subheadline.weight(.semibold))
                .accessibilityAddTraits(.isHeader)
            Text("Show the load from the floor up to a height.")
                .font(.caption)
                .foregroundStyle(.secondary)
            if let l: ViewerModel.Layers = calmly({ try stage.model.layers() }) {
                ViewerSlider(label: "Layer by layer", value: l.value, low: 1, high: l.max, spoken: l.level + ", " + l.what) { now in
                    stage.pickTier(Double(now))
                }
                .disabled(!l.enabled)
                Text(l.what)
                    .font(.caption)
                Text(l.level)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .viewerCard(10)
    }
}
