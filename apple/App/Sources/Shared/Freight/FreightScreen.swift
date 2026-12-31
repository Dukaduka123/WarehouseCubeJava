import SwiftUI
import WarehouseCubeKit

/// The Freight section: what was ordered, what is packed, what is still in packing, by order line or
/// by order. Quantities packed are typed in; rows are marked Packed or In Packing together.
/// (Java: `FreightStatusScreen`.)
struct FreightScreen: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        let lines: JList<PyDict> = calm(JList<PyDict>()) { try Docs.maps(app.state.project, "lines") }
        if lines.isEmpty() {
            Page { FreightNothing() }
        } else {
            FreightStatusView(lines: lines)
        }
    }
}

/// There is no freight yet: scan it, import it, or enter it.
private struct FreightNothing: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        EmptyNote("shippingbox", FreightLogic.NO_FREIGHT_TITLE, [FreightLogic.NO_FREIGHT_TEXT]) {
            VStack(spacing: 10) {
                #if os(iOS)
                ScanButton()
                #endif
                importButton
                Button("Enter freight by hand") { FreightOpening.addLine(app.store) }
                    .buttonStyle(.bordered)
            }
            .controlSize(.large)
        }
    }

    @ViewBuilder private var importButton: some View {
        let button = Button {
            app.store.chooseImportFile()
        } label: {
            Label("Import a manifest", systemImage: "square.and.arrow.down")
        }
        #if os(iOS)
        button.buttonStyle(.bordered)
        #else
        button.buttonStyle(.borderedProminent)
        #endif
    }
}

// ---------------------------------------------------------------------- the rows, worked out once

private struct FreightStatusRow: Identifiable {
    /// The row's place, for a list in which an identifier might come twice.
    let id: String
    let key: String
    let source: PyDict
    let texts: [String]
    let status: String
    let pickLabel: String
    let onPallets: Double

    func text(_ i: Int) -> String {
        return i >= 0 && i < texts.count ? texts[i] : ""
    }
}

private final class FreightStatusRows {
    let rows: [FreightStatusRow]
    /// The keys of every row that matches, the ones that are not shown too.
    let ids: JList<String>

    init(_ rows: [FreightStatusRow], _ ids: JList<String>) {
        self.rows = rows
        self.ids = ids
    }

    static func make(_ state: AppState, _ lines: JList<PyDict>, _ byLines: Bool, _ filter: String, _ query: String) throws -> FreightStatusRows {
        let q: String = FreightStatusModel.needle(query)
        let found: JList<PyDict>
        if byLines {
            found = FreightStatusModel.shownLines(lines, filter, q)
        } else {
            found = try FreightStatusModel.shownOrders(state.wh, filter, q)
        }
        let pallets: JList<PyDict> = try Docs.maps(state.project, "pallets")
        let onPallets: JMap<String?, Double> = try FreightStatusModel.onPallets(pallets)
        let palletsOf: JMap<String?, JList<String>> = try FreightStatusModel.palletsOf(pallets)
        let ids: JList<String> = FreightStatusModel.ids(byLines, found)
        var rows: [FreightStatusRow] = []
        var seen = Set<String>()
        for (i, m) in FreightLogic.shownRows(found).a.enumerated() {
            let key: String = ids.get(i)
            let texts: JList<String> = try byLines ? FreightLogic.lineTexts(m, onPallets, palletsOf) : FreightLogic.orderTexts(m)
            let once: Bool = seen.insert(key).inserted
            let kind: String = byLines ? "line " : "order "
            rows.append(FreightStatusRow(
                id: once ? kind + key : kind + key + "#" + String(i),
                key: key,
                source: m,
                texts: texts.a,
                status: FreightLogic.statusOf(m, byLines),
                pickLabel: FreightLogic.pickLabel(m, byLines),
                onPallets: byLines ? onPallets.get(key) ?? 0 : 0))
        }
        return FreightStatusRows(rows, ids)
    }
}

