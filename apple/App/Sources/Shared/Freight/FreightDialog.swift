import SwiftUI
import WarehouseCubeKit

/// The freight list: search, filter, sort, and every column to edit. A table where there is room, a
/// list with a form for each line where there is not. (Java: `FreightDialog`.)
struct FreightDialog: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dynamicTypeSize) private var typeSize

    @StateObject private var refusals = FreightRefusals()
    @State private var cache = FreightListCache()
    @State private var query = ""
    @State private var filter = "all"
    @State private var sort: FreightRows.Sort?
    @State private var editing: FreightEditing?
    @State private var path: [String] = []

    var body: some View {
        NavigationStack(path: $path) {
            GeometryReader { room in
                content(room.size.width >= 700 && !typeSize.isAccessibilitySize)
            }
            .background(Color.page)
            .navigationTitle("Freight")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { app.store.openDialog(nil) }
                }
            }
            .navigationDestination(for: String.self) { id in
                FreightEditor(refusals: refusals, lineId: id) { path = [] }
            }
        }
    }

    private var lines: JList<PyDict> {
        return calm(JList<PyDict>()) { try Docs.maps(app.state.project, "lines") }
    }

    @ViewBuilder private func content(_ wide: Bool) -> some View {
        let all: JList<PyDict> = lines
        let shown: FreightListRows = cache.rows(all, app.state.lineProblems, query, filter, sort)
        Group {
            if wide {
                VStack(alignment: .leading, spacing: 10) {
                    head(all, shown, true)
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                    FreightTable(refusals: refusals, rows: shown.rows, empty: FreightLogic.emptyText(all), sort: sort, editing: $editing,
                                 toggleSort: { key in sort = FreightRows.toggle(sort, key) },
                                 open: { id in path = [id] })
                    if hasPlans {
                        outdated
                            .padding(.horizontal, 16)
                            .padding(.bottom, 10)
                    }
                }
            } else {
                narrow(all, shown)
            }
        }
        .onAppear { arrive(wide) }
    }

    /// Opened for a line that was added just now: go to it.
    private func arrive(_ wide: Bool) {
        guard let id = FreightOpening.lineId else {
            return
        }
        FreightOpening.lineId = nil
        go(id, wide)
    }

    private func go(_ id: String, _ wide: Bool) {
        if wide {
            editing = FreightEditing(rowId: id, key: "sku", reveal: true)
        } else {
            path = [id]
        }
    }

    private var hasPlans: Bool {
        return calm(false) { try !Docs.list(app.state.project, "plans").isEmpty() }
    }

    private var outdated: some View {
        Text(FreightLogic.OUTDATED_NOTE)
            .font(.xs)
            .foregroundStyle(Color.faded)
    }

    // ------------------------------------------------------------------ over the lines

    @ViewBuilder private func head(_ all: JList<PyDict>, _ shown: FreightListRows, _ wide: Bool) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(calm("") { try FreightRows.summary(all, app.lengthUnit, app.weightUnit) })
                    .font(.sm)
                Text(FreightRows.unitsNote(app.lengthUnit, app.weightUnit))
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
            if wide {
                HStack(spacing: 10) {
                    search.frame(maxWidth: 320)
                    filterPicker
                    attention(shown.attention)
                    Spacer(minLength: 0)
                    shownNote(all, shown)
                }
                HStack(spacing: 10) {
                    actions(all, true)
                    Spacer(minLength: 0)
                }
            } else {
                search
                HStack(spacing: 10) {
                    filterPicker
                    Spacer(minLength: 0)
                    sortMenu
                }
                attention(shown.attention)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 140), spacing: 10, alignment: .leading)], alignment: .leading, spacing: 10) {
                    actions(all, false)
                }
                shownNote(all, shown)
            }
        }
    }

    private var search: some View {
        FreightSearchField(prompt: "Search SKU, description, order…", text: $query)
    }

    private var filterPicker: some View {
        Picker("Filter", selection: $filter) {
            ForEach(FreightOption.of(FreightColumns.FILTERS)) { f in
                Text(f.label).tag(f.key)
            }
        }
        .selectBox("Filter", FreightOption.of(FreightColumns.FILTERS).first { $0.key == filter }?.label ?? "")
        .fixedSize()
        .frame(minHeight: FreightMetrics.touch)
    }

    @ViewBuilder private func attention(_ count: Int) -> some View {
        if count > 0 {
            Button {
                filter = "attention"
            } label: {
                Pill(FreightRows.attentionText(count), .WARNING)
                    .frame(minHeight: FreightMetrics.touch)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint("Shows only these")
        }
    }

    private func shownNote(_ all: JList<PyDict>, _ shown: FreightListRows) -> some View {
        Text(FreightRows.shownText(shown.rows.count, all.size()))
            .font(.xs)
            .foregroundStyle(Color.faded)
    }

    /// What the headers of the table do, for the list.
    private var sortMenu: some View {
        Menu {
            Button("As entered") { sort = nil }
            ForEach(FreightColumns.COLUMNS.a, id: \.key) { col in
                Button {
                    sort = FreightRows.toggle(sort, col.key)
                } label: {
                    if let s = sort, s.key == col.key {
                        Label(col.label, systemImage: s.dir == 1 ? "chevron.up" : "chevron.down")
                    } else {
                        Text(col.label)
                    }
                }
            }
        } label: {
            Label(sortWords, systemImage: "arrow.up.arrow.down")
                .frame(minHeight: FreightMetrics.touch)
        }
        .accessibilityLabel("Sort: " + sortWords)
    }

    private var sortWords: String {
        guard let s = sort, let col = FreightColumns.column(s.key) else {
            return "Sort"
        }
        return col.label + (s.dir == 1 ? ", ascending" : ", descending")
    }

    @ViewBuilder private func actions(_ all: JList<PyDict>, _ wide: Bool) -> some View {
        #if os(iOS)
        ScanButton()
        #endif
        Button { add(wide) } label: {
            Label("Add row", systemImage: "plus").frame(minHeight: FreightMetrics.touch - 12)
        }
        .buttonStyle(.outline)
        Button { app.store.chooseImportFile() } label: {
            Label("Import another file", systemImage: "square.and.arrow.down").frame(minHeight: FreightMetrics.touch - 12)
        }
        .buttonStyle(.outline)
        Button(role: .destructive) { clear(all) } label: {
            Label("Clear all", systemImage: "trash").frame(minHeight: FreightMetrics.touch - 12)
        }
        .buttonStyle(.outline)
        .disabled(all.isEmpty())
    }

    private func add(_ wide: Bool) {
        let line: PyDict = Project.newLine()
        query = ""
        filter = "all"
        sort = nil
        app.store.addLine(line)
        if let id = Docs.str(line, "id") {
            go(id, wide)
        }
    }

    private func clear(_ all: JList<PyDict>) {
        app.ask(FreightLogic.CLEAR_TITLE, FreightRows.clearQuestion(all.size(), hasPlans), FreightLogic.CLEAR_BUTTON, true) {
            refusals.clear()
            editing = nil
            app.store.setLines(JList<PyDict>(), nil)
        }
    }

    // ------------------------------------------------------------------ the list where it is narrow

    private func narrow(_ all: JList<PyDict>, _ shown: FreightListRows) -> some View {
        List {
            Group {
            Section {
                head(all, shown, false)
                    .buttonStyle(.borderless)
                    .padding(.vertical, 4)
            } footer: {
                if hasPlans {
                    outdated
                }
            }
            Section {
                if shown.rows.isEmpty {
                    Text(FreightLogic.emptyText(all))
                        .font(.sm)
                        .foregroundStyle(Color.faded)
                }
                ForEach(shown.rows) { row in
                    NavigationLink(value: row.lineId) {
                        FreightListRow(line: row, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit)
                    }
                    .swipeActions(edge: .trailing) {
                        Button(role: .destructive) {
                            app.store.removeLines(JSet<String>.of(row.lineId))
                        } label: {
                            Label("Remove", systemImage: "trash")
                        }
                    }
                }
            }
            }
            .listRowBackground(Color.card)
        }
        .listGround()
    }
}

