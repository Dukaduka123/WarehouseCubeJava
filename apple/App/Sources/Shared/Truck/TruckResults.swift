import SwiftUI
import WarehouseCubeKit

/// The right panel of the Truck section: what the plan achieved, whether it passed the checks, what
/// is left, and the exports.
struct TruckResultsPanel: View {
    @EnvironmentObject var app: AppModel
    /// Bring the 3D view on screen, where only one column is seen at a time.
    let showView: () -> Void

    var body: some View {
        let plan: PyDict? = calmly { try Store.activePlan(app.state) }
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                header(plan)
                if let p = plan {
                    notices
                    figures(p)
                    TruckValidationCard(plan: p)
                    TruckWarningsCard(plan: p)
                    TruckUnplacedCard(plan: p, several: several)
                    TruckFleetCard(plan: p)
                    TruckAdjustCard(showView: showView)
                    TruckExportCard(plan: p, several: several)
                } else {
                    EmptyNote("cube.transparent", "No plan yet", [ResultsModel.emptyText(app.state.job != nil)])
                }
            }
            .padding(12)
        }
    }

    private var several: Bool {
        return calm(false) { try TruckLogic.several(app.state.project) }
    }

    private func header(_ plan: PyDict?) -> some View {
        HStack(spacing: 8) {
            Text(calm("Results") { try ResultsModel.title(plan) })
                .font(.headline)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 8)
            if plan != nil && app.state.outdated {
                Pill("Outdated", .WARNING)
            }
        }
        .padding(.horizontal, 4)
    }

    @ViewBuilder private var notices: some View {
        if app.state.outdated {
            Callout(.WARNING, TruckLogic.OUTDATED_TITLE, [TruckLogic.OUTDATED_TEXT])
        }
        if TruckLogic.showsJobMessage(app.state.jobMessage, app.state.outdated) {
            Callout(.INFO, "", [app.state.jobMessage ?? ""])
        }
    }

    private func figures(_ plan: PyDict) -> some View {
        let sum: PyDict = calm(PyDict()) { try TruckLogic.summaryOf(plan) }
        let dim: Double = app.state.outdated ? 0.6 : 1
        return Group {
            TruckUtilizationCard(plan: plan, summary: sum, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit)
                .opacity(dim)
            TruckFiguresCards(plan: plan, summary: sum, dim: dim, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit)
        }
    }
}

/// A titled card with, perhaps, a state beside the title.
struct TruckResultsCard<Content: View>: View {
    let title: String
    let state: String?
    let tone: Tone
    let content: Content

    init(_ title: String, _ state: String? = nil, _ tone: Tone = .NEUTRAL, @ViewBuilder content: () -> Content) {
        self.title = title
        self.state = state
        self.tone = tone
        self.content = content()
    }

    var body: some View {
        Card {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(title)
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 8)
                if let words = state {
                    Pill(words, tone)
                }
            }
            content
        }
    }
}

// ---------------------------------------------------------------------- figures

/// How full the truck is, by volume and by weight.
struct TruckUtilizationCard: View {
    let plan: PyDict
    let summary: PyDict
    let lengthUnit: String
    let weightUnit: String

    var body: some View {
        Card {
            if !valid {
                Callout(.DANGER, "INVALID", [TruckLogic.INVALID_TEXT])
            }
            cube
            TruckMeter(label: "Cube utilization", value: utilization, color: valid ? Color.accentColor : Tone.DANGER.color)
            weight
        }
    }

    private var valid: Bool {
        return Docs.bool(plan, "valid")
    }

    private var utilization: Double? {
        return Docs.num(summary, "cube_utilization")
    }

