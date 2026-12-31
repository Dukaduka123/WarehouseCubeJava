import Foundation

/** Pure helpers around the project: new records, identifiers, outdated detection, sums. */
public enum Project {

    /** A new identifier: the prefix, a dash and twelve hexadecimal digits. */
    public static func uid(_ prefix: String) -> String {
        var random = SystemRandomNumberGenerator()
        let v: UInt64 = random.next()
        var bytes: [UInt8] = []
        for i in 0..<6 {
            bytes.append(UInt8(truncatingIfNeeded: v >> UInt64(8 * i)))
        }
        return prefix + "-" + jHexText(bytes)
    }

    private static func emptyList() -> PyList {
        return PyList()
    }

    public static let FALLBACK_SETTINGS: PyDict = Docs.of(
            "mode", "balanced", "time_limit_s", nil, "objective", "max_volume", "min_support", 0.75, "require_centered_support", true,
            "enforce_access", true, "reach_limit_cm", 60, "weight_guard_ratio", 1.5, "keep_orders_together", false, "enforce_stop_order", false,
            "stack_rules", emptyList(), "planning", "single", "auto_allocate", false, "auto_truck_id", nil, "max_trucks", 20)

    /** A 48 x 40 in pallet. The tare weight and the gross limit differ per warehouse: not assumed. */
    public static let FALLBACK_PALLET_SETTINGS: PyDict = Docs.of(
            "length_cm", 121.92, "width_cm", 101.6, "deck_height_cm", 15.24, "tare_kg", nil, "max_height_cm", 182.88, "max_gross_kg", nil, "overhang_cm", 0,
            "stack_mode", "auto", "stack_clearance_cm", 5, "stack_weight_ratio", 1, "allow_unverified_stacks", false, "stack_same_destination", true,
            "min_top_coverage", 0.8, "allow_mixed_destinations", false, "keep_orders_separate", false, "separation_rules", emptyList(),
            "equipment_max_kg", nil, "equipment_lift_height_cm", nil, "strategy", "stack_pallets", "volume_goal_m3", nil)

    public static let EMPTY_LOAD: PyDict = Docs.of(
            "mode", "by_truck", "reserve", false, "plan", nil, "pending", nil, "versions", emptyList(), "events", emptyList())

    /**
     * A new, empty project. `boot` (may be null) is what the backend said at start-up:
     * its `default_settings` and `pallet_settings` are laid over the fallbacks.
     */
    public static func newProject(_ boot: PyDict?, _ units: PyDict) throws -> PyDict {
        let settings: PyDict = Docs.merge(FALLBACK_SETTINGS, try Docs.map(boot, "default_settings"))
        let palletSettings: PyDict = Docs.merge(FALLBACK_PALLET_SETTINGS, try Docs.map(boot, "pallet_settings"))
        return Docs.of(
                "format", "warehousecube-project", "version", 2, "name", "Untitled load", "units", units,
                "trucks", PyList(), "active_truck_id", nil, "lines", PyList(),
                "settings", settings,
                "plans", PyList(), "remaining", PyList(), "import_info", nil,
                "pallets", PyList(), "pallet_settings", palletSettings,
                "consolidations", PyList(),
                "load", Docs.merge(EMPTY_LOAD))
    }

    private static func or(_ v: Any?, _ otherwise: PyList) -> Any? {
        return jValue(v) != nil ? v : otherwise
    }

    /** Fill in whatever a stored project lacks, so the interface can rely on the shape. */
    public static func normalizeProject(_ p: PyDict, _ boot: PyDict?, _ units: PyDict) throws -> PyDict {
        let base: PyDict = try newProject(boot, units)
        let out: PyDict = Docs.merge(base, p)
        out.put("units", Docs.merge(try Docs.map(base, "units"), try Docs.map(p, "units")))
        out.put("trucks", or(p.get("trucks"), PyList()))
        out.put("lines", or(p.get("lines"), PyList()))
        out.put("plans", or(p.get("plans"), PyList()))
        out.put("remaining", or(p.get("remaining"), PyList()))
        out.put("settings", Docs.merge(try Docs.map(base, "settings"), try Docs.map(p, "settings")))
        var active: Any? = p.get("active_truck_id")
        if active == nil {
            let trucks: PyList = try Docs.list(p, "trucks")
            let first: PyDict? = try trucks.isEmpty() ? nil : Docs.map(trucks.get(0))
            active = first?.get("id")
        }
        out.put("active_truck_id", active)
        out.put("import_info", p.get("import_info"))
        out.put("pallets", or(p.get("pallets"), PyList()))
        out.put("consolidations", or(p.get("consolidations"), PyList()))
        out.put("pallet_settings", Docs.merge(try Docs.map(base, "pallet_settings"), try Docs.map(p, "pallet_settings")))
        out.put("load", Docs.merge(try Docs.map(base, "load"), try Docs.map(p, "load")))
        return out
    }

