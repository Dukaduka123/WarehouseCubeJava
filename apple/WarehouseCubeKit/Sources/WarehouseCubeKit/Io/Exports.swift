import Foundation

/**
 * Reports of loading plans: PDF, Excel, CSV and a printable page.
 *
 * Every figure comes from the plan as it was checked. Weight figures are left out, and the
 * report says why, when the weights of the loaded freight are not all known.
 */
public enum Exports {

    public static let CM_PER: JMap<String, Double> = ordered(("in", 2.54), ("ft", 30.48), ("cm", 1.0), ("mm", 0.1), ("m", 100.0))
    public static let KG_PER: JMap<String, Double> = ordered(("lb", 0.45359237), ("kg", 1.0))
    public static let LEN_DECIMALS: JMap<String, Int> = ordered(("in", 1), ("ft", 2), ("cm", 1), ("mm", 0), ("m", 2))
    public static let DISCLAIMER: String = "Planning aid. This report is not a certification of cargo securement, "
            + "road safety or legal axle weights. The result is the best valid plan found within the search limits, not "
            + "a proven optimum."
    public static let TURN: JMap<String, String> = ordered(("none", "As entered"), ("spun", "Quarter turn on the floor"),
            ("side", "On its side"), ("end", "On its end"))
    public static let STEP_HEADER: JList<String> = JList<String>.of("Step", "SKU", "Description",
            "Size as placed (L x W x H)", "Weight", "Orientation", "Position", "Instruction", "Handling notes and warnings")
    public static let PALLET_DISCLAIMER: String = "Planning aid. It does not replace approved cargo securement "
            + "procedures, equipment operating requirements or warehouse safety policies. A plan that fits is not thereby "
            + "safe. Figures marked estimate, proposed or forecast are not measurements."
    public static let LOAD_HEADER: JList<String> = JList<String>.of("Step", "Pallet label", "Status", "Level", "Stands on",
            "Carries", "Stack check", "Position", "Outline (L x W x H)", "Turned", "Gross weight", "Destination", "Boxes",
            "Warnings", "Engine note")

    private static let DIMS: JMap<String, String> = ordered(("measured", "measured"),
            ("arrangement", "confirmed arrangement"), ("estimate", "estimate"), ("measured_height", "measured height"),
            ("empty", "empty"), ("unknown", "not known"), ("forecast", "forecast"), ("proposed", "proposed"))
    private static let KIND: JMap<String, String> = ordered(("loaded", "Loaded"), ("ready", "Ready to load"),
            ("in_packing", "In packing (forecast)"), ("forecast", "Future pallet (forecast)"))

    /** The name of the application as the reports state it. */
    static let APPLICATION: String = "WarehouseCubeApp"
    static let VERSION: String = Storage.APP_VERSION

    // ------------------------------------------------------------------- what is handed in
    /** The figures of the Results section: the pallet loading module's answer. */
    // PORT: a functional interface: Java's `results.of(project)` is `try results(project)`.
    public typealias LoadResults = (PyDict) throws -> PyDict

    private static var loadResults: LoadResults? = nil

    /**
     * Hands in the question the pallet workbook asks of the pallet loading module, which is built
     * on top of this one. Called once at start-up.
     */
    public static func wire(_ results: LoadResults?) {
        loadResults = results
    }

    // PORT: helper. Java's `LocalDateTime.now()`: the date and time of day where the device is.
    private static func localNow() throws -> JLocalDateTime {
        let date = Date()
        let offset: Int = TimeZone.current.secondsFromGMT(for: date)
        return try JLocalDateTime.fromEpochSecond(jLong(date.timeIntervalSince1970.rounded(.down)) + offset)
    }

    /**
     * The time printed on the reports (local time, to the minute). A test puts a fixed time here
     * to get the same report every time.
     */
    public static var clock: () throws -> JLocalDateTime = { () throws -> JLocalDateTime in
        return try Exports.localNow()
    }

    // PORT: Java keeps a `DateTimeFormatter` here, `STAMP`, with the pattern "yyyy-MM-dd HH:mm".
    static func stamp() throws -> String {
        let t: JLocalDateTime = try clock()
        let day: String = jPad(t.year, 4) + "-" + jPad(t.month, 2) + "-" + jPad(t.day, 2)
        let time: String = jPad(t.hour, 2) + ":" + jPad(t.minute, 2)
        return day + " " + time
    }

    // ----------------------------------------------------------------------------- reading
    private static func ordered<V>(_ kv: (String, V)...) -> JMap<String, V> {
        let m = JMap<String, V>()
        for e in kv {
            m.put(e.0, e.1)
        }
        return m
    }

    /** The value under a key that must be there. */
    static func at(_ m: PyDict, _ key: String) throws -> Any? {
        if !m.containsKey(key) {
            throw NoSuchElementException(key)
        }
        return m.get(key)
    }

    static func mapAt(_ m: PyDict, _ key: String) throws -> PyDict {
        return try Py.map(at(m, key))
    }

    // PORT: a list to read, as `Py.maps` hands it out.
    static func mapsAt(_ m: PyDict, _ key: String) throws -> JList<PyDict> {
        return try Py.maps(at(m, key))
    }

    static func str(_ v: Any?) -> String {
        return Values.str(v)
    }

    // PORT: Java puts any `Object` into a `HashSet` or `HashMap`; here the value is wrapped, equal as
    // `Objects.equals` has it.
    private struct Key: Hashable {
        let value: Any?

        init(_ value: Any?) {
            self.value = jValue(value)
        }

        static func == (_ a: Key, _ b: Key) -> Bool {
            return jEquals(a.value, b.value)
        }

        func hash(into hasher: inout Hasher) {
            if let d = value as? Double {
                hasher.combine(jHashCode(d))
            } else if let s = value as? String {
                hasher.combine(s)
            } else {
                hasher.combine(0)
            }
        }
    }

    /** A number or anything else as the key of a set: 1, 1.0 and true are the same key. */
    private static func key(_ v: Any?) throws -> Key {
        if Values.isNumeric(v) {
            let d: Double = try Values.dbl(v)
            return Key(d)
        }
        return Key(v)
    }

    // PORT: helper. Java's cast `(Long) v` that is then used as a number.
    private static func long(_ v: Any?) throws -> Int {
        guard let x = jValue(v) else {
            throw NullPointerException("a value that is needed is null")
        }
        if !(x is Bool), let n = x as? Int {
            return n
        }
        throw ClassCastException("a " + String(describing: type(of: x)) + " is not a whole number")
    }

    private static func index(_ v: Any?) throws -> Int {
        let n: Int = try long(v)
        if n < jIntMin || n > jIntMax {
            throw ArithmeticException("integer overflow")
        }
        return n
    }

    /** The entries of a list, the characters of a text, the keys of a record. */
    static func each(_ v: Any?) throws -> PyList {
        let x: Any? = jValue(v)
        if let l = x as? AnyJList {
            return PyList(l.anyItems())
        }
        let out = PyList()
        if let s = x as? String {
            for c in jCodePoints(s) {
                out.add(jFromCodePoint(c))
            }
            return out
        }
        if let m = x as? AnyJMap {
            for k in m.anyKeys() {
                out.add(jValue(k.base))
            }
            return out
        }
        throw Values.Refused("not a list: " + Values.repr(x))
    }

    /** Texts joined with a separator; anything that is not text cannot be joined. */
    static func join(_ separator: String, _ texts: Any?) throws -> String {
        let b = StringBuilder()
        var first = true
        for t in try each(texts) {
            if !first {
                b.append(separator)
            }
            first = false
            let s: String? = try Py.sN(t)
            b.append(s)
        }
        return b.toString()
    }

    // PORT: helper. Digits with a comma before every group of three.
    private static func commas(_ whole: String) -> String {
        let u = Array(whole.utf16)
        let b = StringBuilder()
        for i in 0..<u.count {
            if i > 0 && (u.count - i) % 3 == 0 {
                b.append(",")
            }
            b.append(u[i])
        }
        return b.toString()
    }

    /** A whole number with thousands separators; a float keeps its decimals. */
    static func grouped(_ v: Any?) throws -> String {
        let x: Any? = jValue(v)
        if let b = x as? Bool {
            return b ? "1" : "0"
        }
        if Py.isInt(x) {
            if let big = x as? JBigInt {
                let minus: Bool = big.text.hasPrefix("-")
                let digits: String = minus ? big.text.jSubstring(1) : big.text
                return (minus ? "-" : "") + commas(digits)
            }
            let n: Int = try Py.i(x)
            return Py.grouped(n)
        }
        let d: Double = try Py.f(x)
        let s: String = Py.repr(d)
        if s.jIndexOf("e") >= 0 || s.jIndexOf("n") >= 0 {
            return s
        }
        let neg: Bool = s.hasPrefix("-")
        let dot: Int = s.jIndexOf(".")
        let whole: String = s.jSubstring(neg ? 1 : 0, dot)
        return (neg ? "-" : "") + commas(whole) + s.jSubstring(dot)
    }

    /** Text safe inside a page: `& < > " '` are written as entities. */
    static func esc(_ text: Any?) throws -> String {
        var s: String = try Py.s(text)
        s = s.jReplace("&", "&amp;")
        s = s.jReplace("<", "&lt;")
        s = s.jReplace(">", "&gt;")
        s = s.jReplace("\"", "&quot;")
        return s.jReplace("'", "&#x27;")
    }

    // ------------------------------------------------------------------------------- units
    /** The units a report is written in, and its figures in those units. */
    public final class Units {
        public let length: String
        public let weight: String
        public let imperial: Bool

        public init(_ units: PyDict?) {
            let l: String? = units?.get("length") as? String
            let w: String? = units?.get("weight") as? String
            var length: String = "in"
            if let s = l, Exports.CM_PER.containsKey(s) {
                length = s
            }
            var weight: String = "lb"
            if let s = w, Exports.KG_PER.containsKey(s) {
                weight = s
            }
            self.length = length
            self.weight = weight
            self.imperial = length == "in" || length == "ft"
        }

