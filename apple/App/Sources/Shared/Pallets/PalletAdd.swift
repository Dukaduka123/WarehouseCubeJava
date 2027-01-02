import SwiftUI
import WarehouseCubeKit

/// Putting boxes on a pallet: boxes of an order, of the freight list or of another pallet, or a new box.
/// On a pallet that is already on the truck too: then it is recorded as added by hand.
struct PalletAdd: View {
    private enum Way {
        case none
        case pick
        case new
    }

    @EnvironmentObject private var app: AppModel
    @State private var way = Way.none
    @State private var choosing = false
    /// The boxes chosen, by the id of their source.
    @State private var chosen: String? = nil
    @State private var count = ""
    @State private var order = ""
    @State private var typed = PalletBoxes.Typed()
    /// Adding was tried: from then on it is said what is missing.
    @State private var tried = false

    let label: String
    let view: PyDict

    private var onTruck: Bool { PalletsLogic.locked(view) }

    var body: some View {
        let sources: [PalletBoxes.Source] = calm([]) { try PalletBoxes.sources(app.state.project, label) }
        Card("Add boxes") {
            switch way {
            case .none:
                ways(sources)
            case .pick:
                if let source = sources.first(where: { $0.id == chosen }) {
                    picked(source)
                } else {
                    ways(sources)
                }
            case .new:
                form
            }
            if onTruck {
                Text("This pallet is on the truck. Boxes added here are recorded as added by hand, and the pallet stays loaded.")
                    .font(.xs)
                    .foregroundStyle(Color.faded)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        // the list is made here from what is there now, not kept from an earlier tap
        .sheet(isPresented: $choosing) {
            PalletBoxPicker(sources: sources) { source in
                take(source)
            }
        }
        #if DEBUG
        .onAppear(perform: look)
        #endif
    }

    private func ways(_ sources: [PalletBoxes.Source]) -> some View {
        let found: [PalletBoxes.Source] = PalletBoxes.ofOrder(sources, order)
        return VStack(alignment: .leading, spacing: 8) {
            Labeled("Order number") {
                TextField("Type the order number", text: $order)
                    .textFieldStyle(ThemeField())
                    .autocorrectionDisabled()
                    .accessibilityLabel("Order number")
            }
            ForEach(found.prefix(8)) { source in
                Button { take(source) } label: {
                    HStack(spacing: 8) {
                        PalletSourceWords(source: source)
                        Image(systemName: "plus").foregroundStyle(Color.brand)
                    }
                    .padding(.vertical, 6)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                Divider()
            }
            if let words = said(found) {
                Text(words)
                    .font(.xs)
                    .foregroundStyle(Color.faded)
                    .fixedSize(horizontal: false, vertical: true)
            }
            PalletFlow {
                if !sources.isEmpty {
                    PalletButton("Pick boxes", "shippingbox", .main) { choosing = true }
                }
                PalletButton("New box", "plus", sources.isEmpty ? .main : .plain) {
                    typed.order = order
                    tried = false
                    way = .new
                }
            }
            Text(sources.isEmpty ? "There are no other boxes in the freight list. Enter a new box here."
                    : "Pick from the freight list or from another pallet, or enter a new box.")
                .font(.xs)
                .foregroundStyle(Color.faded)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    // ------------------------------------------------------------------ boxes that are there

    private func take(_ source: PalletBoxes.Source) {
        PlannerDoing.leaveFields()
        chosen = source.id
        count = String(source.count)
        way = .pick
    }

    /// What is said below the boxes of the typed order.
    private func said(_ found: [PalletBoxes.Source]) -> String? {
        if order.trimmingCharacters(in: .whitespaces).isEmpty {
            return nil
        }
        if found.isEmpty {
            return "No boxes of this order can be added. Tap New box to enter one for it."
        }
        return found.count > 8 ? String(found.count - 8) + " more. Type more of the order number, or tap Pick boxes." : nil
    }

    private func picked(_ source: PalletBoxes.Source) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            PalletSourceWords(source: source)
            PalletFlow {
                TextField("Boxes", text: $count)
                    .textFieldStyle(ThemeField())
                    .palletNumberKeys()
                    .frame(width: 88)
                    .onSubmit { put(source) }
                    .accessibilityLabel("Number of boxes")
                PalletButton(source.from == nil ? "Add" : "Move here", "plus", .main) { put(source) }
                    .disabled(app.state.whBusy || calmly { try Vals.boxCount(count) } == nil)
                PalletButton("Cancel") { way = .none }
            }
        }
    }

    private func put(_ source: PalletBoxes.Source) {
        PlannerDoing.leaveFields()
        app.palletAct(false, { try PalletBoxes.action(label, source, count, onTruck) }) { done in
            if done {
                way = .none
            }
        }
    }

    // ------------------------------------------------------------------ a new box

    private var form: some View {
        let problem: String? = calmly { try PalletBoxes.problem(typed) }
        return VStack(alignment: .leading, spacing: 12) {
            Labeled("Order number") {
                TextField("Order number", text: $typed.order, prompt: Text(""))
                    .textFieldStyle(ThemeField())
                    .autocorrectionDisabled()
            }
            Labeled("Name or SKU") {
                TextField("Box", text: $typed.name)
                    .textFieldStyle(ThemeField())
                    .autocorrectionDisabled()
            }
            PlannerFieldGrid {
                number("Length (" + app.lengthUnit + ")", $typed.length)
                number("Width (" + app.lengthUnit + ")", $typed.width)
                number("Height (" + app.lengthUnit + ")", $typed.height)
                number("Weight of one (" + app.weightUnit + ")", $typed.weight)
                number("How many", $typed.count)
            }
            if tried, let words = problem {
                Label(words, systemImage: Tone.DANGER.symbol)
                    .font(.xs)
                    .foregroundStyle(Tone.DANGER.color)
            }
            PalletFlow {
                PalletButton("Add to the pallet", "plus", .main) { add() }
                    .disabled(app.state.whBusy)
                PalletButton("Cancel") { way = .none }
            }
            Text("The weight can stay empty. The box is added to the freight list too.")
                .font(.xs)
                .foregroundStyle(Color.faded)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func number(_ name: String, _ text: Binding<String>) -> some View {
        Labeled(name) {
            TextField(name, text: text, prompt: Text(""))
                .textFieldStyle(ThemeField())
                .multilineTextAlignment(.trailing)
                .palletNumberKeys()
                .accessibilityLabel(name)
        }
    }

    private func add() {
        tried = true
        let own: String = Docs.str(view, "destination", "")
        let to: String = calmly { try PalletBoxes.destination(app.state.project, typed.order) } ?? own
        guard let line: PyDict = calmly({ try PalletBoxes.line(typed, to, app.lengthUnit, app.weightUnit) }) else {
            return
        }
        PlannerDoing.leaveFields()
        app.store.addNewBoxes(label, line, onTruck).thenRun { done in
            if done {
                typed = PalletBoxes.Typed()
                tried = false
                way = .none
            }
        }
    }

    #if DEBUG
    /// For the pictures of the simulator: what a hand would tap and type.
    private func look() {
        if Look.boxesDone {
            return
        }
        Look.boxesDone = true
        switch Look.value("BOXES") {
        case "pick":
            choosing = true
        case "order":
            order = "TEST-1"
        case "move":
            let all: [PalletBoxes.Source] = calm([]) { try PalletBoxes.sources(app.state.project, label) }
            if let first = PalletBoxes.ofOrder(all, "TEST-1").first {
                take(first)
                count = "1"
                DispatchQueue.main.asyncAfter(deadline: .now() + .seconds(2)) { put(first) }
            }
        case "picked":
            let all: [PalletBoxes.Source] = calm([]) { try PalletBoxes.sources(app.state.project, label) }
            chosen = all.first?.id
            count = "3"
            way = .pick
        case "new", "put":
            typed.order = "TEST-1"
            typed.name = "Lamps"
            typed.length = "20"
            typed.width = "16"
            typed.height = "12"
            typed.weight = "18"
            typed.count = "10"
            way = .new
            if Look.value("BOXES") == "put" {
                DispatchQueue.main.asyncAfter(deadline: .now() + .seconds(2)) { add() }
            }
        default:
            break
        }
    }
    #endif
}

/// Boxes that can be put on a pallet: what they are and where they stand.
struct PalletSourceWords: View {
    let source: PalletBoxes.Source

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(source.name)
                .font(.smMedium)
                .lineLimit(2)
            Text(source.place)
                .font(.xs)
                .foregroundStyle(Color.faded)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// The boxes to choose from. A list with a search, since a manifest can have thousands of lines.
struct PalletBoxPicker: View {
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    let sources: [PalletBoxes.Source]
    let pick: (PalletBoxes.Source) -> Void

    var body: some View {
        let found: [PalletBoxes.Source] = shown
        NavigationStack {
            List {
                part("On no pallet", found.filter { $0.from == nil })
                part("On another pallet", found.filter { $0.from != nil })
            }
            .listGround()
            .searchable(text: $query)
            .navigationTitle("Boxes to add")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 420)
        #endif
    }

    @ViewBuilder private func part(_ title: String, _ list: [PalletBoxes.Source]) -> some View {
        if !list.isEmpty {
            Section(title) {
                ForEach(list) { source in
                    Button {
                        pick(source)
                        dismiss()
                    } label: {
                        PalletSourceWords(source: source)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .listRowBackground(Color.card)
                }
            }
        }
    }

    private var shown: [PalletBoxes.Source] {
        let wanted: String = calm("") { try Vals.key(query) }
        if wanted.isEmpty {
            return sources
        }
        return sources.filter { Vals.lower($0.name + " " + $0.place).contains(wanted) }
    }
}
