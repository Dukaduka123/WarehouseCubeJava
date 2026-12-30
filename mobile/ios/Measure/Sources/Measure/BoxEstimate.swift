import Foundation

/**
 * A box as one look at it found it: an upright cuboid in the world (metres, Y up). Its footprint
 * is a rectangle with its centre at (`cx`, `cz`), the side `a` along the
 * direction (cos θ, sin θ) of the X–Z plane and the side `b` across it; it stands on the
 * level `supportY` and ends at `topY`.
 */
public final class BoxEstimate {
    public var cx: Double = 0
    public var cz: Double = 0
    public var theta: Double = 0
    public var a: Double = 0
    public var b: Double = 0
    public var topY: Double = 0
    public var supportY: Double = 0
    /** Points of the top face this rests on. */
    public var topPoints: Int = 0
    /** How many of its upright faces were seen in this look (0 to 2; a camera sees no more). */
    public var sidesSeen: Int = 0
    /** True when the surface it stands on was seen beside it; false when only the lower ends of its faces say where it ends. */
    public var supportSeen: Bool = false
    /** Root mean square distance of the top's points from their plane, metres. */
    public var topRms: Double = 0
    /** From the camera to the point aimed at, metres. */
    public var distance: Double = 0
    /** The direction from the box to the camera in the X–Z plane, radians. */
    public var azimuth: Double = 0
    /** Mean confidence of the top's points, 0..1; NaN when the device gives none. */
    public var meanConfidence: Double = Double.nan

    public init() {
    }

    public func height() -> Double {
        return topY - supportY
    }

    public func copy() -> BoxEstimate {
        let e = BoxEstimate()
        e.cx = cx; e.cz = cz; e.theta = theta; e.a = a; e.b = b; e.topY = topY; e.supportY = supportY
        e.topPoints = topPoints; e.sidesSeen = sidesSeen; e.supportSeen = supportSeen; e.topRms = topRms
        e.distance = distance; e.azimuth = azimuth; e.meanConfidence = meanConfidence
        return e
    }

    /**
     * The eight corners as `[x, y, z] × 8`: four of the base (0..3, around the footprint),
     * then the four above them (4..7).
     */
    public func corners() -> [Double] {
        let c: Double = cos(theta)
        let s: Double = sin(theta)
        var out = [Double](repeating: 0, count: 24)
        let sign: [[Double]] = [[-1, -1], [1, -1], [1, 1], [-1, 1]]
        for i in 0..<4 {
            let u: Double = sign[i][0] * a / 2
            let v: Double = sign[i][1] * b / 2
            let x: Double = cx + u * c - v * s
            let z: Double = cz + u * s + v * c
            out[3 * i] = x
            out[3 * i + 1] = supportY
            out[3 * i + 2] = z
            out[12 + 3 * i] = x
            out[12 + 3 * i + 1] = topY
            out[12 + 3 * i + 2] = z
        }
        return out
    }

    /** The twelve edges as pairs of corner numbers of `corners()`. */
    public static let EDGES: [[Int]] = [[0, 1], [1, 2], [2, 3], [3, 0], [4, 5], [5, 6], [6, 7], [7, 4], [0, 4], [1, 5], [2, 6], [3, 7]]

    /** The distance between two corners of `corners()`: what the size of the box is worked out from. */
    public static func cornerDistance(_ corners: [Double], _ i: Int, _ j: Int) -> Double {
        let dx: Double = corners[3 * i] - corners[3 * j]
        let dy: Double = corners[3 * i + 1] - corners[3 * j + 1]
        let dz: Double = corners[3 * i + 2] - corners[3 * j + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}
