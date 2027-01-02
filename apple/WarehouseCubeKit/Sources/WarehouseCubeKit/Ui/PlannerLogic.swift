import Foundation

/**
 * What the Load Planner and the pallet results decide and say beside `PlannerModel` and
 * `WhResultsModel`: the actions and requests, when a button is disabled, the words. Taken out
 * of the Java classes that draw; each function names its place there. The pallet settings are
 * changed with `PalletsLogic.settingsAction(patch)`.
 */
public enum PlannerLogic {

    // ------------------------------------------------------------------ the running calculation

    /** Java: `JobProgress.text`. The words for a calculation: its stage, or what it is when the backend names none, and the percentage once there is one. */
    public static func jobText(_ job: WhJob) throws -> String {
        let progress: Double = try Docs.num(job.status, "progress", 0.0)
        let pct: Int = jLong(try Js.round(progress * 100))
        var stage: String = try Docs.str(job.status, "stage", "")
        if stage.isEmpty {
            stage = job.kind == "consolidate" ? "Consolidating…" : "Planning the load…"
        }
        return stage + (pct > 0 ? " (" + String(pct) + "%)" : "")
    }

    // ------------------------------------------------------------------ the settings

    public static let BY_TRUCK_WORDS = "The whole manifest. Pallets that are not ready get a reserved, forecast position."
    public static let BY_PACKED_WORDS = "Only pallets confirmed as Packed. Nothing in packing is planned."
    public static let RESERVE_WORDS = "Ready pallets load first; the rest of the manifest is fitted behind them as a forecast."
    public static let UNVERIFIED_WORDS = "Stacks without known weights or load-bearing information. They are marked "
            + "UNVERIFIED and are not a validated arrangement."
    public static let GOAL_WORDS = "The plan is compared with this figure. It does not limit what is "
            + "loaded. Plan again after changing it."

    /** Java: `PlannerScreen.mode`. Another mode keeps the choice about reserved space; `reserve` null leaves it as it is. */
    public static func modeAction(_ load: PyDict?, _ mode: String, _ reserve: Bool?) throws -> PyDict {
        return try PlannerModel.modeAction(mode, reserve ?? Vals.truthy(load, "reserve"))
    }

    /** Java: `PlannerScreen.draw`. The choice about reserved space is there in the mode "by packed status" only. */
    public static func reserveShown(_ load: PyDict?) -> Bool {
        return Vals.has(load, "mode", "by_packed")
    }

    /** Java: `PlannerScreen.draw`. The ways of stacking, as the backend names them. */
    public static func stackOptions(_ boot: PyDict?) throws -> JList<PalletsLogic.Option> {
        let out = JList<PalletsLogic.Option>()
        for m in try Vals.rows(boot, "stack_modes") {
            out.add(PalletsLogic.Option(try Vals.str(m, "key"), try Vals.str(m, "label")))
        }
        return out
    }

    /** Java: `PlannerScreen.draw`. The words under the chosen way of stacking. */
    public static func stackWords(_ boot: PyDict?, _ settings: PyDict?) throws -> String {
        let key: String = try Vals.str(settings, "stack_mode")
        let mode: PyDict? = try Docs.byKey(Docs.maps(boot, "stack_modes"), "key", key)
        return try Vals.str(mode, "description")
    }

    /** Java: `PlannerScreen.draw`. The other choices about stacks are there unless pallets are not stacked at all. */
    public static func stacksShown(_ settings: PyDict?) -> Bool {
        return !Vals.has(settings, "stack_mode", "single")
    }

    /** Java: `PlannerScreen.setIfThere`. The patch for a size that must be there (`length_cm`, `width_cm`, `max_height_cm`); null for none or zero. */
    public static func requiredPatch(_ key: String, _ v: Double?) throws -> PyDict? {
        guard let value = v, value != 0 else {
            return nil
        }
        return try Docs.of(key, value)
    }

    /** Java: `PlannerScreen` (its fields `stack_clearance_cm` and `deck_height_cm`). An emptied field is zero. */
    public static func zeroPatch(_ key: String, _ v: Double?) throws -> PyDict {
        return try Docs.of(key, v ?? 0.0)
    }

    /** Java: `PlannerScreen` (its fields `tare_kg`, `max_gross_kg`, `equipment_max_kg`, `equipment_lift_height_cm`). An emptied field is not known. */
    public static func optionalPatch(_ key: String, _ v: Double?) throws -> PyDict {
        return try Docs.of(key, v)
    }

