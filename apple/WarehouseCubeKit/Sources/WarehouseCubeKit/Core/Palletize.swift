import Foundation

/**
 * Pallets as small loading spaces: arranging the boxes of one pallet, and consolidating several.
 *
 * All arranging is done by the WarehouseCube engine's own pallet builder
 * (`Pallets`), which plans a pallet with the same heuristics as a trailer and has every
 * result replayed by the engine's independent checker. This class
 *
 * - turns a pallet record and its boxes into the engine's objects and back,
 * - estimates the size of a pallet nobody measured (and says it is an estimate),
 * - proposes a better arrangement of one pallet (`optimizePallet`),
 * - proposes how to consolidate several pallets (`consolidate`): which boxes to move
 *     from which label to which, and
 * - works out what a pallet can carry when another pallet is set on it
 *     (`stackCapacity`).
 *
 * A proposal changes nothing. Pallet contents change only when the user confirms that the
 * transfers were physically done (`aConsolidationConfirm`), and that step re-counts
 * every box before and after.
 *
 * These are heuristics. Nothing here is called optimal, and nothing models stretch wrap,
 * straps or corner boards.
 */
public enum Palletize {

    /** cm: boxes whose tops are this close to the highest point carry a pallet set on top */
    public static let TOP_TOL: Double = 2.5
    /** the engine's planning assumption for moving one box by hand (not a measurement) */
    public static let SECONDS_PER_BOX: Double = 35.0
    /** widest unsupported strip under an upper pallet that rests on spread boxes */
    public static let MAX_BEARER_GAP_CM: Double = 25.0
    /** and the least share of the deck those boxes cover */
    public static let MIN_BEARER_COVERAGE: Double = 0.45

    /**
     * How a result loads into the selected truck: `fit(project, chosen, results)` gives the
     * figures for the project's pallets when the chosen ones are replaced by `results`
     * (`nil`: as they are). May refuse with a `Planner.PlanError`.
     */
    public typealias TrailerFit = (PyDict, PyList, PyList?) throws -> PyDict

    /** The stacking checks: which of the pallets may stand on which, and why the others may not. */
    public typealias StackPairs = (PyDict, PyList) throws -> Stacking

    /**
     * pairs   `{lower, upper, status, reasons}` for every stack of two
     * blocked `{label, reason}` for pallets that found no partner
     */
    public final class Stacking {
        public let pairs: PyList
        public let blocked: PyList

        public init(_ pairs: PyList, _ blocked: PyList) {
            self.pairs = pairs
            self.blocked = blocked
        }
    }

    /** Pallets built from boxes, and what fits on no pallet at all (with the reason). */
    public final class Arranged {
        public let pallets: PyList
        public let left: PyList

        public init(_ pallets: PyList, _ left: PyList) {
            self.pallets = pallets
            self.left = left
        }
    }

    /** What a pallet may carry on top (kg, or nil when that cannot be said) and why. */
    public final class Capacity {
        public let kg: Double?
        public let why: String

        public init(_ kg: Double?, _ why: String) {
            self.kg = kg
            self.why = why
        }
    }

    /** Freight that may share a pallet: the same destination and order, as far as the settings ask for it. */
    public final class Group: Hashable, Comparable {
        public let destination: String
        public let order: String

        public init(_ destination: String, _ order: String) {
            self.destination = destination
            self.order = order
        }

        public func compareTo(_ o: Group) -> Int {
            let c: Int = Json.compareCodePoints(destination, o.destination)
            return c != 0 ? c : Json.compareCodePoints(order, o.order)
        }

        // The equality of a Java record: field by field (it is a key of maps and a member of sets).
        public static func == (x: Group, y: Group) -> Bool {
            return x.destination == y.destination && x.order == y.order
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(destination)
            hasher.combine(order)
        }

        // PORT: Java's `Comparable<Group>`, so that a list of groups sorts in its natural order.
        public static func < (x: Group, y: Group) -> Bool {
            return x.compareTo(y) < 0
        }
    }

    /** The engine's pallet builder, as this class calls it. */
    typealias Builder = (Pallets.Packaging, JList<ItemType>, Bool, PackOptions, Double) throws -> Pallets.Build

    /** Who builds the pallets; tests put a builder with other time limits here. */
    static var builder: Builder = { (p: Pallets.Packaging, items: JList<ItemType>, mixed: Bool, options: PackOptions,
                                     timeLimit: Double) throws -> Pallets.Build in
        return try Pallets.build(p, items, mixed, options, timeLimit)
    }
    /** The clock for run times and deadlines; tests put a fixed one here. */
    static var perf: () throws -> Double = { () throws -> Double in
        return try Py.perfCounter()
    }
    /** Where the ten hexadecimal digits of a new plan's id come from; tests put a counter here. */
    static var ids: () -> String = { () -> String in
        return Palletize.randomHex()
    }

    static func randomHex() -> String {
        return jRandomHex().jSubstring(0, 10)
    }

    // ------------------------------------------------------------------------ small helpers
    private static func d(_ v: Any?) throws -> Double {
        return try Py.f(v)
    }

    private static func num(_ m: PyDict, _ key: String) throws -> Double {
        return try Py.f(m.get(key))
    }

    private static func whole(_ v: Any?) throws -> Int {
        if let big = jValue(v) as? JBigInt {
            // PORT: Java asks `bitLength() < 64`; here: the digits are a number of 64 bits.
            if let n = Int(big.text) {
                return n
            }
            return big.text.hasPrefix("-") ? Int.min : Int.max
        }
        return try Py.i(v)
    }

    /** The larger of two, the first when neither is larger. */
    private static func larger(_ a: Double, _ b: Double) -> Double {
        return b > a ? b : a
    }

    /** The smaller of two, the first when neither is smaller. */
    private static func smaller(_ a: Double, _ b: Double) -> Double {
        return b < a ? b : a
    }

    /** A quotient; dividing by nothing is a fault, not a figure. */
    private static func div(_ a: Double, _ b: Double) throws -> Double {
        if b == 0.0 {
            throw ArithmeticException("float division by zero")
        }
        return a / b
    }

    private static func cmp(_ a: Double, _ b: Double) -> Int {
        return a < b ? -1 : (a > b ? 1 : 0)
    }

    // PORT: helper. Java's `map.get(key)` with a key that is a value of any kind: nil unless the
    // key is a text that is in the map.
    private static func at(_ m: JMap<String, PyDict>, _ key: Any?) -> PyDict? {
        guard let k = jValue(key) as? String else {
            return nil
        }
        return m.get(k)
    }

    // PORT: helper. Java's `Objects.requireNonNull`.
    private static func requireNonNull(_ v: Any?) throws -> Any {
        guard let x = jValue(v) else {
            throw NullPointerException()
        }
        return x
    }

    // PORT: helper. The entries of a `Map<String, ?>` (a document, or a map of whole numbers), in its order.
    private static func entries(_ m: AnyJMap) -> [(key: String, value: Any?)] {
        var out: [(key: String, value: Any?)] = []
        for k in m.anyKeys() {
            out.append((key: jStr(k.base), value: m.anyGet(k)))
        }
        return out
    }

    // PORT: helper. `new ArrayList<Object>(texts)`: the texts as a list of document values.
    private static func objects(_ texts: JList<String>) -> PyList {
        let out = PyList()
        for t in texts {
            out.add(t)
        }
        return out
    }

    // PORT: helper. Java's `Set<Object>.add` for a set of document values that is kept as a list
    // in the order of the first adding: added when no equal value is there yet.
    private static func addDistinct(_ set: PyList, _ v: Any?) {
        if !set.contains(v) {
            set.add(v)
        }
    }

    // PORT: helper. Java's `Map.equals` for two maps of whole numbers: the same keys with the same
    // values, in whatever order they were put in.
    private static func sameCounts(_ a: JMap<String, Int>, _ b: JMap<String, Int>) -> Bool {
        if a.size() != b.size() {
            return false
        }
        for e in a.entrySet() {
            let other: Int? = b.get(e.key)
            if other == nil || other! != e.value {
                return false
            }
        }
        return true
    }

    private static func overhangOf(_ base: PyDict) throws -> Double {
        let o: Any? = base.get("overhang_cm")
        let given: Double = try Py.truthy(o) ? d(o) : 0.0
        return larger(given, 0.0)
    }

    private static func top(_ b: PyDict) throws -> Double {
        return try num(b, "z") + num(b, "h")
    }

    private static func highest(_ boxes: PyList) throws -> Double {
        var best: Double = try Palletize.top(try Py.map(boxes.get(0)))
        for b in try Py.maps(boxes) {
            best = larger(best, try Palletize.top(b))
        }
        return best
    }

    private static func nameOf(_ line: PyDict, _ otherwise: String) throws -> String {
        if Py.truthy(line.get("sku")) {
            return try Values.str(line.get("sku"))
        }
        return otherwise
    }

    /** The boxes on a pallet, by freight record, in the order of the record. */
    private static func contentsOf(_ pallet: PyDict) throws -> PyDict {
        let out = PyDict()
        for c in try Py.maps(pallet.get("contents")) {
            out.put(try Py.s(c.get("line_id")), c.get("count"))
        }
        return out
    }

    private static func boxesOf(_ v: Any?) throws -> PyList {
        return try Py.list(v)
    }

    private static func sortedTexts(_ values: JSet<String>) -> JList<String> {
        let out = JList<String>(values.items())
        out.sort { (a: String, b: String) -> Int in
            return Json.compareCodePoints(a, b)
        }
        return out
    }

    private static func listed(_ names: JList<String>) -> String {
        return jJoin(", ", names.subList(0, Swift.min(6, names.size()))) + (names.size() > 6 ? " and others" : "")
    }

