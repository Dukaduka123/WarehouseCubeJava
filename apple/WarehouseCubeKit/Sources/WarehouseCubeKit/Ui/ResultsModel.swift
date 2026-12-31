import Foundation

/**
 * What the results panel says about a plan, apart from how it is drawn: which of the weight
 * blocks applies, the words of every figure, the rows of the freight that was left behind.
 */
public enum ResultsModel {

    private static func number(_ v: Any?) throws -> String {
        if Py.isNumber(v) {
            return Js.str(try Py.f(v))
        }
        return jStr(jValue(v))
    }

    // PORT: helper. Java's `doc.get(key) == null`.
    private static func missing(_ doc: PyDict?, _ key: String) -> Bool {
        return jValue(doc?.get(key)) == nil
    }

    // PORT: helper. Java's `"text".equals(doc.get(key))`.
    private static func says(_ doc: PyDict?, _ key: String, _ text: String) -> Bool {
        return jEquals(text, doc?.get(key))
    }

    public static func title(_ plan: PyDict?) throws -> String {
        guard let p = plan else {
            return "Results"
        }
        let n: String = try number(p.get("load_number"))
        return "Results · Truck " + n
    }

    public static func emptyText(_ running: Bool) -> String {
        return running ? "The optimization is running…" : "Add a truck, import the freight and " + Touch.CLICK_SMALL + " Optimize Load. The result appears here."
    }

    // ------------------------------------------------------------------ summary

    public static func cubeLabel(_ plan: PyDict?) -> String {
        let edited: Bool = Docs.bool(plan, "edited")
        return "Cube utilization" + (edited ? " · adjusted by hand" : "")
    }

    /** Every loaded unit has a known weight and the plan was checked with weights. */
    public static func weightsKnown(_ summary: PyDict?) -> Bool {
        let geometryOnly: Bool = Docs.bool(summary, "geometry_only")
        return says(summary, "weight_status", "known") && !geometryOnly
    }

    /** Which block stands under the cube utilization. */
    public enum WeightBlock {
        /** The payload is limited and every weight is known: the weight utilization. */
        case UTILIZATION
        /** Weights are missing: the plan was checked for geometry only. */
        case GEOMETRY_ONLY
        /** Weights are known but the truck has no payload limit. */
        case NO_LIMIT
    }

    public static func weightBlock(_ summary: PyDict?) -> WeightBlock {
        let known: Bool = weightsKnown(summary)
        if !missing(summary, "payload_utilization") && known {
            return WeightBlock.UTILIZATION
        }
        let geometryOnly: Bool = Docs.bool(summary, "geometry_only")
        if geometryOnly || !says(summary, "weight_status", "known") {
            return WeightBlock.GEOMETRY_ONLY
        }
        return WeightBlock.NO_LIMIT
    }

    public static let GEOMETRY_TITLE: String = "Geometry-only plan — weights not verified"

    public static func geometryText(_ summary: PyDict?) -> String {
        let unknown: Double = Docs.num(summary, "unknown_weight_units", Double.nan)
        let who: String
        if says(summary, "weight_status", "unknown") {
            who = "No loaded unit has a known weight"
        } else {
            let counted: String = Format.plural(unknown, "loaded unit")
            who = counted + " " + (unknown == 1 ? "has" : "have") + " no known weight"
        }
        return who + ", so payload, stacking weight and weight distribution were not checked."
    }

    public static func payloadLine(_ summary: PyDict?, _ weightUnit: String) throws -> String {
        let loadedKg: Double? = Docs.num(summary, "loaded_weight_kg")
        let maxKg: Double? = Docs.num(summary, "max_payload_kg")
        let loaded: String = try Units.formatWeight(loadedKg, weightUnit)
        let max: String = try Units.formatWeight(maxKg, weightUnit)
        return loaded + " of " + max + " payload"
    }

    public static func loadedWeightText(_ summary: PyDict?, _ weightUnit: String) throws -> String {
        let kg: Double? = Docs.num(summary, "loaded_weight_kg")
        if kg == nil {
            return "unknown"
        }
        return try Units.formatWeight(kg, weightUnit)
    }

    /** Only the units with a known weight are in the loaded weight. */
    public static func knownPartOnly(_ summary: PyDict?) -> Bool {
        return says(summary, "weight_status", "partial") && !missing(summary, "loaded_weight_kg")
    }

    public static func remainingPayloadText(_ summary: PyDict?, _ weightUnit: String) throws -> String {
        let left: Double? = Docs.num(summary, "remaining_payload_kg")
        if left != nil {
            return try Units.formatWeight(left, weightUnit)
        }
        return missing(summary, "max_payload_kg") ? "no limit set" : "not verified"
    }

