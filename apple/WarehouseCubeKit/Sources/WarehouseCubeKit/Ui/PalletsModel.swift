import Foundation

/** The rules and the words of the Pallets section, apart from its controls. */
public enum PalletsModel {

    /** Where the outline of a pallet comes from, in words. */
    public static let DIMS_SOURCE: JMap<String, String> = ordered("measured", "measured", "arrangement", "from the confirmed arrangement",
            "estimate", "ESTIMATE, not measured", "measured_height", "height measured", "empty", "empty pallet", "unknown", "not known")
    /** How a pallet came into the records, in words. */
    public static let SOURCE: JMap<String, String> = ordered("imported", "Imported with the manifest", "manual", "Entered by hand",
            "generated", "Label generated here", "consolidated", "Made by a consolidation", "simulated", "SIMULATED picking (not real)")
    /** The choices of the list's filter, in order: value, words. "all" gets the number of pallets added. */
    public static let FILTERS: JMap<String, String> = ordered("all", "All pallets", "in_packing", "In Packing", "packed", "Packed",
            "loaded", "Loaded", "exception", "With an exception", "empty", "Emptied by a consolidation")

    private static func ordered(_ kv: String...) -> JMap<String, String> {
        let m = JMap<String, String>()
        var i = 0
        while i + 1 < kv.count {
            m.put(kv[i], kv[i + 1])
            i += 2
        }
        return m
    }

    // ------------------------------------------------------------------ the list

    /** What is searched for: the typed text without the blanks around it, in small letters. */
    public static func needle(_ query: String?) throws -> String {
        return try Vals.key(query)
    }

    /**
     * The pallets the list shows. Emptied pallets are shown only under "all" and "empty". The
     * search looks at the label, the barcode, the destination and the SKUs and order numbers
     * of what is on the pallet.
     */
    public static func shown(_ views: PyList, _ filter: String, _ q: String) throws -> PyList {
        let out = PyList()
        for v in try Py.maps(views) {
            let empty: Bool = Vals.has(v, "state", "empty")
            if filter == "empty" ? !empty : (empty && filter != "all") {
                continue
            }
            if filter == "packed" && !Vals.has(v, "packing_status", "packed") {
                continue
            }
            if filter == "in_packing" && !Vals.has(v, "packing_status", "in_packing") {
                continue
            }
            if filter == "loaded" && !Vals.has(v, "loading_status", "loaded") {
                continue
            }
            if filter == "exception" && !Vals.truthy(v, "exception") {
                continue
            }
            if try q.isEmpty || matches(v, q) {
                out.add(v)
            }
        }
        return out
    }

    private static func matches(_ v: PyDict, _ q: String) throws -> Bool {
        for k in ["label", "barcode", "destination"] {
            if Vals.lower(try Vals.str(v, k)).jContains(q) {
                return true
            }
        }
        for c in try Vals.rows(v, "contents") {
            if try Vals.lower(Vals.str(c, "sku")).jContains(q) || Vals.lower(Vals.str(c, "order_number")).jContains(q) {
                return true
            }
        }
        return false
    }

    /** The pallet a scanned text names: by its label or its barcode, without regard to case. Null when none. */
    public static func scanHit(_ views: PyList, _ q: String) throws -> PyDict? {
        for v in try Py.maps(views) {
            let label: String = try Vals.str(v, "label")
            let barcode: String = try Vals.str(v, "barcode")
            if Vals.lower(label) == q || (!barcode.isEmpty && Vals.lower(barcode) == q) {
                return v
            }
        }
        return nil
    }

    /** "All pallets (6)" */
    public static func allLabel(_ pallets: Int) -> String {
        return "All pallets (" + String(pallets) + ")"
    }

