import SwiftUI
import WarehouseCubeKit

/// The freight list as a table: every column, scrolling sideways under a fixed header. The cells of
/// one row at a time are fields; a click or tap into another row makes that one the row being edited.
struct FreightTable: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var refusals: FreightRefusals
    let rows: [FreightLine]
    let empty: String
    let sort: FreightRows.Sort?
    @Binding var editing: FreightEditing?
    let toggleSort: (String) -> Void
    let open: (String) -> Void

    init(refusals: FreightRefusals, rows: [FreightLine], empty: String, sort: FreightRows.Sort?, editing: Binding<FreightEditing?>,
         toggleSort: @escaping (String) -> Void, open: @escaping (String) -> Void) {
        self.refusals = refusals
        self.rows = rows
        self.empty = empty
        self.sort = sort
        self._editing = editing
        self.toggleSort = toggleSort
        self.open = open
    }

    var body: some View {
        GeometryReader { room in
            ScrollView(.horizontal) {
                VStack(alignment: .leading, spacing: 0) {
                    FreightTableHead(sort: sort, toggleSort: toggleSort)
                    Divider()
                    if rows.isEmpty {
                        Text(empty)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .frame(width: Swift.max(200, room.size.width - 40), height: 120)
                        Spacer(minLength: 0)
                    } else {
                        lines
                    }
                }
                .frame(width: Swift.max(FreightTableSizes.total, room.size.width), alignment: .leading)
            }
        }
        .background(Color.card)
    }

    private var lines: some View {
        let types: [FreightOption] = FreightOption.types(app.state.boot)
        return ScrollViewReader { proxy in
            ScrollView(.vertical) {
                LazyVStack(alignment: .leading, spacing: 0) {
                    ForEach(rows) { row in
                        FreightTableRow(refusals: refusals, line: row, types: types,
                                        lengthUnit: app.lengthUnit, weightUnit: app.weightUnit,
                                        field: editing?.rowId == row.id ? editing?.key : nil,
                                        edit: { key in editing = FreightEditing(rowId: row.id, key: key, reveal: false) },
                                        open: { open(row.lineId) })
                            .id(row.id)
                    }
                }
            }
            .onAppear { reveal(proxy) }
            .onChange(of: editing) { _ in reveal(proxy) }
        }
    }

    /// Bring a new row on the screen.
    private func reveal(_ proxy: ScrollViewProxy) {
        guard let to = editing, to.reveal else {
            return
        }
        DispatchQueue.main.async {
            proxy.scrollTo(to.rowId)
        }
    }
}

/// The row whose cells are fields, and the column that takes the keyboard.
struct FreightEditing: Equatable {
    let rowId: String
    let key: String
    /// Scroll to it: it was added just now.
    let reveal: Bool
}

enum FreightTableSizes {
    #if os(iOS)
    static let scale: CGFloat = 1.2
    static let button: CGFloat = 44
    #else
    static let scale: CGFloat = 1
    static let button: CGFloat = 30
    #endif
    static let gap: CGFloat = 6
    static let edge: CGFloat = 8

    static func width(_ col: FreightColumns.Column) -> CGFloat {
        return CGFloat(col.width) * scale
    }

    static let total: CGFloat = {
        let columns: [FreightColumns.Column] = FreightColumns.COLUMNS.a
        var sum: CGFloat = CGFloat(FreightColumns.STATUS_WIDTH) + 2 * button + 2 * edge
        for c in columns {
            sum += width(c)
        }
        return sum + gap * CGFloat(columns.count + 2)
    }()
}

private struct FreightTableHead: View {
    @EnvironmentObject private var app: AppModel
    let sort: FreightRows.Sort?
    let toggleSort: (String) -> Void