        public func len(_ cm: Any?) throws -> Double? {
            if jValue(cm) == nil {
                return nil
            }
            let v: Double = try Values.dbl(cm)
            let per: Double = try jNeed(Exports.CM_PER.get(length))
            let decimals: Int = try jNeed(Exports.LEN_DECIMALS.get(length))
            let r: Double = Py.round(v / per, decimals)
            return r
        }

        public func wt(_ kg: Any?) throws -> Double? {
            if jValue(kg) == nil {
                return nil
            }
            let v: Double = try Values.dbl(kg)
            let per: Double = try jNeed(Exports.KG_PER.get(weight))
            let r: Double = Py.round(v / per, 1)
            return r
        }

        /** Cubic feet to one decimal, or cubic metres to two (a whole number of cubic metres stays whole). */
        public func vol(_ m3: Any?) throws -> Any? {
            if jValue(m3) == nil {
                return nil
            }
            if imperial {
                let v: Double = try Values.dbl(m3)
                let r: Double = Py.round(v / 0.028316846592, 1)
                return r
            }
            return try Values.round(m3, 2)
        }

        public func volUnit() -> String {
            return imperial ? "ft\u{00b3}" : "m\u{00b3}"
        }

        // PORT: helper. Java's `Py.general(len(v))`, where a missing length is an error.
        fileprivate func general(_ cm: Any?) throws -> String {
            let v: Double = try jNeed(len(cm))
            return Py.general(v)
        }

        public func lenText(_ cm: Any?) throws -> String {
            if jValue(cm) == nil {
                return "-"
            }
            return try general(cm) + " " + length
        }

        public func wtText(_ kg: Any?) throws -> String {
            if jValue(kg) == nil {
                return "not known"
            }
            let v: Double = try jNeed(wt(kg))
            let text: String = Py.grouped(v, 1) + " " + weight
            return text.jReplace(".0 ", " ")
        }

        public func volText(_ m3: Any?) throws -> String {
            if jValue(m3) == nil {
                return "-"
            }
            return try Exports.grouped(vol(m3)) + " " + volUnit()
        }

        public func dims(_ l: Any?, _ w: Any?, _ h: Any?) throws -> String {
            let a: String = try general(l)
            let b: String = try general(w)
            let c: String = try general(h)
            return a + " x " + b + " x " + c + " " + length
        }
    }

    public static func pct(_ v: Any?) throws -> String {
        if jValue(v) == nil {
            return "-"
        }
        let d: Double = try Values.dbl(v)
        return Py.fixed(d * 100, 1) + "%"
    }

    /** The plans to report on, in the order of their load numbers. */
    public static func selectedPlans(_ project: PyDict, _ planIds: Any?) throws -> PyList {
        var plans = PyList()
        if Py.truthy(project.get("plans")) {
            plans = PyList(try Py.list(project.get("plans")))
        }
        if Py.truthy(planIds) {
            let wanted = JSet<Key>()
            for id in try each(planIds) {
                wanted.add(try key(id))
            }
            let chosen = PyList()
            for p in try Py.maps(plans) {
                if wanted.contains(try key(p.get("id"))) {
                    chosen.add(p)
                }
            }
            plans = chosen
        }
        if plans.isEmpty() {
            throw IllegalArgumentException("There is no loading plan to export. Optimize the load first.")
        }
        try plans.sort { (a: Any?, b: Any?) throws -> Int in
            let x: Any? = try Py.map(a).getOrDefault("load_number", 0)
            let y: Any? = try Py.map(b).getOrDefault("load_number", 0)
            if try Values.lt(x, y) {
                return -1
            }
            return try Values.lt(y, x) ? 1 : 0
        }
        return plans
    }

    private static func pair(_ a: Any?, _ b: Any?) -> PyList {
        return Py.listOf(a, b)
    }

    public static func truckRows(_ plan: PyDict, _ u: Units) throws -> JList<PyList> {
        let t: PyDict = try mapAt(plan, "truck")
        let rows = JList<PyList>()
        try rows.add(pair("Truck", Py.or(at(t, "name"), "-")))
        var are: String = "Entered by hand - not marked as verified"
        if try Py.truthy(at(t, "verified")) {
            are = "Verified against the equipment"
        } else if try Py.truthy(at(t, "preset")) {
            are = "Typical preset values - NOT verified"
        }
        rows.add(pair("Dimensions are", are))
        try rows.add(pair("Interior length x width x height", u.dims(at(t, "length_cm"), at(t, "width_cm"), at(t, "height_cm"))))
        let doorWidth: String = try u.lenText(Py.or(at(t, "door_width_cm"), at(t, "width_cm")))
        let doorHeight: String = try u.lenText(Py.or(at(t, "door_height_cm"), at(t, "height_cm")))
        rows.add(pair("Door width x height", doorWidth + " x " + doorHeight))
        var payload: String = "not set"
        if try Py.truthy(at(t, "max_payload_kg")) {
            payload = try u.wtText(at(t, "max_payload_kg"))
        }
        rows.add(pair("Maximum payload", payload))
        if try Py.truthy(at(t, "clearance_top_cm")) || Py.truthy(at(t, "clearance_rear_cm")) {
            let top: String = try u.lenText(at(t, "clearance_top_cm"))
            let rear: String = try u.lenText(at(t, "clearance_rear_cm"))
            rows.add(pair("Clearance kept free (top / rear)", top + " / " + rear))
        }
        if try Py.truthy(at(t, "structures")) {
            let names = PyList()
            for s in try mapsAt(t, "structures") {
                let name: Any? = try at(s, "name")
                if Py.truthy(name) {
                    names.add(name)
                } else {
                    let kind: String = try Py.s(at(s, "kind"))
                    names.add(kind.jReplace("_", " "))
                }
            }
            try rows.add(pair("Built-in structures", join(", ", names)))
        }
        if try Py.truthy(at(t, "axle_count")) {
            try rows.add(pair("Axles", str(at(t, "axle_count"))))
        }
        if try Py.truthy(at(t, "note")) {
            try rows.add(pair("Note", at(t, "note")))
        }
        return rows
    }

    public static func summaryRows(_ plan: PyDict, _ u: Units) throws -> JList<PyList> {
        let s: PyDict = try mapAt(plan, "summary")
        let rows = JList<PyList>()
        let valid: Bool = try Py.truthy(at(plan, "valid"))
        rows.add(pair("Validation", valid ? "PASSED all checks" : "FAILED - do not use this plan"))
        try rows.add(pair("Cube utilization", pct(at(s, "cube_utilization"))))
        try rows.add(pair("Usable volume", u.volText(at(s, "usable_volume_m3"))))
        try rows.add(pair("Loaded volume", u.volText(at(s, "loaded_volume_m3"))))
        try rows.add(pair("Remaining volume", u.volText(at(s, "remaining_volume_m3"))))
        try rows.add(pair("Freight units offered", grouped(at(s, "total_units"))))
        try rows.add(pair("Freight units loaded", grouped(at(s, "loaded_units"))))
        try rows.add(pair("Freight units not loaded", grouped(at(s, "unplaced_units"))))
        if try Py.eq(at(s, "weight_status"), "known") {
            try rows.add(pair("Loaded weight", u.wtText(at(s, "loaded_weight_kg"))))
            if try Py.truthy(at(s, "max_payload_kg")) {
                try rows.add(pair("Payload utilization", pct(at(s, "payload_utilization"))))
                try rows.add(pair("Remaining payload", u.wtText(at(s, "remaining_payload_kg"))))
            }
            if try Py.truthy(at(s, "front_rear")) {
                let fr: PyDict = try mapAt(s, "front_rear")
                let front: String = try str(at(fr, "front_pct"))
                let rear: String = try str(at(fr, "rear_pct"))
                rows.add(pair("Weight front half / rear half", front + "% / " + rear + "%"))
                let lr: PyDict = try mapAt(s, "left_right")
                let left: String = try str(at(lr, "left_pct"))
                let right: String = try str(at(lr, "right_pct"))
                rows.add(pair("Weight left / right", left + "% / " + right + "%"))
            }
        } else {
            var known: String = ""
            if try !Py.eq(at(s, "weight_status"), "unknown") {
                let weight: String = try u.wtText(at(s, "loaded_weight_kg"))
                known = " Known weight on the plan: " + weight + " (the real load is heavier)."
            }
            let count: String = try grouped(at(s, "unknown_weight_units"))
            let text: String = "GEOMETRY-ONLY PLAN: " + count
                    + " loaded units have no known weight. Payload, stacking weight and balance are not verified." + known
            rows.add(pair("Weight", text))
        }
        let used: String = try u.lenText(at(s, "load_length_cm"))
        let free: String = try u.lenText(at(s, "remaining_length_cm"))
        rows.add(pair("Trailer length used", used + " (free at the doors: " + free + ")"))
        let mode: String = try str(at(s, "mode"))
        let objective: String = try str(at(s, "objective"))
        rows.add(pair("Search", mode + " / objective " + objective))
        try rows.add(pair("Strategy of this plan", Py.or(at(s, "strategy"), "-")))
        let runtime: String = try str(at(s, "runtime_s"))
        rows.add(pair("Optimization runtime", runtime + " s"))
        try rows.add(pair("Result", at(s, "result_statement")))
        return rows
    }

    public static func lineOf(_ plan: PyDict, _ p: PyDict) throws -> PyDict {
        return try mapsAt(plan, "lines").getChecked(index(at(p, "line")))
    }

    public static func positionText(_ p: PyDict, _ u: Units) throws -> String {
        let x: String = try u.general(at(p, "x"))
        let y: String = try u.general(at(p, "y"))
        let z: String = try u.general(at(p, "z"))
        let floor: String = x + " from front, " + y + " from left, "
        return floor + z + " up (" + u.length + ")"
    }

    private static func turn(_ turn: Any?) -> Any? {
        if let s = jValue(turn) as? String, let text = TURN.get(s) {
            return text
        }
        return turn
    }

    /** A header and the rows under it. */
    public final class Table {
        public let header: JList<String>
        public let rows: JList<PyList>

        public init(_ header: JList<String>, _ rows: JList<PyList>) {
            self.header = header
            self.rows = rows
        }
    }

