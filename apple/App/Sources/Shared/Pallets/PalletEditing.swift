import SwiftUI
import WarehouseCubeKit

// The parts of one pallet that are filled in: measurements, contents, an exception.

private let LENGTH = TruckLogic.NumberField("length_cm", "Measured length", .LENGTH, false, nil, false, nil, false, false)
private let WIDTH = TruckLogic.NumberField("width_cm", "Measured width", .LENGTH, false, nil, false, nil, false, false)
private let HEIGHT = TruckLogic.NumberField("height_cm", "Measured height (with pallet)", .LENGTH, false, nil, false, nil, false, false)
private let GROSS = TruckLogic.NumberField("gross_kg", "Weighed gross weight", .WEIGHT, false, nil, false, nil, false, false)
private let TOP_LOAD = TruckLogic.NumberField("max_top_load_kg", "Can carry on top", .WEIGHT, false, 0.0, false, nil, false, false)

private let STACKING: [PalletsLogic.Option] = [
    PalletsLogic.Option("auto", "By its contents"), PalletsLogic.Option("no", "Nothing on top")
]

/// Measurements that were typed and not yet answered for. A patch holds the whole measurement, so one that
/// is made while another is on its way has to carry that one too, or it would undo it.
final class PalletMeasureWaiting {
    struct Entry {
        let label: String
        let key: String
        let value: Double?
        let number: Int
    }

    private var entries: [Entry] = []
    private var last = 0

    func add(_ label: String, _ key: String, _ value: Double?) -> Int {
        last += 1
        entries.append(Entry(label: label, key: key, value: value, number: last))
        return last
    }

    func remove(_ number: Int) {
        entries.removeAll { $0.number == number }
    }

    func of(_ label: String) -> [Entry] {
        return entries.filter { $0.label == label }
    }
}

/// What was measured and weighed, and whether something may stand on the pallet.
struct PalletMeasure: View {
    @EnvironmentObject private var app: AppModel
    @State private var open: Bool
    @State private var waiting = PalletMeasureWaiting()

    let label: String
    let view: PyDict
    let pallet: PyDict

    init(label: String, view: PyDict, pallet: PyDict) {
        self.label = label
        self.view = view
        self.pallet = pallet
        _open = State(initialValue: PalletsModel.measureOpen(view))
    }

    var body: some View {
        Card {
            // outside the part that folds, so that it is always at hand
            #if os(iOS)
            ScanButton(palletLabel: label)
            #endif
            DisclosureGroup(isExpanded: $open) {
                fields
                    .padding(.top, 10)
            } label: {
                Text("Measured size, weight and stacking")
                    .font(.heading)
            }
        }
        .onChange(of: PalletsModel.measureOpen(view)) { now in open = now }
    }

    private var fields: some View {
        TileGrid(150) {
            measured(LENGTH)
            measured(WIDTH)
            measured(HEIGHT)
            measured(GROSS)
            PalletNumberField(TOP_LOAD, Docs.num(pallet, TOP_LOAD.key), hint: "Enter it to allow a verified double stack") { v in
                patch { try PalletsLogic.maxTopLoadPatch(v) }
            }
            stacking
        }
    }

    private func measured(_ field: TruckLogic.NumberField) -> some View {
        let value: Double? = calmly { try Docs.num(PalletsLogic.measured(pallet), field.key) }
        return PalletNumberField(field, value) { v in
            measure(field.key, v)
        }
    }

    private func measure(_ key: String, _ value: Double?) {
        let number: Int = waiting.add(label, key, value)
        let mine: [PalletMeasureWaiting.Entry] = waiting.of(label)
        let held: PalletMeasureWaiting = waiting
        let action: PyDict? = calmly {
            var m: PyDict = try PalletsLogic.measured(pallet)
            for e in mine {
                m = Docs.with(m, e.key, e.value)
            }
            return try PalletsLogic.patchAction(label, PalletsLogic.measuredPatch(Docs.with(pallet, "measured", m), key, value))
        }
        guard let made: PyDict = action else {
            held.remove(number)
            return
        }
        app.palletAct(true, { made }, { _ in held.remove(number) })
    }

    private var stacking: some View {
        let mayTop = Binding<Bool>(get: { Vals.truthy(pallet, "may_top") }, set: { on in
            patch { try PalletsLogic.mayTopPatch(on) }
        })
        return Labeled("Stacking") {
            PalletChoice(name: "May a pallet stand on it", options: STACKING, value: PalletsLogic.stackingChoice(pallet)) { choice in
                patch { try PalletsLogic.stackablePatch(choice) }
            }
            Toggle("May stand on another pallet", isOn: mayTop)
                .font(.sm)
        }
    }

    private func patch(_ make: () throws -> PyDict) {
        app.palletAct(true, { try PalletsLogic.patchAction(label, make()) })
    }
}

// ---------------------------------------------------------------------- the contents

