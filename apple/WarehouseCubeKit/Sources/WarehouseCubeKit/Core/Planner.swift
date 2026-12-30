import Foundation

/**
 * Planning: from the application's trucks and freight lines to checked loading plans.
 *
 * All packing is done by the WarehouseCube engine in `com.warehousecube.engine`. This
 * class only
 *
 * - converts the application's data to the engine's,
 * - decides how much searching each optimization mode does, and
 * - turns every result back into plain data by re-checking its coordinates: a plan is
 *   rebuilt from its numbers and run through the engine's independent checker
 *   (`Optimizer.assess` / `Verify.evaluate`) and through this application's own
 *   second checker (`Checks`) before it is called valid.
 */
public enum Planner {

    /** The request cannot be planned; the message is for the user. */
    public class PlanError: IllegalArgumentException {
    }

    /**
     * Something that is not a record stands where a record is read. This is a fault in what was
     * handed in that no reader of stored documents makes up for: it is never taken for a value
     * that is merely unusable.
     */
    public class NotARecord: ClassCastException {
    }

    /** Called during a search with `{"stage", "fraction", "plan"}`. */
    // PORT: a functional interface is a closure type; `progress.accept(event)` is `try progress(event)`.
    public typealias Progress = (PyDict) throws -> Void

    // ------------------------------------------------------------------ building constant tables
    private static func row(_ kv: Any?...) -> PyDict {
        let m = PyDict()
        var k = 0
        while k < kv.count {
            m.put(jValue(kv[k]) as! String, kv[k + 1])
            k += 2
        }
        return m
    }

    private static func keysOf(_ rows: PyList) -> JList<String> {
        let out = JList<String>()
        for r in rows {
            // PORT: the rows are those of a table of the program, each a document with a text under "key"
            out.add((r as! PyDict).get("key") as! String)
        }
        return out
    }

    public static let INF: Double = Double.infinity
    public static let FREIGHT_TYPE_KEYS: JList<String> = keysOf(Presets.FREIGHT_TYPES)
    public static let ROTATION_KEYS: JList<String> = JList<String>.of("any", "upright", "fixed")
    public static let AXES: JList<String> = JList<String>.of("length", "width", "height")
    public static let STRUCTURE_KINDS: PyList = {
        let rows = PyList()
        rows.add(row("key", "wheel_well", "label", "Wheel well"))
        rows.add(row("key", "refrigeration_unit", "label", "Refrigeration unit"))
        rows.add(row("key", "beam", "label", "Beam"))
        rows.add(row("key", "shelf", "label", "Shelf"))
        rows.add(row("key", "raised_floor", "label", "Raised floor"))
        rows.add(row("key", "obstruction", "label", "Other obstruction"))
        rows.add(row("key", "keep_clear", "label", "Area to keep clear"))
        return rows
    }()

    // ---------------------------------------------------------------------------- settings
    public static let SEARCH_MODES: PyList = {
        let rows = PyList()
        let quick: String = "A valid loading plan in a few seconds. Tries the most promising loading strategies only."
        rows.add(row("key", "quick", "label", "Quick", "time_limit_s", 2,
                "description", quick))
        let balanced: String = "Tries every loading strategy of the chosen objective and keeps the best valid plan."
        rows.add(row("key", "balanced", "label", "Balanced", "time_limit_s", 10,
                "description", balanced))
        var maxCube: String = "Uses a larger time budget: every strategy, then the strategies of the other objectives and "
        maxCube += "repeated runs with the freight in different orders. Keeps the highest valid cube "
        maxCube += "utilization."
        rows.add(row("key", "max_cube", "label", "Maximum Cube", "time_limit_s", 60,
                "description", maxCube))
        return rows
    }()
    public static let SEARCH_MODE_KEYS: JList<String> = keysOf(SEARCH_MODES)
    public static let OBJECTIVES: PyList = objectives()

    private static func objectives() -> PyList {
        let sorted = JList<PyDict>()
        for m in Presets.MODES {
            // PORT: the rows are those of a table of the program, each a document
            sorted.add(m as! PyDict)
        }
        // the volume objective first, the others in their order
        sorted.sort { (a: PyDict, b: PyDict) -> Int in
            let x: Bool = (a.get("key") as? String) != "max_volume"
            let y: Bool = (b.get("key") as? String) != "max_volume"
            return jCompare(x, y)
        }
        let out = PyList()
        for m in sorted {
            let volume: Bool = (m.get("key") as? String) == "max_volume"
            let label: Any? = volume ? "Maximum cube (volume)" : m.get("label")
            out.add(row("key", m.get("key"),
                    "label", label,
                    "description", m.get("description")))
        }
        return out
    }

    public static let DEFAULT_SETTINGS: PyDict = {
        let d = PyDict()
        d.put("mode", "balanced")
        d.put("time_limit_s", nil)
        d.put("objective", "max_volume")
        d.put("min_support", 0.75)
        d.put("require_centered_support", true)
        d.put("enforce_access", true)
        d.put("reach_limit_cm", 60.0)
        d.put("weight_guard_ratio", 1.5)
        d.put("keep_orders_together", false)
        d.put("enforce_stop_order", false)
        d.put("stack_rules", PyList())
        d.put("planning", "single")
        d.put("auto_allocate", false)
        d.put("auto_truck_id", nil)
        d.put("max_trucks", 20)
        return d
    }()
    public static let MAX_TIME_LIMIT_S: Int = 1800

    public static let UNPLACED_REASONS: JMap<String, String> = unplacedReasons()

    private static func unplacedReasons() -> JMap<String, String> {
        let m = JMap<String, String>()
        m.put("space", "Insufficient space: could not be placed under the loading rules")
        m.put("floor_space",
                "Insufficient floor space: this freight must stand on the floor or cannot be stacked on")
        m.put("size", "Freight exceeds trailer dimensions: it does not fit in any allowed orientation")
        m.put("orientation",
                "Orientation restriction: it would only fit turned in a way its handling rules do not allow")
        m.put("door", "Does not pass through the door opening in any allowed orientation")
        m.put("payload", "Payload limit reached: it is heavier than the payload that is left")
        m.put("time", "Not reached before the planning time ran out (raise the time limit and run again)")
        m.put("group", "Left out so that its order is not split: the whole order does not fit on this truck")
        m.put("segregation", "Incompatible freight: may not travel with freight that is on the truck")
        m.put("zone", "Belongs in a loading zone that this truck does not have")
        m.put("equipment", "May not be loaded into this kind of equipment")
        m.put("set", "Would be part of an incomplete set")
        m.put("manual", "Not placed in the arrangement that was made by hand")
        m.put("missing_info",
                "Missing required information: it cannot be planned until its dimensions and quantity are valid")
        m.put("not_planned", "Not planned: the optimization was stopped before this freight was tried")
        m.put("no_truck", "No truck was left to load it on")
        return m
    }

    // ------------------------------------------------------------------ reading values
    private static func truthy(_ v: Any?) -> Bool {
        return Py.truthy(v)
    }

    private static func or(_ a: Any?, _ b: Any?) -> Any? {
        return Py.truthy(a) ? a : b
    }

    private static func str(_ v: Any?) throws -> String {
        return try Values.str(v)
    }

    /** The value under a key that must be there. */
    private static func req(_ m: PyDict, _ key: String) throws -> Any? {
        if !m.containsKey(key) {
            throw NoSuchElementException(try Values.repr(key))
        }
        return m.get(key)
    }

    /** A document that is expected to be a map: nothing at all counts as an empty one. */
    static func rawMap(_ v: Any?) throws -> PyDict? {
        if !truthy(v) {
            return nil
        }
        if jValue(v) is AnyJMap {
            return try Py.map(v)
        }
        throw NotARecord(try Values.repr(v) + " is not a map")
    }

    /** The items of a value that is gone through one by one: a list, the keys of a map, the characters of text. */
    // PORT: `each` in Java. The word has a meaning of its own in newer Swift, so the function is
    // `eachOf` here, and a loop variable that the Java calls `each` is `entry`.
    private static func eachOf(_ v: Any?) throws -> PyList {
        if !truthy(v) {
            return PyList()
        }
        let x = jValue(v)
        if x is AnyJList {
            return try Py.list(x)
        }
        if let m = x as? AnyJMap {
            let out = PyList()
            for k in m.anyKeys() {
                out.add(k.base)
            }
            return out
        }
        if let s = x as? String {
            let out = PyList()
            for c in jCodePoints(s) {
                out.add(jFromCodePoint(c))
            }
            return out
        }
        throw Values.Refused(try Values.repr(v) + " is not a list")
    }

    private static func merged(_ defaults: PyDict, _ raw: PyDict?) -> PyDict {
        let out = PyDict(defaults)
        if raw != nil {
            for e in raw!.entrySet() {
                if defaults.containsKey(e.key) {
                    out.put(e.key, e.value)
                }
            }
        }
        return out
    }

    static func num(_ value: Any?) throws -> Double? {
        let v: Any? = try num(value, nil)
        return v as? Double
    }

    /**
     * A number from a value that may be a number or text. Nothing (null or empty text) gives
     * `otherwise` as it is; anything that is not a finite number is refused.
     */
    static func num(_ value: Any?, _ otherwise: Any?) throws -> Any? {
        let x = jValue(value)
        if x == nil {
            return otherwise
        }
        if let s = x as? String {
            if s.jLength() == 0 {
                return otherwise
            }
        }
        if x is Bool {
            throw PlanError("A number was expected.")
        }
        var v: Double = 0.0
        do {
            v = try Values.toFloat(x)
        } catch is Values.Refused {
            throw PlanError(try "'" + str(value) + "' is not a number.")
        }
        if v != v || v == INF || v == -INF {
            throw PlanError("A number was expected.")
        }
        return v
    }

    private static func numOrNull(_ value: Any?) throws -> Double? {
        do {
            return try num(value)
        } catch is PlanError {
            return nil
        }
    }

    public static func normalizeSettings(_ raw: PyDict?) throws -> PyDict {
        let s = merged(DEFAULT_SETTINGS, raw)
        let mode: String? = s.get("mode") as? String
        if mode == nil || !SEARCH_MODE_KEYS.contains(mode!) {
            throw PlanError(try "Unknown optimization mode '" + str(s.get("mode")) + "'.")
        }
        let objective: String? = s.get("objective") as? String
        if objective == nil || !Models.MODES.contains(objective!) {
            throw PlanError(try "Unknown objective '" + str(s.get("objective")) + "'.")
        }
        let limit: Double? = try num(s.get("time_limit_s"))
        if limit != nil && !(0.2 <= limit! && limit! <= Double(MAX_TIME_LIMIT_S)) {
            throw PlanError("The time limit must be between 0.2 and " + String(MAX_TIME_LIMIT_S) + " seconds.")
        }
        s.put("time_limit_s", limit)
        let support: Any? = try num(s.get("min_support"), 0.75)
        s.put("min_support", support)
        let share: Double = try Py.f(support)
        if !(0.5 <= share && share <= 1.0) {
            throw PlanError("The supported share of the base must be between 50% and 100%.")
        }
        let reach: Double? = try num(s.get("reach_limit_cm"))
        s.put("reach_limit_cm", reach)
        if reach != nil && reach! < 0.0 {
            throw PlanError("The reach limit cannot be negative.")
        }
        let guardRatio: Double? = try num(s.get("weight_guard_ratio"))
        s.put("weight_guard_ratio", guardRatio)
        if guardRatio != nil && guardRatio! <= 0.0 {
            throw PlanError("The heavy-on-light ratio must be positive.")
        }
        for key in JList<String>.of("require_centered_support", "enforce_access", "keep_orders_together",
                "enforce_stop_order", "auto_allocate") {
            s.put(key, truthy(s.get(key)))
        }
        let planning: String? = s.get("planning") as? String
        if planning != "single" && planning != "multi" {
            throw PlanError("Planning is 'single' or 'multi'.")
        }
        let trucks: Any = try Values.toInt(try num(s.get("max_trucks"), 20))
        if try Values.lt(trucks, 1) {
            s.put("max_trucks", 1)
        } else if try Values.gt(trucks, 200) {
            s.put("max_trucks", 200)
        } else {
            let whole: Int = try Py.i(trucks)
            s.put("max_trucks", whole)
        }
        let rules = PyList()
        for entry in try eachOf(s.get("stack_rules")) {
            let r: PyDict = try Py.map(entry)
            let lower: String = try Values.strip(try str(or(r.get("lower"), "")))
            let upper: String = try Values.strip(try str(or(r.get("upper"), "")))
            if !lower.isEmpty && !upper.isEmpty {
                rules.add(Py.dict("lower", lower, "upper", upper, "allowed", truthy(r.get("allowed"))))
            }
        }
        s.put("stack_rules", rules)
        return s
    }

