import SwiftUI
import WarehouseCubeKit

// The rows of the file that is imported: a table where there is room, cards where there is not.

/// The preview as a table under a fixed header, scrolling sideways when the columns do not fit.
struct ImportTable: View {
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts

    var body: some View {
        GeometryReader { room in
            let widths = ImportWidths(facts.columns, room.size.width)
            ScrollView(.horizontal) {
                VStack(alignment: .leading, spacing: 0) {
                    ImportTableHead(facts: facts, widths: widths)
                    Divider()
                    if wizard.rows.isEmpty {
                        Text(facts.emptyText)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .padding(24)
                        Spacer(minLength: 0)
                    } else {
                        rows(widths)
                    }
                }
                .frame(width: widths.total, alignment: .leading)
            }
        }
        .background(Color.card, in: RoundedRectangle(cornerRadius: 12))
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private func rows(_ widths: ImportWidths) -> some View {
        ScrollView(.vertical) {
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(wizard.rows) { row in
                    ImportTableRow(wizard: wizard, columns: facts.columns, widths: widths, row: row)
                }
            }
        }
    }
}

/// The widths of the columns: names and what to check get more of the room that is left.
struct ImportWidths {
    static let gap: CGFloat = 8
    static let edge: CGFloat = 10

    let number: CGFloat = 48
    let status: CGFloat = 84
    let columns: [CGFloat]
    let notes: CGFloat
    let total: CGFloat

    init(_ fields: [PyDict], _ room: CGFloat) {
        let wide: [Bool] = fields.map { f in
            let key: String = Docs.str(f, "key", "")
            return key == "name" || key == "description"
        }
        let least: [CGFloat] = wide.map { $0 ? 130 : 84 }
        let gaps: CGFloat = ImportWidths.gap * CGFloat(fields.count + 2) + 2 * ImportWidths.edge
        var used: CGFloat = 48 + 84 + 220 + gaps
        for w in least {
            used += w
        }
        let left: CGFloat = Swift.max(0, room - used)
        var shares: CGFloat = 2.2
        for w in wide {
            shares += w ? 1.6 : 1
        }
        let one: CGFloat = left / shares
        var out: [CGFloat] = []
        for i in 0..<least.count {
            out.append(least[i] + one * (wide[i] ? 1.6 : 1))
        }
        columns = out
        notes = 220 + one * 2.2
        total = used + left
    }
}

private struct ImportTableHead: View {
    let facts: ImportFacts
    let widths: ImportWidths

    var body: some View {
        HStack(spacing: ImportWidths.gap) {
            Text("Row").frame(width: widths.number, alignment: .leading)
            Text("Status").frame(width: widths.status, alignment: .leading)
            ForEach(Array(facts.columns.enumerated()), id: \.offset) { item in
                Text(facts.columnHead(item.element))
                    .frame(width: widths.columns[item.offset], alignment: .leading)
                    .help(calm("") { try FreightLogic.columnOf(facts.preview, item.element) })
            }
            Text("What to check").frame(width: widths.notes, alignment: .leading)
        }
        .font(.caption.weight(.medium))
        .foregroundStyle(.secondary)
        .lineLimit(1)
        .padding(.horizontal, ImportWidths.edge)
        .frame(height: 32)
    }
}

private struct ImportTableRow: View {
    @ObservedObject var wizard: ImportWizard
    let columns: [PyDict]
    let widths: ImportWidths
    let row: ImportRow

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: ImportWidths.gap) {
                Text(String(row.number))
                    .foregroundStyle(.secondary)
                    .frame(width: widths.number, alignment: .leading)
                ImportStatus(status: row.status)
                    .frame(width: widths.status, alignment: .leading)
                ForEach(Array(columns.enumerated()), id: \.offset) { item in
                    ImportCell(wizard: wizard, column: item.element, row: row)
                        .frame(width: item.offset < widths.columns.count ? widths.columns[item.offset] : 84, alignment: .leading)
                }
                Text(notes)
                    .lineLimit(2)
                    .help(notes)
                    .frame(width: widths.notes, alignment: .leading)
            }
            .font(.caption)
            .monospacedDigit()
            .padding(.horizontal, ImportWidths.edge)
            .frame(minHeight: FreightMetrics.tableRow)
            .background(row.status == "error" ? Tone.DANGER.color.opacity(0.07) : Color.clear)
            Divider()
        }
    }

    private var notes: String {
        return calm(JList<String>()) { try ImportModel.notes(row.doc) }.a.joined(separator: " ")
    }
}

