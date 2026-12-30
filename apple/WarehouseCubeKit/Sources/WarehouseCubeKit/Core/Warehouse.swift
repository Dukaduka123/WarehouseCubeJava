import Foundation

/**
 * Warehouse records: packing status, pallet labels and what stands on each pallet.
 *
 * A project's freight lines say what was ordered. This class adds what the warehouse has
 * done with it so far:
 *
 * - how many boxes of a line are packed (`qty_packed`, 0 .. quantity),
 * - the pallets (one record per physical pallet, identified by its label),
 * - which boxes are on which pallet (`contents`: line id -> number of boxes).
 *
 * Boxes of one freight line are interchangeable, so the link between a box and its pallet is
 * kept as a count per line and pallet. `unitAssignments` turns the counts into one row per
 * box (`<line id>#<n>`) for exports. A SKU is never an identifier here: lines have their own
 * ids, and the same SKU can be on any number of lines and pallets.
 *
 * Every change goes through `apply`: it checks the request, changes a copy and re-checks
 * that every box is still accounted for exactly once. Nothing is guessed: a weight that is
 * not known stays unknown, and a pallet's size is one of
 *
 *     measured        someone measured the finished pallet
 *     arrangement     the boxes were confirmed to stand as an arrangement says
 *     estimate        computed from the contents by the packing engine; says so everywhere
 *
 * Lengths are centimetres and weights kilograms, as everywhere behind the interface.
 */
// PORT: a Java `BigInteger` (and a `Number` that may be one) is here the whole number that
// `Values` hands out: an `Any` holding an `Int`, or a `JBigInt` when it does not fit 64 bits.
// It is added with `Values.add`, compared with `Values.lt`/`Values.gt` and written with `jStr`.
// PORT: Java's `long` arithmetic wraps around silently, and counts here can stand at the ends
// of the range (see `clamp`). Where such counts are added or subtracted the wrapping operators
// (`&+`, `&-`) are used, so that the result is Java's and the program does not stop.
public enum Warehouse {

    public static let PACKING: JList<String> = JList<String>.of("in_packing", "packed")
    public static let LOADING: JList<String> = JList<String>.of("not_ready", "ready", "assigned", "loaded", "exception")
    public static let PACKING_LABELS: JMap<String, String> = texts("in_packing", "In Packing", "packed", "Packed")
    public static let LOADING_LABELS: JMap<String, String> = texts("not_ready", "Not Ready", "ready", "Ready to Load",
            "assigned", "Assigned", "loaded", "Loaded", "exception", "Exception")
    public static let SOURCES: JList<String> = JList<String>.of("imported", "manual", "generated", "consolidated", "simulated")
    public static let EXCEPTIONS: JMap<String, String> = texts("damaged", "Freight is damaged", "missing",
            "Freight is missing", "hold", "On hold", "other", "Other problem")
    public static let STACK_MODES: PyList = {
        let out = PyList()
        out.add(option("single", "Single Stack Only", "Every pallet stands on the trailer floor."))
        out.add(option("double", "Double Stack Allowed",
                "Pallets are stacked two high wherever the stacking checks allow it."))
        out.add(option("auto", "Automatic Stack Selection",
                "Stacks only as many pallets as are needed to load the freight, and keeps the rest on the floor."))
        return out
    }()
    public static let STRATEGIES: PyList = {
        let out = PyList()
        let stackPallets: String = "Sets complete pallets on top of each other, to be banded together. No box is moved by hand. "
                + "Only pairs that pass the stacking checks."
        out.add(option("stack_pallets", "Stack Whole Pallets", stackPallets))
        out.add(option("balanced", "Balanced",
                "Weighs pallet count, handling work and how the result loads into the selected truck."))
        out.add(option("min_pallets", "Minimum Pallets", "The fewest pallets the checks allow."))
        out.add(option("max_utilization", "Maximum Pallet Utilization",
                "The densest pallets: the least empty space inside each pallet's outline."))
        out.add(option("min_handling", "Minimum Handling",
                "Empties whole pallets onto others and moves as few boxes as possible."))
        let bestFit: String = "Tries each result in the selected truck and keeps the one that loads the most freight, "
                + "even when that means more, shorter pallets that can be double stacked."
        out.add(option("best_trailer_fit", "Best Trailer Fit", bestFit))
        return out
    }()

    /**
     * A 48 x 40 in pallet is the default footprint. Deck height, tare weight and the height and
     * weight limits differ from warehouse to warehouse: the tare weight and the gross limit
     * start empty (not known), and nothing is called weight-validated while they are.
     * `volume_goal_m3` is the freight volume (boxes only) a truck is meant to carry;
     * null: no goal.
     */
    public static let PALLET_SETTINGS: PyDict = {
        let d = PyDict()
        d.put("length_cm", 121.92)
        d.put("width_cm", 101.6)
        d.put("deck_height_cm", 15.24)
        d.put("tare_kg", nil)
        d.put("max_height_cm", 182.88)
        d.put("max_gross_kg", nil)
        d.put("overhang_cm", 0.0)
        d.put("stack_mode", "auto")
        d.put("stack_clearance_cm", 5.0)
        d.put("stack_weight_ratio", 1.0)
        d.put("allow_unverified_stacks", false)
        d.put("stack_same_destination", true)
        d.put("min_top_coverage", 0.8)
        d.put("allow_mixed_destinations", false)
        d.put("keep_orders_separate", false)
        d.put("separation_rules", PyList())
        d.put("equipment_max_kg", nil)
        d.put("equipment_lift_height_cm", nil)
        d.put("strategy", "stack_pallets")
        d.put("volume_goal_m3", nil)
        return d
    }()
    /** `stacked_on` is the label of the pallet this one stands on, banded to it (a stack of two). */
    public static let PALLET_DEFAULTS: PyDict = {
        let d = PyDict()
        d.put("label", "")
        d.put("barcode", "")
        d.put("source", "manual")
        d.put("simulated", false)
        d.put("state", "active")
        d.put("packing_status", "in_packing")
        d.put("contents", PyList())
        d.put("base", nil)
        d.put("measured", nil)
        d.put("arrangement", nil)
        d.put("proposal", nil)
        d.put("estimate", nil)
        d.put("stackable", nil)
        d.put("may_top", true)
        d.put("max_top_load_kg", nil)
        d.put("destination", "")
        d.put("note", "")
        d.put("exception", nil)
        d.put("loaded", nil)
        d.put("origin", PyList())
        d.put("created_at", "")
        d.put("sim_raised", nil)
        d.put("stacked_on", nil)
        return d
    }()
    public static let LOAD_DEFAULTS: PyDict = {
        let d = PyDict()
        d.put("mode", "by_truck")
        d.put("reserve", false)
        d.put("plan", nil)
        d.put("pending", nil)
        d.put("versions", PyList())
        d.put("events", PyList())
        return d
    }()
    public static let MAX_PALLETS: Int = 2000
    public static let MAX_VERSIONS: Int = 30
    public static let MAX_EVENTS: Int = 300
    public static let TOL: Double = 1e-6

    private static func texts(_ kv: String...) -> JMap<String, String> {
        let m = JMap<String, String>()
        var k = 0
        while k < kv.count {
            m.put(kv[k], kv[k + 1])
            k += 2
        }
        return m
    }

    private static func option(_ key: String, _ label: String, _ description: String) -> PyDict {
        return Py.dict("key", key, "label", label, "description", description)
    }

    /** The request cannot be carried out; the message is for the user. */
    public class WarehouseError: Planner.PlanError {
    }

    /** One kind of change to a project: carries it out in place and returns a sentence for the user. */
    // PORT: a functional interface: Java's `handler.run(project, action)` is `try handler(project, action)`.
    public typealias Action = (PyDict, PyDict) throws -> String

    /** Says whether boxes (line id -> number of boxes) can be built on one pallet of the project's type. */
    // PORT: a functional interface: Java's `fits.fits(contents)` is `try fits(contents)`.
    public typealias Fits = (JMap<String, Int>) throws -> Bool

    /** The changed project and a sentence for the user. */
    // PORT: the name is also that of a type of Swift itself; this one is nested, `Warehouse.Result`.
    public final class Result {
        public let project: PyDict
        public let message: String

        public init(_ project: PyDict, _ message: String) {
            self.project = project
            self.message = message
        }
    }

    // PORT: Java keeps a `DateTimeFormatter` here, `STAMP`, with the pattern
    // "uuuu-MM-dd'T'HH:mm:ss'+00:00'"; the text is built by hand in `stamp` below.

