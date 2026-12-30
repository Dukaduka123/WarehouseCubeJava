import Foundation

/**
 * One way of running a pass: item ordering plus placement preferences.
 *
 * heightCap      share of the trailer height that may be used
 * byStop         load the last delivery stop first
 * fill           "points": go corner by corner from the front wall and put in the first item
 *                that fits (fills every gap before moving on, the way a loader works);
 *                "items": go item by item and put each into the first corner it fits
 * strictPriority finish a priority level before starting the next
 * byGroup        order by order, the smallest order first
 */
public final class Variant: Hashable {
    public let ordering: String
    public let orient: String
    public let longFirst: Bool
    public let heightCap: Double
    public let byStop: Bool
    public let fill: String
    public let strictPriority: Bool
    public let byGroup: Bool

    public init(_ ordering: String, _ orient: String, _ longFirst: Bool, _ heightCap: Double, _ byStop: Bool,
                _ fill: String, _ strictPriority: Bool, _ byGroup: Bool) {
        self.ordering = ordering
        self.orient = orient
        self.longFirst = longFirst
        self.heightCap = heightCap
        self.byStop = byStop
        self.fill = fill
        self.strictPriority = strictPriority
        self.byGroup = byGroup
    }

    public convenience init() {
        self.init("largest volume first")
    }

    public convenience init(_ ordering: String) {
        self.init(ordering, "flat", true, 1.0, false, "points", false, false)
    }

    public func label() throws -> String {
        let parts = JList<String>()
        if byGroup {
            parts.add("order by order")
        }
        if byStop {
            parts.add("last stop first")
        }
        parts.add(ordering)
        if orient == "tall" {
            parts.add("standing tall")
        } else if orient == "wall" {
            parts.add("thin walls")
        }
        if !longFirst {
            parts.add("long freight in turn")
        }
        if heightCap < 1.0 {
            let percent: Int = try Py.round(heightCap * 100)
            parts.add("stacked to " + String(percent) + "% height")
        }
        if orient == "v1" {
            parts.add("as v1")
        } else if fill == "points" {
            parts.add("gap by gap")
        }
        return jJoin(", ", parts)
    }

    public func withOrdering(_ v: String) -> Variant {
        return Variant(v, orient, longFirst, heightCap, byStop, fill, strictPriority, byGroup)
    }

    public func withOrient(_ v: String) -> Variant {
        return Variant(ordering, v, longFirst, heightCap, byStop, fill, strictPriority, byGroup)
    }

    public func withLongFirst(_ v: Bool) -> Variant {
        return Variant(ordering, orient, v, heightCap, byStop, fill, strictPriority, byGroup)
    }

    public func withHeightCap(_ v: Double) -> Variant {
        return Variant(ordering, orient, longFirst, v, byStop, fill, strictPriority, byGroup)
    }

    public func withByStop(_ v: Bool) -> Variant {
        return Variant(ordering, orient, longFirst, heightCap, v, fill, strictPriority, byGroup)
    }

    public func withFill(_ v: String) -> Variant {
        return Variant(ordering, orient, longFirst, heightCap, byStop, v, strictPriority, byGroup)
    }

    public func withStrictPriority(_ v: Bool) -> Variant {
        return Variant(ordering, orient, longFirst, heightCap, byStop, fill, v, byGroup)
    }

    public func withByGroup(_ v: Bool) -> Variant {
        return Variant(ordering, orient, longFirst, heightCap, byStop, fill, strictPriority, v)
    }

    // The equality of a Java record: field by field.
    public func equals(_ o: Variant?) -> Bool {
        guard let v = o else {
            return false
        }
        if !(ordering == v.ordering && orient == v.orient && longFirst == v.longFirst) {
            return false
        }
        if !(jCompare(heightCap, v.heightCap) == 0 && byStop == v.byStop && fill == v.fill) {
            return false
        }
        return strictPriority == v.strictPriority && byGroup == v.byGroup
    }

    // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
    public func hashCode() -> Int {
        return jHash(ordering.jHashCode(), orient.jHashCode(), jHashCode(longFirst), jHashCode(heightCap),
                jHashCode(byStop), fill.jHashCode(), jHashCode(strictPriority), jHashCode(byGroup))
    }

    public static func == (x: Variant, y: Variant) -> Bool {
        return x.equals(y)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}