    public static func timeBudget(_ settings: PyDict) throws -> Double {
        if settings.get("time_limit_s") != nil {
            return try Values.toFloat(settings.get("time_limit_s"))
        }
        for m in try Py.maps(SEARCH_MODES) {
            if try Values.eq(m.get("key"), settings.get("mode")) {
                return try Values.dbl(m.get("time_limit_s"))
            }
        }
        throw NoSuchElementException(try "no search mode " + Values.repr(settings.get("mode")))
    }

    public static func packOptions(_ settings: PyDict) throws -> PackOptions {
        return try packOptions(settings, nil, nil)
    }

    /** Engine options for these settings (the engine's own defaults for everything else). */
    public static func packOptions(_ settings: PyDict, _ mode: String?, _ timeLimit: Double?) throws -> PackOptions {
        let matrix = JMap<PackOptions.StackKey, Bool>()
        for entry in try eachOf(settings.get("stack_rules")) {
            let r: PyDict = try Py.map(entry)
            let lower: String = try Py.s(r.get("lower"))
            let upper: String = try Py.s(r.get("upper"))
            matrix.put(try PackOptions.StackKey(lower, upper), truthy(r.get("allowed")))
        }
        let engineMode: String
        if truthy(mode) {
            engineMode = mode!
        } else {
            engineMode = try Py.s(settings.get("objective"))
        }
        let minSupport: Double = try Values.dbl(settings.get("min_support"))
        let centered: Bool = truthy(settings.get("require_centered_support"))
        let access: Bool = truthy(settings.get("enforce_access"))
        let reach: Double? = try Py.fN(settings.get("reach_limit_cm"))
        let guardRatio: Double? = try Py.fN(settings.get("weight_guard_ratio"))
        let stopOrder: Bool? = truthy(settings.get("enforce_stop_order")) ? true : nil
        let seconds: Double
        if timeLimit != nil {
            seconds = timeLimit!
        } else {
            seconds = try timeBudget(settings)
        }
        let groups: Bool = truthy(settings.get("keep_orders_together"))
        let b: PackOptions.Builder = try PackOptions.builder()
        try b.mode(engineMode)
        try b.minSupport(minSupport)
        try b.requireCenteredSupport(centered)
        try b.enforceAccess(access)
        try b.reachLimit(reach)
        try b.weightGuardRatio(guardRatio)
        try b.enforceStopOrder(stopOrder)
        try b.timeLimit(seconds)
        try b.maxAlternatives(5)
        try b.stackMatrix(matrix)
        try b.keepGroups(groups)
        return try b.build()
    }

    // ------------------------------------------------------------------------------- trucks
    public static let TRUCK_DEFAULTS: PyDict = {
        let d = PyDict()
        d.put("id", "")
        d.put("name", "")
        d.put("preset", nil)
        d.put("verified", false)
        d.put("length_cm", nil)
        d.put("width_cm", nil)
        d.put("height_cm", nil)
        d.put("max_payload_kg", nil)
        d.put("door_width_cm", nil)
        d.put("door_height_cm", nil)
        d.put("clearance_top_cm", 0.0)
        d.put("clearance_rear_cm", 0.0)
        d.put("front_support_cm", nil)
        d.put("rear_support_cm", nil)
        d.put("max_front_kg", nil)
        d.put("max_rear_kg", nil)
        d.put("axle_count", nil)
        d.put("floor_limit_kg_m2", nil)
        d.put("structures", PyList())
        d.put("note", "")
        return d
    }()
    static let TRUCK_NUMBERS: JList<String> = JList<String>.of("length_cm", "width_cm", "height_cm", "max_payload_kg",
            "door_width_cm", "door_height_cm", "clearance_top_cm", "clearance_rear_cm", "front_support_cm",
            "rear_support_cm", "max_front_kg", "max_rear_kg", "floor_limit_kg_m2")
    static let STRUCTURE_NUMBERS: JList<String> = JList<String>.of("x_cm", "y_cm", "z_cm", "length_cm", "width_cm",
            "height_cm")
    static let TRUCK_LABELS: JMap<String, String> = truckLabels()

    private static func truckLabels() -> JMap<String, String> {
        let m = JMap<String, String>()
        m.put("length_cm", "Interior length")
        m.put("width_cm", "Interior width")
        m.put("height_cm", "Interior height")
        m.put("max_payload_kg", "Maximum payload")
        m.put("door_width_cm", "Door width")
        m.put("door_height_cm", "Door height")
        m.put("clearance_top_cm", "Top clearance")
        m.put("clearance_rear_cm", "Rear clearance")
        m.put("front_support_cm", "Front support position")
        m.put("rear_support_cm", "Rear axle position")
        m.put("max_front_kg", "Front support limit")
        m.put("max_rear_kg", "Rear axle limit")
        m.put("floor_limit_kg_m2", "Floor load limit")
        return m
    }

    /**
     * A truck with every field present and numbers as numbers. Unusable values stay as they
     * are (`truckProblems` reports them) except text that is not a number, which becomes null.
     */
    public static func normalizeTruck(_ raw: PyDict?) throws -> PyDict {
        let t = merged(TRUCK_DEFAULTS, raw)
        for key in TRUCK_NUMBERS {
            t.put(key, try numOrNull(t.get(key)))
        }
        for key in JList<String>.of("clearance_top_cm", "clearance_rear_cm") {
            t.put(key, or(t.get(key), 0.0))
        }
        t.put("id", try str(or(t.get("id"), "")))
        t.put("name", try str(or(t.get("name"), "")))
        t.put("note", try str(or(t.get("note"), "")))
        t.put("verified", truthy(t.get("verified")))
        let axles: Any? = t.get("axle_count")
        var noAxles: Bool = axles == nil
        if let cs = axles as? String {
            if cs.jLength() == 0 {
                noAxles = true
            }
        }
        if noAxles {
            t.put("axle_count", nil)
        } else {
            do {
                t.put("axle_count", try Values.toInt(axles))
            } catch is Values.Refused {
                t.put("axle_count", nil)
            }
        }
        let structures = PyList()
        for entry in try eachOf(t.get("structures")) {
            let s: PyDict = try Py.map(entry)
            let row = PyDict()
            row.put("name", try str(or(s.get("name"), "")))
            row.put("kind", or(s.get("kind"), "obstruction"))
            row.put("bears_load", truthy(s.get("bears_load")))
            row.put("is_floor", truthy(s.get("is_floor")))
            for key in STRUCTURE_NUMBERS {
                let position: Bool = key == "x_cm" || key == "y_cm" || key == "z_cm"
                let otherwise: Any? = position ? 0.0 : nil
                do {
                    row.put(key, try num(s.get(key), otherwise))
                } catch is PlanError {
                    row.put(key, nil)
                }
            }
            row.put("max_load_kg", try numOrNull(s.get("max_load_kg")))
            structures.add(row)
        }
        t.put("structures", structures)
        return t
    }

    /** Why this truck cannot be planned with. Empty when it can. */
    public static func truckProblems(_ t: PyDict) throws -> PyList {
        let out = PyList()
        for key in JList<String>.of("length_cm", "width_cm", "height_cm") {
            if t.get(key) == nil {
                out.add(Py.dict("field", key, "message", TRUCK_LABELS.get(key)! + " is missing."))
            } else if try Values.le(t.get(key), 0) {
                out.add(Py.dict("field", key, "message", TRUCK_LABELS.get(key)! + " must be greater than 0."))
            }
        }
        if !out.isEmpty() {
            return out
        }
        for key in JList<String>.of("max_payload_kg", "door_width_cm", "door_height_cm", "max_front_kg",
                "max_rear_kg", "floor_limit_kg_m2") {
            if t.get(key) != nil {
                if try Values.le(t.get(key), 0) {
                    let message: String = TRUCK_LABELS.get(key)!
                            + " must be greater than 0 (leave it empty if it is not known)."
                    out.add(Py.dict("field", key, "message", message))
                }
            }
        }
        if truthy(t.get("door_width_cm")) {
            let door: Double = try Values.dbl(t.get("door_width_cm"))
            let inside: Double = try Values.dbl(t.get("width_cm"))
            if door > inside + 1e-6 {
                out.add(Py.dict("field", "door_width_cm", "message",
                        "The door cannot be wider than the inside of the truck."))
            }
        }
        if truthy(t.get("door_height_cm")) {
            let door: Double = try Values.dbl(t.get("door_height_cm"))
            let inside: Double = try Values.dbl(t.get("height_cm"))
            if door > inside + 1e-6 {
                out.add(Py.dict("field", "door_height_cm", "message",
                        "The door cannot be higher than the inside of the truck."))
            }
        }
        var topWrong: Bool = try Values.lt(t.get("clearance_top_cm"), 0)
        if !topWrong {
            topWrong = try Values.ge(t.get("clearance_top_cm"), t.get("height_cm"))
        }
        if topWrong {
            out.add(Py.dict("field", "clearance_top_cm", "message",
                    "Top clearance must be 0 or more and less than the interior height."))
        }
        var rearWrong: Bool = try Values.lt(t.get("clearance_rear_cm"), 0)
        if !rearWrong {
            rearWrong = try Values.ge(t.get("clearance_rear_cm"), t.get("length_cm"))
        }
        if rearWrong {
            out.add(Py.dict("field", "clearance_rear_cm", "message",
                    "Rear clearance must be 0 or more and less than the interior length."))
        }
        let xf: Any? = t.get("front_support_cm")
        let xr: Any? = t.get("rear_support_cm")
        if (xf == nil) != (xr == nil) {
            out.add(Py.dict("field", xr == nil ? "rear_support_cm" : "front_support_cm", "message",
                    "Give both support positions, or neither: the load on each end is estimated from the two."))
        } else if xf != nil {
            var inOrder: Bool = try Values.le(0, xf)
            if inOrder {
                inOrder = try Values.lt(xf, xr)
            }
            if !inOrder {
                out.add(Py.dict("field", "rear_support_cm", "message",
                        "The rear axle position must be further from the front wall than the front support."))
            }
        }
        if !out.isEmpty() {
            return out
        }
        do {
            _ = try effectiveTruck(t)
        } catch let e as IllegalArgumentException {
            out.add(Py.dict("field", "structures", "message", e.getMessage()))
        }
        return out
    }

