import SwiftUI
import WarehouseCubeKit

/// The Consolidation section: combine partial pallets box by box, or set whole pallets on each
/// other. A plan is a proposal until it is approved, and the pallets change only when the physical
/// transfers are confirmed.
struct ConsolidationScreen: View {
    @EnvironmentObject private var app: AppModel
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var sizeClass
    #endif
    /// What a narrow screen shows: "choose" or "plan".
    @State private var part = "choose"
    @State private var picked = JSet<String>()
    @State private var destination = ""
    @State private var target = ""

    var body: some View {
        GeometryReader { geo in
            if isWide(geo.size.width) {
                HStack(spacing: 0) {
                    choice(true)
                        .frame(width: 360)
                    Divider()
                    plan(true)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            } else {
                narrow
            }
        }
        .background(Color.page)
        .onChange(of: app.state.consolidationId) { id in
            if id != nil {
                part = "plan"
            }
        }
    }

    private func isWide(_ width: CGFloat) -> Bool {
        #if os(iOS)
        return sizeClass == .regular && width >= 720
        #else
        return width >= 720
        #endif
    }

    private var narrow: some View {
        VStack(spacing: 0) {
            Picker("Part of the screen", selection: $part) {
                Text("Pallets").tag("choose")
                Text("Plan").tag("plan")
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .padding(12)
            if part == "plan" {
                plan(false)
            } else {
                choice(false)
            }
        }
    }

    private func choice(_ wide: Bool) -> some View {
        ConsolidationChoice(picked: $picked, destination: $destination, target: $target, showsError: !wide)
    }

    private func plan(_ wide: Bool) -> some View {
        ConsolidationPlans(wide: wide)
    }
}

// ---------------------------------------------------------------------- what to consolidate, and how

/// The settings and the pallets to choose; the button that starts stays in sight below them.
struct ConsolidationChoice: View {
    @EnvironmentObject private var app: AppModel
    @Binding var picked: JSet<String>
    @Binding var destination: String
    @Binding var target: String
    let showsError: Bool

    var body: some View {
        let views: PyList = calm(PyList()) { try ConsolidationModel.views(app.state.wh) }
        let shown: PyList = calm(PyList()) { try ConsolidationModel.shown(views, destination) }
        let eligible: PyList = calm(PyList()) { try ConsolidationModel.eligible(shown) }
        let chosen: JList<String> = calm(JList<String>()) { try ConsolidationModel.chosen(eligible, picked) }
        VStack(spacing: 0) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 10) {
                    if showsError {
                        PalletErrorNote()
                    }
                    ConsolidationSettings(target: $target)
                    head(views, eligible, chosen)
                    rows(shown)
                    PalletSafetyNote()
                }
                .padding(12)
            }
            Divider()
            ConsolidationStart(chosen: chosen, target: target)
        }
    }

    @ViewBuilder private func head(_ views: PyList, _ eligible: PyList, _ chosen: JList<String>) -> some View {
        let destinations: JList<String> = calm(JList<String>()) { try ConsolidationModel.destinations(views) }
        VStack(alignment: .leading, spacing: 6) {
            PalletFlow {
                Text("Pallets to consolidate")
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
                PalletButton(ConsolidationModel.pickAllText(chosen.size(), eligible.size())) {
                    let all: JList<String> = calm(JList<String>()) { try ConsolidationModel.pickAll(chosen.size(), eligible) }
                    picked = JSet<String>(all)
                }
                .disabled(eligible.isEmpty())
            }
            if destinations.size() > 1 {
                PalletChoice(name: "Destination", options: PalletsLogic.destinationOptions(destinations).a, value: destination) { wanted in
                    destination = wanted
                    picked = JSet<String>()
                }
            }
        }
        .padding(.top, 6)
    }

    @ViewBuilder private func rows(_ shown: PyList) -> some View {
        if shown.isEmpty() {
            Text(PalletsLogic.NO_BOXES)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .padding(.vertical, 16)
                .frame(maxWidth: .infinity)
        }
        ForEach(PalletEntry.of(shown)) { row in
            ConsolidationPalletRow(label: row.id, view: row.view, picked: picked.contains(row.id), lengthUnit: app.lengthUnit) {
                picked = PalletsLogic.toggle(picked, row.id)
            }
        }
    }
}

/// One pallet to choose, or why it cannot be chosen.
struct ConsolidationPalletRow: View {
    let label: String
    let view: PyDict
    let picked: Bool
    let lengthUnit: String
    let toggle: () -> Void