    /** What a request gives as a list: a list as it is, text as its characters, a map as its keys. */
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
        throw IllegalStateException("A list was expected, not " + (try Values.repr(v)) + ".")
    }

    /** The members of a list a stored plan must have: there is no going on without it. */
    private static func members(_ v: Any?) throws -> PyList {
        let x = jValue(v)
        if x is AnyJList || x is String || x is AnyJMap {
            return try each(v)
        }
        throw IllegalStateException("A list was expected, not " + (try Values.repr(v)) + ".")
    }

    private static func firstMin<T>(_ rows: JList<T>, _ order: (T, T) throws -> Int) rethrows -> T {
        var best: T = rows.get(0)
        for r in rows {
            if try order(r, best) < 0 {
                best = r
            }
        }
        return best
    }

    /** The largest of the values, the first of equals; whole numbers and floats compare by value. */
    private static func firstMax(_ values: PyList) throws -> Any? {
        var best: Any? = values.get(0)
        for v in values {
            if try Values.gt(v, best) {
                best = v
            }
        }
        return best
    }

    // --------------------------------------------------------------- to the engine and back
    public static func packaging(_ base: PyDict) throws -> Pallets.Packaging {
        return try packaging(base, nil, "Pallet")
    }

    public static func packaging(_ base: PyDict, _ maxHeight: Double?) throws -> Pallets.Packaging {
        return try packaging(base, maxHeight, "Pallet")
    }

    public static func packaging(_ base: PyDict, _ maxHeight: Double?, _ name: String) throws -> Pallets.Packaging {
        let tare: Double = try Py.truthy(base.get("tare_kg")) ? num(base, "tare_kg") : 0.0
        let gross: Any? = base.get("max_gross_kg")
        let limit: Double = try num(base, "max_height_cm")
        let top: Double = Py.truthy(maxHeight) ? smaller(limit, maxHeight!) : limit
        let deck: Double = try num(base, "deck_height_cm")
        let overhang: Any? = base.get("overhang_cm")
        let length: Double = try num(base, "length_cm")
        let width: Double = try num(base, "width_cm")
        let tallest: Double = larger(top, deck + 1.0)
        var maxGross: Double? = nil
        if Py.truthy(gross) {
            if try d(gross) > tare {
                maxGross = try d(gross)
            }
        }
        let over: Double = try Py.truthy(overhang) ? d(overhang) : 0.0
        return Pallets.Packaging(name, "pallet", length, width, deck, nil, tare, tallest, maxGross, over, "auto")
    }

    /** The project's loading rules, plus the pairs of product categories that may not share a pallet. */
    public static func engineOptions(_ project: PyDict) throws -> PackOptions {
        let rules = JList<Segregation>()
        for r in try Py.maps(try Py.map(project.get("pallet_settings")).get("separation_rules")) {
            rules.add(Segregation(try Py.s(r.get("a")), try Py.s(r.get("b")), "trailer", 0.0))
        }
        let options: PackOptions = try Planner.packOptions(try Py.map(project.get("settings")))
        return try options.withSegregation(rules).withKeepGroups(false)
    }

    private final class Items {
        let items: JList<ItemType>
        let ids: JList<String>

        init(_ items: JList<ItemType>, _ ids: JList<String>) {
            self.items = items
            self.ids = ids
        }
    }

    // PORT: Java's `Map<String, ?> contents` (a document, or a map of whole numbers) is `AnyJMap`,
    // here and in `arrange`, `recheck`, `validation` and `lowest`: a `PyDict` and a
    // `JMap<String, Int>` are both handed in as they are.
    private static func items(_ project: PyDict, _ contents: AnyJMap) throws -> Items {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let items = JList<ItemType>()
        let ids = JList<String>()
        for e in entries(contents) {
            let line: PyDict? = byId.get(e.key)
            if line == nil {
                continue
            }
            if try !Values.gt(e.value, 0) {
                continue
            }
            if try !Planner.plannable(line!) {
                throw Warehouse.WarehouseError((try nameOf(line!, e.key)) + " has no usable dimensions, so a pallet with "
                        + "it cannot be arranged. Correct the freight record first.")
            }
            let item: ItemType = try Planner.lineToItem(line!, try Py.map(project.get("settings")))
            items.add(try item.withQuantity(try Values.clampInt(e.value)).withGroup(""))
            ids.add(e.key)
        }
        return Items(items, ids)
    }

    static func spaceInfo(_ base: PyDict, _ length: Double, _ width: Double, _ height: Double) throws -> PyDict {
        let m: Double = try overhangOf(base)
        let deck: PyDict = Py.dict("x", m, "y", m, "length", base.get("length_cm"), "width", base.get("width_cm"),
                "height", base.get("deck_height_cm"))
        return Py.dict("length", length, "width", width, "height", height, "deck", deck)
    }

    /** The widest part of [lo, hi] that none of the spans covers. */
    static func widestGap(_ spans: JList<JList<Double>>, _ lo: Double, _ hi: Double) -> Double {
        let sorted = JList<JList<Double>>(spans)
        sorted.sort { (p: JList<Double>, q: JList<Double>) -> Int in
            let c: Int = cmp(p[0], q[0])
            return c != 0 ? c : cmp(p[1], q[1])
        }
        var gap: Double = 0.0
        var at: Double = lo
        for s in sorted {
            gap = larger(gap, s[0] - at)
            at = larger(at, s[1])
        }
        return larger(gap, hi - at)
    }

    private static func topBoxes(_ boxes: PyList) throws -> PyList {
        let top: Double = try highest(boxes)
        let up = PyList()
        for b in try Py.maps(boxes) {
            if try Palletize.top(b) >= top - TOP_TOL {
                up.add(b)
            }
        }
        return up
    }

    /**
     * True when the highest boxes do not make a full layer but are spread like bearers: they
     * cover at least 45 % of the deck and leave no strip wider than 25 cm unsupported along or
     * across the pallet. An upper pallet then rests on them at both sides and in between.
     */
    public static func bearsEvenly(_ boxes: PyList, _ base: PyDict) throws -> Bool {
        if boxes.isEmpty() {
            return false
        }
        let up: JList<PyDict> = try Py.maps(try topBoxes(boxes))
        let m: Double = try overhangOf(base)
        let area = Models.Sum()
        for b in up {
            area.add(try num(b, "l") * num(b, "w"))
        }
        let needed: Double = try MIN_BEARER_COVERAGE * num(base, "length_cm") * num(base, "width_cm")
        if area.value() < needed {
            return false
        }
        let along = JList<JList<Double>>()
        let across = JList<JList<Double>>()
        for b in up {
            along.add(JList<Double>.of(try num(b, "x"), try num(b, "x") + num(b, "l")))
            across.add(JList<Double>.of(try num(b, "y"), try num(b, "y") + num(b, "w")))
        }
        let gapAlong: Double = widestGap(along, m, m + (try num(base, "length_cm")))
        if !(gapAlong <= MAX_BEARER_GAP_CM + 1e-6) {
            return false
        }
        let gapAcross: Double = widestGap(across, m, m + (try num(base, "width_cm")))
        return gapAcross <= MAX_BEARER_GAP_CM + 1e-6
    }

    /**
     * A top layer that is not full, set out so that a pallet can stand on it: the same boxes,
     * spread evenly from one side of the layer below to the other instead of side by side.
     * Returns the boxes unchanged unless every moved box still stands fully on the layer below
     * and the result bears evenly.
     */
    public static func spreadTop(_ boxes: PyList, _ base: PyDict, _ coverageNeeded: Double) throws -> PyList {
        if boxes.size() < 3 {
            return boxes
        }
        if try topCoverage(boxes, base) >= coverageNeeded {
            return boxes
        }
        if try bearsEvenly(boxes, base) {
            return boxes
        }
        let all: JList<PyDict> = try Py.maps(boxes)
        let up: JList<PyDict> = try Py.maps(try topBoxes(boxes))
        let z: Double = try num(up.get(0), "z")
        let below = JList<PyDict>()
        for b in all {
            if abs(try Palletize.top(b) - z) <= 0.01 {
                below.add(b)
            }
        }
        var uneven = false
        let sizes = JSet<JList<Double>>()
        for b in up {
            if abs(try num(b, "z") - z) > 0.01 {
                uneven = true
            }
            sizes.add(JList<Double>.of(Py.round(try num(b, "l"), 2) + 0.0, Py.round(try num(b, "w"), 2) + 0.0))
        }
        if up.size() < 2 || below.isEmpty() || uneven || sizes.size() != 1 {
            return boxes
        }
        let across: String = try num(up.get(0), "l") >= num(up.get(0), "w") ? "y" : "x"       // spread over their short side
        let size: String = across == "y" ? "w" : "l"
        let other: String = across == "y" ? "x" : "y"
        let otherSize: String = across == "y" ? "l" : "w"
        var lo: Double = try num(below.get(0), across)
        var hi: Double = try num(below.get(0), across) + num(below.get(0), size)
        var oLo: Double = try num(below.get(0), other)
        var oHi: Double = try num(below.get(0), other) + num(below.get(0), otherSize)
        for b in below {
            lo = smaller(lo, try num(b, across))
            hi = larger(hi, try num(b, across) + num(b, size))
            oLo = smaller(oLo, try num(b, other))
            oHi = larger(oHi, try num(b, other) + num(b, otherSize))
        }
        let width: Double = try num(up.get(0), size)
        let step: Double = (hi - lo - width) / Double(up.size() - 1)
        if step < width - 0.01 {
            return boxes
        }
        let ordered = JList<PyDict>(up)
        try ordered.sort { (p: PyDict, q: PyDict) throws -> Int in
            return cmp(try num(p, across), try num(q, across))
        }
        let moved = PyList()
        for i in 0..<ordered.size() {
            let b: PyDict = ordered.get(i)
            let n = PyDict(b)
            n.put(across, Py.round(lo + Double(i) * step, 4))
            let spare: Double = try (oHi - oLo - num(b, otherSize)) / 2
            n.put(other, Py.round(oLo + larger(0.0, spare), 4))
            let under = Models.Sum()
            for o in below {
                let alongEnd: Double = try smaller(num(n, "x") + num(n, "l"), num(o, "x") + num(o, "l"))
                let alongStart: Double = try larger(num(n, "x"), num(o, "x"))
                let acrossEnd: Double = try smaller(num(n, "y") + num(n, "w"), num(o, "y") + num(o, "w"))
                let acrossStart: Double = try larger(num(n, "y"), num(o, "y"))
                under.add(larger(0.0, alongEnd - alongStart) * larger(0.0, acrossEnd - acrossStart))
            }
            let footprint: Double = try 0.97 * num(n, "l") * num(n, "w")
            if under.value() < footprint {
                return boxes
            }
            moved.add(n)
        }
        let out = PyList()
        for b in all {
            var isUp = false
            for u in up {
                if b === u {
                    isUp = true
                    break
                }
            }
            if !isUp {
                out.add(b)
            }
        }
        out.addAll(moved)
        return try bearsEvenly(out, base) ? out : boxes
    }

    /** Share of the deck area covered by boxes whose tops are level with the highest point. */
    public static func topCoverage(_ boxes: PyList, _ base: PyDict) throws -> Double {
        if boxes.isEmpty() {
            return 0.0
        }
        let area = Models.Sum()
        for b in try Py.maps(try topBoxes(boxes)) {
            area.add(try num(b, "l") * num(b, "w"))
        }
        let deck: Double = try num(base, "length_cm") * num(base, "width_cm")
        return Py.round(try div(area.value(), deck), 4)
    }

    /** Figures of an arrangement, from its coordinates. */
    public static func measure(_ project: PyDict, _ base: PyDict, _ boxes: PyList) throws -> PyDict {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let rows: JList<PyDict> = try Py.maps(boxes)
        let deck: Double = try num(base, "deck_height_cm")
        let area: Double = try num(base, "length_cm") * num(base, "width_cm")
        let height: Double = try boxes.isEmpty() ? deck : highest(boxes)
        let volumeSum = Models.Sum()
        let knownSum = Models.Sum()
        let floorSum = Models.Sum()
        var unknown: Int = 0
        let levels = JSet<Double>()
        for b in rows {
            volumeSum.add(try num(b, "l") * num(b, "w") * num(b, "h"))
        }
        for b in rows {
            let w: Any? = try jNeed(at(byId, b.get("line_id"))).get("weight_kg")
            knownSum.add(try Py.truthy(w) ? d(w) : 0.0)
        }
        for b in rows {
            if try jNeed(at(byId, b.get("line_id"))).get("weight_kg") == nil {
                unknown += 1
            }
            if try num(b, "z") <= deck + 0.01 {
                floorSum.add(try num(b, "l") * num(b, "w"))
            }
            levels.add(Py.round(try num(b, "z"), 1) + 0.0)
        }
        let volume: Double = volumeSum.value() / 1e6
        let known: Double = knownSum.value()
        let tare: Any? = base.get("tare_kg")
        var gross: Double? = nil
        if unknown == 0 && tare != nil {
            gross = known + (try d(tare))
        }
        let envelope: Double = area * (height - deck) / 1e6
        let room: Double = try area * (num(base, "max_height_cm") - deck) / 1e6
        let floor: Double = floorSum.value()
        var cog: PyDict? = nil
        if unknown == 0 && known > 0 {
            let m: Double = try overhangOf(base)
            let sx = Models.Sum()
            let sy = Models.Sum()
            let sz = Models.Sum()
            for b in rows {
                let w: Double = try d(jNeed(at(byId, b.get("line_id"))).get("weight_kg"))
                sx.add(try w * (num(b, "x") + num(b, "l") / 2))
                sy.add(try w * (num(b, "y") + num(b, "w") / 2))
                sz.add(try w * (num(b, "z") + num(b, "h") / 2))
            }
            let cx: Double = sx.value() / known - m
            let cy: Double = sy.value() / known - m
            let cz: Double = sz.value() / known
            let alongPct: Double = Py.round(try div(100 * cx, try num(base, "length_cm")), 1)
            let acrossPct: Double = Py.round(try div(100 * cy, try num(base, "width_cm")), 1)
            cog = Py.dict("along_pct", alongPct, "across_pct", acrossPct, "height_cm", Py.round(cz, 1))
        }
        let out = PyDict()
        out.put("boxes", boxes.size())
        out.put("height_cm", Py.round(height, 3))
        out.put("product_volume_m3", Py.round(volume, 5))
        out.put("footprint_utilization", area != 0 ? Py.round(smaller(1.0, floor / area), 4) : 0.0)
        out.put("envelope_utilization", envelope > 0 ? Py.round(volume / envelope, 4) : 0.0)
        out.put("room_utilization", room > 0 ? Py.round(volume / room, 4) : 0.0)
        out.put("height_utilization", Py.round(try div(height, try num(base, "max_height_cm")), 4))
        out.put("layers", levels.size())
        out.put("top_coverage", try topCoverage(boxes, base))
        if boxes.isEmpty() {
            out.put("known_weight_kg", 0)
        } else {
            out.put("known_weight_kg", Py.round(known, 3))
        }
        out.put("unknown_weight_boxes", unknown)
        if gross == nil {
            out.put("gross_kg", nil)
        } else {
            out.put("gross_kg", Py.round(gross!, 3))
        }
        out.put("centre_of_gravity", cog)
        return out
    }

    public static func arrange(_ project: PyDict, _ base: PyDict, _ contents: AnyJMap) throws -> Arranged {
        return try arrange(project, base, contents, nil, 0.5)
    }

    /**
     * Build pallets from boxes. Returns (pallets, left): each pallet is
     * `{"counts": {line id: boxes}, "boxes": [...], "length_cm", "width_cm", "height_cm", "space", "ok"}`
     * and `left` lists what fits on no pallet at all, with the reason.
     */
    public static func arrange(_ project: PyDict, _ base: PyDict, _ contents: AnyJMap, _ maxHeight: Double?,
                               _ timeLimit: Double) throws -> Arranged {
        let made: Items = try Palletize.items(project, contents)
        let items: JList<ItemType> = made.items
        let ids: JList<String> = made.ids
        if items.isEmpty() {
            return Arranged(PyList(), PyList())
        }
        let opts: PackOptions = try engineOptions(project)
        let runs = JList<Pallets.Build>()
        runs.add(try Palletize.builder(try packaging(base, maxHeight), items, true, opts, timeLimit))
        if items.size() == 1 {            // one product: layer patterns (columns, interlocked layers) are often lower
            runs.add(try Palletize.builder(try packaging(base, maxHeight), items, false, opts, timeLimit))
        }
        let best: Pallets.Build = firstMin(runs) { (p: Pallets.Build, q: Pallets.Build) -> Int in
            let a: JList<Double> = sizeOf(p)
            let b: JList<Double> = sizeOf(q)
            for k in 0..<3 {
                let c: Int = cmp(a[k], b[k])
                if c != 0 {
                    return c
                }
            }
            return 0
        }
        let out = PyList()
        let coverage: Double = try num(try Py.map(project.get("pallet_settings")), "min_top_coverage")
        for u in best.units {
            let placed = JList<Placement>(u.placements)
            placed.sort { (p: Placement, q: Placement) -> Int in
                var c: Int = cmp(Py.round(p.z, 3), Py.round(q.z, 3))
                if c == 0 {
                    c = cmp(Py.round(p.x, 3), Py.round(q.x, 3))
                }
                return c != 0 ? c : cmp(Py.round(p.y, 3), Py.round(q.y, 3))
            }
            var boxes = PyList()
            for p in placed {
                let box = PyDict()
                box.put("line_id", ids.get(p.line))
                box.put("x", Py.round(p.x, 4))
                box.put("y", Py.round(p.y, 4))
                box.put("z", Py.round(p.z, 4))
                box.put("l", Py.round(p.l, 4))
                box.put("w", Py.round(p.w, 4))
                box.put("h", Py.round(p.h, 4))
                boxes.add(box)
            }
            boxes = try spreadTop(boxes, base, coverage)
            for _ in stride(from: 0, to: u.copies, by: 1) {
                let counts = PyDict()
                for e in u.counts.entrySet() {
                    counts.put(ids.get(e.key), e.value)
                }
                let copies = PyList()
                for b in try Py.maps(boxes) {
                    copies.add(PyDict(b))
                }
                let t: Truck = best.truck
                let pallet = PyDict()
                pallet.put("counts", counts)
                pallet.put("boxes", copies)
                pallet.put("length_cm", u.length)
                pallet.put("width_cm", u.width)
                pallet.put("height_cm", u.height)
                pallet.put("space", try spaceInfo(base, t.length, t.width, t.height))
                pallet.put("ok", Py.truthy(u.result.validation.get("ok")))
                pallet.put("notes", objects(u.notes))
                out.add(pallet)
            }
        }
        let left = PyList()
        for l in best.left {
            left.add(Py.dict("line_id", ids.get(l.line), "count", l.count, "reason", l.reason))
        }
        return Arranged(out, left)
    }

    private static func sizeOf(_ b: Pallets.Build) -> JList<Double> {
        var left: Int = 0
        for l in b.left {
            left += l.count
        }
        var copies: Int = 0
        var height: Double = 0
        var first = true
        for u in b.units {
            copies += u.copies
            height = first ? u.height : larger(height, u.height)
            first = false
        }
        return JList<Double>.of(Double(left), Double(copies), height)
    }

    private static func restsOn(_ b: PyDict, _ o: PyDict) throws -> Bool {
        if !(try num(o, "x") < num(b, "x") + num(b, "l") - 0.01) {
            return false
        }
        if !(try num(o, "x") + num(o, "l") > num(b, "x") + 0.01) {
            return false
        }
        if !(try num(o, "y") < num(b, "y") + num(b, "w") - 0.01) {
            return false
        }
        return try num(o, "y") + num(o, "w") > num(b, "y") + 0.01
    }

    /**
     * A second look at an arrangement with code that shares nothing with the engine: the right
     * boxes, each once, inside the pallet's space, none overlapping, none floating in the air.
     */
    public static func recheck(_ project: PyDict, _ base: PyDict, _ arrangement: PyDict,
                               _ contents: AnyJMap) throws -> JList<String> {
        let problems = JList<String>()
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let boxes: PyList = try boxesOf(arrangement.get("boxes"))
        let rows: JList<PyDict> = try Py.maps(boxes)
        let have = JMap<String, Int>()
        let space: PyDict
        if Py.truthy(arrangement.get("space")) {
            space = try Py.map(arrangement.get("space"))
        } else {
            space = try spaceInfo(base, try num(base, "length_cm"), try num(base, "width_cm"), try num(base, "max_height_cm"))
        }
        let deck: Double = try num(base, "deck_height_cm")
        for b in rows {
            // PORT: the Java counts a box without a line id under the key null; here its line id must be a text.
            have.merge(try Py.s(b.get("line_id")), 1) { (x: Int, y: Int) -> Int in x + y }
            let found: PyDict? = at(byId, b.get("line_id"))
            if found == nil {
                problems.add("A box of the arrangement is not in the freight list.")
                continue
            }
            let line: PyDict = found!
            var allowed = false
            for s in try Checks.allowedSizes(line) {
                if abs(try num(b, "l") - s.l) <= 0.01 {
                    if abs(try num(b, "w") - s.w) <= 0.01 {
                        if abs(try num(b, "h") - s.h) <= 0.01 {
                            allowed = true
                            break
                        }
                    }
                }
            }
            let name: String = try nameOf(line, try Values.str(line.get("id")))
            if !allowed {
                problems.add(name + " is turned in a way its handling rules do not allow.")
            }
            var outside: Bool = try num(b, "x") < -0.01
            if !outside {
                outside = try num(b, "y") < -0.01
            }
            if !outside {
                outside = try num(b, "z") < deck - 0.01
            }
            if !outside {
                outside = try num(b, "x") + num(b, "l") > num(space, "length") + 0.01
            }
            if !outside {
                outside = try num(b, "y") + num(b, "w") > num(space, "width") + 0.01
            }
            if !outside {
                outside = try num(b, "z") + num(b, "h") > num(base, "max_height_cm") + 0.01
            }
            if outside {
                problems.add(name + " reaches outside the pallet's permitted space.")
            }
        }
        let wanted = JMap<String, Int>()
        var same = true
        for e in entries(contents) {
            if try Values.gt(e.value, 0) {
                wanted.put(e.key, 0)
                if !have.containsKey(e.key) {
                    same = false
                } else if try !Values.eq(have.get(e.key), e.value) {
                    same = false
                }
            }
        }
        if !same || wanted.size() != have.size() {
            problems.add("The arrangement does not hold exactly the boxes of the pallet.")
        }
        let cubes = JList<JList<Double>>()
        for b in rows {
            let x: Double = try num(b, "x")
            let y: Double = try num(b, "y")
            let z: Double = try num(b, "z")
            let x2: Double = try num(b, "x") + num(b, "l")
            let y2: Double = try num(b, "y") + num(b, "w")
            let z2: Double = try num(b, "z") + num(b, "h")
            cubes.add(JList<Double>.of(x, y, z, x2, y2, z2))
        }
        if try !Checks.overlaps(cubes).isEmpty() {
            problems.add("Two boxes of the arrangement overlap.")
        }
        for b in rows {
            if try num(b, "z") > deck + 0.01 {
                var held = false
                for o in rows {
                    if o !== b {
                        if abs(try Palletize.top(o) - num(b, "z")) <= 0.01 {
                            if try restsOn(b, o) {
                                held = true
                                break
                            }
                        }
                    }
                }
                if !held {
                    problems.add("A box of the arrangement rests on nothing.")
                    break
                }
            }
        }
        let gross: Any? = try measure(project, base, boxes).get("gross_kg")
        if gross != nil && Py.truthy(base.get("max_gross_kg")) {
            if try d(gross) > num(base, "max_gross_kg") + 1e-6 {
                problems.add("The pallet is heavier than its maximum gross weight.")
            }
        }
        return JSet<String>(problems).toList()
    }

    /** What was checked, and what could not be. */
    public static func validation(_ project: PyDict, _ base: PyDict, _ arrangement: PyDict,
                                  _ contents: AnyJMap) throws -> PyDict {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let problems: JList<String> = try recheck(project, base, arrangement, contents)
        if arrangement.containsKey("ok") && !Py.truthy(arrangement.get("ok")) {
            problems.insert(0, "The engine's checker did not accept this arrangement.")
        }
        let without = JSet<String>()
        for e in entries(contents) {
            let k: String = e.key
            if try jNeed(byId.get(k)).get("weight_kg") == nil {
                without.add(try nameOf(jNeed(byId.get(k)), k))
            }
        }
        let noWeight: JList<String> = sortedTexts(without)
        let unrated = JSet<String>()
        for k in try carryingLines(try boxesOf(arrangement.get("boxes"))) {
            let line: PyDict = try jNeed(byId.get(k))
            if line.get("max_load_kg") == nil && Py.truthy(line.get("stackable")) && !Py.truthy(line.get("fragile")) {
                unrated.add(try nameOf(line, k))
            }
        }
        let noRating: JList<String> = sortedTexts(unrated)
        let notes = PyList()
        if !noWeight.isEmpty() {
            notes.add("Weight NOT validated: no weight is known for " + listed(noWeight)
                    + ". These boxes took no part in any weight rule.")
        }
        if base.get("tare_kg") == nil {
            notes.add("The pallet's own (tare) weight is not entered, so the gross weight is not known.")
        }
        if !noRating.isEmpty() {
            notes.add("Load bearing NOT verified for " + listed(noRating)
                    + ": no maximum supported weight is given, so these boxes were allowed to carry what stands on them.")
        }
        let out = PyDict()
        out.put("ok", problems.isEmpty())
        out.put("problems", objects(problems))
        out.put("weight_validated", noWeight.isEmpty() && base.get("tare_kg") != nil)
        out.put("load_bearing_validated", noRating.isEmpty() && noWeight.isEmpty())
        out.put("notes", notes)
        return out
    }

    static func carryingLines(_ boxes: PyList) throws -> JSet<String> {
        let out = JSet<String>()
        let rows: JList<PyDict> = try Py.maps(boxes)
        for b in rows {
            let top: Double = try Palletize.top(b)
            for o in rows {
                if abs(try num(o, "z") - top) <= 0.01 {
                    if try restsOn(b, o) {
                        out.add(try Py.s(b.get("line_id")))
                        break
                    }
                }
            }
        }
        return out
    }

    /**
     * How to build an arrangement, bottom layer first. Plain data: the interface writes the
     * sentences in the user's units.
     */
    public static func buildSteps(_ project: PyDict, _ base: PyDict, _ boxes: PyList) throws -> PyList {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let m: Double = try overhangOf(base)
        let deck: Double = try num(base, "deck_height_cm")
        let distinct = JTreeSet<Double>()
        for b in try Py.maps(boxes) {
            distinct.add(Py.round(try num(b, "z"), 1) + 0.0)
        }
        let levels = JList<Double>(distinct.items())
        let ordered = JList<PyDict>(try Py.maps(boxes))
        try ordered.sort { (p: PyDict, q: PyDict) throws -> Int in
            var c: Int = cmp(Py.round(try num(p, "z"), 1), Py.round(try num(q, "z"), 1))
            if c == 0 {
                c = cmp(Py.round(try num(p, "x"), 2), Py.round(try num(q, "x"), 2))
            }
            return c != 0 ? c : cmp(Py.round(try num(p, "y"), 2), Py.round(try num(q, "y"), 2))
        }
        let steps = PyList()
        var n: Int = 0
        for b in ordered {
            n += 1
            let line: PyDict = try jNeed(at(byId, b.get("line_id")))
            var turned: Bool = abs(try num(b, "l") - num(line, "length_cm")) > 0.01
            if !turned {
                turned = abs(try num(b, "w") - num(line, "width_cm")) > 0.01
            }
            if !turned {
                turned = abs(try num(b, "h") - num(line, "height_cm")) > 0.01
            }
            let step = PyDict()
            step.put("n", n)
            step.put("line_id", line.get("id"))
            step.put("sku", line.get("sku"))
            step.put("name", line.get("name"))
            step.put("layer", levels.indexOf(Py.round(try num(b, "z"), 1) + 0.0) + 1)
            step.put("on_deck", try num(b, "z") <= deck + 0.01)
            step.put("from_front_cm", Py.round(try num(b, "x") - m, 2))
            step.put("from_left_cm", Py.round(try num(b, "y") - m, 2))
            step.put("up_cm", Py.round(try num(b, "z") - deck, 2))
            step.put("l", b.get("l"))
            step.put("w", b.get("w"))
            step.put("h", b.get("h"))
            step.put("turned", turned)
            step.put("upright", abs(try num(b, "h") - num(line, "height_cm")) <= 0.01)
            steps.add(step)
        }
        return steps
    }

    // ---------------------------------------------------------------------------- estimates
    /**
     * Look for a lower one-pallet arrangement than `start` by lowering the permitted height:
     * halfway towards the height the boxes' volume alone would need while that is far off, then
     * a centimetre at a time. Returns the lowest arrangement found (`start` if none).
     */
    public static func lowest(_ project: PyDict, _ base: PyDict, _ contents: AnyJMap, _ start: PyDict, _ rounds: Int,
                              _ timeLimit: Double) throws -> PyDict {
        var best: PyDict = start
        let space: PyDict = try Py.truthy(start.get("space")) ? Py.map(start.get("space")) : PyDict()
        let spaceLength: Double = try Py.truthy(space.get("length")) ? num(space, "length") : num(base, "length_cm")
        let spaceWidth: Double = try Py.truthy(space.get("width")) ? num(space, "width") : num(base, "width_cm")
        let area: Double = spaceLength * spaceWidth
        let volume = Models.Sum()
        for b in try Py.maps(try boxesOf(start.get("boxes"))) {
            volume.add(try num(b, "l") * num(b, "w") * num(b, "h"))
        }
        var floor: Double = try num(base, "deck_height_cm") + div(volume.value(), area)
        for _ in stride(from: 0, to: rounds, by: 1) {
            let height: Double = try num(best, "height_cm")
            if height - floor < 1.0 {
                break
            }
            let step: Bool = height - floor > 12.0
            let cap: Double = step ? (floor + height) / 2 : height - 1.0
            let tried: Arranged
            do {
                tried = try arrange(project, base, contents, cap, timeLimit)
            } catch is Warehouse.WarehouseError {
                break
            }
            var lower: Bool = tried.pallets.size() == 1 && tried.left.isEmpty()
            if lower {
                lower = try num(try Py.map(tried.pallets.get(0)), "height_cm") < height - 0.01
            }
            if lower {
                best = try Py.map(tried.pallets.get(0))
            } else if step {
                floor = cap                // nothing at half way: look between there and the best so far
            } else {
                break
            }
        }
        return best
    }

    @discardableResult
    public static func refresh(_ project: PyDict) throws -> Int {
        return try refresh(project, nil)
    }

    /**
     * Estimate the size of every pallet whose contents changed since its last estimate.
     * Returns how many were worked out. Estimates are stored so they are computed once.
     *
     * labels: the keys (`Warehouse.keyOf`) of the pallets to look at; nil: all
     */
    @discardableResult
    public static func refresh(_ project: PyDict, _ labels: JSet<String>?) throws -> Int {
        var done: Int = 0
        for p in try Py.maps(project.get("pallets")) {
            if labels != nil {
                let own: String = try Warehouse.keyOf(p.get("label"))
                if !labels!.contains(own) {
                    continue
                }
            }
            let key: String = try Warehouse.contentsKey(project, p)
            if Py.truthy(p.get("arrangement")) {
                if !Py.eq(try Py.map(p.get("arrangement")).get("key"), key) {
                    p.put("arrangement", nil)         // the boxes are no longer the ones that were arranged
                }
            }
            if !Py.truthy(p.get("contents")) {
                p.put("estimate", nil)
                continue
            }
            if Py.truthy(p.get("estimate")) {
                if Py.eq(try Py.map(p.get("estimate")).get("key"), key) {
                    continue
                }
            }
            let base: PyDict = try Warehouse.baseOf(project, p)
            let contents: PyDict = try contentsOf(p)
            let got: Arranged
            do {
                got = try arrange(project, base, contents, nil, 0.4)
            } catch is Warehouse.WarehouseError {
                p.put("estimate", nil)
                continue
            }
            done += 1
            let units: PyList = got.pallets
            if units.size() == 1 && got.left.isEmpty() {
                // the first arrangement found is often needlessly tall (cartons stood on end): look lower
                let u: PyDict = try lowest(project, base, contents, try Py.map(units.get(0)), 6, 0.3)
                let estimate = PyDict()
                estimate.put("key", key)
                estimate.put("length_cm", u.get("length_cm"))
                estimate.put("width_cm", u.get("width_cm"))
                estimate.put("height_cm", u.get("height_cm"))
                estimate.put("fits", true)
                estimate.put("pallets_needed", 1)
                estimate.put("top_coverage", try topCoverage(try boxesOf(u.get("boxes")), base))
                estimate.put("boxes", u.get("boxes"))
                estimate.put("space", u.get("space"))
                p.put("estimate", estimate)
            } else {
                // more than one pallet's worth by this heuristic: the outline is the tallest permitted pallet
                let estimate = PyDict()
                estimate.put("key", key)
                estimate.put("length_cm", base.get("length_cm"))
                estimate.put("width_cm", base.get("width_cm"))
                estimate.put("height_cm", base.get("max_height_cm"))
                estimate.put("fits", false)
                estimate.put("pallets_needed", Swift.max(2, units.size() + (got.left.isEmpty() ? 0 : 1)))
                estimate.put("top_coverage", nil)
                estimate.put("boxes", PyList())
                estimate.put("space", PyDict())
                p.put("estimate", estimate)
            }
        }
        return done
    }

    // ------------------------------------------------------------ single-pallet optimization
    /**
     * Propose a lower, tidier arrangement of one pallet's own boxes. Stored as the pallet's
     * `proposal`; the pallet itself is unchanged until the user confirms it was rebuilt.
     */
    public static func optimizePallet(_ project: PyDict, _ label: Any?) throws -> String {
        let pallet: PyDict = try Warehouse.find(project, label)
        let name: String = try Values.str(pallet.get("label"))
        if !Py.truthy(pallet.get("contents")) {
            throw Warehouse.WarehouseError("Pallet " + name + " is empty.")
        }
        if Py.truthy(pallet.get("loaded")) {
            throw Warehouse.WarehouseError("Pallet " + name + " is loaded on the trailer and cannot be rearranged.")
        }
        let base: PyDict = try Warehouse.baseOf(project, pallet)
        let contents: PyDict = try contentsOf(pallet)
        let before: PyDict = try Warehouse.view(project, pallet)
        let got: Arranged = try arrange(project, base, contents, nil, 1.0)
        let units: PyList = got.pallets
        if units.size() != 1 || !got.left.isEmpty() {
            let needed: Int = units.size() + (got.left.isEmpty() ? 0 : 1)
            let why: String = got.left.isEmpty() ? "" : " Some boxes fit on no pallet of this type at all."
            var text: String = "No arrangement of " + name + " was found that holds all "
            text += (try Values.str(before.get("boxes"))) + " boxes within the pallet's limits: this heuristic needs "
            text += String(Swift.max(needed, 2)) + " pallets." + why + " Check the maximum pallet height and weight, "
            text += "or split the pallet."
            throw Warehouse.WarehouseError(text)
        }
        let best: PyDict = try lowest(project, base, contents, try Py.map(units.get(0)), 10, 0.6)
        let check: PyDict = try validation(project, base, best, contents)
        if !Py.truthy(check.get("ok")) {
            throw Warehouse.WarehouseError("The arrangement that was found did not pass the checks: "
                    + jStr(try Py.list(check.get("problems")).get(0)))
        }
        let boxes: PyList = try boxesOf(best.get("boxes"))
        let metrics: PyDict = try measure(project, base, boxes)
        let source: Any? = before.get("dims_source")
        let knownBefore: Bool = actualSize(source)
        let volume: Any? = before.get("product_volume_m3")
        let area: Double = try num(base, "length_cm") * num(base, "width_cm")
        let bHeight: Any? = before.get("height_cm")
        var bEnv: Double? = nil
        if Py.truthy(bHeight) {
            bEnv = try area * (d(bHeight) - num(base, "deck_height_cm")) / 1e6
        }
        let proposal = PyDict()
        proposal.put("key", before.get("contents_key"))
        proposal.put("boxes", best.get("boxes"))
        proposal.put("length_cm", best.get("length_cm"))
        proposal.put("width_cm", best.get("width_cm"))
        proposal.put("height_cm", best.get("height_cm"))
        proposal.put("space", best.get("space"))
        proposal.put("source", "optimize")
        proposal.put("at", try Warehouse.now())
        proposal.put("metrics", metrics)
        proposal.put("steps", try buildSteps(project, base, boxes))
        proposal.put("validation", check)
        let was = PyDict()
        was.put("height_cm", bHeight)
        was.put("length_cm", before.get("length_cm"))
        was.put("width_cm", before.get("width_cm"))
        was.put("source", source)
        was.put("gross_kg", before.get("gross_kg"))
        was.put("product_volume_m3", volume)
        var envelopeBefore: Any? = nil
        if Py.truthy(bEnv) && bEnv! > 0 {
            envelopeBefore = Py.round(try d(volume) / bEnv!, 4)
        }
        was.put("envelope_utilization", envelopeBefore)
        was.put("actual_known", knownBefore)
        proposal.put("before", was)
        proposal.put("notes", best.get("notes"))
        pallet.put("proposal", proposal)
        let height: Double = try num(best, "height_cm")
        let gain: String
        if knownBefore && bHeight != nil {
            let delta: Double = try d(bHeight) - height
            if delta > 0.5 {
                gain = Py.fixed(delta, 1) + " cm lower than the pallet is now"
            } else if delta > -0.5 {
                gain = "no lower than the pallet is now"
            } else {
                gain = Py.fixed(-delta, 1) + " cm higher than the pallet is now"
            }
        } else {
            gain = "the present arrangement was never measured, so there is nothing to compare it with"
        }
        var message: String = "Proposed arrangement for " + name + ": " + (try Values.str(metrics.get("layers"))) + " layers, "
        message += Py.fixed(height, 1) + " cm high (" + gain + "). A heuristic result, not a proven optimum."
        return message
    }

    public static func aOptimizePallet(_ project: PyDict, _ a: PyDict) throws -> String {
        return try optimizePallet(project, a.get("label"))
    }

    // -------------------------------------------------------------- what a pallet can carry
    private static func percent(_ share: Double) -> String {
        return Py.fixed(share * 100.0, 0) + "%"
    }

    /**
     * How heavy a pallet set on top of this arrangement may be, from the boxes' own ratings.
     *
     * The weight on top is taken to rest on the boxes whose tops are level with the highest
     * point, in proportion to their area, and to pass down through whatever each box stands on
     * in proportion to the area it stands on. Every box must then carry no more than its
     * maximum supported weight. Returns (kg, why); kg is nil when a rating or weight needed
     * for the answer is missing, and 0 when the pallet may carry nothing.
     */
    public static func derivedCapacity(_ project: PyDict, _ base: PyDict, _ boxes: PyList?,
                                       _ coverageNeeded: Double) throws -> Capacity {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        if boxes == nil || boxes!.isEmpty() {
            return Capacity(nil, "The arrangement of the boxes is not known.")
        }
        let rows: JList<PyDict> = try Py.maps(boxes!)
        let top: Double = try highest(boxes!)
        let n: Int = rows.size()
        let area = JList<Double>(repeating: 0.0, count: n)
        let isTop = JList<Bool>(repeating: false, count: n)
        let topArea = Models.Sum()
        for i in 0..<n {
            let b: PyDict = rows.get(i)
            area[i] = try num(b, "l") * num(b, "w")
            isTop[i] = try Palletize.top(b) >= top - TOP_TOL
            if isTop[i] {
                topArea.add(area[i])
            }
        }
        let aTop: Double = topArea.value()
        let coverage: Double = try div(aTop, try num(base, "length_cm") * num(base, "width_cm"))
        if coverage < coverageNeeded - 1e-9 {
            if try !bearsEvenly(boxes!, base) {
                return Capacity(0.0, "The top of the pallet is not level: only " + percent(coverage)
                        + " of the deck area is at full height (" + percent(coverageNeeded) + " is needed to set a pallet on it).")
            }
        }
        // what each box stands on, and with how much of its base
        let under = JList<JList<JList<Double>>>()
        for i in 0..<n {
            let row = JList<JList<Double>>()
            let b: PyDict = rows.get(i)
            for j in 0..<n {
                let o: PyDict = rows.get(j)
                if i == j {
                    continue
                }
                if abs(try Palletize.top(o) - num(b, "z")) > 0.01 {
                    continue
                }
                let ox: Double = try smaller(num(b, "x") + num(b, "l"), num(o, "x") + num(o, "l")) - larger(num(b, "x"), num(o, "x"))
                let oy: Double = try smaller(num(b, "y") + num(b, "w"), num(o, "y") + num(o, "w")) - larger(num(b, "y"), num(o, "y"))
                if ox > 0.01 && oy > 0.01 {
                    row.add(JList<Double>.of(Double(j), ox * oy))
                }
            }
            under.add(row)
        }
        let order = JList<Int>()
        for i in 0..<n {
            order.add(i)
        }
        try order.sort { (p: Int, q: Int) throws -> Int in
            return cmp(-(try num(rows.get(p), "z")), -(try num(rows.get(q), "z")))
        }
        let own = JList<Double>(repeating: 0.0, count: n)               // kg of this pallet's boxes resting on box i
        let share = JList<Double>(repeating: 0.0, count: n)             // part of the upper pallet passing through box i
        var unknownWeight = false
        for i in 0..<n {
            share[i] = try isTop[i] ? div(area[i], aTop) : 0.0
            if try jNeed(at(byId, rows.get(i).get("line_id"))).get("weight_kg") == nil {
                unknownWeight = true
            }
        }
        for i in order {
            let weight: Any? = try jNeed(at(byId, rows.get(i).get("line_id"))).get("weight_kg")
            let w: Double = try Py.truthy(weight) ? d(weight) : 0.0
            let totalSum = Models.Sum()
            for u in under.get(i) {
                totalSum.add(u[1])
            }
            let total: Double = totalSum.value()
            for u in under.get(i) {
                let j: Int = jInt(u[0])
                own[j] = own[j] + (try div((w + own[i]) * u[1], total))
                share[j] = share[j] + (try div(share[i] * u[1], total))
            }
        }
        var limit: Double = Double.infinity
        for i in 0..<n {
            if share[i] <= 1e-9 {
                continue
            }
            let line: PyDict = try jNeed(at(byId, rows.get(i).get("line_id")))
            let name: String = try nameOf(line, try Values.str(line.get("id")))
            if !Py.truthy(line.get("stackable")) {
                return Capacity(0.0, name + " is marked not stackable and would carry the upper pallet.")
            }
            if line.get("max_load_kg") == nil {
                if Py.truthy(line.get("fragile")) {
                    return Capacity(0.0, name + " is fragile and would carry the upper pallet.")
                }
                return Capacity(nil, "No maximum supported weight is given for " + name + ".")
            }
            if unknownWeight {
                return Capacity(nil, "A box weight on this pallet is not known.")
            }
            limit = smaller(limit, try div(try num(line, "max_load_kg") - own[i], share[i]))
        }
        if limit == Double.infinity {
            return Capacity(nil, "No load-bearing information.")
        }
        return Capacity(larger(0.0, Py.round(limit, 2)), "From the boxes' maximum supported weights and the arrangement.")
    }

    public static func stackCapacity(_ project: PyDict, _ pallet: PyDict) throws -> PyDict {
        return try stackCapacity(project, pallet, nil)
    }

    /**
     * May another pallet be set on this one, and how heavy?
     *
     * `status`: "verified" (someone stated what the pallet carries, or the boxes' ratings
     * and a confirmed arrangement give it), "unverified" (information is missing, or rests on an
     * arrangement nobody confirmed), "no" (it must not carry a pallet).
     */
    public static func stackCapacity(_ project: PyDict, _ pallet: PyDict, _ view: PyDict?) throws -> PyDict {
        let v: PyDict = try Py.truthy(view) ? view! : Warehouse.view(project, pallet)
        let s: PyDict = try Py.map(project.get("pallet_settings"))
        if (pallet.get("stackable") as? Bool) == false {
            return Py.dict("kg", 0.0, "status", "no", "reason", "Marked: nothing may be stacked on this pallet.")
        }
        if Py.truthy(v.get("non_stackable")) {
            return Py.dict("kg", 0.0, "status", "no", "reason", "It holds freight that is marked not stackable.")
        }
        if Py.truthy(v.get("fragile")) {
            return Py.dict("kg", 0.0, "status", "no", "reason", "It holds fragile freight with no stated supported weight.")
        }
        if !Py.truthy(v.get("boxes")) {
            return Py.dict("kg", 0.0, "status", "no", "reason", "The pallet is empty.")
        }
        let entered: Any? = pallet.get("max_top_load_kg")
        if entered != nil {
            let status: String = try Values.gt(entered, 0) ? "verified" : "no"
            return Py.dict("kg", entered, "status", status, "reason", "Entered for this pallet.")
        }
        let base: PyDict = try Py.map(v.get("base"))
        let key: Any? = v.get("contents_key")
        let coverage: Double = try num(s, "min_top_coverage")
        if Py.truthy(pallet.get("arrangement")) {
            let arrangement: PyDict = try Py.map(pallet.get("arrangement"))
            if Py.eq(arrangement.get("key"), key) {
                let placed: PyList = try boxesOf(try Py.map(pallet.get("arrangement")).get("boxes"))
                let c: Capacity = try derivedCapacity(project, base, placed, coverage)
                if c.kg == nil {
                    return Py.dict("kg", nil, "status", "unverified", "reason", c.why)
                }
                return Py.dict("kg", c.kg!, "status", c.kg! > 0 ? "verified" : "no", "reason", c.why)
            }
        }
        var boxes: Any? = nil
        var fromProposal = false
        if Py.truthy(pallet.get("proposal")) {
            fromProposal = Py.eq(try Py.map(pallet.get("proposal")).get("key"), key)
        }
        if fromProposal {
            boxes = try Py.map(pallet.get("proposal")).get("boxes")
        } else {
            var fromEstimate = false
            if Py.truthy(pallet.get("estimate")) {
                if Py.eq(try Py.map(pallet.get("estimate")).get("key"), key) {
                    fromEstimate = Py.truthy(try Py.map(pallet.get("estimate")).get("boxes"))
                }
            }
            if fromEstimate {
                boxes = try Py.map(pallet.get("estimate")).get("boxes")
            }
        }
        if Py.truthy(boxes) {
            let c: Capacity = try derivedCapacity(project, base, try boxesOf(boxes), coverage)
            if c.kg != nil && c.kg! <= 0 {
                let status: String = c.why.jContains("fragile") || c.why.jContains("not stackable") ? "no" : "unverified"
                return Py.dict("kg", 0.0, "status", status, "reason", c.why)
            }
            let reason: String = c.kg == nil ? c.why : "Worked out from an arrangement nobody has confirmed: enter what "
                    + "this pallet can carry, or confirm how it is built."
            return Py.dict("kg", c.kg, "status", "unverified", "reason", reason)
        }
        return Py.dict("kg", nil, "status", "unverified",
                "reason", "No load-bearing information: enter what this pallet can carry on top.")
    }

    // ------------------------------------------------------------------------ consolidation
    /** The freight a line may share a pallet with, under the project's pallet settings. */
    public static func groupOf(_ project: PyDict, _ line: PyDict) throws -> Group {
        let s: PyDict = try Py.map(project.get("pallet_settings"))
        // PORT: a destination or order number that is null is a mistake of the record; Java would
        // only stumble over it when the groups are sorted, here it is refused when it is read.
        let destination: String = try Py.truthy(s.get("allow_mixed_destinations")) ? "" : Py.s(line.get("destination"))
        let order: String = try Py.truthy(s.get("keep_orders_separate")) ? Py.s(line.get("order_number")) : ""
        return Group(destination, order)
    }

    /** Why a pallet cannot take part in a consolidation, or nil. */
    public static func eligible(_ project: PyDict, _ pallet: PyDict) throws -> String? {
        if Py.eq(pallet.get("state"), "empty") || !Py.truthy(pallet.get("contents")) {
            return "it is empty"
        }
        if Py.truthy(pallet.get("loaded")) {
            return "it is loaded on the trailer (record its unloading first)"
        }
        if Py.truthy(pallet.get("exception")) {
            return "it is marked as an exception"
        }
        var stacked: Bool = Py.truthy(pallet.get("stacked_on"))
        if !stacked {
            for p in try Py.maps(project.get("pallets")) {
                if Py.truthy(p.get("stacked_on")) {
                    let lower: String = try Warehouse.keyOf(p.get("stacked_on"))
                    let this: String = try Warehouse.keyOf(pallet.get("label"))
                    if lower == this {
                        stacked = true
                        break
                    }
                }
            }
        }
        if stacked {
            return "it is part of a stack of two pallets (take the stack apart first)"
        }
        let own: String = try Warehouse.keyOf(pallet.get("label"))
        for c in try Py.maps(project.get("consolidations")) {
            if Py.eq(c.get("status"), "approved") {
                for label in try members(c.get("labels")) {
                    if try Warehouse.keyOf(label) == own {
                        return "it is part of a consolidation that was approved and is not finished"
                    }
                }
            }
        }
        return nil
    }

    static func result(_ unit: PyDict) throws -> PyDict {
        let out = PyDict()
        out.put("contents", PyDict(try Py.map(unit.get("counts"))))
        out.put("boxes", unit.get("boxes"))
        out.put("length_cm", unit.get("length_cm"))
        out.put("width_cm", unit.get("width_cm"))
        out.put("height_cm", unit.get("height_cm"))
        out.put("space", unit.get("space"))
        out.put("ok", unit.get("ok"))
        out.put("unchanged", false)
        return out
    }

    static func pooled(_ project: PyDict, _ base: PyDict, _ groups: JMap<Group, PyDict>, _ cap: Double?,
                       _ timeLimit: Double) throws -> Arranged {
        let out = PyList()
        let left = PyList()
        let keys = JList<Group>(groups.keySet())
        keys.sort { (a: Group, b: Group) -> Int in
            return a.compareTo(b)
        }
        for g in keys {
            let got: Arranged = try arrange(project, base, groups.get(g)!, cap, timeLimit)
            for u in try Py.maps(got.pallets) {
                out.add(try result(u))
            }
            left.addAll(got.left)
        }
        return Arranged(out, left)
    }

    private final class Standing {
        var label: Any? = nil
        var contents: PyDict = PyDict()
        var unit: PyDict? = nil
        var groups: JSet<Group> = JSet<Group>()
        var gone: Bool = false
        var volume: Double = 0.0

        init() {
        }
    }

    private static func volumeOf(_ byId: JMap<String, PyDict>, _ contents: PyDict) throws -> Double {
        let sum = Models.Sum()
        for e in contents.entrySet() {
            let line: PyDict = try jNeed(byId.get(e.key))
            sum.add(try num(line, "length_cm") * num(line, "width_cm") * num(line, "height_cm") * d(e.value))
        }
        return sum.value()
    }

    /**
     * Empty whole pallets onto others where everything then still fits on one pallet. Boxes of
     * the receiving pallet are counted as staying where they are.
     */
    static func mergeWhole(_ project: PyDict, _ base: PyDict, _ pallets: PyList, _ deadline: Double) throws -> PyList {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let deckArea: Double = try num(base, "length_cm") * num(base, "width_cm")
        let room: Double = try deckArea * (num(base, "max_height_cm") - num(base, "deck_height_cm"))
        let state = JList<Standing>()
        for p in try Py.maps(pallets) {
            let s = Standing()
            s.label = p.get("label")
            s.contents = try contentsOf(p)
            s.groups = JSet<Group>()
            for c in try Py.maps(p.get("contents")) {
                s.groups.add(try groupOf(project, jNeed(at(byId, c.get("line_id")))))
            }
            state.add(s)
        }
        let donors = JList<Standing>(state)
        for s in state {
            s.volume = try volumeOf(byId, s.contents)
        }
        donors.sort { (p: Standing, q: Standing) -> Int in
            return cmp(p.volume, q.volume)
        }
        for donor in donors {
            if try Palletize.perf() > deadline {
                break
            }
            if donor.groups.size() != 1 || donor.unit != nil {
                continue
            }
            let receivers = JList<Standing>(state)
            for s in state {
                s.volume = try volumeOf(byId, s.contents)
            }
            receivers.sort { (p: Standing, q: Standing) -> Int in
                return cmp(-p.volume, -q.volume)
            }
            for recv in receivers {
                if recv === donor || recv.gone || !recv.groups.equals(donor.groups) {
                    continue
                }
                let combined = PyDict(recv.contents)
                for e in donor.contents.entrySet() {
                    combined.put(e.key, try whole(combined.getOrDefault(e.key, 0)) + whole(e.value))
                }
                if try volumeOf(byId, combined) > room * 0.98 {
                    continue
                }
                let got: Arranged = try arrange(project, base, combined, nil, 0.4)
                var fits: Bool = got.pallets.size() == 1 && got.left.isEmpty()
                if fits {
                    fits = Py.truthy(try Py.map(got.pallets.get(0)).get("ok"))
                }
                if fits {
                    recv.contents = combined
                    recv.unit = try Py.map(got.pallets.get(0))
                    donor.gone = true
                    break
                }
            }
        }
        let out = PyList()
        for s in state {
            if s.gone {
                continue
            }
            if s.unit != nil {
                let r: PyDict = try result(s.unit!)
                r.put("label", s.label)
                out.add(r)
            } else {
                out.add(Py.dict("contents", s.contents, "label", s.label, "unchanged", true, "boxes", PyList(),
                        "ok", true))
            }
        }
        return out
    }

    private static func contentsByLabel(_ pallets: PyList) throws -> JMap<String, PyDict> {
        let before = JMap<String, PyDict>()
        for p in try Py.maps(pallets) {
            before.put(try Py.s(p.get("label")), try contentsOf(p))
        }
        return before
    }

    private static func held(_ contents: PyDict?, _ lineId: String) throws -> Int {
        let n: Any? = contents == nil ? nil : contents!.get(lineId)
        return try n == nil ? 0 : whole(n)
    }

    // PORT: Java's record `Scored`, which is declared inside `labelResults`.
    private final class Scored {
        let score: Int
        let label: String
        let i: Int

        init(_ score: Int, _ label: String, _ i: Int) {
            self.score = score
            self.label = label
            self.i = i
        }
    }

    /**
     * Give each resulting pallet the label of the original pallet it shares most boxes with,
     * so that as few boxes as possible change pallets; the rest get new labels.
     */
    static func labelResults(_ project: PyDict, _ pallets: PyList, _ results: PyList) throws {
        let before: JMap<String, PyDict> = try contentsByLabel(pallets)
        let free = JSet<String>(before.keySet())
        let todo = JList<PyDict>()
        for r in try Py.maps(results) {
            if !Py.truthy(r.get("label")) {
                todo.add(r)
            }
        }
        for r in try Py.maps(results) {
            if let given = r.get("label") as? String {
                free.remove(given)
            }
        }
        let scored = JList<Scored>()
        for i in 0..<todo.size() {
            for label in free {
                var score: Int = 0
                for e in try Py.map(todo.get(i).get("contents")).entrySet() {
                    score += Swift.min(try whole(e.value), try held(before.get(label), e.key))
                }
                scored.add(Scored(score, label, i))
            }
        }
        scored.sort { (p: Scored, q: Scored) -> Int in
            var c: Int = jCompare(q.score, p.score)
            if c == 0 {
                c = Json.compareCodePoints(p.label, q.label)
            }
            return c != 0 ? c : jCompare(p.i, q.i)
        }
        let done = JSet<Int>()
        for s in scored {
            if s.score <= 0 || done.contains(s.i) || !free.contains(s.label) {
                continue
            }
            todo.get(s.i).put("label", s.label)
            done.add(s.i)
            free.remove(s.label)
        }
        let taken = JSet<String>()
        for p in try Py.maps(project.get("pallets")) {
            taken.add(try Warehouse.keyOf(p.get("label")))
        }
        var n: Int = 1
        for r in todo {
            if Py.truthy(r.get("label")) {
                continue
            }
            while taken.contains(try Warehouse.keyOf(newLabel(n))) {
                n += 1
            }
            r.put("label", newLabel(n))
            r.put("new", true)
            taken.add(try Warehouse.keyOf(r.get("label")))
        }
    }

    private static func newLabel(_ n: Int) -> String {
        return "CON-" + jPad(n, 3)
    }

    // PORT: Java's `Object[] {label, n}` of `transfers`: a pallet and the boxes it still has to give or take.
    private final class Share {
        let label: String
        var n: Int

        init(_ label: String, _ n: Int) {
            self.label = label
            self.n = n
        }
    }

    /**
     * The box moves that turn the original pallets into the resulting ones. Boxes of a line
     * that are on a pallet before and after stay; the rest go from the pallets that have too
     * many to the pallets that have too few.
     */
    static func transfers(_ project: PyDict, _ pallets: PyList, _ results: PyList) throws -> PyList {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let before: JMap<String, PyDict> = try contentsByLabel(pallets)
        let after = JMap<String, PyDict>()
        for r in try Py.maps(results) {
            after.put(try Py.s(r.get("label")), try Py.map(r.get("contents")))
        }
        let lineIds = JSet<String>()
        for c in before.values() {
            lineIds.addAll(c.keySet())
        }
        for c in after.values() {
            lineIds.addAll(c.keySet())
        }
        let out = PyList()
        for lineId in sortedTexts(lineIds) {
            let give = JList<Share>()
            let take = JList<Share>()
            for e in before.entrySet() {
                let n: Int = try held(e.value, lineId) - held(after.get(e.key), lineId)
                if n > 0 {
                    give.add(Share(e.key, n))
                }
            }
            for e in after.entrySet() {
                let n: Int = try held(e.value, lineId) - held(before.get(e.key), lineId)
                if n > 0 {
                    take.add(Share(e.key, n))
                }
            }
            let found: PyDict? = byId.get(lineId)
            if found == nil {
                throw IllegalStateException("No freight record " + lineId + ".")
            }
            let line: PyDict = found!
            for t in take {
                for g in give {
                    if t.n <= 0 {
                        break
                    }
                    let n: Int = Swift.min(t.n, g.n)
                    if n > 0 {
                        out.add(Py.dict("line_id", lineId, "sku", line.get("sku"), "name", line.get("name"), "from", g.label,
                                "to", t.label, "count", n, "done", false))
                        t.n = t.n - n
                        g.n = g.n - n
                    }
                }
            }
        }
        try out.sort { (x: Any?, y: Any?) throws -> Int in
            let p: PyDict = try Py.map(x)
            let q: PyDict = try Py.map(y)
            var c: Int = Json.compareCodePoints(try Py.s(p.get("from")), try Py.s(q.get("from")))
            if c == 0 {
                c = Json.compareCodePoints(try Py.s(p.get("to")), try Py.s(q.get("to")))
            }
            return c != 0 ? c : Json.compareCodePoints(try Py.s(p.get("sku")), try Py.s(q.get("sku")))
        }
        return out
    }

    static func conserved(_ pallets: PyList, _ results: PyList) throws -> Bool {
        let a = JMap<String, Int>()
        let b = JMap<String, Int>()
        for p in try Py.maps(pallets) {
            for c in try Py.maps(p.get("contents")) {
                a.merge(try Py.s(c.get("line_id")), try whole(c.get("count"))) { (x: Int, y: Int) -> Int in x + y }
            }
        }
        for r in try Py.maps(results) {
            for e in try Py.map(r.get("contents")).entrySet() {
                b.merge(e.key, try whole(e.value)) { (x: Int, y: Int) -> Int in x + y }
            }
        }
        for e in b.entrySet() {
            if e.value == 0 {
                b.remove(e.key)
            }
        }
        return sameCounts(a, b)
    }

    private static func contentRows(_ byId: JMap<String, PyDict>, _ contents: PyDict) throws -> PyList {
        let entries = JList<(key: String, value: Any?)>(contents.entrySet())
        try entries.sort { (p: (key: String, value: Any?), q: (key: String, value: Any?)) throws -> Int in
            return Json.compareCodePoints(try Py.s(jNeed(byId.get(p.key)).get("sku")), try Py.s(jNeed(byId.get(q.key)).get("sku")))
        }
        let out = PyList()
        for e in entries {
            let line: PyDict = try jNeed(byId.get(e.key))
            out.add(Py.dict("line_id", e.key, "count", e.value, "sku", line.get("sku"), "name", line.get("name")))
        }
        return out
    }

    private static func beforeOf(_ chosen: PyList, _ views: JMap<String, PyDict>) throws -> PyDict {
        let out = PyDict()
        for p in try Py.maps(chosen) {
            let v: PyDict = try jNeed(at(views, p.get("label")))
            let row = PyDict()
            row.put("contents", try contentsOf(p))
            row.put("height_cm", v.get("height_cm"))
            row.put("gross_kg", v.get("gross_kg"))
            row.put("dims_source", v.get("dims_source"))
            row.put("boxes", v.get("boxes"))
            row.put("packing_status", p.get("packing_status"))
            out.put(try Py.s(p.get("label")), row)
        }
        return out
    }

    private static func actualSize(_ source: Any?) -> Bool {
        let s: String? = jValue(source) as? String
        return s == "measured" || s == "arrangement" || s == "measured_height"
    }

    private static func labelsOf(_ chosen: PyList) throws -> PyList {
        let out = PyList()
        for p in try Py.maps(chosen) {
            out.add(p.get("label"))
        }
        return out
    }

    private static func notRebuilt() -> PyDict {
        return Py.dict("ok", true, "problems", PyList(),
                "notes", Py.listOf("Not rebuilt: this pallet stays as it is."))
    }

    /**
     * Consolidation without touching a box: whole pallets set on top of each other and banded
     * together. `stackPairs(project, pallets)` gives (pairs, why not) from the stacking checks.
     */
    private static func stackPlan(_ project: PyDict, _ chosen: PyList, _ stackPairs: StackPairs?,
                                  _ trailerFit: TrailerFit?, _ t0: Double) throws -> PyDict {
        if stackPairs == nil {
            throw Warehouse.WarehouseError("Stacking whole pallets is not available here.")
        }
        try refresh(project)
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let pallets: JList<PyDict> = try Py.maps(chosen)
        let views = JMap<String, PyDict>()
        for p in pallets {
            views.put(try Py.s(p.get("label")), try Warehouse.view(project, p))
        }
        let found: Stacking = try stackPairs!(project, chosen)
        let pairs: PyList = found.pairs
        let blocked: PyList = found.blocked
        let role = PyDict()
        for x in try Py.maps(pairs) {
            role.put(try Py.s(x.get("lower")), Py.dict("role", "lower", "with", x.get("upper"), "status", x.get("status")))
            role.put(try Py.s(x.get("upper")), Py.dict("role", "upper", "with", x.get("lower"), "status", x.get("status")))
        }
        let rows = PyList()
        for p in pallets {
            let v: PyDict = try jNeed(at(views, p.get("label")))
            let contents: PyDict = try contentsOf(p)
            let row = PyDict()
            row.put("label", p.get("label"))
            row.put("new", false)
            row.put("unchanged", true)
            row.put("contents", try contentRows(byId, contents))
            row.put("boxes_total", v.get("boxes"))
            row.put("sources", Py.dict(p.get("label"), v.get("boxes")))
            row.put("length_cm", v.get("length_cm"))
            row.put("width_cm", v.get("width_cm"))
            row.put("height_cm", v.get("height_cm"))
            row.put("gross_kg", v.get("gross_kg"))
            row.put("dims_source", v.get("dims_source"))
            row.put("arrangement", nil)
            row.put("metrics", nil)
            row.put("validation", notRebuilt())
            row.put("restrictions", try restrictions(project, contents))
            var stack: Any? = nil
            if let own = p.get("label") as? String {
                stack = role.get(own)
            }
            row.put("stack", stack)
            rows.add(row)
        }
        let moves = PyList()
        for x in try Py.maps(pairs) {
            let lower: PyDict = try jNeed(at(views, x.get("lower")))
            let upper: PyDict = try jNeed(at(views, x.get("upper")))
            let move = PyDict()
            move.put("kind", "stack")
            move.put("line_id", "")
            move.put("sku", "")
            move.put("name", "")
            move.put("from", x.get("upper"))
            move.put("to", x.get("lower"))
            move.put("count", upper.get("boxes"))
            move.put("done", false)
            move.put("status", x.get("status"))
            move.put("reasons", x.get("reasons"))
            let lowerHeight: Any = try requireNonNull(lower.get("height_cm"))
            let upperHeight: Any = try requireNonNull(upper.get("height_cm"))
            move.put("height_cm", try Values.round(try Values.add(lowerHeight, upperHeight), 2))
            if lower.get("gross_kg") == nil || upper.get("gross_kg") == nil {
                move.put("gross_kg", nil)
            } else {
                move.put("gross_kg", try Values.round(try Values.add(lower.get("gross_kg"), upper.get("gross_kg")), 2))
            }
            moves.add(move)
        }
        let n: Int = chosen.size()
        let k: Int = pairs.size()
        var fitBefore: PyDict? = nil
        var fitAfter: PyDict? = nil
        if trailerFit != nil {
            fitBefore = try trailerFit!(project, chosen, nil)
            let after: PyDict = try Py.copyMap(project)
            for x in try Py.maps(pairs) {
                try Warehouse.find(after, x.get("upper")).put("stacked_on", x.get("lower"))
            }
            fitAfter = try trailerFit!(after, chosen, nil)
        }
        let heights = PyList()
        let gross = PyList()
        var grossKnown = true
        var estimated = false
        let boxCounts = PyList()
        for v in views.values() {
            if v.get("height_cm") != nil {
                heights.add(v.get("height_cm"))
            }
            gross.add(v.get("gross_kg"))
            grossKnown = grossKnown && v.get("gross_kg") != nil
            estimated = estimated || !actualSize(v.get("dims_source"))
            boxCounts.add(v.get("boxes"))
        }
        var total: Any? = nil
        if grossKnown {
            total = try Values.round(try Values.sum(gross), 2)
        }
        var unverified: Int = 0
        for x in try Py.maps(pairs) {
            if !Py.eq(x.get("status"), "verified") {
                unverified += 1
            }
        }
        let notes = PyList()
        if estimated {
            notes.add("Heights of the pallets are estimates where nobody measured them.")
        }
        let left = PyList()
        for p in pallets {
            var paired = false
            if let own = p.get("label") as? String {
                paired = role.containsKey(own)
            }
            if !paired {
                left.add(p.get("label"))
            }
        }
        if !left.isEmpty() {
            var why: Any? = nil
            for b in try Py.maps(blocked) {
                if left.contains(b.get("label")) {
                    why = b.get("reason")
                    break
                }
            }
            var reason: String = ""
            if Py.truthy(why) {
                reason = " (" + (try Values.str(why)) + ")"
            }
            var text: String = String(left.size()) + " pallet" + (left.size() != 1 ? "s stay" : " stays") + " on the floor by "
            text += (left.size() != 1 ? "themselves" : "itself") + ": no partner passed the stacking checks"
            text += reason + "."
            notes.add(text)
        }
        if pairs.isEmpty() {
            notes.add("No change is proposed: no two of these pallets may be stacked. Enter the pallet's own weight "
                    + "and what a pallet can carry on top, or use another strategy.")
        }
        let vnotes: PyList = Py.listOf("Stack only on a level top, with the upper pallet fully supported, and band the two "
                + "pallets together before they are moved.")
        if unverified != 0 {
            vnotes.add(String(unverified) + " stack" + (unverified != 1 ? "s are" : " is") + " UNVERIFIED: a weight or a load-bearing "
                    + "figure is missing. Not a validated stack.")
        }
        var statement: String = "Whole-pallet stacking: " + String(n) + " pallets become " + String(n - k)
        statement += " floor positions in " + String(k) + " stack" + (k != 1 ? "s" : "")
        statement += " of two. No box is moved by hand. A heuristic pairing, not a proven maximum."
        if total == nil {
            statement += " Weights are NOT validated: see the notes."
            vnotes.add("Weight NOT validated: the gross weight of at least one of these pallets is not known.")
        }
        var tallestAfter: Any? = nil
        if !heights.isEmpty() {
            let all = PyList()
            for m in try Py.maps(moves) {
                all.add(m.get("height_cm"))
            }
            all.addAll(heights)
            tallestAfter = try firstMax(all)
        }
        var tallestBefore: Any? = nil
        if !heights.isEmpty() {
            tallestBefore = try firstMax(heights)
        }
        let metrics = PyDict()
        metrics.put("original_pallets", n)
        metrics.put("proposed_pallets", n)
        metrics.put("eliminated", 0)
        metrics.put("reduction_pct", 0.0)
        metrics.put("stacks", k)
        metrics.put("floor_positions_before", n)
        metrics.put("floor_positions_after", n - k)
        metrics.put("boxes_total", try Values.sum(boxCounts))
        metrics.put("boxes_to_transfer", 0)
        metrics.put("transfer_steps", k)
        metrics.put("pallets_touched", 2 * k)
        metrics.put("handling_minutes_estimate", 0.0)
        metrics.put("tallest_before_cm", tallestBefore)
        metrics.put("tallest_after_cm", tallestAfter)
        metrics.put("gross_before_kg", total)
        metrics.put("gross_after_kg", total)
        metrics.put("envelope_utilization_after", nil)
        metrics.put("trailer_before", fitBefore)
        metrics.put("trailer_after", fitAfter)
        metrics.put("runtime_s", Py.round(try Palletize.perf() - t0, 2))
        let out = PyDict()
        out.put("id", "con-" + Palletize.ids())
        out.put("created_at", try Warehouse.now())
        out.put("status", "proposed")
        out.put("kind", "stack")
        out.put("strategy", "stack_pallets")
        out.put("target", nil)
        out.put("target_met", nil)
        out.put("labels", try labelsOf(chosen))
        out.put("before", try beforeOf(chosen, views))
        out.put("result", rows)
        out.put("eliminated", PyList())
        out.put("transfers", moves)
        out.put("metrics", metrics)
        let validated: Bool = total != nil && unverified == 0
        out.put("validation", Py.dict("ok", true, "problems", PyList(), "weight_validated", validated, "notes", vnotes))
        out.put("candidates", PyList())
        out.put("notes", notes)
        out.put("statement", statement)
        return out
    }

    private final class Candidate {
        var name: String
        var results: PyList
        var transfers: PyList
        var count: Int
        var moved: Int
        var envelopeUtilization: Double
        var fit: PyDict? = nil

        init(_ name: String, _ results: PyList, _ transfers: PyList, _ count: Int, _ moved: Int,
             _ envelopeUtilization: Double) {
            self.name = name
            self.results = results
            self.transfers = transfers
            self.count = count
            self.moved = moved
            self.envelopeUtilization = envelopeUtilization
        }

        func fitFigure(_ key: String) throws -> Double {
            let v: Any? = fit == nil ? nil : fit!.get(key)
            return try Py.truthy(v) ? Palletize.d(v) : 0.0
        }
    }

    private static func byCountThenMoved(_ p: Candidate, _ q: Candidate) -> Int {
        let c: Int = jCompare(p.count, q.count)
        return c != 0 ? c : jCompare(p.moved, q.moved)
    }

    public static func consolidate(_ project: PyDict, _ request: PyDict) throws -> PyDict {
        return try consolidate(project, request, nil, nil, nil)
    }

    /**
     * Propose a consolidation of the chosen pallets. Returns the plan; stores nothing.
     *
     * `request`: `labels` (or `all`: every eligible pallet, optionally of one
     * `destination`), `strategy`, `target` (wanted number of resulting pallets,
     * optional). `trailerFit(project, chosen, results)` gives figures of how a result loads
     * into the selected truck, or is nil when there is no truck.
     */
    public static func consolidate(_ project: PyDict, _ request: PyDict, _ progress: Planner.Progress?,
                                   _ trailerFit: TrailerFit?, _ stackPairs: StackPairs?) throws -> PyDict {
        let t0: Double = try Palletize.perf()
        let s: PyDict = try Py.map(project.get("pallet_settings"))
        let strategy: Any? = Py.truthy(request.get("strategy")) ? request.get("strategy") : s.get("strategy")
        // the strategy as text, for `"...".equals(strategy)`
        let strategyText: String? = strategy as? String
        var strategyLabel: String? = nil
        for x in try Py.maps(Warehouse.STRATEGIES) {
            if Py.eq(x.get("key"), strategy) {
                strategyLabel = try Py.sN(x.get("label"))
                break
            }
        }
        if strategyLabel == nil {
            throw Warehouse.WarehouseError("That consolidation strategy is not known.")
        }
        let refused = JList<String>()
        let chosen = PyList()
        if Py.truthy(request.get("all")) {
            let destination: Any? = request.get("destination")
            let wanted: String = try Py.truthy(destination) ? Py.s(destination) : ""
            let want: String = try Labels.casefold(try Values.strip(wanted))
            for p in try Py.maps(project.get("pallets")) {
                if try eligible(project, p) != nil {
                    continue
                }
                if !want.isEmpty {
                    let to: String = try Labels.casefold(try Py.s(try Warehouse.view(project, p).get("destination")))
                    if !(to == want) {
                        continue
                    }
                }
                chosen.add(p)
            }
        } else {
            let keys = JSet<String>()
            for x in try each(request.get("labels")) {
                keys.add(try Warehouse.keyOf(x))
            }
            for label in keys {
                let p: PyDict = try Warehouse.find(project, label)
                let why: String? = try eligible(project, p)
                if why != nil {
                    refused.add((try Values.str(p.get("label"))) + ": " + why!)
                } else {
                    chosen.add(p)
                }
            }
        }
        if !refused.isEmpty() {
            throw Warehouse.WarehouseError("These pallets cannot be consolidated. " + jJoin("; ", refused) + ".")
        }
        if chosen.size() < 2 {
            throw Warehouse.WarehouseError("Choose at least two pallets that hold boxes and are not loaded.")
        }
        let pallets: JList<PyDict> = try Py.maps(chosen)
        let base: PyDict = try Warehouse.baseOf(project, pallets.get(0))
        for p in pallets {
            if !Py.eq(try Warehouse.baseOf(project, p), base) {
                throw Warehouse.WarehouseError(
                        "The chosen pallets are of different pallet types. Consolidate pallets of one type at a time.")
            }
        }
        if strategyText == "stack_pallets" {
            return try stackPlan(project, chosen, stackPairs, trailerFit, t0)
        }
        let targetGiven: Any? = request.get("target")
        var targetValue: Any? = nil
        if targetGiven != nil && !((targetGiven as? String) == "") {
            do {
                targetValue = try Values.toInt(targetGiven)
            } catch is Values.Refused {
                throw Warehouse.WarehouseError("The target number of pallets must be a whole number.")
            }
            if try whole(targetValue) < 1 {
                throw Warehouse.WarehouseError("The target number of pallets must be 1 or more.")
            }
        }
        let hasTarget: Bool = targetValue != nil
        let target: Int = try hasTarget ? whole(targetValue) : 0

        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        let groups = JMap<Group, PyDict>()
        for p in pallets {
            for c in try Py.maps(p.get("contents")) {
                let group: Group = try groupOf(project, jNeed(at(byId, c.get("line_id"))))
                let g: PyDict = groups.computeIfAbsent(group) { (x: Group) -> PyDict in
                    return PyDict()
                }
                let lineId: String = try Py.s(c.get("line_id"))
                g.put(lineId, try held(g, lineId) + whole(c.get("count")))
            }
        }
        let original: Int = chosen.size()
        let notes = PyList()
        var step: Int = 0
        let tick: (String) throws -> Void = { (text: String) throws -> Void in
            step += 1
            if progress != nil {
                try progress!(Py.dict("stage", text, "fraction", Palletize.smaller(0.95, Double(step) / 8.0)))
            }
        }

        var cands = JMap<String, PyList>()
        try tick("Arranging the boxes on as few pallets as possible")
        let fullRun: Arranged = try pooled(project, base, groups, nil, 1.0)
        let full: PyList = fullRun.pallets
        if !fullRun.left.isEmpty() {
            let names = JSet<String>()
            for x in try Py.maps(fullRun.left) {
                names.add(try nameOf(jNeed(at(byId, x.get("line_id"))), try Py.s(x.get("line_id"))))
            }
            let sorted: JList<String> = sortedTexts(names)
            throw Warehouse.WarehouseError("Some boxes (" + jJoin(", ", sorted.subList(0, Swift.min(5, sorted.size())))
                    + ") fit on no pallet of this type within its limits, so these pallets "
                    + "cannot be rebuilt. Check the pallet's maximum height and weight.")
        }
        cands.put("Fewest pallets", full)
        try tick("Trying to empty whole pallets onto others")
        cands.put("Whole pallets moved", try mergeWhole(project, base, chosen, t0 + 20))
        var truck: PyDict? = nil
        let trucks: JList<PyDict> = try Py.maps(project.get("trucks"))
        for t in trucks {
            if Py.eq(t.get("id"), project.get("active_truck_id")) {
                truck = t
                break
            }
        }
        if !Py.truthy(truck) {
            truck = trucks.isEmpty() ? nil : trucks.get(0)
        }
        var mayStack: Bool = Py.truthy(truck)
        if mayStack {
            mayStack = try Planner.truckProblems(truck!).isEmpty()
        }
        if mayStack {
            mayStack = !Py.eq(s.get("stack_mode"), "single")
        }
        if mayStack {
            let inside: Double = try num(truck!, "height_cm") - num(truck!, "clearance_top_cm")
            let door: Double = try Py.truthy(truck!.get("door_height_cm")) ? num(truck!, "door_height_cm") : num(truck!, "height_cm")
            let usable: Double = smaller(inside, door)
            let half: Double = try (usable - num(s, "stack_clearance_cm")) / 2
            var room: Bool = try num(base, "deck_height_cm") + 10 < half
            if room {
                room = try half < num(base, "max_height_cm")
            }
            if room {
                try tick("Trying shorter pallets that can be double stacked")
                let shortRun: Arranged = try pooled(project, base, groups, half, 0.8)
                if shortRun.left.isEmpty() {
                    cands.put("Short pallets for double stacking", shortRun.pallets)
                }
            }
        }
        var targetMet: Bool? = nil
        if hasTarget {
            let least: Int = full.size()
            if target < least {
                targetMet = false
                var text: String = "A target of " + String(target) + " pallet" + (target != 1 ? "s" : "")
                text += " was not reached: the fewest pallets " + "found within the pallet limits is " + String(least) + "."
                notes.add(text)
            } else {
                try tick("Looking for an arrangement on " + String(target) + " pallets")
                var lo: Double = try num(base, "deck_height_cm") + 5.0
                var hi: Double = try num(base, "max_height_cm")
                var found: PyList? = nil
                if least == target {
                    found = full
                }
                for _ in 0..<9 {
                    if found != nil && found!.size() == target {
                        break
                    }
                    let mid: Double = (lo + hi) / 2
                    let tried: Arranged = try pooled(project, base, groups, mid, 0.5)
                    let units: PyList = tried.pallets
                    if !tried.left.isEmpty() || units.size() > target {
                        lo = mid
                    } else {
                        hi = mid
                        if found == nil || abs(units.size() - target) <= abs(found!.size() - target) {
                            found = units
                        }
                    }
                }
                if found != nil {
                    cands = JMap<String, PyList>()
                    cands.put("On " + String(found!.size()) + " pallets", found!)
                    targetMet = found!.size() == target
                    if !targetMet! {
                        notes.add("No arrangement on exactly " + String(target) + " pallets was found; the closest has "
                                + String(found!.size()) + ".")
                    }
                }
                if target >= original {
                    notes.add("The target (" + String(target) + ") is not lower than the number of pallets chosen ("
                            + String(original) + ").")
                }
            }
        }

        // ---- measure every candidate
        let rows = JList<Candidate>()
        for cand in cands.entrySet() {
            let results: PyList = cand.value
            if try !conserved(chosen, results) {
                continue                       // never offered: boxes would be lost or doubled
            }
            try labelResults(project, chosen, results)
            let moves: PyList = try Palletize.transfers(project, chosen, results)
            var bad: Int = 0
            for r in try Py.maps(results) {
                if Py.truthy(r.get("unchanged")) {
                    continue
                }
                let check: PyDict = try validation(project, base, r, try Py.map(r.get("contents")))
                r.put("validation", check)
                r.put("metrics", try measure(project, base, try boxesOf(r.get("boxes"))))
                bad += Py.truthy(check.get("ok")) ? 0 : 1
            }
            if bad != 0 {
                continue
            }
            var moved: Int = 0
            for m in try Py.maps(moves) {
                moved += try whole(m.get("count"))
            }
            let envSum = Models.Sum()
            let volSum = Models.Sum()
            for r in try Py.maps(results) {
                if !Py.truthy(r.get("unchanged")) {
                    let m: PyDict = try Py.map(r.get("metrics"))
                    let deckArea: Double = try num(base, "length_cm") * num(base, "width_cm")
                    envSum.add(try deckArea * (num(m, "height_cm") - num(base, "deck_height_cm")))
                    volSum.add(try num(m, "product_volume_m3"))
                }
            }
            let env: Double = envSum.value() / 1e6
            let vol: Double = volSum.value()
            let utilization: Double = env > 0 ? Py.round(vol / env, 4) : 0.0
            rows.add(Candidate(cand.key, results, moves, results.size(), moved, utilization))
        }
        if rows.isEmpty() {
            throw Warehouse.WarehouseError("No consolidation of these pallets passed the checks.")
        }
        // leaving the pallets as they are is always a candidate, so a proposal is never worse than doing nothing
        let keep = PyList()
        for p in pallets {
            keep.add(Py.dict("contents", try contentsOf(p), "label", p.get("label"), "unchanged", true,
                    "boxes", PyList(), "ok", true))
        }
        rows.add(Candidate("No change", keep, PyList(), original, 0, 0.0))

        var useFit: Bool = trailerFit != nil && truck != nil
                && (strategyText == "best_trailer_fit" || strategyText == "balanced")
        var fitBefore: PyDict? = nil
        if trailerFit != nil && truck != nil {
            try tick("Loading each result into the selected truck")
            do {
                fitBefore = try trailerFit!(project, chosen, nil)
                for row in rows {
                    if useFit || !(row.name == "No change") {
                        if row.name == "No change" {
                            row.fit = fitBefore
                        } else {
                            row.fit = try trailerFit!(project, chosen, row.results)
                        }
                    }
                }
            } catch let e as Planner.PlanError {
                notes.add("The trailer fit was not evaluated: " + (e.message ?? "null"))
                useFit = false
            }
        }

        let real = JList<Candidate>()
        for r in rows {
            if !(r.name == "No change") {
                real.add(r)
            }
        }
        var best: Candidate
        if strategyText == "min_pallets" {
            best = firstMin(rows) { (p: Candidate, q: Candidate) -> Int in
                return byCountThenMoved(p, q)
            }
        } else if strategyText == "max_utilization" {
            let fewer = JList<Candidate>()
            for r in real {
                if r.count < original {
                    fewer.add(r)
                }
            }
            best = firstMin(fewer.isEmpty() ? real : fewer) { (p: Candidate, q: Candidate) -> Int in
                let c: Int = cmp(-p.envelopeUtilization, -q.envelopeUtilization)
                return c != 0 ? c : byCountThenMoved(p, q)
            }
        } else if strategyText == "min_handling" {
            let fewer = JList<Candidate>()
            for r in rows {
                if r.count < original {
                    fewer.add(r)
                }
            }
            if fewer.isEmpty() {
                best = rows.get(rows.size() - 1)
            } else {
                best = firstMin(fewer) { (p: Candidate, q: Candidate) -> Int in
                    let c: Int = jCompare(p.moved, q.moved)
                    return c != 0 ? c : jCompare(p.count, q.count)
                }
            }
        } else if strategyText == "best_trailer_fit" && useFit {
            best = try firstMin(rows) { (p: Candidate, q: Candidate) throws -> Int in
                var c: Int = cmp(-(try p.fitFigure("loaded_product_m3")), -(try q.fitFigure("loaded_product_m3")))
                if c == 0 {
                    c = cmp(-(try p.fitFigure("loaded_boxes")), -(try q.fitFigure("loaded_boxes")))
                }
                if c == 0 {
                    c = cmp(try p.fitFigure("load_length_cm"), try q.fitFigure("load_length_cm"))
                }
                return c != 0 ? c : byCountThenMoved(p, q)
            }
        } else {
            // balanced: pallets saved count most, then how the result loads, then the handling work
            var boxes: Int = 0
            for p in pallets {
                for c in try Py.maps(p.get("contents")) {
                    boxes += try whole(c.get("count"))
                }
            }
            let totalBoxes: Int = boxes != 0 ? boxes : 1
            var highestFit: Double = try rows.get(0).fitFigure("loaded_product_m3")
            var fewest: Int = rows.get(0).count
            for r in rows {
                highestFit = larger(highestFit, try r.fitFigure("loaded_product_m3"))
                fewest = Swift.min(fewest, r.count)
            }
            let topFit: Double = highestFit != 0 ? highestFit : 1.0
            let mostSaved: Int = Swift.max(1, original - fewest)
            let withFit: Bool = useFit
            let score: (Candidate) throws -> Double = { (r: Candidate) throws -> Double in
                let saved: Double = Double(original - r.count) / Double(mostSaved)
                let handling: Double = Double(r.moved) / Double(totalBoxes)
                var fit: Double = 0.0
                if withFit {
                    fit = try r.fitFigure("loaded_product_m3") / topFit
                }
                return -(0.5 * saved + (withFit ? 0.3 * fit : 0.0) - 0.2 * handling)
            }
            best = try firstMin(rows) { (p: Candidate, q: Candidate) throws -> Int in
                let c: Int = cmp(Py.round(try score(p), 6), Py.round(try score(q), 6))
                return c != 0 ? c : byCountThenMoved(p, q)
            }
            if strategyText == "best_trailer_fit" {
                notes.add("No usable truck is selected, so the Balanced ranking was used instead of Best Trailer Fit.")
            }
        }
        if hasTarget && targetMet != nil {
            let onTarget = JList<Candidate>()
            for r in real {
                if r.count == target {
                    onTarget.add(r)
                }
            }
            best = firstMin(onTarget.isEmpty() ? real : onTarget) { (p: Candidate, q: Candidate) -> Int in
                let c: Int = jCompare(abs(p.count - target), abs(q.count - target))
                return c != 0 ? c : jCompare(p.moved, q.moved)
            }
        }

        let results: PyList = best.results
        let moves: PyList = best.transfers
        let views = JMap<String, PyDict>()
        for p in pallets {
            views.put(try Py.s(p.get("label")), try Warehouse.view(project, p))
        }
        // PORT: Java's `Set<Object>` of labels (and of the pallets touched, further down) is a list
        // without equal values here; only `contains` and the size are asked of it.
        let afterLabels = PyList()
        for r in try Py.maps(results) {
            addDistinct(afterLabels, r.get("label"))
        }
        let eliminated = PyList()
        for p in pallets {
            if !afterLabels.contains(p.get("label")) {
                eliminated.add(p.get("label"))
            }
        }
        let outResults = PyList()
        for r in try Py.maps(results) {
            let sources = PyDict()
            let before: PyDict? = at(views, r.get("label"))
            var own = PyDict()
            for p in pallets {
                if Py.eq(p.get("label"), r.get("label")) {
                    own = try contentsOf(p)
                    break
                }
            }
            let contents: PyDict = try Py.map(r.get("contents"))
            var stay: Int = 0
            var boxesTotal: Int = 0
            for e in contents.entrySet() {
                stay += Swift.min(try whole(e.value), try held(own, e.key))
                boxesTotal += try whole(e.value)
            }
            if stay != 0 {
                sources.put(try Py.s(r.get("label")), stay)
            }
            for m in try Py.maps(moves) {
                if Py.eq(m.get("to"), r.get("label")) {
                    let from: String = try Py.s(m.get("from"))
                    sources.put(from, try held(sources, from) + whole(m.get("count")))
                }
            }
            let row = PyDict()
            row.put("label", r.get("label"))
            row.put("new", Py.truthy(r.get("new")))
            row.put("unchanged", Py.truthy(r.get("unchanged")))
            row.put("contents", try contentRows(byId, contents))
            row.put("boxes_total", boxesTotal)
            row.put("sources", sources)
            if Py.truthy(r.get("unchanged")) {
                row.put("length_cm", before!.get("length_cm"))
                row.put("width_cm", before!.get("width_cm"))
                row.put("height_cm", before!.get("height_cm"))
                row.put("gross_kg", before!.get("gross_kg"))
                row.put("dims_source", before!.get("dims_source"))
                row.put("arrangement", nil)
                row.put("metrics", nil)
                row.put("validation", notRebuilt())
                row.put("restrictions", try restrictions(project, contents))
            } else {
                row.put("length_cm", r.get("length_cm"))
                row.put("width_cm", r.get("width_cm"))
                row.put("height_cm", r.get("height_cm"))
                row.put("gross_kg", try Py.map(r.get("metrics")).get("gross_kg"))
                row.put("dims_source", "proposed")
                let arrangement = PyDict()
                arrangement.put("boxes", r.get("boxes"))
                arrangement.put("length_cm", r.get("length_cm"))
                arrangement.put("width_cm", r.get("width_cm"))
                arrangement.put("height_cm", r.get("height_cm"))
                arrangement.put("space", r.get("space"))
                arrangement.put("source", "consolidation")
                arrangement.put("steps", try buildSteps(project, base, try boxesOf(r.get("boxes"))))
                row.put("arrangement", arrangement)
                row.put("metrics", r.get("metrics"))
                row.put("validation", r.get("validation"))
                row.put("restrictions", try restrictions(project, contents))
            }
            outResults.add(row)
        }

        var moved: Int = 0
        let touched = PyList()
        for m in try Py.maps(moves) {
            moved += try whole(m.get("count"))
            addDistinct(touched, m.get("from"))
            addDistinct(touched, m.get("to"))
        }
        let heightsBefore = PyList()
        let grossBefore = PyList()
        let boxCounts = PyList()
        var grossBeforeKnown = true
        var allKnown = true
        var estimated = false
        for v in views.values() {
            if v.get("height_cm") != nil {
                heightsBefore.add(v.get("height_cm"))
            }
            grossBefore.add(v.get("gross_kg"))
            grossBeforeKnown = grossBeforeKnown && v.get("gross_kg") != nil
            allKnown = allKnown && Py.eq(v.get("weight_status"), "known")
            estimated = estimated || !actualSize(v.get("dims_source"))
            boxCounts.add(v.get("boxes"))
        }
        var builtValidated = true
        let heightsAfter = PyList()
        let grossAfter = PyList()
        var grossAfterKnown = true
        for r in try Py.maps(outResults) {
            if !Py.truthy(r.get("unchanged")) {
                if !Py.truthy(try Py.map(r.get("validation")).get("weight_validated")) {
                    builtValidated = false
                }
            }
            if r.get("height_cm") != nil {
                heightsAfter.add(r.get("height_cm"))
            }
            grossAfter.add(r.get("gross_kg"))
            grossAfterKnown = grossAfterKnown && r.get("gross_kg") != nil
        }
        let weightOk: Bool = builtValidated && allKnown
        let proposed: Int = outResults.size()
        var tallestBefore: Any? = nil
        if !heightsBefore.isEmpty() {
            tallestBefore = try firstMax(heightsBefore)
        }
        var tallestAfter: Any? = nil
        if !heightsAfter.isEmpty() {
            tallestAfter = try firstMax(heightsAfter)
        }
        var grossBeforeTotal: Any? = nil
        if grossBeforeKnown {
            grossBeforeTotal = try Values.round(try Values.sum(grossBefore), 2)
        }
        var grossAfterTotal: Any? = nil
        if grossAfterKnown {
            grossAfterTotal = try Values.round(try Values.sum(grossAfter), 2)
        }
        var envelopeAfter: Any? = nil
        if best.envelopeUtilization != 0 {
            envelopeAfter = best.envelopeUtilization
        }
        let metrics = PyDict()
        metrics.put("original_pallets", original)
        metrics.put("proposed_pallets", proposed)
        metrics.put("eliminated", original - proposed)
        metrics.put("reduction_pct", Py.round(100.0 * Double(original - proposed) / Double(original), 1))
        metrics.put("boxes_total", try Values.sum(boxCounts))
        metrics.put("boxes_to_transfer", moved)
        metrics.put("transfer_steps", moves.size())
        metrics.put("pallets_touched", touched.size())
        metrics.put("handling_minutes_estimate", Py.round(Double(moved) * SECONDS_PER_BOX / 60, 1))
        metrics.put("tallest_before_cm", tallestBefore)
        metrics.put("tallest_after_cm", tallestAfter)
        metrics.put("gross_before_kg", grossBeforeTotal)
        metrics.put("gross_after_kg", grossAfterTotal)
        metrics.put("envelope_utilization_after", envelopeAfter)
        metrics.put("trailer_before", fitBefore)
        metrics.put("trailer_after", best.fit)
        metrics.put("runtime_s", Py.round(try Palletize.perf() - t0, 2))
        if estimated {
            notes.add("Heights of the original pallets are estimates where nobody measured them.")
        }
        if moved == 0 {
            notes.add("No change is proposed: no consolidation of these pallets was better under the chosen strategy.")
        }
        let problems = PyList()
        // PORT: Java's `LinkedHashSet<Object>` of notes: a list without equal values, in the order of the first adding.
        let distinctNotes = PyList()
        for r in try Py.maps(outResults) {
            let check: PyDict = try Py.map(r.get("validation"))
            for p in try Py.list(check.get("problems")) {
                problems.add((try Values.str(r.get("label"))) + ": " + (try Values.str(p)))
            }
            if check.get("notes") != nil {
                for n in try Py.list(check.get("notes")) {
                    if !(try Py.s(n).hasPrefix("Not rebuilt")) {
                        addDistinct(distinctNotes, n)
                    }
                }
            }
        }
        let vnotes = PyList(distinctNotes)
        var statement: String = "Best consolidation found with the " + strategyLabel! + " strategy: " + String(original)
        statement += " pallets become " + String(proposed) + ". A heuristic result, not a proven minimum."
        if !weightOk {
            statement += " Weights are NOT validated: see the notes."
            var said = false
            for n in vnotes {
                let text: String = try Py.s(n)
                if text.hasPrefix("Weight NOT validated") || text.jContains("tare") {
                    said = true
                    break
                }
            }
            if !said {
                vnotes.add("Weight NOT validated: the gross weight of at least one of these pallets is not known.")
            }
        }
        let candidates = PyList()
        for r in rows {
            var utilization: Any? = nil
            if r.envelopeUtilization != 0 {
                utilization = r.envelopeUtilization
            }
            let row = PyDict()
            row.put("name", r.name)
            row.put("pallets", r.count)
            row.put("boxes_to_transfer", r.moved)
            row.put("envelope_utilization", utilization)
            row.put("fit", r.fit)
            row.put("chosen", r === best)
            candidates.add(row)
        }
        let out = PyDict()
        out.put("id", "con-" + Palletize.ids())
        out.put("created_at", try Warehouse.now())
        out.put("status", "proposed")
        out.put("strategy", strategy)
        out.put("target", targetValue)
        out.put("target_met", targetMet)
        out.put("labels", try labelsOf(chosen))
        out.put("before", try beforeOf(chosen, views))
        out.put("result", outResults)
        out.put("eliminated", eliminated)
        out.put("transfers", moves)
        out.put("metrics", metrics)
        out.put("validation", Py.dict("ok", problems.isEmpty(), "problems", problems, "weight_validated", weightOk,
                "notes", vnotes))
        out.put("candidates", candidates)
        out.put("notes", notes)
        out.put("statement", statement)
        return out
    }

    static func restrictions(_ project: PyDict, _ contents: PyDict) throws -> PyList {
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        var notStackable = false
        var fragile = false
        var upright = false
        var noWeight = false
        var noRating = false
        for k in contents.keySet() {
            let x: PyDict = try jNeed(byId.get(k))
            notStackable = notStackable || !Py.truthy(x.get("stackable"))
            fragile = fragile || Py.truthy(x.get("fragile"))
            upright = upright || !Py.eq(x.get("rotation"), "any")
            noWeight = noWeight || x.get("weight_kg") == nil
            noRating = noRating || x.get("max_load_kg") == nil
        }
        let out = PyList()
        if notStackable {
            out.add("Holds freight marked not stackable: nothing on top")
        }
        if fragile {
            out.add("Holds fragile freight")
        }
        if upright {
            out.add("Holds freight that must stay upright")
        }
        if noWeight {
            out.add("Weight not known for some boxes")
        }
        if noRating {
            out.add("No supported-weight rating for some boxes: stacking on this pallet is unverified")
        }
        return out
    }

    // ---- decisions on a stored plan
    static func plan(_ project: PyDict, _ planId: Any?) throws -> PyDict {
        for c in try Py.maps(project.get("consolidations")) {
            if Py.eq(c.get("id"), planId) {
                return c
            }
        }
        throw Warehouse.WarehouseError("That consolidation plan is no longer in the project.")
    }

    static func unchangedSince(_ project: PyDict, _ plan: PyDict) throws -> String? {
        for e in try Py.map(plan.get("before")).entrySet() {
            let label: String = e.key
            let p: PyDict
            do {
                p = try Warehouse.find(project, label)
            } catch is Warehouse.WarehouseError {
                return "Pallet " + label + " no longer exists."
            }
            if !Py.eq(try contentsOf(p), try Py.map(e.value).get("contents")) {
                return "The contents of " + label + " changed after this plan was made."
            }
            let others = PyDict(project)
            let rest = PyList()
            for c in try Py.maps(project.get("consolidations")) {
                if c !== plan {
                    rest.add(c)
                }
            }
            others.put("consolidations", rest)
            let why: String? = try eligible(others, p)
            if why != nil {
                return "Pallet " + label + " cannot be consolidated now: " + why! + "."
            }
        }
        return nil
    }

    public static func aConsolidationDecide(_ project: PyDict, _ a: PyDict) throws -> String {
        let plan: PyDict = try Palletize.plan(project, a.get("id"))
        let decision: Any? = a.get("decision")
        if Py.eq(decision, "reject") {
            if Py.eq(plan.get("status"), "confirmed") {
                throw Warehouse.WarehouseError("This consolidation was already carried out and confirmed.")
            }
            plan.put("status", "rejected")
            for t in try Py.maps(plan.get("transfers")) {
                t.put("done", false)
            }
            return "The consolidation plan was rejected. No pallet was changed."
        }
        if !Py.eq(decision, "approve") || !Py.eq(plan.get("status"), "proposed") {
            throw Warehouse.WarehouseError("Only a proposed consolidation can be approved.")
        }
        if !Py.truthy(try Py.map(plan.get("validation")).get("ok")) {
            throw Warehouse.WarehouseError("This plan did not pass the checks and cannot be approved.")
        }
        let stale: String? = try unchangedSince(project, plan)
        if stale != nil {
            throw Warehouse.WarehouseError(stale! + " Make a new consolidation plan.")
        }
        plan.put("status", "approved")
        return "Consolidation approved. Move the boxes as listed, then confirm the transfers. Pallet records change only "
                + "after that confirmation."
    }

    public static func aTransferDone(_ project: PyDict, _ a: PyDict) throws -> String {
        let plan: PyDict = try Palletize.plan(project, a.get("id"))
        if !Py.eq(plan.get("status"), "approved") {
            throw Warehouse.WarehouseError("Approve the consolidation before ticking off transfers.")
        }
        let transfers: JList<PyDict> = try Py.maps(plan.get("transfers"))
        let done: Bool = a.containsKey("done") ? Py.truthy(a.get("done")) : true
        if Py.truthy(a.get("all")) {
            for t in transfers {
                t.put("done", done)
            }
        } else {
            var given: Any? = -1
            if a.containsKey("index") {
                given = a.get("index")
            }
            let i: Any = try Values.toInt(given)
            var listed: Bool = try Values.ge(i, 0)
            if listed {
                listed = try Values.lt(i, transfers.size())
            }
            if !listed {
                throw Warehouse.WarehouseError("That transfer is not on the list.")
            }
            transfers.get(try Py.i(i)).put("done", done)
        }
        var ticked: Int = 0
        for t in transfers {
            if Py.truthy(t.get("done")) {
                ticked += 1
            }
        }
        return String(ticked) + " of " + String(transfers.size()) + " transfers ticked off."
    }

    /** The physical transfers were made: now, and only now, the pallet records change. */
    public static func aConsolidationConfirm(_ project: PyDict, _ a: PyDict) throws -> String {
        let plan: PyDict = try Palletize.plan(project, a.get("id"))
        if !Py.eq(plan.get("status"), "approved") {
            throw Warehouse.WarehouseError("Only an approved consolidation can be confirmed.")
        }
        let transfers: JList<PyDict> = try Py.maps(plan.get("transfers"))
        var stillOpen: Int = 0
        for t in transfers {
            if !Py.truthy(t.get("done")) {
                stillOpen += 1
            }
        }
        if stillOpen != 0 {
            throw Warehouse.WarehouseError(String(stillOpen) + " transfer" + (stillOpen != 1 ? "s are" : " is") + " not ticked off yet. "
                    + "Confirm every transfer first.")
        }
        let stale: String? = try unchangedSince(project, plan)
        if stale != nil {
            throw Warehouse.WarehouseError(stale! + " The plan can no longer be applied: reject it and make a new one.")
        }
        let countBefore: JMap<String, Int> = try Warehouse.onPallets(project)
        let sources = JList<PyDict>()
        for label in try members(plan.get("labels")) {
            sources.add(try Warehouse.find(project, label))
        }
        var allPacked = true
        let destination = PyDict()
        for p in sources {
            allPacked = allPacked && Py.eq(p.get("packing_status"), "packed")
            destination.put(try Warehouse.keyOf(p.get("label")), p.get("destination"))
        }
        for p in sources {
            p.put("contents", PyList())
        }
        let rows: JList<PyDict> = try Py.maps(plan.get("result"))
        for r in rows {
            var p: PyDict
            do {
                p = try Warehouse.find(project, r.get("label"))
            } catch is Warehouse.WarehouseError {
                p = try Warehouse.newPallet(project, r.get("label"), Py.dict("source", "consolidated"))
            }
            let contents = PyList()
            for c in try Py.maps(r.get("contents")) {
                contents.add(Py.dict("line_id", c.get("line_id"), "count", c.get("count")))
            }
            p.put("contents", contents)
            p.put("state", "active")
            let origin: PyList = try Py.list(p.get("origin"))
            for src in try members(r.get("sources")) {
                if try !(Warehouse.keyOf(src) == Warehouse.keyOf(p.get("label"))) && !holds(origin, src) {
                    origin.add(src)
                }
            }
            if !Py.truthy(r.get("unchanged")) {
                p.put("measured", nil)
                p.put("arrangement", nil)
                p.put("estimate", nil)
                var source: Any? = p.get("source")
                if Py.truthy(r.get("new")) {
                    source = "consolidated"
                }
                p.put("source", source)
                let proposal = PyDict(try Py.map(try requireNonNull(r.get("arrangement"))))
                proposal.put("key", try Warehouse.contentsKey(project, p))
                proposal.put("at", try Warehouse.now())
                proposal.put("metrics", r.get("metrics"))
                proposal.put("validation", r.get("validation"))
                p.put("proposal", proposal)
                p.put("packing_status", allPacked ? "packed" : "in_packing")
            }
            if !Py.truthy(p.get("destination")) {
                var to: Any? = ""
                for src in try members(r.get("sources")) {
                    let known: Any? = destination.get(try Warehouse.keyOf(src))
                    if Py.truthy(known) {
                        to = known
                        break
                    }
                }
                p.put("destination", to)
            }
        }
        for label in try members(plan.get("eliminated")) {
            let p: PyDict = try Warehouse.find(project, label)
            p.put("state", "empty")
            p.put("contents", PyList())
            p.put("packing_status", "in_packing")
            p.put("measured", nil)
            p.put("arrangement", nil)
            p.put("proposal", nil)
            p.put("estimate", nil)
        }
        if !sameCounts(try Warehouse.onPallets(project), countBefore) {        // every box is on a pallet exactly as often as before
            throw Warehouse.WarehouseError("The transfers were not applied: the box count would not match.")
        }
        let stacks = JList<PyDict>()
        for t in transfers {
            if Py.eq(t.get("kind"), "stack") {
                stacks.add(t)
            }
        }
        for t in stacks {
            let upper: PyDict = try Warehouse.find(project, t.get("from"))
            upper.put("stacked_on", try Warehouse.find(project, t.get("to")).get("label"))
        }
        plan.put("status", "confirmed")
        plan.put("confirmed_at", try Warehouse.now())
        let labels: Int = try members(plan.get("labels")).size()
        if !stacks.isEmpty() {
            let text: String = String(stacks.size()) + " stack" + (stacks.size() != 1 ? "s" : "")
                    + " of two pallets confirmed as built and banded."
            try Warehouse.event(project, "stacked", text, Py.dict("labels", plan.get("labels")))
            return "Stacks confirmed. " + String(stacks.size()) + " pallet" + (stacks.size() != 1 ? "s stand" : " stands")
                    + " on another now; no box was moved."
        }
        try Warehouse.event(project, "consolidated",
                "Consolidation confirmed: " + String(labels) + " pallets became " + String(rows.size()) + ".",
                Py.dict("labels", plan.get("labels")))
        let eliminated: PyList = try members(plan.get("eliminated"))
        let names = JList<String>()
        for x in eliminated {
            names.add(try Py.s(x))
        }
        let gone: String = jJoin(", ", names)
        var message: String = "Transfers confirmed. " + String(rows.size()) + " pallets hold the freight now"
        if !gone.isEmpty {
            message += "; " + gone + " " + (eliminated.size() != 1 ? "are" : "is") + " marked empty."
        } else {
            message += "."
        }
        return message
    }

    private static func holds(_ values: PyList, _ wanted: Any?) -> Bool {
        for v in values {
            if Py.eq(v, wanted) {
                return true
            }
        }
        return false
    }

    public static func aConsolidationDelete(_ project: PyDict, _ a: PyDict) throws -> String {
        let plan: PyDict = try Palletize.plan(project, a.get("id"))
        if Py.eq(plan.get("status"), "approved") {
            throw Warehouse.WarehouseError("Reject the approved consolidation before removing it.")
        }
        let rest = PyList()
        for c in try Py.maps(project.get("consolidations")) {
            if c !== plan {
                rest.add(c)
            }
        }
        project.put("consolidations", rest)
        return "The consolidation plan was removed from the list."
    }

    /**
     * Simulated picking that only makes pallets this program can also build: the same
     * arrangement search as the estimates decides whether a box still fits.
     */
    public static func aSimulate(_ project: PyDict, _ a: PyDict) throws -> String {
        let base: PyDict = try Warehouse.baseOf(project, PyDict())
        // PORT: Java remembers the answers in a map whose keys are the contents themselves, as a
        // sorted map (`TreeMap`); here the key is the text of the sorted contents.
        let seen = JMap<String, Bool>()
        let fits: Warehouse.Fits = { (contents: JMap<String, Int>) throws -> Bool in
            let lineIds = JList<String>(contents.keySet())
            lineIds.sort { (x: String, y: String) -> Int in
                return jCompare(x, y)
            }
            var key: String = ""
            for k in lineIds {
                key += k + "\u{0}" + String(contents.get(k)!) + "\u{1}"
            }
            var known: Bool? = seen.get(key)
            if known == nil {
                do {
                    let got: Arranged = try Palletize.arrange(project, base, contents, nil, 0.4)
                    known = got.pallets.size() == 1 && got.left.isEmpty()
                } catch is Warehouse.WarehouseError {
                    known = false
                }
                seen.put(key, known!)
            }
            return known!
        }
        return try Warehouse.aSimulate(project, a, fits)
    }

    /** The changes this class knows, by the `type` of the request; given to `Warehouse.apply` as extra actions. */
    public static let ACTIONS: JMap<String, Warehouse.Action> = actions()

    private static func actions() -> JMap<String, Warehouse.Action> {
        let m = JMap<String, Warehouse.Action>()
        m.put("simulate", Palletize.aSimulate)
        m.put("optimize_pallet", Palletize.aOptimizePallet)
        m.put("consolidation_decide", Palletize.aConsolidationDecide)
        m.put("transfer_done", Palletize.aTransferDone)
        m.put("consolidation_confirm", Palletize.aConsolidationConfirm)
        m.put("consolidation_delete", Palletize.aConsolidationDelete)
        return m
    }
}