/// What is on the pallet. Boxes are moved to another pallet or taken off it; `PalletAdd` puts others on it.
struct PalletContents: View {
    @EnvironmentObject private var app: AppModel
    /// The freight line whose boxes are being moved.
    @State private var moving: String? = nil

    let label: String
    let view: PyDict

    var body: some View {
        let rows: [PyDict] = calm([]) { try Docs.maps(view, "contents").a }
        let locked: Bool = PalletsLogic.locked(view)
        Card("Contents") {
            if rows.isEmpty {
                Text(PalletsLogic.NO_CONTENTS)
                    .font(.sm)
                    .foregroundStyle(Color.faded)
            }
            ForEach(Array(rows.enumerated()), id: \.offset) { item in
                row(item.element, locked)
                Divider()
            }
        }
    }

    @ViewBuilder private func row(_ c: PyDict, _ locked: Bool) -> some View {
        let line: String = calm("") { try Vals.str(c, "line_id") }
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                PalletContentWords(content: c, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit)
                if !locked && moving != line {
                    PalletButton("Move…") { moving = line }
                        .fixedSize()
                }
            }
            if !locked && moving == line {
                PalletMove(label: label, line: line, count: calm("") { try Vals.text(c.get("count")) }) { moving = nil }
                    .id(line)
            }
        }
    }
}

/// One freight line on the pallet: SKU, name, order, number, size and weight of its boxes.
struct PalletContentWords: View {
    let content: PyDict
    let lengthUnit: String
    let weightUnit: String

    var body: some View {
        let sku: String = calm("") { try Vals.str(content, "sku") }
        let name: String = calm("") { try Vals.str(content, "name") }
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline) {
                Text(sku.isEmpty ? "–" : sku)
                    .font(.smMedium)
                Spacer(minLength: 8)
                Text(boxes)
                    .font(.sm)
                    .monospacedDigit()
            }
            if !name.isEmpty {
                Text(name)
                    .lineLimit(2)
            }
            Text("Order " + calm("–") { try PalletsModel.orderCell(content) })
            Text(size)
        }
        .font(.xs)
        .foregroundStyle(Color.faded)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private var boxes: String {
        let count: Double = Docs.num(content, "count", 0.0)
        return Format.plural(count, "box", "boxes")
    }

    private var size: String {
        let dims: String = calm("–") { try PalletsModel.sizeCell(content, lengthUnit) }
        let weight: String = calm("–") { try PalletsLogic.boxWeightCell(content, weightUnit) }
        return dims + " · box weight " + weight
    }
}

/// How many boxes of a line to move, and where to.
struct PalletMove: View {
    @EnvironmentObject private var app: AppModel
    @State private var typed: String
    @State private var target = ""

    let label: String
    let line: String
    let close: () -> Void

    init(label: String, line: String, count: String, _ close: @escaping () -> Void) {
        self.label = label
        self.line = line
        self.close = close
        _typed = State(initialValue: count)
    }

    var body: some View {
        let others: JList<String> = calm(JList<String>()) { try PalletsModel.others(Docs.list(app.state.wh, "views"), label) }
        // the pallet chosen may be gone meanwhile: then the boxes only come off this one
        let to: String = target.isEmpty || others.contains(target) ? target : ""
        PalletFlow {
            TextField("Boxes to move", text: $typed)
                .textFieldStyle(ThemeField())
                .palletNumberKeys()
                .frame(width: 80)
                .onSubmit { move(to) }
                .accessibilityLabel("Boxes to move")
            PalletChoice(name: "Move to", options: PalletsLogic.moveOptions(others).a, value: to) { target = $0 }
            PalletButton("Move", nil, .main) { move(to) }
                .disabled(calmly { try Vals.boxCount(typed) } == nil)
            PalletButton("Cancel") { close() }
        }
    }

    private func move(_ to: String) {
        app.palletAct(false, { try PalletsLogic.moveAction(label, to, line, typed) }) { done in
            if done {
                close()
            }
        }
    }
}

// ---------------------------------------------------------------------- an exception

/// Reporting that something is wrong with the pallet.
struct PalletReport: View {
    @EnvironmentObject private var app: AppModel
    /// The reason chosen; nil while nothing is being reported.
    @State private var reason: String? = nil

    let label: String

    var body: some View {
        if let now = reason {
            Card("Report an exception") {
                PalletChoice(name: "Reason", options: calm([]) { try PalletsLogic.reasonOptions(app.state.boot).a }, value: now) { reason = $0 }
                PalletFlow {
                    PalletButton("Mark", "exclamationmark.triangle", .danger) { mark(now) }
                    PalletButton("Cancel") { reason = nil }
                }
            }
        } else {
            PalletButton("Report an exception…", "exclamationmark.triangle") { reason = PalletsLogic.FIRST_REASON }
        }
    }

    private func mark(_ why: String) {
        app.palletAct(false, { try PalletsLogic.exceptionAction(label, why) }) { _ in
            reason = nil
        }
    }
}