    /** Java: `PlannerScreen.draw`. The hint under the weight of a pallet; null when it is entered. */
    public static func tareHint(_ settings: PyDict?) throws -> String? {
        return try Docs.num(settings, "tare_kg") == nil ? "Not entered: gross weights are unknown" : nil
    }

    /** Java: `PlannerScreen.draw`. The words behind the volume goal. */
    public static func goalUnit(_ lengthUnit: String) throws -> String {
        return try Units.volumeUnit(lengthUnit) + " of freight (boxes only)"
    }

    /** Java: `PlannerScreen.commitGoal`. The patch for a typed goal; null when it is the stored one. */
    public static func goalPatch(_ typed: String, _ settings: PyDict?, _ lengthUnit: String) throws -> PyDict? {
        let m3: Double? = try PlannerModel.goalValue(typed, lengthUnit)
        let stored: Double? = try Docs.num(settings, "volume_goal_m3")
        if try !PlannerModel.goalChanged(m3, stored) {
            return nil
        }
        return try Docs.of("volume_goal_m3", m3)
    }

    /** Java: `PlannerScreen.draw`. */
    public static func planDisabled(_ truck: PyDict?, _ jobRunning: Bool, _ busy: Bool) -> Bool {
        return truck == nil || jobRunning || busy
    }

    /** Java: `PlannerScreen.draw`. The words of the button that plans. */
    public static func planText(_ load: PyDict?) throws -> String {
        let has: Bool = try Docs.map(load, "plan") != nil || Docs.map(load, "pending") != nil
        return try PlannerModel.planButton(has)
    }

    /** Java: `PlannerScreen.draw`. */
    public static let NO_PLAN = PalletsLogic.EmptyText("No pallet loading plan yet", JList<String>.of(
            "Choose a planning mode and press Plan the load. The trailer is planned from the pallets, by the same engine and under "
                    + "the same checks as a box-by-box plan.",
            "Loose freight that is not on pallets is planned box by box in the Truck section."))

    public static let REVIEW_TITLE = "The approved plan needs review"
    public static let REPLAN_TEXT = "Replan — loaded pallets stay where they are"

    // ------------------------------------------------------------------ airbags

    /** Java: `PlannerScreen.airbagMinCm`. The smallest gap that gets an airbag: what the user typed, else the usual width in the unit of the project. */
    public static func airbagMinCm(_ typed: Double?, _ lengthUnit: String) throws -> Double {
        return try typed ?? PlannerModel.airbagMinGap(lengthUnit)
    }

    /** Java: `PlannerScreen.airbagMaxCm`. The thickness one airbag fills: what the user typed, else the usual width in the unit of the project. */
    public static func airbagMaxCm(_ typed: Double?, _ lengthUnit: String) throws -> Double {
        return try typed ?? PlannerModel.airbagMaxGap(lengthUnit)
    }

    /** Java: `PlannerScreen.airbagRange`. What is wrong with the second width; null when nothing is. */
    public static func airbagError(_ min: Double?, _ max: Double?) -> String? {
        guard let low = min, let high = max else {
            return nil
        }
        return low > 0 && high > 0 && high < low ? "Smaller than the first width" : nil
    }

    /** Java: `PlannerScreen.airbagRange`. Are the typed widths taken: they are a range, and another one than the present. */
    public static func airbagRangeTaken(_ min: Double?, _ max: Double?, _ minNow: Double, _ maxNow: Double) throws -> Bool {
        guard try PlannerModel.airbagRange(min, max), let low = min, let high = max else {
            return false
        }
        return !(low == minNow && high == maxNow)
    }

    /** Java: `PlannerScreen.askAirbags`. What the backend's `wh_airbags` is asked for the record on screen. */
    public static func airbagsRequest(_ record: PyDict, _ pending: Bool, _ min: Double, _ max: Double) throws -> PyDict {
        let load: PyDict = try Docs.of(pending ? "pending" : "plan", record)
        let project: PyDict = try Docs.of("load", load)
        return try Docs.of("project", project, "which", pending ? "pending" : "approved", "min_gap_cm", min, "max_gap_cm", max)
    }

    /**
     * Java: `PlannerScreen.record`. The airbags that were worked out for this plan (a plan keeps its
     * id while the project around it changes); for another plan, none until its own arrive.
     */
    public static func airbagsFor(_ record: PyDict, _ askedFor: PyDict?, _ airbags: PyDict?) throws -> PyDict? {
        guard let asked = askedFor else {
            return nil
        }
        let same: Bool = try Vals.str(asked, "id") == Vals.str(record, "id")
        return try same && PlannerModel.hasAirbags(airbags) ? airbags : nil
    }

