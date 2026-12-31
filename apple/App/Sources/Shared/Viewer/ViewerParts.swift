import SwiftUI
import WarehouseCubeKit

/// The least size of something to press: 44 points for a finger, less for a mouse.
enum ViewerSize {
    #if os(iOS)
    static let press: CGFloat = 44
    static let hint = "drag to turn, pinch to zoom, two fingers to move"
    #else
    static let press: CGFloat = 28
    static let hint = ViewerModel.POINTER_HINT
    #endif
    /// From this width on the tools stand side by side with their words.
    static let wide: CGFloat = 640
}

/// A button with an icon only, over the picture or in a bar. `on`: it is a switch, and this is how it stands.
struct ViewerIconButton: View {
    let symbol: String
    let label: String
    var tip: String?
    var on: Bool = false
    var prominent: Bool = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.body.weight(.medium))
                .foregroundStyle(prominent ? Color.white : (on ? Color.accentColor : Color.primary))
                .frame(minWidth: ViewerSize.press, minHeight: ViewerSize.press)
                .background(ground, in: RoundedRectangle(cornerRadius: 7))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .modifier(ViewerDimmed())
        .help(tip ?? label)
        .accessibilityLabel(label)
        .accessibilityAddTraits(on ? [.isSelected] : [])
    }

    private var ground: Color {
        if prominent {
            return Color.accentColor
        }
        return on ? Color.accentColor.opacity(0.18) : Color.primary.opacity(0.001)
    }
}

/// A plain button does not show by itself that it cannot be pressed.
struct ViewerDimmed: ViewModifier {
    @Environment(\.isEnabled) private var enabled: Bool

    func body(content: Content) -> some View {
        content.opacity(enabled ? 1 : 0.35)
    }
}

extension View {
    /// The ground of what stands over the picture.
    func viewerCard(_ padding: CGFloat = 10) -> some View {
        self
            .padding(padding)
            .background(Color.card.opacity(0.92), in: RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(Color.primary.opacity(0.12)))
    }
}

/// As tall as its content, up to a limit; beyond it scrolls.
struct ViewerFitScroll<Content: View>: View {
    let limit: CGFloat
    let content: Content
    @State private var tall: CGFloat = 1

    init(_ limit: CGFloat, @ViewBuilder content: () -> Content) {
        self.limit = limit
        self.content = content()
    }

    var body: some View {
        ScrollView(.vertical) {
            content
                .fixedSize(horizontal: false, vertical: true)
                .background(measure)
        }
        .frame(height: Swift.max(1, Swift.min(tall, limit)))
    }

    private var measure: some View {
        GeometryReader { (p: GeometryProxy) in
            Color.clear
                .onAppear { tall = p.size.height }
                .onChange(of: p.size.height) { now in tall = now }
        }
    }
}

/// A slider over whole numbers. It stands still where there is nothing to choose.
struct ViewerSlider: View {
    let label: String
    let value: Int
    let low: Int
    let high: Int
    let spoken: String
    let change: (Int) -> Void

    var body: some View {
        let place = Binding<Double>(
            get: { Double(Swift.min(Swift.max(value, low), Swift.max(low, high))) },
            set: { (now: Double) in
                let step = Int(now.rounded())
                if step != value {
                    change(step)
                }
            })
        return Slider(value: place, in: Double(low)...Double(Swift.max(high, low + 1)))
            .disabled(high <= low)
            .frame(minHeight: ViewerSize.press)
            .accessibilityLabel(label)
            .accessibilityValue(spoken)
    }
}

/// The text labels at points of the trailer. They follow the camera.
struct ViewerTags: View {
    let stage: ViewerStage
    @ObservedObject var pulse: ViewerPulse
    let theme: String

