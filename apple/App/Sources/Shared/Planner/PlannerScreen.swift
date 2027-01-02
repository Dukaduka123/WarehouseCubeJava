import SwiftUI
import WarehouseCubeKit

/// The Load Planner: the trailer planned from pallets. A new plan is a proposal next to the approved
/// one until the user approves it.
struct PlannerScreen: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var airbags = PlannerAirbags.shared

    /// "pending" or "approved": which plan is looked at while there are both.
    @State private var show = "pending"
    @State private var selected: String? = nil
    @State private var reason = ""
    @State private var more = false
    /// A plan is being made: when it is there, the page goes to it.
    @State private var awaited = false

    var body: some View {
        GeometryReader { geo in
            content(geo.size.width)
        }
        .background(Color.page)
        .onAppear { askAirbags() }
        .onChange(of: airbagKey) { _ in askAirbags() }
        .onChange(of: recordId) { _ in
            selected = nil
            reason = ""
        }
    }

    @ViewBuilder private func content(_ width: CGFloat) -> some View {
        if width >= 1240 {
            widest
        } else if width >= 820 {
            wide
        } else {
            narrow
        }
    }

    // ------------------------------------------------------------------ the three arrangements

    /// The settings, the trailer and the plan beside each other.
    private var widest: some View {
        HStack(spacing: 0) {
            settingsColumn
            Divider()
            if let r = record {
                VStack(alignment: .leading, spacing: 12) {
                    notices
                    PlannerTrailer(record: r, selected: $selected)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                .padding(16)
                Divider()
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        head(r)
                        details(r)
                    }
                    .padding(16)
                }
                .frame(width: 400)
            } else {
                Page {
                    notices
                    nothing
                }
            }
        }
    }

    /// The settings beside the plan.
    private var wide: some View {
        HStack(spacing: 0) {
            settingsColumn
            Divider()
            Page {
                notices
                plan(400)
            }
        }
    }

    /// Everything below each other; the settings that are seldom changed are folded away.
    private var narrow: some View {
        ScrollViewReader { proxy in
            page
                .onChange(of: app.state.whJob?.kind) { kind in
                    if kind == "load_plan" {
                        awaited = true
                    }
                }
                .onChange(of: pendingId) { id in
                    guard awaited, id != nil else {
                        return
                    }
                    awaited = false
                    show = "pending"
                    // once the new plan is laid out
                    DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(250)) {
                        withAnimation { proxy.scrollTo(PlannerScreen.planPlace, anchor: .top) }
                    }
                }
        }
    }

    private static let planPlace = "the plan"

    private var page: some View {
        Page {
            PlannerTruckCard()
            PlannerModeCard()
            Card {
                DisclosureGroup("Stacking, volume goal, airbags, pallet type", isExpanded: $more) {
                    EmptyView()
                }
                .font(.smMedium)
                .tint(Color.ink)
                .frame(minHeight: 28)
            }
            if more {
                seldom
            }
            Card { PlannerPlanBar() }
            notices
            plan(320)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    private var settingsColumn: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    PlannerTruckCard()
                    PlannerModeCard()
                    seldom
                }
                .padding(12)
            }
            .scrollDismissesKeyboard(.interactively)
            Divider()
            PlannerPlanBar()
                .padding(12)
        }
        .frame(width: 330)
        .sidePanel()
    }

    @ViewBuilder private var seldom: some View {
        PlannerStackingCard()
        PlannerGoalCard()
        PlannerAirbagCard()
        PlannerTypeCard()
    }

    // ------------------------------------------------------------------ the plan

    @ViewBuilder private func plan(_ height: CGFloat) -> some View {
        if let r = record {
            head(r)
                .id(PlannerScreen.planPlace)
            PlannerTrailer(record: r, selected: $selected)
                .frame(height: height)
            details(r)
        } else {
            nothing
        }
    }

    private var nothing: some View {
        EmptyNote("square.grid.3x3.topleft.filled", PlannerLogic.NO_PLAN.title, PlannerLogic.NO_PLAN.words.a)
    }

    private func head(_ r: PyDict) -> some View {
        PlannerHeadCard(record: r, pending: isPending(r), reason: $reason)
    }

    @ViewBuilder private func details(_ r: PyDict) -> some View {
        let bags: PyDict? = airbags.of(r)
        if let b = bags {
            PlannerAirbagList(airbags: b, lengthUnit: app.lengthUnit)
        } else if let text = airbags.none(r, app.lengthUnit) {
            Callout(.INFO, text.title, text.words.a)
        }
        PlannerResult(record: r, airbags: bags, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit)
        PlannerLeftOut(record: r)
        PlannerUnits(record: r, lengthUnit: app.lengthUnit, weightUnit: app.weightUnit, selected: $selected)
        PlannerVersions(load: load)
    }

    @ViewBuilder private var notices: some View {
        PlannerWhError(error: app.state.whError)
        if calm(false, { try PlannerModel.needsReview(app.state.wh, load) }) {
            Callout(.WARNING, PlannerLogic.REVIEW_TITLE, reviewReasons) {
                Button(PlannerLogic.REPLAN_TEXT) {
                    PlannerDoing.leaveFields()
                    PlannerDoing.plan(app.store)
                }
                .buttonStyle(.outline)
                .disabled(app.state.whJob != nil)
            }
        }
        if calm(false, { try PlannerLogic.bothPlans(load) }) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Showing")
                    .font(.xs)
                    .foregroundStyle(Color.faded)
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) { choices }
                        .frame(minWidth: 520)
                    VStack(spacing: 8) { choices }
                }
            }
        }
    }

    @ViewBuilder private var choices: some View {
        PlannerChoice(title: calm("") { try PlannerModel.showLabel("pending", load) }, words: nil, chosen: show == "pending") {
            show = "pending"
        }
        PlannerChoice(title: calm("") { try PlannerModel.showLabel("approved", load) }, words: nil, chosen: show == "approved") {
            show = "approved"
        }
    }

    // ------------------------------------------------------------------ what the state says

    private var load: PyDict? {
        calmly { try Docs.map(app.state.project, "load") }
    }

    private var record: PyDict? {
        calmly { try PlannerModel.record(load, show) }
    }

    private var recordId: String? {
        Docs.str(record, "id")
    }

    private var pendingId: String? {
        Docs.str(calmly { try Docs.map(load, "pending") }, "id")
    }

    private var reviewReasons: [String] {
        calm([]) { try PlannerModel.reviewReasons(app.state.wh, 6).a }
    }

    private func isPending(_ r: PyDict) -> Bool {
        calm(false) { try PlannerLogic.isPending(load, r) }
    }

    private var airbagKey: PlannerAirbagKey? {
        guard let r = record else {
            return nil
        }
        let unit: String = app.lengthUnit
        return PlannerAirbagKey(record: ObjectIdentifier(r), pending: isPending(r), min: airbags.minCm(unit), max: airbags.maxCm(unit))
    }

    private func askAirbags() {
        if let r = record {
            airbags.ask(app.store, r, isPending(r), app.lengthUnit)
        }
    }
}
