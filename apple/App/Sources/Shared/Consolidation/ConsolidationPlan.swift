import SwiftUI
import WarehouseCubeKit

/// The consolidation plans of the project: which one is shown, and that one.
struct ConsolidationPlans: View {
    @EnvironmentObject private var app: AppModel
    let wide: Bool

    var body: some View {
        let plans: PyList = calm(PyList()) { try Docs.list(app.state.project, "consolidations") }
        let plan: PyDict? = calmly { try ConsolidationModel.current(plans, app.state.consolidationId) }
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                PalletErrorNote()
                if plans.size() > 1 {
                    HStack(spacing: 8) {
                        Text("Plan")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        PalletChoice(name: "Consolidation plan", options: calm([]) { try PalletsLogic.planOptions(plans).a },
                                     value: Docs.str(plan, "id", "")) { id in app.store.selectConsolidation(id) }
                    }
                }
                if let p = plan {
                    ConsolidationPlanView(plan: p, wide: wide)
                        .id(Docs.str(p, "id", ""))
                } else {
                    EmptyNote("arrow.triangle.merge", PalletsLogic.NO_PLAN.title, PalletsLogic.NO_PLAN.words.a.map { consolidationWords($0, wide) })
                }
            }
            .frame(maxWidth: 1100, alignment: .leading)
            .frame(maxWidth: .infinity)
            .padding(12)
        }
    }
}

/// The texts of the logic point to the column "on the left", which a narrow screen does not have.
private func consolidationWords(_ text: String, _ wide: Bool) -> String {
    return wide ? text : text.replacingOccurrences(of: " on the left", with: "")
}

/// One plan: what it would do, the steps to carry out and the pallets that result.
struct ConsolidationPlanView: View {
    @EnvironmentObject private var app: AppModel
    /// The resulting pallet that is unfolded.
    @State private var open: String? = nil