    /** A share in whole percent, as the split bars write it. */
    public static func share(_ pct: Double) -> String {
        let n: String = Js.toFixed(pct, 0)
        return n + "%"
    }

    /** The width of the first part of a split bar, from 0 to 1. */
    public static func shareWidth(_ pct: Double) -> Double {
        return jMax(0.0, jMin(100.0, pct)) / 100
    }

    public static func splitLabel(_ label: String, _ aLabel: String, _ a: Double, _ bLabel: String, _ b: Double) -> String {
        let first: String = Js.toFixed(a, 0)
        let second: String = Js.toFixed(b, 0)
        return label + ": " + aLabel + " " + first + " percent, " + bLabel + " " + second + " percent"
    }

    /** An estimated weight on a support, with its limit when one is set. */
    public static func axleText(_ kg: Double?, _ limitKg: Double?, _ weightUnit: String) throws -> String {
        let weight: String = try Units.formatWeight(kg, weightUnit)
        if limitKg == nil {
            return weight
        }
        let limit: String = try Units.formatWeight(limitKg, weightUnit)
        return weight + " of " + limit
    }

    public static func strategyText(_ summary: PyDict?) -> String {
        let strategy: String = Docs.str(summary, "strategy", "")
        return strategy.isEmpty ? "–" : strategy
    }

    public static func strategiesTried(_ summary: PyDict?) -> String {
        let run: Double? = Docs.num(summary, "variants_run")
        let total: Double? = Docs.num(summary, "variants_total")
        let some: String = Format.count(run)
        let all: String = Format.count(total)
        return some + " of " + all
    }

    // ------------------------------------------------------------------ validation

    /** "pass", "fail" or "na" (the check does not apply to this plan). */
    public static func checkState(_ check: PyDict?) -> String {
        let applies: Bool = Docs.bool(check, "applies")
        let ok: Bool = Docs.bool(check, "ok")
        return !applies ? "na" : ok ? "pass" : "fail"
    }

    public static func checkWord(_ check: PyDict?) -> String {
        let state: String = checkState(check)
        if state == "pass" {
            return "Pass"
        }
        if state == "fail" {
            let problems: Double? = Docs.num(check, "problems")
            if let n = problems, n != 0, !n.isNaN {
                let counted: String = Format.count(n)
                return "Fail (" + counted + ")"
            }
            return "Fail"
        }
        return "Not applicable"
    }

    public static func violationsTitle(_ violations: JList<PyDict>) -> String {
        return Format.plural(Double(violations.size()), "violation")
    }

    /** The first hundred violations as lines, then how many more there are. */
    public static func violationLines(_ violations: JList<PyDict>) throws -> JList<String> {
        let out = JList<String>()
        var i: Int = 0
        while i < violations.size() && i < 100 {
            let x: PyDict = violations.get(i)
            let message: String = Docs.str(x, "message", "")
            if missing(x, "step") {
                out.add(message)
            } else {
                let step: String = try number(x.get("step"))
                out.add("Step " + step + ": " + message)
            }
            i += 1
        }
        if violations.size() > 100 {
            let more: String = Format.count(Double(violations.size() - 100))
            out.add("and " + more + " more")
        }
        return out
    }

    // ------------------------------------------------------------------ warnings

    /** "danger", "warning" or "info": anything unknown reads as a note. */
    public static func severity(_ warning: PyDict?) -> String {
        let s: String = Docs.str(warning, "severity", "")
        return s == "danger" || s == "warning" ? s : "info"
    }

    public static func severityWord(_ severity: String) -> String {
        switch severity {
        case "danger":
            return "Problem"
        case "warning":
            return "Warning"
        default:
            return "Note"
        }
    }

    public static func severityClass(_ severity: String) -> String {
        switch severity {
        case "danger":
            return "text-danger-fg"
        case "warning":
            return "text-warning-fg"
        default:
            return "text-muted-foreground"
        }
    }

    /** "Warning · step 12: " */
    public static func warningLead(_ warning: PyDict?) throws -> String {
        let word: String = severityWord(severity(warning))
        if missing(warning, "step") {
            return word + ": "
        }
        let step: String = try number(warning?.get("step"))
        return word + " · step " + step + ": "
    }

    // ------------------------------------------------------------------ freight not loaded

    /** One row of the table of freight that was left behind. */
    public final class UnplacedRow {
        public let key: String
        public let sku: String
        public let description: String
        public let count: Double
        public let dims: String
        public let weight: String
        public let reason: String?