    /** The grey line of a row of the list: boxes, SKU, height, destination. */
    public static func rowSummary(_ v: PyDict, _ lengthUnit: String) throws -> String {
        let contents: JList<PyDict> = try Vals.rows(v, "contents")
        var sku: String
        if Vals.truthy(v, "mixed") {
            sku = try Vals.text(v.get("skus")) + " SKUs"
        } else {
            let first: Any? = contents.isEmpty() ? nil : contents.get(0).get("sku")
            sku = try first == nil ? "no SKU" : Vals.text(first)
        }
        var height: String = "height not known"
        if Vals.truthy(v, "height_cm") {
            height = try Units.formatLength(Docs.num(v, "height_cm"), lengthUnit) + " high"
        }
        let destination: String = try Vals.str(v, "destination")
        let boxes: String = try Format.plural(Vals.num(v, "boxes"), "box", "boxes")
        return boxes + " · " + sku + " · " + height + (destination.isEmpty ? "" : " · " + destination)
    }

    /** "6 pallets · 66 boxes on them" */
    public static func countText(_ wh: PyDict?) throws -> String {
        let totals: PyDict? = try Docs.map(wh, "totals")
        let pallets: String = try Format.plural(Vals.num(totals, "pallets"), "pallet")
        let boxes: String = try Format.count(Docs.num(totals, "on_pallets"))
        return pallets + " · " + boxes + " boxes on them"
    }

    /** The picked pallets that still exist, in the order of the list. */
    public static func chosen(_ views: PyList, _ picked: JSet<String>) throws -> JList<String> {
        let out = JList<String>()
        for v in try Py.maps(views) {
            if let label = try Docs.str(v, "label"), picked.contains(label) {
                out.add(label)
            }
        }
        return out
    }

    /** Boxes of the manifest that stand on no pallet. */
    public static func freeBoxes(_ wh: PyDict?) throws -> Double {
        let totals: PyDict? = try Docs.map(wh, "totals")
        return try Vals.num(totals, "boxes") - Vals.num(totals, "on_pallets")
    }

    /** The seed of a simulation: the typed number, 1 when it is none or zero. */
    public static func seed(_ typed: String?) throws -> Any {
        let n: Double = try Vals.toNumber(typed)
        if n.isNaN || n == 0 {
            return 1
        }
        return try Vals.number(n)
    }

    /** The pallets boxes can be moved to from the pallet with this label: not loaded, not emptied. */
    public static func others(_ views: PyList, _ label: String) throws -> JList<String> {
        let out = JList<String>()
        for v in try Py.maps(views) {
            if !Vals.has(v, "label", label) && !Vals.truthy(v, "loaded") && !Vals.has(v, "state", "empty") {
                // PORT: a view without a label would be a null in Java's list
                out.add(try Vals.str(v, "label"))
            }
        }
        return out
    }

    // ------------------------------------------------------------------ adding boxes

    /** A freight line with boxes that are on no pallet. */
    public final class Free {
        public let line: PyDict
        public let free: Double

        public init(_ line: PyDict, _ free: Double) {
            self.line = line
            self.free = free
        }
    }

    /** The lines that still have boxes on no pallet, in the order of the manifest. */
    public static func freeLines(_ lines: PyList, _ pallets: PyList) throws -> JList<Free> {
        let on = JMap<String, Double>()
        for p in try Py.maps(pallets) {
            for c in try Vals.rows(p, "contents") {
                let id: String = try Vals.str(c, "line_id")
                let count: Double = try Vals.num(c, "count")
                on.merge(id, count) { a, b in a + b }
            }
        }
        let out = JList<Free>()
        for l in try Py.maps(lines) {
            let quantity: Double = try Vals.num(l, "quantity")
            let free: Double = quantity - on.getOrDefault(try Vals.str(l, "id"), 0.0)
            if free > 0 {
                out.add(Free(l, free))
            }
        }
        return out
    }

    /** "C-300 · SO-2 (20 not on a pallet)" */
    public static func freeLabel(_ f: Free) throws -> String {
        let sku: String = try Vals.str(f.line, "sku")
        let order: String = try Vals.str(f.line, "order_number")
        let name: String = try !sku.isEmpty ? sku : Vals.str(f.line, "name")
        let count: String = try Js.str(f.free)
        return name + (order.isEmpty ? "" : " · " + order) + " (" + count + " not on a pallet)"
    }

