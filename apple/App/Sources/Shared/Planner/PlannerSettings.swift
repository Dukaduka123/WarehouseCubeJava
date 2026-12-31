import SwiftUI
import WarehouseCubeKit

/// The truck the plan is for.
struct PlannerTruckCard: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        if let truck: PyDict = calmly({ try Store.activeTruck(app.state) }) {
            Card("Truck") {
                VStack(alignment: .leading, spacing: 2) {
                    Text(Docs.str(truck, "name", ""))
                        .font(.subheadline.weight(.medium))
                    Text(calm("") { try PlannerModel.truckLine(truck, app.lengthUnit, app.weightUnit) })
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
        } else {
            Callout(.WARNING, "No truck yet.") {
                Button("Add one in the Truck section.") { app.store.setSection("truck") }
            }
        }
    }
}

/// Plan by truck or by packed status.
struct PlannerModeCard: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        Card("Planning mode") {
            PlannerChoice(title: "Plan by Truck", words: PlannerLogic.BY_TRUCK_WORDS, chosen: mode == "by_truck") {
                choose("by_truck", nil)
            }
            PlannerChoice(title: "Plan by Packed Status", words: PlannerLogic.BY_PACKED_WORDS, chosen: mode == "by_packed") {
                choose("by_packed", nil)
            }
            if PlannerLogic.reserveShown(load) {
                Toggle(isOn: reserve) {
                    PlannerToggleWords(title: "Reserve Space for Incoming Freight", words: PlannerLogic.RESERVE_WORDS, warning: false)
                }
            }
            if let totals: PyDict = calmly({ try Docs.map(app.state.wh, "totals") }) {
                Text(calm("") { try PlannerModel.counts(totals) })
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var load: PyDict? {
        calmly { try Docs.map(app.state.project, "load") }
    }

    private var mode: String {
        Docs.str(load, "mode", "")
    }

    private var reserve: Binding<Bool> {
        Binding(get: { Vals.truthy(load, "reserve") }, set: { choose("by_packed", $0) })
    }

    private func choose(_ m: String, _ reserveNow: Bool?) {
        if let action: PyDict = calmly({ try PlannerLogic.modeAction(load, m, reserveNow) }) {
            app.store.whAct(action, true)
        }
    }
}

struct PlannerToggleWords: View {
    let title: String
    let words: String
    let warning: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.subheadline)
            Text(words)
                .font(.caption)
                .foregroundStyle(warning ? Tone.WARNING.color : Color.secondary)
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// Which pallets may stand on which.
struct PlannerStackingCard: View {
    @EnvironmentObject private var app: AppModel
    @State private var refused = 0

    var body: some View {
        Card("Stacking") {
            Picker("Stacking", selection: mode) {
                ForEach(Array(options.enumerated()), id: \.element.value) { item in
                    Text(item.element.label).tag(item.element.value)
                }
            }
            .labelsHidden()
            .pickerStyle(.menu)
            Text(calm("") { try PlannerLogic.stackWords(app.state.boot, settings) })
                .font(.caption)
                .foregroundStyle(.secondary)
            if PlannerLogic.stacksShown(settings) {
                Toggle("Stack only pallets of one destination", isOn: flag("stack_same_destination"))
                    .font(.subheadline)
                Toggle(isOn: flag("allow_unverified_stacks")) {
                    PlannerToggleWords(title: "Allow unverified stacks", words: PlannerLogic.UNVERIFIED_WORDS, warning: true)
                }
                PlannerUnitField(name: "Clearance above a stack", quantity: .length, value: Docs.num(settings, "stack_clearance_cm"),
                                 unit: app.lengthUnit, refused: refused) { v in
                    PlannerDoing.set(app.store, $refused) { try PlannerLogic.zeroPatch("stack_clearance_cm", v) }
                }
            }
        }
    }

    private var settings: PyDict? {
        calmly { try Docs.map(app.state.project, "pallet_settings") }
    }

    private var options: [PalletsLogic.Option] {
        calm([]) { try PlannerLogic.stackOptions(app.state.boot).a }
    }

    private var mode: Binding<String> {
        Binding(get: { Docs.str(settings, "stack_mode", "") }, set: { now in
            PlannerDoing.set(app.store, $refused) { Docs.of("stack_mode", now) }
        })
    }

    private func flag(_ key: String) -> Binding<Bool> {
        Binding(get: { Vals.truthy(settings, key) }, set: { now in
            PlannerDoing.set(app.store, $refused) { Docs.of(key, now) }
        })
    }
}

/// The volume the plan is compared with.
struct PlannerGoalCard: View {
    @EnvironmentObject private var app: AppModel
    @State private var refused = 0