/// A line in two or three rows of words.
private struct FreightListRow: View {
    let line: FreightLine
    let lengthUnit: String
    let weightUnit: String

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                FreightStateSign(line: line)
                Text(title).font(.smMedium)
            }
            Text(facts)
                .font(.sm)
                .foregroundStyle(Color.faded)
                .monospacedDigit()
            if !line.state.isEmpty {
                Text(FreightRows.messages(line.problems))
                    .font(.xs)
                    .foregroundStyle(line.state == "error" ? Tone.DANGER.color : Color.faded)
                    .lineLimit(3)
                    .accessibilityHidden(true)
            }
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
    }

    private var title: String {
        let sku: String = Docs.str(line.doc, "sku", "")
        let name: String = Docs.str(line.doc, "name", "")
        if sku.isEmpty && name.isEmpty {
            return "No name yet"
        }
        return sku.isEmpty || name.isEmpty || sku == name ? (sku.isEmpty ? name : sku) : sku + " · " + name
    }

    private func value(_ key: String) -> String {
        guard let col = FreightColumns.column(key) else {
            return ""
        }
        return calm("") { try FreightColumns.show(line.doc, col, lengthUnit, weightUnit) }
    }

    private var facts: String {
        let sides: [String] = ["length_cm", "width_cm", "height_cm"].map { value($0) }.map { $0.isEmpty ? "?" : $0 }
        let weight: String = value("weight_kg")
        var out: [String] = [value("quantity") + " ×", sides.joined(separator: " × ") + " " + lengthUnit]
        out.append(weight.isEmpty ? "weight not known" : weight + " " + weightUnit)
        let destination: String = value("destination")
        if !destination.isEmpty {
            out.append(destination)
        }
        return out[0] + " " + out.dropFirst().joined(separator: " · ")
    }
}