    /** The lines of the project by id, and the ids of the lines that are on a selected plan. */
    private static func leftOver(_ project: PyDict, _ plans: PyList, _ u: Units, _ perUnit: Bool) throws -> JList<PyList> {
        let planned = JSet<Key>()
        for plan in try Py.maps(plans) {
            for line in try mapsAt(plan, "lines") {
                planned.add(try key(at(line, "id")))
            }
        }
        let byId = JMap<Key, PyDict>()
        if Py.truthy(project.get("lines")) {
            for line in try Py.maps(project.get("lines")) {
                byId.put(try key(at(line, "id")), line)
            }
        }
        let rows = JList<PyList>()
        if !Py.truthy(project.get("remaining")) {
            return rows
        }
        for r in try Py.maps(project.get("remaining")) {
            guard let line = byId.get(try key(at(r, "line_id"))), Py.truthy(line) else {
                continue
            }
            if planned.contains(try key(at(line, "id"))) {
                continue
            }
            if try !Values.gt(at(r, "count"), 0) {
                continue
            }
            if perUnit {
                let count: Int = try long(at(r, "count"))
                var n = 1
                while n <= count {
                    let id: String = try str(at(line, "id")) + "#" + String(n)
                    try rows.add(Py.listOf(id, at(line, "sku"), at(line, "name"), "Not loaded", "",
                            "", "", "", "", "", u.len(at(line, "length_cm")), u.len(at(line, "width_cm")),
                            u.len(at(line, "height_cm")), "", u.wt(at(line, "weight_kg")), at(line, "destination"),
                            at(line, "delivery_stop"), at(line, "order_number"), at(line, "category"), reason(r)))
                    n += 1
                }
            } else {
                let l: Any? = try at(line, "length_cm")
                let w: Any? = try at(line, "width_cm")
                let h: Any? = try at(line, "height_cm")
                var dims: String = "-"
                if l != nil && w != nil && h != nil {
                    dims = try u.dims(l, w, h)
                }
                try rows.add(Py.listOf(at(line, "sku"), at(line, "name"), at(r, "count"), dims,
                        u.wtText(at(line, "weight_kg")), reason(r)))
            }
        }
        return rows
    }

    /** One row for every freight unit: where it is loaded, or why it is not. */
    public static func unitRows(_ project: PyDict, _ plans: PyList, _ u: Units) throws -> Table {
        let ul: String = " (" + u.length + ")"
        let uw: String = " (" + u.weight + ")"
        let header = JList<String>.of("Unit ID", "SKU", "Description", "Status", "Truck", "Load no.", "Loading step")
        header.add("X from front" + ul)
        header.add("Y from left" + ul)
        header.add("Z from floor" + ul)
        header.add("Length along truck" + ul)
        header.add("Width across" + ul)
        header.add("Height" + ul)
        header.add("Orientation")
        header.add("Weight" + uw)
        header.addAll(JList<String>.of("Destination", "Delivery stop", "Order number", "Category", "Reason not loaded"))
        let rows = JList<PyList>()
        for plan in try Py.maps(plans) {
            for p in try mapsAt(plan, "placements") {
                let line: PyDict = try lineOf(plan, p)
                try rows.add(Py.listOf(at(p, "unit_id"), at(line, "sku"), at(line, "name"), "Loaded",
                        at(mapAt(plan, "truck"), "name"), at(plan, "load_number"), at(p, "step"),
                        u.len(at(p, "x")), u.len(at(p, "y")), u.len(at(p, "z")),
                        u.len(at(p, "l")), u.len(at(p, "w")), u.len(at(p, "h")), turn(at(p, "turn")),
                        u.wt(at(line, "weight_kg")), at(line, "destination"), at(line, "delivery_stop"),
                        at(line, "order_number"), at(line, "category"), ""))
            }
        }
        // what is on no selected truck: the unused units of the last plan's freight
        let last: PyDict = try Py.map(plans.getChecked(plans.size() - 1))
        let lines: JList<PyDict> = try mapsAt(last, "lines")
        let offsets: PyList
        if Py.truthy(last.get("unit_offsets")) {
            offsets = try Py.list(last.get("unit_offsets"))
        } else {
            offsets = PyList()
            for _ in 0..<lines.size() {
                offsets.add(0)
            }
        }
        let used = JMap<Key, JSet<Key>>()
        for p in try mapsAt(last, "placements") {
            let taken: JSet<Key> = used.computeIfAbsent(try key(at(p, "line"))) { _ in JSet<Key>() }
            taken.add(try key(at(p, "unit")))
        }
        let reasons = JMap<Key, Any?>()
        for x in try mapsAt(last, "unplaced") {
            let text: Any? = try at(x, "reason_text")
            reasons.put(try key(at(x, "line")), text)
        }
        for i in 0..<lines.size() {
            let line: PyDict = lines.get(i)
            let quantity: Int = try quantityOf(at(line, "quantity"))
            let place = Key(Double(i))
            let taken: JSet<Key> = used.getOrDefault(place, JSet<Key>())
            var why: Any? = "Not loaded"
            if let given = reasons.get(place) {
                why = given
            }
            var n = 1
            while n <= quantity {
                if !taken.contains(Key(Double(n))) {
                    let number: Any = try Values.add(n, offsets.getChecked(i))
                    let id: String = try str(at(line, "id")) + "#" + str(number)
                    try rows.add(Py.listOf(id, at(line, "sku"),
                            at(line, "name"), "Not loaded", "", "", "", "", "", "", u.len(at(line, "length_cm")),
                            u.len(at(line, "width_cm")), u.len(at(line, "height_cm")), "", u.wt(at(line, "weight_kg")),
                            at(line, "destination"), at(line, "delivery_stop"), at(line, "order_number"),
                            at(line, "category"), why))
                }
                n += 1
            }
        }
        rows.addAll(try leftOver(project, plans, u, true))
        return Table(header, rows)
    }

    private static func quantityOf(_ quantity: Any?) throws -> Int {
        if jValue(quantity) == nil {
            throw ClassCastException("a number was expected")
        }
        return try Py.i(Values.toInt(quantity))
    }

    /** [SKU, description, quantity, dimensions, weight, reason] of what is on no selected truck. */
    public static func unplacedRows(_ project: PyDict, _ plans: PyList, _ u: Units) throws -> JList<PyList> {
        let last: PyDict = try Py.map(plans.getChecked(plans.size() - 1))
        let rows = JList<PyList>()
        for x in try mapsAt(last, "unplaced") {
            let line: PyDict = try mapsAt(last, "lines").getChecked(index(at(x, "line")))
            try rows.add(Py.listOf(at(line, "sku"), at(line, "name"), at(x, "count"),
                    u.dims(at(line, "length_cm"), at(line, "width_cm"), at(line, "height_cm")),
                    u.wtText(at(line, "weight_kg")), at(x, "reason_text")))
        }
        rows.addAll(try leftOver(project, plans, u, false))
        return rows
    }

    public static func stepRows(_ plan: PyDict, _ u: Units) throws -> JList<PyList> {
        let rows = JList<PyList>()
        for p in try mapsAt(plan, "placements") {
            let line: PyDict = try lineOf(plan, p)
            let inches: Bool = u.length == "in" && Py.truthy(p.get("instruction_in"))
            let text: String = try Py.s(at(p, inches ? "instruction_in" : "instruction"))
            let parts: JList<String> = text.jSplit("\n", -1)
            let second: String = parts.length > 1 ? parts[1] : ""
            try rows.add(Py.listOf(at(p, "step"), at(line, "sku"), at(line, "name"),
                    u.dims(at(p, "l"), at(p, "w"), at(p, "h")), u.wtText(at(line, "weight_kg")),
                    turn(at(p, "turn")), positionText(p, u), second, join(" ", at(p, "notes"))))
        }
        return rows
    }

    // --------------------------------------------------------------------------------- CSV
    /** The freight assignment as a CSV file (UTF-8 with a byte order mark, lines ending in CR LF). */
    public static func csvBytes(_ project: PyDict, _ planIds: Any?, _ units: PyDict?) throws -> [UInt8] {
        let u = Units(units)
        let table: Table = try unitRows(project, selectedPlans(project, planIds), u)
        let b = StringBuilder("\u{feff}")
        csvRow(b, table.header)
        for row in table.rows {
            csvRow(b, row)
        }
        return jUtf8(b.toString())
    }

    private static func csvRow(_ b: StringBuilder, _ row: AnyJList) {
        let items: [Any?] = row.anyItems()
        for i in 0..<items.count {
            if i > 0 {
                b.append(",")
            }
            let v: Any? = items[i]
            let field: String = v == nil ? "" : str(v)
            var quote = false
            for c in field.utf16 {
                // ',' '"' '\r' '\n'
                if c == 44 || c == 34 || c == 13 || c == 10 {
                    quote = true
                    break
                }
            }
            if items.count == 1 && field.isEmpty {
                quote = true
            }
            if quote {
                let inner: String = field.jReplace("\"", "\"\"")
                b.append("\"")
                b.append(inner)
                b.append("\"")
            } else {
                b.append(field)
            }
        }
        b.append("\r\n")
    }

