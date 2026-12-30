import Foundation

/**
 * Items that only make sense together, in fixed proportion: item id and units per set.
 * Only complete sets are loaded (one table for every four chairs).
 */
public final class ProductSet: Hashable {

    /** One item of a set and how many units of it a set takes. */
    public final class Part: Hashable {
        public let itemId: String
        public let units: Int

        public init(_ itemId: String, _ units: Int) {
            self.itemId = itemId
            self.units = units
        }

        // The equality of a Java record: field by field.
        public func equals(_ o: Part?) -> Bool {
            guard let p = o else {
                return false
            }
            return itemId == p.itemId && units == p.units
        }

        // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
        public func hashCode() -> Int {
            return jHash(itemId.jHashCode(), units)
        }

        public static func == (x: Part, y: Part) -> Bool {
            return x.equals(y)
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(hashCode())
        }
    }

    public let name: String
    public let parts: JList<Part>

    public init(_ name: String, _ parts: JList<Part>?) {
        self.name = name
        self.parts = parts == nil ? JList<Part>() : JList<Part>(parts!)
    }

    /** A set from alternating item ids and units per set: `ProductSet.of("Dining", "TABLE", 1, "CHAIR", 4)`. */
    public static func of(_ name: String, _ idsAndUnits: Any?...) throws -> ProductSet {
        let parts = JList<Part>()
        var k = 0
        while k < idsAndUnits.count {
            // ((Number) x).intValue(): a float is cut toward zero, a whole number keeps its 32 bits
            let n = jValue(idsAndUnits[k + 1])
            let units: Int
            if let d = n as? Double {
                units = jInt(d)
            } else {
                units = jInt32(try Py.i(n))
            }
            parts.add(Part(try Py.s(idsAndUnits[k]), units))
            k += 2
        }
        return ProductSet(name, parts)
    }

    public func withName(_ v: String) -> ProductSet {
        return ProductSet(v, parts)
    }

    public func withParts(_ v: JList<Part>?) -> ProductSet {
        return ProductSet(name, v)
    }

    // The equality of a Java record: field by field (the options compare their lists of sets).
    public func equals(_ o: ProductSet?) -> Bool {
        guard let s = o else {
            return false
        }
        return name == s.name && parts.equals(s.parts)
    }

    // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
    public func hashCode() -> Int {
        var h = 1
        for p in parts {
            h = jInt32(31 &* h &+ p.hashCode())
        }
        return jHash(name.jHashCode(), h)
    }

    public static func == (x: ProductSet, y: ProductSet) -> Bool {
        return x.equals(y)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}
