import Foundation

/** The rules and the words of the Load Planner section, apart from its controls. */
public enum PlannerModel {

    /** Cubic metres in a cubic foot. */
    public static let M3_PER_FT3: Double = 0.028316846592

    // ------------------------------------------------------------------ the settings at the left

    /** The size of the truck and what it carries, in one line. */
    public static func truckLine(_ truck: PyDict?, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        let l: Double? = try Docs.num(truck, "length_cm")
        let w: Double? = try Docs.num(truck, "width_cm")
        let h: Double? = try Docs.num(truck, "height_cm")
        var s: String = try Units.formatDims(l, w, h, lengthUnit) + " inside"
        if Vals.truthy(truck, "max_payload_kg") {
            s += try " · carries " + Units.formatWeight(Docs.num(truck, "max_payload_kg"), weightUnit)
        }
        return s
    }

    /** "6 pallets packed · 0 in packing · 0 loaded · 20 boxes on no pallet yet" */
    public static func counts(_ totals: PyDict) throws -> String {
        let packed: String = try Format.plural(Vals.num(totals, "pallets_packed"), "pallet")
        let inPacking: String = try Vals.text(totals.get("pallets_in_packing"))
        let loaded: String = try Vals.text(totals.get("pallets_loaded"))
        let onNone: Double = try Vals.num(totals, "boxes") - Vals.num(totals, "on_pallets")
        let free: String = try Format.count(onNone)
        return packed + " packed · " + inPacking + " in packing · " + loaded + " loaded · " + free + " boxes on no pallet yet"
    }

    /** The action that chooses the planning mode. */
    public static func modeAction(_ mode: String, _ reserve: Bool) throws -> PyDict {
        return try Docs.of("type", "load_mode", "mode", mode, "reserve", reserve)
    }

    /** The volume goal as the field shows it: the number alone, in the unit of the project; empty when there is none. */
    public static func goalText(_ m3: Double?, _ lengthUnit: String) throws -> String {
        if m3 == nil {
            return ""
        }
        let text: String = try Units.formatVolume(m3, lengthUnit, false)
        return text.jReplaceAll("[^0-9.]", "")
    }

    /** The volume goal a typed text stands for, in cubic metres; null for no goal (nothing, no number, zero or less). */
    public static func goalValue(_ typed: String, _ lengthUnit: String) throws -> Double? {
        guard let v = try Units.parseNumber(typed), !(v <= 0) else {
            return nil
        }
        return try Units.volumeUnit(lengthUnit) == "ft³" ? v * M3_PER_FT3 : v
    }

    /** Is a typed goal another one than the stored. */
    public static func goalChanged(_ typed: Double?, _ stored: Double?) -> Bool {
        guard let t = typed else {
            return stored != nil
        }
        guard let s = stored else {
            return true
        }
        return t != s
    }

    public static func planButton(_ hasPlan: Bool) -> String {
        return hasPlan ? "Replan the load" : "Plan the load"
    }

    // ------------------------------------------------------------------ which plan is shown

    /** The record on screen: the new plan while it is looked at (or when there is no approved one), else the approved plan. */
    public static func record(_ load: PyDict?, _ show: String) throws -> PyDict? {
        let pending: PyDict? = try Docs.map(load, "pending")
        let plan: PyDict? = try Docs.map(load, "plan")
        return pending != nil && (show == "pending" || plan == nil) ? pending : plan
    }

    public static func showLabel(_ which: String, _ load: PyDict?) throws -> String {
        if which == "pending" {
            return "New plan (not approved)"
        }
        let plan: PyDict = try jNeed(Docs.map(load, "plan"))
        return try "Approved plan, version " + Vals.text(plan.get("version"))
    }

    /** Is the notice shown that the approved plan needs review. */
    public static func needsReview(_ wh: PyDict?, _ load: PyDict?) throws -> Bool {
        let review: PyDict? = try Docs.map(wh, "review")
        let plan: PyDict? = try Docs.map(load, "plan")
        let pending: PyDict? = try Docs.map(load, "pending")
        return Vals.truthy(review, "needs_review") && plan != nil && pending == nil
    }

    public static func reviewReasons(_ wh: PyDict?, _ limit: Int) throws -> JList<String> {
        let all: JList<String> = try Vals.texts(Docs.map(wh, "review"), "reasons")
        return all.subList(0, Swift.min(limit, all.size()))
    }