    // -------------------------------------------------------------------------------- Excel
    /** The loading report as an Excel workbook of seven sheets. */
    public static func xlsxBytes(_ project: PyDict, _ planIds: Any?, _ units: PyDict?) throws -> [UInt8] {
        let u = Units(units)
        let plans: PyList = try selectedPlans(project, planIds)
        let planMaps: JList<PyDict> = try Py.maps(plans)
        let wb = ExportsXlsx()
        let ul: String = " (" + u.length + ")"
        let uw: String = " (" + u.weight + ")"

        var rows = JList<PyList>()
        rows.add(Py.listOf("Project", Py.or(project.get("name"), "")))
        try rows.add(Py.listOf("Report created", stamp()))
        let engine: String = str(try planMaps.getChecked(0).getOrDefault("engine_version", ""))
        let application: String = APPLICATION + " " + VERSION + " (engine " + engine + ")"
        rows.add(Py.listOf("Application", application))
        rows.add(Py.listOf("Note", DISCLAIMER))
        rows.add(PyList())
        if plans.size() > 1 {
            let loaded = PyList()
            let usable = PyList()
            for p in planMaps {
                loaded.add(try at(mapAt(p, "summary"), "loaded_volume_m3"))
                usable.add(try at(mapAt(p, "summary"), "usable_volume_m3"))
            }
            let total: Any = try Values.sum(loaded)
            let space: Any = try Values.sum(usable)
            var share: Double? = nil
            if Py.truthy(space) {
                let a: Double = try Values.dbl(total)
                let b: Double = try Values.dbl(space)
                share = a / b
            }
            rows.add(Py.listOf("Truck loads", plans.size()))
            rows.add(Py.listOf("Overall cube utilization", try pct(share)))
            rows.add(Py.listOf("Note on loads", "The number of loads is not the number of vehicles needed."))
            rows.add(PyList())
        }
        for plan in planMaps {
            let number: String = try str(at(plan, "load_number"))
            let truck: String = try str(at(mapAt(plan, "truck"), "name"))
            let title: String = "Load " + number + ": " + truck
            rows.add(Py.listOf(title))
            rows.addAll(try summaryRows(plan, u))
            rows.add(PyList())
        }
        try wb.sheet("Optimization summary", JList<String>.of("Item", "Value"), rows, JList<Int>.of(36, 110))
        try wb.boldTitles()

        rows = JList<PyList>()
        for plan in planMaps {
            let title: String = try "Load " + str(at(plan, "load_number"))
            rows.add(Py.listOf(title))
            rows.addAll(try truckRows(plan, u))
            for s in try mapsAt(mapAt(plan, "truck"), "structures") {
                let what: String = try "Structure: " + str(Py.or(at(s, "name"), at(s, "kind")))
                let x: String = try u.lenText(at(s, "x_cm"))
                let y: String = try u.lenText(at(s, "y_cm"))
                let z: String = try u.lenText(at(s, "z_cm"))
                let size: String = try u.dims(at(s, "length_cm"), at(s, "width_cm"), at(s, "height_cm"))
                let place: String = "at " + x + " / " + y + " / " + z
                rows.add(Py.listOf(what, place + ", size " + size))
            }
            rows.add(PyList())
        }
        try wb.sheet("Truck information", JList<String>.of("Item", "Value"), rows, JList<Int>.of(36, 90))

        rows = JList<PyList>()
        for plan in planMaps {
            let counts = JMap<Key, Int>()
            let first = JMap<Key, Any?>()
            for p in try mapsAt(plan, "placements") {
                let line: Any? = try at(p, "line")
                let k: Key = try key(line)
                counts.put(k, counts.getOrDefault(k, 0) + 1)
                if !first.containsKey(k) {
                    first.put(k, line)
                }
            }
            let keys = PyList(first.values())
            try keys.sort { (a: Any?, b: Any?) throws -> Int in
                if try Values.lt(a, b) {
                    return -1
                }
                return try Values.lt(b, a) ? 1 : 0
            }
            for i in keys {
                let n: Int = counts.getOrDefault(try key(i), 0)
                let line: PyDict = try mapsAt(plan, "lines").getChecked(index(i))
                let kg: Any? = try at(line, "weight_kg")
                var total: Double? = nil
                if kg != nil {
                    total = try u.wt(Values.mul(kg, n))
                }
                let stackable: String = try Py.truthy(at(line, "stackable")) ? "yes" : "no"
                try rows.add(Py.listOf(at(plan, "load_number"), at(mapAt(plan, "truck"), "name"), at(line, "sku"),
                        at(line, "name"), n,
                        u.len(at(line, "length_cm")), u.len(at(line, "width_cm")), u.len(at(line, "height_cm")), u.wt(kg),
                        total,
                        volume(at(line, "length_cm"), at(line, "width_cm"), at(line, "height_cm"), n),
                        stackable, at(line, "rotation"), at(line, "destination"),
                        at(line, "order_number"), at(line, "category")))
            }
        }
        var header = JList<String>.of("Load no.", "Truck", "SKU", "Description", "Units loaded")
        header.add("Length" + ul)
        header.add("Width" + ul)
        header.add("Height" + ul)
        header.add("Unit weight" + uw)
        header.add("Total weight" + uw)
        header.addAll(JList<String>.of("Volume (m\u{00b3})", "Stackable", "Rotation", "Destination", "Order number", "Category"))
        try wb.sheet("Loaded freight", header, rows, nil)

        try wb.sheet("Unplaced freight",
                JList<String>.of("SKU", "Description", "Remaining quantity", "Dimensions", "Weight", "Reason"),
                unplacedRows(project, plans, u), JList<Int>.of(18, 36, 12, 28, 16, 80))

        rows = JList<PyList>()
        for plan in planMaps {
            for r in try stepRows(plan, u) {
                let row: PyList = try Py.listOf(at(plan, "load_number"), at(mapAt(plan, "truck"), "name"))
                row.addAll(r)
                rows.add(row)
            }
        }
        header = JList<String>.of("Load no.", "Truck")
        header.addAll(STEP_HEADER)
        try wb.sheet("Loading sequence", header, rows, JList<Int>.of(9, 20, 7, 16, 30, 26, 14, 22, 44, 60, 50))

        let units_: Table = try unitRows(project, plans, u)
        try wb.sheet("Placement coordinates", units_.header, units_.rows, nil)

        rows = JList<PyList>()
        for plan in planMaps {
            for c in try mapsAt(mapAt(plan, "validation"), "checks") {
                let ok: Bool = try Py.truthy(at(c, "ok"))
                var state: String = ok ? "passed" : "FAILED"
                if try !Py.truthy(at(c, "applies")) {
                    state = ok ? "not verified" : "FAILED"
                }
                try rows.add(Py.listOf(at(plan, "load_number"), "Check", state, at(c, "label"), checkNote(c), ""))
            }
            for w in try mapsAt(plan, "warnings") {
                try rows.add(Py.listOf(at(plan, "load_number"), "Warning", at(w, "severity"), at(w, "code"), at(w, "message"),
                        Py.or(at(w, "step"), "")))
            }
        }
        try wb.sheet("Validation warnings",
                JList<String>.of("Load no.", "Kind", "Result / severity", "Check / code", "Details", "Step"),
                rows, JList<Int>.of(9, 10, 16, 40, 110, 8))
        return try wb.bytes()
    }

    /** The volume of `n` units in cubic metres, to three decimals. */
    private static func volume(_ l: Any?, _ w: Any?, _ h: Any?, _ n: Int) throws -> Any? {
        let area: Any = try Values.mul(l, w)
        let one: Any = try Values.mul(area, h)
        let product: Any = try Values.mul(one, n)
        let d: Double = try Values.dbl(product)
        let r: Double = Py.round(d / 1e6, 3)
        return r
    }

    /** The note of a check, or how many problems it found. */
    static func checkNote(_ c: PyDict) throws -> Any? {
        if Py.truthy(c.get("note")) {
            return c.get("note")
        }
        let problems: Any? = try at(c, "problems")
        if Py.truthy(problems) {
            return str(problems) + " problem(s)"
        }
        return ""
    }

    // ---------------------------------------------------------------------------------- PDF
    /**
     * The bytes of a picture given as a data URL, or null when there is none or it cannot be
     * decoded. Characters outside the base 64 alphabet are skipped; the data ends at its padding.
     */
    static func imageBytes(_ dataUrl: Any?) throws -> [UInt8]? {
        let given: Any? = jValue(dataUrl)
        if !Py.truthy(given) {
            return nil
        }
        if Values.isNumeric(given) {
            throw Values.Refused("a picture was expected, not " + Values.repr(given))
        }
        if let l = given as? AnyJList {
            var found = false
            for x in l.anyItems() {
                if jEquals(x, ",") {
                    found = true
                }
            }
            if !found {
                return nil
            }
        }
        if let m = given as? AnyJMap, !m.anyHas(AnyHashable(",")) {
            return nil
        }
        let url: String = try Py.s(given)
        let comma: Int = url.jIndexOf(",")
        if comma < 0 {
            return nil
        }
        let data: [UInt16] = Array(Array(url.utf16)[(comma + 1)...])
        var out: [UInt8] = []
        out.reserveCapacity(data.count * 3 / 4)
        var quad = 0
        var left = 0
        var pads = 0
        for c in data {
            if c > 127 {
                return nil
            }
            if c == 61 {                                     // '='
                if quad >= 2 {
                    pads += 1
                    if quad + pads >= 4 {
                        return out
                    }
                }
                continue
            }
            var v = -1
            if c >= 65 && c <= 90 {                          // 'A' to 'Z'
                v = Int(c) - 65
            } else if c >= 97 && c <= 122 {                  // 'a' to 'z'
                v = Int(c) - 97 + 26
            } else if c >= 48 && c <= 57 {                   // '0' to '9'
                v = Int(c) - 48 + 52
            } else if c == 43 {                              // '+'
                v = 62
            } else if c == 47 {                              // '/'
                v = 63
            }
            if v < 0 {
                continue
            }
            pads = 0
            switch quad {
            case 0:
                quad = 1
                left = v
            case 1:
                quad = 2
                out.append(UInt8(truncatingIfNeeded: (left << 2) | (v >> 4)))
                left = v & 0x0f
            case 2:
                quad = 3
                out.append(UInt8(truncatingIfNeeded: (left << 4) | (v >> 2)))
                left = v & 0x03
            default:
                quad = 0
                out.append(UInt8(truncatingIfNeeded: (left << 6) | v))
                left = 0
            }
        }
        return quad != 0 ? nil : out
    }

    /**
     * The loading report as a PDF: landscape letter pages with the summary, the checks, the
     * loading steps of every selected plan and the freight that is on no truck.
     * `images` maps a plan id to the picture of its trailer (a data URL).
     */
    public static func pdfBytes(_ project: PyDict, _ planIds: Any?, _ units: PyDict?, _ images: PyDict?) throws -> [UInt8] {
        return try ExportsPdf.report(project, planIds, units, images)
    }

