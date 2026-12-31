import SwiftUI
import WarehouseCubeKit

/// What was typed into cells of the freight list and refused. It stays in its cell, marked, until it
/// is corrected, also when the cell is not on the screen for a while.
final class FreightRefusals: ObservableObject {
    @Published private var texts: [String: String] = [:]

    func text(_ lineId: String, _ key: String) -> String? {
        return texts[lineId + "|" + key]
    }

    func keep(_ lineId: String, _ key: String, _ text: String?) {
        let at: String = lineId + "|" + key
        if texts[at] != text {
            texts[at] = text
        }
    }

    func clear() {
        texts = [:]
    }
}

/// One freight line and what the checks say to it.
struct FreightLine: Identifiable {
    /// The row's place, for a list in which an identifier might come twice.
    let id: String
    let lineId: String
    let doc: PyDict
    let problems: JList<PyDict>?

    func problem(_ col: FreightColumns.Column) -> PyDict? {
        return FreightRows.fieldProblem(problems, col.key)
    }

    var state: String {
        return FreightLogic.rowState(problems)
    }
}

/// The value of one column of one line, typed in. It is stored on leaving the field or with return;
/// what is no value of the column stays there, marked. (Java: `FreightDialog.EditCell`.)
struct FreightCell: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var refusals: FreightRefusals
    let line: FreightLine
    let col: FreightColumns.Column
    /// Take the keyboard as soon as it is there.
    let first: Bool
    let bordered: Bool

    @State private var text = ""
    @State private var sent: String?
    @State private var ready = false
    @FocusState private var focused: Bool

    init(refusals: FreightRefusals, line: FreightLine, col: FreightColumns.Column, first: Bool, bordered: Bool) {
        self.refusals = refusals
        self.line = line
        self.col = col
        self.first = first
        self.bordered = bordered
    }

    private var stored: String {
        return calm("") { try FreightColumns.show(line.doc, col, app.lengthUnit, app.weightUnit) }
    }

    var body: some View {
        let refused: Bool = refusals.text(line.lineId, col.key) != nil
        let hint: String? = FreightLogic.cellHint(refused, col, line.problem(col))
        field
            .focused($focused)
            .freightKeyboard(col.numeric())
            .multilineTextAlignment(col.numeric() ? .trailing : .leading)
            .monospacedDigit()
            .overlay {
                if FreightLogic.cellInvalid(refused, line.problem(col)) {
                    RoundedRectangle(cornerRadius: 5)
                        .stroke(Tone.DANGER.color, lineWidth: 1.5)
                        .allowsHitTesting(false)
                }
            }
            .onAppear(perform: arrive)
            .onDisappear(perform: commit)
            .onChange(of: stored) { now in
                sent = nil
                refusals.keep(line.lineId, col.key, nil)   // a new value, from a scan for instance, wins
                text = now
            }
            .onChange(of: focused) { now in
                if !now {
                    commit()
                }
            }
            .onSubmit(commit)
            .help(hint ?? "")
            .accessibilityLabel(FreightColumns.headerText(col, app.lengthUnit, app.weightUnit))
            .accessibilityHint(hint ?? "")
    }

    @ViewBuilder private var field: some View {
        if bordered {
            TextField(col.placeholder ?? "", text: $text).textFieldStyle(.roundedBorder)
        } else {
            TextField(col.placeholder ?? "", text: $text)
                .textFieldStyle(.plain)
                .padding(.horizontal, 4)
                .padding(.vertical, 4)
                .background(Color.accentColor.opacity(0.08), in: RoundedRectangle(cornerRadius: 5))
        }
    }

    private func arrive() {
        text = refusals.text(line.lineId, col.key) ?? stored
        ready = true
        if first {
            DispatchQueue.main.async { focused = true }
        }
    }

    private func commit() {
        if !ready || text == sent {
            return
        }
        let was: Bool = refusals.text(line.lineId, col.key) != nil
        let typed: String = text
        guard let result = calmly({ try FreightLogic.leaveCell(col, typed, stored, was, app.lengthUnit, app.weightUnit) }) else {
            return
        }
        sent = nil
        refusals.keep(line.lineId, col.key, result.refused ? result.text : nil)
        if text != result.text {
            text = result.text
        }
        if let patch = result.patch {
            sent = result.text
            FreightChange.store(app.store, line.lineId, patch)
        }
    }
}

enum FreightChange {
    /// Store a change of a line, when the line is still there.
    static func store(_ store: Store, _ lineId: String, _ patch: PyDict) {
        let lines: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(store.get().project, "lines") }
        if Docs.byKey(lines, "id", lineId) != nil {
            store.updateLine(lineId, patch)
        }
    }
}

/// A yes or no of a line.
struct FreightFlag: View {
    @EnvironmentObject private var app: AppModel
    let line: FreightLine
    let col: FreightColumns.Column

    init(line: FreightLine, col: FreightColumns.Column) {
        self.line = line
        self.col = col
    }

    var body: some View {
        let on: Bool = FreightLogic.isTrue(line.doc.get(col.key))
        FreightCheck(on: on, label: col.label) {
            FreightChange.store(app.store, line.lineId, Docs.of(col.key, !on))
        }
        .help(line.problem(col).flatMap { Docs.str($0, "message") } ?? col.title ?? "")
    }
}

/// The type or the rotation of a line.
struct FreightSelect: View {
    @EnvironmentObject private var app: AppModel
    let line: FreightLine
    let col: FreightColumns.Column
    let options: [FreightOption]

    init(line: FreightLine, col: FreightColumns.Column, options: [FreightOption]) {
        self.line = line
        self.col = col
        self.options = options
    }

    private var chosen: String {
        let keys = JList<String>()
        for o in options {
            keys.add(o.key)
        }
        return calm("") { try FreightLogic.selected(line.doc.get(col.key), keys) }
    }

    var body: some View {
        let now: String = chosen
        let label: String = options.first { $0.key == now }?.label ?? now
        Menu {
            ForEach(options) { o in
                Button {
                    choose(o.key)
                } label: {
                    if o.key == now {
                        Label(o.label, systemImage: "checkmark")
                    } else {
                        Text(o.label)
                    }
                }
            }
        } label: {
            HStack(spacing: 4) {
                Text(label).lineLimit(1)
                Image(systemName: "chevron.up.chevron.down")
                    .imageScale(.small)
                    .foregroundStyle(.secondary)
            }
            .frame(minHeight: FreightMetrics.touch, alignment: .leading)
            .contentShape(Rectangle())
        }
        .foregroundStyle(.primary)
        .accessibilityLabel(col.label)
        .accessibilityValue(label)
    }

    private func choose(_ key: String) {
        if let patch = calmly({ try FreightLogic.selectPatch(line.doc, col, key) }) {
            FreightChange.store(app.store, line.lineId, patch)
        }
    }
}

/// The sign of a line that is not in order; it says in words what is wrong.
struct FreightStateSign: View {
    let line: FreightLine

    var body: some View {
        let state: String = line.state
        if !state.isEmpty {
            let tone: Tone = state == "error" ? .DANGER : .WARNING
            Image(systemName: tone.symbol)
                .foregroundStyle(tone.color)
                .help(FreightRows.messages(line.problems))
                .accessibilityLabel(FreightLogic.rowStateText(state))
                .accessibilityHint(FreightRows.messages(line.problems))
        }
    }
}