    // ------------------------------------------------------------------ a plan record

    public static func stateText(_ record: PyDict, _ pending: Bool) throws -> String {
        return try pending ? "New plan — not approved" : "Approved plan, version " + Vals.text(record.get("version"))
    }

    public static func modeLine(_ record: PyDict) throws -> String {
        var mode: String = "Plan by Truck"
        if !Vals.has(record, "mode", "by_truck") {
            mode = "Plan by Packed Status" + (Vals.truthy(record, "reserve") ? ", space reserved for incoming freight" : "")
        }
        return try mode + " · " + Format.dateTime(Docs.str(record, "created_at"))
    }

    public static func loadedStay(_ metrics: PyDict?) throws -> String {
        let pallets: String = try Format.plural(Vals.num(metrics, "loaded_pallets"), "loaded pallet")
        return "The " + pallets + " stay exactly where they are."
    }

    /** A figure card: label, value, note, tone of the value, test identifier. */
    public final class Figure: Equatable {
        public let label: String
        public let value: String
        public let note: String?
        public let tone: Tone?
        public let tid: String?

        public init(_ label: String, _ value: String, _ note: String?, _ tone: Tone?, _ tid: String?) {
            self.label = label
            self.value = value
            self.note = note
            self.tone = tone
            self.tid = tid
        }

        public static func == (_ a: Figure, _ b: Figure) -> Bool {
            return a.label == b.label && a.value == b.value && a.note == b.note && a.tone == b.tone && a.tid == b.tid
        }
    }

