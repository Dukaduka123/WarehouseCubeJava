import SwiftUI
import WarehouseCubeKit

/// Step 3: the search mode, one truck or several, and the advanced settings. Every control writes to
/// the settings of the project at once.
struct TruckStepThree: View {
    @EnvironmentObject var app: AppModel
    @Binding var advanced: Bool

    var body: some View {
        TruckStep(3, "Optimize", calm(false) { try TruckModel.optimizeStepDone(app.state) }) {
            modes
            planning
            if multi {
                TruckSeveralOptions(settings: settings)
            }
            DisclosureGroup(isExpanded: $advanced) {
                TruckAdvancedSettings(settings: settings)
                    .padding(.top, 8)
            } label: {
                Text("Advanced settings")
                    .font(.subheadline)
                    .frame(minHeight: TruckSize.touch)
            }
        }
    }

    private var settings: PyDict? {
        return calmly { try Docs.map(app.state.project, "settings") }
    }

    private var multi: Bool {
        return calm(false) { try TruckModel.multi(app.state) }
    }

    private var modes: some View {
        let list: JList<PyDict> = truckMaps(app.state.boot, "modes")
        let chosen: String = Docs.str(settings, "mode", "")
        return VStack(spacing: 4) {
            ForEach(Array(list.a.enumerated()), id: \.offset) { item in
                let key: String = Docs.str(item.element, "key", "")
                TruckModeCard(mode: item.element, current: key == chosen) {
                    app.store.setSettings(Docs.of("mode", key))
                }
            }
        }
        .disabled(app.state.job != nil)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Optimization mode")
    }

    private var planning: some View {
        Picker("How many trucks", selection: truckBinding(multi) { several in plan(several) }) {
            Text("One truck").tag(false)
            Text("Several trucks").tag(true)
        }
        .pickerStyle(.segmented)
        .labelsHidden()
        .disabled(app.state.job != nil)
    }

    private func plan(_ several: Bool) {
        if several {
            app.store.setSettings(TruckModel.planningMultiPatch(settings, truckMaps(app.state.project, "trucks")))
        } else {
            app.store.setSettings(Docs.of("planning", "single"))
        }
    }
}

/// One search mode to choose.
struct TruckModeCard: View {
    let mode: PyDict
    let current: Bool
    let choose: () -> Void

    var body: some View {
        Button(action: choose) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                TruckRadio(on: current)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(Docs.str(mode, "label", ""))
                            .font(.subheadline.weight(.medium))
                        Spacer(minLength: 8)
                        Text(calm("") { try TruckModel.targetText(mode) })
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .help(TruckLogic.TARGET_TIP)
                    }
                    Text(Docs.str(mode, "description", ""))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.leading)
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity, minHeight: TruckSize.touch, alignment: .leading)
            .background(current ? Color.accentColor.opacity(0.12) : Color.page, in: RoundedRectangle(cornerRadius: 8))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(current ? .isSelected : [])
        .accessibilityHint(TruckLogic.TARGET_TIP)
    }
}

/// What belongs to planning several trucks.
struct TruckSeveralOptions: View {
    @EnvironmentObject var app: AppModel
    let settings: PyDict?

    var body: some View {
        let trucks: JList<PyDict> = truckMaps(app.state.project, "trucks")
        let auto: Bool = Docs.bool(settings, "auto_allocate")
        VStack(alignment: .leading, spacing: 10) {
            TruckNote(TruckLogic.MULTI_TEXT)
            Toggle("Add trucks automatically until everything is loaded", isOn: truckBinding(auto) { on in
                app.store.setSettings(TruckModel.autoAllocatePatch(on, settings, trucks))
            })
            .font(.subheadline)
            if auto {
                kind(trucks)
                TruckNumberField(TruckLogic.MAX_TRUCKS, Docs.num(settings, "max_trucks")) { v in
                    if let patch = TruckLogic.maxTrucksPatch(v) {
                        app.store.setSettings(patch)
                    }
                }
            }
        }
        .padding(12)
        .background(Color.page, in: RoundedRectangle(cornerRadius: 10))
    }

    private func kind(_ trucks: JList<PyDict>) -> some View {
        let known: Bool = TruckModel.autoTruckKnown(settings, trucks)
        let chosen: String = known ? Docs.str(settings, "auto_truck_id", "") : ""
        return Labeled("Truck type to add") {
            TruckChoicePicker(title: "Truck type to add", choices: TruckLogic.autoTruckChoices(settings, trucks), chosen: chosen) { id in
                app.store.setSettings(TruckLogic.autoTruckPatch(id))
            }
        }
    }
}