    /**
     * The space the engine may fill: the inside of the truck less the clearances.
     *
     * Rear clearance shortens the loadable length (freight is measured from the front wall,
     * so coordinates do not shift); top clearance lowers the loadable height. Throws
     * `IllegalArgumentException` when a built-in structure is not a box inside that space.
     */
    public static func effectiveTruck(_ t: PyDict) throws -> Truck {
        let length: Double = try Values.dbl(t.get("length_cm")) - Values.dbl(t.get("clearance_rear_cm"))
        let height: Double = try Values.dbl(t.get("height_cm")) - Values.dbl(t.get("clearance_top_cm"))
        let obstacles = JList<Obstacle>()
        for entry in try eachOf(t.get("structures")) {
            let s: PyDict = try Py.map(entry)
            let kind: Any? = s.get("kind")
            let label: String
            if truthy(s.get("name")) {
                label = try str(s.get("name"))
            } else {
                label = try Py.s(kind).jReplace("_", " ")
            }
            for k in STRUCTURE_NUMBERS {
                if s.get(k) == nil {
                    throw IllegalArgumentException(label + ": every measurement is needed.")
                }
            }
            let x: Double = try Values.dbl(s.get("x_cm"))
            let y: Double = try Values.dbl(s.get("y_cm"))
            let z: Double = try Values.dbl(s.get("z_cm"))
            let l: Double = try Values.dbl(s.get("length_cm"))
            let w: Double = try Values.dbl(s.get("width_cm"))
            let h: Double = try Values.dbl(s.get("height_cm"))
            let kindText: String = try str(kind)
            let bears: Bool = truthy(s.get("bears_load"))
            var maxLoad: Double? = nil
            if s.get("max_load_kg") != nil {
                maxLoad = try Values.dbl(s.get("max_load_kg"))
            }
            let deck: Bool = truthy(s.get("is_floor"))
            let solid: Bool = (kind as? String) != "keep_clear"
            obstacles.add(try Obstacle(label, x, y, z, l, w, h, kindText, bears, maxLoad, deck, solid))
        }
        let width: Double = try Values.dbl(t.get("width_cm"))
        var payload: Double = INF
        if truthy(t.get("max_payload_kg")) {
            payload = try Values.dbl(t.get("max_payload_kg"))
        }
        let equipment: String = try str(or(t.get("preset"), ""))
        let doorWidth: Double? = try optional(t.get("door_width_cm"))
        let doorHeight: Double? = try optional(t.get("door_height_cm"))
        let floorLimit: Double? = try optional(t.get("floor_limit_kg_m2"))
        let frontSupport: Double? = try optional(t.get("front_support_cm"))
        let rearSupport: Double? = try optional(t.get("rear_support_cm"))
        let maxFront: Double? = try optional(t.get("max_front_kg"))
        let maxRear: Double? = try optional(t.get("max_rear_kg"))
        let truck: Truck = try Truck(length, width, height,
                payload,
                equipment,
                doorWidth, doorHeight,
                floorLimit,
                frontSupport, rearSupport,
                maxFront, maxRear,
                obstacles)
        try Optimizer.checkObstacles(truck)
        return truck
    }

    private static func optional(_ v: Any?) throws -> Double? {
        if v == nil {
            return nil
        }
        return try Values.dbl(v)
    }

    // -------------------------------------------------------------------------------- lines
    public static let LINE_DEFAULTS: PyDict = {
        let d = PyDict()
        d.put("id", "")
        d.put("sku", "")
        d.put("name", "")
        d.put("description", "")
        d.put("length_cm", nil)
        d.put("width_cm", nil)
        d.put("height_cm", nil)
        d.put("weight_kg", nil)
        d.put("quantity", 1)
        d.put("freight_type", "carton")
        d.put("rotation", "any")
        d.put("allowed_up", nil)
        d.put("stackable", true)
        d.put("max_stack", nil)
        d.put("max_load_kg", nil)
        d.put("max_stack_height_cm", nil)
        d.put("fragile", false)
        d.put("floor_only", false)
        d.put("priority", 0)
        d.put("destination", "")
        d.put("delivery_stop", nil)
        d.put("order_number", "")
        d.put("category", "")
        d.put("handling", "")
        d.put("source_row", nil)
        // ---- packing progress (see Warehouse): not part of what a box-level plan depends on
        d.put("order_line", "")
        d.put("qty_packed", 0)
        return d
    }()
    /** 30 m: longer than any road trailer; larger values are entry mistakes. */
    public static let MAX_DIMENSION_CM: Double = 3000.0
    public static let MAX_WEIGHT_KG: Double = 100000.0
    public static let MAX_UNITS_PER_LINE: Int = 100000
    /** Per optimization. */
    public static let MAX_UNITS: Int = 50000

    public static func newLineId() -> String {
        return "f-" + hex10()
    }

    private static func hex10() -> String {
        return jRandomHex().jSubstring(0, 10)
    }

    private static func holds(_ container: Any?, _ a: String) throws -> Bool {
        let c = jValue(container)
        if let l = c as? AnyJList {
            for x in l.anyItems() {
                if (x as? String) == a {
                    return true
                }
            }
            return false
        }
        if let m = c as? AnyJMap {
            return m.anyHas(AnyHashable(a))
        }
        if let s = c as? String {
            return s.jContains(a)
        }
        throw Values.Refused(try Values.repr(container) + " is not a list")
    }

    /**
     * A freight line with every field present. Values that cannot be read become null and
     * are reported by `lineProblems`; nothing is replaced by a guess.
     */
    public static func normalizeLine(_ raw: PyDict?) throws -> PyDict {
        let line = merged(LINE_DEFAULTS, raw)
        for key in JList<String>.of("length_cm", "width_cm", "height_cm", "weight_kg", "max_load_kg",
                "max_stack_height_cm") {
            line.put(key, try numOrNull(line.get(key)))
        }
        if let weight = line.get("weight_kg") as? Double {
            if weight == 0.0 {
                line.put("weight_kg", nil)            // a weight of 0 is not a weight: it is not known
            }
        }
        for key in JList<String>.of("quantity", "max_stack", "delivery_stop", "priority", "source_row") {
            let f: Double? = try numOrNull(line.get(key))
            if f == nil {
                line.put(key, nil)
            } else if f! == jRint(f!) {
                line.put(key, try Values.whole(f!))
            } else {
                line.put(key, f!)
            }
        }
        line.put("priority", or(line.get("priority"), 0))
        let quantity: Any? = line.get("quantity")
        var q: Any? = 0
        if try Values.isWholeType(quantity) {
            if try Values.gt(quantity, 0) {
                q = quantity
            }
        }
        var packed: Any? = nil
        do {
            packed = try num(line.get("qty_packed"), 0)
        } catch is PlanError {
            packed = 0
        }
        let done: Any = try Values.toInt(or(packed, 0))
        var least: Any? = q
        if try Values.lt(done, q) {
            least = done
        }
        if try Values.gt(least, 0) {
            line.put("qty_packed", least)
        } else {
            line.put("qty_packed", 0)
        }
        for key in JList<String>.of("id", "sku", "name", "description", "destination", "order_number", "category",
                "handling", "order_line") {
            line.put(key, try Values.strip(try str(or(line.get(key), ""))))
        }
        if try Py.s(line.get("id")).isEmpty {
            line.put("id", newLineId())
        }
        for key in JList<String>.of("stackable", "fragile", "floor_only") {
            line.put(key, truthy(line.get(key)))
        }
        if truthy(line.get("allowed_up")) {
            let axes = PyList()
            for a in AXES {
                if try holds(line.get("allowed_up"), a) {
                    axes.add(a)
                }
            }
            if !axes.isEmpty() && axes.size() < 3 {
                line.put("allowed_up", axes)
            } else {
                line.put("allowed_up", nil)
            }
        } else {
            line.put("allowed_up", nil)
        }
        return line
    }

    /** Everything that is wrong (`error`: cannot be planned) or worth a look (`warning`). */
    public static func lineProblems(_ line: PyDict) throws -> PyList {
        let out = PyList()
        let id: Any? = line.get("id")
        let sizes = JList<JList<String>>()
        sizes.add(JList<String>.of("length_cm", "Length"))
        sizes.add(JList<String>.of("width_cm", "Width"))
        sizes.add(JList<String>.of("height_cm", "Height"))
        for size in sizes {
            let v: Any? = line.get(size[0])
            if v == nil {
                out.add(problem(id, size[0], "error", size[1] + " is missing."))
            } else if try Values.le(v, 0) {
                out.add(problem(id, size[0], "error", size[1] + " must be greater than 0."))
            } else if try Values.gt(v, MAX_DIMENSION_CM) {
                let message: String = size[1] + " is more than " + Py.general(MAX_DIMENSION_CM / 100.0)
                        + " m. Check the unit of measure."
                out.add(problem(id, size[0], "error", message))
            }
        }
        let q: Any? = line.get("quantity")
        if q == nil {
            out.add(problem(id, "quantity", "error", "Quantity is missing."))
        } else {
            var notWhole: Bool = try !Values.isWholeValue(q)
            if !notWhole {
                notWhole = try Values.lt(q, 0)
            }
            if notWhole {
                out.add(problem(id, "quantity", "error", "Quantity must be a whole number, 0 or more."))
            } else if try Values.gt(q, MAX_UNITS_PER_LINE) {
                out.add(problem(id, "quantity", "error", "Quantity is more than " + Py.grouped(MAX_UNITS_PER_LINE) + "."))
            } else if try Values.eq(q, 0) {
                out.add(problem(id, "quantity", "warning", "Quantity is 0: nothing of this freight will be loaded."))
            }
        }
        let w: Any? = line.get("weight_kg")
        if w == nil {
            out.add(problem(id, "weight_kg", "warning", "Weight is not known: this freight is planned by size only."))
        } else if try Values.lt(w, 0) {
            out.add(problem(id, "weight_kg", "error", "Weight cannot be negative."))
        } else if try Values.gt(w, MAX_WEIGHT_KG) {
            out.add(problem(id, "weight_kg", "error",
                    "Weight per unit is more than 100 tonnes. Check the unit of measure."))
        }
        let freightType: String? = line.get("freight_type") as? String
        if freightType == nil || !FREIGHT_TYPE_KEYS.contains(freightType!) {
            out.add(problem(id, "freight_type", "error",
                    try "'" + str(line.get("freight_type")) + "' is not a supported freight type."))
        }
        let rotation: String? = line.get("rotation") as? String
        if rotation == nil || !ROTATION_KEYS.contains(rotation!) {
            out.add(problem(id, "rotation", "error",
                    try "'" + str(line.get("rotation")) + "' is not a rotation rule (any, upright, fixed)."))
        }
        let ms: Any? = line.get("max_stack")
        if ms != nil {
            var wrong: Bool = try !Values.isWholeValue(ms)
            if !wrong {
                wrong = try Values.lt(ms, 1)
            }
            if wrong {
                out.add(problem(id, "max_stack", "error", "Maximum stacking layers must be a whole number, 1 or more."))
            }
        }
        if line.get("max_load_kg") != nil {
            if try Values.lt(line.get("max_load_kg"), 0) {
                out.add(problem(id, "max_load_kg", "error", "Maximum supported weight cannot be negative."))
            }
        }
        let h: Any? = line.get("max_stack_height_cm")
        if h != nil && truthy(line.get("height_cm")) {
            let limit: Double = try Values.dbl(h)
            let own: Double = try Values.dbl(line.get("height_cm"))
            if limit < own - 1e-6 && rotation != "any" {
                out.add(problem(id, "max_stack_height_cm", "error",
                        "Maximum stacking height is lower than the freight itself."))
            }
        }
        let ds: Any? = line.get("delivery_stop")
        if ds != nil {
            var wrong: Bool = try !Values.isWholeValue(ds)
            if !wrong {
                wrong = try Values.lt(ds, 1)
            }
            if wrong {
                out.add(problem(id, "delivery_stop", "error", "Delivery stop must be a whole number, 1 or more."))
            }
        }
        if try !Values.isWholeValue(line.get("priority")) {
            out.add(problem(id, "priority", "error", "Priority must be a whole number."))
        }
        if !truthy(line.get("stackable")) {
            if try Values.gt(or(line.get("max_stack"), 0), 1) {
                out.add(problem(id, "max_stack", "warning", "Marked not stackable, so the stacking layers are ignored."))
            }
        }
        if !truthy(line.get("stackable")) && truthy(line.get("max_load_kg")) {
            out.add(problem(id, "max_load_kg", "warning", "Marked not stackable, so the supported weight is ignored."))
        }
        return out
    }

