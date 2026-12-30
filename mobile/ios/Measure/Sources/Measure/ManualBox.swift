import Foundation

/**
 * A box from corners the user set by hand in the live camera image, for when it is not found
 * automatically. Still nothing is typed: three corners of the base are points of the world the
 * AR session gives for the taps (on the surface the box stands on), and the height comes from a
 * tap on a top corner, as the point of the upright line through a base corner that the ray of
 * the tap passes closest to.
 */
public final class ManualBox {
    private init() {
    }

    public enum Refusal: CaseIterable {
        /** Two corners are (nearly) the same point. */
        case cornersTooClose
        /** The three base corners do not lie on one level. */
        case notLevel
        /** The sides through the middle corner are not at a right angle. */
        case notSquare
        /** The tap for the height is not above a corner of the base. */
        case topNotAbove
        /** The camera looks down too steeply for the height to be told. */
        case tooSteep
        /** The top corner would be below the base. */
        case noHeight

        public var text: String {
            switch self {
            case .cornersTooClose:
                return "Two corners are in the same place. Set them again"
            case .notLevel:
                return "The three corners are not on one level. Tap the corners where the box meets the floor"
            case .notSquare:
                return "The corners do not make a right angle. Tap three corners of the base, one after the other"
            case .topNotAbove:
                return "Tap the top corner straight above one of the base corners"
            case .tooSteep:
                return "Hold the phone lower and look at the top corner from the side"
            case .noHeight:
                return "The top corner is not above the base. Set the corners again"
            }
        }
    }

    public final class Result {
        public var estimate: BoxEstimate? = nil
        public var refusal: Refusal? = nil

        public init() {
        }
    }

    /** The largest angle the two base sides may be off a right angle, degrees. */
    public static let MAX_SKEW_DEG: Double = 10

    /**
     * The footprint from three corners of the base, `p1` being the corner between the other
     * two; each `[x, y, z]`. The estimate has no height yet (top and support are the level of
     * the corners).
     */
    public static func base(_ p0: [Double], _ p1: [Double], _ p2: [Double]) -> Result {
        let r = ManualBox.Result()
        let ax: Double = p0[0] - p1[0]
        let az: Double = p0[2] - p1[2]
        let bx: Double = p2[0] - p1[0]
        let bz: Double = p2[2] - p1[2]
        let la: Double = hypot(ax, az)
        let lb: Double = hypot(bx, bz)
        if la < 0.02 || lb < 0.02 {
            r.refusal = Refusal.cornersTooClose
            return r
        }
        let level: Double = (p0[1] + p1[1] + p2[1]) / 3
        let off: Double = jMax(abs(p0[1] - level), jMax(abs(p1[1] - level), abs(p2[1] - level)))
        if off > jMax(0.03, 0.04 * jMax(la, lb)) {
            r.refusal = Refusal.notLevel
            return r
        }
        let cosine: Double = (ax * bx + az * bz) / (la * lb)
        let skew: Double = jToDegrees(asin(jMax(-1, jMin(1, cosine))))
        if abs(skew) > MAX_SKEW_DEG {
            r.refusal = Refusal.notSquare
            return r
        }
        // the direction of side a: between where p0 lies and where p2 says it should lie, weighted by the lengths
        let sign: Double = ax * bz - az * bx >= 0 ? 1 : -1       // which way round the corners go
        var ux: Double = ax / la * la + sign * (bz / lb) * lb
        var uz: Double = az / la * la - sign * (bx / lb) * lb
        let ul: Double = hypot(ux, uz)
        ux /= ul
        uz /= ul
        let vx: Double = -sign * uz                             // side b, at a right angle to it
        let vz: Double = sign * ux
        let a: Double = ax * ux + az * uz
        let b: Double = bx * vx + bz * vz
        let e = BoxEstimate()
        e.theta = atan2(uz, ux)
        e.a = abs(a)
        e.b = abs(b)
        e.cx = p1[0] + (a * ux + b * vx) / 2
        e.cz = p1[2] + (a * uz + b * vz) / 2
        // BoxEstimate has its side b a quarter turn on from side a; here it may be a quarter turn back
        if sign < 0 {
            e.theta += Double.pi / 2
            let t: Double = e.a
            e.a = e.b
            e.b = t
        }
        e.supportY = level
        e.topY = level
        e.supportSeen = true
        r.estimate = e
        return r
    }

    /**
     * The height from the ray of a tap on a top corner: the estimate of `base` with its top set.
     *
     * - Parameters:
     *   - base: the footprint
     *   - origin: where the camera was
     *   - dir: the direction of the tap's ray; need not be of unit length
     */
    public static func height(_ base: BoxEstimate, _ origin: [Double], _ dir: [Double]) -> Result {
        let r = ManualBox.Result()
        let horizontal: Double = hypot(dir[0], dir[2])
        let steep: Double = jToDegrees(atan2(abs(dir[1]), horizontal))
        if steep > 65 {
            r.refusal = Refusal.tooSteep
            return r
        }
        let corners: [Double] = base.corners()
        var best: Double = Double.greatestFiniteMagnitude
        var y: Double = Double.nan
        var along: Double = 0
        for i in 0..<4 {
            let hit: [Double] = Geometry.rayToVertical(origin, dir, corners[3 * i], corners[3 * i + 2])
            if !hit[1].isNaN && hit[2] > 0 && hit[1] < best {
                best = hit[1]
                y = hit[0]
                along = hit[2] * sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2])
            }
        }
        if y.isNaN || best > jMax(0.04, 0.03 * along) {
            r.refusal = Refusal.topNotAbove
            return r
        }
        if y - base.supportY < 0.02 {
            r.refusal = Refusal.noHeight
            return r
        }
        let e: BoxEstimate = base.copy()
        e.topY = y
        r.estimate = e
        return r
    }

    public static func measurement(_ e: BoxEstimate) -> Measurement {
        return Measurement(e.a, e.b, e.height(), Measurement.Quality.manual, nil, 1)
    }
}