    // -------------------------------------------------------------------------- print page
    private static func table(_ header: JList<String>, _ rows: JList<PyList>, _ tag: String) throws -> String {
        let b = StringBuilder(tag)
        b.append("<thead><tr>")
        for h in header {
            b.append("<th>")
            b.append(try esc(h))
            b.append("</th>")
        }
        b.append("</tr></thead><tbody>")
        for r in rows {
            b.append("<tr>")
            for item in r {
                let c: Any? = jValue(item)
                let text: String = c == nil ? "" : str(c)
                b.append("<td>")
                b.append(try esc(text))
                b.append("</td>")
            }
            b.append("</tr>")
        }
        b.append("</tbody></table>")
        return b.toString()
    }

    /** The loading instructions as a page to print. */
    public static func printHtml(_ project: PyDict, _ planIds: Any?, _ units: PyDict?, _ images: PyDict?) throws -> String {
        let u = Units(units)
        let plans: PyList = try selectedPlans(project, planIds)
        let pictures: PyDict = images ?? PyDict()
        let title: Any? = Py.or(project.get("name"), "Loading plan")
        let parts = StringBuilder()
        parts.append("<h1>")
        parts.append(try esc(title))
        parts.append("</h1>")
        parts.append("<p class='muted'>Loading instructions - printed ")
        parts.append(try stamp())
        parts.append(" from ")
        parts.append(APPLICATION)
        parts.append(" ")
        parts.append(VERSION)
        parts.append(". ")
        parts.append(try esc(DISCLAIMER))
        parts.append("</p>")
        for plan in try Py.maps(plans) {
            let s: PyDict = try mapAt(plan, "summary")
            let truck: PyDict = try mapAt(plan, "truck")
            parts.append("<section><h2>Load ")
            parts.append(try str(at(plan, "load_number")))
            parts.append(": ")
            parts.append(try esc(at(truck, "name")))
            parts.append("</h2>")
            if try !Py.truthy(at(plan, "valid")) {
                parts.append("<p class='bad'>THIS PLAN FAILED VALIDATION. Do not load from it.</p>")
            }
            var weight: String = "not verified (some weights are not known)"
            if try Py.eq(at(s, "weight_status"), "known") {
                weight = try u.wtText(at(s, "loaded_weight_kg"))
            }
            let inside: String = try u.dims(at(truck, "length_cm"), at(truck, "width_cm"), at(truck, "height_cm"))
            parts.append("<p>")
            parts.append(try esc(inside))
            parts.append(" inside. Cube utilization ")
            parts.append(try pct(at(s, "cube_utilization")))
            parts.append(". ")
            parts.append(try grouped(at(s, "loaded_units")))
            parts.append(" of ")
            parts.append(try grouped(at(s, "total_units")))
            parts.append(" units loaded. Loaded weight: ")
            parts.append(try esc(weight))
            parts.append(".</p>")
            var src: Any? = nil
            if let id = try at(plan, "id") as? String {
                src = pictures.get(id)
            }
            if Py.truthy(src) {
                let picture: String = try Py.s(src)
                if picture.jStartsWith("data:image/") {
                    parts.append("<img src=\"")
                    parts.append(try esc(picture))
                    parts.append("\" alt=\"Trailer view\">")
                }
            }
            let warn = JList<PyDict>()
            for w in try mapsAt(plan, "warnings") {
                if try !Py.eq(at(w, "severity"), "info") {
                    warn.add(w)
                }
            }
            if !warn.isEmpty() {
                parts.append("<ul class='warn'>")
                for w in warn.subList(0, Swift.min(40, warn.size())) {
                    parts.append("<li>")
                    parts.append(try esc(at(w, "message")))
                    parts.append("</li>")
                }
                parts.append("</ul>")
            }
            let positions: String = "<p class='muted'>Positions are measured from the front wall (cab end), from the left wall (left "
                    + "when standing at the doors, looking in) and from the floor.</p>"
            parts.append(positions)
            parts.append(try table(STEP_HEADER, stepRows(plan, u), "<table class=\"steps\">"))
            parts.append("</section>")
        }
        let left: JList<PyList> = try unplacedRows(project, plans, u)
        if !left.isEmpty() {
            let header = JList<String>.of("SKU", "Description", "Remaining quantity", "Dimensions", "Weight", "Reason")
            parts.append("<section><h2>Freight not loaded</h2>")
            parts.append(try table(header, left, "<table class=\"\">"))
            parts.append("</section>")
        }
        let cssLines: [String] = [
            "",
            "    @page { size: landscape; margin: 12mm; }",
            "    body { font: 10pt/1.35 'Segoe UI', Arial, sans-serif; color: #16181c; }",
            "    h1 { font-size: 18pt; margin: 0 0 4pt; } h2 { font-size: 13pt; margin: 14pt 0 4pt; }",
            "    section { page-break-before: always; } section:first-of-type { page-break-before: auto; }",
            "    .muted { color: #5a6069; font-size: 8.5pt; } .bad { color: #b3261e; font-weight: 700; }",
            "    .warn { color: #7a4f00; font-size: 9pt; }",
            "    img { max-width: 100%; max-height: 95mm; display: block; margin: 6pt 0; }",
            "    table { border-collapse: collapse; width: 100%; font-size: 8.5pt; }",
            "    th { background: #1c64d0; color: #fff; text-align: left; -webkit-print-color-adjust: exact; print-color-adjust: exact; }",
            "    th, td { border: 0.5pt solid #c9cdd3; padding: 2pt 4pt; vertical-align: top; }",
            "    thead { display: table-header-group; } tr { page-break-inside: avoid; }",
            "    "
        ]
        return try page(title, jJoin("\n", cssLines), parts)
    }

    // PORT: helper. The frame of a page, which the Java writes at the end of both pages to print.
    private static func page(_ title: Any?, _ css: String, _ body: StringBuilder) throws -> String {
        let b = StringBuilder("<!doctype html><html><head><meta charset='utf-8'><title>")
        b.append(try esc(title))
        b.append("</title><style>")
        b.append(css)
        b.append("</style></head><body>")
        b.append(body)
        b.append("</body></html>")
        return b.toString()
    }

    static func reason(_ row: PyDict) -> Any? {
        if let s = row.get("reason") as? String, let text = Planner.UNPLACED_REASONS.get(s) {
            return text
        }
        return Py.or(row.get("reason_text"), "Not loaded")
    }

    // ------------------------------------------------------- pallets, consolidation, pallet loading
    static func kindText(_ x: PyDict) throws -> String {
        if try !Py.eq(at(x, "kind"), "loaded") && Py.truthy(x.get("loose")) {
            return "Loose freight, on no pallet"
        }
        if try !Py.eq(at(x, "kind"), "loaded") && Py.truthy(x.get("consolidation")) {
            return "Consolidated pallet (transfers not confirmed)"
        }
        return try strict(KIND, at(x, "kind"))
    }

    private static func strict(_ table: JMap<String, String>, _ k: Any?) throws -> String {
        if let s = jValue(k) as? String, let text = table.get(s) {
            return text
        }
        throw NoSuchElementException(Values.repr(k))
    }

    private static let BY_CODE_POINT: (String, String) -> Int = { (a: String, b: String) -> Int in
        return Json.compareCodePoints(a, b)
    }

    /** The labels of the pallets a pallet was consolidated from, sorted, each once. */
    private static func origin(_ p: PyDict) throws -> String {
        let labels = JTreeSet<String>(BY_CODE_POINT)
        if Py.truthy(p.get("origin")) {
            for o in try each(p.get("origin")) {
                if let s = o as? String {
                    labels.add(s)
                } else {
                    let m: PyDict = try Py.map(o)
                    labels.add(str(m.getOrDefault("label", "")))
                }
            }
        }
        return jJoin(", ", labels.items())
    }

    private static func dimsSource(_ source: Any?, _ otherwise: Any?) -> Any? {
        if let s = jValue(source) as? String, let text = DIMS.get(s) {
            return text
        }
        return otherwise
    }

    static func palletRows(_ project: PyDict, _ u: Units) throws -> Table {
        let ul: String = " (" + u.length + ")"
        let uw: String = " (" + u.weight + ")"
        let header = JList<String>.of("Pallet label", "Barcode", "Packing status", "Loading status", "Source", "Boxes",
                "SKUs", "Mixed")
        header.add("Length" + ul)
        header.add("Width" + ul)
        header.add("Loaded height" + ul)
        header.add("Size is")
        header.add("Known box weight" + uw)
        header.add("Tare" + uw)
        header.add("Gross weight" + uw)
        header.add("Weight is")
        header.add("Stackable")
        header.add("Carries on top" + uw)
        header.addAll(JList<String>.of("Top load is", "Destination", "Orders", "Original pallets", "Exception", "Note"))
        let rows = JList<PyList>()
        let pallets: JList<PyDict> = try mapsAt(project, "pallets")
        let views: JList<PyDict> = try Py.maps(Warehouse.views(project))
        for i in 0..<Swift.min(pallets.size(), views.size()) {
            let p: PyDict = pallets.get(i)
            let v: PyDict = views.get(i)
            let cap: PyDict = try Palletize.stackCapacity(project, p, v)
            let status: Any? = try at(v, "weight_status")
            var weightIs: Any? = status
            if Py.eq(status, "known") {
                weightIs = "known"
            } else if Py.eq(status, "partial") {
                weightIs = "NOT complete"
            } else if Py.eq(status, "unknown") {
                weightIs = "not known"
            }
            var exception: String = ""
            if try Py.truthy(at(v, "exception")) {
                let given: Any? = try mapAt(v, "exception").get("reason")
                if let s = given as? String, let text = Warehouse.EXCEPTIONS.get(s) {
                    exception = text
                }
            }
            let packing: String = try strict(Warehouse.PACKING_LABELS, at(v, "packing_status"))
            let loading: String = try strict(Warehouse.LOADING_LABELS, at(v, "loading_status"))
            var source: Any? = "simulated (not real picking)"
            if try !Py.truthy(at(v, "simulated")) {
                source = try at(v, "source")
            }
            let mixed: String = try Py.truthy(at(v, "mixed")) ? "yes" : "no"
            let stackable: String = try Py.eq(at(cap, "status"), "no") ? "no" : "yes"
            try rows.add(Py.listOf(at(v, "label"), at(v, "barcode"), packing, loading, source, at(v, "boxes"),
                    at(v, "skus"), mixed, u.len(at(v, "length_cm")), u.len(at(v, "width_cm")),
                    u.len(at(v, "height_cm")), dimsSource(at(v, "dims_source"), at(v, "dims_source")),
                    u.wt(at(v, "known_weight_kg")), u.wt(at(v, "tare_kg")), u.wt(at(v, "gross_kg")), weightIs,
                    stackable, u.wt(at(cap, "kg")), at(cap, "status"), at(v, "destination"),
                    join(", ", at(v, "orders")), origin(p), exception, at(v, "note")))
        }
        return Table(header, rows)
    }

