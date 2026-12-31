import Foundation

/** The rules and the words of the Consolidation section, apart from its controls. */
public enum ConsolidationModel {

    /** What a plan's status reads as. */
    public static func statusLabel(_ status: String?) -> String {
        switch status ?? "" {
        case "proposed":
            return "Proposed — nothing changed"
        case "approved":
            return "Approved — transfers not confirmed"
        case "confirmed":
            return "Carried out and confirmed"
        case "rejected":
            return "Rejected"
        default:
            return ""
        }
    }

    public static func statusTone(_ status: String?) -> Tone {
        switch status ?? "" {
        case "proposed":
            return Tone.INFO
        case "approved":
            return Tone.WARNING
        case "confirmed":
            return Tone.SUCCESS
        default:
            return Tone.NEUTRAL
        }
    }

    // ------------------------------------------------------------------ choosing the pallets

    /** The pallets that hold boxes: emptied pallets and pallets without boxes are not offered. */
    public static func views(_ wh: PyDict?) throws -> PyList {
        let out = PyList()
        for v in try Vals.rows(wh, "views") {
            let boxes: Double = try Vals.has(v, "state", "empty") ? 0.0 : Vals.num(v, "boxes")
            if boxes > 0 {
                out.add(v)
            }
        }
        return out
    }

    /** The destinations of those pallets, each once, in order of their letters. */
    public static func destinations(_ views: PyList) throws -> JList<String> {
        let out = JTreeSet<String>({ (a: String, b: String) -> Int in jCompare(a, b) })
        for v in try Py.maps(views) {
            let d: String = try Vals.str(v, "destination")
            if !d.isEmpty {
                out.add(d)
            }
        }
        return JList<String>(out.items())
    }

    /** The pallets listed: all, or those of one destination. */
    public static func shown(_ views: PyList, _ destination: String?) throws -> PyList {
        let wanted: String = destination ?? ""
        let out = PyList()
        for v in try Py.maps(views) {
            if wanted.isEmpty || Vals.has(v, "destination", wanted) {
                out.add(v)
            }
        }
        return out
    }

    /** The listed pallets that can be consolidated: the backend names no reason against it. */
    public static func eligible(_ shown: PyList) throws -> PyList {
        let out = PyList()
        for v in try Py.maps(shown) {
            if !Vals.truthy(v, "eligible") {
                out.add(v)
            }
        }
        return out
    }

    /** The labels of the picked pallets among those that can be consolidated, in the order of the list. */
    public static func chosen(_ eligible: PyList, _ picked: JSet<String>) throws -> JList<String> {
        let out = JList<String>()
        for v in try Py.maps(eligible) {
            if let label = try Docs.str(v, "label"), picked.contains(label) {
                out.add(label)
            }
        }
        return out
    }

    public static func pickAllText(_ chosen: Int, _ eligible: Int) -> String {
        return chosen == eligible && eligible > 0 ? "Clear" : "All eligible (" + String(eligible) + ")"
    }

    /** What "pick all" leaves picked: nothing when all are picked already, else every pallet that can be consolidated. */
    public static func pickAll(_ chosen: Int, _ eligible: PyList) throws -> JList<String> {
        let out = JList<String>()
        if chosen == eligible.size() {
            return out
        }
        for v in try Py.maps(eligible) {
            // PORT: a view without a label would be a null in Java's list
            out.add(try Vals.str(v, "label"))
        }
        return out
    }

    /** The grey line of a pallet in the list. */
    public static func rowSummary(_ v: PyDict, _ lengthUnit: String) throws -> String {
        let destination: String = try Vals.str(v, "destination")
        let boxes: String = try Format.plural(Vals.num(v, "boxes"), "box", "boxes")
        let height: String = try Vals.truthy(v, "height_cm") ? Units.formatLength(Docs.num(v, "height_cm"), lengthUnit) : "height ?"
        return boxes + " · " + height + (Vals.has(v, "dims_source", "estimate") ? " (est.)" : "")
                + (destination.isEmpty ? "" : " · " + destination)
    }