    private static let EMPTY_TRUCK: PyDict = Docs.of(
            "preset", nil, "verified", false, "length_cm", 0, "width_cm", 0, "height_cm", 0, "max_payload_kg", nil,
            "door_width_cm", nil, "door_height_cm", nil, "clearance_top_cm", 0, "clearance_rear_cm", 0,
            "front_support_cm", nil, "rear_support_cm", nil, "max_front_kg", nil, "max_rear_kg", nil, "axle_count", nil,
            "floor_limit_kg_m2", nil, "structures", emptyList(), "note", "")

    // PORT: Java's pattern `WS+\d+$`, taken off the end by hand: the text without the white space and
    // the number (digits of ASCII) at its end; the same text when it does not end so.
    private static func withoutTrailingNumber(_ s: String) -> String {
        let u: [UInt16] = Array(s.utf16)
        var end: Int = u.count
        while end > 0 && u[end - 1] >= 48 && u[end - 1] <= 57 {
            end -= 1
        }
        if end == u.count {
            return s
        }
        let digitsFrom: Int = end
        while end > 0 && Js.isSpace(u[end - 1]) {
            end -= 1
        }
        return end == digitsFrom ? s : String(decoding: u[0..<end], as: UTF16.self)
    }

    /** A name not used yet: "53 ft dry van", "53 ft dry van 2", … */
    public static func uniqueName(_ wanted: String?, _ taken: JList<String>) -> String {
        var base: String = Js.trim(wanted)
        if base.isEmpty {
            base = "Truck"
        }
        if !taken.contains(base) {
            return base
        }
        let stem: String = withoutTrailingNumber(base)
        var n: Int = 2
        while true {
            let name: String = stem + " " + String(n)
            if !taken.contains(name) {
                return name
            }
            n += 1
        }
    }

    /**
     * A truck of the project from a preset, a saved configuration or another truck: its own
     * identity, a name not taken yet and its own copies of the structures.
     */
    public static func truckFrom(_ template: PyDict?, _ name: String?, _ taken: JList<String>, _ presetKey: String?) throws -> PyDict {
        let t: PyDict = template ?? PyDict()
        let out: PyDict = Docs.merge(EMPTY_TRUCK, t)
        let structures = PyList()
        for s in try Docs.maps(t.get("structures")) {
            structures.add(s.copy())
        }
        out.put("structures", structures)
        out.put("preset", presetKey != nil ? presetKey : t.get("preset"))
        out.put("id", uid("t"))
        out.put("name", uniqueName(name, taken))
        return out
    }

    public static func newLine() -> PyDict {
        return newLine(nil)
    }

    /** A new freight record with its own identifier; `defaults` (may be null) are laid over the empty record. */
    public static func newLine(_ defaults: PyDict?) -> PyDict {
        let line: PyDict = Docs.of(
                "id", uid("f"), "sku", "", "name", "", "description", "", "length_cm", 0, "width_cm", 0, "height_cm", 0, "weight_kg", nil, "quantity", 1,
                "freight_type", "carton", "rotation", "any", "allowed_up", nil, "stackable", true, "max_stack", nil, "max_load_kg", nil,
                "max_stack_height_cm", nil, "fragile", false, "floor_only", false, "priority", 0, "destination", "", "delivery_stop", nil,
                "order_number", "", "category", "", "handling", "", "source_row", nil, "order_line", "", "qty_packed", 0)
        if let d = defaults {
            line.putAll(d)
        }
        return line
    }

    /**
     * Is what the screen shows as "the plan" still the plan for the current trucks, freight and
     * settings? `current` holds, per plan id, the hash the backend gives for the inputs as they
     * are now (a key with a null value: the plan's truck is gone; no key: not known yet). A plan is
     * outdated when its own hash differs. No plans: nothing to be outdated.
     */
    public static func plansOutdated(_ plans: JList<PyDict>, _ current: JMap<String, String?>) -> Bool {
        for p in plans {
            guard let id = Docs.str(p, "id"), let entry = current.get(id) else {
                continue
            }
            guard let now = entry else {
                return true
            }
            if (p.get("input_hash") as? String) != now {
                return true
            }
        }
        return false
    }

    /** Plain sums over the freight list. */
    public final class FreightTotals {
        public let records: Int
        public let units: Double
        public let volumeM3: Double
        public let knownWeightKg: Double
        public let missingWeightRecords: Int
        public let missingWeightUnits: Double