    static func loadRows(_ record: PyDict, _ u: Units) throws -> JList<PyList> {
        let placed = JList<PyDict>()
        for x in try mapsAt(record, "units") {
            if try Py.truthy(at(x, "placed")) {
                placed.add(x)
            }
        }
        try placed.sort { (a: PyDict, b: PyDict) throws -> Int in
            if try Values.lt(at(a, "step"), at(b, "step")) {
                return -1
            }
            return try Values.lt(at(b, "step"), at(a, "step")) ? 1 : 0
        }
        let rows = JList<PyList>()
        for x in placed {
            let pos: Any? = try at(x, "position")
            let fromFront: String = try u.lenText(at(x, "x"))
            let fromLeft: String = try u.lenText(at(x, "y"))
            var on: String = "on the floor"
            if try Py.truthy(at(x, "on")) {
                on = try "ON TOP OF " + str(at(x, "on"))
            }
            let wh: String = fromFront + " from the front wall, " + fromLeft + " from the left wall, " + on
            let st: Any? = try at(x, "stack")
            var stack: String = ""
            if Py.eq(st, "verified") {
                stack = "verified"
            } else if Py.eq(st, "forecast") {
                stack = "forecast"
            } else if Py.eq(st, "unverified") {
                stack = "UNVERIFIED"
            }
            var text: Any? = ""
            if pos is AnyJMap {
                text = try Py.map(pos).getOrDefault("text", "")
            }
            let level: String = try Py.eq(at(x, "tier"), "upper") ? "Upper" : "Floor"
            let turned: String = Py.truthy(x.get("rotated")) ? "quarter turn" : "as built"
            try rows.add(Py.listOf(at(x, "step"), at(x, "label"), kindText(x), level,
                    Py.or(at(x, "on"), ""), Py.or(at(x, "under"), ""), stack, wh, u.dims(at(x, "l"), at(x, "w"), at(x, "h")),
                    turned, u.wt(at(x, "gross_kg")), at(x, "destination"),
                    at(x, "boxes"), join(" ", at(x, "warnings")), text))
        }
        return rows
    }

    /** The number of boxes a freight line asks for; nothing when it is not a positive number. */
    private static func quantity(_ line: PyDict) throws -> Int {
        let q: Any? = line.get("quantity")
        if let b = q as? Bool {
            return b ? 1 : 0
        }
        if Py.isNumber(q) {
            let d: Double = try Values.dbl(q)
            if d == d && d > 0 {
                return try Py.i(Values.toInt(q))
            }
        }
        return 0
    }

    /** The pallets, their contents, the freight status and the pallet loading plan as an Excel workbook. */
    public static func palletsXlsxBytes(_ project: PyDict, _ units: PyDict?) throws -> [UInt8] {
        let u = Units(units)
        let uw: String = " (" + u.weight + ")"
        let wb = ExportsXlsx()
        guard let results = loadResults else {
            throw IllegalStateException("Exports.wire has not been called: the pallet workbook cannot be written.")
        }
        let res: PyDict = try results(project)
        let t: PyDict = try mapAt(res, "totals")
        let c: PyDict = try mapAt(res, "consolidation")
        var rows = JList<PyList>()
        rows.add(Py.listOf("Project", Py.or(project.get("name"), "")))
        try rows.add(Py.listOf("Report created", stamp()))
        let application: String = APPLICATION + " " + VERSION
        rows.add(Py.listOf("Application", application))
        rows.add(Py.listOf("Note", PALLET_DISCLAIMER))
        rows.add(PyList())
        try rows.add(Py.listOf("Boxes on the manifest", at(t, "boxes")))
        try rows.add(Py.listOf("Boxes packed", at(t, "packed")))
        try rows.add(Py.listOf("Boxes still in packing", at(t, "in_packing")))
        try rows.add(Py.listOf("Boxes on pallets", at(t, "on_pallets")))
        try rows.add(Py.listOf("Packed boxes on no pallet", at(t, "packed_not_on_pallet")))
        try rows.add(Py.listOf("Pallets", at(t, "pallets")))
        try rows.add(Py.listOf("Pallets packed", at(t, "pallets_packed")))
        try rows.add(Py.listOf("Pallets in packing", at(t, "pallets_in_packing")))
        try rows.add(Py.listOf("Pallets loaded (confirmed)", at(t, "pallets_loaded")))
        try rows.add(Py.listOf("Pallets with an exception", at(t, "pallets_exception")))
        try rows.add(Py.listOf("Simulated pallets (not real picking)", at(t, "simulated_pallets")))
        rows.add(PyList())
        try rows.add(Py.listOf("Consolidations proposed (not carried out)", at(c, "proposed_plans")))
        try rows.add(Py.listOf("Pallets eliminated if carried out (proposed)", at(c, "proposed_eliminated")))
        try rows.add(Py.listOf("Consolidations confirmed", at(c, "confirmed_plans")))
        try rows.add(Py.listOf("Pallets eliminated (confirmed)", at(c, "confirmed_eliminated")))
        rows.add(PyList())
        let planValue: Any? = try at(res, "plan")
        let load: PyDict = try mapAt(project, "load")
        let record: Any? = load.get("plan")
        if Py.truthy(planValue) {
            let plan: PyDict = try Py.map(planValue)
            let m: PyDict = try mapAt(plan, "metrics")
            let version: String = try str(at(plan, "version"))
            let mode: String = try Py.eq(at(plan, "mode"), "by_truck") ? "Plan by Truck" : "Plan by Packed Status"
            let reserve: String = try Py.truthy(at(plan, "reserve")) ? " with space reserved for incoming freight" : ""
            let which: String = "version " + version + ", " + mode + reserve
            rows.add(Py.listOf("Pallet loading plan", which))
            try rows.add(Py.listOf("Result", at(plan, "statement")))
            let passed: String = try Py.truthy(at(plan, "valid")) ? "yes" : "NO"
            rows.add(Py.listOf("Passed the independent checks", passed))
            let placedOf: String = try str(at(m, "placed_pallets")) + " of " + str(at(m, "planned_pallets"))
            rows.add(Py.listOf("Pallets with a position", placedOf))
            try rows.add(Py.listOf("Confirmed loaded now", at(m, "confirmed_loaded_now")))
            try rows.add(Py.listOf("Ready pallets still to load", at(m, "remaining_to_load_now")))
            try rows.add(Py.listOf("Reserved positions (forecast)", at(m, "reserved_positions")))
            try rows.add(Py.listOf("Double stacks", at(m, "stacks")))
            try rows.add(Py.listOf("Unverified stacks", at(m, "unverified_stacks")))
            try rows.add(Py.listOf("Floor positions", at(m, "floor_positions")))
            try rows.add(Py.listOf("Floor utilization", pct(at(m, "floor_utilization"))))
            try rows.add(Py.listOf("Pallet envelope cube: actual / loadable now / forecast final",
                    cube(mapAt(m, "envelope_cube"))))
            try rows.add(Py.listOf("Product cube (boxes only): actual / loadable now / forecast final",
                    cube(mapAt(m, "product_cube"))))
            var weight: String = "not verified (some weights are not known)"
            if try Py.eq(at(m, "weight_status"), "known") {
                weight = try u.wtText(at(m, "loaded_weight_kg"))
            }
            rows.add(Py.listOf("Loaded weight", weight))
            try rows.add(Py.listOf("Trailer length left", u.lenText(at(m, "remaining_length_cm"))))
        } else {
            rows.add(Py.listOf("Pallet loading plan", "none approved"))
        }
        try wb.sheet("Summary", JList<String>.of("Item", "Value"), rows, JList<Int>.of(58, 110))
        let pallets: Table = try palletRows(project, u)
        try wb.sheet("Pallets", pallets.header, pallets.rows, nil)
        let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
        rows = JList<PyList>()
        for p in try mapsAt(project, "pallets") {
            for x in try mapsAt(p, "contents") {
                let line: PyDict = try lineById(byId, at(x, "line_id"))
                let sized: Bool = try Py.truthy(at(line, "length_cm")) && Py.truthy(at(line, "width_cm"))
                        && Py.truthy(at(line, "height_cm"))
                var size: String = ""
                if sized {
                    size = try u.dims(at(line, "length_cm"), at(line, "width_cm"), at(line, "height_cm"))
                }
                try rows.add(Py.listOf(at(p, "label"), at(line, "order_number"), line.getOrDefault("order_line", ""),
                        at(line, "sku"), at(line, "name"), at(x, "count"), size,
                        u.wt(at(line, "weight_kg")), at(line, "destination")))
            }
        }
        try wb.sheet("Pallet contents", JList<String>.of("Pallet label", "Order number", "Order line", "SKU", "Description",
                "Boxes", "Box size (L x W x H)", "Box weight" + uw, "Destination"), rows,
                JList<Int>.of(16, 16, 10, 18, 34, 8, 26, 14, 22))
        let on: JMap<String, Int> = try Warehouse.onPallets(project)
        rows = JList<PyList>()
        for line in try mapsAt(project, "lines") {
            let q: Int = try quantity(line)
            let packed: Any? = try at(line, "qty_packed")
            var standing: Int = 0
            if let s = try at(line, "id") as? String {
                standing = on.getOrDefault(s, 0)
            }
            let missing: Any = try Values.sub(q, packed)
            let status: String = try Values.ge(packed, q) ? "Packed" : "In Packing"
            try rows.add(Py.listOf(at(line, "order_number"), line.getOrDefault("order_line", ""), at(line, "sku"),
                    at(line, "name"), q, packed, missing, standing, status, at(line, "destination")))
        }
        try wb.sheet("Freight status", JList<String>.of("Order number", "Order line", "SKU", "Description", "Quantity ordered",
                "Quantity packed", "Quantity remaining", "On pallets", "Packing status", "Destination"), rows, nil)
        let assignments: PyList = try Warehouse.unitAssignments(project)
        if assignments.size() <= 200000 {
            rows = JList<PyList>()
            for a in try Py.maps(assignments) {
                try rows.add(Py.listOf(at(a, "unit_id"), at(a, "sku"), at(a, "order_number"), at(a, "pallet"),
                        strict(Warehouse.PACKING_LABELS, at(a, "packing_status"))))
            }
            try wb.sheet("Box to pallet", JList<String>.of("Box id", "SKU", "Order number", "Pallet label", "Packing status"),
                    rows, JList<Int>.of(22, 18, 16, 16, 14))
        }
        if Py.truthy(record) {
            let rec: PyDict = try Py.map(record)
            try wb.sheet("Pallet loading sequence", LOAD_HEADER, loadRows(rec, u),
                    JList<Int>.of(7, 16, 22, 8, 14, 14, 12, 60, 26, 12, 12, 20, 8, 70, 50))
            let left = JList<PyList>()
            for x in try mapsAt(rec, "units") {
                if try !Py.truthy(at(x, "placed")) {
                    try left.add(Py.listOf(at(x, "label"), kindText(x), Py.or(at(x, "reason_text"), "")))
                }
            }
            for x in try mapsAt(rec, "excluded") {
                try left.add(Py.listOf(at(x, "label"), "Not planned", at(x, "reason")))
            }
            try wb.sheet("Pallets not loaded", JList<String>.of("Pallet label", "Status", "Reason"), left,
                    JList<Int>.of(16, 24, 100))
            rows = JList<PyList>()
            for v in try mapsAt(load, "versions") {
                let placedOf: String = try str(at(v, "placed_pallets")) + " of " + str(at(v, "planned_pallets"))
                try rows.add(Py.listOf(at(v, "n"), at(v, "at"), at(v, "reason"), placedOf, at(v, "stacks"), at(v, "summary")))
            }
            try wb.sheet("Plan versions",
                    JList<String>.of("Version", "Approved at", "Reason", "Pallets placed", "Stacks", "Changes"), rows,
                    JList<Int>.of(9, 24, 40, 16, 8, 60))
        }
        rows = JList<PyList>()
        for plan in try mapsAt(project, "consolidations") {
            for tr in try mapsAt(plan, "transfers") {
                var sku: Any? = "whole pallet"
                var name: Any? = "Set on top and band together; no box is moved"
                if !Py.eq(tr.get("kind"), "stack") {
                    sku = try at(tr, "sku")
                    name = try at(tr, "name")
                }
                let done: String = try Py.truthy(at(tr, "done")) ? "done" : ""
                try rows.add(Py.listOf(at(plan, "id"), at(plan, "status"), at(tr, "from"), at(tr, "to"),
                        sku, name, at(tr, "count"), done))
            }
        }
        try wb.sheet("Consolidation transfers", JList<String>.of("Plan", "Plan status", "From pallet", "To pallet", "SKU",
                "Description", "Boxes", "Transferred"), rows, JList<Int>.of(16, 12, 14, 14, 18, 34, 8, 12))
        rows = JList<PyList>()
        for ev in try mapsAt(load, "events") {
            rows.add(Py.listOf(ev.getOrDefault("at", ""), ev.getOrDefault("text", "")))
        }
        try wb.sheet("Activity", JList<String>.of("When", "Event"), rows, JList<Int>.of(24, 110))
        return try wb.bytes()
    }