    private static func problem(_ lineId: Any?, _ field: String, _ severity: String, _ message: String) -> PyDict {
        return Py.dict("line_id", lineId, "field", field, "severity", severity, "message", message)
    }

    public static func plannable(_ line: PyDict) throws -> Bool {
        for p in try Py.maps(try lineProblems(line)) {
            if (p.get("severity") as? String) == "error" {
                return false
            }
        }
        return true
    }

    /** Totals of a freight list. Volume and weight count only records that have them. */
    public static func linesSummary(_ lines: PyList) throws -> PyDict {
        let records: Int = lines.size()
        var units: Any = 0
        var valid: Int = 0
        var invalid: Int = 0
        var attention: Int = 0
        var missingWeight: Int = 0
        var volume: Double = 0.0
        var weight: Double = 0.0
        let seen = JMap<DuplicateKey, Int>()
        var duplicates: Int = 0
        for line in try Py.maps(lines) {
            let problems: PyList = try lineProblems(line)
            var errors = false
            for p in try Py.maps(problems) {
                if (p.get("severity") as? String) == "error" {
                    errors = true
                    break
                }
            }
            let quantity: Any? = line.get("quantity")
            var q: Any? = 0
            if try Values.isWholeType(quantity) {
                if try Values.gt(quantity, 0) {
                    q = quantity
                }
            }
            if errors {
                invalid += 1
            } else {
                valid += 1
                units = try Values.add(units, q)
                let l: Double = try Values.dbl(line.get("length_cm"))
                let w: Double = try Values.dbl(line.get("width_cm"))
                let h: Double = try Values.dbl(line.get("height_cm"))
                let n: Double = try Values.dbl(q)
                volume += l * w * h * n / 1e6
                if line.get("weight_kg") != nil {
                    let perUnit: Double = try Values.dbl(line.get("weight_kg"))
                    let count: Double = try Values.dbl(q)
                    weight += perUnit * count
                }
            }
            if line.get("weight_kg") == nil {
                missingWeight += 1
            }
            let key: DuplicateKey = try duplicateKey(line)
            let times: Int = seen.merge(key, 1) { (a: Int, b: Int) -> Int in a + b }
            if times == 2 {
                duplicates += 2
            } else if times > 2 {
                duplicates += 1
            }
            if !problems.isEmpty() {
                attention += 1
            }
        }
        let out = PyDict()
        out.put("records", records)
        out.put("units", units)
        out.put("valid", valid)
        out.put("invalid", invalid)
        out.put("attention", attention)
        out.put("volume_m3", Py.round(volume, 4))
        out.put("known_weight_kg", Py.round(weight, 3))
        out.put("missing_weight_records", missingWeight)
        out.put("duplicate_records", duplicates)
        return out
    }

    /**
     * What makes two freight records the same record entered twice: article, order, destination
     * (all without regard to case) and delivery stop.
     */
    public final class DuplicateKey: Hashable {
        public let sku: String
        public let orderNumber: String
        public let destination: String
        public let deliveryStop: Any?

        public init(_ sku: String, _ orderNumber: String, _ destination: String, _ deliveryStop: Any?) {
            self.sku = sku
            self.orderNumber = orderNumber
            self.destination = destination
            self.deliveryStop = jValue(deliveryStop)
        }

        public func equals(_ o: DuplicateKey?) -> Bool {
            guard let k = o else {
                return false
            }
            if !(sku == k.sku && orderNumber == k.orderNumber && destination == k.destination) {
                return false
            }
            // PORT: `try!`, because the key of a map cannot throw when it is compared; two values
            // are compared by `Values.eq`, which refuses nothing.
            return try! Values.eq(deliveryStop, k.deliveryStop)
        }

        public func hashCode() -> Int {
            // PORT: `try!`, because the key of a map cannot throw when it is hashed; the stop is a
            // number here, which `Values.dbl` reads.
            var stop: Int = 0
            if try! Values.isNumeric(deliveryStop) {
                stop = jHashCode(try! Values.dbl(deliveryStop) + 0.0)
            } else if let s = deliveryStop as? String {
                stop = s.jHashCode()
            }
            // PORT: a stop that is neither a number nor text (Java: its own `hashCode`) counts as 0;
            // equal keys still have equal hashes.
            return jHash(sku.jHashCode(), orderNumber.jHashCode(), destination.jHashCode(), stop)
        }

        /** The four parts in order, as a list. */
        public func toList() -> PyList {
            return Py.listOf(sku, orderNumber, destination, deliveryStop)
        }

        public static func == (x: DuplicateKey, y: DuplicateKey) -> Bool {
            return x.equals(y)
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(hashCode())
        }
    }

    public static func duplicateKey(_ line: PyDict) throws -> DuplicateKey {
        let sku: String = try Py.s(line.get("sku")).jToLowerCase()
        let order: String = try Py.s(line.get("order_number")).jToLowerCase()
        let destination: String = try Py.s(line.get("destination")).jToLowerCase()
        return DuplicateKey(sku, order, destination, line.get("delivery_stop"))
    }

    private static func optionalInt(_ v: Any?) throws -> Int? {
        if v == nil {
            return nil
        }
        return try Values.clampInt(try Values.toInt(v))
    }

    /** The engine's view of a freight line. */
    public static func lineToItem(_ line: PyDict, _ settings: PyDict) throws -> ItemType {
        var up: JList<String>? = nil
        if truthy(line.get("allowed_up")) {
            let axes = JList<String>()
            for a in try eachOf(line.get("allowed_up")) {
                axes.add(try Py.s(a))
            }
            up = axes
        }
        let itemId: String = try Py.s(or(line.get("sku"), line.get("id")))
        let name: String = try Py.s(or(or(line.get("name"), line.get("sku")), line.get("id")))
        let length: Double = try Values.dbl(line.get("length_cm"))
        let width: Double = try Values.dbl(line.get("width_cm"))
        let height: Double = try Values.dbl(line.get("height_cm"))
        // A weight that is not known is given to the engine as 0: it then takes no part in
        // any weight rule. The plan says so (see buildPlan) and claims no weight compliance.
        let weight: Double = try Values.dbl(or(line.get("weight_kg"), 0.0))
        let quantity: Int = try Values.clampInt(try Values.toInt(or(line.get("quantity"), 0)))
        let rotatable: Bool = (line.get("rotation") as? String) == "any"
        let stackable: Bool = truthy(line.get("stackable"))
        let priority: Int = try Values.clampInt(try Values.toInt(or(line.get("priority"), 0)))
        let rotation: String? = try Py.sN(line.get("rotation"))
        let freightType: String = try Py.s(line.get("freight_type"))
        let fragile: Bool = truthy(line.get("fragile"))
        let maxStack: Int? = try optionalInt(line.get("max_stack"))
        let maxLoad: Double? = try optional(line.get("max_load_kg"))
        let stop: Int? = try optionalInt(line.get("delivery_stop"))
        let destination: String = try Py.s(line.get("destination"))
        let category: String? = try Py.sN(line.get("category"))
        let placement: String = truthy(line.get("floor_only")) ? "floor" : "any"
        let maxStackHeight: Double? = try optional(line.get("max_stack_height_cm"))
        var group: String = ""
        if truthy(settings.get("keep_orders_together")) && truthy(line.get("order_number")) {
            group = try "Order " + str(line.get("order_number"))
        }
        return try ItemType(
                itemId,
                name,
                length, width, height,
                weight,
                quantity,
                rotatable, stackable,
                priority,
                rotation, freightType, fragile,
                maxStack, maxLoad,
                stop,
                destination, category,
                placement,
                false,
                maxStackHeight,
                nil,
                up,
                "any",
                group,
                "")
    }

    static let HASH_LINE_FIELDS: JList<String> = without(LINE_DEFAULTS, "description", "handling", "source_row",
            "name", "order_line", "qty_packed")
    static let HASH_TRUCK_FIELDS: JList<String> = without(TRUCK_DEFAULTS, "id", "name", "note", "verified")

    private static func without(_ defaults: PyDict, _ left: String...) -> JList<String> {
        let out = JList<String>()
        for k in defaults.keySet() {
            if !left.contains(k) {
                out.add(k)
            }
        }
        return out
    }

    /** Fingerprint of everything a plan depends on, to tell when it is out of date. */
    public static func inputHash(_ trucks: PyList, _ lines: PyList, _ settings: PyDict) throws -> String {
        let truckRows = PyList()
        for t in try Py.maps(trucks) {
            let rowOf = PyDict()
            for k in HASH_TRUCK_FIELDS {
                rowOf.put(k, try req(t, k))
            }
            truckRows.add(rowOf)
        }
        let lineRows = PyList()
        for line in try Py.maps(lines) {
            let rowOf = PyList()
            for k in HASH_LINE_FIELDS {
                rowOf.add(try req(line, k))
            }
            lineRows.add(rowOf)
        }
        let payload: PyDict = Py.dict("trucks", truckRows, "lines", lineRows, "settings", settings)
        return sha1(try Json.dumps(payload, Json.style().sortKeys()))
    }

    static func sha1(_ text: String) -> String {
        return jHexText(jSha1(jUtf8(text)))
    }

    // ----------------------------------------------------------------- from numbers to a plan
    /** One row of the validation panel: its key, its label and the codes of the findings it counts. */
    public final class Check {
        public let key: String
        public let label: String
        public let codes: JList<String>

        public init(_ key: String, _ label: String, _ codes: JList<String>) {
            self.key = key
            self.label = label
            self.codes = codes
        }
    }

    static let CHECKS: JList<Check> = {
        let out = JList<Check>()
        out.add(Check("boundaries", "Inside the trailer and through the door",
                JList<String>.of("out_of_bounds", "door", "app_bounds")))
        out.add(Check("collisions", "No overlapping freight", JList<String>.of("overlap", "app_overlap")))
        out.add(Check("support", "Supported, nothing floating", JList<String>.of("floating", "off_centre", "sequence")))
        out.add(Check("stacking", "Stacking restrictions",
                JList<String>.of("on_non_stackable", "stack_limit", "stack_height", "mixed_stack", "stack_incompatible",
                        "on_turned", "floor_only", "upper_only", "app_floor_only")))
        out.add(Check("orientation", "Allowed orientations", JList<String>.of("orientation", "app_orientation")))
        out.add(Check("weight", "Payload and stacking weight",
                JList<String>.of("overweight", "overload", "floor_overload", "weight_guard", "app_payload")))
        out.add(Check("duplicates", "Every unit assigned once",
                JList<String>.of("app_duplicate", "app_unknown_unit", "app_count")))
        out.add(Check("obstacles", "Clear of built-in structures",
                JList<String>.of("obstacle", "on_obstacle", "app_obstacle")))
        out.add(Check("access", "Loading sequence is accessible", JList<String>.of("blocked", "reach", "unload_blocked")))
        out.add(Check("grouping", "Grouping and compatibility rules",
                JList<String>.of("group_split", "incomplete_set", "segregation", "separation", "zone", "equipment")))
        return out
    }()

    private static func index(_ v: Any?) throws -> Int {
        if try !Values.isWholeType(v) {
            throw ClassCastException(try "a position in a list must be a whole number, not " + Values.repr(v))
        }
        return try Values.clampInt(try Values.toInt(v))
    }

    private static func at<T>(_ list: JList<T>, _ position: Any?) throws -> T {
        let i: Int = try index(position)
        return try list.getChecked(i < 0 ? i + list.size() : i)
    }

    static func placementsFromRows(_ rows: PyList, _ items: JList<ItemType>) throws -> JList<Placement> {
        let out = JList<Placement>()
        var n = 0
        for r in try Py.maps(rows) {
            n += 1
            let item: ItemType = try at(items, r.get("line"))
            let unit: Int = try Values.clampInt(try Values.toInt(r.get("unit")))
            let x: Double = try Values.toFloat(r.get("x"))
            let y: Double = try Values.toFloat(r.get("y"))
            let z: Double = try Values.toFloat(r.get("z"))
            let l: Double = try Values.toFloat(r.get("l"))
            let w: Double = try Values.toFloat(r.get("w"))
            let h: Double = try Values.toFloat(r.get("h"))
            let line: Int = try index(r.get("line"))
            out.add(try Placement(n, item, unit, x, y, z, l, w, h, line))
        }
        return out
    }

