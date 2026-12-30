import Foundation

/**
 * A second, separate check of a plan's coordinates.
 *
 * The engine has its own independent checker (`Verify.evaluate`), which every plan
 * goes through. This class checks the plainest facts again with code that shares nothing with
 * the engine, so that a fault in the engine's geometry cannot pass unnoticed:
 *
 * - every unit is inside the loadable space,
 * - no two units occupy the same space,
 * - no unit reaches into a built-in structure,
 * - every unit has the size of its freight line in an orientation the line allows,
 * - floor-only freight stands on the floor,
 * - no unit is assigned twice, and loaded + not loaded equals what was offered,
 * - the known weights do not pass the payload limit.
 *
 * Tolerance: 0.001 cm. Findings use codes that start with `app_`.
 */
public enum Checks {

    public static let TOL: Double = 1e-3

    /** A size (length, width, height) a unit may have. Sizes that are equal as numbers are the same size. */
    public final class Size: Hashable {
        public let l: Double
        public let w: Double
        public let h: Double

        public init(_ l: Double, _ w: Double, _ h: Double) {
            self.l = l + 0.0       // one zero, whatever its sign
            self.w = w + 0.0
            self.h = h + 0.0
        }

        // The equality of a Java record: field by field (it is a member of a set).
        public func equals(_ o: Size?) -> Bool {
            guard let s = o else {
                return false
            }
            return jCompare(l, s.l) == 0 && jCompare(w, s.w) == 0 && jCompare(h, s.h) == 0
        }

        // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
        public func hashCode() -> Int {
            return jHash(jHashCode(l), jHashCode(w), jHashCode(h))
        }

        public static func == (x: Size, y: Size) -> Bool {
            return x.equals(y)
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(hashCode())
        }
    }

    /** Two boxes that share volume, by their positions in the list; `first` is the smaller. */
    public final class Pair {
        public let first: Int
        public let second: Int

        public init(_ first: Int, _ second: Int) {
            self.first = first
            self.second = second
        }
    }

    // PORT: the key of the set of units already seen: in Java a list of the line and the unit
    // (`List<Object>`), equal when both are equal. Nothing else of a list is used.
    private final class UnitKey: Hashable {
        let line: Int
        let unit: Any?

        init(_ line: Int, _ unit: Any?) {
            self.line = line
            self.unit = jValue(unit)
        }

        static func == (x: UnitKey, y: UnitKey) -> Bool {
            return x.line == y.line && jEquals(x.unit, y.unit)
        }

        func hash(into hasher: inout Hasher) {
            hasher.combine(line)
            if let d = unit as? Double {
                hasher.combine(jHashCode(d))
            } else if let s = unit as? String {
                hasher.combine(s)
            }
        }
    }

    private static func or(_ a: Any?, _ b: Any?) -> Any? {
        return Py.truthy(a) ? a : b
    }

    static func name(_ line: PyDict, _ row: PyDict) throws -> String {
        let called: String = try Values.str(or(or(line.get("name"), line.get("sku")), line.get("id")))
        let code: String = try Values.str(or(line.get("sku"), line.get("id")))
        let unit: String = try Values.str(row.get("unit"))
        return called + " (" + code + " #" + unit + ")"
    }

    /** The sizes a unit of this freight line may have on the truck, by its rotation rule. */
    public static func allowedSizes(_ line: PyDict) throws -> JSet<Size> {
        let l: Double = try Values.dbl(line.get("length_cm"))
        let w: Double = try Values.dbl(line.get("width_cm"))
        let h: Double = try Values.dbl(line.get("height_cm"))
        var sizes = JSet<Size>()
        if (line.get("rotation") as? String) == "fixed" {
            sizes.add(Size(l, w, h))
            return sizes
        }
        if (line.get("rotation") as? String) == "upright" {
            sizes.add(Size(l, w, h))
            sizes.add(Size(w, l, h))
            return sizes
        }
        sizes.add(Size(l, w, h))
        sizes.add(Size(l, h, w))
        sizes.add(Size(w, l, h))
        sizes.add(Size(w, h, l))
        sizes.add(Size(h, l, w))
        sizes.add(Size(h, w, l))
        if Py.truthy(line.get("allowed_up")) {
            let up = JList<Double>()
            for a in try axes(line.get("allowed_up")) {
                if (a as? String) == "length" {
                    up.add(l)
                } else if (a as? String) == "width" {
                    up.add(w)
                } else if (a as? String) == "height" {
                    up.add(h)
                } else {
                    throw NoSuchElementException(try Values.repr(a))
                }
            }
            let kept = JSet<Size>()
            for s in sizes {
                for u in up {
                    if abs(s.h - u) <= TOL {
                        kept.add(s)
                        break
                    }
                }
            }
            sizes = kept
        }
        return sizes
    }

