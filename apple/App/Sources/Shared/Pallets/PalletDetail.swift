import SwiftUI
import WarehouseCubeKit

/// One pallet: its name and statuses, what can be done with it, its arrangement in 3D, the facts
/// about it, its measurements, its contents and its exception. Made anew for every pallet opened.
struct PalletDetail: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var cache = PalletCache()
    @State private var show = "current"
    @State private var step: Int? = nil

    let label: String
    let view: PyDict
    let pallet: PyDict

    var body: some View {
        GeometryReader { geo in
            if geo.size.width >= 820 {
                sideBySide
            } else {
                oneColumn
            }
        }
    }

    private var sideBySide: some View {
        VStack(spacing: 0) {
            head
                .padding(12)
            Divider()
            HStack(spacing: 0) {
                arrangement(nil)
                    .padding(12)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                Divider()
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        size
                        adding
                        facts
                    }
                    .padding(12)
                }
                .frame(width: 400)
            }
        }
    }

    private var oneColumn: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                head
                size
                adding
                arrangement(340)
                facts
            }
            .padding(12)
        }
    }

    private var head: some View {
        PalletHead(label: label, view: view) {
            show = "proposed"
            step = nil
        }
    }

    private var size: some View {
        PalletOwnSize(label: label, view: view, pallet: pallet)
    }

    /// High up, so that an empty pallet can be filled without looking for it.
    @ViewBuilder private var adding: some View {
        if !PalletsLogic.locked(view) {
            PalletAdd(label: label, view: view)
        }
    }

    private func arrangement(_ height: CGFloat?) -> some View {
        PalletArrangement(cache: cache, show: $show, step: $step, label: label, view: view, pallet: pallet, height: height)
    }

    private var facts: some View {
        VStack(alignment: .leading, spacing: 12) {
            PalletNotices(label: label, view: view)
            if let proposal = calmly({ try Docs.map(pallet, "proposal") }) {
                PalletProposal(label: label, view: view, proposal: proposal)
            }
            PalletFacts(label: label, view: view, pallet: pallet)
            if PalletsLogic.measurable(view) {
                PalletMeasure(label: label, view: view, pallet: pallet)
            }
            PalletContents(label: label, view: view)
            if calm(false, { try PalletsLogic.reportable(view) }) {
                PalletReport(label: label)
            }
            PalletSafetyNote()
        }
    }
}

// ---------------------------------------------------------------------- the head

/// The name of a pallet, its statuses and its buttons.
struct PalletHead: View {
    @EnvironmentObject private var app: AppModel
    @State private var renaming = false
    @State private var typed = ""
    @FocusState private var focused: Bool