/// A menu of choices.
struct TruckChoicePicker: View {
    let title: String
    let choices: JList<TruckModel.Choice>
    let chosen: String
    let choose: (String) -> Void

    var body: some View {
        Picker(title, selection: truckBinding(chosen, choose)) {
            ForEach(choices.a, id: \.value) { c in
                Text(c.label).tag(c.value)
            }
        }
        .pickerStyle(.menu)
        .labelsHidden()
        .frame(minHeight: TruckSize.touch)
    }
}

struct TruckAdvancedSettings: View {
    @EnvironmentObject var app: AppModel
    let settings: PyDict?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            time
            objective
            support
            flag("Support must be under the middle", "require_centered_support")
            flag("Every unit needs a clear path from the doors", "enforce_access")
            limits
            flag("Keep orders together", "keep_orders_together")
            flag("Load in delivery stop order", "enforce_stop_order")
            TruckStackRules(settings: settings)
        }
        .padding(12)
        .background(Color.page, in: RoundedRectangle(cornerRadius: 10))
    }

    private func number(_ field: TruckLogic.NumberField, hint: String? = nil, placeholder: String? = nil) -> some View {
        TruckNumberField(field, TruckLogic.fieldValue(field, settings), hint: hint, placeholder: placeholder) { v in
            app.store.setSettings(TruckLogic.fieldPatch(field, v))
        }
    }

    private var time: some View {
        let words: String = calm("mode default") { try TruckModel.timeLimitPlaceholder(try TruckModel.mode(app.state)) }
        return number(TruckLogic.TIME_LIMIT, placeholder: words)
    }

    private var objective: some View {
        let choices: JList<TruckModel.Choice> = calm(JList<TruckModel.Choice>()) { try TruckLogic.objectiveChoices(app.state.boot) }
        let hint: String? = calmly { try TruckLogic.objectiveHint(app.state.boot, settings) }
        return Labeled("Objective", hint: hint) {
            TruckChoicePicker(title: "Objective", choices: choices, chosen: Docs.str(settings, "objective", "")) { key in
                app.store.setSettings(Docs.of("objective", key))
            }
        }
    }

    private var support: some View {
        let label: String = TruckModel.minSupportLabel(settings)
        return Labeled(label, hint: "Share of a unit's base that must rest on something.") {
            Slider(value: truckBinding(percent) { v in app.store.setSettings(TruckLogic.minSupportPatch(v)) },
                   in: TruckLogic.SUPPORT_MIN...TruckLogic.SUPPORT_MAX, step: TruckLogic.SUPPORT_STEP)
                .accessibilityLabel(label)
        }
    }

    private var percent: Double {
        let p: Double = TruckModel.minSupportPercent(settings)
        return p.isFinite ? Swift.min(TruckLogic.SUPPORT_MAX, Swift.max(TruckLogic.SUPPORT_MIN, p)) : TruckLogic.SUPPORT_MIN
    }

    @ViewBuilder private var limits: some View {
        number(TruckLogic.REACH_LIMIT, hint: "How far a loader reaches over freight that is already in.")
        number(TruckLogic.WEIGHT_GUARD, hint: "A unit weighs at most this many times each unit it rests on. Empty: off.")
    }

    private func flag(_ words: String, _ key: String) -> some View {
        Toggle(words, isOn: truckBinding(Docs.bool(settings, key)) { on in app.store.setSettings(Docs.of(key, on)) })
            .font(.subheadline)
    }
}

/// Which category may stand on which.
struct TruckStackRules: View {
    @EnvironmentObject private var app: AppModel
    @State private var memo = TruckMemo<JList<String>>()
    private let settings: PyDict?

    init(settings: PyDict?) {
        self.settings = settings
    }

    var body: some View {
        let rules: JList<PyDict> = truckMaps(settings, "stack_rules")
        let categories: JList<String> = self.categories
        VStack(alignment: .leading, spacing: 8) {
            Text("Stacking rules by category")
                .font(.subheadline.weight(.medium))
                .accessibilityAddTraits(.isHeader)
            if let none = TruckLogic.noRulesText(rules, categories) {
                TruckNote(none)
            } else {
                ForEach(Array(rules.a.enumerated()), id: \.offset) { item in
                    card(rules, item.offset, item.element, categories)
                }
                TruckWideButton(title: "Add rule", symbol: "plus") {
                    store(Docs.append(rules, TruckModel.newRule(categories)))
                }
            }
        }
    }

    private var categories: JList<String> {
        let project: PyDict = app.state.project
        return memo.get([truckObject(project, "lines")], "") { TruckModel.categories(truckMaps(project, "lines")) }
    }

