import Foundation

/** Inside of a trailer, container or truck body. */
public final class Truck: Hashable {
    public var length: Double
    public var width: Double
    public var height: Double
    public var maxWeight: Double = Models.INF
    /** What kind of equipment this is (an equipment type's code), for rules that tie freight to equipment. */
    public var equipment: String = ""
    /** Door opening. Null means the opening is as wide / high as the inside. */
    public var doorWidth: Double? = nil
    public var doorHeight: Double? = nil
    /** Highest permitted floor loading in kg per square metre of floor. Null = not limited. */
    public var floorLoadLimit: Double? = nil
    /**
     * Optional support geometry for an estimate of how the payload is shared between the front
     * support (kingpin / front axle) and the rear axle group. Distances from the front wall.
     */
    public var frontSupportX: Double? = nil
    public var rearSupportX: Double? = nil
    public var maxFrontLoad: Double? = nil
    public var maxRearLoad: Double? = nil
    /** Structures inside the body: wheel wells, a refrigeration unit, raised floors, areas to keep clear. */
    public var obstacles: JList<Obstacle> = JList<Obstacle>()

    public init(_ length: Double, _ width: Double, _ height: Double) {
        self.length = length
        self.width = width
        self.height = height
    }

    public convenience init(_ length: Double, _ width: Double, _ height: Double, _ maxWeight: Double) {
        self.init(length, width, height)
        self.maxWeight = maxWeight
    }

    public convenience init(_ length: Double, _ width: Double, _ height: Double, _ maxWeight: Double, _ equipment: String,
                            _ doorWidth: Double?, _ doorHeight: Double?, _ floorLoadLimit: Double?,
                            _ frontSupportX: Double?, _ rearSupportX: Double?, _ maxFrontLoad: Double?,
                            _ maxRearLoad: Double?, _ obstacles: JList<Obstacle>?) {
        self.init(length, width, height)
        self.maxWeight = maxWeight
        self.equipment = equipment
        self.doorWidth = doorWidth
        self.doorHeight = doorHeight
        self.floorLoadLimit = floorLoadLimit
        self.frontSupportX = frontSupportX
        self.rearSupportX = rearSupportX
        self.maxFrontLoad = maxFrontLoad
        self.maxRearLoad = maxRearLoad
        self.obstacles = Truck.frozen(obstacles)
    }

    private static func frozen(_ v: JList<Obstacle>?) -> JList<Obstacle> {
        return v == nil ? JList<Obstacle>() : JList<Obstacle>(v!)
    }

    public func volume() -> Double {
        return length * width * height
    }

    /** The inside volume less what built-in structures and keep-clear areas take. */
    public func usableVolume() -> Double {
        let taken = Models.Sum()
        for o in obstacles {
            taken.add(o.volume())
        }
        let left = volume() - taken.value()
        return left > 0.0 ? left : 0.0
    }

    public func doorW() -> Double {
        return doorWidth == nil ? width : (width < doorWidth! ? width : doorWidth!)
    }

    public func doorH() -> Double {
        return doorHeight == nil ? height : (height < doorHeight! ? height : doorHeight!)
    }

    /** A copy with the same values. */
    public func copy() -> Truck {
        return Truck(length, width, height, maxWeight, equipment, doorWidth, doorHeight, floorLoadLimit,
                frontSupportX, rearSupportX, maxFrontLoad, maxRearLoad, obstacles)
    }

    public func withLength(_ v: Double) -> Truck {
        let t = copy()
        t.length = v
        return t
    }

    public func withWidth(_ v: Double) -> Truck {
        let t = copy()
        t.width = v
        return t
    }

    public func withHeight(_ v: Double) -> Truck {
        let t = copy()
        t.height = v
        return t
    }

    public func withMaxWeight(_ v: Double) -> Truck {
        let t = copy()
        t.maxWeight = v
        return t
    }

    public func withEquipment(_ v: String) -> Truck {
        let t = copy()
        t.equipment = v
        return t
    }

    public func withDoorWidth(_ v: Double?) -> Truck {
        let t = copy()
        t.doorWidth = v
        return t
    }

    public func withDoorHeight(_ v: Double?) -> Truck {
        let t = copy()
        t.doorHeight = v
        return t
    }

    public func withFloorLoadLimit(_ v: Double?) -> Truck {
        let t = copy()
        t.floorLoadLimit = v
        return t
    }

    public func withFrontSupportX(_ v: Double?) -> Truck {
        let t = copy()
        t.frontSupportX = v
        return t
    }

    public func withRearSupportX(_ v: Double?) -> Truck {
        let t = copy()
        t.rearSupportX = v
        return t
    }

    public func withMaxFrontLoad(_ v: Double?) -> Truck {
        let t = copy()
        t.maxFrontLoad = v
        return t
    }

    public func withMaxRearLoad(_ v: Double?) -> Truck {
        let t = copy()
        t.maxRearLoad = v
        return t
    }

    public func withObstacles(_ v: JList<Obstacle>?) -> Truck {
        let t = copy()
        t.obstacles = Truck.frozen(v)
        return t
    }

    public func equals(_ o: Truck?) -> Bool {
        guard let t = o else {
            return false
        }
        if !(length == t.length && width == t.width && height == t.height) {
            return false
        }
        if !(maxWeight == t.maxWeight && equipment == t.equipment) {
            return false
        }
        if !(truckSameBoxed(doorWidth, t.doorWidth) && truckSameBoxed(doorHeight, t.doorHeight)) {
            return false
        }
        if !(truckSameBoxed(floorLoadLimit, t.floorLoadLimit) && truckSameBoxed(frontSupportX, t.frontSupportX)) {
            return false
        }
        if !(truckSameBoxed(rearSupportX, t.rearSupportX) && truckSameBoxed(maxFrontLoad, t.maxFrontLoad)) {
            return false
        }
        return truckSameBoxed(maxRearLoad, t.maxRearLoad) && obstacles.equals(t.obstacles)
    }

    public func hashCode() -> Int {
        let doorWidthHash = doorWidth == nil ? 0 : jHashCode(doorWidth!)
        let doorHeightHash = doorHeight == nil ? 0 : jHashCode(doorHeight!)
        return jHash(jHashCode(length), jHashCode(width), jHashCode(height), jHashCode(maxWeight),
                equipment.jHashCode(), doorWidthHash, doorHeightHash)
    }

    public func toString() -> String {
        var s: String = "Truck(length=" + jStr(length) + ", width=" + jStr(width) + ", height=" + jStr(height)
        s += ", maxWeight=" + jStr(maxWeight)
        s += ", equipment=" + equipment + ", obstacles=" + String(obstacles.size()) + ")"
        return s
    }

    public static func == (x: Truck, y: Truck) -> Bool {
        return x.equals(y)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}

// PORT: helper. Java's `Objects.equals` of two `Double` objects: both null, or the same number by
// its bits (not-a-number equals itself, 0.0 is not -0.0).
private func truckSameBoxed(_ a: Double?, _ b: Double?) -> Bool {
    guard let x = a else {
        return b == nil
    }
    guard let y = b else {
        return false
    }
    return x.bitPattern == y.bitPattern || (x.isNaN && y.isNaN)
}