    public static func consolidateText(_ chosen: Int) throws -> String {
        return try "Consolidate " + (chosen >= 2 ? Format.plural(Double(chosen), "pallet") : "Pallets")
    }

    /** The target number of pallets as it is sent: nothing typed and anything that is no number are "no target". */
    public static func target(_ typed: String?) throws -> Any? {
        guard let t = typed else {
            return nil
        }
        if try Js.trim(t).isEmpty {
            return nil
        }
        let n: Double = try Vals.toNumber(t)
        if n.isNaN || n.isInfinite {
            return nil
        }
        return try Vals.number(n)
    }

    /** What the calculation is asked for. */
    public static func request(_ chosen: JList<String>, _ strategy: Any?, _ target: String?) throws -> PyDict {
        let number: Any? = try ConsolidationModel.target(target)
        return try Docs.of("labels", PyList(chosen.anyItems()), "strategy", strategy, "target", number)
    }

    // ------------------------------------------------------------------ a plan

    /** The plan shown: the chosen one, or the newest; null when there is none. */
    public static func current(_ plans: PyList, _ selected: String?) throws -> PyDict? {
        if let id = selected, let plan = try Docs.byKey(Docs.maps(plans), "id", id) {
            return plan
        }
        return try plans.isEmpty() ? nil : Py.map(plans.get(plans.size() - 1))
    }

    /** One line of the list of plans. */
    public static func planOption(_ p: PyDict) throws -> String {
        let m: PyDict = try jNeed(Docs.map(p, "metrics"))
        let at: String = try Format.dateTime(Docs.str(p, "created_at"))
        let original: String = try Vals.text(m.get("original_pallets"))
        let proposed: String = try Vals.text(m.get("proposed_pallets"))
        let status: String = statusLabel(try Docs.str(p, "status"))
        return at + " · " + original + " → " + proposed + " pallets · " + status
    }

    public static func stacking(_ plan: PyDict) -> Bool {
        return Vals.has(plan, "kind", "stack")
    }

    public static func allDone(_ plan: PyDict) throws -> Bool {
        for t in try Vals.rows(plan, "transfers") {
            if !Vals.truthy(t, "done") {
                return false
            }
        }
        return true
    }

    /**
     * May the plan not be approved now: while another change is on its way, when it did not pass
     * the checks, or when it has nothing to do. A plan that stacks whole pallets moves no box
     * and can be approved: what counts is that it has steps to carry out.
     */
    public static func approveDisabled(_ plan: PyDict, _ busy: Bool) throws -> Bool {
        let ok: Bool = Vals.truthy(try Docs.map(plan, "validation"), "ok")
        let nothing: Bool = try Docs.list(plan, "transfers").isEmpty()
        return busy || !ok || nothing
    }

    public static func strategyLine(_ plan: PyDict, _ strategies: PyList) throws -> String {
        let strategy: PyDict? = try Docs.byKey(Docs.maps(strategies), "key", plan.get("strategy"))
        let name: String = try strategy != nil ? Vals.str(strategy, "label") : Vals.str(plan, "strategy")
        return try name + " · " + Format.dateTime(Docs.str(plan, "created_at"))
    }

    /** A figure card of a plan: label, value, note, and whether the value is set off (success or warning). */
    public final class Figure: Equatable {
        public let label: String
        public let value: String
        public let note: String?
        public let tone: Tone?

        public init(_ label: String, _ value: String, _ note: String?, _ tone: Tone?) {
            self.label = label
            self.value = value
            self.note = note
            self.tone = tone
        }

        public static func == (_ a: Figure, _ b: Figure) -> Bool {
            return a.label == b.label && a.value == b.value && a.note == b.note && a.tone == b.tone
        }
    }