/// Keeps the rows for as long as what they are made of stays the same.
private final class FreightStatusCache {
    private var made: FreightStatusRows?
    private var lines: JList<PyDict>?
    private var pallets: Any?
    private var wh: PyDict?
    private var asked = ""

    func rows(_ state: AppState, _ lines: JList<PyDict>, _ byLines: Bool, _ filter: String, _ query: String) -> FreightStatusRows {
        let question: String = (byLines ? "lines|" : "orders|") + filter + "|" + query
        let palletsNow: Any? = state.project.get("pallets")
        if let there = made, self.lines === lines, wh === state.wh, asked == question, Docs.same(pallets, palletsNow) {
            return there
        }
        let fresh: FreightStatusRows = calm(FreightStatusRows([], JList<String>())) {
            try FreightStatusRows.make(state, lines, byLines, filter, query)
        }
        made = fresh
        self.lines = lines
        pallets = palletsNow
        wh = state.wh
        asked = question
        return fresh
    }
}

// ---------------------------------------------------------------------- the section

private struct FreightStatusView: View {
    @EnvironmentObject private var app: AppModel
    let lines: JList<PyDict>

    @State private var byLines = true
    @State private var filter = "all"
    @State private var query = ""
    @State private var picked = JSet<String>()
    @State private var cache = FreightStatusCache()

    var body: some View {
        GeometryReader { room in
            page(room.size.width)
        }
    }

    private func page(_ width: CGFloat) -> some View {
        let shown: FreightStatusRows = cache.rows(app.state, lines, byLines, filter, query)
        let chosen: JList<String> = FreightStatusModel.chosen(shown.ids, picked)
        return Page {
            actions
            problems
            FreightTotals(wh: app.state.wh)
            choices(width)
            FreightMarkBar(byLines: byLines, chosen: chosen, all: FreightStatusModel.allPicked(shown.ids, picked), any: !shown.ids.isEmpty(),
                           pickAll: { on in picked = FreightLogic.pickedAll(on, shown.ids) },
                           done: { picked = JSet<String>() })
            FreightStatusTable(rows: shown.rows, byLines: byLines, wide: width >= 1010, picked: picked,
                               toggle: { key in picked = FreightLogic.toggled(picked, key) })
            foot(shown.ids.size())
        }
    }

    private var actions: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 10, alignment: .leading)], alignment: .leading, spacing: 10) {
            #if os(iOS)
            ScanButton()
            #endif
            Button {
                app.store.openDialog("freight")
            } label: {
                Label("Freight list", systemImage: "list.bullet.rectangle")
                    .frame(minHeight: FreightMetrics.touch - 12)
            }
            Button {
                FreightOpening.addLine(app.store)
            } label: {
                Label("Add freight", systemImage: "plus")
                    .frame(minHeight: FreightMetrics.touch - 12)
            }
            Button {
                app.store.chooseImportFile()
            } label: {
                Label("Import", systemImage: "square.and.arrow.down")
                    .frame(minHeight: FreightMetrics.touch - 12)
            }
        }
        .buttonStyle(.bordered)
    }

    @ViewBuilder private var problems: some View {
        if let error = app.state.whError, !error.isEmpty {
            Callout(.DANGER, "The pallet figures could not be worked out", [error])
        }
        if let wrong = calmly({ try FreightLogic.accountingProblem(app.state.wh) }) {
            Callout(.DANGER, FreightLogic.ACCOUNTING_TITLE, [wrong])
        }
    }

    private var byChoice: Binding<Bool> {
        Binding(get: { byLines }, set: { now in
            byLines = now
            picked = JSet<String>()
        })
    }

    @ViewBuilder private func choices(_ width: CGFloat) -> some View {
        if width >= 620 {
            HStack(spacing: 12) {
                kindPicker.frame(maxWidth: 240)
                filterPicker
                FreightSearchField(prompt: "Search order, SKU, destination", text: $query)
            }
        } else {
            VStack(alignment: .leading, spacing: 10) {
                kindPicker
                FreightSearchField(prompt: "Search order, SKU, destination", text: $query)
                filterPicker
            }
        }
    }

    private var kindPicker: some View {
        Picker("Show", selection: byChoice) {
            Text("Order lines").tag(true)
            Text("Orders").tag(false)
        }
        .pickerStyle(.segmented)
        .labelsHidden()
    }

    private var filterPicker: some View {
        Picker("Packing status", selection: $filter) {
            ForEach(FreightOption.of(FreightLogic.STATUS_FILTERS)) { f in
                Text(f.label).tag(f.key)
            }
        }
        .pickerStyle(.menu)
        .labelsHidden()
        .fixedSize()
        .frame(minHeight: FreightMetrics.touch)
    }

    private func foot(_ count: Int) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            if count > FreightStatusModel.MAX_ROWS {
                Text(FreightStatusModel.cutText(count))
            }
            Text("A line is Packed when all its boxes are packed. Sizes, weights and handling rules of the freight are edited in the freight list.")
        }
        .font(.caption)
        .foregroundStyle(.secondary)
    }
}