    private var cube: some View {
        HStack(alignment: .bottom, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text(ResultsModel.cubeLabel(plan))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text(Format.percent(utilization, 1))
                    .font(.largeTitle.weight(.semibold))
                    .monospacedDigit()
                    .strikethrough(!valid)
                    .foregroundStyle(valid ? Color.primary : Tone.DANGER.color)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
            }
            Spacer(minLength: 8)
            Text(TruckLogic.volumesText(summary, lengthUnit))
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.trailing)
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var weight: some View {
        switch ResultsModel.weightBlock(summary) {
        case .UTILIZATION:
            payload
        case .GEOMETRY_ONLY:
            Callout(.WARNING, ResultsModel.GEOMETRY_TITLE, [ResultsModel.geometryText(summary)])
        case .NO_LIMIT:
            FactList([FactItem(0, "Loaded weight", calm("–") { try ResultsModel.loadedWeightText(summary, weightUnit) }, "(no payload limit set)")])
        }
    }

    private var payload: some View {
        let used: Double = Docs.num(summary, "payload_utilization", 0)
        return VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Text("Weight utilization")
                    .foregroundStyle(.secondary)
                Spacer(minLength: 8)
                if used > 1 {
                    Image(systemName: Tone.DANGER.symbol)
                        .foregroundStyle(Tone.DANGER.color)
                        .accessibilityLabel("Over the limit")
                }
                Text(Format.percent(used, 1))
                    .fontWeight(.medium)
                    .monospacedDigit()
            }
            .font(.subheadline)
            TruckMeter(label: "Weight utilization", value: used, color: used > 1 ? Tone.DANGER.color : Tone.INFO.color)
            TruckNote(calm("") { try ResultsModel.payloadLine(summary, weightUnit) })
        }
    }
}

/// What is loaded, what is left, how the weight is shared, and how the plan was found.
struct TruckFiguresCards: View {
    let plan: PyDict
    let summary: PyDict
    let dim: Double
    let lengthUnit: String
    let weightUnit: String

    var body: some View {
        Card("Load") {
            FactList(calm([]) { FactItem.of(try TruckLogic.loadFacts(summary, lengthUnit, weightUnit)) })
                .opacity(dim)
        }
        Card("Remaining capacity") {
            FactList(calm([]) { FactItem.of(try TruckLogic.remainingFacts(summary, lengthUnit, weightUnit)) })
                .opacity(dim)
        }
        if !splits.isEmpty {
            Card("Weight distribution") {
                ForEach(splits, id: \.label) { s in
                    TruckSplitBar(split: s)
                }
                axles
            }
        }
        Card("How it was found") {
            Text(Docs.str(summary, "result_statement", ""))
                .font(.subheadline)
            FactList(FactItem.of(TruckLogic.runFacts(summary)))
            ForEach(Array(notes.enumerated()), id: \.offset) { n in
                TruckNote(n.element)
            }
        }
    }

    private var splits: [TruckLogic.Split] {
        return calm([]) { try TruckLogic.weightSplits(summary).a }
    }

    @ViewBuilder private var axles: some View {
        let facts: [FactItem] = calm([]) { FactItem.of(try TruckLogic.axleFacts(summary, weightUnit)) }
        if !facts.isEmpty {
            FactList(facts)
        }
    }

    private var notes: [String] {
        return calm([]) { try TruckLogic.planNotes(plan).a }
    }
}

/// Two shares of a whole as a bar in two parts.
struct TruckSplitBar: View {
    let split: TruckLogic.Split

    var body: some View {
        VStack(spacing: 4) {
            HStack {
                Text(split.aLabel + " " + ResultsModel.share(split.a))
                Spacer(minLength: 4)
                Text(split.label)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 4)
                Text(ResultsModel.share(split.b) + " " + split.bLabel)
            }
            .font(.caption)
            .monospacedDigit()
            GeometryReader { geo in
                HStack(spacing: 2) {
                    Rectangle()
                        .fill(Color.accentColor)
                        .frame(width: Swift.max(0, (geo.size.width - 2) * share))
                    Rectangle()
                        .fill(Color.accentColor.opacity(0.35))
                }
            }
            .frame(height: 8)
            .clipShape(Capsule())
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(ResultsModel.splitLabel(split.label, split.aLabel, split.a, split.bLabel, split.b))
    }

    private var share: CGFloat {
        return split.a.isFinite ? CGFloat(ResultsModel.shareWidth(split.a)) : 0
    }
}

// ---------------------------------------------------------------------- validation, warnings