    /** The action that puts boxes of a line on a pallet. */
    public static func assignAction(_ label: String, _ lineId: String, _ count: Int) throws -> PyDict {
        return try Docs.of("type", "pallet_assign", "label", label, "line_id", lineId, "count", count)
    }

    /** The action that moves boxes to another pallet, or off the pallet when `to` is empty. */
    public static func moveAction(_ from: String, _ to: String?, _ lineId: String, _ count: Int) throws -> PyDict {
        if let target = to, !target.isEmpty {
            return try Docs.of("type", "pallet_transfer", "from", from, "to", target, "line_id", lineId, "count", count)
        }
        return try Docs.of("type", "pallet_unassign", "label", from, "line_id", lineId, "count", count)
    }

    // ------------------------------------------------------------------ the detail

    /** The arrangement a pallet has now: the confirmed one, or the estimate when it has boxes. Null when neither. */
    public static func currentArrangement(_ pallet: PyDict?) throws -> PyDict? {
        if let arrangement = try Docs.map(pallet, "arrangement") {
            return arrangement
        }
        guard let estimate = try Docs.map(pallet, "estimate") else {
            return nil
        }
        return try !Docs.list(estimate, "boxes").isEmpty() ? estimate : nil
    }

    /** Can an arrangement be drawn: it has boxes and its space has a deck. */
    public static func drawable(_ arrangement: PyDict?) throws -> Bool {
        guard let a = arrangement else {
            return false
        }
        if try Docs.list(a, "boxes").isEmpty() {
            return false
        }
        guard let space = try Docs.map(a, "space") else {
            return false
        }
        return space.containsKey("deck")
    }

    /** What the arrangement on screen is, in words. */
    public static func arrangementKind(_ showingProposal: Bool, _ pallet: PyDict?) throws -> String {
        if showingProposal {
            return "Proposed arrangement (not applied)"
        }
        return try Docs.map(pallet, "arrangement") != nil ? "Confirmed arrangement"
                : "Estimated arrangement — nobody recorded how this pallet is built"
    }

    /** Why there is nothing to draw; null for an empty pallet, which needs no words. */
    public static func noArrangementWords(_ view: PyDict) throws -> String? {
        if try Vals.num(view, "boxes") <= 0 {
            return nil
        }
        if Vals.isFalse(view, "fits") {
            let needed: String = try Vals.text(view.get("pallets_needed"))
            return "By estimate these boxes do not fit on one pallet of this type (about " + needed
                    + " needed). Check the box sizes and the maximum pallet height."
        }
        return "The size of some boxes is not known, so the pallet cannot be drawn."
    }

    public static func boxesFact(_ view: PyDict) throws -> String {
        let skus: Double = try Vals.num(view, "skus")
        let boxes: String = try Format.count(Docs.num(view, "boxes"))
        let kinds: String = try Js.str(skus)
        return boxes + " (" + kinds + " SKU" + (skus == 1 ? "" : "s") + ")"
    }

    public static func boxWeightFact(_ view: PyDict, _ weightUnit: String) throws -> String {
        let unknown: Double = try Vals.num(view, "unknown_weight_boxes")
        let known: String = try Units.formatWeight(Docs.num(view, "known_weight_kg"), weightUnit)
        if unknown != 0 {
            let boxes: String = try Format.plural(unknown, "box", "boxes")
            return known + " + " + boxes + " of unknown weight"
        }
        return known
    }

    /** What a pallet can carry on top, in words: "Nothing", "Not known" or the weight. */
    public static func capacityText(_ capacity: PyDict?, _ weightUnit: String) throws -> String {
        if try Docs.str(capacity, "status") == "no" {
            return "Nothing"
        }
        let kg: Double? = try Docs.num(capacity, "kg")
        return try kg == nil ? "Not known" : Units.formatWeight(kg, weightUnit)
    }