    var body: some View {
        let tags: [SceneData.SceneTag] = stage.model.tags.a
        let dark: Bool = SceneData.sceneTheme(theme).dark
        return Canvas { (g: inout GraphicsContext, room: CGSize) in
            for tag in tags {
                ViewerTags.draw(tag, stage.scene.camera, dark, room, &g)
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private static func draw(_ tag: SceneData.SceneTag, _ camera: OrbitCamera, _ dark: Bool, _ room: CGSize, _ g: inout GraphicsContext) {
        guard let spot = ViewerModel.tagPlace(camera, tag, 0, 0) else {
            return
        }
        let ink: Color = dark ? Color(hex: "#f1f5f9") : Color(hex: "#0f1722")
        let paper: Color = dark ? Color(hex: "#1b2430") : Color.white
        let face: Font = tag.strong ? Font.caption.weight(.semibold) : Font.caption2.weight(.medium)
        let words: Text = Text(tag.text).font(face).foregroundColor(ink)
        let text: GraphicsContext.ResolvedText = g.resolve(words)
        let size: CGSize = text.measure(in: CGSize(width: 600, height: 100))
        let sideways: CGFloat = tag.strong ? 6 : 4
        let upright: CGFloat = tag.strong ? 2 : 1
        // a label whose place is in the picture is kept in it whole
        let half: CGFloat = size.width / 2 + sideways + 2
        let inside: Bool = spot.x >= 0 && spot.x <= room.width && room.width > 2 * half
        let x: CGFloat = inside ? Swift.min(room.width - half, Swift.max(half, spot.x)) : spot.x
        let middle = CGPoint(x: x, y: spot.y)
        let frame = CGRect(x: middle.x - size.width / 2 - sideways, y: middle.y - size.height / 2 - upright,
                           width: size.width + 2 * sideways, height: size.height + 2 * upright)
        let shape: Path = Path(roundedRect: frame, cornerRadius: 3)
        g.fill(shape, with: .color(paper.opacity(0.85)))
        g.stroke(shape, with: .color(ink.opacity(0.2)), lineWidth: 1)
        g.draw(text, at: middle, anchor: .center)
    }
}

/// How much is shown, or what the pointer is on.
struct ViewerCount: View {
    let stage: ViewerStage
    @ObservedObject var pulse: ViewerPulse

    var body: some View {
        let over: ViewerModel.Hovered? = calmly { try stage.model.hovered() }
        let count: String? = calmly { try stage.model.countText(ViewerSize.hint) }
        return Group {
            if let h = over {
                Text(h.before) + Text(h.name).fontWeight(.semibold) + Text(h.after)
            } else if let words = count {
                Text(words)
            }
        }
        .font(.caption2)
        .monospacedDigit()
        .foregroundStyle(.secondary)
        .padding(.horizontal, 6)
        .padding(.vertical, 2)
        .background(Color.card.opacity(0.8), in: RoundedRectangle(cornerRadius: 5))
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// What the colours mean. Where the user chose the colouring, a class can be switched off and on.
struct ViewerLegend: View {
    @ObservedObject var stage: ViewerStage
    let narrow: Bool
    let limit: CGFloat

    var body: some View {
        if let legend: ViewerModel.Legend = calmly({ try stage.model.legend() }) {
            let folds: Bool = narrow || !legend.status
            let open: Bool = !folds || stage.model.legendOpen
            VStack(alignment: .leading, spacing: 2) {
                if folds {
                    fold(legend.title, open)
                } else {
                    Text(legend.title)
                        .font(.caption.weight(.semibold))
                }
                if open {
                    ViewerFitScroll(limit) { rows(legend) }
                }
            }
            .frame(width: open ? 210 : nil, alignment: .leading)
            .viewerCard(8)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("Legend")
        }
    }

    private func fold(_ title: String, _ open: Bool) -> some View {
        Button {
            stage.openLegend(!open)
        } label: {
            HStack(spacing: 8) {
                Text(title)
                    .font(.caption.weight(.semibold))
                if open {
                    Spacer(minLength: 8)
                }
                Text(open ? "Hide" : "Show")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .frame(minHeight: ViewerSize.press - 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(open ? "Hide the legend" : "Show the legend")
        .accessibilityValue(title)
    }

    private func rows(_ legend: ViewerModel.Legend) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(legend.rows.a.enumerated()), id: \.offset) { item in
                row(item.element)
            }
            if let note = legend.note {
                Text(note)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private func row(_ r: ViewerModel.LegendRow) -> some View {
        if let key = r.key {
            Button {
                stage.toggleLegend(key)
            } label: {
                line(r)
                    .frame(minHeight: ViewerSize.press - 8)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .help(r.tip())
            .accessibilityHint(r.tip())
            .accessibilityValue(r.off ? "Hidden" : "Shown")
        } else {
            line(r)
                .padding(.vertical, 3)
                .accessibilityElement(children: .combine)
        }
    }

    private func line(_ r: ViewerModel.LegendRow) -> some View {
        HStack(spacing: 8) {
            RoundedRectangle(cornerRadius: 3)
                .fill(Color(hex: r.color).opacity(r.glass ? 0.5 : 1))
                .overlay(RoundedRectangle(cornerRadius: 3).strokeBorder(Color.primary.opacity(r.now ? 0.8 : 0.25), lineWidth: r.now ? 2 : 1))
                .frame(width: 14, height: 14)
            Text(r.label)
                .strikethrough(r.off)
                .lineLimit(2)
                .fontWeight(r.now ? .semibold : .regular)
            Spacer(minLength: 4)
            if r.off {
                Image(systemName: "eye.slash")
                    .imageScale(.small)
            }
            Text(r.count)
                .monospacedDigit()
                .foregroundStyle(.secondary)
        }
        .font(.caption)
        .opacity(r.off ? 0.55 : 1)
    }
}

/// The details of the selected unit.
struct ViewerInspector: View {
    let card: InspectorLogic.Card
    let limit: CGFloat
    let close: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(card.step)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Text(card.title)
                        .font(.headline)
                    if !card.name.isEmpty {
                        Text(card.name)
                            .font(.subheadline)
                    }
                }
                Spacer(minLength: 4)
                ViewerIconButton(symbol: "xmark", label: "Close details", action: close)
            }
            ViewerFitScroll(limit) { more }
        }
        .viewerCard(12)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Details of the selected unit")
    }

    private var more: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !card.description.isEmpty {
                Text(card.description)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            FactList(card.rows.a.enumerated().map { FactItem($0.offset, $0.element.label, $0.element.value) })
            Text("Stacking and handling")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
                .accessibilityAddTraits(.isHeader)
            if card.free {
                Text("No restrictions")
                    .font(.subheadline)
            }
            ForEach(Array(card.chips.a.enumerated()), id: \.offset) { item in
                Pill(item.element.text, item.element.warning ? .WARNING : .NEUTRAL)
            }
            if !card.handling.isEmpty {
                Text(card.handling)
                    .font(.subheadline)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
