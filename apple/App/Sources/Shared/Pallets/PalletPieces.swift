import SwiftUI
import WarehouseCubeKit

// Small pieces of the Pallets and the Consolidation screens.

extension AppModel {
    /// Carry out one pallet action. `make` works the action out; nil or a failure means there is nothing to do.
    func palletAct(_ quiet: Bool, _ make: () throws -> PyDict?, _ then: @escaping (Bool) -> Void = { _ in }) {
        guard let action: PyDict = calmly(make) else {
            return
        }
        store.whAct(action, quiet).thenRun { done in then(done) }
    }

    /// Ask one of the questions of the logic; `then` runs only when the user agreed.
    func palletAsk(_ q: PalletsLogic.Question, _ then: @escaping () -> Void) {
        ask(q.title, q.description, q.confirm, q.destructive, then)
    }

    /// Print pallet papers: "labels" or "transfers".
    func palletPrint(_ what: String, _ make: () throws -> PyDict?) {
        guard let request: PyDict = calmly(make) else {
            return
        }
        store.printPallets(what, request)
    }
}

/// A pallet view of the backend with its label as the id of its row.
struct PalletEntry: Identifiable {
    let id: String
    let view: PyDict

    static func of(_ list: PyList) -> [PalletEntry] {
        let views: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(list) }
        return views.a.map { PalletEntry(id: Docs.str($0, "label", ""), view: $0) }
    }
}

/// What is costly to work out and depends on documents only. Documents are never changed in place,
/// so the same object means the same content.
final class PalletCache: ObservableObject {
    private var arrangement: PyDict?
    private var sceneLines: JList<PyDict>?
    private var made: PalletScene.Pallet?

    private var freeLines: JList<PyDict>?
    private var freePallets: JList<PyDict>?
    private var freeMade = JList<PalletsModel.Free>()

    /// The boxes of an arrangement for the 3D view; nil when they cannot be drawn.
    func scene(_ wanted: PyDict, _ project: PyDict) -> PalletScene.Pallet? {
        let lines: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(project, "lines") }
        if arrangement === wanted && sceneLines === lines {
            return made
        }
        arrangement = wanted
        sceneLines = lines
        made = calmly { () throws -> PalletScene.Pallet? in
            guard let space: PyDict = try Docs.map(wanted, "space") else {
                return nil
            }
            return try PalletScene.pallet(Docs.list(wanted, "boxes"), space, Docs.objects(lines))
        }
        return made
    }

    /// The freight with boxes that are on no pallet.
    func free(_ project: PyDict) -> JList<PalletsModel.Free> {
        let lines: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(project, "lines") }
        let pallets: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(project, "pallets") }
        if freeLines === lines && freePallets === pallets {
            return freeMade
        }
        freeLines = lines
        freePallets = pallets
        freeMade = calm(JList<PalletsModel.Free>()) {
            try PalletsModel.freeLines(Docs.objects(lines), Docs.objects(pallets))
        }
        return freeMade
    }
}

/// Things beside each other that go on in the next line when there is no more room.
struct PalletFlow: Layout {
    var spacing: CGFloat = 8

    private struct Lines {
        var frames: [CGRect] = []
        var size: CGSize = .zero
    }

    private func lay(_ subviews: Subviews, _ room: CGFloat) -> Lines {
        var out = Lines()
        var row: [CGSize] = []
        var y: CGFloat = 0

        func used(_ sizes: [CGSize]) -> CGFloat {
            let widths: CGFloat = sizes.reduce(CGFloat(0)) { $0 + $1.width }
            return widths + spacing * CGFloat(Swift.max(0, sizes.count - 1))
        }

        func close() {
            if row.isEmpty {
                return
            }
            let height: CGFloat = row.map { $0.height }.max() ?? 0
            var x: CGFloat = 0
            for size in row {
                out.frames.append(CGRect(x: x, y: y + (height - size.height) / 2, width: size.width, height: size.height))
                x += size.width + spacing
            }
            out.size.width = Swift.max(out.size.width, used(row))
            y += height
            out.size.height = y
            y += spacing
            row = []
        }

        for sub in subviews {
            var size: CGSize = sub.sizeThatFits(.unspecified)
            if size.width > room {
                size = sub.sizeThatFits(ProposedViewSize(width: room, height: nil))
            }
            if !row.isEmpty && used(row) + spacing + size.width > room + 0.5 {
                close()
            }
            row.append(size)
        }
        close()
        return out
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        return lay(subviews, proposal.width ?? CGFloat.infinity).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let lines: Lines = lay(subviews, bounds.width)
        for i in subviews.indices {
            let f: CGRect = lines.frames[i]
            subviews[i].place(at: CGPoint(x: bounds.minX + f.minX, y: bounds.minY + f.minY), anchor: .topLeading,
                              proposal: ProposedViewSize(f.size))
        }
    }
}

/// A button high enough for a finger on touch devices.
struct PalletButton: View {
    enum Look {
        case main
        case plain
        case danger
    }

    let title: String
    let symbol: String?
    let look: Look
    let iconOnly: Bool
    let action: () -> Void

