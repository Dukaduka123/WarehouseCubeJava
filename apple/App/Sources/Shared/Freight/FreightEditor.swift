import SwiftUI
import WarehouseCubeKit

/// Every field of one freight line in a form, with what the checks say to it.
struct FreightEditor: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var refusals: FreightRefusals
    let lineId: String
    /// Leave the form: the line was removed.
    let leave: () -> Void

    init(refusals: FreightRefusals, lineId: String, leave: @escaping () -> Void) {
        self.refusals = refusals
        self.lineId = lineId
        self.leave = leave
    }

    /// The fields in groups; what is in none of them comes last, so that none is ever missing.
    private static let groups: [(String, [String])] = [
        ("Freight", ["sku", "name", "freight_type", "category"]),
        ("Quantity, size and weight", ["quantity", "length_cm", "width_cm", "height_cm", "weight_kg"]),
        ("Handling", ["rotation", "stackable", "floor_only", "fragile", "max_stack", "max_load_kg"]),
        ("Delivery", ["priority", "delivery_stop", "destination", "order_number"])
    ]

    private static let others: [String] = {
        let known = Set<String>(groups.flatMap { $0.1 })
        return FreightColumns.COLUMNS.a.map { $0.key }.filter { !known.contains($0) }
    }()

    var body: some View {
        let lines: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(app.state.project, "lines") }
        if let doc = Docs.byKey(lines, "id", lineId) {
            let problems: JList<PyDict>? = FreightRows.byLine(app.state.lineProblems).get(lineId)
            form(FreightLine(id: lineId, lineId: lineId, doc: doc, problems: problems))
                .navigationTitle(FreightNaming.title(lines, doc))
        } else {
            EmptyNote("shippingbox", "This record is not in the freight list any more.")
        }
    }

    private func form(_ line: FreightLine) -> some View {
        Form {
            Group {
            if !line.state.isEmpty {
                Section {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        FreightStateSign(line: line)
                        Text(FreightRows.messages(line.problems))
                            .font(.sm)
                    }
                }
            }
            #if os(iOS)
            Section {
                ScanButton(lineId: lineId, title: scanTitle(line))
            } footer: {
                Text("Fills length, width and height of this record.")
            }
            #endif
            ForEach(Array(FreightEditor.groups.enumerated()), id: \.offset) { item in
                Section(item.element.0) {
                    fields(line, item.element.1)
                }
            }
            if !FreightEditor.others.isEmpty {
                Section("More") {
                    fields(line, FreightEditor.others)
                }
            }
            Section {
                Button(role: .destructive) {
                    leave()
                    app.store.removeLines(JSet<String>.of(lineId))
                } label: {
                    Label("Remove this record", systemImage: "trash")
                }
            }
            }
            .listRowBackground(Color.card)
        }
        .formStyle(.grouped)
        .listGround()
    }

    private func scanTitle(_ line: FreightLine) -> String {
        let lines: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(app.state.project, "lines") }
        return FreightNaming.title(lines, line.doc)
    }

    private func fields(_ line: FreightLine, _ keys: [String]) -> some View {
        ForEach(keys, id: \.self) { key in
            if let col = FreightColumns.column(key) {
                FreightEditorField(refusals: refusals, line: line, col: col)
            }
        }
    }
}

private struct FreightEditorField: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var refusals: FreightRefusals
    let line: FreightLine
    let col: FreightColumns.Column

    var body: some View {
        switch col.kind {
        case .BOOL:
            Toggle(isOn: flag) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(col.label)
                    if let words = col.title {
                        Text(words).font(.xs).foregroundStyle(Color.faded)
                    }
                    problem
                }
            }
        case .TYPE:
            select(FreightOption.types(app.state.boot))
        case .ROTATION:
            select(FreightOption.rotations)
        default:
            Labeled(FreightColumns.headerText(col, app.lengthUnit, app.weightUnit), hint: hint, problem: wrong) {
                FreightCell(refusals: refusals, line: line, col: col, first: false, bordered: true)
            }
        }
    }

    private func select(_ options: [FreightOption]) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(col.label).accessibilityHidden(true)
                Spacer(minLength: 12)
                FreightSelect(line: line, col: col, options: options)
                    .fixedSize()
            }
            problem
        }
    }

    private var flag: Binding<Bool> {
        Binding(get: { FreightLogic.isTrue(line.doc.get(col.key)) }, set: { on in
            FreightChange.store(app.store, line.lineId, Docs.of(col.key, on))
        })
    }

    /// What the checks or the field itself say; an error in red, the rest as a hint.
    private var words: String? {
        return FreightLogic.cellHint(refusals.text(line.lineId, col.key) != nil, col, line.problem(col))
    }

    private var invalid: Bool {
        return FreightLogic.cellInvalid(refusals.text(line.lineId, col.key) != nil, line.problem(col))
    }

    private var wrong: String? {
        return invalid ? words : nil
    }

    private var hint: String? {
        return invalid ? nil : words ?? col.title
    }

    @ViewBuilder private var problem: some View {
        if let w = words {
            Text(w)
                .font(.xs)
                .foregroundStyle(invalid ? Tone.DANGER.color : Color.faded)
        }
    }
}
