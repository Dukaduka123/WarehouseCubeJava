import Foundation

/**
 * One coordinate system, shared with the packing engine.
 *
 *     engine x : distance from the front wall (cab end) toward the doors
 *     engine y : distance from the left wall (left when standing at the doors, looking in)
 *     engine z : height above the floor
 *
 * The 3D scene is y-up, so the whole trailer lives inside one group that is rotated a
 * quarter turn about the x axis (see `ENGINE_ROTATION`). Inside that group every object
 * is positioned with the engine's own numbers; nothing is re-derived for display.
 * Scene units are metres: the group is also scaled by `CM` (0.01).
 *
 * Views are named `iso, top, left, right, rear, front`.
 */
public enum Coords {

    public static let CM: Double = 0.01
    /** Rotation (radians, about x) that takes the engine's z-up frame to the scene's y-up frame. */
    public static let ENGINE_ROTATION: JList<Double> = JList<Double>.of(-Double.pi / 2, 0, 0)

    /** A box in engine centimetres. */
    public final class Box {
        public let x: Double
        public let y: Double
        public let z: Double
        public let l: Double
        public let w: Double
        public let h: Double

        public init(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) {
            self.x = x
            self.y = y
            self.z = z
            self.l = l
            self.w = w
            self.h = h
        }
    }

    /** Where the camera stands and the point it looks at, in world metres. */
    public final class Camera {
        public let position: JList<Double>
        public let target: JList<Double>

        public init(_ position: JList<Double>, _ target: JList<Double>) {
            self.position = position
            self.target = target
        }
    }

    /** A point in engine centimetres as world metres: (x, y, z) -> (x, z, -y). */
    public static func engineToWorld(_ x: Double, _ y: Double, _ z: Double) -> JList<Double> {
        return JList<Double>.of(x * CM, z * CM, zero(-y * CM))
    }

    /** The inverse: world metres back to engine centimetres. */
    public static func worldToEngine(_ wx: Double, _ wy: Double, _ wz: Double) -> JList<Double> {
        return JList<Double>.of(wx / CM, zero(-wz / CM), wy / CM)
    }

    /** A negative zero or a non-number becomes a plain zero. */
    private static func zero(_ v: Double) -> Double {
        return v == 0 || v.isNaN ? 0.0 : v
    }

    /** Centre of a box, in engine centimetres (where a cube of size l × w × h sits). */
    public static func boxCenter(_ b: Box) -> JList<Double> {
        return JList<Double>.of(b.x + b.l / 2, b.y + b.w / 2, b.z + b.h / 2)
    }

    private static func sub(_ a: JList<Double>, _ b: JList<Double>) -> JList<Double> {
        return JList<Double>.of(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    }

    private static func dot(_ a: JList<Double>, _ b: JList<Double>) -> Double {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    }

    private static func cross(_ a: JList<Double>, _ b: JList<Double>) -> JList<Double> {
        let x: Double = a[1] * b[2] - a[2] * b[1]
        let y: Double = a[2] * b[0] - a[0] * b[2]
        let z: Double = a[0] * b[1] - a[1] * b[0]
        return JList<Double>.of(x, y, z)
    }

    private static func unit(_ a: JList<Double>) -> JList<Double> {
        let square: Double = a[0] * a[0] + a[1] * a[1] + a[2] * a[2]
        var n: Double = square.squareRoot()
        if n == 0 || n.isNaN {
            n = 1
        }
        return JList<Double>.of(a[0] / n, a[1] / n, a[2] / n)
    }

    /** Direction from the trailer toward the camera for each named view (world axes). */
    public static let VIEW_DIRECTIONS: JMap<String, JList<Double>> = {
        let m = JMap<String, JList<Double>>()
        // outside the left wall, near the doors, looking in and down
        m.put("iso", unit(JList<Double>.of(0.72, 0.5, 0.9)))
        m.put("top", JList<Double>.of(0, 1, 0))
        m.put("left", JList<Double>.of(0, 0, 1))       // world +z is outside the left wall
        m.put("right", JList<Double>.of(0, 0, -1))
        m.put("rear", unit(JList<Double>.of(1, 0.16, 0)))
        m.put("front", unit(JList<Double>.of(-1, 0.16, 0)))
        return m
    }()

    public static func cameraFor(_ view: String, _ length: Double, _ width: Double, _ height: Double) throws -> Camera {
        return try cameraFor(view, length, width, height, 1.6, 32)
    }

    /**
     * Where the camera stands for a named view, in world metres, and the point it looks at.
     * The distance is chosen so the whole trailer fits the viewport with a margin, for any
     * trailer size and any window shape. "left" looks at the left wall from outside, "rear"
     * looks in through the doors, "front" looks back from the cab end.
     */
    public static func cameraFor(_ view: String, _ length: Double, _ width: Double, _ height: Double, _ aspect: Double,
                                 _ fovDeg: Double) throws -> Camera {
        let L: Double = length * CM
        let W: Double = width * CM
        let H: Double = height * CM
        let target: JList<Double> = JList<Double>.of(L / 2, H / 2, -W / 2)
        let dir: JList<Double> = try jNeed(VIEW_DIRECTIONS.get(view))
        // the camera's own axes: straight down has no natural "up", so the doors go to the right
        let forward: JList<Double> = JList<Double>.of(-dir[0], -dir[1], -dir[2])
        let right: JList<Double> = view == "top" ? JList<Double>.of(1, 0, 0) : unit(cross(forward, JList<Double>.of(0, 1, 0)))
        let up: JList<Double> = cross(right, forward)
        var hx: Double = 0
        var hy: Double = 0
        var hd: Double = 0
        for x in JList<Double>.of(0, L) {
            for y in JList<Double>.of(0, H) {
                for z in JList<Double>.of(0, -W) {
                    let p: JList<Double> = sub(JList<Double>.of(x, y, z), target)
                    hx = jMax(hx, abs(dot(p, right)))
                    hy = jMax(hy, abs(dot(p, up)))
                    hd = jMax(hd, dot(p, dir))
                }
            }
        }
        let tanV: Double = tan((fovDeg * Double.pi) / 360)
        let tanH: Double = tanV * jMax(aspect, 0.2)
        let distance: Double = (jMax(hy / tanV, hx / tanH) + hd) * 1.12
        // a hair off the vertical for the top view, so the orbit controls keep a defined heading
        let nudge: Double = view == "top" ? 0.0005 * distance : 0
        let px: Double = target[0] + dir[0] * distance
        let py: Double = target[1] + dir[1] * distance
        let pz: Double = target[2] + dir[2] * distance + nudge
        return Camera(JList<Double>.of(px, py, pz), target)
    }
}