        public init(_ records: Int, _ units: Double, _ volumeM3: Double, _ knownWeightKg: Double, _ missingWeightRecords: Int,
                    _ missingWeightUnits: Double) {
            self.records = records
            self.units = units
            self.volumeM3 = volumeM3
            self.knownWeightKg = knownWeightKg
            self.missingWeightRecords = missingWeightRecords
            self.missingWeightUnits = missingWeightUnits
        }
    }

    private static func orZero(_ v: Double?) -> Double {
        guard let d = v, !d.isNaN else {
            return 0
        }
        return d
    }

    /** Plain sums over the freight list. A missing weight is counted as missing, never as zero. */
    public static func freightTotals(_ lines: JList<PyDict>) -> FreightTotals {
        var units: Double = 0
        var volume: Double = 0
        var known: Double = 0
        var missingRecords: Int = 0
        var missingUnits: Double = 0
        for l in lines {
            let quantity: Double? = Docs.num(l, "quantity")
            var q: Double = 0
            if let given = quantity, !given.isNaN, !given.isInfinite {
                q = given
            }
            units += q
            let length: Double = orZero(Docs.num(l, "length_cm"))
            let width: Double = orZero(Docs.num(l, "width_cm"))
            let height: Double = orZero(Docs.num(l, "height_cm"))
            volume += (length * width * height * q) / 1e6
            if let weight = Docs.num(l, "weight_kg") {
                known += weight * q
            } else {
                missingRecords += 1
                missingUnits += q
            }
        }
        return FreightTotals(lines.size(), units, volume, known, missingRecords, missingUnits)
    }

    /**
     * Layer by layer: the distinct heights at which units stand, lowest first. Heights closer
     * than a millimetre are one tier.
     */
    public static func tiers(_ placements: JList<PyDict>) -> JList<Double> {
        let all = JList<Double>()
        for p in placements {
            all.add(Js.round(Docs.num(p, "z", Double.nan) * 10) / 10 + 0.0)
        }
        all.sort { a, b in jCompare(a, b) }
        let seen = JList<Double>()
        for z in all {
            if seen.isEmpty() || jCompare(seen.get(seen.size() - 1), z) != 0 {
                seen.add(z)
            }
        }
        return seen
    }

    /** The unit a placement speaks about, stable across re-numbering of steps. */
    public static func unitKey(_ placement: PyDict) -> String {
        return Js.str(Docs.num(placement, "line", Double.nan)) + "#" + Js.str(Docs.num(placement, "unit", Double.nan))
    }

    public static func unitKey(_ line: Int, _ unit: Int) -> String {
        return String(line) + "#" + String(unit)
    }

    /** Loaded volume over usable volume of all plans together, or null when there is no usable volume. */
    public static func overallUtilization(_ plans: JList<PyDict>) throws -> Double? {
        var usable: Double = 0
        for p in plans {
            usable += Docs.num(try Docs.map(p, "summary"), "usable_volume_m3", Double.nan)
        }
        if !(usable > 0) {
            return nil
        }
        var loaded: Double = 0
        for p in plans {
            loaded += Docs.num(try Docs.map(p, "summary"), "loaded_volume_m3", Double.nan)
        }
        return loaded / usable
    }

    private static func rank(_ m: PyDict) -> Int {
        switch Docs.str(m, "severity", "") {
        case "danger", "error":
            return 0
        case "warning":
            return 1
        case "info":
            return 2
        default:
            return 3
        }
    }

    /** The same records, the gravest first; records of one severity keep their order. */
    public static func bySeverity(_ list: JList<PyDict>) -> JList<PyDict> {
        let out: JList<PyDict> = list.copy()
        out.sort { a, b in jCompare(rank(a), rank(b)) }
        return out
    }

    /**
     * The steps of units that are not locked although a locked unit rests on them, directly or
     * through other units. A locked unit can only stay where it is if those stay too.
     */
    public static func unlockedSupports(_ placements: JList<PyDict>) throws -> JList<Int> {
        let byStep = JMap<Int, PyDict>()
        for p in placements {
            byStep.put(Docs.integer(p, "step", 0), p)
        }
        let need = JTreeSet<Int>()
        let seen = JSet<Int>()
        for p in placements {
            if Docs.bool(p, "locked") {
                try visit(Docs.integer(p, "step", 0), byStep, need, seen)
            }
        }
        return JList<Int>(need.items())
    }

    private static func visit(_ step: Int, _ byStep: JMap<Int, PyDict>, _ need: JTreeSet<Int>, _ seen: JSet<Int>) throws {
        if !seen.add(step) {
            return
        }
        guard let p = byStep.get(step) else {
            return
        }
        for o in try Docs.list(p, "on") {
            let below: Int = try Py.i(o)
            guard let q = byStep.get(below) else {
                continue
            }
            if !Docs.bool(q, "locked") {
                need.add(below)
            }
            try visit(below, byStep, need, seen)
        }
    }
}