    public static func figures(_ plan: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Figure> {
        let m: PyDict = try jNeed(Docs.map(plan, "metrics"))
        let out = JList<Figure>()
        let stacks: Double = try Vals.num(m, "stacks")
        let steps: Double = try Vals.num(m, "transfer_steps")
        if stacking(plan) {
            let floor: String = try Vals.text(m.get("floor_positions_before")) + " → " + Vals.text(m.get("floor_positions_after"))
            out.add(Figure("Floor positions", floor, try Format.plural(stacks, "stack") + " of two pallets", stacks > 0 ? Tone.SUCCESS : nil))
            out.add(Figure("Boxes moved by hand", "0", try Format.plural(steps, "pallet lift") + " with the handling equipment", nil))
        } else {
            let pallets: String = try Vals.text(m.get("original_pallets")) + " → " + Vals.text(m.get("proposed_pallets"))
            let gone: String = try Vals.text(m.get("eliminated"))
            let share: String = try Vals.text(m.get("reduction_pct"))
            let eliminated: Double = try Vals.num(m, "eliminated")
            out.add(Figure("Pallets", pallets, gone + " eliminated (" + share + "%)", eliminated > 0 ? Tone.SUCCESS : nil))
            let moves: String = try Format.plural(steps, "move")
            let minutes: String = try Vals.text(m.get("handling_minutes_estimate"))
            out.add(Figure("Boxes to transfer", try Format.count(Docs.num(m, "boxes_to_transfer")),
                    moves + " · about " + minutes + " min by hand (assumption)", nil))
        }
        let before: String = try Units.formatLength(Docs.num(m, "tallest_before_cm"), lengthUnit)
        let after: String = try Units.formatLength(Docs.num(m, "tallest_after_cm"), lengthUnit)
        out.add(Figure("Tallest pallet", before + " → " + after, nil, nil))
        let validated: Bool = Vals.truthy(try Docs.map(plan, "validation"), "weight_validated")
        out.add(Figure("Gross weight", try WhLabels.grossText(Docs.num(m, "gross_after_kg"), weightUnit),
                validated ? "weights known" : "NOT validated", validated ? nil : Tone.WARNING))
        return out
    }

    /** How a set of pallets loads into the selected truck, in words. */
    public static func fitText(_ fit: PyDict?, _ lengthUnit: String) throws -> String {
        guard let f = fit else {
            return "not evaluated"
        }
        let loaded: String = try Vals.text(f.get("loaded_pallets"))
        let total: String = try Vals.text(f.get("total_pallets"))
        let product: String = try Units.formatVolume(Docs.num(f, "loaded_product_m3"), lengthUnit)
        let stacks: String = try Vals.text(f.get("stacks"))
        let length: String = try Units.formatLength(Docs.num(f, "load_length_cm"), lengthUnit)
        let pallets: String = loaded + " of " + total + " pallets, "
        return pallets + product + " of product, " + stacks + " stacks, " + length + " of floor length"
    }

    /** The notes of a plan: those of its checks, then its own. */
    public static func notes(_ plan: PyDict) throws -> JList<String> {
        let out: JList<String> = try Vals.texts(Docs.map(plan, "validation"), "notes")
        out.addAll(try Vals.texts(plan, "notes"))
        return out
    }

    public static func noteTone(_ note: String) -> Tone {
        return note.jContains("NOT") ? Tone.WARNING : Tone.INFO
    }

    /** The first five problems of a plan that failed its checks, as one paragraph. */
    public static func problems(_ plan: PyDict) throws -> String {
        let all: JList<String> = try Vals.texts(Docs.map(plan, "validation"), "problems")
        return jJoin(" ", all.subList(0, Swift.min(5, all.size())))
    }

    /** The grey words after a stacking move: height and weight of the stack. */
    public static func stackWords(_ t: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        let height: String = try Units.formatLength(Docs.num(t, "height_cm"), lengthUnit)
        let gross: String = try WhLabels.grossText(Docs.num(t, "gross_kg"), weightUnit)
        return "· " + height + " high · " + gross
    }

    /** Is a step shown as done: struck through once the plan is approved. */
    public static func struck(_ plan: PyDict, _ transfer: PyDict) -> Bool {
        return Vals.truthy(transfer, "done") && !Vals.has(plan, "status", "proposed")
    }

    public static func transferNote(_ stacking: Bool) -> String {
        if stacking {
            return "Nothing is stacked by approving. After approval, tick each stack as it is built and banded; the pallet records change only when you "
                    + "confirm them all."
        }
        return "Nothing is moved by approving. After approval, tick each transfer as it is done; the pallet records change only when you confirm "
                + "them all."
    }

    /** The question before the plan is confirmed: title, words, button. */
    public static func confirmQuestion(_ plan: PyDict) throws -> JList<String> {
        let m: PyDict? = try Docs.map(plan, "metrics")
        if stacking(plan) {
            let stacks: String = try Format.plural(Vals.num(m, "stacks"), "stack")
            let words: String = "Confirming records " + stacks
                    + " of two pallets. Confirm only when each upper pallet physically stands on the pallet named and the two are banded together."
            return JList<String>.of("Were all stacks built and banded?", words, "Yes, record the stacks")
        }
        let boxes: String = try Format.plural(Vals.num(m, "boxes_to_transfer"), "box", "boxes")
        let pallets: String = try Format.plural(Vals.num(m, "eliminated"), "pallet")
        let words: String = "Confirming updates the pallet records: " + boxes + " move, " + pallets
                + " become empty. Confirm only when the boxes physically stand on the pallets named."
        return JList<String>.of("Were all transfers carried out?", words, "Yes, update the pallets")
    }

    // ------------------------------------------------------------------ resulting pallets

    /** "8 × A-100, 20 × B-200" */
    public static func contentsText(_ r: PyDict) throws -> String {
        let parts = JList<String>()
        for c in try Vals.rows(r, "contents") {
            parts.add(try Vals.text(c.get("count")) + " × " + nameOf(c))
        }
        return jJoin(", ", parts)
    }

    public static func nameOf(_ c: PyDict) throws -> String {
        let sku: String = try Vals.str(c, "sku")
        return try !sku.isEmpty ? sku : Vals.str(c, "name")
    }

    /** "PLT-002 (18), PLT-004 (10)" */
    public static func sourcesText(_ r: PyDict) throws -> String {
        let parts = JList<String>()
        if let sources = try Docs.map(r, "sources") {
            for e in sources.entrySet() {
                parts.add(try e.key + " (" + Vals.text(e.value) + ")")
            }
        }
        return jJoin(", ", parts)
    }

    public static func heightCell(_ r: PyDict, _ lengthUnit: String) throws -> String {
        let height: String = try Units.formatLength(Docs.num(r, "height_cm"), lengthUnit)
        return height + (Vals.truthy(r, "unchanged") ? "" : " (proposed)")
    }

    /** The grey line under the name of a resulting pallet. */
    public static func resultSummary(_ r: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        var height: String = "height not known"
        if Vals.truthy(r, "height_cm") {
            let source: String = try Vals.truthy(r, "unchanged") ? Vals.str(r, "dims_source") : "proposed"
            height = try Units.formatLength(Docs.num(r, "height_cm"), lengthUnit) + " high (" + source + ")"
        }
        let boxes: String = try Format.plural(Vals.num(r, "boxes_total"), "box", "boxes")
        let gross: String = try WhLabels.grossText(Docs.num(r, "gross_kg"), weightUnit)
        return boxes + " · " + height + " · gross " + gross
    }

    public static func resultMetrics(_ metrics: PyDict) throws -> String {
        let layers: String = try Vals.text(metrics.get("layers"))
        let used: String = try Format.percent(Docs.num(metrics, "envelope_utilization"))
        let top: String = try Format.percent(Docs.num(metrics, "top_coverage"))
        return layers + " layers · " + used + " of the outline used · top " + top + " covered"
    }

    public static func fromText(_ r: PyDict) throws -> String {
        let sources: String = try sourcesText(r)
        return "From: " + (sources.isEmpty ? "–" : sources)
    }

    /** How a compared approach would load, in a few words. */
    public static func candidateFit(_ c: PyDict) throws -> String {
        guard let fit = try Docs.map(c, "fit") else {
            return "–"
        }
        let loaded: String = try Vals.text(fit.get("loaded_pallets"))
        let total: String = try Vals.text(fit.get("total_pallets"))
        let stacks: String = try Vals.text(fit.get("stacks"))
        return loaded + "/" + total + " pallets, " + stacks + " stacks"
    }
}