    private static func cube(_ cube: PyDict) throws -> String {
        let actual: String = try pct(at(cube, "actual"))
        let now: String = try pct(at(cube, "loadable_now"))
        let last: String = try pct(at(cube, "forecast_final"))
        return actual + " / " + now + " / " + last
    }

    private static func lineById(_ byId: JMap<String, PyDict>, _ id: Any?) throws -> PyDict {
        if let s = jValue(id) as? String, let line = byId.get(s) {
            return line
        }
        throw NoSuchElementException(Values.repr(id))
    }

    // ------------------------------------------------------------------------------ barcodes
    /** Bars and spaces of every Code 39 character: b narrow bar, B wide bar, s narrow space, S wide space. */
    // PORT: the key is the character as its UTF-16 unit.
    static let CODE39: JMap<UInt16, String> = code39()

    private static func code39() -> JMap<UInt16, String> {
        let table: [String] = ["0", "bsbSBsBsb", "1", "BsbSbsbsB", "2", "bsBSbsbsB", "3", "BsBSbsbsb", "4", "bsbSBsbsB",
            "5", "BsbSBsbsb", "6", "bsBSBsbsb", "7", "bsbSbsBsB", "8", "BsbSbsBsb", "9", "bsBSbsBsb", "A", "BsbsbSbsB",
            "B", "bsBsbSbsB", "C", "BsBsbSbsb", "D", "bsbsBSbsB", "E", "BsbsBSbsb", "F", "bsBsBSbsb", "G", "bsbsbSBsB",
            "H", "BsbsbSBsb", "I", "bsBsbSBsb", "J", "bsbsBSBsb", "K", "BsbsbsbSB", "L", "bsBsbsbSB", "M", "BsBsbsbSb",
            "N", "bsbsBsbSB", "O", "BsbsBsbSb", "P", "bsBsBsbSb", "Q", "bsbsbsBSB", "R", "BsbsbsBSb", "S", "bsBsbsBSb",
            "T", "bsbsBsBSb", "U", "BSbsbsbsB", "V", "bSBsbsbsB", "W", "BSBsbsbsb", "X", "bSbsBsbsB", "Y", "BSbsBsbsb",
            "Z", "bSBsBsbsb", "-", "bSbsbsBsB", ".", "BSbsbsBsb", " ", "bSBsbsBsb", "*", "bSbsBsBsb", "$", "bSbSbSbsb",
            "/", "bSbSbsbSb", "+", "bSbsbSbSb", "%", "bsbSbSbSb"]
        let m = JMap<UInt16, String>()
        var i = 0
        while i < table.count {
            m.put(table[i].jCharAt(0), table[i + 1])
            i += 2
        }
        return m
    }

    /** The text a barcode stands for: capitals, without the white space at its ends. */
    static func code39Value(_ text: Any?) -> String {
        let given: String = Py.truthy(text) ? str(text) : ""
        return Values.strip(given).uppercased()
    }

    /**
     * The bars and spaces of a text as Code 39, with the start and stop character and no check
     * character, characters separated by a narrow gap (`i`); null when the text cannot be
     * written in Code 39 or is longer than 32 characters.
     */
    static func code39Bars(_ value: String) -> String? {
        if value.isEmpty || value.unicodeScalars.count > 32 {
            return nil
        }
        for c in value.utf16 {
            if c == 42 || !CODE39.containsKey(c) {           // '*'
                return nil
            }
        }
        let encoded: String = "*" + value + "*"
        let b = StringBuilder()
        var first = true
        for c in encoded.utf16 {
            if !first {
                b.append("i")
            }
            first = false
            let bars: String = CODE39.getOrDefault(c, "")
            b.append(bars)
        }
        return b.toString()
    }

    /**
     * The text as a Code 39 barcode (inline SVG), so a label can be scanned in Loading Mode.
     * Code 39 has capitals, digits and `- . $ / + %` and space only: for any other text there
     * is no barcode, and the label is typed instead. Scanned labels are matched without regard
     * to case.
     */
    static func code39Svg(_ text: Any?) throws -> String {
        let value: String = code39Value(text)
        guard let pattern = code39Bars(value) else {
            return ""
        }
        let narrow: Double = 1.0
        let wide: Double = 2.5
        var x: Double = 10.0
        let bars = StringBuilder()
        for ch in pattern.utf16 {
            let w: Double = ch == 66 || ch == 83 ? wide : narrow    // 'B', 'S'
            if ch == 66 || ch == 98 {                        // 'B', 'b'
                bars.append("<rect x='")
                bars.append(Py.fixed(x, 1))
                bars.append("' y='0' width='")
                bars.append(Py.fixed(w, 1))
                bars.append("' height='40'/>")
            }
            x += w
        }
        let total: Double = x + 10.0
        let b = StringBuilder("<svg class='bars' viewBox='0 0 ")
        b.append(Py.fixed(total, 1))
        b.append(" 40' width='")
        b.append(Py.fixed(total * 0.33, 1))
        b.append("mm' height='14mm' preserveAspectRatio='none' role='img' aria-label='Barcode ")
        b.append(try esc(value))
        b.append("'>")
        b.append(bars)
        b.append("</svg>")
        return b.toString()
    }

    /** The printable pallet labels of the whole project. */
    public static func palletsHtml(_ project: PyDict, _ what: String?, _ units: PyDict?) throws -> String {
        return try palletsHtml(project, what, units, nil, nil)
    }

