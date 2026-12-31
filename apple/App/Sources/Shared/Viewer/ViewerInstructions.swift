import SwiftUI
import WarehouseCubeKit

/// First, previous, play or pause, next, last, and the speed. (Java: CenterPanel.Transport)
struct ViewerTransport: View {
    @EnvironmentObject private var app: AppModel
    let n: Int

    init(n: Int) {
        self.n = n
    }

    var body: some View {
        let t: CenterLogic.Transport = CenterLogic.transport(app.state, n)
        HStack(spacing: 2) {
            ViewerIconButton(symbol: "backward.end", label: "First step", tip: "First step (Home)") { go(1) }
                .disabled(!t.canGoBack)
            ViewerIconButton(symbol: "chevron.left", label: "Previous step", tip: "Previous step (←)") { go(t.at - 1) }
                .disabled(!t.canGoBack)
            ViewerIconButton(symbol: t.playing ? "pause.fill" : "play.fill", label: t.playLabel, tip: t.playLabel + " (Space)",
                             prominent: true) { app.store.setPlaying(!app.store.get().playing) }
            ViewerIconButton(symbol: "chevron.right", label: "Next step", tip: "Next step (→)") { go(t.at + 1) }
                .disabled(!t.canGoOn)
            ViewerIconButton(symbol: "forward.end", label: "Last step", tip: "Last step (End)") { go(n) }
                .disabled(!t.canGoOn)
            speed(t.speed)
        }
    }

    private func go(_ step: Int) {
        calm(()) { try CenterLogic.go(app.store, step) }
    }

    private func speed(_ now: Double) -> some View {
        let choice = Binding<Double>(get: { now }, set: { (v: Double) in app.store.setSpeed(v) })
        return Menu {
            Picker("Playback speed", selection: choice) {
                ForEach(CenterLogic.SPEEDS.a, id: \.self) { v in
                    Text(words(v)).tag(v)
                }
            }
        } label: {
            Text(words(now))
                .monospacedDigit()
                .frame(minWidth: 40, minHeight: ViewerSize.press)
                .contentShape(Rectangle())
        }
        .fixedSize()
        .accessibilityLabel("Playback speed")
        .accessibilityValue(words(now))
    }

    private func words(_ speed: Double) -> String {
        return calm("") { try CenterLogic.speedText(speed) }
    }
}

/// The loading sequence under the view. (Java: CenterPanel.SequenceBar)
struct ViewerSequence: View {
    @EnvironmentObject private var app: AppModel
    let n: Int

    init(n: Int) {
        self.n = n
    }

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                ViewerTransport(n: n)
                slider.frame(minWidth: 180, idealWidth: 180, maxWidth: .infinity)
                words
            }
            VStack(alignment: .leading, spacing: 2) {
                ViewerTransport(n: n)
                slider
                words
            }
        }
    }

    private var at: Int {
        return CenterLogic.transport(app.state, n).at
    }

    private var text: String {
        return calm("") { try CenterLogic.sequenceText(at, n) }
    }

    private var words: some View {
        Text(text)
            .font(.caption)
            .monospacedDigit()
            .foregroundStyle(.secondary)
            .frame(minWidth: 144, alignment: .leading)
    }

    private var slider: some View {
        ViewerSlider(label: "Loading sequence", value: at, low: Swift.min(1, n), high: Swift.max(1, n), spoken: text) { step in
            calm(()) { try CenterLogic.slide(app.store, Double(step), n) }
        }
    }
}

/// The loading instructions, step by step. (Java: CenterPanel.InstructionsBar)
struct ViewerInstructions: View {
    @EnvironmentObject private var app: AppModel
    let plan: PyDict
    let placements: JList<PyDict>

    init(plan: PyDict, placements: JList<PyDict>) {
        self.plan = plan
        self.placements = placements
    }

    var body: some View {
        if let i: CenterLogic.Instructions = calmly({ try CenterLogic.instructions(app.state, plan, placements) }) {
            VStack(alignment: .leading, spacing: 8) {
                top(i)
                ViewerSlider(label: "Loading step", value: i.step, low: 1, high: Swift.max(1, i.count), spoken: i.stepText) { step in
                    calm(()) { try CenterLogic.go(app.store, step) }
                }
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .top, spacing: 16) {
                        what(i).frame(minWidth: 320, idealWidth: 320, maxWidth: .infinity, alignment: .leading)
                        facts(i).frame(width: 260)
                    }
                    VStack(alignment: .leading, spacing: 10) {
                        what(i)
                        facts(i)
                    }
                }
            }
        } else {
            Text(CenterLogic.NOTHING_TO_STEP)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
    }

    private func top(_ i: CenterLogic.Instructions) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                stepText(i)
                Spacer(minLength: 8)
                ViewerTransport(n: i.count)
                print
            }
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    stepText(i)
                    Spacer(minLength: 8)
                    print
                }
                ViewerTransport(n: i.count)
            }
        }
    }

    private func stepText(_ i: CenterLogic.Instructions) -> some View {
        Text(i.stepText)
            .font(.headline)
            .monospacedDigit()
            .fixedSize()
    }

    private var print: some View {
        Button {
            app.store.printInstructions(false)
        } label: {
            Label("Print", systemImage: "printer")
                .frame(minHeight: ViewerSize.press - 14)
        }
        .buttonStyle(.bordered)
        .fixedSize()
    }

    private func what(_ i: CenterLogic.Instructions) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                RoundedRectangle(cornerRadius: 3)
                    .fill(Color(hex: WarehouseCubeKit.Colors.HIGHLIGHT))
                    .overlay(RoundedRectangle(cornerRadius: 3).strokeBorder(Color.primary.opacity(0.6)))
                    .frame(width: 14, height: 14)
                    .accessibilityHidden(true)
                Text(i.product)
                    .font(.subheadline.weight(.semibold))
                Text(i.unit)
                    .font(.caption)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }
            Text(i.text)
                .font(.body)
            ForEach(Array(i.notes.a.enumerated()), id: \.offset) { item in
                note(item.element, .WARNING)
            }
            if let blocked = i.blocked {
                note(blocked, .DANGER)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func note(_ words: String, _ tone: Tone) -> some View {
        Label(words, systemImage: tone.symbol)
            .font(.subheadline)
            .foregroundStyle(tone.color)
    }

    private func facts(_ i: CenterLogic.Instructions) -> some View {
        FactList([
            FactItem(0, "SKU", i.sku),
            FactItem(1, "Weight", i.weight),
            FactItem(2, "Size as placed (L × W × H)", i.dims),
            FactItem(3, "Orientation", i.orientation)
        ])
    }
}
