import SwiftUI
import WarehouseCubeKit

// Small pieces of the Load Planner, which Loading Mode and the Results use as well.

/// Things beside each other that go on in the next line when there is no room left.
struct PlannerFlow: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        return arrange(proposal.width ?? CGFloat.infinity, subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let spots: [CGRect] = arrange(bounds.width, subviews).spots
        for i in subviews.indices {
            let spot: CGRect = spots[i]
            let at = CGPoint(x: bounds.minX + spot.minX, y: bounds.minY + spot.minY)
            subviews[i].place(at: at, anchor: .topLeading, proposal: ProposedViewSize(spot.size))
        }
    }

    private func arrange(_ width: CGFloat, _ subviews: Subviews) -> (size: CGSize, spots: [CGRect]) {
        let offer: CGFloat? = width.isFinite ? width : nil
        var spots: [CGRect] = []
        var x: CGFloat = 0
        var y: CGFloat = 0
        var line: CGFloat = 0
        var widest: CGFloat = 0
        for view in subviews {
            let size: CGSize = view.sizeThatFits(ProposedViewSize(width: offer, height: nil))
            if x > 0 && x + size.width > width + 0.5 {
                x = 0
                y += line + spacing
                line = 0
            }
            spots.append(CGRect(x: x, y: y, width: size.width, height: size.height))
            widest = Swift.max(widest, x + size.width)
            line = Swift.max(line, size.height)
            x += size.width + spacing
        }
        return (CGSize(width: widest, height: y + line), spots)
    }
}

/// A heading over tiles that stand on the ground of the page.
struct PlannerSection<Content: View>: View {
    let title: String
    let content: Content

    init(_ title: String, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.headline)
                .accessibilityAddTraits(.isHeader)
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The pills the logic names, in a row that wraps.
struct PlannerPills: View {
    let pills: [PalletsLogic.PillText]

