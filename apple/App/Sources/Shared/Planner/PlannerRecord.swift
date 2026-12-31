import SwiftUI
import WarehouseCubeKit

/// What a plan is, whether it passed the checks, and the decision about it.
struct PlannerHeadCard: View {
    @EnvironmentObject private var app: AppModel
    let record: PyDict
    let pending: Bool
    @Binding var reason: String

    var body: some View {
        Card {
            PlannerPills(pills: calm([]) { try PlannerLogic.headPills(record, pending).a })
            Text(Docs.str(record, "statement", ""))
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
            Text(calm("") { try PlannerModel.modeLine(record) })
                .font(.caption)
                .foregroundStyle(.secondary)
            if pending {
                difference
                decision
            } else {
                PlannerFlow(spacing: 8) {
                    Button("Go to Loading Mode") { app.store.setSection("loading") }
                        .buttonStyle(.borderedProminent)
                    Button {
                        app.store.printPallets("loading")
                    } label: {
                        Label("Print the steps", systemImage: "printer")
                    }
                    .buttonStyle(.bordered)
                }
            }
        }
    }

    @ViewBuilder private var difference: some View {
        if let summary: String = calmly({ try PlannerLogic.diffSummary(record) }) {
            let changes: [JList<String>] = calm([]) { try PlannerLogic.diffChanges(record).a }
            VStack(alignment: .leading, spacing: 6) {
                Text(summary)
                    .font(.subheadline.weight(.medium))
                    .fixedSize(horizontal: false, vertical: true)
                if changes.count > 8 {
                    DisclosureGroup("All changes (" + String(changes.count) + ")") {
                        PlannerNamedLines(lines: changes, font: .caption)
                            .padding(.top, 4)
                    }
                    .font(.subheadline)
                } else if !changes.isEmpty {
                    PlannerNamedLines(lines: changes, font: .caption)
                }
                if let stay: String = calmly({ try PlannerLogic.stayText(record) }) {
                    Text(stay)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .overlay {
                RoundedRectangle(cornerRadius: 8)
                    .strokeBorder(Color.secondary.opacity(0.3))
            }
        }
    }

    private var decision: some View {
        let busy: Bool = app.state.whBusy
        return VStack(alignment: .leading, spacing: 10) {
            TextField("Reason for this version (optional)", text: $reason)
                .textFieldStyle(.roundedBorder)
                .accessibilityLabel("Reason")
            HStack(spacing: 8) {
                Button {
                    act { try PlannerLogic.approveAction(reason) }
                } label: {
                    Text("Approve this plan")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .disabled(calm(true) { try PlannerLogic.approveDisabled(record, busy) })
                Button("Reject") {
                    act { try PlannerLogic.rejectAction() }
                }
                .buttonStyle(.bordered)
                .disabled(busy)
            }
            .controlSize(.large)
        }
    }

    private func act(_ make: () throws -> PyDict) {
        PlannerDoing.leaveFields()
        if let action: PyDict = calmly(make) {
            app.store.whAct(action)
        }
    }
}

/// The trailer with the pallets of the plan.
struct PlannerTrailer: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var airbags = PlannerAirbags.shared
    let record: PyDict
    @Binding var selected: String?

    var body: some View {
        PalletTrailerView(record, pallets, nil, step, nil) { picked in
            selected = PlannerDoing.label(record, picked)
        }
        .airbags(bags)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private var pallets: PyList {
        calm(PyList()) { try Docs.list(app.state.project, "pallets") }
    }

    private var step: Int? {
        calmly { try PalletScene.stepOf(record, selected) }
    }

    private var bags: JList<PyDict>? {
        guard let found: PyDict = airbags.of(record) else {
            return nil
        }
        return calmly { try Docs.maps(found, "bags") }
    }
}

/// The figures, the checks and the warnings of a plan.
struct PlannerResult: View {
    let record: PyDict
    let airbags: PyDict?
    let lengthUnit: String
    let weightUnit: String

    var body: some View {
        PlannerSection("Result") {
            TileGrid(140) {
                ForEach(Array(figures.enumerated()), id: \.offset) { item in
                    FigureTile(item.element.label, item.element.value, item.element.note, item.element.tone)
                }
            }
            PlannerWarnings(plan: plan, limit: 6)
            Card("Checks") {
                VStack(alignment: .leading, spacing: 4) {
                    ForEach(Array(checks.enumerated()), id: \.offset) { item in
                        check(item.element)
                    }
                }
                ForEach(Array(notes.enumerated()), id: \.offset) { item in
                    Text(item.element)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private var plan: PyDict? {
        calmly { try Docs.map(record, "plan") }
    }

    private var figures: [PlannerModel.Figure] {
        calm([]) { try PlannerLogic.figures(record, airbags, lengthUnit, weightUnit).a }
    }

    private var checks: [PlannerModel.CheckLine] {
        calm([]) { try PlannerModel.checks(record).a }
    }

    private var notes: [String] {
        calm([]) { try Vals.texts(record, "notes").a }
    }

    private func check(_ c: PlannerModel.CheckLine) -> some View {
        let color: Color = c.kind == "danger" ? Tone.DANGER.color : c.kind == "warning" ? Tone.WARNING.color : Color.secondary
        return Text(c.text)
            .font(c.kind == "danger" ? Font.caption.weight(.medium) : Font.caption)
            .foregroundStyle(color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// The first warnings of a plan.
struct PlannerWarnings: View {
    let plan: PyDict?
    let limit: Int

    var body: some View {
        ForEach(Array(warnings.enumerated()), id: \.offset) { item in
            Callout(PlannerModel.warningTone(item.element), "", [Docs.str(item.element, "message", "")])
        }
    }

    private var warnings: [PyDict] {
        calm([]) { try Py.maps(PlannerModel.warnings(Docs.list(plan, "warnings"), limit)).a }
    }
}

/// What was left out, and why.
struct PlannerLeftOut: View {
    let record: PyDict

    var body: some View {
        if calm(false, { try PlannerModel.hasLeftOut(record) }) {
            Card("Left out, and why") {
                if Docs.num(record, "waiting_in_packing", 0) > 0 {
                    Text(calm("") { try PlannerModel.waitingText(record) })
                        .font(.subheadline)
                }
                PlannerNamedLines(lines: calm([]) { try PlannerLogic.leftOut(record).a }, font: .subheadline)
            }
        }
    }
}

/// The pallets in loading order. A tap marks one in the trailer.
struct PlannerUnits: View {
    let record: PyDict
    let lengthUnit: String
    let weightUnit: String
    @Binding var selected: String?

    var body: some View {
        let units: [PyDict] = calm([]) { try Py.maps(PlannerModel.ordered(record)).a }
        return Card("Pallets in loading order") {
            LazyVStack(alignment: .leading, spacing: 2) {
                ForEach(Array(units.enumerated()), id: \.offset) { item in
                    row(item.element)
                }
            }
        }
    }

    private func row(_ u: PyDict) -> some View {
        let label: String = Docs.str(u, "label", "")
        let chosen: Bool = label == selected
        return Button {
            selected = label
        } label: {
            PlannerUnitRow(unit: u, label: label, lengthUnit: lengthUnit, weightUnit: weightUnit)
                .padding(8)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .background(chosen ? Color.accentColor.opacity(0.14) : Color.clear, in: RoundedRectangle(cornerRadius: 8))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(chosen ? .isSelected : [])
    }
}

struct PlannerUnitRow: View {
    let unit: PyDict
    let label: String
    let lengthUnit: String
    let weightUnit: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text(calm("–") { try PlannerModel.stepText(unit) })
                .font(.subheadline)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .frame(minWidth: 26, alignment: .trailing)
            VStack(alignment: .leading, spacing: 3) {
                PlannerFlow(spacing: 6) {
                    Text(label)
                        .font(.subheadline.bold())
                    Text(calmly { try PlannerModel.unitKindText(unit) } ?? "")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    ForEach(Array(PlannerLogic.unitPills(unit).a.enumerated()), id: \.offset) { item in
                        Pill(item.element.text, item.element.tone)
                    }
                }
                Text(calm("") { try PlannerModel.unitLine(unit, lengthUnit, weightUnit) })
                    .font(.caption)
                    .foregroundStyle(.secondary)
                ForEach(Array(warnings.enumerated()), id: \.offset) { item in
                    Label(item.element, systemImage: Tone.WARNING.symbol)
                        .font(.caption)
                        .foregroundStyle(Tone.WARNING.color)
                }
            }
            .multilineTextAlignment(.leading)
        }
    }

    private var warnings: [String] {
        calm([]) { try PlannerModel.unitWarnings(unit).a }
    }
}

/// The versions of the plan, the newest first.
struct PlannerVersions: View {
    let load: PyDict?

    var body: some View {
        if !versions.isEmpty {
            Card("Version history") {
                LazyVStack(alignment: .leading, spacing: 8) {
                    ForEach(Array(versions.enumerated()), id: \.offset) { item in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(calm("") { try PlannerModel.versionTitle(item.element) })
                                .font(.subheadline.weight(.medium))
                            Text(calm("") { try PlannerModel.versionLine(item.element) })
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
    }

    private var versions: [PyDict] {
        calm([]) { try Py.maps(PlannerLogic.versions(load)).a }
    }
}