    // PORT: helper. The time as Java's `OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(SECONDS).format(STAMP)`
    // writes it: universal time, to the second.
    private static func stamp(_ date: Date) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        let c = calendar.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        let day: String = jPad(c.year ?? 0, 4) + "-" + jPad(c.month ?? 0, 2) + "-" + jPad(c.day ?? 0, 2)
        let time: String = jPad(c.hour ?? 0, 2) + ":" + jPad(c.minute ?? 0, 2) + ":" + jPad(c.second ?? 0, 2)
        return day + "T" + time + "+00:00"
    }

    /** Where the time of day comes from; tests put a fixed clock here. */
    static var clock: () -> String = { Warehouse.systemNow() }

    static func systemNow() -> String {
        return stamp(Date())
    }

    /** The current time, universal time to the second: `2026-01-31T12:00:00+00:00`. */
    public static func now() -> String {
        return clock()
    }

    /** Labels are compared without regard to case and surrounding blanks. */
    public static func keyOf(_ label: Any?) throws -> String {
        return try Labels.casefold(Values.strip(Labels.collapse(text(label))))
    }

    public static func cleanLabel(_ label: Any?) throws -> String {
        return try Labels.first(Values.strip(Labels.collapse(text(label))), 64)
    }

    // --------------------------------------------------------------------- reading values
    /** The text of a value, nothing ("", 0, null, an empty list) being the empty text. */
    private static func text(_ v: Any?) throws -> String {
        return try Py.truthy(v) ? Values.str(v) : ""
    }

    /** A value that is not there, where one is needed to go on: the record it is part of is not usable. */
    private static func need(_ m: PyDict, _ key: String) throws -> Any? {
        if !m.containsKey(key) {
            throw Values.Refused("no " + key)
        }
        return m.get(key)
    }

    /** A whole number of any size as a count; beyond the range of counts it stops at the ends. */
    private static func clamp(_ n: Any?) throws -> Int {
        if let b = jValue(n) as? JBigInt {
            return b.text.hasPrefix("-") ? Int.min : Int.max
        }
        return try Py.i(n)
    }

    /**
     * The number of boxes in one entry of a pallet's contents. A count beyond anything that
     * can stand in a warehouse (it does not fit a 64-bit number) counts as the largest one.
     */
    private static func held(_ entry: PyDict) throws -> Int {
        return try clamp(entry.get("count"))
    }

    private static func whole(_ v: Any?) throws -> Int {
        return try clamp(Values.toInt(v))
    }

    // PORT: Java makes a `BigInteger` of the number. Here the whole number stays what it is, an
    // `Int` or a `JBigInt` (see the note at the top).
    private static func big(_ n: Any) throws -> Any {
        if let b = n as? JBigInt {
            return b
        }
        return try Py.i(n)
    }

    // PORT: helper. Java's `BigInteger.longValueExact()`.
    private static func longValueExact(_ n: Any) throws -> Int {
        if n is JBigInt {
            throw ArithmeticException("BigInteger out of long range")
        }
        return try Py.i(n)
    }

    // PORT: helper. Java's `map.get(Object)` with a document value as the key: only a text can be a key.
    private static func got<V>(_ m: JMap<String, V>, _ k: Any?) -> V? {
        if let s = jValue(k) as? String {
            return m.get(s)
        }
        return nil
    }

    // PORT: helper. Java's `map.containsKey(Object)` with a document value as the key.
    private static func has<V>(_ m: JMap<String, V>, _ k: Any?) -> Bool {
        if let s = jValue(k) as? String {
            return m.containsKey(s)
        }
        return false
    }

    // PORT: helper. Java's `set.contains(Object)` with a document value.
    private static func has(_ set: JSet<String>, _ v: Any?) -> Bool {
        if let s = jValue(v) as? String {
            return set.contains(s)
        }
        return false
    }

    // PORT: helper. The list of a document, to add to: Java's `Py.list(m.get(key))` is the list
    // itself. Should the document hold a list of another kind (`Py.list` then hands out a copy),
    // the list that is handed out is put in its place, so that what is added is not lost.
    private static func listIn(_ m: PyDict, _ key: String) throws -> PyList {
        let l = try Py.list(m.get(key))
        if (jValue(m.get(key)) as? PyList) !== l {
            m.put(key, l)
        }
        return l
    }

    /**
     * The members of a list that may be missing. Text counts as its characters and a map as
     * its keys; a number or a truth value is not a list of anything and cannot be worked with.
     */
    private static func each(_ v: Any?) throws -> PyList {
        if !Py.truthy(v) {
            return PyList()
        }
        let x = jValue(v)
        if let l = x as? AnyJList {
            return PyList(l.anyItems())
        }
        if let s = x as? String {
            let out = PyList()
            for c in jCodePoints(s) {
                out.add(jFromCodePoint(c))
            }
            return out
        }
        if let m = x as? AnyJMap {
            let out = PyList()
            for k in m.anyKeys() {
                out.add(k.base)
            }
            return out
        }
        let shown: String = try Values.repr(v)
        throw IllegalArgumentException("A list was expected, not " + shown + ".")
    }

    /** The map a value is, an empty one for nothing; anything else cannot be worked with. */
    private static func mapOrEmpty(_ v: Any?) throws -> PyDict {
        if !Py.truthy(v) {
            return PyDict()
        }
        if isMap(v) {
            return try Py.map(v)
        }
        let shown: String = try Values.repr(v)
        throw IllegalArgumentException("A record was expected, not " + shown + ".")
    }

    /** Is the value one of the keys? A list or a record can never be looked up and cannot be worked with. */
    @discardableResult
    private static func isKey<V>(_ table: JMap<String, V>, _ v: Any?) throws -> Bool {
        let x = jValue(v)
        if x is AnyJList || x is AnyJMap {
            let shown: String = try Values.repr(v)
            throw IllegalArgumentException("A name was expected, not " + shown + ".")
        }
        if let s = x as? String {
            return table.containsKey(s)
        }
        return false
    }

    /** Is the value one of these names? */
    private static func oneOf(_ names: JList<String>, _ v: Any?) -> Bool {
        if let s = jValue(v) as? String {
            return names.contains(s)
        }
        return false
    }

    // PORT: Java's `instanceof Map`: any map of the port, a document (`PyDict`) or a `JMap`.
    private static func isMap(_ v: Any?) -> Bool {
        return jValue(v) is AnyJMap
    }

    private static func last<T>(_ list: JList<T>, _ n: Int) -> JList<T> {
        return list.size() <= n ? list : list.subList(list.size() - n, list.size())
    }

    // ------------------------------------------------------------------------- normalizing
    private static func num(_ value: Any?, _ otherwise: Double?, _ positive: Bool, _ minimum: Double?) throws -> Double? {
        let v: Double?
        do {
            v = try Planner.num(value)
        } catch is Planner.PlanError {
            return otherwise
        }
        if v == nil || (positive && v! <= 0) || (minimum != nil && v! < minimum!) {
            return otherwise
        }
        return v
    }

    private static func keys(_ options: PyList) throws -> JList<String> {
        let out = JList<String>()
        for m in try Py.maps(options) {
            out.add(try Py.s(m.get("key")))
        }
        return out
    }

    public static func normalizeSettings(_ raw: PyDict?) throws -> PyDict {
        let s = PyDict(PALLET_SETTINGS)
        for e in try mapOrEmpty(raw).entrySet() {
            if PALLET_SETTINGS.containsKey(e.key) {
                s.put(e.key, e.value)
            }
        }
        for key in ["length_cm", "width_cm", "max_height_cm"] {
            s.put(key, try num(s.get(key), Py.fN(PALLET_SETTINGS.get(key)), true, nil))
        }
        s.put("deck_height_cm", try num(s.get("deck_height_cm"), Py.fN(PALLET_SETTINGS.get("deck_height_cm")), false, 0.0))
        if try Py.f(s.get("max_height_cm")) <= Py.f(s.get("deck_height_cm")) + 1.0 {
            s.put("max_height_cm", PALLET_SETTINGS.get("max_height_cm"))
        }
        for key in ["tare_kg", "max_gross_kg", "equipment_max_kg", "equipment_lift_height_cm"] {
            s.put(key, try num(s.get(key), nil, true, nil))
        }
        s.put("volume_goal_m3", try num(s.get("volume_goal_m3"), nil, true, nil))
        let overhang: Double = try num(s.get("overhang_cm"), 0.0, false, nil)!
        s.put("overhang_cm", larger(0.0, smaller(15.0, overhang)))
        s.put("stack_clearance_cm", try num(s.get("stack_clearance_cm"), 5.0, false, 0.0))
        s.put("stack_weight_ratio", try num(s.get("stack_weight_ratio"), 1.0, true, nil))
        let coverage: Double = try num(s.get("min_top_coverage"), 0.8, false, nil)!
        s.put("min_top_coverage", larger(0.5, smaller(1.0, coverage)))
        if !oneOf(try keys(STACK_MODES), s.get("stack_mode")) {
            s.put("stack_mode", "auto")
        }
        if !oneOf(try keys(STRATEGIES), s.get("strategy")) {
            s.put("strategy", "balanced")
        }
        for key in ["allow_unverified_stacks", "stack_same_destination", "allow_mixed_destinations",
                "keep_orders_separate"] {
            s.put(key, Py.truthy(s.get(key)))
        }
        let rules = PyList()
        for r in try each(s.get("separation_rules")) {
            if isMap(r) {
                let rule = try Py.map(r)
                let a: String = try Values.strip(text(rule.get("a")))
                let b: String = try Values.strip(text(rule.get("b")))
                if !a.isEmpty && !b.isEmpty {
                    rules.add(Py.dict("a", a, "b", b))
                }
            }
        }
        s.put("separation_rules", rules)
        return s
    }

    /** The second value when it is the smaller one, else the first (which also stands when they cannot be ordered). */
    private static func smaller(_ a: Double, _ b: Double) -> Double {
        return b < a ? b : a
    }

    private static func larger(_ a: Double, _ b: Double) -> Double {
        return b > a ? b : a
    }

    private static let BOX_NUMBERS: JList<String> = JList<String>.of("x", "y", "z", "l", "w", "h")

    private static func boxes(_ raw: Any?) throws -> PyList {
        let out = PyList()
        for b in try each(raw) {
            do {
                if !isMap(b) {
                    throw Values.Refused("not a box")
                }
                let box = try Py.map(b)
                let row = PyDict()
                row.put("line_id", try Values.str(need(box, "line_id")))
                for k in BOX_NUMBERS {
                    row.put(k, try Values.toFloat(need(box, k)))
                }
                out.add(row)
            } catch is Values.Refused {
                return PyList()
            }
        }
        return out
    }

    private static func arrangement(_ value: Any?) throws -> PyDict? {
        if !isMap(value) {
            return nil
        }
        let raw = try Py.map(value)
        let boxes: PyList = try Warehouse.boxes(raw.get("boxes"))
        if boxes.isEmpty() {
            return nil
        }
        let out = PyDict()
        do {
            out.put("boxes", boxes)
            out.put("key", try text(raw.get("key")))
            out.put("length_cm", try Values.toFloat(need(raw, "length_cm")))
            out.put("width_cm", try Values.toFloat(need(raw, "width_cm")))
            out.put("height_cm", try Values.toFloat(need(raw, "height_cm")))
            let space: Any? = isMap(raw.get("space")) ? raw.get("space") : PyDict()
            out.put("space", space)
            out.put("source", try text(raw.get("source")))
            out.put("at", try text(raw.get("at")))
        } catch is Values.Refused {
            return nil
        }
        for key in ["metrics", "steps", "validation", "before", "notes"] {
            if raw.containsKey(key) {
                out.put(key, raw.get(key))
            }
        }
        return out
    }

    public static func normalizePallet(_ raw: PyDict?) throws -> PyDict {
        let p = PyDict(PALLET_DEFAULTS)
        for e in try mapOrEmpty(raw).entrySet() {
            if PALLET_DEFAULTS.containsKey(e.key) {
                p.put(e.key, e.value)
            }
        }
        p.put("label", try cleanLabel(p.get("label")))
        p.put("barcode", try Labels.first(Values.strip(text(p.get("barcode"))), 64))
        let source: String? = p.get("source") as? String
        p.put("source", (source != nil && SOURCES.contains(source!)) ? source! : "manual")
        p.put("simulated", Py.truthy(p.get("simulated")) || (p.get("source") as? String) == "simulated")
        p.put("state", (p.get("state") as? String) == "empty" ? "empty" : "active")
        let packing: String? = p.get("packing_status") as? String
        p.put("packing_status", (packing != nil && PACKING.contains(packing!)) ? packing! : "in_packing")
        let merged = JMap<String, Any>()
        for item in try each(p.get("contents")) {
            if !isMap(item) {
                continue
            }
            let c = try Py.map(item)
            let n: Any
            do {
                n = try big(Values.toInt(need(c, "count")))
            } catch is Values.Refused {
                continue
            }
            if try Values.gt(n, 0) && Py.truthy(c.get("line_id")) {
                let id: String = try Values.str(c.get("line_id"))
                try merged.merge(id, n) { x, y in try Values.add(x, y) }
            }
        }
        let contents = PyList()
        for e in merged.entrySet() {
            // PORT: Java writes `n.bitLength() < 64 ? n.longValue() : n`; a whole number that fits
            // 64 bits is an `Int` already here.
            let n: Any = e.value
            contents.add(Py.dict("line_id", e.key, "count", n))
        }
        p.put("contents", contents)
        var base: PyDict? = try isMap(p.get("base")) ? Py.map(p.get("base")) : nil
        if Py.truthy(base) {
            let kept = PyDict()
            for k in ["length_cm", "width_cm", "deck_height_cm", "tare_kg", "max_height_cm", "max_gross_kg"] {
                let deck: Bool = k == "deck_height_cm"
                let least: Double? = deck ? 0.0 : nil
                let v: Double? = try num(base!.get(k), nil, !deck, least)
                if v != nil {
                    kept.put(k, v)
                }
            }
            base = kept.isEmpty() ? nil : kept
        }
        p.put("base", base)
        var m: PyDict? = try isMap(p.get("measured")) ? Py.map(p.get("measured")) : nil
        if Py.truthy(m) {
            let read = PyDict()
            var any = false
            for k in ["length_cm", "width_cm", "height_cm", "gross_kg"] {
                let v: Double? = try num(m!.get(k), nil, true, nil)
                read.put(k, v)
                any = any || v != nil
            }
            m = any ? read : nil
        }
        p.put("measured", m)
        p.put("arrangement", try arrangement(p.get("arrangement")))
        p.put("proposal", try arrangement(p.get("proposal")))
        let e: PyDict? = try isMap(p.get("estimate")) ? Py.map(p.get("estimate")) : nil
        var estimate: PyDict? = nil
        if Py.truthy(e) {
            do {
                let made = PyDict()
                estimate = made
                made.put("key", try Values.str(need(e!, "key")))
                made.put("length_cm", try Values.toFloat(need(e!, "length_cm")))
                made.put("width_cm", try Values.toFloat(need(e!, "width_cm")))
                made.put("height_cm", try Values.toFloat(need(e!, "height_cm")))
                made.put("fits", Py.truthy(try need(e!, "fits")))
                let needed: Any? = Py.truthy(e!.get("pallets_needed")) ? e!.get("pallets_needed") : 1
                made.put("pallets_needed", try narrow(Values.toInt(needed)))
                made.put("top_coverage", try num(e!.get("top_coverage"), nil, false, nil))
                made.put("boxes", try boxes(e!.get("boxes")))
                let space: Any? = isMap(e!.get("space")) ? e!.get("space") : PyDict()
                made.put("space", space)
            } catch let x as JException where x is Values.Refused || x is IllegalArgumentException {
                estimate = nil
            }
        }
        p.put("estimate", estimate)
        let stackable: Any? = p.get("stackable") == nil ? nil : Py.truthy(p.get("stackable"))
        p.put("stackable", stackable)
        p.put("may_top", Py.truthy(p.get("may_top")))
        p.put("max_top_load_kg", try num(p.get("max_top_load_kg"), nil, false, 0.0))
        p.put("destination", try Labels.first(Values.strip(text(p.get("destination"))), 120))
        p.put("note", try Labels.first(text(p.get("note")), 2000))
        let x: PyDict? = try isMap(p.get("exception")) ? Py.map(p.get("exception")) : nil
        if !Py.truthy(x) {
            p.put("exception", nil)
        } else {
            let reason: Any? = try isKey(EXCEPTIONS, x!.get("reason")) ? x!.get("reason") : "other"
            let note: String = try Labels.first(text(x!.get("note")), 500)
            let at: String = try text(x!.get("at"))
            p.put("exception", Py.dict("reason", reason, "note", note, "at", at))
        }
        let ld: PyDict? = try isMap(p.get("loaded")) ? Py.map(p.get("loaded")) : nil
        var loaded: PyDict? = nil
        if Py.truthy(ld) {
            do {
                let made = PyDict()
                loaded = made
                made.put("truck_id", try text(ld!.get("truck_id")))
                for k in BOX_NUMBERS {
                    made.put(k, try Values.toFloat(need(ld!, k)))
                }
                let on: String = try cleanLabel(ld!.get("on"))
                let onValue: Any? = on.isEmpty ? nil : on
                made.put("on", onValue)
                let seq: Any? = Py.truthy(ld!.get("seq")) ? ld!.get("seq") : 0
                made.put("seq", try narrow(Values.toInt(seq)))
                made.put("at", try text(ld!.get("at")))
                made.put("as_planned", !ld!.containsKey("as_planned") || Py.truthy(ld!.get("as_planned")))
            } catch is Values.Refused {
                loaded = nil
            }
        }
        p.put("loaded", loaded)
        let origin = PyList()
        for o in try each(p.get("origin")) {
            let label: String = try cleanLabel(o)
            if !label.isEmpty {
                origin.add(label)
            }
        }
        p.put("origin", origin)
        p.put("created_at", try text(p.get("created_at")))
        let raised: PyDict? = try (isMap(p.get("sim_raised")) && Py.b(p.get("simulated"))) ? Py.map(p.get("sim_raised")) : nil
        var simRaised: PyDict? = nil
        if Py.truthy(raised) {
            do {
                let made = PyDict()
                simRaised = made
                for r in raised!.entrySet() {
                    made.put(r.key, try narrow(Values.toInt(r.value)))
                }
            } catch is Values.Refused {
                simRaised = nil
            }
        }
        p.put("sim_raised", simRaised)
        return p
    }

    /** A whole number as documents hold it. */
    private static func narrow(_ n: Any) throws -> Any? {
        if n is JBigInt {
            return n
        }
        return try Py.i(n)
    }

    /**
     * Bring the warehouse part of a project into shape, in place. Returns notices.
     *
     * A project saved before pallets existed has none of it: every line starts with nothing
     * packed and there are no pallets. Records that contradict each other are repaired in the
     * direction that loses nothing: a pallet never holds more boxes of a line than the line has.
     */
    @discardableResult
    public static func normalize(_ project: PyDict) throws -> JList<String> {
        let notices = JList<String>()
        project.put("pallet_settings", try normalizeSettings(mapOrEmpty(project.get("pallet_settings"))))
        let lines = PyList()
        for line in try each(project.get("lines")) {
            lines.add(try Py.map(line))
        }
        let byId = JMap<String, PyDict>()
        for line in try Py.maps(lines) {
            byId.put(try Py.s(line.get("id")), line)
        }
        var pallets = PyList()
        let seen = JSet<String>()
        for raw in try each(project.get("pallets")) {
            if !isMap(raw) {
                continue
            }
            let p = try normalizePallet(Py.map(raw))
            let label: String = try Py.s(p.get("label"))
            if try label.isEmpty || seen.contains(keyOf(label)) {
                let shown: String = label.isEmpty ? "no label" : label
                notices.add("A pallet record without a usable, unique label (" + shown + ") was left out.")
                continue
            }
            seen.add(try keyOf(label))
            let kept = PyList()
            for c in try Py.maps(p.get("contents")) {
                if has(byId, c.get("line_id")) {
                    kept.add(c)
                }
            }
            p.put("contents", kept)
            pallets.add(p)
        }
        if pallets.size() > MAX_PALLETS {
            pallets = pallets.subList(0, MAX_PALLETS)
        }
        let on = JMap<String, Int>()
        for p in try Py.maps(pallets) {
            let kept = PyList()
            for c in try Py.maps(p.get("contents")) {
                let lineId: String = try Py.s(c.get("line_id"))
                let q: Int = try quantity(jNeed(byId.get(lineId)))
                let room: Int = q &- on.getOrDefault(lineId, 0)
                if try held(c) > room {
                    let sku: Any? = try jNeed(byId.get(lineId)).get("sku")
                    let shown: Any? = Py.truthy(sku) ? sku : lineId
                    var notice: String = "Pallet " + jStr(p.get("label")) + " listed more boxes of "
                    notice += try Values.str(shown)
                    notice += " than the freight list has: the extra boxes were left off the pallet."
                    notices.add(notice)
                    c.put("count", Swift.max(0, room))
                }
                let count: Int = try held(c)
                on.merge(lineId, count) { x, y in x &+ y }
                if try held(c) > 0 {
                    kept.add(c)
                }
            }
            p.put("contents", kept)
        }
        // a stack is two pallets that both hold freight; the lower one stands on nothing and carries one
        let byKey = JMap<String, PyDict>()
        for p in try Py.maps(pallets) {
            byKey.put(try keyOf(p.get("label")), p)
        }
        let carrying = JSet<String>()
        for p in try Py.maps(pallets) {
            var lower: PyDict? = nil
            if let s = p.get("stacked_on") as? String, !s.isEmpty {
                lower = byKey.get(try keyOf(s))
            }
            var apart: Bool = lower == nil || lower! === p
            if !apart {
                apart = !Py.truthy(p.get("contents")) || !Py.truthy(lower!.get("contents"))
            }
            if !apart {
                apart = (lower!.get("state") as? String) == "empty"
            }
            if !apart {
                apart = carrying.contains(try keyOf(lower!.get("label")))
            }
            if apart {
                p.put("stacked_on", nil)
                continue
            }
            p.put("stacked_on", lower!.get("label"))
            carrying.add(try keyOf(lower!.get("label")))
        }
        for p in try Py.maps(pallets) {      // two high: what carries a pallet does not stand on one itself
            if carrying.contains(try keyOf(p.get("label"))) {
                p.put("stacked_on", nil)
            }
        }
        for line in try Py.maps(lines) {
            let q: Int = try quantity(line)
            let value: Any? = line.get("qty_packed")
            let packed: Int = try countable(value) ? clamp(Values.toInt(value)) : 0
            let onLine: Int = got(on, line.get("id")) ?? 0
            line.put("qty_packed", Swift.max(onLine, Swift.min(q, Swift.max(0, packed))))
        }
        project.put("pallets", pallets)
        let cons = PyList()
        for c in try each(project.get("consolidations")) {
            if isMap(c) {
                let m = try Py.map(c)
                if Py.truthy(m.get("id"))
                        && oneOf(JList<String>.of("proposed", "approved", "confirmed", "rejected"), m.get("status")) {
                    cons.add(c)
                }
            }
        }
        project.put("consolidations", last(cons, 20))
        let given: PyDict = try isMap(project.get("load")) ? Py.map(project.get("load")) : PyDict()
        let load = try Py.copyMap(LOAD_DEFAULTS)
        for e in given.entrySet() {
            if LOAD_DEFAULTS.containsKey(e.key) {
                load.put(e.key, e.value)
            }
        }
        let mode: String? = load.get("mode") as? String
        let modeValue: Any? = (mode == "by_truck" || mode == "by_packed") ? load.get("mode") : "by_truck"
        load.put("mode", modeValue)
        load.put("reserve", Py.truthy(load.get("reserve")))
        for key in ["plan", "pending"] {
            var usable = false
            if isMap(load.get(key)) {
                let record = try Py.map(load.get(key))
                usable = isMap(record.get("plan")) && jValue(record.get("units")) is AnyJList
            }
            if !usable {
                load.put(key, nil)
            }
        }
        for key in ["versions", "events"] {
            let kept = PyList()
            for v in try each(load.get(key)) {
                if isMap(v) {
                    kept.add(v)
                }
            }
            load.put(key, last(kept, key == "versions" ? MAX_VERSIONS : MAX_EVENTS))
        }
        project.put("load", load)
        return notices
    }

    /** A number that is a number: not "not a number". Truth values count as 1 and 0. */
    private static func countable(_ v: Any?) throws -> Bool {
        let x = jValue(v)
        if x is Bool {
            return true
        }
        if !Py.isNumber(x) {
            return false
        }
        if Py.isFloat(x) {
            let d: Double = try Py.f(x)
            return !d.isNaN
        }
        return true
    }

    private static func quantity(_ line: PyDict) throws -> Int {
        let q: Any? = line.get("quantity")
        return try (countable(q) && Values.gt(q, 0)) ? clamp(Values.toInt(q)) : 0
    }

    /** The packed count of a line as recorded, nothing being 0. */
    private static func packedOf(_ line: PyDict) throws -> Int {
        let v: Any? = line.get("qty_packed")
        return try Py.truthy(v) ? whole(v) : 0
    }

    // ------------------------------------------------------------------------------ lookups
    public static func find(_ project: PyDict, _ label: Any?) throws -> PyDict {
        let k: String = try keyOf(label)
        for p in try Py.maps(project.get("pallets")) {
            if try keyOf(p.get("label")) == k || (Py.truthy(p.get("barcode")) && keyOf(p.get("barcode")) == k) {
                return p
            }
        }
        let shown: String = try cleanLabel(label)
        throw WarehouseError("There is no pallet with the label or barcode '" + shown + "'.")
    }

    public static func linesById(_ project: PyDict) throws -> JMap<String, PyDict> {
        let out = JMap<String, PyDict>()
        for line in try Py.maps(project.get("lines")) {
            out.put(try Py.s(line.get("id")), line)
        }
        return out
    }

    public static func onPallets(_ project: PyDict) throws -> JMap<String, Int> {
        let out = JMap<String, Int>()
        for p in try Py.maps(project.get("pallets")) {
            for c in try Py.maps(p.get("contents")) {
                let lineId: String = try Py.s(c.get("line_id"))
                let count: Int = try held(c)
                out.merge(lineId, count) { x, y in x &+ y }
            }
        }
        return out
    }

    /** The pallet a label stands for: the project's pallet type, with this pallet's own values where given. */
    public static func baseOf(_ project: PyDict, _ pallet: PyDict) throws -> PyDict {
        let s = try Py.map(project.get("pallet_settings"))
        let base = PyDict()
        for k in ["length_cm", "width_cm", "deck_height_cm", "tare_kg", "max_height_cm", "max_gross_kg",
                "overhang_cm"] {
            base.put(k, s.get(k))
        }
        if Py.truthy(pallet.get("base")) {
            base.putAll(try Py.map(pallet.get("base")))
        }
        if try Py.f(base.get("max_height_cm")) <= Py.f(base.get("deck_height_cm")) + 1.0 {
            base.put("max_height_cm", try Py.f(base.get("deck_height_cm")) + 1.0)
        }
        return base
    }

    /** Fingerprint of everything a pallet's computed size depends on. */
    public static func contentsKey(_ project: PyDict, _ pallet: PyDict) throws -> String {
        let byId = try linesById(project)
        let contents = JList<PyDict>(try Py.maps(pallet.get("contents")))
        try contents.sort { a, b in Json.compareCodePoints(try Py.s(a.get("line_id")), try Py.s(b.get("line_id"))) }
        let rows = PyList()
        for c in contents {
            let line: PyDict? = got(byId, c.get("line_id"))
            if Py.truthy(line) {
                let l = line!
                rows.add(Py.listOf(c.get("line_id"), c.get("count"), l.get("length_cm"), l.get("width_cm"),
                        l.get("height_cm"), l.get("weight_kg"), l.get("rotation"), l.get("allowed_up"),
                        l.get("stackable"), l.get("fragile"), l.get("max_load_kg"), l.get("max_stack"),
                        l.get("category")))
            }
        }
        let payload = PyList()
        payload.add(rows)
        payload.add(try baseOf(project, pallet))
        payload.add(try Py.map(project.get("pallet_settings")).get("separation_rules"))
        return sha1(try Json.dumps(payload, Json.style().sortKeys())).jSubstring(0, 16)
    }

    private static func sha1(_ text: String) -> String {
        return jHexText(jSha1(jUtf8(text)))
    }

    public static func loadingStatus(_ pallet: PyDict, _ assigned: JSet<String>) throws -> String {
        if Py.truthy(pallet.get("exception")) {
            return "exception"
        }
        if Py.truthy(pallet.get("loaded")) {
            return "loaded"
        }
        if (pallet.get("packing_status") as? String) != "packed" || (pallet.get("state") as? String) == "empty"
                || !Py.truthy(pallet.get("contents")) {
            return "not_ready"
        }
        return try assigned.contains(keyOf(pallet.get("label"))) ? "assigned" : "ready"
    }

    public static func assignedLabels(_ project: PyDict) throws -> JSet<String> {
        let load: Any? = project.get("load")
        let plan: Any? = try Py.truthy(load) ? Py.map(load).get("plan") : nil
        let out = JSet<String>()
        if !Py.truthy(plan) {
            return out
        }
        for u in try Py.maps(Py.map(plan).get("units")) {
            if Py.truthy(u.get("step")) && !Py.truthy(u.get("forecast")) {
                out.add(try keyOf(need(u, "label")))
            }
        }
        return out
    }

    // -------------------------------------------------------------------------------- views
    public static func view(_ project: PyDict, _ pallet: PyDict) throws -> PyDict {
        return try view(project, pallet, nil, nil)
    }

    /** Everything the interface shows about a pallet, worked out from the records. */
    public static func view(_ project: PyDict, _ pallet: PyDict,
            _ linesById: JMap<String, PyDict>?, _ assignedLabels: JSet<String>?) throws -> PyDict {
        let byId: JMap<String, PyDict> = try (linesById != nil && linesById!.size() > 0) ? linesById! : Warehouse.linesById(project)
        let assigned: JSet<String> = try assignedLabels == nil ? Warehouse.assignedLabels(project) : assignedLabels!
        let base = try baseOf(project, pallet)
        let rows = PyList()
        var boxes: Int = 0
        var volume: Double = 0.0
        var known: Double = 0.0
        var unknownBoxes: Int = 0
        let destinations = JSet<String>()
        let orders = JSet<String>()
        let categories = JSet<String>()
        let skus = JSet<String>()
        var fragile: Any? = false
        var nonStackable = false
        var remainingHere: Int = 0
        for c in try Py.maps(pallet.get("contents")) {
            let found: PyDict? = got(byId, c.get("line_id"))
            if !Py.truthy(found) {
                continue
            }
            let line = found!
            let n: Int = try held(c)
            boxes = boxes &+ n
            let ok: Bool = Py.truthy(line.get("length_cm")) && Py.truthy(line.get("width_cm")) && Py.truthy(line.get("height_cm"))
            if ok {
                let l: Double = try Py.f(line.get("length_cm"))
                let w: Double = try Py.f(line.get("width_cm"))
                let h: Double = try Py.f(line.get("height_cm"))
                volume += l * w * h * Double(n) / 1e6
            }
            if line.get("weight_kg") == nil {
                unknownBoxes = unknownBoxes &+ n
            } else {
                let weight: Double = try Py.f(line.get("weight_kg"))
                known += weight * Double(n)
            }
            if !Py.truthy(fragile) {
                if Py.truthy(line.get("fragile")) {
                    fragile = line.get("max_load_kg") == nil
                } else {
                    fragile = line.get("fragile")
                }
            }
            nonStackable = nonStackable || !Py.truthy(line.get("stackable"))
            if Py.truthy(line.get("destination")) {
                destinations.add(try Py.s(line.get("destination")))
            }
            if Py.truthy(line.get("order_number")) {
                orders.add(try Py.s(line.get("order_number")))
            }
            if Py.truthy(line.get("category")) {
                categories.add(try Py.s(line.get("category")))
            }
            let sku: Any? = Py.truthy(line.get("sku")) ? line.get("sku") : line.get("id")
            skus.add(try Py.s(sku))
            let left: Int = try quantity(line) &- packedOf(line)
            remainingHere = remainingHere &+ left
            let orderLine: Any? = line.containsKey("order_line") ? line.get("order_line") : ""
            let row = PyDict()
            row.put("line_id", line.get("id"))
            row.put("sku", line.get("sku"))
            row.put("name", line.get("name"))
            row.put("count", n)
            row.put("order_number", line.get("order_number"))
            row.put("order_line", orderLine)
            row.put("destination", line.get("destination"))
            row.put("weight_kg", line.get("weight_kg"))
            row.put("length_cm", line.get("length_cm"))
            row.put("width_cm", line.get("width_cm"))
            row.put("height_cm", line.get("height_cm"))
            row.put("fragile", line.get("fragile"))
            row.put("stackable", line.get("stackable"))
            row.put("max_load_kg", line.get("max_load_kg"))
            row.put("rotation", line.get("rotation"))
            row.put("handling", line.get("handling"))
            row.put("line_quantity", try quantity(line))
            row.put("line_remaining", left)
            rows.add(row)
        }
        let key: String = try contentsKey(project, pallet)
        let measured: PyDict = try Py.truthy(pallet.get("measured")) ? Py.map(pallet.get("measured")) : PyDict()
        var arr: PyDict? = nil
        if Py.truthy(pallet.get("arrangement")) {
            if (try Py.map(pallet.get("arrangement")).get("key") as? String) == key {
                arr = try Py.map(pallet.get("arrangement"))
            }
        }
        var est: PyDict? = nil
        if Py.truthy(pallet.get("estimate")) {
            if (try Py.map(pallet.get("estimate")).get("key") as? String) == key {
                est = try Py.map(pallet.get("estimate"))
            }
        }
        var dims: PyList? = nil
        var source: String
        if Py.truthy(measured.get("length_cm")) && Py.truthy(measured.get("width_cm")) && Py.truthy(measured.get("height_cm")) {
            dims = Py.listOf(measured.get("length_cm"), measured.get("width_cm"), measured.get("height_cm"))
            source = "measured"
        } else if Py.truthy(arr) {
            dims = Py.listOf(arr!.get("length_cm"), arr!.get("width_cm"), arr!.get("height_cm"))
            source = "arrangement"
            if Py.truthy(measured.get("height_cm")) {
                dims!.set(2, measured.get("height_cm"))
            }
        } else if Py.truthy(est) && boxes != 0 {
            dims = Py.listOf(est!.get("length_cm"), est!.get("width_cm"), est!.get("height_cm"))
            source = "estimate"
            if Py.truthy(measured.get("height_cm")) {
                dims!.set(2, measured.get("height_cm"))
                source = "measured_height"
            }
        } else if boxes == 0 {
            dims = Py.listOf(base.get("length_cm"), base.get("width_cm"), base.get("deck_height_cm"))
            source = "empty"
        } else {
            dims = nil
            source = "unknown"
        }
        let tare: Any? = base.get("tare_kg")
        var gross: Any?
        var weightStatus: String
        var weightNote: String
        if Py.truthy(measured.get("gross_kg")) {
            gross = measured.get("gross_kg")
            weightStatus = "known"
            weightNote = "Weighed."
        } else if boxes == 0 {
            gross = tare
            weightStatus = tare != nil ? "known" : "unknown"
            weightNote = ""
        } else if unknownBoxes == 0 && tare != nil {
            let tareKg: Double = try Py.f(tare)
            gross = known + tareKg
            weightStatus = "known"
            weightNote = ""
        } else {
            gross = nil
            weightStatus = unknownBoxes == boxes ? "unknown" : "partial"
            let missing = JList<String>()
            if unknownBoxes != 0 {
                missing.add(String(unknownBoxes) + " box" + (unknownBoxes != 1 ? "es have" : " has") + " no known weight")
            }
            if tare == nil {
                missing.add("the pallet's own (tare) weight is not entered")
            }
            weightNote = "Gross weight not known: " + jJoin(" and ", missing) + "."
        }
        var dest: Any?
        if Py.truthy(pallet.get("destination")) {
            dest = pallet.get("destination")
        } else {
            dest = destinations.size() == 1 ? destinations.items()[0] : ""
        }
        let proposal: PyDict? = try Py.truthy(pallet.get("proposal")) ? Py.map(pallet.get("proposal")) : nil
        let out = PyDict()
        out.put("label", pallet.get("label"))
        out.put("barcode", pallet.get("barcode"))
        out.put("source", pallet.get("source"))
        out.put("simulated", pallet.get("simulated"))
        out.put("state", pallet.get("state"))
        out.put("packing_status", pallet.get("packing_status"))
        out.put("loading_status", try loadingStatus(pallet, assigned))
        out.put("contents", rows)
        out.put("boxes", boxes)
        out.put("skus", skus.size())
        out.put("mixed", skus.size() > 1)
        out.put("product_volume_m3", Py.round(volume, 5))
        out.put("base", base)
        out.put("contents_key", key)
        out.put("length_cm", dims != nil ? dims!.get(0) : nil)
        out.put("width_cm", dims != nil ? dims!.get(1) : nil)
        out.put("height_cm", dims != nil ? dims!.get(2) : nil)
        out.put("dims_source", source)
        var fits: Any? = nil
        if JList<String>.of("measured", "arrangement", "empty").contains(source) {
            fits = true
        } else if Py.truthy(est) {
            fits = est!.get("fits")
        }
        out.put("fits", fits)
        out.put("pallets_needed", Py.truthy(est) ? est!.get("pallets_needed") : nil)
        let overHeight: Bool = try dims != nil && Py.f(dims!.get(2)) > Py.f(base.get("max_height_cm")) + 0.01
        out.put("over_height", overHeight)
        out.put("known_weight_kg", Py.round(known, 3))
        out.put("unknown_weight_boxes", unknownBoxes)
        out.put("tare_kg", tare)
        let grossShown: Any? = try gross == nil ? nil : Values.round(gross, 3)
        out.put("gross_kg", grossShown)
        out.put("weight_status", weightStatus)
        out.put("weight_note", weightNote)
        var overWeight: Bool = gross != nil && Py.truthy(base.get("max_gross_kg"))
        if overWeight {
            overWeight = try Py.f(gross) > Py.f(base.get("max_gross_kg")) + 1e-6
        }
        out.put("over_weight", overWeight)
        out.put("destination", dest)
        out.put("destinations", sorted(destinations))
        out.put("orders", sorted(orders))
        out.put("categories", sorted(categories))
        out.put("fragile", fragile)
        out.put("non_stackable", nonStackable)
        out.put("has_arrangement", Py.truthy(arr))
        out.put("has_proposal", proposal != nil && (proposal!.get("key") as? String) == key)
        out.put("stale_proposal", proposal != nil && (proposal!.get("key") as? String) != key)
        out.put("more_expected", (pallet.get("packing_status") as? String) == "in_packing" ? remainingHere : 0)
        out.put("exception", pallet.get("exception"))
        out.put("loaded", pallet.get("loaded"))
        out.put("origin", pallet.get("origin"))
        out.put("stacked_on", pallet.get("stacked_on"))
        out.put("note", pallet.get("note"))
        out.put("stackable", pallet.get("stackable"))
        out.put("may_top", pallet.get("may_top"))
        out.put("max_top_load_kg", pallet.get("max_top_load_kg"))
        return out
    }

    private static func sorted(_ values: JSet<String>) -> PyList {
        let out: JList<String> = values.toList()
        out.sort { a, b in Json.compareCodePoints(a, b) }
        return PyList(out.anyItems())
    }

    public static func views(_ project: PyDict) throws -> PyList {
        let byId = try linesById(project)
        let assigned = try assignedLabels(project)
        let out = PyList()
        for p in try Py.maps(project.get("pallets")) {
            out.add(try view(project, p, byId, assigned))
        }
        return out
    }

    /** One row per order: what was ordered, what is packed, and on which pallets it stands. */
    public static func orderRows(_ project: PyDict) throws -> PyList {
        let on = try onPallets(project)
        let palletsOf = JMap<String, JSet<String>>()
        for p in try Py.maps(project.get("pallets")) {
            for c in try Py.maps(p.get("contents")) {
                let lineId: String = try Py.s(c.get("line_id"))
                palletsOf.computeIfAbsent(lineId) { _ in JSet<String>() }.add(try Py.s(p.get("label")))
            }
        }
        let orders = JMap<String, PyDict>()
        let destinations = JMap<String, JSet<String>>()
        let pallets = JMap<String, JSet<String>>()
        for line in try Py.maps(project.get("lines")) {
            let key: String = try Py.s(line.get("order_number"))
            var o: PyDict? = orders.get(key)
            if o == nil {
                o = Py.dict("order_number", key, "lines", 0, "ordered", 0, "packed", 0, "on_pallets", 0,
                        "destinations", nil, "pallets", nil)
                orders.put(key, o!)
                destinations.put(key, JSet<String>())
                pallets.put(key, JSet<String>())
            }
            let order = o!
            let q: Int = try quantity(line)
            order.put("lines", try Py.i(order.get("lines")) + 1)
            order.put("ordered", try Py.i(order.get("ordered")) &+ q)
            let packed: Int = try packedOf(line)
            order.put("packed", try Py.i(order.get("packed")) &+ packed)
            let onLine: Int = got(on, line.get("id")) ?? 0
            order.put("on_pallets", try Py.i(order.get("on_pallets")) &+ onLine)
            if Py.truthy(line.get("destination")) {
                destinations.get(key)!.add(try Py.s(line.get("destination")))
            }
            let standing: JSet<String> = got(palletsOf, line.get("id")) ?? JSet<String>()
            pallets.get(key)!.addAll(standing)
        }
        let out = PyList()
        for e in orders.entrySet() {
            let o: PyDict = e.value
            let remaining: Int = try Py.i(o.get("ordered")) &- Py.i(o.get("packed"))
            o.put("remaining", remaining)
            let done: Bool = try Py.i(o.get("ordered")) > 0 && remaining == 0
            o.put("status", done ? "packed" : "in_packing")
            o.put("destinations", sorted(destinations.get(e.key)!))
            o.put("pallets", sorted(pallets.get(e.key)!))
            out.add(o)
        }
        return out
    }

    public static func totals(_ project: PyDict) throws -> PyDict {
        let on = try onPallets(project)
        var boxes: Int = 0
        var packed: Int = 0
        // PORT: Java's `HashSet<Object>` of the order numbers, of which only the size is used: here
        // a list that holds every value once (equal as `Objects.equals` has it).
        let orders = PyList()
        for line in try Py.maps(project.get("lines")) {
            boxes = try boxes &+ quantity(line)
            packed = try packed &+ packedOf(line)
            if !orders.contains(line.get("order_number")) {
                orders.add(line.get("order_number"))
            }
        }
        var onSum: Int = 0
        for n in on.values() {
            onSum = onSum &+ n
        }
        let all = try Py.maps(project.get("pallets"))
        var active: Int = 0
        var activePacked: Int = 0
        var loaded: Int = 0
        var exception: Int = 0
        var simulated: Int = 0
        for p in all {
            if (p.get("state") as? String) != "active" {
                continue
            }
            active += 1
            activePacked += (p.get("packing_status") as? String) == "packed" ? 1 : 0
            loaded += Py.truthy(p.get("loaded")) ? 1 : 0
            exception += Py.truthy(p.get("exception")) ? 1 : 0
            simulated += Py.truthy(p.get("simulated")) ? 1 : 0
        }
        let d = PyDict()
        d.put("boxes", boxes)
        d.put("packed", packed)
        d.put("in_packing", boxes &- packed)
        d.put("on_pallets", onSum)
        d.put("packed_not_on_pallet", packed &- onSum)
        d.put("pallets", active)
        d.put("pallets_packed", activePacked)
        d.put("pallets_in_packing", active - activePacked)
        d.put("pallets_loaded", loaded)
        d.put("pallets_exception", exception)
        d.put("pallets_empty", all.size() - active)
        d.put("simulated_pallets", simulated)
        d.put("orders", orders.size())
        return d
    }

    /**
     * Problems in the bookkeeping. Empty when every box is counted once: for each line,
     * boxes on pallets <= boxes packed <= boxes ordered, and a pallet names real lines.
     */
    public static func account(_ project: PyDict) throws -> JList<String> {
        let out = JList<String>()
        let byId = try linesById(project)
        let on = JMap<String, Int>()
        let labels = JSet<String>()
        for p in try Py.maps(project.get("pallets")) {
            if labels.contains(try keyOf(p.get("label"))) {
                out.add("Pallet label " + (try Values.str(p.get("label"))) + " is used twice.")
            }
            labels.add(try keyOf(p.get("label")))
            for c in try Py.maps(p.get("contents")) {
                if !has(byId, c.get("line_id")) {
                    out.add("Pallet " + (try Values.str(p.get("label"))) + " holds freight that is not in the freight list.")
                }
                let lineId: String = try Py.s(c.get("line_id"))
                let count: Int = try held(c)
                on.merge(lineId, count) { x, y in x &+ y }
            }
            if (p.get("state") as? String) == "empty" && Py.truthy(p.get("contents")) {
                out.add("Pallet " + (try Values.str(p.get("label"))) + " is marked empty but holds boxes.")
            }
        }
        for line in try Py.maps(project.get("lines")) {
            let q: Int = try quantity(line)
            let packed: Int = try packedOf(line)
            let n: Int = got(on, line.get("id")) ?? 0
            let name: String = try nameOf(line)
            if n > q {
                out.add(name + ": " + String(n) + " boxes are assigned to pallets, but only " + String(q) + " exist.")
            } else if n > packed {
                out.add(name + ": " + String(n) + " boxes are on pallets, but only " + String(packed) + " are recorded as packed.")
            }
            if packed > q {
                out.add(name + ": " + String(packed) + " boxes are recorded as packed, but only " + String(q) + " were ordered.")
            }
        }
        return out
    }

    /** What a line is called in a message: its SKU, or its id when it has none. */
    private static func nameOf(_ line: PyDict) throws -> String {
        let v: Any? = Py.truthy(line.get("sku")) ? line.get("sku") : line.get("id")
        return try Values.str(v)
    }

    /** The SKU of a line, or its name when it has none. */
    private static func skuOrName(_ line: PyDict) throws -> String {
        let v: Any? = Py.truthy(line.get("sku")) ? line.get("sku") : line.get("name")
        return try Values.str(v)
    }

    /**
     * One row per box: its unit id and where it is. Boxes of a line are numbered pallet by
     * pallet in the order of the pallet list, then the packed boxes that are on no pallet,
     * then the boxes still in packing.
     */
    public static func unitAssignments(_ project: PyDict) throws -> PyList {
        let out = PyList()
        let next = JMap<String, Int>()
        for line in try Py.maps(project.get("lines")) {
            next.put(try Py.s(line.get("id")), 1)
        }
        let byId = try linesById(project)
        for p in try Py.maps(project.get("pallets")) {
            for c in try Py.maps(p.get("contents")) {
                let found: PyDict? = got(byId, c.get("line_id"))
                if found == nil {
                    throw IllegalStateException("Pallet " + jStr(p.get("label")) + " holds freight that is not in the freight list.")
                }
                let line = found!
                let id: String = try Py.s(line.get("id"))
                var k: Int = 0
                while try k < held(c) {
                    let row = PyDict()
                    row.put("unit_id", id + "#" + String(next.get(id)!))
                    row.put("line_id", id)
                    row.put("sku", line.get("sku"))
                    row.put("order_number", line.get("order_number"))
                    row.put("pallet", p.get("label"))
                    row.put("packing_status", "packed")
                    out.add(row)
                    next.put(id, next.get(id)! + 1)
                    k += 1
                }
            }
        }
        for line in try Py.maps(project.get("lines")) {
            let id: String = try Py.s(line.get("id"))
            let q: Int = try quantity(line)
            let packed: Int = try packedOf(line)
            while next.get(id)! <= q {
                let n: Int = next.get(id)!
                let row = PyDict()
                row.put("unit_id", id + "#" + String(n))
                row.put("line_id", id)
                row.put("sku", line.get("sku"))
                row.put("order_number", line.get("order_number"))
                row.put("pallet", "")
                row.put("packing_status", n <= packed ? "packed" : "in_packing")
                out.add(row)
                next.put(id, n + 1)
            }
        }
        return out
    }

    // ------------------------------------------------------------------------------ actions
    public static func nextLabel(_ project: PyDict) throws -> String {
        return try nextLabel(project, "PLT")
    }

    public static func nextLabel(_ project: PyDict, _ prefix: String) throws -> String {
        let taken = JSet<String>()
        for p in try Py.maps(project.get("pallets")) {
            taken.add(try keyOf(p.get("label")))
        }
        var n: Any = 1
        // PORT: Java compiles the pattern with CASE_INSENSITIVE | UNICODE_CASE | UNICODE_CHARACTER_CLASS.
        // Foundation's patterns compare letters of every script without regard to case and read
        // `\d` as a digit of any script, so the one flag there is says the same.
        let numbered = JPattern.compile(quote(prefix) + "-(\\d+)", JPattern.CASE_INSENSITIVE)
        for p in try Py.maps(project.get("pallets")) {
            let m = numbered.matcher(try Py.s(p.get("label")))
            if m.matches() {
                // PORT: `new BigInteger(m.group(1))`: the digits (of any script) as a whole number.
                let after: Any = try Values.add(Values.toInt(m.group(1)), 1)
                n = try Values.gt(after, n) ? after : n
            }
        }
        while try taken.contains(keyOf(numberedLabel(prefix, n))) {
            n = try Values.add(n, 1)
        }
        return numberedLabel(prefix, n)
    }

    // PORT: helper. Java's `Pattern.quote`: the text as a pattern that stands for itself.
    private static func quote(_ s: String) -> String {
        if s.jIndexOf("\\E") < 0 {
            return "\\Q" + s + "\\E"
        }
        return "\\Q" + s.jReplace("\\E", "\\E\\\\E\\Q") + "\\E"
    }

    private static func numberedLabel(_ prefix: String, _ n: Any) -> String {
        let digits: String = jStr(n)
        return prefix + "-" + "0".jRepeat(Swift.max(0, 3 - digits.jLength())) + digits
    }

    public static func newPallet(_ project: PyDict) throws -> PyDict {
        return try newPallet(project, nil, nil)
    }

    public static func newPallet(_ project: PyDict, _ label: Any?) throws -> PyDict {
        return try newPallet(project, label, nil)
    }

    /**
     * Adds a pallet record. `fields` are the pallet's other values; `prefix` among
     * them is not one of them but the start of the label that is made up when none is given.
     */
    @discardableResult
    public static func newPallet(_ project: PyDict, _ labelGiven: Any?, _ fieldsGiven: PyDict?) throws -> PyDict {
        let fields: PyDict = fieldsGiven == nil ? PyDict() : PyDict(fieldsGiven!)
        var prefix: Any? = "PLT"
        if fields.containsKey("prefix") {
            prefix = fields.remove("prefix")
        }
        var label: String = try cleanLabel(labelGiven)
        if label.isEmpty {
            label = try nextLabel(project, Py.s(prefix))
        }
        // PORT: the pallets are read through `Py.maps`; the new one is added to the project's own
        // list at the end, as in Java, where both are the same list.
        let pallets = try Py.maps(project.get("pallets"))
        for p in pallets {
            if try keyOf(p.get("label")) == keyOf(label) {
                throw WarehouseError("Pallet label " + label + " already exists. Every physical pallet needs its own label.")
            }
        }
        let code: String = try Values.strip(text(fields.get("barcode")))
        if !code.isEmpty {
            for p in pallets {
                if try keyOf(code) == keyOf(p.get("barcode")) || keyOf(code) == keyOf(p.get("label")) {
                    throw WarehouseError("Barcode " + code + " already belongs to another pallet.")
                }
            }
        }
        if pallets.size() >= MAX_PALLETS {
            throw WarehouseError("A project holds up to " + Py.grouped(MAX_PALLETS) + " pallets.")
        }
        let raw = Py.dict("label", label, "created_at", now())
        raw.putAll(fields)
        let pallet = try normalizePallet(raw)
        try listIn(project, "pallets").add(pallet)
        return pallet
    }

    static func event(_ project: PyDict, _ kind: String, _ text: String) throws {
        try event(project, kind, text, nil)
    }

    /** Adds a line to the log of what happened to pallets and plans; the log keeps its newest entries. */
    static func event(_ project: PyDict, _ kind: String, _ text: String, _ more: PyDict?) throws {
        let load = try Py.map(project.get("load"))
        let events = try PyList(Py.list(load.get("events")))
        let entry = Py.dict("at", now(), "kind", kind, "text", text)
        if more != nil {
            entry.putAll(more!)
        }
        events.add(entry)
        load.put("events", last(events, MAX_EVENTS))
    }

    static func mustBeFree(_ pallet: PyDict, _ what: String) throws {
        if Py.truthy(pallet.get("loaded")) {
            var m: String = "Pallet " + jStr(pallet.get("label")) + " is recorded as loaded on the trailer. Confirm that it was "
            m += "unloaded before " + what + "."
            throw WarehouseError(m)
        }
    }

    static func put(_ project: PyDict, _ pallet: PyDict, _ lineId: String, _ count: Int) throws {
        let contents = try listIn(pallet, "contents")
        var found = false
        for c in try Py.maps(contents) {
            if (c.get("line_id") as? String) == lineId {
                c.put("count", try held(c) &+ count)
                found = true
                break
            }
        }
        if !found {
            contents.add(Py.dict("line_id", lineId, "count", count))
        }
        pallet.put("contents", try holding(contents))
        if Py.truthy(pallet.get("contents")) && (pallet.get("state") as? String) == "empty" {
            pallet.put("state", "active")
        }
    }

    private static func holding(_ contents: PyList) throws -> PyList {
        let kept = PyList()
        for c in try Py.maps(contents) {
            if try held(c) > 0 {
                kept.add(c)
            }
        }
        return kept
    }

    static func take(_ pallet: PyDict, _ lineId: String, _ count: Int, _ name: String) throws {
        let contents = try listIn(pallet, "contents")
        var have: Int = 0
        for c in try Py.maps(contents) {
            if (c.get("line_id") as? String) == lineId {
                have = try held(c)
                break
            }
        }
        if count > have {
            var m: String = "Pallet " + jStr(pallet.get("label")) + " holds " + String(have)
            m += " of " + name + ", not " + String(count) + "."
            throw WarehouseError(m)
        }
        for c in try Py.maps(contents) {
            if (c.get("line_id") as? String) == lineId {
                c.put("count", try held(c) &- count)
            }
        }
        pallet.put("contents", try holding(contents))
    }

    static func count(_ value: Any?) throws -> Int {
        return try count(value, "The number of boxes")
    }

    /** A count typed or sent by the interface: a whole number, 1 or more, written as one. */
    static func count(_ value: Any?, _ what: String) throws -> Int {
        let n: Any
        do {
            n = try Values.toInt(value)
        } catch is Values.Refused {
            throw WarehouseError(what + " must be a whole number.")
        }
        var asWritten: Bool
        if let s = jValue(value) as? String {
            asWritten = try Values.strip(s) == jStr(n)
        } else {
            asWritten = try Values.eq(n, value)
        }
        if try Values.lt(big(n), 1) || !asWritten {
            throw WarehouseError(what + " must be a whole number, 1 or more.")
        }
        return try clamp(n)
    }

    static func line(_ project: PyDict, _ lineId: Any?) throws -> PyDict {
        let line: PyDict? = try linesById(project).get(Values.str(lineId))
        if line == nil {
            throw WarehouseError("That freight record is not in the freight list.")
        }
        return line!
    }

    private static func texts(_ values: Any?) throws -> JSet<String> {
        let out = JSet<String>()
        for v in try each(values) {
            out.add(try Values.str(v))
        }
        return out
    }

    /** Packed quantity of freight lines: `qty` (a number), or `status` packed / in_packing. */
    public static func aSetPacked(_ project: PyDict, _ a: PyDict) throws -> String {
        let ids: JSet<String> = try texts(a.get("line_ids"))
        let on = try onPallets(project)
        var changed: Int = 0
        var held: Int = 0
        for line in try Py.maps(project.get("lines")) {
            let id: String = try Py.s(line.get("id"))
            if !ids.contains(id) {
                continue
            }
            let q: Int = try quantity(line)
            var want: Int
            if (a.get("status") as? String) == "packed" {
                want = q
            } else if (a.get("status") as? String) == "in_packing" {
                want = on.getOrDefault(id, 0)          // what stands on a pallet stays packed
                held += want != 0 ? 1 : 0
            } else {
                let asked: Any
                do {
                    asked = try big(Values.toInt(a.get("qty")))
                } catch is Values.Refused {
                    throw WarehouseError("The packed quantity must be a whole number.")
                }
                if try Values.lt(asked, 0) || Values.gt(asked, q) {
                    throw WarehouseError((try nameOf(line)) + ": the packed quantity must be between 0 and " + String(q) + ".")
                }
                want = try Py.i(asked)
                if want < on.getOrDefault(id, 0) {
                    var m: String = (try nameOf(line)) + ": " + jStr(on.get(id)) + " boxes are on pallets, so at "
                    m += "least that many are packed. Take boxes off the pallets first."
                    throw WarehouseError(m)
                }
            }
            if try !Values.eq(want, line.get("qty_packed")) {
                line.put("qty_packed", want)
                changed += 1
            }
        }
        let note: String = held != 0 ? " " + String(held) + " record(s) keep the boxes that are on pallets as packed." : ""
        return String(changed) + " freight record" + (changed != 1 ? "s" : "") + " updated." + note
    }

    public static func aOrderStatus(_ project: PyDict, _ a: PyDict) throws -> String {
        let orders: JSet<String> = try texts(a.get("orders"))
        let ids = PyList()
        for line in try Py.maps(project.get("lines")) {
            if has(orders, line.get("order_number")) {
                ids.add(line.get("id"))
            }
        }
        if ids.isEmpty() {
            throw WarehouseError("Choose at least one order.")
        }
        if !oneOf(PACKING, a.get("status")) {
            throw WarehouseError("The packing status is Packed or In Packing.")
        }
        return try aSetPacked(project, Py.dict("line_ids", ids, "status", a.get("status")))
    }

    public static func aPalletCreate(_ project: PyDict, _ a: PyDict) throws -> String {
        let barcode: Any? = Py.truthy(a.get("barcode")) ? a.get("barcode") : ""
        let source: String = Py.truthy(a.get("label")) ? "manual" : "generated"
        let note: Any? = Py.truthy(a.get("note")) ? a.get("note") : ""
        let pallet = try newPallet(project, a.get("label"), Py.dict(
                "barcode", barcode,
                "source", source,
                "note", note))
        return "Pallet " + jStr(pallet.get("label")) + " created."
    }

    /** The label of the pallet a loaded pallet stands on, as a key; empty for the floor and for pallets not loaded. */
    private static func standsOn(_ pallet: PyDict) throws -> String {
        let loaded: Any? = pallet.get("loaded")
        let on: Any? = try Py.truthy(loaded) ? Py.map(loaded).get("on") : nil
        return try keyOf(on)
    }

    public static func aPalletUpdate(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        let patch = try PyDict(mapOrEmpty(a.get("patch")))
        let pallets = try Py.maps(project.get("pallets"))
        if patch.containsKey("label") {
            let name: String = try cleanLabel(patch.remove("label"))
            if name.isEmpty {
                throw WarehouseError("A pallet needs a label.")
            }
            let own: String = try keyOf(pallet.get("label"))
            if try keyOf(name) != own {
                for p in pallets {
                    if try keyOf(p.get("label")) == keyOf(name) {
                        throw WarehouseError("Pallet label " + name + " already exists. Every physical pallet needs its own label.")
                    }
                }
            }
            var carries = false
            for p in pallets {
                carries = try carries || standsOn(p) == own
            }
            if Py.truthy(pallet.get("loaded")) || carries {
                try mustBeFree(pallet, "renaming it")
            }
            let old: Any? = pallet.get("label")
            pallet.put("label", name)
            for p in pallets {
                let origin = PyList()
                for o in try Py.list(p.get("origin")) {
                    let same: Bool = try keyOf(o) == keyOf(old)
                    let member: Any? = same ? name : o
                    origin.add(member)
                }
                p.put("origin", origin)
            }
        }
        if patch.containsKey("barcode") {
            let code: String = try Values.strip(text(patch.get("barcode")))
            if !code.isEmpty {
                for p in pallets {
                    if try p !== pallet && (keyOf(code) == keyOf(p.get("barcode")) || keyOf(code) == keyOf(p.get("label"))) {
                        throw WarehouseError("Barcode " + code + " already belongs to another pallet.")
                    }
                }
            }
        }
        if (patch.get("packing_status") as? String) == "packed" && !Py.truthy(pallet.get("contents")) {
            throw WarehouseError("Pallet " + jStr(pallet.get("label")) + " is empty: there is nothing to mark as packed.")
        }
        if patch.containsKey("packing_status") && !oneOf(PACKING, patch.get("packing_status")) {
            throw WarehouseError("The packing status is Packed or In Packing.")
        }
        if (patch.get("packing_status") as? String) == "in_packing" {
            try mustBeFree(pallet, "reopening it")
        }
        let allowed: JList<String> = JList<String>.of("barcode", "packing_status", "base", "measured", "stackable", "may_top",
                "max_top_load_kg", "destination", "note")
        let merged = PyDict(pallet)
        for e in patch.entrySet() {
            if allowed.contains(e.key) {
                merged.put(e.key, e.value)
            }
        }
        pallet.putAll(try normalizePallet(merged))
        return "Pallet " + jStr(pallet.get("label")) + " updated."
    }

    public static func aPalletStatus(_ project: PyDict, _ a: PyDict) throws -> String {
        let status: Any? = a.get("status")
        if !oneOf(PACKING, status) {
            throw WarehouseError("The packing status is Packed or In Packing.")
        }
        var done: Int = 0
        let skipped = JList<String>()
        for label in try each(a.get("labels")) {
            let pallet = try find(project, label)
            if (status as? String) == "packed" && !Py.truthy(pallet.get("contents")) {
                skipped.add(jStr(pallet.get("label")) + " (empty)")
            } else if (status as? String) == "in_packing" && Py.truthy(pallet.get("loaded")) {
                skipped.add(jStr(pallet.get("label")) + " (loaded)")
            } else {
                done += jEquals(status, pallet.get("packing_status")) ? 0 : 1
                pallet.put("packing_status", status)
            }
        }
        var m: String = String(done) + " pallet" + (done != 1 ? "s" : "") + " marked " + jStr(got(PACKING_LABELS, status)) + "."
        m += !skipped.isEmpty() ? " Left as they were: " + jJoin(", ", skipped) + "." : ""
        return m
    }

    /**
     * Put boxes on a pallet. A box on a pallet is a packed box, so the packed quantity of
     * its line rises when it has to. No box is put on two pallets.
     */
    public static func aPalletAssign(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        try mustBeFree(pallet, "adding boxes to it")
        let line = try Warehouse.line(project, a.get("line_id"))
        let n: Int = try count(a.get("count"))
        let id: String = try Py.s(line.get("id"))
        let free: Int = try quantity(line) &- onPallets(project).getOrDefault(id, 0)
        if n > free {
            var m: String = "Only " + String(free) + " box" + (free != 1 ? "es" : "") + " of " + (try nameOf(line)) + " "
            m += (free != 1 ? "are" : "is") + " not on a pallet yet. A box cannot be on two pallets."
            throw WarehouseError(m)
        }
        try put(project, pallet, id, n)
        let on: Int = try jNeed(onPallets(project).get(id))
        if try Values.gt(on, line.get("qty_packed")) {
            line.put("qty_packed", on)
        }
        return String(n) + " \u{00d7} " + (try skuOrName(line)) + " added to " + jStr(pallet.get("label")) + "."
    }

    public static func aPalletUnassign(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        try mustBeFree(pallet, "taking boxes off it")
        let line = try Warehouse.line(project, a.get("line_id"))
        let n: Int = try count(a.get("count"))
        try take(pallet, Py.s(line.get("id")), n, nameOf(line))
        var m: String = String(n) + " \u{00d7} " + (try skuOrName(line)) + " taken off " + jStr(pallet.get("label"))
        m += ". They stay packed, on no pallet."
        return m
    }

    public static func aPalletTransfer(_ project: PyDict, _ a: PyDict) throws -> String {
        let src = try find(project, a.get("from"))
        let dst = try find(project, a.get("to"))
        if src === dst {
            throw WarehouseError("Choose two different pallets.")
        }
        try mustBeFree(src, "taking boxes off it")
        try mustBeFree(dst, "adding boxes to it")
        let line = try Warehouse.line(project, a.get("line_id"))
        let n: Int = try count(a.get("count"))
        try take(src, Py.s(line.get("id")), n, nameOf(line))
        try put(project, dst, Py.s(line.get("id")), n)
        let origin = try listIn(dst, "origin")
        if !origin.contains(src.get("label")) {
            origin.add(src.get("label"))
        }
        var m: String = String(n) + " \u{00d7} " + (try skuOrName(line)) + " moved from " + jStr(src.get("label"))
        m += " to " + jStr(dst.get("label")) + "."
        return m
    }

    public static func aPalletDelete(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        try mustBeFree(pallet, "removing it")
        let pallets = try Py.maps(project.get("pallets"))
        for p in pallets {
            if try standsOn(p) == keyOf(pallet.get("label")) {
                throw WarehouseError("Another pallet is recorded as loaded on top of " + jStr(pallet.get("label")) + ".")
            }
        }
        var n: Int = 0
        for c in try Py.maps(pallet.get("contents")) {
            n = try n &+ held(c)
        }
        let kept = PyList()
        for p in pallets {
            if p !== pallet {
                kept.add(p)
            }
        }
        project.put("pallets", kept)
        var m: String = "Pallet " + jStr(pallet.get("label")) + " removed."
        m += n != 0 ? " Its " + String(n) + " box" + (n != 1 ? "es stay" : " stays") + " packed, on no pallet." : ""
        return m
    }

    public static func aPalletException(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        if Py.truthy(a.get("clear")) {
            pallet.put("exception", nil)
            return "The exception on " + jStr(pallet.get("label")) + " was cleared."
        }
        let reason: String = try isKey(EXCEPTIONS, a.get("reason")) ? Py.s(a.get("reason")) : "other"
        let note: String = try Labels.first(text(a.get("note")), 500)
        pallet.put("exception", Py.dict("reason", reason, "note", note, "at", now()))
        var m: String = "Pallet " + jStr(pallet.get("label")) + " is marked as an exception: "
        m += try jNeed(EXCEPTIONS.get(reason)).jToLowerCase() + "."
        return m
    }

    /** Someone confirms that a loaded pallet was taken off the trailer again. */
    public static func aPalletUnload(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        if !Py.truthy(pallet.get("loaded")) {
            throw WarehouseError("Pallet " + jStr(pallet.get("label")) + " is not recorded as loaded.")
        }
        for p in try Py.maps(project.get("pallets")) {
            if try Py.truthy(p.get("loaded")) && keyOf(need(Py.map(p.get("loaded")), "on")) == keyOf(pallet.get("label")) {
                var m: String = jStr(p.get("label")) + " is recorded as standing on " + jStr(pallet.get("label"))
                m += ". Record its unloading first."
                throw WarehouseError(m)
            }
        }
        pallet.put("loaded", nil)
        try event(project, "unloaded", jStr(pallet.get("label")) + " was confirmed as unloaded from the trailer.",
                Py.dict("label", pallet.get("label")))
        return "Pallet " + jStr(pallet.get("label")) + " is recorded as unloaded and available again."
    }

    /** The user confirms the pallet was physically rebuilt as proposed, or discards the proposal. */
    public static func aArrangement(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        let prop: Any? = pallet.get("proposal")
        if !Py.truthy(prop) {
            throw WarehouseError("There is no proposed arrangement for " + jStr(pallet.get("label")) + ".")
        }
        if (a.get("decision") as? String) == "reject" {
            pallet.put("proposal", nil)
            return "The proposed arrangement of " + jStr(pallet.get("label")) + " was discarded. Nothing was changed."
        }
        let key: String = try contentsKey(project, pallet)
        if key != (try Py.map(prop).get("key") as? String) {
            var m: String = "The contents of " + jStr(pallet.get("label")) + " changed after the arrangement was proposed. "
            m += "Optimize the pallet again."
            throw WarehouseError(m)
        }
        try mustBeFree(pallet, "rearranging it")
        let arrangement = try PyDict(Py.map(prop))
        arrangement.put("at", now())
        pallet.put("arrangement", arrangement)
        pallet.put("proposal", nil)
        pallet.put("measured", nil)           // measurements taken before the rebuild no longer describe it
        return "Pallet " + jStr(pallet.get("label")) + " is recorded as rebuilt in the proposed arrangement."
    }

    /** The stack was taken apart: the pallet named (upper or lower) stands by itself again. */
    public static func aPalletUnstack(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try find(project, a.get("label"))
        var upper: PyDict? = nil
        if Py.truthy(pallet.get("stacked_on")) {
            upper = pallet
        } else {
            for p in try Py.maps(project.get("pallets")) {
                if try Py.truthy(p.get("stacked_on")) && keyOf(p.get("stacked_on")) == keyOf(pallet.get("label")) {
                    upper = p
                    break
                }
            }
        }
        if upper == nil {
            throw WarehouseError(jStr(pallet.get("label")) + " is not part of a stack.")
        }
        let top = upper!
        if Py.truthy(top.get("loaded")) {
            throw WarehouseError(jStr(top.get("label")) + " is recorded as loaded. Record its unloading first.")
        }
        let lower: Any? = top.get("stacked_on")
        top.put("stacked_on", nil)
        try event(project, "unstacked", jStr(top.get("label")) + " was taken off " + Values.str(lower) + ".",
                Py.dict("labels", Py.listOf(top.get("label"), lower)))
        return jStr(top.get("label")) + " no longer stands on " + (try Values.str(lower)) + "."
    }

    public static func aSimulate(_ project: PyDict, _ a: PyDict) throws -> String {
        return try aSimulate(project, a, nil)
    }

    /**
     * Simulated picking, for trying the planner out: boxes that are on no pallet are picked in a
     * random order (fixed by `seed`) onto new pallets marked as simulated. Recorded pallets and
     * their contents are never touched, and `aSimulateClear` takes all of it back.
     *
     * `fits` says whether boxes can be built on one pallet of the project's type. With
     * it a box joins a pallet only when the pallet can still be built, and a box that fits on no
     * pallet by itself stays off pallets, as loose freight. Without it pallets are filled by
     * volume alone.
     */
    public static func aSimulate(_ project: PyDict, _ a: PyDict, _ fits: Fits?) throws -> String {
        let seed: Any
        do {
            let given: Any? = a.get("seed")
            let asked: Any? = (given == nil || (given as? String) == "") ? 1 : given
            seed = try Values.toInt(asked)
        } catch is Values.Refused {
            throw WarehouseError("The random seed must be a whole number.")
        }
        let rng = PyRandom(try longValueExact(big(seed)))
        let on = try onPallets(project)
        let s = try Py.map(project.get("pallet_settings"))
        let length: Double = try Py.f(s.get("length_cm"))
        let width: Double = try Py.f(s.get("width_cm"))
        let high: Double = try Py.f(s.get("max_height_cm"))
        let deck: Double = try Py.f(s.get("deck_height_cm"))
        let room: Double = length * width * (high - deck) / 1e6
        var share: Double
        do {
            let asked: Any? = Py.truthy(a.get("fill")) ? a.get("fill") : 0.6
            share = try Values.toFloat(asked)
        } catch is Values.Refused {
            throw IllegalArgumentException("The fill share is not a number: " + (try Values.repr(a.get("fill"))) + ".")
        }
        let fill: Double = larger(0.2, smaller(0.9, share)) * room
        let pool = JMap<String, JList<String>>()
        let byId = try linesById(project)
        for line in try Py.maps(project.get("lines")) {
            let id: String = try Py.s(line.get("id"))
            let free: Int = try quantity(line) &- on.getOrDefault(id, 0)
            if try free > 0 && Planner.plannable(line) {
                let group: String = try Py.truthy(s.get("allow_mixed_destinations")) ? "" : Py.s(line.get("destination"))
                let ids: JList<String> = pool.computeIfAbsent(group) { _ in JList<String>() }
                var k: Int = 0
                while k < free {
                    ids.add(id)
                    k += 1
                }
            }
        }
        if pool.isEmpty() {
            throw WarehouseError("Every box is on a pallet already: there is nothing to simulate.")
        }
        let alone = JMap<String, Bool>()
        var made: Int = 0
        var boxes: Int = 0
        let loose = JMap<String, Int>()
        let groups = JList<String>(pool.keySet())
        groups.sort { x, y in Json.compareCodePoints(x, y) }
        for group in groups {
            let ids: JList<String> = pool.get(group)!
            try rng.shuffle(ids)
            var current: PyDict? = nil
            var volume: Double = 0.0
            var raised = PyDict()
            var held = JMap<String, Int>()
            for lineId in ids {
                let line: PyDict = try jNeed(byId.get(lineId))
                if fits != nil {
                    if !alone.containsKey(lineId) {
                        let single = JMap<String, Int>()
                        single.put(lineId, 1)
                        alone.put(lineId, try fits!(single))
                    }
                    if !alone.get(lineId)! {
                        loose.merge(lineId, 1) { x, y in x + y }
                        continue
                    }
                }
                let l: Double = try Py.f(line.get("length_cm"))
                let w: Double = try Py.f(line.get("width_cm"))
                let h: Double = try Py.f(line.get("height_cm"))
                let v: Double = l * w * h / 1e6
                var joined = JMap<String, Int>(held)
                joined.put(lineId, held.getOrDefault(lineId, 0) + 1)
                var fresh: Bool = current == nil || volume + v > fill
                if !fresh {
                    fresh = try fits != nil && !fits!(joined)
                }
                if fresh {
                    let fields = PyDict()
                    fields.put("prefix", "SIM")
                    fields.put("source", "simulated")
                    fields.put("simulated", true)
                    fields.put("packing_status", "packed")
                    fields.put("note", "Simulated picking, random seed " + jStr(seed) + ". Not a real pallet.")
                    current = try newPallet(project, nil, fields)
                    raised = PyDict()
                    current!.put("sim_raised", raised)
                    volume = 0.0
                    made += 1
                    joined = JMap<String, Int>()
                    joined.put(lineId, 1)
                }
                held = joined
                try put(project, current!, lineId, 1)
                volume += v
                boxes += 1
                if try Values.gt(onPallets(project).get(lineId), line.get("qty_packed")) {
                    line.put("qty_packed", try Values.add(line.get("qty_packed"), 1))
                    raised.put(lineId, try Py.i(raised.get(lineId), 0) + 1)
                }
            }
        }
        var text: String = "Simulated picking (seed " + jStr(seed) + "): " + String(boxes) + " boxes on "
        text += String(made) + " simulated pallets."
        if !loose.isEmpty() {
            var n: Int = 0
            for k in loose.values() {
                n += k
            }
            text += " " + String(n) + " box" + (n != 1 ? "es" : "") + " of " + String(loose.size())
            text += " SKU" + (loose.size() != 1 ? "s" : "")
            text += " fit on no pallet of this type and were left off pallets, as loose freight."
        }
        return text
    }

    public static func aSimulateClear(_ project: PyDict, _ a: PyDict) throws -> String {
        let gone = PyList()
        let kept = PyList()
        for p in try Py.maps(project.get("pallets")) {
            if Py.truthy(p.get("simulated")) {
                gone.add(p)
            } else {
                kept.add(p)
            }
        }
        for p in try Py.maps(gone) {
            if Py.truthy(p.get("loaded")) {
                throw WarehouseError("A simulated pallet is recorded as loaded. Record its unloading first.")
            }
        }
        let byId = try linesById(project)
        for p in try Py.maps(gone) {
            if !Py.truthy(p.get("sim_raised")) {
                continue
            }
            for e in try Py.map(p.get("sim_raised")).entrySet() {
                let line: PyDict? = byId.get(e.key)
                if line != nil {
                    let left: Any = try Values.sub(line!.get("qty_packed"), Values.toInt(e.value))
                    let stays: Any = try Values.gt(left, 0) ? left : 0
                    line!.put("qty_packed", stays)
                }
            }
        }
        project.put("pallets", kept)
        let on = try onPallets(project)
        for line in try Py.maps(project.get("lines")) {
            let n: Int = got(on, line.get("id")) ?? 0
            if try Values.gt(n, line.get("qty_packed")) {
                line.put("qty_packed", n)
            }
        }
        return String(gone.size()) + " simulated pallet" + (gone.size() != 1 ? "s" : "") + " removed."
    }

    public static func aSettings(_ project: PyDict, _ a: PyDict) throws -> String {
        let merged = try PyDict(Py.map(project.get("pallet_settings")))
        merged.putAll(try mapOrEmpty(a.get("patch")))
        project.put("pallet_settings", try normalizeSettings(merged))
        return "Pallet settings updated."
    }

    public static func aLoadMode(_ project: PyDict, _ a: PyDict) throws -> String {
        let load = try Py.map(project.get("load"))
        if (a.get("mode") as? String) == "by_truck" || (a.get("mode") as? String) == "by_packed" {
            load.put("mode", a.get("mode"))
        }
        if a.containsKey("reserve") {
            load.put("reserve", Py.truthy(a.get("reserve")))
        }
        return "Planning mode updated."
    }

    /** The changes this class knows, by the `type` of the request. */
    public static let ACTIONS: JMap<String, Action> = actions()

    private static func actions() -> JMap<String, Action> {
        let m = JMap<String, Action>()
        m.put("set_packed", { p, a in try Warehouse.aSetPacked(p, a) })
        m.put("order_status", { p, a in try Warehouse.aOrderStatus(p, a) })
        m.put("pallet_create", { p, a in try Warehouse.aPalletCreate(p, a) })
        m.put("pallet_update", { p, a in try Warehouse.aPalletUpdate(p, a) })
        m.put("pallet_status", { p, a in try Warehouse.aPalletStatus(p, a) })
        m.put("pallet_assign", { p, a in try Warehouse.aPalletAssign(p, a) })
        m.put("pallet_unassign", { p, a in try Warehouse.aPalletUnassign(p, a) })
        m.put("pallet_transfer", { p, a in try Warehouse.aPalletTransfer(p, a) })
        m.put("pallet_unstack", { p, a in try Warehouse.aPalletUnstack(p, a) })
        m.put("pallet_delete", { p, a in try Warehouse.aPalletDelete(p, a) })
        m.put("pallet_exception", { p, a in try Warehouse.aPalletException(p, a) })
        m.put("pallet_unload", { p, a in try Warehouse.aPalletUnload(p, a) })
        m.put("arrangement", { p, a in try Warehouse.aArrangement(p, a) })
        m.put("simulate", { p, a in try Warehouse.aSimulate(p, a) })
        m.put("simulate_clear", { p, a in try Warehouse.aSimulateClear(p, a) })
        m.put("settings", { p, a in try Warehouse.aSettings(p, a) })
        m.put("load_mode", { p, a in try Warehouse.aLoadMode(p, a) })
        return m
    }

    /** The project as an action sees it: a private, normalized copy of what the interface sent. */
    public static func prepare(_ raw: PyDict?) throws -> PyDict {
        let project = try Py.copyMap(mapOrEmpty(raw))
        let lines = PyList()
        for line in try each(project.get("lines")) {
            if isMap(line) {
                lines.add(try Planner.normalizeLine(Py.map(line)))
            }
        }
        project.put("lines", lines)
        let trucks = PyList()
        for t in try each(project.get("trucks")) {
            if isMap(t) {
                trucks.add(try Planner.normalizeTruck(Py.map(t)))
            }
        }
        project.put("trucks", trucks)
        let settings: PyDict = try isMap(project.get("settings")) ? Py.map(project.get("settings")) : PyDict()
        project.put("settings", try Planner.normalizeSettings(settings))
        try normalize(project)
        return project
    }

    public static func apply(_ raw: PyDict?, _ action: PyDict?) throws -> Result {
        return try apply(raw, action, nil)
    }

    /**
     * Carry out one action on a copy of the project. Returns the changed project and a
     * sentence for the user. Throws `WarehouseError` (and changes nothing) when it cannot.
     * `extra` holds the actions of other parts of the application, by type; they come
     * before the ones of `ACTIONS` with the same type.
     */
    public static func apply(_ raw: PyDict?, _ action: PyDict?, _ extra: JMap<String, Action>?) throws -> Result {
        let type: Any? = try mapOrEmpty(action).get("type")
        let name: String = try Values.str(type)
        let handler: Action? = (extra != nil && extra!.containsKey(name)) ? extra!.get(name) : ACTIONS.get(name)
        if handler == nil {
            throw WarehouseError("That action is not known.")
        }
        let project = try prepare(raw)
        let before: Int = try boxCount(project)
        let message: String = try handler!(project, action!)
        let problems = try account(project)
        if !problems.isEmpty() {         // an action that breaks the bookkeeping is a fault here: refuse it
            throw WarehouseError("That change was not made because it would break the freight count: " + problems.get(0))
        }
        if try boxCount(project) != before {
            throw WarehouseError("That change was not made because it would change the number of boxes.")
        }
        return Result(project, message)
    }

    private static func boxCount(_ project: PyDict) throws -> Int {
        var n: Int = 0
        for line in try Py.maps(project.get("lines")) {
            n = try n &+ quantity(line)
        }
        return n
    }

    // ------------------------------------------------------------------------------- imports
    private static func matchKey(_ line: PyDict) throws -> JList<String> {
        let out = JList<String>()
        out.add(try Labels.casefold(Py.s(line.get("order_number"))))
        out.add(try Labels.casefold(text(line.get("order_line"))))
        out.add(try Labels.casefold(Py.s(line.get("sku"))))
        out.add(try Labels.casefold(Py.s(line.get("destination"))))
        return out
    }

    // PORT: the key of the map of the lines that are there already: in Java the `List<String>`
    // of `matchKey` itself, which is equal when its texts are. A `JList` is no key of a map, so
    // it is wrapped in this.
    private final class MatchKey: Hashable {
        let parts: JList<String>

        init(_ parts: JList<String>) {
            self.parts = parts
        }

        static func == (x: MatchKey, y: MatchKey) -> Bool {
            return x.parts.a == y.parts.a
        }

        func hash(into hasher: inout Hasher) {
            hasher.combine(parts.a)
        }
    }

    /**
     * Bring an imported file into the project.
     *
     * `replace`: the file is the whole manifest. Freight, pallets, consolidations and the
     * pallet loading plan are replaced (refused while a pallet is recorded as loaded).
     * `update`: the file is newer news about the same manifest. A row that matches a freight
     * record (same order, order line, SKU and destination) updates it and keeps its identity;
     * other rows are added. A pallet named in the file gets the file's boxes for the records
     * the file lists; boxes of other records stay on it. Loaded pallets are not changed.
     * Nothing is assigned twice: an update that would put more boxes on pallets than a
     * record has is refused as a whole.
     */
    public static func mergeImport(_ raw: PyDict?, _ lines: PyList, _ pallets: PyList,
            _ mode: String) throws -> Result {
        let project = try prepare(raw)
        let newLines = PyList()
        for line in try Py.maps(lines) {
            newLines.add(try Planner.normalizeLine(line))
        }
        if mode != "update" || !Py.truthy(project.get("lines")) {
            for p in try Py.maps(project.get("pallets")) {
                if Py.truthy(p.get("loaded")) {
                    throw WarehouseError("Pallets of this project are recorded as loaded. Import the file as an update, or "
                            + "record the unloading first.")
                }
            }
            project.put("lines", PyList(newLines))
            project.put("pallets", PyList())
            project.put("consolidations", PyList())
            let was = try Py.map(project.get("load"))
            let load = try Py.copyMap(LOAD_DEFAULTS)
            load.put("mode", was.get("mode"))
            load.put("reserve", was.get("reserve"))
            project.put("load", load)
            for p in try Py.maps(pallets) {
                let label: Any? = try need(p, "label")
                let barcode: Any? = Py.truthy(p.get("barcode")) ? p.get("barcode") : ""
                let packing: Any? = Py.truthy(p.get("packing_status")) ? p.get("packing_status") : "in_packing"
                let contents: Any? = Py.truthy(p.get("contents")) ? p.get("contents") : PyList()
                let fields = PyDict()
                fields.put("barcode", barcode)
                fields.put("source", "imported")
                fields.put("packing_status", packing)
                fields.put("contents", contents)
                try newPallet(project, label, fields)
            }
            try normalize(project)
            let made: Int = try Py.list(project.get("pallets")).size()
            var m: String = String(newLines.size()) + " freight record" + (newLines.size() != 1 ? "s" : "") + " and "
            m += String(made) + " pallet" + (made != 1 ? "s" : "") + " imported."
            return Result(project, m)
        }
        let existing = JMap<MatchKey, PyList>()
        for line in try Py.maps(project.get("lines")) {
            existing.computeIfAbsent(MatchKey(try matchKey(line))) { _ in PyList() }.add(line)
        }
        let ids = JMap<String, String>()        // id in the file -> id in the project
        var updated: Int = 0
        var added: Int = 0
        let touched = JSet<String>()
        for line in try Py.maps(newLines) {
            let fileId: String = try Py.s(line.get("id"))
            let pool: PyList? = existing.get(MatchKey(try matchKey(line)))
            if pool != nil && !pool!.isEmpty() {
                let old = try Py.map(pool!.removeAt(0))
                ids.put(fileId, try Py.s(old.get("id")))
                for e in line.entrySet() {
                    if e.key != "id" {
                        old.put(e.key, e.value)
                    }
                }
                updated += 1
            } else {
                ids.put(fileId, fileId)
                try listIn(project, "lines").add(line)
                added += 1
            }
            touched.add(try jNeed(ids.get(fileId)))
        }
        let skipped = JList<String>()
        var made: Int = 0
        for p in try Py.maps(pallets) {
            let contents = JMap<String, Int>()
            for item in try each(p.get("contents")) {
                let c = try Py.map(item)
                let fileId: Any? = try need(c, "line_id")
                try isKey(ids, fileId)
                let k: String? = got(ids, fileId)
                if Py.truthy(k) {
                    let n: Int = try wholeOrFail(need(c, "count"))
                    contents.merge(k!, n) { x, y in x &+ y }
                }
            }
            var pallet: PyDict
            let label: Any? = try need(p, "label")
            do {
                pallet = try find(project, label)
            } catch is WarehouseError {
                let barcode: Any? = Py.truthy(p.get("barcode")) ? p.get("barcode") : ""
                pallet = try newPallet(project, label, Py.dict(
                        "barcode", barcode, "source", "imported"))
                made += 1
            }
            if Py.truthy(pallet.get("loaded")) {
                skipped.add(try Py.s(pallet.get("label")))
                continue
            }
            let kept = PyList()
            for c in try Py.maps(pallet.get("contents")) {
                if !has(touched, c.get("line_id")) {
                    kept.add(c)
                }
            }
            for e in contents.entrySet() {
                if e.value > 0 {
                    kept.add(Py.dict("line_id", e.key, "count", e.value))
                }
            }
            pallet.put("contents", kept)
            if !kept.isEmpty() {
                pallet.put("state", "active")
            }
            let packing: Any? = (oneOf(PACKING, p.get("packing_status")) && !kept.isEmpty())
                    ? p.get("packing_status") : "in_packing"
            pallet.put("packing_status", packing)
        }
        let on = try onPallets(project)
        let byId = try linesById(project)
        for e in on.entrySet() {
            let found: PyDict? = byId.get(e.key)
            if found == nil {
                throw IllegalStateException("A pallet holds freight that is not in the freight list.")
            }
            let line = found!
            if try e.value > quantity(line) {
                let shown: Any? = Py.truthy(line.get("sku")) ? line.get("sku") : e.key
                var m: String = "Duplicate freight assignment: after this update " + String(e.value) + " boxes of "
                m += try Values.str(shown)
                m += Py.truthy(line.get("order_number")) ? " (order " + jStr(line.get("order_number")) + ")" : ""
                let exist: Int = try quantity(line)
                m += " would be on pallets, but only " + String(exist) + " exist. A pallet that is not in the file still "
                m += "holds some of them. Nothing was imported: correct the file or the pallets first."
                throw WarehouseError(m)
            }
        }
        for line in try Py.maps(project.get("lines")) {
            let onLine: Int = got(on, line.get("id")) ?? 0
            let q: Int = try quantity(line)
            let packed: Int = try packedOf(line)
            line.put("qty_packed", Swift.max(onLine, Swift.min(q, packed)))
        }
        try normalize(project)
        let problems = try account(project)
        if !problems.isEmpty() {
            throw WarehouseError("Nothing was imported because the freight count would not add up: " + problems.get(0))
        }
        let note: String = !skipped.isEmpty() ? " Loaded pallets were left as they are: " + jJoin(", ", skipped) + "." : ""
        var m: String = "Update imported: " + String(updated) + " freight record" + (updated != 1 ? "s" : "") + " updated, "
        m += String(added) + " added, " + String(made) + " new pallet" + (made != 1 ? "s" : "") + "." + note
        return Result(project, m)
    }

    /** A count in an imported file; a file whose counts are not numbers cannot be worked with. */
    private static func wholeOrFail(_ v: Any?) throws -> Int {
        do {
            return try whole(v)
        } catch is Values.Refused {
            throw IllegalArgumentException("A whole number was expected, not " + (try Values.repr(v)) + ".")
        }
    }
}