    /** Say more than the engine's code where the freight list itself shows the cause. */
    public static func refineReason(_ reason: String, _ line: PyDict, _ truck: Truck) throws -> String {
        if reason == "size" {
            let length: Double = try Values.dbl(line.get("length_cm"))
            let width: Double = try Values.dbl(line.get("width_cm"))
            let height: Double = try Values.dbl(line.get("height_cm"))
            let dims: JList<Double> = JList<Double>.of(length, width, height)
            let room: JList<Double> = JList<Double>.of(truck.length, truck.width, truck.height)
            dims.sort()
            room.sort()
            var fits = true
            for k in 0..<3 {
                if !(dims[k] <= room[k] + 1e-6) {
                    fits = false
                    break
                }
            }
            if fits && (line.get("rotation") as? String) != "any" {
                // (a sufficient test for the three sorted sizes: some turn of the box fits the body)
                return "orientation"
            }
        }
        if reason == "space" && (truthy(line.get("floor_only")) || !truthy(line.get("stackable"))) {
            return "floor_space"
        }
        return reason
    }

    private static func modeLabel(_ settings: PyDict) throws -> String {
        for m in try Py.maps(SEARCH_MODES) {
            if try Values.eq(m.get("key"), settings.get("mode")) {
                return try Py.s(m.get("label"))
            }
        }
        throw NoSuchElementException(try "no search mode " + Values.repr(settings.get("mode")))
    }

    private static func stripDots(_ s: String) -> String {
        let u = Array(s.utf16)
        var end = u.count
        while end > 0 && u[end - 1] == 46 {                  // '.'
            end -= 1
        }
        return s.jSubstring(0, end)
    }

    private static func warn(_ warnings: PyList, _ severity: Any?, _ code: Any?, _ message: Any?, _ step: Any?) {
        warnings.add(Py.dict("severity", severity, "code", code, "message", message, "step", step))
    }

    public static func buildPlan(_ truckDict: PyDict, _ lines: PyList, _ settings: PyDict, _ rows: PyList,
                                 _ unplaced: PyList) throws -> PyDict {
        return try buildPlan(truckDict, lines, settings, rows, unplaced, "", 0.0, 0, 0, nil, 1, false, nil, "", nil,
                nil)
    }

