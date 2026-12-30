import Foundation

/** One unit of freight at its place in the trailer, as one step of the loading order. */
public final class Placement: Hashable {
    // PORT: in Java an empty array cannot change, so every placement can share this one. A
    // `JList` can grow: never add to `on`, give the placement a new list (as the Java does).
    private static let NONE: JList<Int> = JList<Int>()

    public var step: Int
    public var item: ItemType
    /** Which copy of this item type (1..quantity). */
    public var unit: Int
    public var x: Double
    public var y: Double
    public var z: Double
    /** Size along truck length. */
    public var l: Double
    /** Size across truck width. */
    public var w: Double
    /** Height. */
    public var h: Double
    /** Index of `item` in the list given to the engine. */
    public var line: Int = 0
    /** Share of the base resting on the floor or on freight. */
    public var support: Double = 1.0
    /** Steps of the placements it rests on (empty = on the floor). */
    public var on: JList<Int> = Placement.NONE
    /** "clear" | "blocked" | "unchecked": straight path from the doors. */
    public var access: String = "unchecked"
    /** How far the loader reaches over product to set it down (cm). */
    public var reach: Double = 0.0
    /** Estimated weight resting on top of it (kg). */
    public var loadAbove: Double = 0.0
    /** Assessment flags, e.g. "tip_risk", "reach_exceeded". */
    public var flags: JList<String> = JList<String>()

    public init(_ step: Int, _ item: ItemType, _ unit: Int, _ x: Double, _ y: Double, _ z: Double, _ l: Double,
                _ w: Double, _ h: Double) {
        self.step = step
        self.item = item
        self.unit = unit
        self.x = x
        self.y = y
        self.z = z
        self.l = l
        self.w = w
        self.h = h
    }

    public convenience init(_ step: Int, _ item: ItemType, _ unit: Int, _ x: Double, _ y: Double, _ z: Double,
                            _ l: Double, _ w: Double, _ h: Double, _ line: Int) {
        self.init(step, item, unit, x, y, z, l, w, h)
        self.line = line
    }

    /** Every field, in declaration order. */
    public init(_ step: Int, _ item: ItemType, _ unit: Int, _ x: Double, _ y: Double, _ z: Double, _ l: Double,
                _ w: Double, _ h: Double, _ line: Int, _ support: Double, _ on: JList<Int>, _ access: String,
                _ reach: Double, _ loadAbove: Double, _ flags: JList<String>) {
        self.step = step
        self.item = item
        self.unit = unit
        self.x = x
        self.y = y
        self.z = z
        self.l = l
        self.w = w
        self.h = h
        self.line = line
        self.support = support
        self.on = on
        self.access = access
        self.reach = reach
        self.loadAbove = loadAbove
        self.flags = flags
    }

    public func x2() -> Double {
        return x + l
    }

    public func y2() -> Double {
        return y + w
    }

    public func z2() -> Double {
        return z + h
    }

    public func rotated() -> Bool {
        return !(l == item.length && w == item.width && h == item.height)
    }

    /**
     * How the item is turned relative to the way its size was entered.
     *
     * - "none" as entered
     * - "spun" turned a quarter turn on the floor
     * - "side" laid on its side (entered width is now vertical)
     * - "end" stood on its end (entered length is now vertical)
     */
    public func turn() -> String {
        let it = item
        if l == it.length && w == it.width && h == it.height {
            return "none"
        }
        if abs(h - it.height) < Models.EPS {
            return "spun"
        }
        if abs(h - it.length) < Models.EPS && abs(it.length - it.width) > Models.EPS {
            return "end"
        }
        return "side"
    }

    /** A copy with the same values (the item is shared). */
    public func copy() -> Placement {
        return Placement(step, item, unit, x, y, z, l, w, h, line, support, on, access, reach, loadAbove, flags)
    }

    public func withStep(_ v: Int) -> Placement {
        let p = copy()
        p.step = v
        return p
    }

    public func withItem(_ v: ItemType) -> Placement {
        let p = copy()
        p.item = v
        return p
    }

    public func withUnit(_ v: Int) -> Placement {
        let p = copy()
        p.unit = v
        return p
    }

    public func withX(_ v: Double) -> Placement {
        let p = copy()
        p.x = v
        return p
    }

    public func withY(_ v: Double) -> Placement {
        let p = copy()
        p.y = v
        return p
    }

    public func withZ(_ v: Double) -> Placement {
        let p = copy()
        p.z = v
        return p
    }

    public func withL(_ v: Double) -> Placement {
        let p = copy()
        p.l = v
        return p
    }

    public func withW(_ v: Double) -> Placement {
        let p = copy()
        p.w = v
        return p
    }

    public func withH(_ v: Double) -> Placement {
        let p = copy()
        p.h = v
        return p
    }

    public func withLine(_ v: Int) -> Placement {
        let p = copy()
        p.line = v
        return p
    }

    public func withSupport(_ v: Double) -> Placement {
        let p = copy()
        p.support = v
        return p
    }

    public func withOn(_ v: JList<Int>) -> Placement {
        let p = copy()
        p.on = v
        return p
    }

    public func withAccess(_ v: String) -> Placement {
        let p = copy()
        p.access = v
        return p
    }

    public func withReach(_ v: Double) -> Placement {
        let p = copy()
        p.reach = v
        return p
    }

    public func withLoadAbove(_ v: Double) -> Placement {
        let p = copy()
        p.loadAbove = v
        return p
    }

    public func withFlags(_ v: JList<String>) -> Placement {
        let p = copy()
        p.flags = v
        return p
    }

    public func equals(_ o: Placement?) -> Bool {
        guard let p = o else {
            return false
        }
        if !(step == p.step && item.equals(p.item) && unit == p.unit) {
            return false
        }
        if !(x == p.x && y == p.y && z == p.z) {
            return false
        }
        if !(l == p.l && w == p.w && h == p.h) {
            return false
        }
        if !(line == p.line && support == p.support && on.equals(p.on)) {
            return false
        }
        if !(access == p.access && reach == p.reach && loadAbove == p.loadAbove) {
            return false
        }
        return flags.equals(p.flags)
    }

    public func hashCode() -> Int {
        return jHash(step, unit, jHashCode(x), jHashCode(y), jHashCode(z), jHashCode(l), jHashCode(w), jHashCode(h), line)
    }

    public func toString() -> String {
        // PORT: the Java writes "null" for a placement without an item; here a placement always has one.
        var s: String = "Placement(step=" + String(step) + ", item=" + item.itemId + ", unit=" + String(unit)
        s += ", x=" + jStr(x) + ", y=" + jStr(y) + ", z=" + jStr(z)
        s += ", l=" + jStr(l) + ", w=" + jStr(w) + ", h=" + jStr(h) + ")"
        return s
    }

    public static func == (a: Placement, b: Placement) -> Bool {
        return a.equals(b)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}
