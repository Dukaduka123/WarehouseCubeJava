import SwiftUI
import WarehouseCubeKit

/// Results: pallets, consolidation and the trailer plan in figures. What is actual, what could be
/// loaded now and what is only forecast are separate columns; boxes are counted once.
struct ResultsScreen: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        GeometryReader { geo in
            Page {
                PlannerWhError(error: app.state.whError)
                content(geo.size.width >= 640)
            }
        }
        .background(Color.page)
    }

    @ViewBuilder private func content(_ wide: Bool) -> some View {
        switch shape {
        case "working":
            if !WhError.shown(app.state.whError) {
                HStack(spacing: 10) {
                    ProgressView()
                    Text(PlannerLogic.RESULTS_WORKING)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(40)
            }
        case "nothing":
            EmptyNote("chart.bar.doc.horizontal", PlannerLogic.RESULTS_NOTHING.title, PlannerLogic.RESULTS_NOTHING.words.a)
        default:
            ResultsExports(planned: plan != nil)
            ResultsPacking(results: results)
            ResultsConsolidation(results: results)
            ResultsTrailer(plan: plan, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit, wide: wide)
            if boxPlans > 0 {
                VStack(alignment: .leading, spacing: 4) {
                    Text(WhResultsModel.boxPlans(boxPlans) + "Truck section.")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Button("Open the Truck section") { app.store.setSection("truck") }
                }
            }
            PlannerSafetyNote()
        }
    }

    private var shape: String {
        calm("working") { try PlannerLogic.resultsShape(app.state.wh, app.state.project) }
    }

    private var results: PyDict? {
        calmly { try Docs.map(app.state.wh, "results") }
    }

    private var plan: PyDict? {
        calmly { try Docs.map(results, "plan") }
    }

    private var boxPlans: Int {
        calm(0) { try Docs.list(app.state.project, "plans").size() }
    }
}

/// The workbook, and the printed steps when there is a plan.
struct ResultsExports: View {
    @EnvironmentObject private var app: AppModel
    let planned: Bool

    var body: some View {
        PlannerFlow(spacing: 8) {
            Button {
                app.store.exportPallets()
            } label: {
                Label("Export to Excel", systemImage: "tablecells")
            }
            if planned {
                Button {
                    app.store.printPallets("loading")
                } label: {
                    Label("Print the loading steps", systemImage: "printer")
                }
            }
        }
        .buttonStyle(.bordered)
        .controlSize(.large)
        .disabled(app.state.busy != nil)
    }
}

struct ResultsFigures: View {
    let figures: [WhResultsModel.Figure]

    var body: some View {
        TileGrid(140) {
            ForEach(Array(figures.enumerated()), id: \.offset) { item in
                FigureTile(item.element.label, item.element.value, item.element.note, item.element.tone)
            }
        }
    }
}

/// Does the count add up, and what is packed.
struct ResultsPacking: View {
    let results: PyDict?

    var body: some View {
        if let problems: String = calmly({ try PlannerLogic.accountingProblems(results) }) {
            Callout(.DANGER, PlannerLogic.ACCOUNTING_TITLE, [problems])
        } else {
            Callout(.SUCCESS, "", [calm("") { try WhResultsModel.accounted(totals) }])
        }
        if let t = totals {
            PlannerSection("Packing and pallets (as recorded)") {
                ResultsFigures(figures: calm([]) { try WhResultsModel.packing(t).a })
                if let words: String = calmly({ try WhResultsModel.simulated(t) }) {
                    Callout(.WARNING, "", [words])
                }
            }
        }
    }

    private var totals: PyDict? {
        calmly { try Docs.map(results, "totals") }
    }
}

struct ResultsConsolidation: View {
    let results: PyDict?

    var body: some View {
        if let c: PyDict = calmly({ try Docs.map(results, "consolidation") }) {
            PlannerSection("Consolidation") {
                ResultsFigures(figures: calm([]) { try WhResultsModel.consolidation(c).a })
            }
        }
    }
}

/// The approved plan of the trailer in figures.
struct ResultsTrailer: View {
    @EnvironmentObject private var app: AppModel
    let plan: PyDict?
    let lengthUnit: String
    let weightUnit: String
    let wide: Bool

    var body: some View {
        PlannerSection("Trailer, planned from pallets") {
            if let p = plan, let m: PyDict = calmly({ try Docs.map(p, "metrics") }) {
                figures(p, m)
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    Text(PlannerLogic.RESULTS_NO_PLAN)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Button("Open the Load Planner") { app.store.setSection("planner") }
                }
            }
        }
    }

    @ViewBuilder private func figures(_ p: PyDict, _ m: PyDict) -> some View {
        PlannerFlow(spacing: 8) {
            Pill(calm("") { try WhResultsModel.planPill(p) }, Vals.truthy(p, "valid") ? .SUCCESS : .DANGER)
            Text(WhResultsModel.planMode(p))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        Text(Docs.str(p, "statement", ""))
            .font(.subheadline)
            .fixedSize(horizontal: false, vertical: true)
        ResultsTable(rows: calm([]) { try WhResultsModel.table(m, lengthUnit).a }, wide: wide)
        ResultsFigures(figures: calm([]) { try WhResultsModel.trailer(m, lengthUnit, weightUnit).a })
        if calm(false, { try WhResultsModel.hasLeftOut(p) }) {
            Card("Pallets without a position") {
                PlannerNamedLines(lines: calm([]) { try WhResultsModel.leftOut(p).a }, font: .subheadline)
            }
        }
        PlannerWarnings(plan: p, limit: 8)
    }
}

/// Actual, loadable now and forecast: a table, or a card for each figure where there is no room for one.
struct ResultsTable: View {
    let rows: [WhResultsModel.Three]
    let wide: Bool

    var body: some View {
        if wide {
            Card { table }
        } else {
            ForEach(Array(rows.enumerated()), id: \.offset) { item in
                Card { narrow(item.element) }
            }
        }
    }

    private var table: some View {
        Grid(alignment: .topLeading, horizontalSpacing: 20, verticalSpacing: 10) {
            GridRow {
                Text("")
                head("Actual", "confirmed loaded")
                head("Loadable now", "loaded + ready pallets")
                head("Forecast final", "with freight not ready yet")
            }
            ForEach(Array(rows.enumerated()), id: \.offset) { item in
                Divider()
                GridRow {
                    name(item.element)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    number(item.element.actual)
                    number(item.element.loadableNow)
                    number(item.element.forecastFinal)
                }
            }
        }
    }

    private func head(_ title: String, _ note: String) -> some View {
        VStack(alignment: .trailing, spacing: 2) {
            Text(title)
                .font(.caption.weight(.semibold))
            Text(note)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.trailing)
        .gridColumnAlignment(.trailing)
    }

    private func name(_ r: WhResultsModel.Three) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(r.label)
                .font(.subheadline)
            if let note = r.note {
                Text(note)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private func number(_ text: String) -> some View {
        Text(text)
            .font(.subheadline.weight(.medium))
            .monospacedDigit()
            .lineLimit(1)
    }

    private func narrow(_ r: WhResultsModel.Three) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            name(r)
            FactList([
                FactItem(0, "Actual (confirmed loaded)", r.actual),
                FactItem(1, "Loadable now (loaded + ready pallets)", r.loadableNow),
                FactItem(2, "Forecast final (with freight not ready yet)", r.forecastFinal)
            ])
        }
    }
}