    public static func figures(_ record: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Figure> {
        let m: PyDict = try jNeed(Docs.map(record, "metrics"))
        let summary: PyDict? = try Docs.map(Docs.map(record, "plan"), "summary")
        let usable: Double = try Vals.num(summary, "usable_volume_m3")
        let usableText: String = try Units.formatVolume(usable, lengthUnit)
        let out = JList<Figure>()

        let placed: String = try Vals.text(m.get("placed_pallets")) + " of " + Vals.text(m.get("planned_pallets"))
        out.add(Figure("Pallets with a position", placed, nil, Vals.truthy(m, "unplaced_pallets") ? Tone.WARNING : nil, "plan-placed"))

        let unverified: Bool = Vals.truthy(m, "unverified_stacks")
        let stackNote: String = try unverified ? Vals.text(m.get("unverified_stacks")) + " UNVERIFIED"
                : Vals.text(m.get("floor_positions")) + " floor positions"
        out.add(Figure("Double stacks", try Vals.text(m.get("stacks")), stackNote, unverified ? Tone.DANGER : nil, "plan-stacks"))

        let loadedText: String = try Vals.text(m.get("loaded_pallets"))
        let reservedText: String = try Vals.text(m.get("reserved_positions"))
        out.add(Figure("Ready to load now", try Vals.text(m.get("ready_pallets")),
                loadedText + " loaded · " + reservedText + " reserved", nil, nil))

        let lengthLeft: String = try Units.formatLength(Docs.num(m, "remaining_length_cm"), lengthUnit)
        out.add(Figure("Floor used", try Format.percent(Docs.num(m, "floor_utilization")), lengthLeft + " of length left", nil, nil))

        if let goal = try Docs.map(m, "volume_goal") {
            out.add(try goalFigure(goal, lengthUnit))
        }

        let productVolume: PyDict? = try Docs.map(m, "product_volume_m3")
        let productCube: PyDict? = try Docs.map(m, "product_cube")
        let envelopeCube: PyDict? = try Docs.map(m, "envelope_cube")
        let productShare: String = try Format.percent(Docs.num(productCube, "forecast_final"), 1)
        let loadable: String = try Units.formatVolume(Docs.num(productVolume, "loadable_now"), lengthUnit)
        out.add(Figure("Volume used (boxes only)", try Units.formatVolume(Docs.num(productVolume, "forecast_final"), lengthUnit),
                productShare + " of " + usableText + " usable · loadable now " + loadable, nil, "plan-product-cube"))

        let outline: Double = try Vals.num(envelopeCube, "forecast_final") * usable
        let outlineShare: String = try Format.percent(Docs.num(envelopeCube, "forecast_final"), 1)
        out.add(Figure("Volume used (pallet outlines)", try Units.formatVolume(outline, lengthUnit),
                outlineShare + " of usable · includes pallets and the air inside their outlines", nil, "plan-outline-volume"))
        out.add(Figure("Volume free", try Units.formatVolume(Docs.num(m, "remaining_volume_m3"), lengthUnit),
                "usable trailer volume not taken by pallet outlines", nil, "plan-free-volume"))
        out.add(Figure("Trailer volume (usable)", usableText, nil, nil, nil))

        if Vals.has(m, "weight_status", "known") {
            let payload: Double? = try Docs.num(m, "payload_utilization")
            let note: String? = try payload != nil ? Format.percent(payload) + " of payload" : nil
            out.add(Figure("Weight", try Units.formatWeight(Docs.num(m, "loaded_weight_kg"), weightUnit), note, nil, nil))
        } else {
            out.add(Figure("Weight", "not verified", "some gross weights are not known", Tone.WARNING, nil))
        }
        out.add(Figure("Balance front / rear", try balance(Docs.map(m, "front_rear"), "front_pct", "rear_pct"), nil, nil, nil))
        return out
    }

    /** The card of the volume goal, part of `figures`. */
    private static func goalFigure(_ goal: PyDict, _ lengthUnit: String) throws -> Figure {
        let met: Bool = Vals.truthy(goal, "met")
        let wanted: String = try Units.formatVolume(Docs.num(goal, "goal_m3"), lengthUnit)
        let planned: String = try Units.formatVolume(Docs.num(goal, "planned_m3"), lengthUnit)
        let reached: String = try Format.percent(Docs.num(goal, "reached"))
        let state: String = try met ? "goal reached" : Units.formatVolume(Docs.num(goal, "short_m3"), lengthUnit) + " short"
        let all: String = try Units.formatVolume(Docs.num(goal, "all_freight_m3"), lengthUnit)
        let trucks: String = try Js.toFixed(Vals.num(goal, "trucks_at_goal"), 2)
        return Figure("Volume goal " + wanted, planned + " · " + reached,
                state + " · all freight " + all + " = " + trucks + " trucks at the goal",
                met ? Tone.SUCCESS : Tone.WARNING, "plan-volume-goal")
    }

    /** "58 / 42%", or a dash when the balance is not known. */
    public static func balance(_ shares: PyDict?, _ a: String, _ b: String) throws -> String {
        guard let s = shares else {
            return "–"
        }
        let first: String = try Js.str(Js.round(Vals.num(s, a)))
        let second: String = try Js.str(Js.round(Vals.num(s, b)))
        return first + " / " + second + "%"
    }

    /** One check of a plan in a line, and how it is set off: "danger", "warning" or "muted". */
    public final class CheckLine: Equatable {
        public let text: String
        public let kind: String

        public init(_ text: String, _ kind: String) {
            self.text = text
            self.kind = kind
        }

        public static func == (_ a: CheckLine, _ b: CheckLine) -> Bool {
            return a.text == b.text && a.kind == b.kind
        }
    }

    public static func checks(_ record: PyDict) throws -> JList<CheckLine> {
        let out = JList<CheckLine>()
        let validation: PyDict? = try Docs.map(Docs.map(record, "plan"), "validation")
        for c in try Vals.rows(validation, "checks") {
            let ok: Bool = Vals.truthy(c, "ok")
            let applies: Bool = Vals.truthy(c, "applies")
            let note: String = try Vals.str(c, "note")
            let mark: String = ok ? (applies ? "✓" : "–") : "✗"
            var text: String = try mark + " " + Vals.str(c, "label")
            if !applies && ok {
                text += " (not verified)"
            }
            if !note.isEmpty {
                text += ": " + note
            }
            out.add(CheckLine(text, !ok ? "danger" : (!applies ? "warning" : "muted")))
        }
        return out
    }

    /** The warnings of a plan that are shown: not the merely informative, the first `limit`. */
    public static func warnings(_ warnings: PyList, _ limit: Int) throws -> PyList {
        let shown = PyList()
        for w in try Py.maps(warnings) {
            if !Vals.has(w, "severity", "info") {
                shown.add(w)
            }
        }
        return shown.subList(0, Swift.min(limit, shown.size()))
    }

    public static func warningTone(_ warning: PyDict) -> Tone {
        return Vals.has(warning, "severity", "danger") ? Tone.DANGER : Tone.WARNING
    }

    public static func hasLeftOut(_ record: PyDict) throws -> Bool {
        let excluded: Bool = try !Docs.list(record, "excluded").isEmpty()
        let unverified: Bool = try !Docs.list(record, "unverified").isEmpty()
        let waiting: Double = try Vals.num(record, "waiting_in_packing")
        return excluded || unverified || waiting > 0
    }

    public static func waitingText(_ record: PyDict) throws -> String {
        return try Format.plural(Vals.num(record, "waiting_in_packing"), "pallet") + " still in packing: not planned in this mode."
    }

    // ------------------------------------------------------------------ the pallets in loading order

    /** The units of a plan in loading order; those without a step come last, in the order they have. */
    public static func ordered(_ record: PyDict) throws -> PyList {
        let rows: JList<PyDict> = JList<PyDict>(try Vals.rows(record, "units"))
        try rows.sort { (a: PyDict, b: PyDict) throws -> Int in
            let x: Double = try Docs.num(a, "step", 1e9)
            let y: Double = try Docs.num(b, "step", 1e9)
            return jCompare(x, y)
        }
        return PyList(rows.anyItems())
    }

    /** What a unit is, in words. */
    public static func unitKindText(_ u: PyDict) throws -> String? {
        if Vals.truthy(u, "loose") {
            let contents: JList<PyDict> = try Vals.rows(u, "contents")
            let first: PyDict? = contents.isEmpty() ? nil : contents.get(0)
            let sku: String = try Vals.str(first, "sku")
            let name: String = try !sku.isEmpty ? sku : Vals.str(first, "name")
            return (WhLabels.kindLabel("loose") ?? "") + ": " + name
        }
        return WhLabels.kindLabel(try WhLabels.showKind(u))
    }

    public static func stepText(_ u: PyDict) throws -> String {
        return try u.get("step") == nil ? "–" : Vals.text(u.get("step"))
    }

    /** Where a unit goes (or why it has no place) and what it weighs. */
    public static func unitLine(_ u: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> String {
        var place: String
        if Vals.truthy(u, "placed") {
            place = try WhLabels.positionText(u, lengthUnit)
        } else {
            let reason: Any? = u.get("reason_text")
            place = try "Not placed: " + (reason == nil ? "no room" : Vals.text(reason))
        }
        return try place + " · " + WhLabels.grossText(Docs.num(u, "gross_kg"), weightUnit)
    }

    /** The first two warnings of a unit. */
    public static func unitWarnings(_ u: PyDict) throws -> JList<String> {
        let all: JList<String> = try Vals.texts(u, "warnings")
        return all.subList(0, Swift.min(2, all.size()))
    }

    /** One version of the history: its heading and the grey line under it. */
    public static func versionTitle(_ v: PyDict) throws -> String {
        let n: String = try Vals.text(v.get("n"))
        return try "Version " + n + " · " + Format.dateTime(Docs.str(v, "at"))
    }

    public static func versionLine(_ v: PyDict) throws -> String {
        let reason: String = try Vals.str(v, "reason")
        let placed: String = try Vals.text(v.get("placed_pallets"))
        let planned: String = try Vals.text(v.get("planned_pallets"))
        let stacks: String = try Vals.text(v.get("stacks"))
        let summary: String = try Vals.str(v, "summary")
        let pallets: String = placed + " of " + planned + " pallets, " + stacks + " stacks"
        return reason + " · " + pallets + " · " + summary
    }

    // ------------------------------------------------------------------ airbags

    /**
     * A gap gets an airbag from this width on until the user says otherwise (cm): 4 in where
     * lengths are shown in inches or feet, 10 cm otherwise, so that the field shows a round figure.
     */
    public static func airbagMinGap(_ lengthUnit: String) throws -> Double {
        return try Units.isImperial(lengthUnit) ? 4 * 2.54 : 10.0
    }

    /** The thickness one airbag fills until the user says otherwise (cm): 18 in, or 45 cm. A wider gap gets several side by side. */
    public static func airbagMaxGap(_ lengthUnit: String) throws -> Double {
        return try Units.isImperial(lengthUnit) ? 18 * 2.54 : 45.0
    }

    /** Said under the list of airbags: the positions are a suggestion, not a securement plan. */
    public static let AIRBAG_NOTE = "Airbag positions are a planning suggestion from the plan's geometry. Follow your approved securement procedure."

    /** Words under the two fields. */
    public static let AIRBAG_HELP = "A gap in the plan at least this wide gets airbags; each airbag fills up to the second value."

    /** Has the plan airbags to show. */
    public static func hasAirbags(_ airbags: PyDict?) throws -> Bool {
        return try airbags != nil && Vals.num(airbags, "count") > 0
    }

    /** Are these two widths a usable range: both greater than zero, the second not below the first. */
    public static func airbagRange(_ minCm: Double?, _ maxCm: Double?) -> Bool {
        guard let low = minCm, let high = maxCm else {
            return false
        }
        return low > 0 && high >= low
    }

    /**
     * A small volume for reading, in the volume unit of the project: airbags are a few cubic
     * feet or a fraction of a cubic metre each, so small figures keep two decimals.
     */
    public static func airbagVolume(_ m3: Double?, _ lengthUnit: String) throws -> String {
        guard let volume = m3 else {
            return "–"
        }
        let unit: String = try Units.volumeUnit(lengthUnit)
        let v: Double = unit == "ft³" ? volume / M3_PER_FT3 : volume
        let decimals: Int = v >= 100 ? 0 : (v >= 10 ? 1 : 2)
        return try Js.grouped(v, decimals) + " " + unit
    }

    /** The tile of the result: how many airbags, and the space they take up in total. */
    public static func airbagFigure(_ airbags: PyDict, _ lengthUnit: String) throws -> Figure {
        let options: PyDict? = try Docs.map(airbags, "options")
        let count: String = try Vals.text(airbags.get("count"))
        let volume: String = try airbagVolume(Docs.num(airbags, "volume_m3"), lengthUnit)
        let voids: Int = try Docs.list(airbags, "voids").size()
        let gaps: String = try Format.plural(Double(voids), "gap")
        let low: String = try Units.formatLength(Docs.num(options, "min_gap_cm"), lengthUnit)
        let high: String = try Units.formatLength(Docs.num(options, "max_gap_cm"), lengthUnit)
        let note: String = "space the airbags take up in total · " + gaps + " of " + low + " or more, up to " + high + " per airbag"
        return Figure("Airbags", count + " · " + volume, note, nil, "plan-airbags")
    }

    /** The line about gaps so wide that more than three airbags stand side by side in them; null when there are none. */
    public static func airbagLarge(_ airbags: PyDict) throws -> String? {
        var n = 0
        for v in try Vals.rows(airbags, "voids") {
            if try Vals.num(v, "side_by_side") > 3 {
                n += 1
            }
        }
        if n == 0 {
            return nil
        }
        if n == 1 {
            return "1 large gap needs more than three airbags: consider blocking or bracing as well."
        }
        return try Format.count(Double(n)) + " large gaps need more than three airbags each: consider blocking or bracing as well."
    }

    /** Where an airbag goes: "Between PLT-001 and PLT-002", "Between the left wall and PLT-001". */
    public static func airbagWhere(_ bag: PyDict) throws -> String {
        let sides = JList<String>()
        for side in try Docs.list(bag, "between") {
            let s: String = try Vals.text(side)
            sides.add(s.hasSuffix(" wall") ? "the " + s : s)
        }
        return sides.size() == 2 ? "Between " + sides.get(0) + " and " + sides.get(1) : ""
    }

    /** The gap an airbag stands in (and how many share it side by side), its size and its volume, in one line. */
    public static func airbagLine(_ bag: PyDict, _ lengthUnit: String) throws -> String {
        let of: Double = try Vals.num(bag, "of")
        let gap: String = try Units.formatLength(Docs.num(bag, "gap_cm"), lengthUnit)
        var s: String = "Gap " + gap + " " + (Vals.has(bag, "across", "length") ? "along the length" : "across the width")
        if of > 1 {
            s += try ", " + Format.count(of) + " airbags side by side"
        }
        let dims: String = try Units.formatDims(Docs.num(bag, "length"), Docs.num(bag, "width"), Docs.num(bag, "height"), lengthUnit)
        let volume: String = try airbagVolume(Docs.num(bag, "volume_m3"), lengthUnit)
        return s + " · " + dims + " · " + volume
    }
}
