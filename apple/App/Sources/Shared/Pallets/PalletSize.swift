import SwiftUI
import WarehouseCubeKit

// The size of the pallets: always shown, with the usual one from the start, and changed only when needed.

/// The size every pallet has that was given none of its own.
struct PalletSizeCard: View {
    @EnvironmentObject private var app: AppModel
    @State private var refused = 0

    var body: some View {
        let settings: PyDict? = calmly { try Docs.map(app.state.project, "pallet_settings") }
        PalletSizeEditor(title: "Pallet size", base: settings, note: "Used for every pallet. One pallet can be changed on its own page.",
                         editable: true, refused: refused, set: set) {
            EmptyView()
        }
    }

    private func set(_ values: PyDict) {
        PlannerDoing.set(app.store, $refused) { values }
    }
}

/// The size of one pallet: that of all pallets, or its own.
struct PalletOwnSize: View {
    @EnvironmentObject private var app: AppModel
    @State private var refused = 0
    @State private var waiting = PalletMeasureWaiting()

    let label: String
    let view: PyDict
    let pallet: PyDict

    var body: some View {
        let own: Bool = calm(false) { try PalletSize.own(pallet) }
        let base: PyDict? = calmly { try Docs.map(view, "base") }
        PalletSizeEditor(title: "Pallet size", base: base, note: own ? "Only this pallet has this size." : "The same as all pallets.",
                         editable: PalletsLogic.measurable(view), refused: refused, set: set) {
            if own {
                PalletButton("Same as all pallets", "arrow.uturn.backward") {
                    app.palletAct(true, { try PalletsLogic.patchAction(label, PalletSize.sharedPatch()) })
                }
                .disabled(app.state.whBusy)
            }
        }
    }

    /// A patch holds the whole size, so it carries the changes that are still on their way.
    private func set(_ values: PyDict) {
        let keys: [String] = ["length_cm", "width_cm", "deck_height_cm", "max_height_cm"].filter { Docs.num(values, $0) != nil }
        let numbers: [Int] = keys.map { waiting.add(label, $0, Docs.num(values, $0)) }
        let held: PalletMeasureWaiting = waiting
        var all = PyDict()
        for e in held.of(label) {
            all = Docs.with(all, e.key, e.value)
        }
        guard let action: PyDict = calmly({ try PalletsLogic.patchAction(label, PalletSize.ownPatch(pallet, all)) }) else {
            numbers.forEach { held.remove($0) }
            return
        }
        app.palletAct(true, { action }) { done in
            numbers.forEach { held.remove($0) }
            if !done {
                refused += 1
            }
        }
    }
}

/// Says the size, and opens to change it.
private struct PalletSizeEditor<More: View>: View {
    @EnvironmentObject private var app: AppModel
    @State private var open = PalletSizeEditor.startsOpen

    let title: String
    let base: PyDict?
    let note: String
    let editable: Bool
    let refused: Int
    let set: (PyDict) -> Void
    @ViewBuilder let more: () -> More

    private static var startsOpen: Bool {
        #if DEBUG
        return Look.value("SIZE") != nil
        #else
        return false
        #endif
    }

    var body: some View {
        Card {
            HStack(alignment: .center, spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .font(.xsMedium)
                        .foregroundStyle(Color.faded)
                    Text(calm("") { try PalletSize.words(base, app.lengthUnit) })
                        .font(.heading)
                    Text(calm("") { try PalletSize.heightWords(base, app.lengthUnit) })
                        .font(.xs)
                        .foregroundStyle(Color.faded)
                }
                .accessibilityElement(children: .combine)
                Spacer(minLength: 0)
                if editable {
                    PalletButton(open ? "Done" : "Change", open ? nil : "pencil") {
                        if open {
                            PlannerDoing.leaveFields()
                        }
                        open.toggle()
                    }
                    .fixedSize()
                    .accessibilityLabel(open ? "Done with the pallet size" : "Change the pallet size")
                }
            }
            if editable && open {
                fields
            }
            Text(note)
                .font(.xs)
                .foregroundStyle(Color.faded)
                .fixedSize(horizontal: false, vertical: true)
            if editable {
                more()
            }
        }
    }

    private var fields: some View {
        VStack(alignment: .leading, spacing: 12) {
            PalletChoice(name: "Standard sizes", options: calm([]) { try PalletSize.options(base, app.lengthUnit) },
                         value: PalletSize.choice(base)) { key in
                if let values: PyDict = calmly({ try PalletSize.patch(key) }) {
                    set(values)
                }
            }
            PlannerFieldGrid {
                field("Length", "length_cm", true)
                field("Width", "width_cm", true)
                field("Pallet height (deck)", "deck_height_cm", false)
                field("Max loaded height", "max_height_cm", true)
            }
        }
    }

    private func field(_ name: String, _ key: String, _ needed: Bool) -> some View {
        PlannerUnitField(name: name, quantity: .length, value: Docs.num(base, key), unit: app.lengthUnit, required: needed, refused: refused) { v in
            if let values: PyDict = calmly({ try needed ? PlannerLogic.requiredPatch(key, v) : PlannerLogic.zeroPatch(key, v) }) {
                set(values)
            }
        }
    }
}