    private static func axes(_ allowedUp: Any?) throws -> PyList {
        let x = jValue(allowedUp)
        if let l = x as? AnyJList {
            return PyList(l.anyItems())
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
        throw Values.Refused("the allowed sides are not a list: " + (try Values.repr(x)))
    }

    /**
     * Pairs of boxes (x1, y1, z1, x2, y2, z2) that share volume. A sweep along x, so that
     * ten thousand boxes do not need fifty million comparisons.
     */
    public static func overlaps(_ boxes: JList<JList<Double>>) -> JList<Pair> {
        let order = JList<Int>()
        for i in 0..<boxes.size() {
            order.add(i)
        }
        order.sort { (p: Int, q: Int) -> Int in
            let a: Double = boxes.get(p)[0]
            let b: Double = boxes.get(q)[0]
            return a < b ? -1 : (a > b ? 1 : 0)
        }
        var active = JList<Int>()
        let found = JList<Pair>()
        for i in order {
            let a: JList<Double> = boxes.get(i)
            let still = JList<Int>()
            for j in active {
                if boxes.get(j)[3] > a[0] + TOL {
                    still.add(j)
                }
            }
            active = still
            for j in active {
                let b: JList<Double> = boxes.get(j)
                let acrossY: Bool = a[1] < b[4] - TOL && a[4] > b[1] + TOL
                let acrossZ: Bool = a[2] < b[5] - TOL && a[5] > b[2] + TOL
                let acrossX: Bool = a[0] < b[3] - TOL && a[3] > b[0] + TOL
                if acrossY && acrossZ && acrossX {
                    found.add(Pair(Swift.min(i, j), Swift.max(i, j)))
                    if found.size() >= 1000 {
                        return found
                    }
                }
            }
            active.add(i)
        }
        return found
    }

    private static func finding(_ step: Any?, _ code: String, _ message: String) -> PyDict {
        return Py.dict("step", step, "code", code, "message", message)
    }

    private static func lineOf(_ row: PyDict) throws -> Int {
        return try Values.clampInt(try Values.toInt(row.get("line")))
    }

    private static func structureLabel(_ s: PyDict) throws -> String {
        if Py.truthy(s.get("name")) {
            return try Values.str(s.get("name"))
        }
        return try Py.s(s.get("kind")).jReplace("_", " ")
    }

    /**
     * Violations found in `rows` (placements in loading order). `truck` is the loadable
     * space (after clearances); `truckDict` is the truck as the user entered it.
     */
    public static func inspect(_ truckDict: PyDict, _ truck: Truck, _ lines: PyList, _ rows: PyList,
                               _ unplaced: PyList) throws -> PyList {
        let out = PyList()
        let L: Double = truck.length
        let W: Double = truck.width
        let H: Double = truck.height
        // PORT: null stays nil here, as in Java, where it is only an error once a row is looked at.
        let structures: JList<PyDict>? = try Py.mapsN(truckDict.get("structures"))
        let boxes = JList<JList<Double>>()
        let seen = JSet<UnitKey>()
        let count = JMap<Int, Int>()
        var weight: Double = 0.0
        var step: Int = 0
        let rowDocs: JList<PyDict> = try Py.maps(rows)
        for r in rowDocs {
            step += 1
            let li: Int = try lineOf(r)
            let line: PyDict = try Py.map(lines.getChecked(li))
            let name: String = try Checks.name(line, r)
            let x: Double = try Values.dbl(r.get("x"))
            let y: Double = try Values.dbl(r.get("y"))
            let z: Double = try Values.dbl(r.get("z"))
            let l: Double = try Values.dbl(r.get("l"))
            let w: Double = try Values.dbl(r.get("w"))
            let h: Double = try Values.dbl(r.get("h"))
            boxes.add(JList<Double>.of(x, y, z, x + l, y + w, z + h))
            let below: Bool = x < -TOL || y < -TOL || z < -TOL
            let beyond: Bool = x + l > L + TOL || y + w > W + TOL || z + h > H + TOL
            if below || beyond {
                let `where` = JList<String>()
                if x + l > L + TOL {
                    let inside: Double = try Values.dbl(truckDict.get("length_cm"))
                    if x + l <= inside + TOL {
                        `where`.add("into the rear clearance")
                    }
                }
                if z + h > H + TOL {
                    let inside: Double = try Values.dbl(truckDict.get("height_cm"))
                    if z + h <= inside + TOL {
                        `where`.add("into the top clearance")
                    }
                }
                let reaches: String = !`where`.isEmpty() ? jJoin(" and ", `where`) : "outside the trailer"
                out.add(finding(step, "app_bounds", name + " reaches " + reaches + "."))
            }
            var sized = false
            for s in try allowedSizes(line) {
                if abs(l - s.l) <= TOL && abs(w - s.w) <= TOL && abs(h - s.h) <= TOL {
                    sized = true
                    break
                }
            }
            if !sized {
                out.add(finding(step, "app_orientation",
                        name + " does not have the size of its freight line in an allowed orientation."))
            }
            if Py.truthy(line.get("floor_only")) && z > TOL {
                var onDeck = false
                for s in structures! {
                    if Py.truthy(s.get("is_floor")) {
                        let base: Double = try Values.dbl(s.get("z_cm"))
                        let deck: Double = base + (try Values.dbl(s.get("height_cm")))
                        if abs(deck - z) <= TOL {
                            onDeck = true
                            break
                        }
                    }
                }
                if !onDeck {
                    out.add(finding(step, "app_floor_only", name + " must stand on the trailer floor."))
                }
            }
            let unit: Any? = r.get("unit")
            var unitKey: Any? = unit
            if try Values.isNumeric(unit) {
                let d: Double = try Values.dbl(unit)
                unitKey = d + 0.0
            }
            let key = UnitKey(li, unitKey)
            if seen.contains(key) {
                out.add(finding(step, "app_duplicate", name + " is assigned more than once."))
            }
            seen.add(key)
            count.merge(li, 1) { (a: Int, b: Int) -> Int in a + b }
            if line.get("weight_kg") != nil {
                weight += try Values.dbl(line.get("weight_kg"))
            }
            for s in structures! {
                let sx: Double = try Values.dbl(s.get("x_cm"))
                let sy: Double = try Values.dbl(s.get("y_cm"))
                let sz: Double = try Values.dbl(s.get("z_cm"))
                // one side after the other, as the Java reads them: a measurement is only read when the ones before it are met
                var into: Bool = false
                let sl: Double = try Values.dbl(s.get("length_cm"))
                if x < sx + sl - TOL && x + l > sx + TOL {
                    let sw: Double = try Values.dbl(s.get("width_cm"))
                    if y < sy + sw - TOL && y + w > sy + TOL {
                        let sh: Double = try Values.dbl(s.get("height_cm"))
                        if z < sz + sh - TOL && z + h > sz + TOL {
                            into = true
                        }
                    }
                }
                if into {
                    let label: String = try structureLabel(s)
                    out.add(finding(step, "app_obstacle", name + " reaches into " + label + "."))
                }
            }
        }
        for p in overlaps(boxes) {
            let rj: PyDict = try Py.map(rows.get(p.second))
            let ri: PyDict = try Py.map(rows.get(p.first))
            let upper: String = try Checks.name(try Py.map(lines.get(try lineOf(rj))), rj)
            let lower: String = try Checks.name(try Py.map(lines.get(try lineOf(ri))), ri)
            out.add(finding(p.second + 1, "app_overlap", upper + " overlaps " + lower + "."))
        }
        let left = JMap<Int, Any>()
        let unplacedDocs: JList<PyDict> = try Py.maps(unplaced)
        for u in unplacedDocs {
            let li: Int = try lineOf(u)
            let before: Any = left.getOrDefault(li, 0)
            let more: Any = try Values.toInt(u.get("count"))
            left.put(li, try Values.add(before, more))
        }
        for i in 0..<lines.size() {
            let line: PyDict = try Py.map(lines.get(i))
            let q: Any? = line.get("quantity")
            var offered: Any = 0
            if try Values.isNumeric(q) {
                let given: Any? = Py.truthy(q) ? q : 0
                offered = try Values.toInt(given)
            }
            let loaded: Int = count.getOrDefault(i, 0)
            let notLoaded: Any = left.getOrDefault(i, 0)
            let have: Any = try Values.add(loaded, notLoaded)
            let label: String = try Values.str(or(line.get("sku"), line.get("id")))
            if try Values.gt(loaded, offered) {
                let text: String = label + ": " + String(loaded) + " units are on the plan, but only "
                out.add(finding(nil, "app_count", text + jStr(offered) + " were offered."))
            } else if try !Values.eq(have, offered) && (loaded != 0 || Py.truthy(notLoaded) || Py.truthy(offered)) {
                var measured = true
                for k in ["length_cm", "width_cm", "height_cm"] {
                    let v: Any? = line.get(k)
                    if !Py.truthy(v) {
                        measured = false
                        break
                    }
                    if try !Values.gt(v, 0) {
                        measured = false
                        break
                    }
                }
                if measured {
                    var text: String = label + ": " + jStr(offered) + " units were offered, but "
                    text = text + String(loaded) + " loaded + " + jStr(notLoaded) + " not loaded = "
                    out.add(finding(nil, "app_count", text + jStr(have) + "."))
                }
            }
        }
        let limit: Any? = truckDict.get("max_payload_kg")
        if Py.truthy(limit) {
            let most: Double = try Values.dbl(limit)
            if weight > most + 1e-6 {
                let known: String = "The known weight on the plan (" + Py.grouped(weight, 1)
                let passes: String = " kg) passes the payload limit (" + (try Checks.limit(limit)) + " kg)."
                out.add(finding(nil, "app_payload", known + passes))
            }
        }
        return out
    }

    private static func limit(_ limit: Any?) throws -> String {
        return Py.grouped(try Values.dbl(limit), 1)
    }
}