/// The state of a row in a word, with its sign.
private struct ImportStatus: View {
    let status: String

    var body: some View {
        let tone: Tone = FreightLogic.rowTone(status)
        HStack(spacing: 4) {
            Image(systemName: tone.symbol)
                .foregroundStyle(tone.color)
                .accessibilityHidden(true)
            Text(ImportModel.statusWord(status))
        }
        .font(.caption)
        .lineLimit(1)
    }
}

/// What the file has in a cell; a cell with an error is a field to correct it in.
private struct ImportCell: View {
    @ObservedObject var wizard: ImportWizard
    let column: PyDict
    let row: ImportRow

    var body: some View {
        let key: String = Docs.str(column, "key", "")
        if let error = calmly({ try ImportModel.errorOf(row.doc, key) }) {
            ImportFix(value: calm("") { try FreightLogic.fixValue(row.doc, key, error) },
                      label: FreightLogic.fixLabel(column, row.doc),
                      message: Docs.str(error, "message", ""),
                      busy: wizard.committing) { text in
                wizard.correct(row.number, key, text)
            }
            .id(String(row.number) + "|" + key)
        } else {
            let text: String = calm("") { try ImportModel.raw(row.doc, key) }
            Text(text)
                .lineLimit(1)
                .help(text)
        }
    }
}

/// A cell with an error: typed into, and sent as a correction on leaving it or with return.
/// (Java: `ImportDialog.FixCell`.)
private struct ImportFix: View {
    let value: String
    let label: String
    let message: String
    let busy: Bool
    let send: (String) -> Void

    @State private var text = ""
    @State private var sent: String?
    @FocusState private var focused: Bool

    var body: some View {
        TextField(label, text: $text, prompt: Text("–"))
            .labelsHidden()
            .focused($focused)
            .textFieldStyle(.roundedBorder)
            .autocorrectionDisabled()
            .overlay {
                RoundedRectangle(cornerRadius: 5)
                    .stroke(Tone.DANGER.color, lineWidth: 1.5)
                    .allowsHitTesting(false)
            }
            .disabled(busy)
            .onAppear { text = value }
            .onChange(of: value) { now in
                sent = nil
                text = now
            }
            .onChange(of: focused) { now in
                if !now {
                    commit()
                }
            }
            .onSubmit(commit)
            .help(message)
            .accessibilityLabel(label)
            .accessibilityHint(message)
    }

    private func commit() {
        if FreightLogic.sendsFix(text, value, sent) {
            sent = text
            send(text)
        }
    }
}

/// A row of the file where there is no room for a table.
struct ImportCard: View {
    @ObservedObject var wizard: ImportWizard
    let columns: [PyDict]
    let row: ImportRow

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Row " + String(row.number)).font(.subheadline.weight(.semibold))
                Spacer(minLength: 8)
                ImportStatus(status: row.status)
            }
            if !good.isEmpty {
                Text(good)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            ForEach(Array(wrong.enumerated()), id: \.offset) { item in
                Labeled(Docs.str(item.element, "label", "")) {
                    ImportCell(wizard: wizard, column: item.element, row: row)
                }
            }
            ForEach(Array(notes.enumerated()), id: \.offset) { item in
                Text(item.element)
                    .font(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color.card, in: RoundedRectangle(cornerRadius: 10))
    }

    private func hasError(_ column: PyDict) -> Bool {
        return calmly { try ImportModel.errorOf(row.doc, Docs.str(column, "key", "")) } != nil
    }

    private var wrong: [PyDict] {
        return columns.filter { hasError($0) }
    }

    /// The cells that are in order, in one text: "SKU A-1 · Length 40".
    private var good: String {
        var out: [String] = []
        for c in columns where !hasError(c) {
            let text: String = calm("") { try ImportModel.raw(row.doc, Docs.str(c, "key", "")) }
            if !text.isEmpty {
                out.append(Docs.str(c, "label", "") + " " + text)
            }
        }
        return out.joined(separator: " · ")
    }

    private var notes: [String] {
        return calm(JList<String>()) { try ImportModel.notes(row.doc) }.a
    }
}