    public static func capacityPill(_ capacity: PyDict?) throws -> String {
        let status: String? = try Docs.str(capacity, "status")
        return status == "verified" ? "verified" : (status == "no" ? "not stackable" : "UNVERIFIED")
    }

    public static func capacityTone(_ capacity: PyDict?) throws -> Tone {
        let status: String? = try Docs.str(capacity, "status")
        return status == "verified" ? Tone.SUCCESS : (status == "no" ? Tone.NEUTRAL : Tone.WARNING)
    }

    public static func destinationFact(_ view: PyDict) throws -> String {
        let destination: String = try Vals.str(view, "destination")
        if !destination.isEmpty {
            return destination
        }
        let all: JList<String> = try Vals.texts(view, "destinations")
        return all.size() > 1 ? "Mixed: " + jJoin(", ", all) : "–"
    }

    public static func ordersFact(_ view: PyDict) throws -> String {
        let joined: String = jJoin(", ", try Vals.texts(view, "orders"))
        return joined.isEmpty ? "–" : joined
    }

    public static func sourceFact(_ view: PyDict) throws -> String {
        let source: String = try Vals.str(view, "source")
        return SOURCE.getOrDefault(source, source)
    }

    /** Where a loaded pallet stands on the trailer. */
    public static func loadedFact(_ loaded: PyDict, _ lengthUnit: String) throws -> String {
        let front: String = try Units.formatLength(Docs.num(loaded, "x"), lengthUnit)
        let left: String = try Units.formatLength(Docs.num(loaded, "y"), lengthUnit)
        var s: String = front + " from the front wall, " + left + " from the left wall"
        if Vals.truthy(loaded, "on") {
            s += ", on top of "
            s += try Vals.text(loaded.get("on"))
        } else {
            s += ", on the floor"
        }
        return s + (Vals.truthy(loaded, "as_planned") ? "" : " (not as planned)")
    }

    /** The label of the pallet that stands on this one, banded to it; null when none does. */
    public static func carries(_ wh: PyDict?, _ label: String) throws -> String? {
        for v in try Vals.rows(wh, "views") {
            if Vals.has(v, "stacked_on", label) {
                return try Docs.str(v, "label")
            }
        }
        return nil
    }

    /** Is the measuring block open to begin with: a packed pallet whose size is only an estimate. */
    public static func measureOpen(_ view: PyDict) -> Bool {
        return Vals.has(view, "dims_source", "estimate") && Vals.has(view, "packing_status", "packed")
    }

    // ------------------------------------------------------------------ the proposal

    /** One row of the comparison of a proposal with the pallet as it is: what, now, proposed. */
    public final class Compare: Equatable {
        public let what: String
        public let now: String
        public let proposed: String

        public init(_ what: String, _ now: String, _ proposed: String) {
            self.what = what
            self.now = now
            self.proposed = proposed
        }

        public static func == (_ a: Compare, _ b: Compare) -> Bool {
            return a.what == b.what && a.now == b.now && a.proposed == b.proposed
        }
    }