/// The figures over the table.
private struct FreightTotals: View {
    let wh: PyDict?

    var body: some View {
        let facts: [TruckLogic.Fact] = calm(JList<TruckLogic.Fact>()) { try FreightLogic.statusFacts(wh) }.a
        let share: Double? = calmly { FreightStatusModel.packedShare(try Docs.map(wh, "totals")) }
        VStack(alignment: .leading, spacing: 10) {
            TileGrid(140) {
                ForEach(Array(facts.enumerated()), id: \.offset) { item in
                    FigureTile(item.element.name, item.element.value, item.element.note, item.element.tone)
                }
            }
            if let part = share {
                ProgressView(value: Swift.min(1, Swift.max(0, part)))
                    .tint(.green)
                    .accessibilityLabel("Share packed")
                    .accessibilityValue(Format.percent(part))
            }
        }
    }
}

/// How many rows are selected and what can be done with them.
private struct FreightMarkBar: View {
    @EnvironmentObject private var app: AppModel
    let byLines: Bool
    let chosen: JList<String>
    let all: Bool
    let any: Bool
    let pickAll: (Bool) -> Void
    let done: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                FreightCheck(on: all, label: "Select all shown") { pickAll(!all) }
                    .disabled(!any)
                Text(FreightStatusModel.pickedText(chosen.size()))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                if app.state.whBusy {
                    ProgressView()
                        .controlSize(.small)
                        .accessibilityLabel("Being carried out")
                }
                Spacer(minLength: 0)
            }
            HStack(spacing: 10) {
                Button { mark("packed") } label: {
                    Text("Mark Packed").frame(minHeight: FreightMetrics.touch - 12)
                }
                .buttonStyle(.borderedProminent)
                Button { mark("in_packing") } label: {
                    Text("Mark In Packing").frame(minHeight: FreightMetrics.touch - 12)
                }
                .buttonStyle(.bordered)
            }
            .disabled(!FreightLogic.canMark(chosen.size(), app.state.whBusy))
        }
    }

    private func mark(_ status: String) {
        if chosen.isEmpty() {
            return
        }
        app.store.whAct(FreightStatusModel.markAction(byLines, chosen, status)).thenRun { ok in
            if ok {
                done()
            }
        }
    }
}

// ---------------------------------------------------------------------- the table