    var body: some View {
        PlannerFlow(spacing: 6) {
            ForEach(Array(pills.enumerated()), id: \.offset) { item in
                Pill(item.element.text, item.element.tone)
            }
        }
    }
}

/// Lines of a label and the words after it, which bring their own punctuation.
struct PlannerNamedLines: View {
    let lines: [JList<String>]
    let font: Font

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ForEach(Array(lines.enumerated()), id: \.offset) { item in
                line(item.element)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func line(_ parts: JList<String>) -> some View {
        let label: String = parts.size() > 0 ? parts.get(0) : ""
        let words: String = parts.size() > 1 ? parts.get(1) : ""
        return (Text(label).bold() + Text(words))
            .font(font)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// The backend's refusal to work out the pallet figures; nothing while there is none.
struct PlannerWhError: View {
    let error: String?

    var body: some View {
        if WhError.shown(error) {
            Callout(WhError.TONE, WhError.TITLE, [error ?? ""])
        }
    }
}

/// The operational note every pallet screen carries.
struct PlannerSafetyNote: View {
    var body: some View {
        Text(PalletsLogic.SAFETY_NOTE)
            .font(.caption)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// One of a few choices, with a mark on the chosen one.
struct PlannerChoice: View {
    let title: String
    let words: String?
    let chosen: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: chosen ? "largecircle.fill.circle" : "circle")
                    .foregroundStyle(chosen ? Color.accentColor : Color.secondary)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(.medium))
                    if let w = words {
                        Text(w)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .padding(10)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .background(chosen ? Color.accentColor.opacity(0.10) : Color.clear, in: RoundedRectangle(cornerRadius: 10))
            .overlay {
                RoundedRectangle(cornerRadius: 10)
                    .strokeBorder(chosen ? Color.accentColor : Color.secondary.opacity(0.3))
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

/// A length or a weight, shown and typed in the user's unit and stored in centimetres or kilograms.
/// It hands over a value when the user leaves it or presses return; a `live` one at every key.
struct PlannerUnitField: View {
    enum Quantity {
        case length
        case weight
    }

    let name: String
    let quantity: Quantity
    let value: Double?
    let unit: String
    var required = false
    var live = false
    var hint: String? = nil
    var error: String? = nil
    /// Another number here takes back what was typed: the change was refused.
    var refused = 0
    let change: (Double?) -> Void

    @State private var text = ""
    @State private var problem: String? = nil
    @FocusState private var focused: Bool

    var body: some View {
        Labeled(name, hint: hint, problem: problem ?? error) {
            HStack(spacing: 6) {
                field
                Text(unit)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
        }
    }

    private var field: some View {
        TextField(name, text: $text)
            .labelsHidden()
            .focused($focused)
            .textFieldStyle(.roundedBorder)
            .multilineTextAlignment(.trailing)
            .monospacedDigit()
            #if os(iOS)
            .keyboardType(.numbersAndPunctuation)
            #endif
            .onAppear { text = shown }
            .onChange(of: shown) { now in
                if !focused {
                    text = now
                    problem = nil
                }
            }
            .onChange(of: refused) { _ in
                text = shown
                problem = nil
            }
            .onChange(of: text) { now in
                if live && focused {
                    typed(now)
                }
            }
            .onChange(of: focused) { now in
                if !now {
                    hand()
                }
            }
            .onSubmit { hand() }
            .accessibilityLabel(name + ", " + unit)
    }

    private var shown: String {
        calm("") {
            try quantity == .length ? Units.lengthInput(value, unit) : Units.weightInput(value, unit)
        }
    }

    /// The stored value a text stands for, and what is wrong with it.
    private func read(_ typed: String) -> (value: Double?, problem: String?) {
        if Js.trim(typed).isEmpty {
            return (nil, required ? "Required" : nil)
        }
        guard let n = Units.parseNumber(typed) else {
            return (nil, "Not a number")
        }
        if n < 0 {
            return (nil, "Cannot be negative")
        }
        if required && n == 0 {
            return (nil, "Must be greater than 0")
        }
        let stored: Double? = calmly {
            try quantity == .length ? Units.toCm(n, unit) : Units.toKg(n, unit)
        }
        return (stored, nil)
    }

    private func typed(_ now: String) {
        let r = read(now)
        problem = r.problem
        if now != shown {
            change(r.value)
        }
    }

    private func hand() {
        let r = read(text)
        problem = r.problem
        if r.problem != nil || Js.trim(text) == shown {
            return
        }
        if live || r.value == value {
            text = shown
            return
        }
        change(r.value)
    }
}

/// Fields beside each other, two in a narrow column.
struct PlannerFieldGrid<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 128), spacing: 12, alignment: .top)], alignment: .leading, spacing: 12) {
            content
        }
    }
}

enum PlannerDoing {
    /// Change the pallet settings. `refused` counts the changes that were not taken.
    static func set(_ store: Store, _ refused: Binding<Int>, _ make: () throws -> PyDict?) {
        guard let patch: PyDict = calmly(make), let action: PyDict = calmly({ try PalletsLogic.settingsAction(patch) }) else {
            return
        }
        store.whAct(action, true).thenRun { ok in
            if !ok {
                refused.wrappedValue += 1
            }
        }
    }

    /// Start planning. What was typed last is handed over first, and is part of what is planned.
    static func plan(_ store: Store, _ tries: Int = 40) {
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(150)) {
            if store.get().whBusy && tries > 0 {
                plan(store, tries - 1)
            } else {
                store.startWhJob("load_plan")
            }
        }
    }

    /// End typing, so that the field hands over its text (a tap on a button does not do that on a phone).
    @MainActor
    static func leaveFields() {
        #if os(iOS)
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        #else
        NSApplication.shared.keyWindow?.makeFirstResponder(nil)
        #endif
    }

    /// The label of the unit that has this step; nil for none.
    static func label(_ record: PyDict, _ step: Int?) -> String? {
        guard let s = step else {
            return nil
        }
        return calmly {
            for u in try Docs.maps(record, "units") {
                if try PalletScene.step(u) == s {
                    return Docs.str(u, "label")
                }
            }
            return nil
        }
    }
}