    /**
     * A printable page: `what` is "loading" (the pallet loading steps), "transfers" (the
     * transfer list of the consolidation `planId`) or anything else for the pallet labels
     * (of the pallets named in `labels`, or of all).
     */
    public static func palletsHtml(_ project: PyDict, _ what: String?, _ units: PyDict?, _ labels: Any?,
            _ planId: Any?) throws -> String {
        let u = Units(units)
        let name: Any? = Py.or(project.get("name"), "Load")
        let printed: String = try "printed " + stamp() + " from " + APPLICATION + " " + VERSION
        let parts = StringBuilder()
        var orientation: String = "landscape"
        if what == "loading" {
            let rec: Any? = try mapAt(project, "load").get("plan")
            if !Py.truthy(rec) {
                throw IllegalArgumentException("There is no approved pallet loading plan to print.")
            }
            let record: PyDict = try Py.map(rec)
            let plan: PyDict = try mapAt(record, "plan")
            parts.append("<h1>")
            parts.append(try esc(name))
            parts.append(": pallet loading steps</h1><p class='muted'>Plan version ")
            parts.append(str(record.get("version")))
            parts.append(", ")
            parts.append(try esc(at(mapAt(plan, "truck"), "name")))
            parts.append(". ")
            parts.append(printed)
            parts.append(". ")
            parts.append(try esc(PALLET_DISCLAIMER))
            parts.append("</p>")
            if try !Py.truthy(at(plan, "valid")) {
                parts.append("<p class='bad'>THIS PLAN FAILED VALIDATION. Do not load from it.</p>")
            }
            parts.append("<p>")
            parts.append(try esc(at(record, "statement")))
            parts.append("</p>")
            let order: String = "<p class='muted'>Load in step order. Confirm each pallet by its label before and after loading. "
                    + "Positions are measured from the front wall (cab end) and from the left wall (left when standing "
                    + "at the doors, looking in). Do not load a pallet marked forecast: it is not ready.</p>"
            parts.append(order)
            let rows = JList<PyList>()
            for r in try loadRows(record, u) {
                rows.add(r.subList(0, r.size() - 1))
            }
            parts.append(try table(LOAD_HEADER.subList(0, LOAD_HEADER.size() - 1), rows, "<table>"))
        } else if what == "transfers" {
            var found: PyDict? = nil
            for c in try mapsAt(project, "consolidations") {
                if try Py.eq(at(c, "id"), planId) {
                    found = c
                    break
                }
            }
            guard let plan = found else {
                throw IllegalArgumentException("That consolidation plan is not in the project.")
            }
            let status: Any? = try at(plan, "status")
            var state: Any? = status
            if Py.eq(status, "proposed") {
                state = "PROPOSED, not approved"
            } else if Py.eq(status, "approved") {
                state = "approved, transfers not confirmed"
            } else if Py.eq(status, "confirmed") {
                state = "carried out and confirmed"
            } else if Py.eq(status, "rejected") {
                state = "rejected"
            }
            parts.append("<h1>")
            parts.append(try esc(name))
            parts.append(": consolidation transfer list</h1><p class='muted'>Plan ")
            parts.append(try esc(at(plan, "id")))
            parts.append(" (")
            parts.append(try esc(state))
            parts.append("). ")
            parts.append(printed)
            parts.append(". ")
            parts.append(try esc(PALLET_DISCLAIMER))
            parts.append("</p><p>")
            parts.append(try esc(at(plan, "statement")))
            parts.append("</p>")
            var rows = JList<PyList>()
            for t in try mapsAt(plan, "transfers") {
                if Py.eq(t.get("kind"), "stack") {
                    let check: String = Py.eq(t.get("status"), "verified") ? "verified stack" : "UNVERIFIED stack"
                    try rows.add(Py.listOf("[  ]", "Set the whole pallet on top and band the two together", at(t, "from"),
                            at(t, "to"), "", check))
                } else {
                    let count: Any? = try at(t, "count")
                    let move: String = "Transfer " + str(count) + " box" + (Py.eq(count, 1) ? "" : "es")
                    try rows.add(Py.listOf("[  ]", move, at(t, "from"), at(t, "to"), at(t, "sku"), at(t, "name")))
                }
            }
            let moves = JList<String>.of("Done", "Move", "From pallet", "To pallet", "SKU", "Description")
            parts.append(try table(moves, rows, "<table>"))
            rows = JList<PyList>()
            for r in try mapsAt(plan, "result") {
                let contents = PyList()
                for c in try mapsAt(r, "contents") {
                    let item: String = try str(at(c, "count")) + " x " + str(at(c, "sku"))
                    contents.add(item)
                }
                let sources = PyList()
                for e in try mapAt(r, "sources").entrySet() {
                    let source: String = e.key + " (" + str(e.value) + ")"
                    sources.add(source)
                }
                // PORT: a label that is null is the text "null" in Java's concatenation
                let given: String = try Py.sN(at(r, "label")) ?? "null"
                let mark: String = try Py.truthy(at(r, "new")) ? " (new label)" : ""
                let label: String = given + mark
                try rows.add(Py.listOf(label, at(r, "boxes_total"), join(", ", contents), u.lenText(at(r, "height_cm")),
                        u.wtText(at(r, "gross_kg")), join(", ", sources)))
            }
            let header = JList<String>.of("Pallet label", "Boxes", "Contents", "Proposed height", "Gross weight",
                    "Original pallets")
            parts.append("<h2>Resulting pallets</h2>")
            parts.append(try table(header, rows, "<table>"))
            if try Py.truthy(at(plan, "eliminated")) {
                parts.append("<p>Pallets emptied: ")
                parts.append(try esc(join(", ", at(plan, "eliminated"))))
                parts.append(".</p>")
            }
        } else {
            orientation = "portrait"
            var want: JSet<String>? = nil
            if Py.truthy(labels) {
                let keys = JSet<String>()
                for x in try each(labels) {
                    keys.add(try Warehouse.keyOf(x))
                }
                want = keys
            }
            let byId: JMap<String, PyDict> = try Warehouse.linesById(project)
            let pallets: JList<PyDict> = try mapsAt(project, "pallets")
            let views: JList<PyDict> = try Py.maps(Warehouse.views(project))
            for i in 0..<Swift.min(pallets.size(), views.size()) {
                let p: PyDict = pallets.get(i)
                let v: PyDict = views.get(i)
                if let w = want, !w.contains(try Warehouse.keyOf(at(p, "label"))) {
                    continue
                }
                if try !Py.truthy(at(p, "contents")) {
                    continue
                }
                let rows = StringBuilder()
                for c in try mapsAt(p, "contents") {
                    let line: PyDict = try lineById(byId, at(c, "line_id"))
                    rows.append("<tr><td>")
                    rows.append(try esc(at(line, "sku")))
                    rows.append("</td><td>")
                    rows.append(try esc(at(line, "name")))
                    rows.append("</td><td>")
                    rows.append(try esc(at(line, "order_number")))
                    rows.append("</td><td class='n'>")
                    rows.append(try str(at(c, "count")))
                    rows.append("</td></tr>")
                }
                let from: String = try origin(p)
                var size: String = "size not known"
                if try Py.truthy(at(v, "height_cm")) {
                    let dims: String = try u.dims(at(v, "length_cm"), at(v, "width_cm"), at(v, "height_cm"))
                    let source: String = try str(dimsSource(at(v, "dims_source"), ""))
                    size = dims + " (" + source + ")"
                }
                parts.append("<div class='label'><div class='big'>")
                parts.append(try esc(at(p, "label")))
                parts.append("</div>")
                parts.append(try code39Svg(Py.or(at(p, "barcode"), at(p, "label"))))
                if try Py.truthy(at(p, "barcode")) {
                    parts.append("<div class='code'>")
                    parts.append(try esc(at(p, "barcode")))
                    parts.append("</div>")
                }
                parts.append("<div class='row'><b>")
                parts.append(try esc(Py.or(at(v, "destination"), "Destination not given")))
                parts.append("</b> &middot; ")
                parts.append(try strict(Warehouse.PACKING_LABELS, at(v, "packing_status")))
                parts.append(" &middot; ")
                parts.append(try str(at(v, "boxes")))
                parts.append(" boxes")
                if try Py.truthy(at(v, "simulated")) {
                    parts.append(" &middot; SIMULATED")
                }
                parts.append("</div>")
                parts.append("<div class='row'>")
                parts.append(try esc(size))
                parts.append(" &middot; gross ")
                parts.append(try esc(u.wtText(at(v, "gross_kg"))))
                parts.append("</div>")
                if !from.isEmpty {
                    parts.append("<div class='row'>Consolidated from: ")
                    parts.append(try esc(from))
                    parts.append("</div>")
                }
                parts.append("<table><thead><tr><th>SKU</th><th>Description</th><th>Order</th><th>Boxes</th></tr></thead>")
                parts.append("<tbody>")
                parts.append(rows)
                parts.append("</tbody></table><div class='muted'>")
                parts.append(printed)
                parts.append("</div></div>")
            }
            if parts.length() == 0 {
                throw IllegalArgumentException("There is no pallet with boxes to print a label for.")
            }
        }
        let pageRule: String = "    @page { size: " + orientation + "; margin: 12mm; }"
        let cssLines: [String] = [
            "",
            pageRule,
            "    body { font: 10pt/1.35 'Segoe UI', Arial, sans-serif; color: #16181c; }",
            "    h1 { font-size: 18pt; margin: 0 0 4pt; } h2 { font-size: 13pt; margin: 14pt 0 4pt; }",
            "    .muted { color: #5a6069; font-size: 8.5pt; } .bad { color: #b3261e; font-weight: 700; }",
            "    table { border-collapse: collapse; width: 100%; font-size: 8.5pt; }",
            "    th { background: #1c64d0; color: #fff; text-align: left; -webkit-print-color-adjust: exact; print-color-adjust: exact; }",
            "    th, td { border: 0.5pt solid #c9cdd3; padding: 2pt 4pt; vertical-align: top; } td.n { text-align: right; }",
            "    thead { display: table-header-group; } tr { page-break-inside: avoid; }",
            "    .label { page-break-after: always; border: 1.5pt solid #16181c; padding: 10mm; }",
            "    .label:last-child { page-break-after: auto; }",
            "    .big { font-size: 54pt; font-weight: 800; line-height: 1.05; word-break: break-all; }",
            "    .bars { display: block; margin: 2mm 0 1mm; fill: #000; }",
            "    .code { font: 16pt Consolas, monospace; letter-spacing: 2pt; margin: 2mm 0; }",
            "    .row { font-size: 13pt; margin: 2mm 0; }",
            "    "
        ]
        return try page(name, jJoin("\n", cssLines), parts)
    }
}