/// A button that shows the rest of a list, or only its beginning again.
struct TruckMoreButton: View {
    let count: Int
    @Binding var all: Bool

    var body: some View {
        Button(all ? "Show fewer" : "Show all " + Format.count(count)) { all.toggle() }
            .buttonStyle(.borderless)
            .font(.subheadline)
            .frame(minHeight: TruckSize.touch)
    }
}

struct TruckValidationCard: View {
    let plan: PyDict
    @State var all: Bool = false
    private static let FEW: Int = 5

    var body: some View {
        let valid: Bool = Docs.bool(plan, "valid")
        let validation: PyDict? = calmly { try Docs.map(plan, "validation") }
        let checks: JList<PyDict> = truckMaps(validation, "checks")
        let violations: JList<PyDict> = truckMaps(validation, "violations")
        TruckResultsCard("Validation", valid ? "Passed" : "INVALID", valid ? .SUCCESS : .DANGER) {
            ForEach(Array(checks.a.enumerated()), id: \.offset) { c in
                TruckCheckRow(check: c.element)
            }
            if !violations.isEmpty() {
                list(violations)
            }
        }
    }

    private func list(_ violations: JList<PyDict>) -> some View {
        let lines: [String] = calm([]) { try ResultsModel.violationLines(violations).a }
        let shown: [String] = all ? lines : Array(lines.prefix(TruckValidationCard.FEW))
        return VStack(alignment: .leading, spacing: 6) {
            Label(ResultsModel.violationsTitle(violations), systemImage: Tone.DANGER.symbol)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(Tone.DANGER.color)
            ForEach(Array(shown.enumerated()), id: \.offset) { line in
                Text("• " + line.element)
                    .font(.caption)
            }
            if lines.count > TruckValidationCard.FEW {
                TruckMoreButton(count: violations.size(), all: $all)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(Tone.DANGER.color.opacity(0.10), in: RoundedRectangle(cornerRadius: 8))
    }
}

/// One check of the plan: passed, failed or not applicable.
struct TruckCheckRow: View {
    let check: PyDict

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Image(systemName: symbol)
                .foregroundStyle(color)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(Docs.str(check, "label", ""))
                    .font(.subheadline)
                if let note = Docs.str(check, "note"), !note.isEmpty {
                    TruckNote(note)
                }
            }
            Spacer(minLength: 8)
            Text(ResultsModel.checkWord(check))
                .font(.caption)
                .foregroundStyle(color)
        }
        .accessibilityElement(children: .combine)
    }

    private var symbol: String {
        switch ResultsModel.checkState(check) {
        case "pass": return "checkmark.circle"
        case "fail": return "exclamationmark.circle"
        default: return "minus.circle"
        }
    }

    private var color: Color {
        switch ResultsModel.checkState(check) {
        case "pass": return Tone.SUCCESS.color
        case "fail": return Tone.DANGER.color
        default: return Color.secondary
        }
    }
}

struct TruckWarningsCard: View {
    let plan: PyDict
    @State var all: Bool = false
    private static let FEW: Int = 6

    var body: some View {
        let list: JList<PyDict> = Project.bySeverity(truckMaps(plan, "warnings"))
        let shown: [PyDict] = all ? list.a : Array(list.a.prefix(TruckWarningsCard.FEW))
        if !list.isEmpty() {
            Card("Warnings (" + String(list.size()) + ")") {
                LazyVStack(alignment: .leading, spacing: 8) {
                    ForEach(Array(shown.enumerated()), id: \.offset) { w in
                        row(w.element)
                    }
                }
                if list.size() > TruckWarningsCard.FEW {
                    TruckMoreButton(count: list.size(), all: $all)
                }
            }
        }
    }

    private func row(_ warning: PyDict) -> some View {
        let tone: Tone = TruckWarningsCard.tone(ResultsModel.severity(warning))
        let lead: String = calm("") { try ResultsModel.warningLead(warning) }
        return HStack(alignment: .firstTextBaseline, spacing: 8) {
            Image(systemName: tone.symbol)
                .foregroundStyle(tone.color)
                .accessibilityHidden(true)
            (Text(lead).fontWeight(.medium).foregroundColor(tone.color) + Text(Docs.str(warning, "message", "")))
                .font(.subheadline)
        }
    }

