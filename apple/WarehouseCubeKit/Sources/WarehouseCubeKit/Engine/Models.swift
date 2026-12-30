import Foundation

/**
 * Data model of the WarehouseCube packing engine: the constants shared by its classes.
 *
 * Units are fixed inside the engine: centimetres and kilograms. Callers convert at the edge
 * (the application interface does this for imperial units).
 *
 * Coordinates:
 * - x = distance from the front wall (cab end) toward the doors
 * - y = distance from the left wall (left when standing at the doors, looking in)
 * - z = height above the floor
 */
public enum Models {

    public static let EPS: Double = 1e-6
    public static let INF: Double = Double.infinity

    public static let ROTATIONS: JList<String> = JList<String>.of("any", "upright", "fixed")
    /**
     * Where a unit may stand: anywhere; on the trailer floor only; or only on other freight
     * ("upper layer only": it is never set on the floor).
     */
    public static let PLACEMENTS: JList<String> = JList<String>.of("any", "floor", "top")
    public static let AXES: JList<String> = JList<String>.of("length", "width", "height")
    /** In rules: every category. */
    public static let ANY: String = "*"
    public static let FREIGHT_TYPES: JList<String> =
            JList<String>.of("carton", "pallet", "crate", "long", "appliance", "furniture", "irregular")
    public static let MODES: JList<String> = JList<String>.of(
            "max_volume",
            "max_items",
            "max_priority",
            "min_length",
            "weight_balance",
            "delivery_stop",
            "max_orders",
            "fast_loading",
            "balanced")
    public static let MODE_LABELS: JMap<String, String> = {
        let m = JMap<String, String>()
        m.put("max_volume", "Maximum volume utilization")
        m.put("max_items", "Maximum number of items loaded")
        m.put("max_priority", "Maximum freight priority")
        m.put("min_length", "Minimum occupied trailer length")
        m.put("weight_balance", "Balanced weight distribution")
        m.put("delivery_stop", "Delivery stop optimization")
        m.put("max_orders", "Maximum complete orders")
        m.put("fast_loading", "Fastest estimated loading")
        m.put("balanced", "Balanced overall optimization")
        return m
    }()

    public static let OBSTACLE_KINDS: JList<String> = JList<String>.of(
            "wheel_well", "refrigeration_unit", "beam", "shelf", "raised_floor", "obstruction", "keep_clear")

    /** The quoted form of a text in messages: single quotes unless the text itself has one (and no double quote). */
    static func quoted(_ s: String?) -> String {
        guard let s = s else {
            return "None"
        }
        // 39 is ', 34 is "
        let q: UInt16 = s.jIndexOf(UInt16(39)) >= 0 && s.jIndexOf(UInt16(34)) < 0 ? UInt16(34) : UInt16(39)
        let b = StringBuilder().append(q)
        for c in jCodePoints(s) {
            if c == Int(q) || c == 92 {                      // '\\'
                b.append("\\").appendCodePoint(c)
            } else if c == 10 {                              // '\n'
                b.append("\\n")
            } else if c == 13 {                              // '\r'
                b.append("\\r")
            } else if c == 9 {                               // '\t'
                b.append("\\t")
            } else if c < 0x20 || c == 0x7f {
                b.append("\\x" + jHex(c, 2))
            } else {
                b.appendCodePoint(c)
            }
        }
        return b.append(q).toString()
    }

    /** A sequence of texts the way messages list them: `('a', 'b')`; one element keeps a trailing comma. */
    static func quotedTuple(_ values: JList<String>) -> String {
        let b = StringBuilder("(")
        for i in 0..<values.size() {
            if i > 0 {
                b.append(", ")
            }
            b.append(quoted(values.get(i)))
        }
        if values.size() == 1 {
            b.append(",")
        }
        return b.append(")").toString()
    }

    /** Order of texts by code point (the order texts sort in everywhere in the engine). */
    static func compareText(_ a: String, _ b: String) -> Int {
        // PORT: the Java walks both texts in UTF-16 units, a code point at a time, and at the end
        // compares what is left of each in units. Here both are walked as lists of code points; what
        // is left is counted in code points, which has the same sign (at least one of the two is 0).
        let ua = jCodePoints(a)
        let ub = jCodePoints(b)
        var i = 0
        var j = 0
        while i < ua.count && j < ub.count {
            let ca = ua[i]
            let cb = ub[j]
            if ca != cb {
                return ca < cb ? -1 : 1
            }
            i += 1
            j += 1
        }
        return jCompare(ua.count - i, ub.count - j)
    }

    /**
     * A total of floats. Every total in the engine is formed this way: the rounding error of each
     * addition is carried along and added back at the end, so a long total does not drift.
     */
    public final class Sum {
        private var total: Double = 0.0
        private var carry: Double = 0.0
        private var started: Bool = false

        public init() {
        }

        public func add(_ x: Double) {
            if !started {
                total = 0.0 + x
                started = true
                return
            }
            let t = total + x
            if abs(total) >= abs(x) {
                carry += (total - t) + x
            } else {
                carry += (x - t) + total
            }
            total = t
        }

        public func value() -> Double {
            // the carry must not turn an infinite or overflowed total into "not a number"
            if carry != 0.0 && !carry.isInfinite && !carry.isNaN {
                return total + carry
            }
            return total
        }
    }

    /** Order of two numbers where 0.0 and -0.0 are the same. */
    static func cmp(_ a: Double, _ b: Double) -> Int {
        return a < b ? -1 : a > b ? 1 : 0
    }
}

// PORT: helper. Java's `List.equals` and `List.hashCode`, as the language's own equality: a list
// of things that can be compared is itself comparable (element by element), and a list of things
// that can be keys is itself a key. The engine needs this where a list is a key of a map or a
// member of a set (`PackResult.signature()` is a `List<List<Double>>` that the optimizer keeps in
// maps and sets) and where lists of lists are searched with `contains`. It belongs in
// `Util/Collections.swift`; it must be declared only once in the module.
extension JList: Equatable where T: Equatable {
    public static func == (x: JList<T>, y: JList<T>) -> Bool {
        return x.a == y.a
    }
}

extension JList: Hashable where T: Hashable {
    public func hash(into hasher: inout Hasher) {
        hasher.combine(a)
    }
}