    private func store(_ rules: JList<PyDict>) {
        app.store.setSettings(Docs.of("stack_rules", rules))
    }

    private func card(_ rules: JList<PyDict>, _ i: Int, _ rule: PyDict, _ categories: JList<String>) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                category("Category on top", rule, "upper", categories) { v in store(TruckModel.withRule(rules, i, "upper", v)) }
                Spacer(minLength: 0)
                Button {
                    store(TruckModel.withoutRule(rules, i))
                } label: {
                    Image(systemName: "xmark")
                        .frame(minWidth: TruckSize.touch, minHeight: TruckSize.touch)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("Remove this rule")
            }
            TruckChoicePicker(title: "Allowed or not", choices: TruckLogic.RULE_CHOICES, chosen: TruckLogic.ruleChoice(rule)) { v in
                store(TruckModel.withRule(rules, i, "allowed", v == "yes"))
            }
            category("Category below", rule, "lower", categories) { v in store(TruckModel.withRule(rules, i, "lower", v)) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(8)
        .background(Color.card, in: RoundedRectangle(cornerRadius: 8))
    }

    private func category(_ title: String, _ rule: PyDict, _ key: String, _ categories: JList<String>, _ choose: @escaping (String) -> Void) -> some View {
        let stored: String = Docs.str(rule, key, "*")
        let now: String = stored.isEmpty ? "*" : stored
        return TruckChoicePicker(title: title, choices: TruckModel.categoryChoices(now, categories), chosen: now, choose: choose)
    }
}

// ---------------------------------------------------------------------- the action

private struct TruckReadiness {
    let blocker: String?
    let pallets: Int
}

/// The action of step 3: the button, or the progress of the running optimization.
struct TruckOptimizeAction: View {
    @EnvironmentObject private var app: AppModel
    @State private var memo = TruckMemo<TruckReadiness>()

    var body: some View {
        VStack(spacing: 8) {
            if let job = app.state.job {
                TruckJobProgress(job: job)
            } else {
                buttons(readiness)
            }
            if TruckLogic.showsJobError(app.state.jobError, app.state.job != nil) {
                Callout(.DANGER, TruckLogic.JOB_ERROR_TITLE, [app.state.jobError ?? ""])
            }
        }
    }

    private var readiness: TruckReadiness {
        let s: AppState = app.state
        return memo.get([s.project, s.truckProblems, s.lineProblems, s.whJob], "") {
            TruckReadiness(blocker: calm("The project cannot be read.") { try TruckModel.blocker(s) },
                           pallets: calm(0) { try TruckModel.loadedPallets(s) })
        }
    }

    @ViewBuilder private func buttons(_ ready: TruckReadiness) -> some View {
        let byPallet: Bool = TruckLogic.plansByPallet(ready.pallets)
        if byPallet {
            TruckWideButton(title: TruckLogic.PLAN_BY_PALLET, symbol: "sparkles", prominent: true) {
                app.store.setSection("planner")
                app.store.startWhJob("load_plan")
            }
            .disabled(!TruckLogic.canPlanByPallet(truckMaps(app.state.project, "trucks")))
            TruckNote(TruckModel.palletHint(ready.pallets))
                .multilineTextAlignment(.center)
        }
        TruckWideButton(title: TruckLogic.optimizeText(ready.pallets), symbol: byPallet ? nil : "sparkles", prominent: !byPallet) {
            app.store.optimize()
        }
        .disabled(ready.blocker != nil)
        if let why = ready.blocker {
            TruckNote(why)
                .multilineTextAlignment(.center)
        }
    }
}

/// How far the running optimization is, what it is doing, the best plan so far, and the way out.
struct TruckJobProgress: View {
    @EnvironmentObject var app: AppModel
    let job: Job

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.small)
                    .accessibilityHidden(true)
                Text(TruckModel.jobTitle(job.cancelling))
                Spacer(minLength: 8)
                Text(TruckModel.jobPercent(job.status))
                    .monospacedDigit()
            }
            .font(.subheadline.weight(.medium))
            TruckMeter(label: "Optimization progress", value: TruckLogic.jobProgress(job.status), color: .accentColor)
            TruckNote(TruckModel.jobStage(job.status))
            if let parts = best {
                (Text(parts.get(0)) + Text(parts.get(1)).fontWeight(.semibold) + Text(parts.get(2)))
                    .font(.caption)
                    .monospacedDigit()
            }
            TruckWideButton(title: "Cancel", symbol: "xmark") { app.store.cancelJob() }
                .disabled(!TruckLogic.canCancel(job.cancelling, job.id))
        }
    }

    private var best: JList<String>? {
        return calmly { try TruckModel.jobBest(job.status) }
    }
}