    init(_ title: String, _ symbol: String? = nil, _ look: Look = .plain, iconOnly: Bool = false, _ action: @escaping () -> Void) {
        self.title = title
        self.symbol = symbol
        self.look = look
        self.iconOnly = iconOnly
        self.action = action
    }

    var body: some View {
        if look == .main {
            button.buttonStyle(.borderedProminent)
        } else {
            button.buttonStyle(.bordered)
        }
    }

    private var button: some View {
        Button(role: look == .danger ? .destructive : nil, action: action) {
            words.frame(minHeight: PalletButton.line)
        }
        .help(title)
    }

    @ViewBuilder private var words: some View {
        if let s = symbol {
            if iconOnly {
                Image(systemName: s)
                    .accessibilityLabel(title)
            } else {
                Label(title, systemImage: s)
            }
        } else {
            Text(title)
        }
    }

    /// With the margins of the bordered style this makes 44 points on touch devices.
    private static var line: CGFloat {
        #if os(iOS)
        return 30
        #else
        return 18
        #endif
    }
}

/// A box to tick at the start of a row.
struct PalletCheck: View {
    let name: String
    let on: Bool
    let toggle: () -> Void

    var body: some View {
        Button(action: toggle) {
            Image(systemName: on ? "checkmark.square.fill" : "square")
                .font(.title3)
                .foregroundStyle(on ? Color.accentColor : Color.secondary)
                .frame(minWidth: PalletCheck.side, minHeight: PalletCheck.side)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(name)
        .accessibilityValue(on ? "Ticked" : "Not ticked")
    }

    private static var side: CGFloat {
        #if os(iOS)
        return 44
        #else
        return 26
        #endif
    }
}

/// One of several choices, as a menu.
struct PalletChoice: View {
    let name: String
    let options: [PalletsLogic.Option]
    let value: String
    let pick: (String) -> Void

    var body: some View {
        Picker(name, selection: Binding<String>(get: { value }, set: { pick($0) })) {
            ForEach(options, id: \.value) { o in
                Text(o.label).tag(o.value)
            }
        }
        .pickerStyle(.menu)
        .labelsHidden()
        #if os(iOS)
        .frame(minHeight: 44)
        #endif
        .accessibilityLabel(name)
    }
}

/// The pills of the logic, in lines.
struct PalletPills: View {
    let pills: [PalletsLogic.PillText]

    init(_ pills: JList<PalletsLogic.PillText>) {
        self.pills = pills.a
    }

    var body: some View {
        PalletFlow(spacing: 6) {
            ForEach(Array(pills.enumerated()), id: \.offset) { item in
                Pill(item.element.text, item.element.tone)
            }
        }
    }
}

/// A length or a weight in the user's units. What is typed is checked and stored when the field is left.
struct PalletNumberField: View {
    @EnvironmentObject private var app: AppModel
    @State private var problem: String? = nil

    let field: TruckLogic.NumberField
    let value: Double?
    let hint: String?
    let change: (Double?) -> Void

    init(_ field: TruckLogic.NumberField, _ value: Double?, hint: String? = nil, _ change: @escaping (Double?) -> Void) {
        self.field = field
        self.value = value
        self.hint = hint
        self.change = change
    }

    var body: some View {
        let stored: String = calm("") { try TruckLogic.numberText(value, field.quantity, app.lengthUnit, app.weightUnit) }
        Labeled(field.label + " (" + TruckLogic.unitText(field.quantity, app.lengthUnit, app.weightUnit) + ")", hint: hint, problem: problem) {
            CommitField(field.label, stored, decimal: true) { raw in take(raw) }
        }
        .onChange(of: stored) { _ in problem = nil }
    }

    private func take(_ raw: String) {
        guard let typed = calmly({ try TruckLogic.typed(field, raw, value, app.lengthUnit, app.weightUnit) }) else {
            return
        }
        // the field goes back to what is stored, so the message names what was refused
        problem = typed.problem.map { "“" + raw + "”: " + $0 }
        if typed.changed {
            change(typed.value)
        }
    }
}

/// The backend's refusal to work out the pallet figures. It takes no room while there is none.
struct PalletErrorNote: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        if WhError.shown(app.state.whError) {
            Callout(WhError.TONE, WhError.TITLE, [app.state.whError ?? ""])
        }
    }
}

/// The operational note every pallet screen carries.
struct PalletSafetyNote: View {
    var body: some View {
        Text(PalletsLogic.SAFETY_NOTE)
            .font(.caption)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

extension View {
    /// A keyboard for numbers that still has a return key.
    @ViewBuilder func palletNumberKeys() -> some View {
        #if os(iOS)
        self.keyboardType(.numbersAndPunctuation)
        #else
        self
        #endif
    }

    /// For labels, which are neither words nor sentences.
    @ViewBuilder func palletLabelKeys() -> some View {
        #if os(iOS)
        self.textInputAutocapitalization(.never)
            .autocorrectionDisabled()
        #else
        self.autocorrectionDisabled()
        #endif
    }
}