        public init(_ key: String, _ sku: String, _ description: String, _ count: Double, _ dims: String, _ weight: String, _ reason: String?) {
            self.key = key
            self.sku = sku
            self.description = description
            self.count = count
            self.dims = dims
            self.weight = weight
            self.reason = reason
        }

        public func equals(_ other: UnplacedRow?) -> Bool {
            guard let o = other else {
                return false
            }
            let texts: Bool = key == o.key && sku == o.sku && description == o.description
            let figures: Bool = jCompare(count, o.count) == 0 && dims == o.dims && weight == o.weight
            return texts && figures && reason == o.reason
        }
    }

    private static func firstText(_ values: Any?...) -> String {
        for v in values {
            if let s = jValue(v) as? String, !s.isEmpty {
                return s
            }
        }
        return ""
    }

    private static func row(_ key: String, _ line: PyDict?, _ missingText: String, _ count: Double, _ reason: String?,
                            _ lengthUnit: String, _ weightUnit: String) throws -> UnplacedRow {
        guard let l = line else {
            return UnplacedRow(key, "", missingText, count, "–", "–", reason)
        }
        let description: String = firstText(l.get("name"), l.get("description"))
        let length: Double? = Docs.num(l, "length_cm")
        let width: Double? = Docs.num(l, "width_cm")
        let height: Double? = Docs.num(l, "height_cm")
        let dims: String = try Units.formatDims(length, width, height, lengthUnit)
        var weight = "unknown"
        if !missing(l, "weight_kg") {
            let kg: Double? = Docs.num(l, "weight_kg")
            weight = try Units.formatWeight(kg, weightUnit)
        }
        let sku: String = Docs.str(l, "sku", "")
        return UnplacedRow(key, sku, description, count, dims, weight, reason)
    }

    /**
     * What was left behind. One plan: what this plan could not take, described by the plan's
     * own copy of the freight. Several plans: what is left after the last truck, described by
     * the freight list as it is now.
     */
    public static func unplacedRows(_ plan: PyDict?, _ lines: JList<PyDict>, _ remaining: JList<PyDict>, _ several: Bool,
                                    _ lengthUnit: String, _ weightUnit: String) throws -> JList<UnplacedRow> {
        let rows = JList<UnplacedRow>()
        var i: Int = 0
        if several {
            for r in remaining {
                let l: PyDict? = Docs.byKey(lines, "id", r.get("line_id"))
                let id: String = Docs.str(r, "line_id") ?? "null"
                let count: Double = Docs.num(r, "count", Double.nan)
                let reason: String? = Docs.str(r, "reason_text")
                rows.add(try row(id + "|" + jStr(i), l, "Freight no longer in the list", count, reason, lengthUnit, weightUnit))
                i += 1
            }
        } else {
            let planLines: JList<PyDict> = try Docs.maps(plan, "lines")
            for u in try Docs.maps(plan, "unplaced") {
                let index: Double? = Docs.num(u, "line")
                var l: PyDict? = nil
                if let at = index, at >= 0, at < Double(planLines.size()), at == jRint(at) {
                    l = planLines.get(jInt(at))
                }
                let id: String = try number(u.get("line"))
                let count: Double = Docs.num(u, "count", Double.nan)
                let reason: String? = Docs.str(u, "reason_text")
                rows.add(try row(id + "|" + jStr(i), l, "", count, reason, lengthUnit, weightUnit))
                i += 1
            }
        }
        return rows
    }

    public static func unplacedTotal(_ rows: JList<UnplacedRow>) -> Double {
        var n: Double = 0
        for r in rows {
            n += r.count
        }
        return n
    }

    public static func unplacedTitle(_ several: Bool) -> String {
        return several ? "Freight not loaded on any truck" : "Freight not loaded"
    }

    public static func skuText(_ row: UnplacedRow) -> String {
        return row.sku.isEmpty ? "–" : row.sku
    }

    // ------------------------------------------------------------------ all trucks

    /** The units that are on no truck after the last one. */
    public static func leftBehind(_ remaining: JList<PyDict>) -> Double {
        var n: Double = 0
        for r in remaining {
            let count: Double = Docs.num(r, "count", Double.nan)
            n += count
        }
        return n
    }

    public static let FLEET_NOTE: String =
        "Trailer loads are not fleet size: one truck can make several of these trips. This counts the loads needed, not how many vehicles to send."

    public static func adjustLabel(_ mode: String?) -> String {
        return mode == "adjust" ? "Finish adjusting" : "Adjust manually"
    }

    /** The mode the Adjust button switches to. */
    public static func adjustTarget(_ mode: String?) -> String {
        return mode == "adjust" ? "view" : "adjust"
    }
}