    let plan: PyDict
    let wide: Bool

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 12) {
            ConsolidationPlanHead(plan: plan, wide: wide)
            figures
            trailer
            checks
            transfers
            results
            ConsolidationCandidates(plan: plan, wide: wide)
        }
    }

    // ------------------------------------------------------------------ figures and checks

    private var figures: some View {
        let all: [ConsolidationModel.Figure] = calm([]) { try ConsolidationModel.figures(plan, app.lengthUnit, app.weightUnit).a }
        return TileGrid(150) {
            ForEach(Array(all.enumerated()), id: \.offset) { item in
                FigureTile(item.element.label, item.element.value, item.element.note, item.element.tone)
            }
        }
    }

    @ViewBuilder private var trailer: some View {
        let lines: [String] = calm([]) { try PalletsLogic.trailerLines(plan, app.lengthUnit).a }
        if !lines.isEmpty {
            Card("In the selected truck (forecast)") {
                ForEach(Array(lines.enumerated()), id: \.offset) { item in
                    Text(item.element)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    @ViewBuilder private var checks: some View {
        let notes: [String] = calm([]) { try ConsolidationModel.notes(plan).a }
        if calm(true, { try PalletsLogic.planFailed(plan) }) {
            Callout(.DANGER, "This plan did not pass the checks", [calm("") { try ConsolidationModel.problems(plan) }])
        }
        ForEach(Array(notes.enumerated()), id: \.offset) { item in
            Callout(ConsolidationModel.noteTone(item.element), "", [item.element])
        }
    }

    // ------------------------------------------------------------------ the steps to carry out

    @ViewBuilder private var transfers: some View {
        let all: [PyDict] = calm([]) { try Docs.maps(plan, "transfers").a }
        let stacking: Bool = ConsolidationModel.stacking(plan)
        if !all.isEmpty {
            transfersHead(stacking)
            ForEach(Array(all.enumerated()), id: \.offset) { item in
                ConsolidationTransferRow(plan: plan, transfer: item.element, index: item.offset)
            }
            if PalletsLogic.canApprove(plan) {
                Text(ConsolidationModel.transferNote(stacking))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func transfersHead(_ stacking: Bool) -> some View {
        let busy: Bool = app.state.whBusy
        return PalletFlow {
            Text(PalletsLogic.transfersTitle(stacking))
                .font(.headline)
                .accessibilityAddTraits(.isHeader)
            if PalletsLogic.canTick(plan) {
                PalletButton("Tick all", "checklist") {
                    app.palletAct(true, { try PalletsLogic.allTransfersDoneAction(plan) })
                }
                .disabled(calm(true) { try PalletsLogic.tickAllDisabled(plan, busy) })
                PalletButton(PalletsLogic.confirmPlanText(stacking), nil, .main) { confirm() }
                    .disabled(calm(true) { try PalletsLogic.confirmPlanDisabled(plan, busy) })
            }
        }
    }

    private func confirm() {
        guard let q = calmly({ try ConsolidationModel.confirmQuestion(plan) }), q.size() == 3 else {
            return
        }
        app.ask(q.get(0), q.get(1), q.get(2), false) {
            app.palletAct(false, { try PalletsLogic.confirmPlanAction(plan) })
        }
    }

    // ------------------------------------------------------------------ the pallets that result

    @ViewBuilder private var results: some View {
        let all: [PyDict] = calm([]) { try Docs.maps(plan, "result").a }
        Text("Resulting pallets")
            .font(.headline)
            .accessibilityAddTraits(.isHeader)
        ForEach(Array(all.enumerated()), id: \.offset) { item in
            result(item.element)
        }
        if let words = calmly({ try PalletsLogic.emptiedText(plan) }) {
            Text(words)
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func result(_ r: PyDict) -> some View {
        let label: String = Docs.str(r, "label", "")
        let shown: Bool = open == label
        return VStack(alignment: .leading, spacing: 12) {
            Button {
                open = shown ? nil : label
            } label: {
                ConsolidationResultRow(result: r, open: shown, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit)
            }
            .buttonStyle(.plain)
            .accessibilityHint(shown ? "Folds the pallet" : "Shows how the pallet is built")
            if shown {
                Divider()
                ConsolidationResultDetail(result: r, wide: wide)
            }
        }
        .padding(12)
        .background(Color.card, in: RoundedRectangle(cornerRadius: 10))
    }
}

// ---------------------------------------------------------------------- status and what can be done

struct ConsolidationPlanHead: View {
    @EnvironmentObject private var app: AppModel
    let plan: PyDict
    let wide: Bool

    var body: some View {
        let status: String? = Docs.str(plan, "status")
        let strategies: PyList = calm(PyList()) { try Docs.list(app.state.boot, "consolidation_strategies") }
        VStack(alignment: .leading, spacing: 8) {
            PalletFlow {
                Pill(ConsolidationModel.statusLabel(status), ConsolidationModel.statusTone(status))
                Text(calm("") { try ConsolidationModel.strategyLine(plan, strategies) })
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            buttons
            Text(calm("") { try Vals.str(plan, "statement") })
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
            if PalletsLogic.canApprove(plan) {
                Text(consolidationWords(PalletsLogic.MODIFY_NOTE, wide))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var buttons: some View {
        let busy: Bool = app.state.whBusy
        return PalletFlow {
            if PalletsLogic.canApprove(plan) {
                PalletButton("Approve", "checkmark", .main) { decide("approve") }
                    .disabled(calm(true) { try ConsolidationModel.approveDisabled(plan, busy) })
            }
            if PalletsLogic.canReject(plan) {
                PalletButton("Reject", "xmark") { decide("reject") }
                    .disabled(busy)
            }
            if calm(false, { try PalletsLogic.canPrintTransfers(plan) }) {
                PalletButton("Transfer list", "printer") {
                    app.palletPrint("transfers", { try PalletsLogic.transfersRequest(plan) })
                }
            }
            if PalletsLogic.canPrintResultLabels(plan) {
                PalletButton("Labels", "printer") {
                    app.palletPrint("labels", { try PalletsLogic.resultLabelsRequest(plan) })
                }
            }
            if PalletsLogic.canDeletePlan(plan) {
                PalletButton("Remove this plan", "trash", .danger, iconOnly: true) { remove() }
            }
        }
    }

    private func decide(_ decision: String) {
        app.palletAct(false, { try PalletsLogic.decideAction(plan, decision) })
    }

    private func remove() {
        app.palletAct(true, { try PalletsLogic.deletePlanAction(plan) }) { _ in
            app.store.selectConsolidation(nil)
        }
    }
}

// ---------------------------------------------------------------------- one step

/// One transfer in words; ticked off once the plan is approved.
struct ConsolidationTransferRow: View {
    @EnvironmentObject private var app: AppModel
    let plan: PyDict
    let transfer: PyDict
    let index: Int

    var body: some View {
        let done: Bool = Vals.truthy(transfer, "done")
        HStack(alignment: .center, spacing: 8) {
            if PalletsLogic.canTick(plan) {
                PalletCheck(name: "Transferred", on: done) {
                    app.palletAct(true, { try PalletsLogic.transferDoneAction(plan, index, !done) })
                }
            }
            words
            Spacer(minLength: 0)
            if PalletsLogic.transferUnverified(transfer) {
                Pill("UNVERIFIED", .DANGER)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(Color.card, in: RoundedRectangle(cornerRadius: 10))
    }

    private var words: some View {
        let struck: Bool = ConsolidationModel.struck(plan, transfer)
        return VStack(alignment: .leading, spacing: 2) {
            Text(calm("") { try PalletsLogic.transferText(transfer) })
                .font(.subheadline)
                .strikethrough(struck)
                .foregroundStyle(struck ? Color.secondary : Color.primary)
            if PalletsLogic.isStack(transfer) {
                Text(calm("") { try ConsolidationModel.stackWords(transfer, app.lengthUnit, app.weightUnit) })
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}

// ---------------------------------------------------------------------- one resulting pallet

struct ConsolidationResultRow: View {
    let result: PyDict
    let open: Bool
    let lengthUnit: String
    let weightUnit: String

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                Text(calm("") { try PalletsLogic.resultName(result) })
                    .font(.subheadline.weight(.semibold))
                Text(figures)
                    .font(.subheadline)
                Text(calm("") { try ConsolidationModel.contentsText(result) })
                    .font(.caption)
                    .lineLimit(open ? nil : 2)
                Text(calm("") { try ConsolidationModel.fromText(result) })
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(open ? nil : 1)
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            Image(systemName: open ? "chevron.up" : "chevron.down")
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }

    private var figures: String {
        let boxes: String = Format.plural(Docs.num(result, "boxes_total", 0.0), "box", "boxes")
        let height: String = calm("–") { try ConsolidationModel.heightCell(result, lengthUnit) }
        let gross: String = calm("–") { try WhLabels.grossText(Docs.num(result, "gross_kg"), weightUnit) }
        return boxes + " · height " + height + " · gross " + gross
    }
}

/// A resulting pallet unfolded: its facts and how it is built.
struct ConsolidationResultDetail: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var cache = PalletCache()
    let result: PyDict
    let wide: Bool

    var body: some View {
        if wide {
            HStack(alignment: .top, spacing: 12) {
                words
                    .frame(maxWidth: .infinity, alignment: .leading)
                picture
                    .frame(maxWidth: .infinity)
            }
        } else {
            VStack(alignment: .leading, spacing: 12) {
                words
                picture
            }
        }
    }

    private var words: some View {
        let pills: JList<PalletsLogic.PillText> = PalletsLogic.resultPills(result)
        let restrictions: [String] = calm([]) { try Vals.texts(result, "restrictions").a }
        return VStack(alignment: .leading, spacing: 8) {
            if !pills.isEmpty() {
                PalletPills(pills)
            }
            Text(calm("") { try ConsolidationModel.resultSummary(result, app.lengthUnit, app.weightUnit) })
                .font(.subheadline)
            contents
            if let metrics = calmly({ try Docs.map(result, "metrics") }) {
                Text(calm("") { try ConsolidationModel.resultMetrics(metrics) })
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            ForEach(Array(restrictions.enumerated()), id: \.offset) { item in
                Label(item.element, systemImage: Tone.WARNING.symbol)
                    .font(.caption)
                    .foregroundStyle(Tone.WARNING.color)
            }
            if let problems = calmly({ try PalletsLogic.failedProblems(result) }) {
                Callout(.DANGER, "", [problems])
            }
        }
    }

    private var contents: some View {
        let rows: [PyDict] = calm([]) { try Docs.maps(result, "contents").a }
        return VStack(alignment: .leading, spacing: 2) {
            ForEach(Array(rows.enumerated()), id: \.offset) { item in
                Text(calm("") { try Vals.text(item.element.get("count")) + " × " + ConsolidationModel.nameOf(item.element) })
                    .font(.subheadline)
                    .monospacedDigit()
            }
        }
    }

    @ViewBuilder private var picture: some View {
        if let scene = drawn {
            PalletBoxesView(scene, nil, "3D view of the pallet " + Docs.str(result, "label", ""))
                .frame(maxWidth: .infinity)
                .frame(height: 288)
                .clipShape(RoundedRectangle(cornerRadius: 12))
        } else {
            Text(PalletsLogic.STAYS)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: 96)
                .background(Color.page, in: RoundedRectangle(cornerRadius: 12))
        }
    }

    private var drawn: PalletScene.Pallet? {
        guard let arrangement = calmly({ try Docs.map(result, "arrangement") }),
              calm(false, { try !Docs.list(arrangement, "boxes").isEmpty() }) else {
            return nil
        }
        return cache.scene(arrangement, app.state.project)
    }
}

// ---------------------------------------------------------------------- what was compared

/// The approaches that were compared, when there was more than one.
struct ConsolidationCandidates: View {
    let plan: PyDict
    let wide: Bool

    var body: some View {
        let all: [PyDict] = calm([]) { try Docs.maps(PalletsLogic.candidates(plan)).a }
        if !all.isEmpty {
            Card("What was compared") {
                if wide {
                    table(all)
                } else {
                    list(all)
                }
            }
        }
    }

    private func table(_ all: [PyDict]) -> some View {
        Grid(alignment: .topLeading, horizontalSpacing: 14, verticalSpacing: 8) {
            GridRow {
                Text("Approach")
                Text("Pallets")
                Text("Boxes moved")
                Text("Outline used")
                Text("In the truck (forecast)")
            }
            .font(.caption.weight(.medium))
            .foregroundStyle(.secondary)
            ForEach(Array(all.enumerated()), id: \.offset) { item in
                row(item.element)
            }
        }
    }

    private func row(_ c: PyDict) -> some View {
        GridRow {
            Text(name(c))
            Text(number(c, "pallets"))
            Text(number(c, "boxes_to_transfer"))
            Text(used(c))
            Text(fit(c))
        }
        .font(.subheadline.weight(weight(c)))
        .monospacedDigit()
    }

    private func list(_ all: [PyDict]) -> some View {
        ForEach(Array(all.enumerated()), id: \.offset) { item in
            VStack(alignment: .leading, spacing: 2) {
                Text(name(item.element))
                    .font(.subheadline.weight(weight(item.element)))
                Text(number(item.element, "pallets") + " pallets · " + number(item.element, "boxes_to_transfer") + " boxes moved · "
                     + used(item.element) + " of the outline used")
                    .font(.caption)
                Text("In the truck (forecast): " + fit(item.element))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
        }
    }

    private func weight(_ c: PyDict) -> SwiftUI.Font.Weight {
        return Vals.truthy(c, "chosen") ? .semibold : .regular
    }

    private func name(_ c: PyDict) -> String {
        return calm("") { try PalletsLogic.candidateName(c) }
    }

    private func number(_ c: PyDict, _ key: String) -> String {
        return calm("–") { try Vals.text(c.get(key)) }
    }

    private func used(_ c: PyDict) -> String {
        return Format.percent(Docs.num(c, "envelope_utilization"))
    }

    private func fit(_ c: PyDict) -> String {
        return calm("–") { try ConsolidationModel.candidateFit(c) }
    }
}