    /**
     * A plan as plain data, measured and checked from its coordinates.
     *
     * `rows` are placements in loading order (`line, unit, x, y, z, l, w, h` and
     * optionally `locked`); `unplaced` rows are `{line, count, reason}`. Nothing
     * is taken on trust: the engine's checker replays the steps, and `Checks.inspect` checks
     * the same numbers again with separate code.
     */
    public static func buildPlan(_ truckDict: PyDict, _ lines: PyList, _ settings: PyDict, _ rows: PyList,
                                 _ unplaced: PyList, _ strategy: String, _ runtimeS: Double,
                                 _ variantsRun: Int, _ variantsTotal: Int, _ notes: JList<String>?,
                                 _ loadNumber: Int, _ edited: Bool, _ offsets: PyList?,
                                 _ hashValue: String, _ planId: Any?, _ searchLabel: String?) throws -> PyDict {
        let truck: Truck = try effectiveTruck(truckDict)
        let lineDocs: JList<PyDict> = try Py.maps(lines)
        let items = JList<ItemType>()
        for line in lineDocs {
            items.add(try lineToItem(line, settings))
        }
        let opts: PackOptions = try packOptions(settings)
        let placements: JList<Placement> = try placementsFromRows(rows, items)
        let left = JList<Unplaced>()
        let unplacedDocs: JList<PyDict> = try Py.maps(unplaced)
        for u in unplacedDocs {
            if try Values.gt(u.get("count"), 0) {
                let lineNo: Int = try index(u.get("line"))
                let item: ItemType = try at(items, u.get("line"))
                let count: Int = try Values.clampInt(try Values.toInt(u.get("count")))
                let reason: String = try Py.s(u.get("reason"))
                left.add(try Unplaced(lineNo, item, count, reason))
            }
        }
        let res: PackResult = try Optimizer.assess(truck, placements, opts, left, strategy)
        if truthy(settings.get("keep_orders_together")) {
            res.validation = try Verify.evaluate(truck, res.placements, opts, items)
        }
        let engine: PyDict = res.validation
        let own: PyList = try Checks.inspect(truckDict, truck, lines, rows, unplaced)
        let violations = JList<PyDict>(try Py.maps(engine.get("violations")))
        violations.addAll(try Py.maps(own))
        try violations.sort { (a: PyDict, b: PyDict) throws -> Int in
            let x: Any? = or(a.get("step"), 0)
            let y: Any? = or(b.get("step"), 0)
            if try Values.lt(x, y) {
                return -1
            }
            if try Values.lt(y, x) {
                return 1
            }
            return 0
        }

        let offsetList: PyList
        if truthy(offsets) {
            offsetList = offsets!
        } else {
            offsetList = PyList()
            for _ in 0..<lines.size() {
                offsetList.add(0)
            }
        }
        let unknownLines = JSet<Int>()
        for i in 0..<lineDocs.size() {
            if lineDocs.get(i).get("weight_kg") == nil {
                unknownLines.add(i)
            }
        }
        var unknownUnits: Int = 0
        let rowDocs: JList<PyDict> = try Py.maps(rows)
        for r in rowDocs {
            let li: Any? = r.get("line")
            if try Values.isNumeric(li) {
                if try Values.isWholeValue(li) {
                    let lineNo: Int = try Values.clampInt(try Values.toInt(li))
                    if unknownLines.contains(lineNo) {
                        unknownUnits += 1
                    }
                }
            }
        }
        let loaded: Int = rows.size()
        var weightStatus: String = unknownUnits == 0 ? "known" : (unknownUnits == loaded ? "unknown" : "partial")
        if loaded == 0 {
            weightStatus = "known"
        }

        let outRows = PyList()
        let pairs: Int = Swift.min(res.placements.size(), rows.size())
        for n in 0..<pairs {
            let p: Placement = res.placements.get(n)
            let r: PyDict = rowDocs.get(n)
            let line: PyDict = lineDocs.get(p.line)
            let text: String = try Instructions.describe(p, truck, res.placements)
            let parts: JList<String> = text.jSplit("\n", -1)
            var `where` = JList<String>()
            if parts.length > 1 {
                let second: String = parts[1]
                let lead: Int = "Place it ".jLength()
                let rest: String = second.jLength() > lead ? second.jSubstring(lead) : ""
                `where` = stripDots(rest).jSplit(", ", -1)
            }
            let k: Int = `where`.size()
            let on = PyList()
            for below in p.on {
                on.add(below)
            }
            let unitNotes = PyList()
            for note in try Instructions.handlingNotes(p) {
                unitNotes.add(note)
            }
            if truthy(line.get("handling")) {
                unitNotes.add(try "Handling: " + str(line.get("handling")))
            }
            let out = PyDict()
            out.put("step", p.step)
            out.put("line", p.line)
            out.put("unit", p.unit)
            let idText: String = try str(line.get("id"))
            let offset: Any? = try at(offsetList, p.line)
            let unitNo: Any = try Values.add(p.unit, offset)
            out.put("unit_id", try idText + "#" + str(unitNo))
            out.put("x", p.x)
            out.put("y", p.y)
            out.put("z", p.z)
            out.put("l", p.l)
            out.put("w", p.w)
            out.put("h", p.h)
            out.put("turn", try p.turn())
            out.put("support", Py.round(p.support, 4))
            out.put("on", on)
            out.put("access", p.access)
            out.put("reach", Py.round(p.reach, 2))
            out.put("load_above_kg", Py.round(p.loadAbove, 2))
            out.put("flags", PyList(p.flags.anyItems()))
            out.put("locked", truthy(r.get("locked")))
            out.put("instruction", text)
            out.put("instruction_in", try Instructions.describe(p, truck, res.placements, "in"))
            var whereText: String = ""
            if k > 2 {
                whereText = jJoin(", ", `where`.subList(0, k - 2))
            } else if k > 0 {
                whereText = `where`.get(0)
            }
            let frontText: String = k >= 2 ? `where`.get(k - 2) : ""
            let sideText: String = k >= 2 ? `where`.get(k - 1) : ""
            out.put("instruction_parts", Py.dict(
                    "where", whereText,
                    "front", frontText,
                    "side", sideText))
            out.put("notes", unitNotes)
            outRows.add(out)
        }

        let m: PyDict = res.metrics
        let wr: PyDict = try Py.map(res.analysis.get("weight"))
        let stability: PyDict = try Py.map(res.analysis.get("stability"))
        let free: PyDict = try Optimizer.freeSpace(truck, res.placements)
        let usable: Double = try truck.usableVolume() / 1e6
        let volumes = PyList()
        for r in rowDocs {
            volumes.add(try Values.mul(try Values.mul(r.get("l"), r.get("w")), r.get("h")))
        }
        let loadedVolume: Double = try Values.dbl(try Values.sum(volumes)) / 1e6
        let known: Bool = weightStatus == "known" && loaded > 0
        let payload: Any? = truckDict.get("max_payload_kg")
        let totalW: Any? = wr.get("total_weight")
        let counts = PyList()
        for u in unplacedDocs {
            counts.add(u.get("count"))
        }
        let unplacedUnits: Any = try Values.sum(counts)
        let loadLength: Any? = m.get("load_length")
        let roomLeft: Double = try truck.length - Values.dbl(loadLength)
        let volumeLeft: Double = usable - loadedVolume

        let summary = PyDict()
        summary.put("cube_utilization", usable != 0.0 ? Py.round(loadedVolume / usable, 4) : 0.0)
        summary.put("usable_volume_m3", Py.round(usable, 4))
        summary.put("loaded_volume_m3", Py.round(loadedVolume, 4))
        summary.put("remaining_volume_m3", Py.round(volumeLeft > 0.0 ? volumeLeft : 0.0, 4))
        summary.put("total_units", try Values.add(loaded, unplacedUnits))
        summary.put("loaded_units", loaded)
        summary.put("unplaced_units", unplacedUnits)
        summary.put("weight_status", weightStatus)
        summary.put("unknown_weight_units", unknownUnits)
        if weightStatus == "unknown" {
            summary.put("loaded_weight_kg", nil)
        } else {
            summary.put("loaded_weight_kg", try Values.round(totalW, 3))
        }
        summary.put("max_payload_kg", payload)
        if known && truthy(payload) {
            let share: Double = try Values.dbl(totalW) / Values.dbl(payload)
            summary.put("payload_utilization", Py.round(share, 4))
        } else {
            summary.put("payload_utilization", nil)
        }
        if known && truthy(payload) {
            summary.put("remaining_payload_kg", try Values.round(try Values.sub(payload, totalW), 3))
        } else {
            summary.put("remaining_payload_kg", nil)
        }
        summary.put("front_rear", nil)
        summary.put("left_right", nil)
        summary.put("axle_estimate", nil)
        summary.put("load_length_cm", try Values.round(loadLength, 2))
        summary.put("remaining_length_cm", Py.round(roomLeft > 0.0 ? roomLeft : 0.0, 2))
        summary.put("free_floor_m2", free.get("free_floor"))
        summary.put("runtime_s", Py.round(runtimeS, 2))
        summary.put("strategy", strategy)
        summary.put("mode", settings.get("mode"))
        summary.put("objective", settings.get("objective"))
        summary.put("variants_run", variantsRun)
        summary.put("variants_total", variantsTotal)
        summary.put("geometry_only", weightStatus != "known")
        summary.put("stability", Py.dict("tip_risk_units", stability.get("tip_risk")))
        summary.put("loading_time_estimate_s", m.get("loading_time_s"))
        var weighed: Bool = known
        if weighed {
            weighed = try Values.gt(totalW, 0)
        }
        if weighed {
            let total: Double = try Values.dbl(totalW)
            let half: Double = truck.length / 2.0
            let frontSum: Models.Sum = try Models.Sum()
            var anyPlaced = false
            for p in res.placements {
                let x2: Double = try p.x2()
                let a: Double = x2 <= half ? x2 : half
                let b: Double = p.x <= half ? p.x : half
                let d: Double = a - b
                try frontSum.add(p.item.weight * (d > 0.0 ? d : 0.0) / p.l)
                anyPlaced = true
            }
            var front: Double = 0.0
            if anyPlaced {
                front = try frontSum.value()
            }
            let frontPct: Double = Py.round(100.0 * front / total, 1)
            let rearPct: Double = Py.round(100.0 - 100.0 * front / total, 1)
            summary.put("front_rear", Py.dict("front_pct", frontPct,
                    "rear_pct", rearPct))
            let leftW: Double = try Values.dbl(wr.get("left"))
            let leftPct: Double = Py.round(100.0 * leftW / total, 1)
            let rightPct: Double = Py.round(100.0 - 100.0 * leftW / total, 1)
            summary.put("left_right", Py.dict("left_pct", leftPct,
                    "right_pct", rightPct))
            if truthy(wr.get("supports")) {
                let s: PyDict = try Py.map(wr.get("supports"))
                let axle = PyDict()
                axle.put("front_kg", s.get("front"))
                axle.put("rear_kg", s.get("rear"))
                axle.put("front_limit_kg", s.get("front_limit"))
                axle.put("rear_limit_kg", s.get("rear_limit"))
                summary.put("axle_estimate", axle)
            }
        }

        // ---- warnings
        let warnings = PyList()
        for i in 0..<Swift.min(200, violations.size()) {
            let v: PyDict = violations.get(i)
            warn(warnings, "danger", v.get("code"), v.get("message"), v.get("step"))
        }
        if violations.size() > 200 {
            warn(warnings, "danger", "more", "...and " + String(violations.size() - 200) + " more failed checks.", nil)
        }
        if unknownUnits != 0 {
            let rest: Int = loaded - unknownUnits
            var message: String = String(unknownUnits) + " loaded unit"
            message += unknownUnits != 1 ? "s have" : " has"
            message += " no known weight. "
            message += "This is a geometry-only plan: payload, stacking weight, axle and balance figures are "
            message += "NOT verified"
            if rest != 0 {
                message += " (the weights shown cover only the other " + String(rest)
                message += " units; the real load is heavier)."
            } else {
                message += "."
            }
            warn(warnings, "warning", "unknown_weight", message, nil)
        }
        if !truthy(truckDict.get("verified")) {
            var message: String
            if truthy(truckDict.get("preset")) {
                message = "Truck dimensions are typical preset values, not measured. Verify them against the actual "
                message += "equipment before loading."
            } else {
                message = "Truck dimensions have not been marked as verified against the actual equipment."
            }
            warn(warnings, "info", "unverified_truck", message, nil)
        }
        if weightStatus == "known" {
            for w in try Py.maps(wr.get("warnings")) {
                if (w.get("code") as? String) != "no_weights" {
                    warn(warnings, w.get("severity"), w.get("code"), w.get("message"), nil)
                }
            }
        }
        let tips: Any? = stability.get("tip_risk")
        if truthy(tips) {
            var message: String = try str(tips) + " unit"
            message += try !Values.eq(tips, 1) ? "s stand" : " stands"
            message += " in a tall, narrow stack with nothing beside it. Secure such stacks so they cannot tip."
            warn(warnings, "warning", "tip_risk", message, nil)
        }
        if !truthy(settings.get("enforce_access")) && truthy(engine.get("blocked_steps")) {
            var message: String = try str(engine.get("blocked_steps"))
            message += " step(s) have no clear straight path from the doors. The loading-access rule "
            message += "is switched off, so this arrangement may not be loadable in the order shown."
            warn(warnings, "warning", "access_not_enforced", message, nil)
        }
        if truthy(engine.get("reach_exceeded")) {
            var reported = false
            for v in violations {
                if (v.get("code") as? String) == "reach" {
                    reported = true
                    break
                }
            }
            if !reported {
                warn(warnings, "info", "reach",
                        try str(engine.get("reach_exceeded")) + " unit(s) are set down beyond normal reach.", nil)
            }
        }
        for u in unplacedDocs {
            if (u.get("reason") as? String) == "time" {
                var message: String = "Planning stopped at the time limit before every unit was tried. "
                message += "Raise the time limit or use Maximum Cube to plan the rest."
                warn(warnings, "warning", "time", message, nil)
                break
            }
        }
        for w in try Py.maps(warnings) {
            _ = try severityRank(w.get("severity"))
        }
        try warnings.sort { (a: Any?, b: Any?) throws -> Int in
            let x: Int = try severityRank(try Py.map(a).get("severity"))
            let y: Int = try severityRank(try Py.map(b).get("severity"))
            return jCompare(x, y)
        }

        // ---- validation panel
        // PORT: in Java the codes are the keys of the count as they are (`Map<Object, Long>`). Here
        // the codes that are text are counted by their text; a code that is not text is no code of
        // any check, and is counted with the "other" findings directly.
        let codeCounts = JMap<String, Int>()
        var unnamed: Int = 0
        for v in violations {
            if let code = v.get("code") as? String {
                codeCounts.merge(code, 1) { (a: Int, b: Int) -> Int in a + b }
            } else {
                unnamed += 1
            }
        }
        let checkRows = PyList()
        let knownCodes = JSet<String>()
        for check in CHECKS {
            var n: Int = 0
            for c in check.codes {
                n += codeCounts.getOrDefault(c, 0)
                knownCodes.add(c)
            }
            let rowOf = PyDict()
            rowOf.put("key", check.key)
            rowOf.put("label", check.label)
            rowOf.put("ok", n == 0)
            rowOf.put("problems", n)
            rowOf.put("applies", true)
            let key: String = check.key
            let grouped: Bool = truthy(settings.get("keep_orders_together")) || truthy(settings.get("stack_rules"))
            if key == "weight" && unknownUnits != 0 {
                rowOf.put("applies", false)
                var note: String = "Not verified: " + String(unknownUnits) + " loaded unit"
                note += unknownUnits != 1 ? "s have" : " has"
                note += " no known weight."
                rowOf.put("note", note)
            } else if key == "weight" && !truthy(payload) {
                rowOf.put("note",
                        "No payload limit is set for this truck: stacking weight was checked, payload was not.")
            } else if key == "access" && !truthy(settings.get("enforce_access")) {
                rowOf.put("applies", false)
                rowOf.put("note", "Not enforced: the loading-access rule is switched off.")
            } else if key == "grouping" && !grouped {
                rowOf.put("applies", false)
                rowOf.put("note", "No grouping or compatibility rule is switched on.")
            } else if key == "obstacles" && !truthy(truckDict.get("structures")) {
                rowOf.put("applies", false)
                rowOf.put("note", "This truck has no built-in structures.")
            }
            checkRows.add(rowOf)
        }
        var other: Int = unnamed
        for e in codeCounts.entrySet() {
            if !knownCodes.contains(e.key) {
                other += e.value
            }
        }
        if other != 0 {
            let rowOf = PyDict()
            rowOf.put("key", "other")
            rowOf.put("label", "Other rules")
            rowOf.put("ok", false)
            rowOf.put("problems", other)
            rowOf.put("applies", true)
            checkRows.add(rowOf)
        }
        let valid: Bool = violations.isEmpty()

        let label: String
        if truthy(searchLabel) {
            label = searchLabel!
        } else {
            label = try modeLabel(settings)
        }
        var statement: String
        if edited {
            statement = "Arranged by hand. "
            statement += valid ? "Every check passed."
                    : "It does NOT pass the checks: see the failed checks before using it."
        } else if !valid {
            statement = "This plan did NOT pass the independent checks and must not be used."
        } else {
            var tried: String = ""
            if variantsTotal != 0 {
                tried = ", " + String(variantsRun) + " of " + String(variantsTotal) + " strategies tried"
            }
            statement = "Best valid plan found within the " + label + " search (" + Py.fixed(runtimeS, 1) + " s"
            statement += tried + "). A heuristic result, not a proven optimum."
        }
        summary.put("result_statement", statement)

        let unplacedRows = PyList()
        for u in unplacedDocs {
            if try Values.gt(u.get("count"), 0) {
                let reason: Any? = u.get("reason")
                var reasonText: Any? = reason
                if let code = reason as? String {
                    if UNPLACED_REASONS.containsKey(code) {
                        reasonText = UNPLACED_REASONS.get(code)
                    }
                }
                let rowOf = PyDict()
                rowOf.put("line", u.get("line"))
                rowOf.put("count", u.get("count"))
                rowOf.put("reason", reason)
                rowOf.put("reason_text", reasonText)
                unplacedRows.add(rowOf)
            }
        }
        let plan = PyDict()
        if truthy(planId) {
            plan.put("id", planId)
        } else {
            plan.put("id", "p-" + hex10())
        }
        plan.put("truck_id", truckDict.get("id"))
        plan.put("truck", truckDict)
        plan.put("load_number", loadNumber)
        plan.put("lines", lines)
        plan.put("settings", settings)
        plan.put("input_hash", hashValue)
        plan.put("unit_offsets", offsetList)
        plan.put("engine_version", Optimizer.ENGINE_VERSION)
        plan.put("valid", valid)
        plan.put("edited", edited)
        plan.put("placements", outRows)
        plan.put("unplaced", unplacedRows)
        plan.put("summary", summary)
        plan.put("warnings", warnings)
        let shown: JList<PyDict> = violations.subList(0, Swift.min(500, violations.size()))
        let validation = PyDict()
        validation.put("ok", valid)
        validation.put("checks", checkRows)
        validation.put("violations", PyList(shown.anyItems()))
        validation.put("violations_total", violations.size())
        plan.put("validation", validation)
        if notes == nil {
            plan.put("notes", PyList())
        } else {
            plan.put("notes", PyList(notes!.anyItems()))
        }
        return plan
    }

    private static func severityRank(_ severity: Any?) throws -> Int {
        let s: String? = severity as? String
        if s == "danger" {
            return 0
        }
        if s == "warning" {
            return 1
        }
        if s == "info" {
            return 2
        }
        throw NoSuchElementException(try Values.repr(severity))
    }

    // ------------------------------------------------------------------------------ searching
    /** The rows of an engine result: placements and what was left behind. */
    final class Rows {
        let rows: PyList
        let left: PyList

        init(_ rows: PyList, _ left: PyList) {
            self.rows = rows
            self.left = left
        }
    }

    /** Engine result -> plain rows, with line numbers mapped back when the list was shuffled. */
    static func rowsOf(_ res: PackResult, _ lineMap: JList<Int>?) -> Rows {
        let mapped: Bool = lineMap != nil && !lineMap!.isEmpty()
        let rows = PyList()
        for p in res.placements {
            let line: Int = mapped ? lineMap!.get(p.line) : p.line
            let row = PyDict()
            row.put("line", line)
            row.put("unit", p.unit)
            row.put("x", p.x)
            row.put("y", p.y)
            row.put("z", p.z)
            row.put("l", p.l)
            row.put("w", p.w)
            row.put("h", p.h)
            rows.add(row)
        }
        let left = PyList()
        for u in res.unplacedDetail {
            let line: Int = mapped ? lineMap!.get(u.line) : u.line
            left.add(Py.dict("line", line, "count", u.count,
                    "reason", u.reason))
        }
        return Rows(rows, left)
    }