private struct FreightStatusTable: View {
    let rows: [FreightStatusRow]
    let byLines: Bool
    let wide: Bool
    let picked: JSet<String>
    let toggle: (String) -> Void

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            if rows.isEmpty {
                Text("Nothing matches.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(20)
                    .frame(maxWidth: .infinity)
            } else if wide {
                FreightStatusHead(byLines: byLines)
                Divider()
            }
            ForEach(rows) { row in
                VStack(spacing: 0) {
                    one(row)
                    Divider()
                }
            }
        }
        .background(Color.card, in: RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder private func one(_ row: FreightStatusRow) -> some View {
        let on: Bool = picked.contains(row.key)
        if wide {
            FreightStatusWideRow(row: row, byLines: byLines, on: on, toggle: toggle)
        } else {
            FreightStatusCard(row: row, byLines: byLines, on: on, toggle: toggle)
        }
    }
}

/// Widths of the columns; a nil one takes the room that is left.
private enum FreightStatusColumns {
    static let lines: [CGFloat?] = [80, 40, 96, nil, 58, 72, 70, 66, 104, 92, 92]
    static let orders: [CGFloat?] = [140, 60, 70, 70, 76, 76, 110, nil, nil]
    static let numbersOfLines: Set<Int> = [4, 5, 6, 7]
    static let numbersOfOrders: Set<Int> = [1, 2, 3, 4, 5]
    static let packed = 5
    static let statusOfLines = 8
    static let statusOfOrders = 6

    static func widths(_ byLines: Bool) -> [CGFloat?] {
        return byLines ? lines : orders
    }

    static func isNumber(_ i: Int, _ byLines: Bool) -> Bool {
        return byLines ? numbersOfLines.contains(i) : numbersOfOrders.contains(i)
    }

    static func isStatus(_ i: Int, _ byLines: Bool) -> Bool {
        return i == (byLines ? statusOfLines : statusOfOrders)
    }
}

private struct FreightStatusSlot<Content: View>: View {
    let width: CGFloat?
    let right: Bool
    let content: Content

    init(_ width: CGFloat?, _ right: Bool, @ViewBuilder content: () -> Content) {
        self.width = width
        self.right = right
        self.content = content()
    }

    var body: some View {
        if let w = width {
            content.frame(width: w, alignment: right ? .trailing : .leading)
        } else {
            content.frame(maxWidth: .infinity, alignment: right ? .trailing : .leading)
        }
    }
}

private struct FreightStatusHead: View {
    let byLines: Bool

    var body: some View {
        let heads: [String] = byLines ? FreightLogic.LINE_HEADS.a : FreightLogic.ORDER_HEADS.a
        let widths: [CGFloat?] = FreightStatusColumns.widths(byLines)
        HStack(spacing: 6) {
            Color.clear.frame(width: 32, height: 1)
            ForEach(0..<Swift.min(heads.count, widths.count), id: \.self) { i in
                FreightStatusSlot(widths[i], FreightStatusColumns.isNumber(i, byLines)) {
                    Text(heads[i]).lineLimit(1).minimumScaleFactor(0.7)
                }
            }
        }
        .id(byLines)
        .font(.caption.weight(.medium))
        .foregroundStyle(.secondary)
        .padding(.horizontal, 10)
        .frame(minHeight: 32)
        .accessibilityHidden(true)
    }
}

private struct FreightStatusWideRow: View {
    let row: FreightStatusRow
    let byLines: Bool
    let on: Bool
    let toggle: (String) -> Void

    var body: some View {
        let widths: [CGFloat?] = FreightStatusColumns.widths(byLines)
        HStack(spacing: 6) {
            FreightCheck(on: on, label: row.pickLabel) { toggle(row.key) }
                .frame(width: 32)
            ForEach(0..<Swift.min(row.texts.count, widths.count), id: \.self) { i in
                FreightStatusSlot(widths[i], FreightStatusColumns.isNumber(i, byLines)) {
                    cell(i)
                }
            }
        }
        .font(.subheadline)
        .padding(.horizontal, 10)
        .frame(minHeight: FreightMetrics.tableRow + 6)
        .background(on ? Color.accentColor.opacity(0.08) : Color.clear)
    }

    @ViewBuilder private func cell(_ i: Int) -> some View {
        if FreightStatusColumns.isStatus(i, byLines) {
            Pill(row.text(i), PackingPill.tone(row.status))
                .lineLimit(1)
        } else if byLines && i == FreightStatusColumns.packed {
            FreightPackedField(row: row)
        } else {
            Text(row.text(i))
                .monospacedDigit()
                .lineLimit(1)
                .truncationMode(.tail)
                .help(row.text(i))
                .accessibilityLabel(head(i) + ": " + row.text(i))
        }
    }