// ---------------------------------------------------------------------- the rows, worked out once

final class FreightListRows {
    let rows: [FreightLine]
    /// How many lines need attention, whatever is searched for.
    let attention: Int

    init(_ rows: [FreightLine], _ attention: Int) {
        self.rows = rows
        self.attention = attention
    }
}

/// Keeps the rows for as long as what they are made of stays the same.
final class FreightListCache {
    private var made: FreightListRows?
    private var lines: JList<PyDict>?
    private var problems: JList<PyDict>?
    private var asked = ""

    func rows(_ lines: JList<PyDict>, _ problems: JList<PyDict>, _ query: String, _ filter: String, _ sort: FreightRows.Sort?) -> FreightListRows {
        let order: String = sort.map { $0.key + " " + String($0.dir) } ?? ""
        let question: String = order + "|" + filter + "|" + query
        if let there = made, self.lines === lines, self.problems === problems, asked == question {
            return there
        }
        let byLine: JMap<String?, JList<PyDict>> = FreightRows.byLine(problems)
        let found: JList<PyDict> = calm(lines) { try FreightRows.rows(lines, query, filter, sort, byLine, Locale.current) }
        var rows: [FreightLine] = []
        var seen = Set<String>()
        for (i, line) in found.a.enumerated() {
            let id: String = Docs.str(line, "id", "")
            let once: Bool = seen.insert(id).inserted
            rows.append(FreightLine(id: once ? id : id + "#" + String(i), lineId: id, doc: line, problems: byLine.get(id)))
        }
        let fresh = FreightListRows(rows, byLine.size())
        made = fresh
        self.lines = lines
        self.problems = problems
        asked = question
        return fresh
    }
}