    // PORT: helper. What `unitKey` hands back, a key of maps and a member of sets: in Java an
    // `Object`, a `Double` for a number and the value itself for anything else. Numbers are told
    // apart by their bits, as `Double.equals` does. A value that is no number and cannot be a key
    // in Swift (a list, a map, null) counts as one and the same key.
    private struct UnitKey: Hashable {
        let number: UInt64?
        let other: AnyHashable?

        static func of(_ d: Double) -> UnitKey {
            let v: Double = d + 0.0
            return UnitKey(number: v.isNaN ? Double.nan.bitPattern : v.bitPattern, other: nil)
        }
    }

    /** A value that tells units of one line apart: numbers by their value, anything else as it is. */
    private static func unitKey(_ unit: Any?) throws -> UnitKey {
        if try Values.isNumeric(unit) {
            return UnitKey.of(try Values.dbl(unit))
        }
        return UnitKey(number: nil, other: jValue(unit) as? AnyHashable)
    }

    /**
     * Units of a line are numbered 1, 2, 3 ... without gaps or repeats. The first `kept`
     * rows keep their numbers (freight that was not moved).
     */
    static func renumberUnits(_ rows: PyList, _ kept: Int) throws {
        let used = JMap<UnitKey, JSet<UnitKey>>()
        let fixed: Int = Swift.min(kept, rows.size())
        let docs: JList<PyDict> = try Py.maps(rows)
        for r in docs.subList(0, fixed) {
            let line: UnitKey = try unitKey(r.get("line"))
            let taken: JSet<UnitKey> = used.computeIfAbsent(line) { (_: UnitKey) -> JSet<UnitKey> in JSet<UnitKey>() }
            taken.add(try unitKey(r.get("unit")))
        }
        let next = JMap<UnitKey, Int>()
        for r in docs.subList(fixed, docs.size()) {
            let line: UnitKey = try unitKey(r.get("line"))
            let taken: JSet<UnitKey> = used.computeIfAbsent(line) { (_: UnitKey) -> JSet<UnitKey> in JSet<UnitKey>() }
            var n: Int = next.getOrDefault(line, 1)
            while taken.contains(UnitKey.of(Double(n))) {
                n += 1
            }
            r.put("unit", n)
            taken.add(UnitKey.of(Double(n)))
            next.put(line, n + 1)
        }
    }

    /** One stage of a search: what it does, the engine objective it uses, and its seconds. */
    public final class Stage {
        public let kind: String
        public let mode: String
        public let seconds: Double

        public init(_ kind: String, _ mode: String, _ seconds: Double) {
            self.kind = kind
            self.mode = mode
            self.seconds = seconds
        }
    }

    /**
     * (kind, engine objective, seconds) for each search stage of a mode.
     *
     * The first stage is always one call of the engine's `optimize` with the chosen
     * objective. Maximum Cube adds stages.
     */
    public static func planStages(_ settings: PyDict) throws -> JList<Stage> {
        let budget: Double = try timeBudget(settings)
        let objective: String = try Py.s(settings.get("objective"))
        let stages = JList<Stage>()
        if (settings.get("mode") as? String) != "max_cube" {
            stages.add(Stage("engine", objective, budget))
            return stages
        }
        stages.add(Stage("engine", objective, budget * 0.4))
        let others = JList<String>()
        for m in JList<String>.of("max_volume", "min_length", "max_items", "balanced", "weight_balance") {
            if m != objective {
                others.add(m)
            }
        }
        for m in others {
            stages.add(Stage("engine", m, budget * 0.3 / Double(others.size())))
        }
        stages.add(Stage("shuffle", objective, budget * 0.3))
        return stages
    }

    public static func planTruck(_ truckDict: PyDict, _ lines: PyList, _ settings: PyDict) throws -> PyDict {
        return try planTruck(truckDict, lines, settings, nil, 1, nil, "", "", nil, 20240601)
    }

    /**
     * Search for the best valid plan of `lines` on one truck.
     *
     * `progress` is called with `{"stage", "fraction", "plan"}`; `plan` is the
     * best checked plan so far whenever it changes, so a caller that stops the search early
     * still holds a valid result.
     */
    public static func planTruck(_ truckDict: PyDict, _ lines: PyList, _ settings: PyDict,
                                 _ progress: Progress?, _ loadNumber: Int,
                                 _ offsets: PyList?, _ hashValue: String, _ truckLabel: String,
                                 _ keepRows: PyList?, _ seed: Int) throws -> PyDict {
        let search: Search = try Search(truckDict, lines, settings, progress, loadNumber, offsets, hashValue,
                truckLabel, keepRows)
        return try search.run(seed)
    }

    /** One search on one truck: the candidates found so far and the best checked plan among them. */
    private final class Search {
        let t0: Double
        let truckDict: PyDict
        let lines: PyList
        let settings: PyDict
        let progress: Planner.Progress?
        let loadNumber: Int
        let offsets: PyList?
        let hashValue: String
        let truckLabel: String
        let keepRows: PyList
        let truck: Truck
        let objective: String
        let kept: Int

        /** Engine results (finished and checked by the engine). */
        let pool: JList<PackResult> = JList<PackResult>()
        // PORT: Java's `IdentityHashMap<PackResult, List<Integer>>`: a result is the key as the
        // object it is, which is its `ObjectIdentifier`. A result whose line map is null has no entry.
        let origin: JMap<ObjectIdentifier, JList<Int>> = JMap<ObjectIdentifier, JList<Int>>()
        let seen: JSet<JList<JList<Double>>> = JSet<JList<JList<Double>>>()
        var bestPlan: PyDict? = nil
        var bestSig: PackResult? = nil
        // PORT: `run` in Java, where a field and a method may have one name; the method keeps it.
        var runCount: Int = 0
        var total: Int = 0
        let notes: JList<String> = JList<String>()
        var rejected: Int = 0

        init(_ truckDict: PyDict, _ lines: PyList, _ settings: PyDict,
             _ progress: Planner.Progress?, _ loadNumber: Int, _ offsets: PyList?, _ hashValue: String,
             _ truckLabel: String, _ keepRows: PyList?) throws {
            self.t0 = try Py.perfCounter()
            self.truckDict = truckDict
            self.lines = lines
            self.settings = settings
            self.progress = progress
            self.loadNumber = loadNumber
            self.offsets = offsets
            self.hashValue = hashValue
            self.truckLabel = truckLabel
            let keep: PyList = keepRows == nil ? PyList() : keepRows!
            self.keepRows = keep
            self.truck = try Planner.effectiveTruck(truckDict)
            self.objective = try Py.s(settings.get("objective"))
            self.kept = keep.size()
        }

        func report(_ stage: String, _ fraction: Double, _ plan: PyDict?) throws {
            if progress != nil {
                let capped: Double = fraction < 1.0 ? fraction : 1.0
                let name: String = truckLabel + stage
                let share: Double = capped > 0.0 ? capped : 0.0
                let event: PyDict = Py.dict("stage", name, "fraction", share,
                        "plan", plan)
                try progress!(event)
            }
        }

        private static func key(_ v: Double) -> Double {
            return Py.round(v, 3) + 0.0
        }

        func consider(_ result: Optimization, _ lineMap: JList<Int>?, _ stageNotes: Bool) throws {
            if stageNotes {
                for n in result.notes {
                    if !notes.contains(n) {
                        notes.add(n)
                    }
                }
            }
            for alt in result.alternatives {
                let found: Rows = try Planner.rowsOf(alt, lineMap)
                let sig = JList<JList<Double>>()
                for r in try Py.maps(found.rows) {
                    let line: Int = try Py.i(r.get("line"))
                    let x: Double = Search.key(try Py.f(r.get("x")))
                    let y: Double = Search.key(try Py.f(r.get("y")))
                    let z: Double = Search.key(try Py.f(r.get("z")))
                    let l: Double = Search.key(try Py.f(r.get("l")))
                    let w: Double = Search.key(try Py.f(r.get("w")))
                    let h: Double = Search.key(try Py.f(r.get("h")))
                    sig.add(JList<Double>.of(Double(line), x, y,
                            z, l, w,
                            h))
                }
                sig.sort { (a: JList<Double>, b: JList<Double>) -> Int in
                    for k in 0..<7 {
                        let c: Int = jCompare(a.get(k), b.get(k))
                        if c != 0 {
                            return c
                        }
                    }
                    return 0
                }
                if seen.contains(sig) {
                    continue
                }
                seen.add(sig)
                pool.add(alt)
                if lineMap != nil {
                    origin.put(ObjectIdentifier(alt), lineMap!)
                } else {
                    origin.remove(ObjectIdentifier(alt))
                }
            }
            for cand in try Optimizer.rank(objective, pool) {
                if bestSig != nil && cand === bestSig! {
                    return
                }
                let found: Rows = try Planner.rowsOf(cand, origin.get(ObjectIdentifier(cand)))
                let rows: PyList = found.rows
                try Planner.renumberUnits(rows, kept)
                for i in 0..<Swift.min(rows.size(), keepRows.size()) {
                    let k: PyDict = try Py.map(keepRows.get(i))
                    let locked: Bool = k.containsKey("locked") ? Planner.truthy(k.get("locked")) : true
                    try Py.map(rows.get(i)).put("locked", locked)
                }
                for u in try Py.maps(found.left) {
                    let reason: String = try Py.s(u.get("reason"))
                    let line: PyDict = try Py.map(try Planner.at(lines, u.get("line")))
                    u.put("reason", try Planner.refineReason(reason, line, truck))
                }
                let elapsed: Double = try Py.perfCounter() - t0
                let plan: PyDict = try Planner.buildPlan(truckDict, lines, settings, rows, found.left, cand.strategy,
                        elapsed, runCount, total, notes, loadNumber, false, offsets, hashValue, nil, nil)
                if Planner.truthy(plan.get("valid")) {
                    bestPlan = plan
                    bestSig = cand
                    return
                }
                rejected += 1
                Search.removeSame(pool, cand)     // never offered again: it failed the re-check of its coordinates
            }
        }

        private static func removeSame(_ pool: JList<PackResult>, _ cand: PackResult) {
            for i in 0..<pool.size() {
                if pool.get(i) === cand {
                    pool.removeAt(i)
                    return
                }
            }
        }

        private func allLoaded() -> Bool {
            if bestPlan == nil {
                return false
            }
            if Planner.truthy(bestPlan!.get("unplaced")) {
                return false
            }
            return objective == "max_volume" || objective == "max_items"
        }