    private func head(_ i: Int) -> String {
        let heads: [String] = byLines ? FreightLogic.LINE_HEADS.a : FreightLogic.ORDER_HEADS.a
        return i < heads.count ? heads[i] : ""
    }
}

/// A row where there is no room for a table.
private struct FreightStatusCard: View {
    let row: FreightStatusRow
    let byLines: Bool
    let on: Bool
    let toggle: (String) -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 6) {
            FreightCheck(on: on, label: row.pickLabel) { toggle(row.key) }
            VStack(alignment: .leading, spacing: 6) {
                if byLines {
                    lineBody
                } else {
                    orderBody
                }
            }
            .padding(.vertical, 10)
        }
        .padding(.horizontal, 10)
        .background(on ? Color.accentColor.opacity(0.08) : Color.clear)
    }

    private func titleRow(_ title: String, _ status: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(title)
                .font(.subheadline.weight(.semibold))
            Spacer(minLength: 4)
            Pill(status, PackingPill.tone(row.status))
                .fixedSize()
        }
    }

    private func quiet(_ words: String) -> some View {
        Text(words)
            .font(.caption)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder private var lineBody: some View {
        titleRow(row.text(2), row.text(8))
        if !row.text(3).isEmpty {
            Text(row.text(3)).font(.subheadline)
        }
        quiet("Order " + row.text(0) + " · Line " + row.text(1) + " · Destination " + row.text(10))
        HStack(spacing: 8) {
            Text("Packed").accessibilityHidden(true)
            FreightPackedField(row: row).frame(width: 84)
            Text("of " + row.text(4))
        }
        .font(.subheadline)
        quiet("Remaining " + row.text(6) + " · On pallets " + row.text(7) + " · Pallets " + row.text(9))
    }

    @ViewBuilder private var orderBody: some View {
        titleRow(row.text(0), row.text(6))
        Text("Packed " + row.text(3) + " of " + row.text(2)).font(.subheadline)
        quiet("Lines " + row.text(1) + " · Remaining " + row.text(4) + " · On pallets " + row.text(5))
        quiet("Pallets " + row.text(7) + " · Destination " + row.text(8))
    }
}

/// The quantity packed of a line: typed in, sent on leaving the field or with return. A refused
/// quantity goes back to what it was. (Java: `FreightStatusScreen.PackedInput`.)
private struct FreightPackedField: View {
    @EnvironmentObject private var app: AppModel
    let row: FreightStatusRow

    @State private var text = ""
    @State private var sent: String?
    @FocusState private var focused: Bool

    private var stored: String {
        return calm("") { try FreightLogic.packedText(row.source) }
    }

    var body: some View {
        TextField("0", text: $text)
            .focused($focused)
            .textFieldStyle(.roundedBorder)
            .freightKeyboard(true)
            .multilineTextAlignment(.trailing)
            .monospacedDigit()
            .onAppear { text = stored }
            .onChange(of: stored) { now in
                sent = nil
                text = now
            }
            .onChange(of: focused) { now in
                if !now {
                    commit()
                }
            }
            .onSubmit { commit() }
            .help(FreightStatusModel.packedTip(row.onPallets) ?? "")
            .accessibilityLabel(FreightLogic.packedLabel(row.source))
            .accessibilityHint(FreightStatusModel.packedTip(row.onPallets) ?? "")
    }

    private func commit() {
        if text == sent {
            return
        }
        sent = nil
        let before: String = stored
        let typed: String = text
        let had: Double = Docs.num(row.source, "qty_packed", 0.0)
        guard let quantity = calmly({ try FreightStatusModel.packedEdit(typed, had) }) else {
            text = before
            return
        }
        sent = typed
        app.store.whAct(FreightStatusModel.packedAction(row.key, quantity), true).thenRun { ok in
            sent = nil
            if !ok {
                text = before
            }
        }
    }
}
