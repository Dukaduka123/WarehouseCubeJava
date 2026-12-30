import Foundation

/**
 * A box-shaped structure inside the trailer that freight cannot occupy.
 *
 * Measured like freight: `x` from the front wall, `y` from the left wall,
 * `z` from the floor. A solid structure blocks the straight path from the doors like
 * freight does. An area that only has to stay clear (`solid=false`) takes no freight but
 * can be carried through.
 *
 * bears   freight may stand on top of it
 * maxLoad kg it carries; null = not limited
 * deck    its top is a floor (a raised floor, the upper deck of a step deck)
 * solid   false: an area that must stay clear
 */
public final class Obstacle: Hashable {
    public let name: String?
    public let x: Double
    public let y: Double
    public let z: Double
    public let length: Double
    public let width: Double
    public let height: Double
    public let kind: String
    public let bears: Bool
    public let maxLoad: Double?
    public let deck: Bool
    public let solid: Bool

    public init(_ name: String?, _ x: Double, _ y: Double, _ z: Double, _ length: Double, _ width: Double,
                _ height: Double, _ kind: String, _ bears: Bool, _ maxLoad: Double?, _ deck: Bool, _ solid: Bool) {
        self.name = name
        self.x = x
        self.y = y
        self.z = z
        self.length = length
        self.width = width
        self.height = height
        self.kind = kind
        self.bears = bears
        self.maxLoad = maxLoad
        self.deck = deck
        self.solid = solid
    }

    /** A solid structure of kind "obstruction" that carries nothing. */
    public convenience init(_ name: String?, _ x: Double, _ y: Double, _ z: Double, _ length: Double, _ width: Double,
                            _ height: Double) {
        self.init(name, x, y, z, length, width, height, "obstruction", false, nil, false, true)
    }

    public convenience init(_ name: String?, _ x: Double, _ y: Double, _ z: Double, _ length: Double, _ width: Double,
                            _ height: Double, _ kind: String) {
        self.init(name, x, y, z, length, width, height, kind, false, nil, false, true)
    }

    public func x2() -> Double {
        return x + length
    }

    public func y2() -> Double {
        return y + width
    }

    public func z2() -> Double {
        return z + height
    }

    public func volume() -> Double {
        return length * width * height
    }

    public func withName(_ v: String?) -> Obstacle {
        return Obstacle(v, x, y, z, length, width, height, kind, bears, maxLoad, deck, solid)
    }

    public func withX(_ v: Double) -> Obstacle {
        return Obstacle(name, v, y, z, length, width, height, kind, bears, maxLoad, deck, solid)
    }

    public func withY(_ v: Double) -> Obstacle {
        return Obstacle(name, x, v, z, length, width, height, kind, bears, maxLoad, deck, solid)
    }

    public func withZ(_ v: Double) -> Obstacle {
        return Obstacle(name, x, y, v, length, width, height, kind, bears, maxLoad, deck, solid)
    }

    public func withLength(_ v: Double) -> Obstacle {
        return Obstacle(name, x, y, z, v, width, height, kind, bears, maxLoad, deck, solid)
    }

    public func withWidth(_ v: Double) -> Obstacle {
        return Obstacle(name, x, y, z, length, v, height, kind, bears, maxLoad, deck, solid)
    }

    public func withHeight(_ v: Double) -> Obstacle {
        return Obstacle(name, x, y, z, length, width, v, kind, bears, maxLoad, deck, solid)
    }

    public func withKind(_ v: String) -> Obstacle {
        return Obstacle(name, x, y, z, length, width, height, v, bears, maxLoad, deck, solid)
    }

    public func withBears(_ v: Bool) -> Obstacle {
        return Obstacle(name, x, y, z, length, width, height, kind, v, maxLoad, deck, solid)
    }

    public func withMaxLoad(_ v: Double?) -> Obstacle {
        return Obstacle(name, x, y, z, length, width, height, kind, bears, v, deck, solid)
    }

    public func withDeck(_ v: Bool) -> Obstacle {
        return Obstacle(name, x, y, z, length, width, height, kind, bears, maxLoad, v, solid)
    }

    public func withSolid(_ v: Bool) -> Obstacle {
        return Obstacle(name, x, y, z, length, width, height, kind, bears, maxLoad, deck, v)
    }

    // The equality of a Java record: field by field (a truck compares its list of structures).
    public func equals(_ o: Obstacle?) -> Bool {
        guard let b = o else {
            return false
        }
        if !(name == b.name && jCompare(x, b.x) == 0 && jCompare(y, b.y) == 0 && jCompare(z, b.z) == 0) {
            return false
        }
        if !(jCompare(length, b.length) == 0 && jCompare(width, b.width) == 0 && jCompare(height, b.height) == 0) {
            return false
        }
        if !(kind == b.kind && bears == b.bears && obstacleSameBoxed(maxLoad, b.maxLoad)) {
            return false
        }
        return deck == b.deck && solid == b.solid
    }

    // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
    public func hashCode() -> Int {
        let nameHash = name == nil ? 0 : name!.jHashCode()
        let loadHash = maxLoad == nil ? 0 : jHashCode(maxLoad!)
        return jHash(nameHash, jHashCode(x), jHashCode(y), jHashCode(z), jHashCode(length), jHashCode(width),
                jHashCode(height), kind.jHashCode(), jHashCode(bears), loadHash, jHashCode(deck), jHashCode(solid))
    }

    public static func == (p: Obstacle, q: Obstacle) -> Bool {
        return p.equals(q)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}

// PORT: helper. Java's `Objects.equals` of two `Double` objects: both null, or the same number by
// its bits (not-a-number equals itself, 0.0 is not -0.0).
private func obstacleSameBoxed(_ a: Double?, _ b: Double?) -> Bool {
    guard let x = a else {
        return b == nil
    }
    guard let y = b else {
        return false
    }
    return x.bitPattern == y.bitPattern || (x.isNaN && y.isNaN)
}