    var body: some View {
        Card("Volume goal for a truck") {
            HStack(spacing: 8) {
                CommitField("Volume goal", stored, decimal: true) { typed in
                    PlannerDoing.set(app.store, $refused) { try PlannerLogic.goalPatch(typed, settings, app.lengthUnit) }
                }
                .frame(width: 112)
                Text(calm("") { try PlannerLogic.goalUnit(app.lengthUnit) })
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            Text(PlannerLogic.GOAL_WORDS)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }

    private var settings: PyDict? {
        calmly { try Docs.map(app.state.project, "pallet_settings") }
    }

    private var stored: String {
        calm("") { try PlannerModel.goalText(Docs.num(settings, "volume_goal_m3"), app.lengthUnit) }
    }
}

/// From which gap on an airbag is suggested, and how much one fills.
struct PlannerAirbagCard: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var airbags = PlannerAirbags.shared

    var body: some View {
        let unit: String = app.lengthUnit
        return Card("Airbags") {
            PlannerFieldGrid {
                PlannerUnitField(name: "Airbag from gap", quantity: .length, value: airbags.minCm(unit), unit: unit, required: true) { v in
                    airbags.typeMin(v, unit)
                }
                PlannerUnitField(name: "up to", quantity: .length, value: airbags.maxCm(unit), unit: unit, required: true,
                                 error: airbags.error(unit)) { v in
                    airbags.typeMax(v, unit)
                }
            }
            Text(PlannerModel.AIRBAG_HELP)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }
}

/// The size and the limits of a pallet, and of the equipment that lifts it.
struct PlannerTypeCard: View {
    @EnvironmentObject private var app: AppModel
    @State private var refused = 0

    var body: some View {
        Card("Pallet type") {
            PlannerFieldGrid {
                sizes
                limits
            }
        }
    }

    @ViewBuilder private var sizes: some View {
        needed("Length", "length_cm")
        needed("Width", "width_cm")
        PlannerUnitField(name: "Pallet height (deck)", quantity: .length, value: number("deck_height_cm"), unit: app.lengthUnit,
                         refused: refused) { v in
            PlannerDoing.set(app.store, $refused) { try PlannerLogic.zeroPatch("deck_height_cm", v) }
        }
        needed("Max loaded height", "max_height_cm")
    }

    @ViewBuilder private var limits: some View {
        unlimited("Pallet weight (tare)", "tare_kg", .weight, calmly { try PlannerLogic.tareHint(settings) })
        unlimited("Max gross weight", "max_gross_kg", .weight, nil)
        unlimited("Equipment lifts up to", "equipment_max_kg", .weight, nil)
        unlimited("Equipment lift height", "equipment_lift_height_cm", .length, nil)
    }

    private var settings: PyDict? {
        calmly { try Docs.map(app.state.project, "pallet_settings") }
    }

    private func number(_ key: String) -> Double? {
        Docs.num(settings, key)
    }

    private func needed(_ name: String, _ key: String) -> some View {
        PlannerUnitField(name: name, quantity: .length, value: number(key), unit: app.lengthUnit, required: true, refused: refused) { v in
            PlannerDoing.set(app.store, $refused) { try PlannerLogic.requiredPatch(key, v) }
        }
    }

    private func unlimited(_ name: String, _ key: String, _ quantity: PlannerUnitField.Quantity, _ hint: String?) -> some View {
        PlannerUnitField(name: name, quantity: quantity, value: number(key), unit: quantity == .length ? app.lengthUnit : app.weightUnit,
                         hint: hint, refused: refused) { v in
            PlannerDoing.set(app.store, $refused) { try PlannerLogic.optionalPatch(key, v) }
        }
    }
}

/// The button that plans, the calculation while it runs, and the note about safety.
struct PlannerPlanBar: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let job: WhJob = app.state.whJob {
                JobBar(title: calm("Planning the load…") { try PlannerLogic.jobText(job) }, fraction: Docs.num(job.status, "progress"),
                       cancelling: job.cancelling, cancel: { app.store.cancelWhJob() })
            }
            Button(action: plan) {
                Label(calm("Plan the load") { try PlannerLogic.planText(load) }, systemImage: "wand.and.stars")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(disabled)
            PlannerSafetyNote()
        }
    }

    private var load: PyDict? {
        calmly { try Docs.map(app.state.project, "load") }
    }

    private var disabled: Bool {
        let truck: PyDict? = calmly { try Store.activeTruck(app.state) }
        return PlannerLogic.planDisabled(truck, app.state.whJob != nil, app.state.whBusy)
    }

    private func plan() {
        PlannerDoing.leaveFields()
        PlannerDoing.plan(app.store)
    }
}
