import SwiftUI
import WarehouseCubeKit

/// The left panel of the Truck section: 1 Truck, 2 Freight, 3 Optimize. The steps scroll; the action
/// of step 3 stays in view at the foot.
struct TruckSetupPanel: View {
    let compact: Bool
    @Binding var advanced: Bool

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    TruckStepOne()
                    TruckStepTwo(compact: compact)
                    TruckStepThree(advanced: $advanced)
                }
                .padding(12)
            }
            .scrollDismissesKeyboard(.interactively)
            Divider()
            TruckOptimizeAction()
                .padding(12)
                .background(Color.card)
        }
    }
}

/// One numbered step: its number (a check mark once it is done), its title and what belongs to it.
struct TruckStep<Content: View>: View {
    let number: Int
    let title: String
    let done: Bool
    let content: Content

    init(_ number: Int, _ title: String, _ done: Bool, @ViewBuilder content: () -> Content) {
        self.number = number
        self.title = title
        self.done = done
        self.content = content()
    }

    var body: some View {
        Card {
            HStack(spacing: 8) {
                Image(systemName: done ? "checkmark.circle.fill" : String(number) + ".circle.fill")
                    .symbolRenderingMode(.palette)
                    .foregroundStyle(Color.white, done ? Color.duo("#16a34a", "#3fae6f") : Color.brand)
                Text(title)
            }
            .font(.heading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(TruckLogic.stepText(number, done) + ": " + title)
            .accessibilityAddTraits(.isHeader)
            content
        }
    }
}

// ---------------------------------------------------------------------- 1 truck

private struct TruckRowItem: Identifiable {
    let id: String
    let index: Int
    let truck: PyDict
}

struct TruckStepOne: View {
    @EnvironmentObject private var app: AppModel
    @State private var renameOpen: Bool = false
    /// The truck being renamed.
    @State private var renaming: String = ""
    @State private var newName: String = ""

    var body: some View {
        let trucks: JList<PyDict> = truckMaps(app.state.project, "trucks")
        TruckStep(1, "Truck", calm(false) { try TruckModel.truckStepDone(app.state) }) {
            if trucks.isEmpty() {
                Text("Choose the truck or trailer you are loading.")
                    .font(.sm)
                    .foregroundStyle(Color.faded)
                TruckWideButton(title: "Add truck", symbol: "plus", prominent: true) { app.store.openDialog("addTruck") }
            } else {
                list(trucks)
                TruckWideButton(title: "Add truck", symbol: "plus") { app.store.openDialog("addTruck") }
                if let truck = active {
                    TruckSummary(truck: truck)
                }
                if !app.state.truckProblems.isEmpty() {
                    Callout(.DANGER, TruckLogic.TRUCK_PROBLEMS_TITLE, TruckLogic.messages(app.state.truckProblems).a)
                }
            }
        }
        .alert("Rename truck", isPresented: $renameOpen) {
            TextField("Truck name", text: $newName)
            Button("Cancel", role: .cancel) { }
            Button("Rename") { rename() }
        }
    }

    private var active: PyDict? {
        return calmly { try Store.activeTruck(app.state) }
    }

    private func list(_ trucks: JList<PyDict>) -> some View {
        let items: [TruckRowItem] = trucks.a.enumerated().map { TruckRowItem(id: Docs.str($0.element, "id", ""), index: $0.offset, truck: $0.element) }
        let chosen: String = Docs.str(active, "id", "")
        let multi: Bool = calm(false) { try TruckModel.multi(app.state) }
        return VStack(spacing: 4) {
            ForEach(items) { item in
                TruckRow(truck: item.truck, id: item.id, current: item.id == chosen, multi: multi, index: item.index, total: items.count) {
                    newName = Docs.str(item.truck, "name", "")
                    renaming = item.id
                    renameOpen = true
                }
            }
        }
    }

    private func rename() {
        let trucks: JList<PyDict> = truckMaps(app.state.project, "trucks")
        if let truck = Docs.byKey(trucks, "id", renaming), let changed = TruckLogic.renamed(newName, truck, trucks) {
            app.store.updateTruck(changed)
        }
    }
}

/// One truck of the list: press to choose it, the menu for everything else.
struct TruckRow: View {
    @EnvironmentObject var app: AppModel
    let truck: PyDict
    let id: String
    let current: Bool
    let multi: Bool
    let index: Int
    let total: Int
    let rename: () -> Void

    var body: some View {
        HStack(spacing: 4) {
            choose
            menu
        }
        .padding(.leading, 10)
        .background(current ? Color.brand.opacity(0.12) : Color.clear, in: RoundedRectangle(cornerRadius: 6))
        .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(current ? Color.brand : Color.line).allowsHitTesting(false))
    }

