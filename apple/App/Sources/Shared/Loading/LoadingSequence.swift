import SwiftUI
import WarehouseCubeKit

/// How far the loading is.
struct LoadingProgress: View {
    let seq: LoadingModel.Sequence

    var body: some View {
        let done: Int = calm(0) { try seq.done() }
        let real: Int = Swift.max(1, calm(1) { try seq.realSteps() })
        return VStack(alignment: .leading, spacing: 6) {
            Text(calm("") { try LoadingLogic.progressText(seq) })
                .font(.subheadline.weight(.medium))
                .monospacedDigit()
            ProgressView(value: Swift.min(1.0, Double(done) / Double(real)))
                .accessibilityHidden(true)
        }
    }
}

/// The moves in their order. A tap looks at one.
struct LoadingSteps: View {
    let seq: LoadingModel.Sequence
    @Binding var at: Int?

    var body: some View {
        let steps: [PyDict] = calm([]) { try Py.maps(seq.steps()).a }
        let current: PyDict? = seq.current(at)
        return LazyVStack(alignment: .leading, spacing: 2) {
            ForEach(Array(steps.enumerated()), id: \.offset) { item in
                row(item.element, item.offset + 1, calm(false) { try LoadingLogic.isCurrent(item.element, current) })
                    .id(item.offset + 1)
            }
        }
    }

    private func row(_ u: PyDict, _ number: Int, _ chosen: Bool) -> some View {
        Button {
            at = number
        } label: {
            LoadingStepRow(seq: seq, unit: u, number: number)
                .padding(8)
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                .background(chosen ? Color.accentColor.opacity(0.14) : Color.clear, in: RoundedRectangle(cornerRadius: 8))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

struct LoadingStepRow: View {
    let seq: LoadingModel.Sequence
    let unit: PyDict
    let number: Int

    var body: some View {
        let loaded: Bool = calm(false) { try seq.isLoaded(unit) }
        return HStack(alignment: .top, spacing: 10) {
            mark(loaded)
            VStack(alignment: .leading, spacing: 3) {
                PlannerFlow(spacing: 6) {
                    Text(calm("") { try seq.stepTitle(unit) })
                        .font(.subheadline.bold())
                    if loaded {
                        Text("loaded")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    ForEach(Array(pills.enumerated()), id: \.offset) { item in
                        Pill(item.element.text, item.element.tone)
                    }
                }
                Text(calm("") { try seq.stepLine(unit) })
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.leading)
        }
    }

    private var pills: [PalletsLogic.PillText] {
        calm([]) { try LoadingLogic.stepPills(seq, unit).a }
    }

    @ViewBuilder private func mark(_ loaded: Bool) -> some View {
        if loaded {
            Image(systemName: "checkmark.circle.fill")
                .font(.title3)
                .foregroundStyle(Tone.SUCCESS.color)
                .frame(minWidth: 28)
                .accessibilityHidden(true)
        } else {
            Text(String(number))
                .font(.subheadline.weight(.medium))
                .monospacedDigit()
                .foregroundStyle(unit === seq.next() ? Color.accentColor : Color.secondary)
                .frame(minWidth: 28, minHeight: 24)
        }
    }
}

/// Which step the trailer shows.
struct LoadingStepper: View {
    let seq: LoadingModel.Sequence
    @Binding var at: Int?

    var body: some View {
        let back: Bool = calm(true) { try LoadingLogic.backDisabled(seq, at) }
        let on: Bool = calm(true) { try LoadingLogic.onDisabled(seq, at) }
        return VStack(spacing: 4) {
            HStack(spacing: 4) {
                button("backward.end", "First: empty truck", back) { at = 0 }
                button("chevron.left", "Previous step", back) { step(-1) }
                Slider(value: position, in: 0...Double(Swift.max(1, seq.total())))
                    .accessibilityLabel("Loading sequence")
                    .accessibilityValue(shownText)
                button("chevron.right", "Next step", on) { step(1) }
                button("forward.end", "Last: the whole plan", on) { at = seq.total() }
            }
            HStack {
                Text(shownText)
                    .font(.subheadline)
                    .monospacedDigit()
                Spacer(minLength: 8)
                Button("As loaded now") { at = nil }
                    .disabled(at == nil)
                    .help("Show the trailer as it is loaded now")
            }
            .frame(minHeight: 32)
        }
    }

    private var shownText: String {
        calm("") { try seq.shownText(at) }
    }

    private var shown: Int {
        calm(0) { try seq.shown(at) }
    }

    private var position: Binding<Double> {
        Binding(get: { Double(shown) }, set: { v in
            let to: Int = Int(v.rounded())
            if to != shown {
                at = to
            }
        })
    }

    private func step(_ by: Int) {
        at = calmly { try LoadingLogic.stepBy(seq, at, by) }
    }

    private func button(_ symbol: String, _ name: String, _ off: Bool, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .frame(width: side, height: side)
                .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .disabled(off)
        .help(name)
        .accessibilityLabel(name)
    }

    private var side: CGFloat {
        #if os(iOS)
        return 44
        #else
        return 28
        #endif
    }
}