        func run(_ seed: Int) throws -> PyDict {
            var items = JList<ItemType>()
            for line in try Py.maps(lines) {
                items.add(try Planner.lineToItem(line, settings))
            }
            let stages: JList<Stage> = try Planner.planStages(settings)
            let seconds = PyList()
            for s in stages {
                seconds.add(s.seconds)
            }
            var totalTime: Double = try Values.dbl(try Values.sum(seconds))
            if totalTime == 0.0 {
                totalTime = 1.0
            }
            var standing: JList<Placement>? = nil
            if kept > 0 {
                standing = try Planner.placementsFromRows(keepRows, items)
            }
            if kept > 0 {
                // the engine is given what may still be loaded: the offered quantity less what stays in place
                let staying = JMap<Int, Int>()
                for r in try Py.maps(keepRows) {
                    let line: Int = try Planner.index(r.get("line"))
                    staying.merge(line, 1) { (a: Int, b: Int) -> Int in a + b }
                }
                let reduced = JList<ItemType>()
                for i in 0..<items.size() {
                    let it: ItemType = items.get(i)
                    reduced.add(try it.withQuantity(Swift.max(0, it.quantity - staying.getOrDefault(i, 0))))
                }
                items = reduced
            }
            var doneTime: Double = 0.0
            let rng = PyRandom(seed)
            var n: Int = 0
            for stage in stages {
                n += 1
                let secs: Double = stage.seconds
                var name: String = "trying loading strategies"
                if stages.size() > 1 {
                    name = "trying loading strategies (" + String(n) + " of " + String(stages.size()) + ")"
                }
                try report(name, doneTime / totalTime, nil)
                if stage.kind == "engine" {
                    let opts: PackOptions = try Planner.packOptions(settings, stage.mode, secs)
                    let result: Optimization
                    if standing != nil {
                        result = try Optimizer.extend(truck, standing!, items, opts)
                    } else {
                        result = try Optimizer.optimize(truck, items, opts)
                    }
                    runCount += result.variantsRun
                    total += result.variantsTotal
                    let before: PackResult? = bestSig
                    try consider(result, nil, n == 1)
                    if bestSig !== before {
                        try report(name, (doneTime + secs) / totalTime, bestPlan)
                    }
                } else {
                    // The same strategies again with the freight list in other orders: lines that tie
                    // in a strategy's ordering are then tried in a different sequence.
                    let stageEnd: Double = try Py.perfCounter() + secs
                    // PORT: `each` in Java (see `eachOf`)
                    let share: Double = secs / 6.0
                    let opts: PackOptions = try Planner.packOptions(settings, stage.mode, share > 0.3 ? share : 0.3)
                    var rounds: Int = 0
                    while true {
                        let clock: Double = try Py.perfCounter()
                        if !(clock < stageEnd && rounds < 200 && items.size() > 1) {
                            break
                        }
                        let order = JList<Int>()
                        for i in 0..<items.size() {
                            order.add(i)
                        }
                        try rng.shuffle(order)
                        let shuffled = JList<ItemType>()
                        for i in order {
                            shuffled.add(items.get(i))
                        }
                        let result: Optimization
                        if standing != nil {
                            let back = JList<Int>(repeating: 0, count: order.size())
                            for now in 0..<order.size() {
                                back[order.get(now)] = now
                            }
                            let moved = JList<Placement>()
                            for p in standing! {
                                moved.add(try p.withLine(back[p.line]))
                            }
                            result = try Optimizer.extend(truck, moved, shuffled, opts)
                        } else {
                            result = try Optimizer.optimize(truck, shuffled, opts)
                        }
                        rounds += 1
                        runCount += result.variantsRun
                        total += result.variantsTotal
                        let before: PackResult? = bestSig
                        try consider(result, order, false)
                        let remaining: Double = try stageEnd - Py.perfCounter()
                        let leftS: Double = remaining > 0.0 ? remaining : 0.0
                        try report("trying other loading orders (round " + String(rounds) + ")",
                                (doneTime + secs - leftS) / totalTime, bestSig !== before ? bestPlan : nil)
                        if allLoaded() {
                            break          // everything is on the truck: no other order can load more
                        }
                    }
                }
                doneTime += secs
                if allLoaded() && n == 1 {
                    break                  // everything fits already
                }
            }

            if bestPlan == nil {
                // nothing passed (should not happen): an empty, checked plan, with all freight accounted for
                let left = PyList()
                for i in 0..<items.size() {
                    if items.get(i).quantity != 0 {
                        left.add(Py.dict("line", i, "count", items.get(i).quantity, "reason", "space"))
                    }
                }
                let rows = PyList()
                for r in try Py.maps(keepRows) {
                    rows.add(PyDict(r))
                }
                bestPlan = try Planner.buildPlan(truckDict, lines, settings, rows, left, "none", 0.0, 0, 0, nil,
                        loadNumber, false, offsets, hashValue, nil, nil)
                notes.add("No candidate plan passed the checks.")
            }
            if rejected != 0 {
                notes.add(String(rejected) + " candidate plan(s) were discarded because they did not pass the re-check.")
            }
            // final figures: total runtime and how much was tried
            let best: PyDict = bestPlan!
            let elapsed: Double = try Py.perfCounter() - t0
            let summary: PyDict = try Py.map(best.get("summary"))
            summary.put("runtime_s", Py.round(elapsed, 2))
            summary.put("variants_run", runCount)
            summary.put("variants_total", total)
            if Planner.truthy(best.get("valid")) && !Planner.truthy(best.get("edited")) {
                var statement: String = try "Best valid plan found within the " + Planner.modeLabel(settings)
                statement += " search (" + Py.fixed(elapsed, 1) + " s, " + String(runCount) + " strategy runs"
                if total > runCount {
                    statement += ", " + String(total - runCount) + " not reached in time"
                }
                statement += "). A heuristic result, not a proven optimum."
                summary.put("result_statement", statement)
            }
            best.put("notes", PyList(notes.anyItems()))
            try report("done", 1.0, best)
            return best
        }
    }

    /** Re-check a plan whose placements were changed by hand. Nothing is moved. */
    public static func checkPlan(_ plan: PyDict) throws -> PyDict {
        let truckDict: PyDict = try normalizeTruck(try rawMap(plan.get("truck")))
        let problems: PyList = try truckProblems(truckDict)
        if !problems.isEmpty() {
            throw PlanError(try Py.sN(try Py.map(problems.get(0)).get("message")))
        }
        let settings: PyDict = try normalizeSettings(try rawMap(plan.get("settings")))
        let lines = PyList()
        for line in try eachOf(plan.get("lines")) {
            lines.add(try normalizeLine(try rawMap(line)))
        }
        let lineDocs: JList<PyDict> = try Py.maps(lines)
        for line in lineDocs {
            if try !plannable(line) {
                throw PlanError("This plan contains freight that cannot be planned. Optimize again.")
            }
        }
        let offered = PyList()
        for line in lineDocs {
            offered.add(try Values.toInt(or(line.get("quantity"), 0)))
        }
        let rows = PyList()
        let rowDocs = JList<PyDict>()
        // PORT: the unit numbers that are taken, in Java a `Set<Object>` of whole numbers: an `Int`
        // and a number too large for one are never the same member, as in Java.
        let used = JMap<Int, JSet<AnyHashable>>()
        var n: Int = 0
        for entry in try eachOf(plan.get("placements")) {
            n += 1
            var i: Any = 0
            let row = PyDict()
            do {
                if !(jValue(entry) is AnyJMap) {
                    throw Values.Refused("a placement must be a map")
                }
                let r: PyDict = try Py.map(entry)
                i = try Values.toInt(try reqRow(r, "line"))
                row.put("line", i)
                row.put("unit", try Values.toInt(or(r.get("unit"), 0)))
                row.put("locked", truthy(r.get("locked")))
                for k in JList<String>.of("x", "y", "z", "l", "w", "h") {
                    row.put(k, try Values.toFloat(try reqRow(r, k)))
                }
            } catch is Values.Refused {
                throw PlanError("Placement " + String(n) + " is incomplete.")
            }
            var onPlan: Bool = try Values.le(0, i)
            if onPlan {
                onPlan = try Values.lt(i, lines.size())
            }
            if !onPlan {
                throw PlanError("Placement " + String(n) + " refers to freight that is not on this plan.")
            }
            var least: Double = try Py.f(row.get("l"))
            let w: Double = try Py.f(row.get("w"))
            if w < least {
                least = w
            }
            let h: Double = try Py.f(row.get("h"))
            if h < least {
                least = h
            }
            if least <= 0.0 {
                throw PlanError("Placement " + String(n) + " has no size.")
            }
            rows.add(row)
            rowDocs.add(row)
            let lineNo: Int = try Py.i(i)
            _ = used.computeIfAbsent(lineNo) { (_: Int) -> JSet<AnyHashable> in JSet<AnyHashable>() }
        }
        // keep the unit numbers that were sent where they are usable; number the rest
        for row in rowDocs {
            let taken: JSet<AnyHashable> = used.get(try Py.i(row.get("line")))!
            let unit: Any? = row.get("unit")
            var unusable: Bool = try Values.lt(unit, 1)
            if !unusable {
                unusable = taken.contains(member(unit))
            }
            if unusable {
                row.put("unit", 0)
            } else {
                taken.add(member(unit))
            }
        }
        for row in rowDocs {
            if try Values.eq(row.get("unit"), 0) {
                let taken: JSet<AnyHashable> = used.get(try Py.i(row.get("line")))!
                var next: Int = 1
                while taken.contains(AnyHashable(next)) {
                    next += 1
                }
                row.put("unit", next)
                taken.add(AnyHashable(next))
            }
        }
        let count = JMap<Int, Int>()
        for row in rowDocs {
            let lineNo: Int = try Py.i(row.get("line"))
            count.merge(lineNo, 1) { (a: Int, b: Int) -> Int in a + b }
        }
        let unplaced = PyList()
        let old: PyList = try eachOf(plan.get("unplaced"))
        for i in 0..<offered.size() {
            let missing: Any = try Values.sub(offered.get(i), count.getOrDefault(i, 0))
            if try Values.gt(missing, 0) {
                // freight the search left behind keeps its reason; what was taken off by hand says so
                var before: PyDict? = nil
                for u in old {
                    if jValue(u) is AnyJMap {
                        let m: PyDict = try Py.map(u)
                        if try Values.isNumeric(m.get("line")) {
                            if try Values.eq(m.get("line"), i) {
                                before = m
                            }
                        }
                    }
                }
                var same: Bool = false
                if before != nil {
                    if try Values.eq(before!.get("count"), missing) {
                        if let reason = before!.get("reason") as? String {
                            same = UNPLACED_REASONS.containsKey(reason)
                        }
                    }
                }
                let reason: Any? = same ? before!.get("reason") : "manual"
                unplaced.add(Py.dict("line", i, "count", missing, "reason",
                        reason))
            }
        }
        let s: PyDict? = try rawMap(plan.get("summary"))
        let given: Any? = plan.get("unit_offsets")
        var offsets: PyList? = nil
        if let l = jValue(given) as? AnyJList {
            if l.anyCount == lines.size() {
                offsets = try Py.list(given)
            }
        }
        let notes = JList<String>()
        notes.add("Adjusted by hand.")
        let runtime: Double = try Values.toFloat(or(s == nil ? nil : s!.get("runtime_s"), 0.0))
        let loadNumber: Int = try Py.i(try Values.toInt(or(plan.get("load_number"), 1)))
        let hashValue: String = try str(or(plan.get("input_hash"), ""))
        return try buildPlan(truckDict, lines, settings, rows, unplaced, "manual",
                runtime, 0, 0, notes,
                loadNumber, true, offsets,
                hashValue, plan.get("id"), nil)
    }

    // PORT: helper. A whole number (an `Int`, or a `JBigInt` when it does not fit) as a member of a
    // set of taken unit numbers.
    private static func member(_ unit: Any?) -> AnyHashable {
        if let n = jValue(unit) as? Int {
            return AnyHashable(n)
        }
        if let big = jValue(unit) as? JBigInt {
            return AnyHashable(big)
        }
        // PORT: not reached: a unit number comes from `Values.toInt`
        return AnyHashable(jStr(unit))
    }

    private static func reqRow(_ r: PyDict, _ key: String) throws -> Any? {
        if !r.containsKey(key) {
            throw Values.Refused("no " + key)
        }
        return r.get(key)
    }

    public static func orientations(_ plan: PyDict, _ lineIndex: Int) throws -> PyList {
        let settings: PyDict = try normalizeSettings(try rawMap(plan.get("settings")))
        let lines = JList<PyDict>()
        for line in try eachOf(plan.get("lines")) {
            lines.add(try normalizeLine(try rawMap(line)))
        }
        var onPlan: Bool = 0 <= lineIndex && lineIndex < lines.size()
        if onPlan {
            onPlan = try plannable(lines.get(lineIndex))
        }
        if !onPlan {
            throw PlanError("That freight is not on this plan.")
        }
        let item: ItemType = try lineToItem(lines.get(lineIndex), settings)
        let out = PyList()
        for d in try item.orientations() {
            let p: Placement = try Placement(1, item, 1, 0.0, 0.0, 0.0, d[0], d[1], d[2])
            out.add(Py.dict("l", d[0], "w", d[1], "h", d[2], "turn", try p.turn()))
        }
        return out
    }
}