    let label: String
    let view: PyDict
    /// The pallet was optimized: its proposal is to be shown.
    let optimized: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if renaming {
                rename
            } else {
                name
            }
            PalletPills(calm(JList<PalletsLogic.PillText>()) { try PalletsLogic.headPills(view) })
            buttons
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var name: some View {
        Button {
            typed = label
            renaming = true
            DispatchQueue.main.async { focused = true }
        } label: {
            HStack(spacing: 8) {
                Text(label)
                    .font(.xlMedium)
                    .multilineTextAlignment(.leading)
                Image(systemName: "pencil")
                    .foregroundStyle(Color.faded)
            }
            .frame(minHeight: 32)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help("Rename")
        .accessibilityLabel(label)
        .accessibilityHint("Rename")
    }

    private var rename: some View {
        VStack(alignment: .leading, spacing: 8) {
            TextField("Pallet label", text: $typed)
                .textFieldStyle(ThemeField())
                .palletLabelKeys()
                .focused($focused)
                .onSubmit { endRename() }
                #if os(macOS)
                .onExitCommand { renaming = false }
                #endif
                .frame(maxWidth: 320)
            HStack(spacing: 8) {
                PalletButton("Rename", nil, .main) { endRename() }
                PalletButton("Cancel") { renaming = false }
            }
        }
    }

    private func endRename() {
        renaming = false
        let to: String = Js.trim(typed)
        app.palletAct(false, { try PalletsLogic.renameAction(label, typed) }) { done in
            if done {
                app.store.selectPallet(to)
            }
        }
    }

    private var buttons: some View {
        let busy: Bool = app.state.whBusy
        let next: String? = calmly { try PalletsLogic.nextStatus(view) }
        return PalletFlow {
            if let status = next {
                PalletButton(PalletsLogic.nextStatusText(status), nil, status == "packed" ? .main : .plain) {
                    app.palletAct(false, { try PalletsLogic.statusAction(JList<String>.of(label), status) })
                }
                .disabled(busy)
            }
            if calm(false, { try PalletsLogic.canOptimize(view) }) {
                PalletButton("Optimize Pallet", "wand.and.stars") { optimize() }
                    .disabled(busy)
            }
            PalletButton("Label", "printer") {
                app.palletPrint("labels", { try PalletsLogic.labelsRequest(JList<String>.of(label)) })
            }
            .disabled(calm(true) { try PalletsLogic.printLabelDisabled(view) })
            if PalletsLogic.locked(view) {
                PalletButton("Record unloading") { unload() }
            } else {
                PalletButton("Delete the pallet", "trash", .danger, iconOnly: true) { delete() }
            }
        }
    }

    private func optimize() {
        app.palletAct(false, { try PalletsLogic.optimizeAction(label) }) { done in
            if done {
                optimized()
            }
        }
    }

    private func unload() {
        app.palletAsk(PalletsLogic.unloadQuestion(label)) {
            app.palletAct(false, { try PalletsLogic.unloadAction(label) })
        }
    }

    private func delete() {
        guard let question = calmly({ try PalletsLogic.deleteQuestion(view) }) else {
            return
        }
        app.palletAsk(question) {
            app.palletAct(false, { try PalletsLogic.deleteAction(label) }) { done in
                if done {
                    app.store.selectPallet(nil)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- the arrangement

/// The boxes of the pallet in 3D: as it is now or as proposed, up to a step of the build order.
struct PalletArrangement: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var cache: PalletCache
    @Binding var show: String
    @Binding var step: Int?

    let label: String
    let view: PyDict
    let pallet: PyDict
    /// The height of the picture; nil: all the room there is.
    let height: CGFloat?

    var body: some View {
        let showing: PyDict? = calmly { try PalletsLogic.showing(pallet, show) }
        if let shown = showing, calm(false, { try PalletsModel.drawable(shown) }), let scene = cache.scene(shown, app.state.project) {
            drawn(shown, scene)
        } else {
            nothing
        }
    }

    private var nothing: some View {
        let text: PalletsLogic.EmptyText? = calmly { try PalletsLogic.noArrangement(view) }
        return EmptyNote("square.stack.3d.up", text?.title ?? "No arrangement to show", text?.words.a ?? [])
    }

    private func drawn(_ shown: PyDict, _ scene: PalletScene.Pallet) -> some View {
        let total: Int = calm(0) { try PalletsLogic.shownStep(nil, shown) }
        let at: Int = Swift.max(1, Swift.min(total, step ?? total))
        return VStack(alignment: .leading, spacing: 8) {
            if calmly({ try Docs.map(pallet, "proposal") }) != nil {
                Picker("Arrangement shown", selection: which) {
                    Text("Now").tag("current")
                    Text("Proposed").tag("proposed")
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .frame(maxWidth: 280)
            }
            Text(calm("") { try PalletsModel.arrangementKind(PalletsLogic.showingProposal(pallet, show), pallet) })
                .font(.smMedium)
                .fixedSize(horizontal: false, vertical: true)
            if total > 1 {
                steps(at, total, shown)
            }
            PalletBoxesView(scene, at, "3D view of the pallet " + label)
                .frame(maxWidth: .infinity, minHeight: height ?? 200, maxHeight: height ?? .infinity)
                .clipShape(RoundedRectangle(cornerRadius: 5))
        }
    }

    private var which: Binding<String> {
        Binding<String>(get: { show }, set: { now in
            show = now
            step = nil
        })
    }

    /// Only for two boxes and more: a slider needs a range to slide in.
    private func steps(_ at: Int, _ total: Int, _ shown: PyDict) -> some View {
        let place = Binding<Double>(get: { Double(at) }, set: { step = Int($0.rounded()) })
        return HStack(spacing: 4) {
            Text("Build step")
                .font(.xs)
                .foregroundStyle(Color.faded)
            one("minus", "One box less", at > 1) { step = at - 1 }
            Slider(value: place, in: 1...Double(total)) {
                Text("Build step")
            }
            .labelsHidden()
            .accessibilityValue(calm("") { try PalletsLogic.stepText(at, shown) })
            one("plus", "One box more", at < total) { step = at + 1 }
            Text(calm("") { try PalletsLogic.stepText(at, shown) })
                .font(.xs)
                .monospacedDigit()
                .foregroundStyle(Color.faded)
                .fixedSize()
        }
    }

    private func one(_ symbol: String, _ name: String, _ can: Bool, _ go: @escaping () -> Void) -> some View {
        Button(action: go) {
            Image(systemName: symbol)
                .frame(minWidth: 32, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.words)
        .disabled(!can)
        .accessibilityLabel(name)
    }
}

// ---------------------------------------------------------------------- notices and facts

/// What is wrong with the pallet, or still to come.
struct PalletNotices: View {
    @EnvironmentObject private var app: AppModel
    let label: String
    let view: PyDict

    var body: some View {
        if let title = calmly({ try PalletsLogic.exceptionTitle(view, app.state.boot) }) {
            Callout(.DANGER, title, note) {
                PalletButton("Clear the exception") {
                    app.palletAct(false, { try PalletsLogic.clearExceptionAction(label) })
                }
            }
        }
        if let words = calmly({ try PalletsLogic.overHeightText(view, app.lengthUnit) }) {
            Callout(.WARNING, "", [words])
        }
        if let words = PalletsLogic.overWeightText(view) {
            Callout(.DANGER, "", [words])
        }
        if let words = calmly({ try PalletsLogic.moreExpectedText(view) }) {
            Callout(.INFO, "", [words])
        }
    }

    private var note: [String] {
        let words: String = calm("") { try Vals.str(Docs.map(view, "exception"), "note") }
        return words.isEmpty ? [] : [words]
    }
}

/// The facts about the pallet: size, weights, what it carries, where it goes and came from.
struct PalletFacts: View {
    @EnvironmentObject private var app: AppModel
    let label: String
    let view: PyDict
    let pallet: PyDict

    var body: some View {
        let carries: String? = calmly { try PalletsModel.carries(app.state.wh, label) }
        let stacked: Bool = calmly({ try PalletsLogic.stackText(view, carries) }) != nil
        let weightNote: String = calm("") { try Vals.str(view, "weight_note") }
        Card("Facts") {
            FactList(items(carries))
            if stacked && !PalletsLogic.locked(view) {
                PalletButton("Unstack") { unstack() }
                    .disabled(app.state.whBusy)
            }
            if !weightNote.isEmpty {
                Label(weightNote, systemImage: Tone.WARNING.symbol)
                    .font(.xs)
                    .foregroundStyle(Tone.WARNING.color)
            }
        }
    }

    /// The facts of the logic; the outline that is only estimated and what the pallet carries have their own marks.
    private func items(_ carries: String?) -> [FactItem] {
        let facts: JList<PalletsLogic.Fact> = calm(JList<PalletsLogic.Fact>()) {
            try PalletsLogic.facts(view, pallet, carries, app.lengthUnit, app.weightUnit)
        }
        let capacity: PyDict? = calmly { try Docs.map(view, "capacity") }
        return facts.a.enumerated().map { (i: Int, f: PalletsLogic.Fact) -> FactItem in
            if f.key == "Carries on top" {
                let pill: String = calm("") { try PalletsModel.capacityPill(capacity) }
                let tone: Tone = calm(Tone.NEUTRAL) { try PalletsModel.capacityTone(capacity) }
                let reason: String = f.note ?? ""
                return FactItem(i, f.key, f.value, reason.isEmpty ? pill : pill + " · " + reason, tone)
            }
            let warning: Bool = f.warning || (f.key == "Outline" && PalletsLogic.outlineEstimated(view))
            return FactItem(i, f.key, f.value, f.note, warning ? .WARNING : nil)
        }
    }

    private func unstack() {
        app.palletAsk(PalletsLogic.UNSTACK_QUESTION) {
            app.palletAct(false, { try PalletsLogic.unstackAction(label) })
        }
    }
}

// ---------------------------------------------------------------------- the proposal

/// A proposed arrangement compared with the pallet as it is, its build steps, and the decision about it.
struct PalletProposal: View {
    @EnvironmentObject private var app: AppModel
    @State private var open = false

    let label: String
    let view: PyDict
    let proposal: PyDict

    var body: some View {
        Card {
            PalletFlow(spacing: 6) {
                Pill(PalletsLogic.PROPOSAL_PILL, .INFO)
                if Vals.truthy(view, "stale_proposal") {
                    Pill(PalletsLogic.STALE_PILL, .WARNING)
                }
            }
            comparison
            checks
            Text(PalletsLogic.PROPOSAL_NOTE)
                .font(.xs)
                .foregroundStyle(Color.faded)
                .fixedSize(horizontal: false, vertical: true)
            buttons
            if open {
                steps
            }
        }
    }

    @ViewBuilder private var comparison: some View {
        let rows: [PalletsModel.Compare] = calm([]) { try PalletsModel.compare(proposal, app.lengthUnit, app.weightUnit).a }
        if !rows.isEmpty {
            Grid(alignment: .topLeading, horizontalSpacing: 10, verticalSpacing: 6) {
                GridRow {
                    Text("")
                        .accessibilityHidden(true)
                    Text("Now")
                    Text("Proposed")
                }
                .font(.xsMedium)
                ForEach(Array(rows.enumerated()), id: \.offset) { item in
                    GridRow {
                        Text(item.element.what)
                            .foregroundStyle(Color.faded)
                        Text(item.element.now)
                        Text(item.element.proposed)
                            .fontWeight(.medium)
                    }
                    .font(.sm)
                }
            }
        }
    }

    @ViewBuilder private var checks: some View {
        let validation: PyDict? = calmly { try Docs.map(proposal, "validation") }
        let warnings: [String] = calm([]) { try Vals.texts(validation, "notes").a }
        let notes: [String] = calm([]) { try Vals.texts(proposal, "notes").a }
        if let problems = calmly({ try PalletsLogic.failedProblems(proposal) }) {
            Callout(.DANGER, PalletsLogic.PROPOSAL_FAILED, [problems])
        }
        ForEach(Array(warnings.enumerated()), id: \.offset) { item in
            Callout(.WARNING, "", [item.element])
        }
        ForEach(Array(notes.enumerated()), id: \.offset) { item in
            Text(item.element)
                .font(.xs)
                .foregroundStyle(Color.faded)
        }
    }

    private var buttons: some View {
        PalletFlow {
            PalletButton("Confirm: rebuilt this way", nil, .main) { confirm() }
                .disabled(calm(true) { try PalletsModel.confirmDisabled(view, proposal) })
            PalletButton("Reject") {
                app.palletAct(false, { try PalletsLogic.arrangementAction(label, "reject") })
            }
            PalletButton(calm("Build steps") { try PalletsModel.stepsToggleText(open, proposal) }) { open.toggle() }
        }
    }

    private func confirm() {
        app.palletAsk(PalletsLogic.arrangementQuestion(label)) {
            app.palletAct(false, { try PalletsLogic.arrangementAction(label, "confirm") })
        }
    }

    private var steps: some View {
        let all: [PyDict] = calm([]) { try Docs.maps(proposal, "steps").a }
        let unit: String = app.lengthUnit
        return LazyVStack(alignment: .leading, spacing: 8) {
            ForEach(Array(all.enumerated()), id: \.offset) { item in
                PalletStepRow(step: item.element, lengthUnit: unit)
            }
        }
    }
}

/// One build step in words.
struct PalletStepRow: View {
    let step: PyDict
    let lengthUnit: String

    var body: some View {
        let name: String = calm("") { try PalletsModel.stepName(step) }
        let words: String = calm("") { try PalletsModel.stepWords(step, lengthUnit) }
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(calm("") { try Vals.text(step.get("n")) + "." })
                .monospacedDigit()
                .foregroundStyle(Color.faded)
                .frame(minWidth: 28, alignment: .trailing)
            Text(name).bold() + Text(words)
        }
        .font(.sm)
        .accessibilityElement(children: .combine)
    }
}
