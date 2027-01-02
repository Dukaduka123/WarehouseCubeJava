import SwiftUI
import WarehouseCubeKit

/// The Pallets section: every physical pallet by its label, what is on it, how it is (or could be)
/// built. The list stands beside the pallet where there is room; on a narrow screen a pallet is
/// opened from the list.
struct PalletsScreen: View {
    @EnvironmentObject private var app: AppModel
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var sizeClass
    #endif

    var body: some View {
        GeometryReader { geo in
            content(isWide(geo.size.width))
        }
        .background(Color.page)
    }

    private func isWide(_ width: CGFloat) -> Bool {
        #if os(iOS)
        return sizeClass == .regular && width >= 680
        #else
        return width >= 680
        #endif
    }

    private func content(_ wide: Bool) -> some View {
        HStack(spacing: 0) {
            PalletListColumn(wide: wide)
                .frame(maxWidth: wide ? 340 : .infinity)
                .background(Color.card)
            if wide {
                Divider()
                PalletSlot()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .navigationDestination(isPresented: opened(wide)) {
            PalletSlot()
                .background(Color.page)
                .navigationTitle(app.state.palletLabel ?? "Pallet")
                #if os(iOS)
                .navigationBarTitleDisplayMode(.inline)
                // the section itself has none: its name stands in the row of sections
                .toolbar(.visible, for: .navigationBar)
                #endif
        }
    }

    /// On a narrow screen the chosen pallet lies over the list; going back chooses none.
    private func opened(_ wide: Bool) -> Binding<Bool> {
        Binding<Bool>(get: { !wide && app.state.palletLabel != nil }, set: { shown in
            if !shown && !wide && app.state.palletLabel != nil {
                app.store.selectPallet(nil)
            }
        })
    }
}

/// The chosen pallet, or what stands there while there is none.
struct PalletSlot: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        if let label = app.state.palletLabel, let view = record("views", app.state.wh, label), let pallet = record("pallets", app.state.project, label) {
            VStack(spacing: 0) {
                errorNote
                PalletDetail(label: label, view: view, pallet: pallet)
                    .id(label)
            }
        } else {
            ScrollView {
                VStack(spacing: 16) {
                    errorNote
                    PalletNothing()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    @ViewBuilder private var errorNote: some View {
        if WhError.shown(app.state.whError) {
            PalletErrorNote()
                .padding(12)
        }
    }

    private func record(_ key: String, _ doc: PyDict?, _ label: String) -> PyDict? {
        return calmly { try Docs.byKey(Docs.maps(doc, key), "label", label) }
    }
}

/// Why no pallet is shown, and what to do about it.
struct PalletNothing: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        let noFreight: Bool = calm(true) { try Docs.list(app.state.project, "lines").isEmpty() }
        let noPallets: Bool = calm(true) { try Docs.list(app.state.wh, "views").isEmpty() }
        let text: PalletsLogic.EmptyText = PalletsLogic.emptyText(noFreight, noPallets)
        EmptyNote("square.stack.3d.up", text.title, text.words.a) {
            if noFreight {
                PalletButton("Go to Freight", "shippingbox", .main) { app.store.setSection("freight") }
            }
        }
    }
}

/// The list of pallets with what can be done with several of them.
struct PalletListColumn: View {
    @EnvironmentObject private var app: AppModel
    let wide: Bool

    @State private var newLabel = ""
    @State private var query = ""
    @State private var filter = "all"
    @State private var picked = JSet<String>()
    @State private var seed = "1"
    @State private var simulating = false

    private var views: PyList {
        return calm(PyList()) { try Docs.list(app.state.wh, "views") }
    }

    var body: some View {
        let all: PyList = views
        let rows: [PalletEntry] = PalletEntry.of(calm(PyList()) { try PalletsModel.shown(all, filter, PalletsModel.needle(query)) })
        let chosen: JList<String> = calm(JList<String>()) { try PalletsModel.chosen(all, picked) }
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                if !wide {
                    PalletErrorNote()
                }
                PalletSizeCard()
                head(all, chosen)
                find(all.size())
                simulation(all)
                list(rows, all.isEmpty())
            }
            .padding(12)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    // ------------------------------------------------------------------ making and marking

    private func head(_ all: PyList, _ chosen: JList<String>) -> some View {
        Card {
            Text(calm("") { try PalletsModel.countText(app.state.wh) })
                .font(.xs)
                .foregroundStyle(Color.faded)
            HStack(spacing: 8) {
                TextField("Label (empty: generate one)", text: $newLabel)
                    .textFieldStyle(ThemeField())
                    .palletLabelKeys()
                    .onSubmit { create() }
                    .accessibilityLabel("Label of the new pallet")
                PalletButton("New", "plus", .main) { create() }
                    .fixedSize()
                    .disabled(app.state.whBusy)
            }
            actions(all, chosen)
            if chosen.size() > 0 {
                Text(Format.plural(chosen.size(), "pallet") + " ticked")
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
        }
    }

    private func actions(_ all: PyList, _ chosen: JList<String>) -> some View {
        let markOff: Bool = PalletsLogic.markDisabled(chosen, app.state.whBusy)
        let printOff: Bool = calm(true) { try PalletsLogic.printLabelsDisabled(all) }
        return PalletFlow(spacing: 6) {
            PalletButton("Mark Packed") { mark("packed", chosen) }
                .disabled(markOff)
            PalletButton("In Packing") { mark("in_packing", chosen) }
                .disabled(markOff)
            PalletButton("Labels", "printer") {
                app.palletPrint("labels", { try PalletsLogic.labelsRequest(chosen) })
            }
            .disabled(printOff)
            PalletButton("Excel", "tablecells") { app.store.exportPallets() }
                .disabled(PalletsLogic.exportDisabled(all))
        }
    }

    private func create() {
        if app.state.whBusy {
            return
        }
        app.palletAct(false, { try PalletsLogic.createAction(newLabel) }) { done in
            if !done {
                return
            }
            newLabel = ""
            let label: String? = calmly { try PalletsLogic.createdLabel(Docs.list(app.store.get().project, "pallets")) }
            if let made = label {
                app.store.selectPallet(made)
            }
        }
    }

    private func mark(_ status: String, _ chosen: JList<String>) {
        app.palletAct(false, { try PalletsLogic.statusAction(chosen, status) }) { done in
            if done {
                picked = JSet<String>()
            }
        }
    }

    // ------------------------------------------------------------------ finding

    private func find(_ count: Int) -> some View {
        let options: [PalletsLogic.Option] = calm([]) { try PalletsLogic.filterOptions(count).a }
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(Color.faded)
                    .accessibilityHidden(true)
                TextField("Scan or type a pallet label, SKU or order", text: $query)
                    .textFieldStyle(ThemeField())
                    .palletLabelKeys()
                    .onSubmit { scan() }
                    .accessibilityLabel("Find a pallet")
                if !query.isEmpty {
                    Button {
                        query = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(Color.faded)
                            .frame(minWidth: 32, minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Clear the search")
                }
            }
            PalletChoice(name: "Show pallets", options: options, value: filter) { filter = $0 }
        }
    }

    /// Return in the search field: a label or barcode that names one pallet opens it.
    private func scan() {
        let hit: PyDict? = calmly { try PalletsModel.scanHit(views, PalletsModel.needle(query)) }
        if let found = hit {
            app.store.selectPallet(Docs.str(found, "label"))
            query = ""
        }
    }

    // ------------------------------------------------------------------ trying without real pallets

    private func simulation(_ all: PyList) -> some View {
        DisclosureGroup("Simulated picking", isExpanded: $simulating) {
            VStack(alignment: .leading, spacing: 8) {
                Text(PalletsLogic.SIMULATE_WORDS)
                    .font(.xs)
                    .foregroundStyle(Color.faded)
                    .fixedSize(horizontal: false, vertical: true)
                PalletFlow {
                    Text("Seed")
                        .font(.xs)
                        .foregroundStyle(Color.faded)
                    TextField("Seed", text: $seed)
                        .textFieldStyle(ThemeField())
                        .palletNumberKeys()
                        .frame(width: 72)
                    PalletButton("Simulate", "dice") {
                        app.palletAct(false, { try PalletsLogic.simulateAction(seed) })
                    }
                    .disabled(calm(true) { try PalletsLogic.simulateDisabled(app.state.wh, app.state.whBusy) })
                    if calm(false, { try PalletsLogic.hasSimulated(all) }) {
                        PalletButton("Remove", "trash") {
                            app.palletAct(false, { try PalletsLogic.simulateClearAction() })
                        }
                        .disabled(app.state.whBusy)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 8)
        }
        .font(.sm)
    }

    // ------------------------------------------------------------------ the rows

    @ViewBuilder private func list(_ rows: [PalletEntry], _ none: Bool) -> some View {
        if none {
            if !wide {
                PalletNothing()
            }
        } else if rows.isEmpty {
            Text("No pallet matches.")
                .font(.sm)
                .foregroundStyle(Color.faded)
                .padding(.vertical, 24)
                .frame(maxWidth: .infinity)
        }
        ForEach(rows) { row in
            PalletRow(label: row.id, view: row.view, picked: picked.contains(row.id),
                      selected: wide && row.id == app.state.palletLabel, chevron: !wide, lengthUnit: app.lengthUnit,
                      toggle: { picked = PalletsLogic.toggle(picked, row.id) },
                      open: { app.store.selectPallet(row.id) })
        }
    }
}

/// One pallet of the list.
struct PalletRow: View {
    let label: String
    let view: PyDict
    let picked: Bool
    let selected: Bool
    let chevron: Bool
    let lengthUnit: String
    let toggle: () -> Void
    let open: () -> Void

    var body: some View {
        HStack(alignment: .center, spacing: 6) {
            PalletCheck(name: "Select " + label, on: picked, toggle: toggle)
            Button(action: open) {
                HStack(spacing: 6) {
                    words
                    Spacer(minLength: 0)
                    if chevron {
                        Image(systemName: "chevron.right")
                            .font(.xs)
                            .foregroundStyle(Color.faded)
                            .accessibilityHidden(true)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(selected ? .isSelected : [])
        }
        .padding(8)
        .panel()
        .overlay {
            if selected {
                RoundedRectangle(cornerRadius: 5)
                    .strokeBorder(Color.brand, lineWidth: 2)
            }
        }
    }

    private var words: some View {
        let marks: JList<PalletsLogic.PillText> = PalletsLogic.rowMarks(view)
        let statuses: JList<PalletsLogic.PillText> = calm(JList<PalletsLogic.PillText>()) { try PalletsLogic.statusPills(view) }
        return VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.smMedium)
                .lineLimit(1)
            if !marks.isEmpty() {
                PalletPills(marks)
            }
            PalletPills(statuses)
            Text(calm("") { try PalletsModel.rowSummary(view, lengthUnit) })
                .font(.xs)
                .foregroundStyle(Color.faded)
                .lineLimit(2)
                .multilineTextAlignment(.leading)
        }
    }
}