    /**
     * The widest gap inside the load that is narrower than `min` and so gets no airbag (cm); null when
     * the floor is full. Only in the Swift app, which says so where the desktop shows nothing.
     */
    public static func airbagWidest(_ record: PyDict, _ min: Double) throws -> Double? {
        let found: PyDict = try Airbags.of(record, nil, Docs.of("min_gap_cm", Swift.min(1.0, min), "max_gap_cm", Swift.max(45.0, min)))
        var widest: Double = 0
        for v in try Docs.maps(found, "voids") {
            widest = Swift.max(widest, Docs.num(v, "gap_cm", 0))
        }
        return widest > 0 && widest < min ? widest : nil
    }

    /** What is said of a plan without airbags; null while they are not worked out yet, and when there are some. */
    public static func airbagsNone(_ record: PyDict, _ askedFor: PyDict?, _ airbags: PyDict?, _ widest: Double?,
                                   _ lengthUnit: String) throws -> PalletsLogic.EmptyText? {
        guard let asked = askedFor, let none = airbags, try Vals.str(asked, "id") == Vals.str(record, "id"),
              try !PlannerModel.hasAirbags(none) else {
            return nil
        }
        let low: String = try Units.formatLength(Docs.num(Docs.map(none, "options"), "min_gap_cm"), lengthUnit)
        let words = JList<String>()
        words.add("No gap inside the load has room for an airbag from " + low + " on.")
        if let w = widest {
            words.add(try "The widest gap is " + Units.formatLength(w, lengthUnit) + ". To fill it, lower “Airbag from gap” in the settings.")
        }
        words.add("The free length behind the load gets no airbags: secure the last pallets as your procedure says.")
        return PalletsLogic.EmptyText("No airbags in this plan", words)
    }

    // ------------------------------------------------------------------ one plan record

    /** Java: `PlannerScreen.draw`. Is the record on screen the new plan. */
    public static func isPending(_ load: PyDict?, _ record: PyDict?) throws -> Bool {
        guard let pending = try Docs.map(load, "pending") else {
            return false
        }
        return pending === record
    }

    /** Java: `PlannerScreen.draw`. There is a choice of plans when there is a new one beside the approved. */
    public static func bothPlans(_ load: PyDict?) throws -> Bool {
        return try Docs.map(load, "pending") != nil && Docs.map(load, "plan") != nil
    }

    /** Java: `PlannerScreen.recordPanel`. */
    public static func approveAction(_ reason: String) throws -> PyDict {
        return try Docs.of("type", "load_decide", "decision", "approve", "reason", reason)
    }

    /** Java: `PlannerScreen.recordPanel`. */
    public static func rejectAction() throws -> PyDict {
        return try Docs.of("type", "load_decide", "decision", "reject")
    }

    /** Java: `PlannerScreen.record`. Did the plan pass its checks. */
    public static func valid(_ record: PyDict) throws -> Bool {
        return Vals.truthy(try Docs.map(record, "plan"), "valid")
    }

    /** Java: `PlannerScreen.record`. A plan that failed its checks cannot be approved. */
    public static func approveDisabled(_ record: PyDict, _ busy: Bool) throws -> Bool {
        return try busy || !valid(record)
    }

    /** Java: `PlannerScreen.record`. What the plan is, and whether it passed the checks. */
    public static func headPills(_ record: PyDict, _ pending: Bool) throws -> JList<PalletsLogic.PillText> {
        let ok: Bool = try valid(record)
        let state: String = try PlannerModel.stateText(record, pending)
        return JList<PalletsLogic.PillText>.of(
                PalletsLogic.PillText(pending ? Tone.WARNING : Tone.SUCCESS, state),
                PalletsLogic.PillText(ok ? Tone.SUCCESS : Tone.DANGER, ok ? "Passed the checks" : "FAILED the checks"))
    }

    /** Java: `PlannerScreen.record`. How a new plan differs from the approved one; null for the first plan. */
    public static func diffSummary(_ record: PyDict) throws -> String? {
        let diff: PyDict? = try Docs.map(record, "diff")
        if Vals.truthy(diff, "first") {
            return nil
        }
        return try "Compared with the approved plan: " + Vals.str(diff, "summary")
    }