    private var choose: some View {
        Button {
            app.store.setActiveTruck(id)
        } label: {
            HStack(spacing: 8) {
                TruckRadio(on: current)
                Text(Docs.str(truck, "name", ""))
                    .font(.smMedium)
                    .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                if multi {
                    Text(TruckLogic.positionText(index))
                        .font(.xs)
                        .monospacedDigit()
                        .foregroundStyle(Color.faded)
                }
            }
            .frame(minHeight: TruckSize.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help(TruckModel.rowTitle(multi))
        .accessibilityHint(TruckModel.rowTitle(multi))
        .accessibilityAddTraits(current ? .isSelected : [])
    }

    private var menu: some View {
        Menu {
            Button { app.store.openDialog("editTruck", id) } label: { Label("Edit dimensions…", systemImage: "pencil") }
            Button(action: rename) { Label("Rename", systemImage: "character.cursor.ibeam") }
            Button { app.store.duplicateTruck(id) } label: { Label("Duplicate", systemImage: "plus.square.on.square") }
            if TruckLogic.showsMoves(total) {
                Button { app.store.moveTruck(id, -1) } label: { Label("Load earlier", systemImage: "arrow.up") }
                    .disabled(!TruckLogic.canLoadEarlier(index))
                Button { app.store.moveTruck(id, 1) } label: { Label("Load later", systemImage: "arrow.down") }
                    .disabled(!TruckLogic.canLoadLater(index, total))
            }
            Divider()
            Button(role: .destructive) { app.store.removeTruck(id) } label: { Label("Remove", systemImage: "trash") }
        } label: {
            Image(systemName: "ellipsis")
                .foregroundStyle(Color.ink)
                .frame(minWidth: TruckSize.touch, minHeight: TruckSize.touch)
                .contentShape(Rectangle())
        }
        .menuIndicator(.hidden)
        .fixedSize()
        .accessibilityLabel(TruckLogic.truckMenuLabel(truck))
    }
}

/// The figures of the selected truck.
struct TruckSummary: View {
    @EnvironmentObject var app: AppModel
    let truck: PyDict

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            FactList(facts)
            Divider()
            Toggle("Verified dimensions", isOn: truckBinding(Docs.bool(truck, "verified")) { on in
                app.store.updateTruck(Docs.with(truck, "verified", on))
            })
            .font(.sm)
            if TruckLogic.showsUnverifiedNotice(truck) {
                Label(TruckModel.unverifiedNotice(truck), systemImage: Tone.WARNING.symbol)
                    .font(.xs)
                    .foregroundStyle(Tone.WARNING.color)
            }
            TruckWideButton(title: "Edit truck", symbol: "pencil") {
                app.store.openDialog("editTruck", Docs.str(truck, "id", ""))
            }
        }
        .padding(12)
        .panel()
    }

    private var facts: [FactItem] {
        return calm([]) {
            FactItem.of(try TruckLogic.truckFacts(truck, app.state.usableVolumeM3, app.lengthUnit, app.weightUnit))
        }
    }
}

// ---------------------------------------------------------------------- 2 freight

private struct TruckFreightFigures {
    let done: Bool
    let facts: [FactItem]
    let attention: Int
    let errors: Int
}

struct TruckStepTwo: View {
    let compact: Bool
    @EnvironmentObject private var app: AppModel
    @State private var memo = TruckMemo<TruckFreightFigures>()

    init(compact: Bool) {
        self.compact = compact
    }

    var body: some View {
        let figures: TruckFreightFigures = self.figures
        let has: Bool = !truckMaps(app.state.project, "lines").isEmpty()
        TruckStep(2, "Freight", figures.done) {
            TruckWideButton(title: TruckModel.importLabel(has), symbol: "square.and.arrow.down", prominent: !has) {
                app.store.chooseImportFile()
            }
            if !compact {
                TruckNote("or drop an .xlsx, .xls or .csv file anywhere in this window")
            }
            template
            if has {
                summary(figures)
            }
            TruckWideButton(title: TruckModel.viewFreightLabel(has), symbol: "tablecells") { app.store.openDialog("freight") }
        }
    }

    private var figures: TruckFreightFigures {
        let s: AppState = app.state
        let length: String = app.lengthUnit
        let weight: String = app.weightUnit
        return memo.get([truckObject(s.project, "lines"), s.lineProblems], length + "|" + weight) {
            let lines: JList<PyDict> = truckMaps(s.project, "lines")
            return TruckFreightFigures(
                done: calm(false) { try TruckModel.freightStepDone(s) },
                facts: calm([]) { FactItem.of(try TruckLogic.freightFacts(lines, length, weight)) },
                attention: calm(0) { try TruckModel.attention(s.lineProblems) },
                errors: calm(0) { try TruckModel.errors(s.lineProblems) })
        }
    }

    private var template: some View {
        HStack(spacing: 12) {
            Text("Download template:")
                .foregroundStyle(Color.faded)
            Button("Excel") { app.store.downloadTemplate("xlsx") }
                .frame(minWidth: TruckSize.touch, minHeight: TruckSize.touch)
                .accessibilityLabel("Download template, Excel")
            Button("CSV") { app.store.downloadTemplate("csv") }
                .frame(minWidth: TruckSize.touch, minHeight: TruckSize.touch)
                .accessibilityLabel("Download template, CSV")
        }
        .font(.sm)
        .buttonStyle(.words)
    }

    private func summary(_ figures: TruckFreightFigures) -> some View {
        let info: PyDict? = calmly { try Docs.map(app.state.project, "import_info") }
        return VStack(alignment: .leading, spacing: 10) {
            if let file = TruckModel.importInfoText(info) {
                Label(file, systemImage: "doc.text")
                    .font(.xs)
                    .foregroundStyle(Color.faded)
                    .lineLimit(2)
            }
            FactList(figures.facts)
            if figures.attention > 0 {
                Divider()
                Pill(TruckModel.attentionText(figures.attention), TruckLogic.attentionTone(figures.errors))
                if figures.errors > 0 {
                    Text(TruckModel.errorsText(figures.errors))
                        .font(.xs)
                        .foregroundStyle(Tone.DANGER.color)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .panel()
    }
}