    var body: some View {
        HStack(spacing: FreightTableSizes.gap) {
            Color.clear.frame(width: CGFloat(FreightColumns.STATUS_WIDTH), height: 1)
            ForEach(FreightColumns.COLUMNS.a, id: \.key) { col in
                head(col)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, FreightTableSizes.edge)
        .background(Color.secondary.opacity(0.08))
    }

    private func head(_ col: FreightColumns.Column) -> some View {
        let right: Bool = FreightLogic.headAtRight(col)
        return Button {
            toggleSort(col.key)
        } label: {
            HStack(spacing: 2) {
                Text(FreightColumns.headerText(col, app.lengthUnit, app.weightUnit))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                if let s = sort, s.key == col.key {
                    Image(systemName: s.dir == 1 ? "chevron.up" : "chevron.down")
                        .imageScale(.small)
                }
            }
            .font(.caption.weight(.medium))
            .foregroundStyle(.secondary)
            .frame(width: FreightTableSizes.width(col), alignment: right ? .trailing : .leading)
            .frame(minHeight: FreightMetrics.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help(FreightLogic.headTip(col))
        .accessibilityLabel(FreightRows.sortLabel(col, sort))
    }
}

private struct FreightTableRow: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var refusals: FreightRefusals
    let line: FreightLine
    let types: [FreightOption]
    let lengthUnit: String
    let weightUnit: String
    /// The column that has the keyboard first, while this is the row being edited.
    let field: String?
    let edit: (String) -> Void
    let open: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: FreightTableSizes.gap) {
                ZStack {
                    Color.clear                            // keeps the column where there is no sign
                    FreightStateSign(line: line)
                }
                .frame(width: CGFloat(FreightColumns.STATUS_WIDTH), height: FreightMetrics.tableRow)
                ForEach(FreightColumns.COLUMNS.a, id: \.key) { col in
                    cell(col)
                        .frame(width: FreightTableSizes.width(col), alignment: FreightLogic.headAtRight(col) ? .trailing : .leading)
                }
                button("square.and.pencil", "Edit all fields of this record", open)
                button("trash", FreightRows.removeLabel(line.doc)) {
                    app.store.removeLines(JSet<String>.of(line.lineId))
                }
                Spacer(minLength: 0)
            }
            .font(.subheadline)
            .padding(.horizontal, FreightTableSizes.edge)
            .frame(minHeight: FreightMetrics.tableRow)
            .background(line.state == "error" ? Tone.DANGER.color.opacity(0.07) : Color.clear)
            Divider()
        }
    }

    private func button(_ symbol: String, _ words: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .foregroundStyle(.secondary)
                .frame(width: FreightTableSizes.button, height: FreightMetrics.tableRow)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help(words)
        .accessibilityLabel(words)
    }

    @ViewBuilder private func cell(_ col: FreightColumns.Column) -> some View {
        switch col.kind {
        case .BOOL:
            FreightFlag(line: line, col: col)
        case .TYPE:
            FreightSelect(line: line, col: col, options: types).buttonStyle(.plain)
        case .ROTATION:
            FreightSelect(line: line, col: col, options: FreightOption.rotations).buttonStyle(.plain)
        default:
            if let first = field {
                FreightCell(refusals: refusals, line: line, col: col, first: first == col.key, bordered: false)
            } else {
                resting(col)
            }
        }
    }

    /// The value as text, until the row is edited.
    private func resting(_ col: FreightColumns.Column) -> some View {
        let refusedText: String? = refusals.text(line.lineId, col.key)
        let stored: String = calm("") { try FreightColumns.show(line.doc, col, lengthUnit, weightUnit) }
        let shown: String = refusedText ?? stored
        let problem: PyDict? = line.problem(col)
        let invalid: Bool = FreightLogic.cellInvalid(refusedText != nil, problem)
        let hint: String = FreightLogic.cellHint(refusedText != nil, col, problem) ?? ""
        return Button {
            edit(col.key)
        } label: {
            Text(shown.isEmpty ? col.placeholder ?? " " : shown)
                .monospacedDigit()
                .lineLimit(1)
                .foregroundStyle(invalid ? Tone.DANGER.color : shown.isEmpty ? Color.secondary : Color.primary)
                .underline(invalid)
                .padding(.horizontal, 4)
                .frame(maxWidth: .infinity, minHeight: FreightMetrics.tableRow, alignment: col.numeric() ? .trailing : .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help(hint.isEmpty ? shown : hint)
        .accessibilityLabel(FreightColumns.headerText(col, lengthUnit, weightUnit))
        .accessibilityValue(shown.isEmpty ? col.placeholder ?? "empty" : shown)
        .accessibilityHint(hint)
    }
}