    /** Java: `PlannerScreen.record`. The changes one by one: the label of the pallet, then the words after it. */
    public static func diffChanges(_ record: PyDict) throws -> JList<JList<String>> {
        let out = JList<JList<String>>()
        for c in try Vals.rows(Docs.map(record, "diff"), "changes") {
            let words: String = try ": " + Vals.str(c, "text")
            out.add(JList<String>.of(try Vals.str(c, "label"), words))
        }
        return out
    }

    /** Java: `PlannerScreen.record`. Under the changes: that loaded pallets stay; null when none is loaded. */
    public static func stayText(_ record: PyDict) throws -> String? {
        let m: PyDict? = try Docs.map(record, "metrics")
        return try Vals.num(m, "loaded_pallets") > 0 ? PlannerModel.loadedStay(m) : nil
    }

    /** Java: `PlannerScreen.record`. The figures of a plan; the airbags after the first row of tiles, so that they are seen without scrolling. */
    public static func figures(_ record: PyDict, _ airbags: PyDict?, _ lengthUnit: String, _ weightUnit: String) throws -> JList<PlannerModel.Figure> {
        let out = JList<PlannerModel.Figure>(try PlannerModel.figures(record, lengthUnit, weightUnit))
        if let bags = airbags {
            out.insert(Swift.min(2, out.size()), try PlannerModel.airbagFigure(bags, lengthUnit))
        }
        return out
    }

    /** Java: `PlannerScreen.record`. What was left out and why: the label, then the words after it. `PlannerModel.waitingText` stands above when pallets wait. */
    public static func leftOut(_ record: PyDict) throws -> JList<JList<String>> {
        let out = JList<JList<String>>()
        for e in try Vals.rows(record, "excluded") {
            let words: String = try ": " + Vals.str(e, "reason")
            out.add(JList<String>.of(try Vals.str(e, "label"), words))
        }
        for e in try Vals.rows(record, "unverified") {
            let words: String = try " was not stacked on: " + Vals.str(e, "reason")
            out.add(JList<String>.of(try Vals.str(e, "label"), words))
        }
        return out
    }

    /** Java: `PlannerScreen.unitRow`. The pills of a unit: a banded stack, and how sure a stack is. */
    public static func unitPills(_ u: PyDict) -> JList<PalletsLogic.PillText> {
        let out = JList<PalletsLogic.PillText>()
        if Vals.truthy(u, "built") {
            out.add(PalletsLogic.PillText(Tone.INFO, "Banded stack, loaded as one"))
        }
        if Vals.has(u, "stack", "unverified") {
            out.add(PalletsLogic.PillText(Tone.DANGER, "UNVERIFIED stack"))
        }
        if Vals.has(u, "stack", "forecast") {
            out.add(PalletsLogic.PillText(Tone.WARNING, "Forecast stack"))
        }
        if Vals.has(u, "stack", "verified") && Vals.has(u, "tier", "upper") {
            out.add(PalletsLogic.PillText(Tone.SUCCESS, "Verified stack"))
        }
        return out
    }

    /** Java: `PlannerScreen.record`. The versions of the plan, the newest first. */
    public static func versions(_ load: PyDict?) throws -> PyList {
        let out: PyList = try Docs.list(load, "versions").copy()
        out.reverse()
        return out
    }

    // ------------------------------------------------------------------ the results

    /** Java: `WhResultsScreen.draw`. What the results show: "working", "nothing" or "figures". */
    public static func resultsShape(_ wh: PyDict?, _ project: PyDict?) throws -> String {
        if wh == nil {
            return "working"
        }
        return try Docs.list(project, "lines").isEmpty() ? "nothing" : "figures"
    }

    public static let RESULTS_WORKING = "Working out the figures…"
    public static let RESULTS_NOTHING = PalletsLogic.EmptyText("Nothing to report yet", JList<String>.of("Import freight first."))
    public static let RESULTS_NO_PLAN = "No approved pallet loading plan."
    /** The title over the problems of `accountingProblems`. */
    public static let ACCOUNTING_TITLE = "The freight count does not add up"

    /** Java: `WhResultsScreen.draw`. What does not add up in the freight count; null when it does: then `WhResultsModel.accounted` is said. */
    public static func accountingProblems(_ results: PyDict?) throws -> String? {
        let accounting: JList<String> = try Vals.texts(results, "accounting")
        return accounting.isEmpty() ? nil : jJoin(" ", accounting)
    }
}
