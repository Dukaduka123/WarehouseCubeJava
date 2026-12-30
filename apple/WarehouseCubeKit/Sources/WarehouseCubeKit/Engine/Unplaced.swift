import Foundation

/** Units of one freight line that were left behind, and why. */
public final class Unplaced: Hashable {
    public var line: Int
    public var item: ItemType
    public var count: Int
    /**
     * "space" | "payload" | "size" | "door" | "time", and from the rules: "segregation" (may not
     * share a trailer with freight that is on it), "equipment" (not allowed in this kind of
     * equipment), "zone" (its loading zone does not exist or is too small), "group" (left out so
     * that its order stays complete), "set" (would be an incomplete set).
     */
    public var reason: String

    public init(_ line: Int, _ item: ItemType, _ count: Int, _ reason: String) {
        self.line = line
        self.item = item
        self.count = count
        self.reason = reason
    }

    public func copy() -> Unplaced {
        return Unplaced(line, item, count, reason)
    }

    public func withLine(_ v: Int) -> Unplaced {
        return Unplaced(v, item, count, reason)
    }

    public func withItem(_ v: ItemType) -> Unplaced {
        return Unplaced(line, v, count, reason)
    }

    public func withCount(_ v: Int) -> Unplaced {
        return Unplaced(line, item, v, reason)
    }

    public func withReason(_ v: String) -> Unplaced {
        return Unplaced(line, item, count, v)
    }

    public func equals(_ o: Unplaced?) -> Bool {
        guard let u = o else {
            return false
        }
        return line == u.line && count == u.count && item.equals(u.item)
                && reason == u.reason
    }

    public func hashCode() -> Int {
        return jHash(line, count, reason.jHashCode())
    }

    public func toString() -> String {
        return "Unplaced(line=" + String(line) + ", count=" + String(count) + ", reason=" + reason + ")"
    }

    public static func == (x: Unplaced, y: Unplaced) -> Bool {
        return x.equals(y)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}