    private static func tone(_ severity: String) -> Tone {
        switch severity {
        case "danger": return .DANGER
        case "warning": return .WARNING
        default: return .INFO
        }
    }
}

// ---------------------------------------------------------------------- all trucks

/// The figures over all trucks and the list to choose one from; nothing with a single plan.
struct TruckFleetCard: View {
    @EnvironmentObject var app: AppModel
    let plan: PyDict

    var body: some View {
        let plans: JList<PyDict> = truckMaps(app.state.project, "plans")
        let loads: [TruckLogic.TruckLoad] = calm([]) { try TruckLogic.truckLoads(plans, plan).a }
        if !loads.isEmpty {
            Card("All trucks") {
                FactList(calm([]) { FactItem.of(try TruckLogic.fleetFacts(plans, truckMaps(app.state.project, "remaining"))) })
                VStack(spacing: 6) {
                    ForEach(loads, id: \.planId) { load in
                        row(load)
                    }
                }
                TruckNote(ResultsModel.FLEET_NOTE)
            }
        }
    }

    private func row(_ load: TruckLogic.TruckLoad) -> some View {
        Button {
            app.store.selectPlan(load.planId)
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text(load.title)
                        .font(.subheadline.weight(.medium))
                    Text(load.truckName)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    if !load.valid {
                        Pill("INVALID", .DANGER)
                    }
                    Text(load.percent)
                        .font(.subheadline)
                        .monospacedDigit()
                }
                TruckMeter(label: load.title + " cube utilization", value: load.utilization, color: load.valid ? Color.accentColor : Tone.DANGER.color)
                TruckNote(load.units)
            }
            .padding(10)
            .background(load.current ? Color.accentColor.opacity(0.12) : Color.page, in: RoundedRectangle(cornerRadius: 8))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(load.current ? .isSelected : [])
    }
}

// ---------------------------------------------------------------------- adjust, export

struct TruckAdjustCard: View {
    @EnvironmentObject var app: AppModel
    let showView: () -> Void

    var body: some View {
        Card("Adjust") {
            TruckWideButton(title: ResultsModel.adjustLabel(app.state.mode), symbol: "wrench.adjustable") {
                let target: String = ResultsModel.adjustTarget(app.state.mode)
                app.store.setMode(target)
                if target == "adjust" {
                    showView()
                }
            }
            .disabled(!TruckLogic.canAdjust(app.state.job != nil, app.state.outdated))
            TruckNote("Move, turn, lock or remove single units. Every change is checked again.")
        }
    }
}

struct TruckExportCard: View {
    @EnvironmentObject var app: AppModel
    let plan: PyDict
    let several: Bool

    var body: some View {
        let busy: Bool = app.state.busy != nil
        Card("Export") {
            TileGrid(140) {
                TruckWideButton(title: "PDF report", symbol: "doc.richtext") { app.store.exportPlans("pdf") }
                TruckWideButton(title: "Excel report", symbol: "tablecells") { app.store.exportPlans("xlsx") }
                TruckWideButton(title: "CSV assignment", symbol: "doc.plaintext") { app.store.exportPlans("csv") }
                TruckWideButton(title: "PNG image", symbol: "photo") { app.store.exportPlans("png") }
                TruckWideButton(title: "Print instructions", symbol: "printer") { app.store.printInstructions(several) }
                    .disabled(!calm(false) { try TruckLogic.canPrint(plan, busy) })
                TruckWideButton(title: "Save project", symbol: "square.and.arrow.down") { app.store.saveProject(false) }
            }
            .disabled(busy)
            if let words = app.state.busy {
                HStack(spacing: 8) {
                    ProgressView()
                        .controlSize(.small)
                    TruckNote(words)
                }
            }
            if let warning = TruckLogic.invalidExportNote(plan) {
                Label(warning, systemImage: Tone.DANGER.symbol)
                    .font(.caption)
                    .foregroundStyle(Tone.DANGER.color)
            }
        }
    }
}