    var body: some View {
        let reason: String = calm("") { try Vals.str(view, "eligible") }
        let packing: String? = Docs.str(view, "packing_status")
        Button(action: toggle) {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: reason.isEmpty ? (picked ? "checkmark.square.fill" : "square") : "square.slash")
                    .font(.title3)
                    .foregroundStyle(picked && reason.isEmpty ? Color.accentColor : Color.secondary)
                VStack(alignment: .leading, spacing: 3) {
                    PalletFlow(spacing: 6) {
                        Text(label)
                            .font(.subheadline.weight(.semibold))
                        Pill(PackingPill.text(packing), PackingPill.tone(packing))
                    }
                    Text(calm("") { try ConsolidationModel.rowSummary(view, lengthUnit) })
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    if !reason.isEmpty {
                        Label(reason, systemImage: Tone.WARNING.symbol)
                            .font(.caption)
                            .foregroundStyle(Tone.WARNING.color)
                    }
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .padding(10)
            .frame(minHeight: 44)
            .background(Color.card, in: RoundedRectangle(cornerRadius: 10))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!reason.isEmpty)
        .accessibilityLabel("Select " + label)
        .accessibilityValue(!reason.isEmpty ? reason : picked ? "Ticked" : "Not ticked")
    }
}

/// How the pallets are consolidated.
struct ConsolidationSettings: View {
    @EnvironmentObject private var app: AppModel
    @Binding var target: String

    var body: some View {
        let settings: PyDict? = calmly { try Docs.map(app.state.project, "pallet_settings") }
        let strategies: PyList = calm(PyList()) { try Docs.list(app.state.boot, "consolidation_strategies") }
        let words: String = calm("") { try PalletsLogic.strategyWords(strategies, settings) }
        Card("How") {
            VStack(alignment: .leading, spacing: 4) {
                PalletChoice(name: "Strategy", options: calm([]) { try PalletsLogic.strategyOptions(strategies).a },
                             value: calm("") { try Vals.str(settings, "strategy") }) { key in
                    change { Docs.of("strategy", key) }
                }
                if !words.isEmpty {
                    Text(words)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            HStack(spacing: 8) {
                Text("Target number of pallets")
                    .font(.subheadline)
                Spacer(minLength: 0)
                TextField("none", text: $target)
                    .textFieldStyle(.roundedBorder)
                    .palletNumberKeys()
                    .frame(width: 80)
                    .accessibilityLabel("Target number of pallets")
            }
            Toggle("Allow different destinations on one pallet", isOn: flag("allow_mixed_destinations", settings))
                .font(.subheadline)
            Toggle("Keep orders on separate pallets", isOn: flag("keep_orders_separate", settings))
                .font(.subheadline)
        }
    }

    private func flag(_ key: String, _ settings: PyDict?) -> Binding<Bool> {
        Binding<Bool>(get: { Vals.truthy(settings, key) }, set: { on in
            change { Docs.of(key, on) }
        })
    }

    private func change(_ patch: () throws -> PyDict) {
        app.palletAct(true, { try PalletsLogic.settingsAction(patch()) })
    }
}

/// The button that starts the calculation, and its progress while it runs.
struct ConsolidationStart: View {
    @EnvironmentObject private var app: AppModel
    let chosen: JList<String>
    let target: String

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let job = app.state.whJob {
                JobBar(title: calm("") { try PlannerLogic.jobText(job) }, fraction: Docs.num(job.status, "progress"),
                       cancelling: job.cancelling, cancel: { app.store.cancelWhJob() })
            } else {
                if chosen.size() < 2 {
                    Text(PalletsLogic.AT_LEAST_TWO)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Button(action: start) {
                    Label(calm("Consolidate Pallets") { try ConsolidationModel.consolidateText(chosen.size()) }, systemImage: "arrow.triangle.merge")
                        .frame(maxWidth: .infinity, minHeight: 30)
                }
                .buttonStyle(.borderedProminent)
                .disabled(PalletsLogic.consolidateDisabled(chosen.size(), app.state.whJob != nil, app.state.whBusy))
            }
        }
        .padding(12)
        .background(Color.card)
    }

    private func start() {
        let request: PyDict? = calmly {
            let settings: PyDict? = try Docs.map(app.state.project, "pallet_settings")
            return try ConsolidationModel.request(chosen, settings?.get("strategy"), target)
        }
        if let r = request {
            app.store.startWhJob("consolidate", r)
        }
    }
}