    public static func compare(_ proposal: PyDict, _ lengthUnit: String, _ weightUnit: String) throws -> JList<Compare> {
        guard let m = try Docs.map(proposal, "metrics") else {
            return JList<Compare>()
        }
        let before: PyDict? = try Docs.map(proposal, "before")
        let beforeHeight: Double? = try Docs.num(before, "height_cm")
        let height: Double = try Vals.num(m, "height_cm")
        var now: String = "not measured"
        var proposed: String = try Units.formatLength(height, lengthUnit)
        if let was = beforeHeight {
            now = try Units.formatLength(was, lengthUnit) + (Vals.truthy(before, "actual_known") ? "" : " (estimate)")
            let lower: Double = was - height
            if lower > 0.5 {
                proposed += try " (" + Units.formatLength(lower, lengthUnit) + " lower)"
            }
        }
        let rows = JList<Compare>()
        rows.add(Compare("Loaded height", now, proposed))
        rows.add(Compare("Space used inside the outline", try Format.percent(Docs.num(before, "envelope_utilization")),
                try Format.percent(Docs.num(m, "envelope_utilization"))))
        rows.add(Compare("Layers", "–", try Vals.text(m.get("layers"))))
        rows.add(Compare("Top surface covered", "–", try Format.percent(Docs.num(m, "top_coverage"))))
        rows.add(Compare("Gross weight", try WhLabels.grossText(Docs.num(before, "gross_kg"), weightUnit),
                try WhLabels.grossText(Docs.num(m, "gross_kg"), weightUnit)))
        return rows
    }

    /** May the proposal be confirmed: not when the pallet changed since, nor when it failed the checks. */
    public static func confirmDisabled(_ view: PyDict, _ proposal: PyDict) throws -> Bool {
        let validation: PyDict? = try Docs.map(proposal, "validation")
        return Vals.truthy(view, "stale_proposal") || Vals.isFalse(validation, "ok")
    }

    public static func stepsToggleText(_ open: Bool, _ proposal: PyDict) throws -> String {
        let steps: Int = try Docs.list(proposal, "steps").size()
        return (open ? "Hide" : "Show") + " the " + String(steps) + " build steps"
    }

    /** One build step in words; the name of what is placed comes first and is set in bold by the screen. */
    public static func stepWords(_ s: PyDict, _ lengthUnit: String) throws -> String {
        let layer: String = try Vals.text(s.get("layer"))
        let front: String = try Units.formatLength(Docs.num(s, "from_front_cm"), lengthUnit)
        let left: String = try Units.formatLength(Docs.num(s, "from_left_cm"), lengthUnit)
        var out: String = ", layer " + layer + ": " + front + " from the front edge, "
        out += left + " from the left edge"
        if Vals.truthy(s, "on_deck") {
            out += ", on the pallet deck"
        } else {
            let up: String = try Units.formatLength(Docs.num(s, "up_cm"), lengthUnit)
            out += ", " + up + " above the deck"
        }
        if Vals.truthy(s, "turned") {
            let dims: String = try Units.formatDims(Docs.num(s, "l"), Docs.num(s, "w"), Docs.num(s, "h"), lengthUnit)
            out += " — placed " + dims
            out += Vals.truthy(s, "upright") ? " (turned, still upright)" : " (laid on another side)"
        }
        return out
    }

    public static func stepName(_ s: PyDict) throws -> String {
        let sku: String = try Vals.str(s, "sku")
        return try !sku.isEmpty ? sku : Vals.str(s, "name")
    }

    // ------------------------------------------------------------------ contents

    public static func orderCell(_ c: PyDict) throws -> String {
        let number: String = try Vals.str(c, "order_number")
        let line: String = try Vals.str(c, "order_line")
        return (number.isEmpty ? "–" : number) + (line.isEmpty ? "" : " / " + line)
    }

    /** A size that is zero is not known. */
    public static func sizeCell(_ c: PyDict, _ lengthUnit: String) throws -> String {
        return try Units.formatDims(orNull(c, "length_cm"), orNull(c, "width_cm"), orNull(c, "height_cm"), lengthUnit)
    }

    private static func orNull(_ doc: PyDict, _ key: String) throws -> Double? {
        return try Vals.truthy(doc, key) ? Docs.num(doc, key) : nil
    }

    /** What deleting a pallet does to its boxes; null when it has none. */
    public static func deleteWords(_ view: PyDict) throws -> String? {
        let boxes: Double = try Vals.num(view, "boxes")
        if boxes > 0 {
            let words: String = try Format.plural(boxes, "box", "boxes")
            return "Its " + words + " stay on the manifest as packed boxes on no pallet."
        }
        return nil
    }
}
