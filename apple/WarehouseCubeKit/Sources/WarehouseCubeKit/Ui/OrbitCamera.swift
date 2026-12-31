import Foundation

/**
 * The camera of the 3D view and what the mouse does with it: turning around the point it
 * looks at, moving sideways, and coming closer or going away.
 *
 * The camera stands at `position()` and looks at `target()`, both in world
 * metres (y up, see `Coords`). It is either a perspective camera with a vertical field
 * of view of `FOV` degrees, or it shows true proportions (no perspective) at
 * `zoom()` pixels per metre. The distance to the target stays between
 * `MIN_DISTANCE` and `MAX_DISTANCE`. No toolkit is needed: this is arithmetic only.
 */
public final class OrbitCamera {
    /** Vertical field of view of the perspective camera, in degrees. */
    public static let FOV: Double = 32
    public static let MIN_DISTANCE: Double = 0.5
    public static let MAX_DISTANCE: Double = 160
    /** How much one notch of the wheel changes the distance: 0.95 to the power of this. */
    public static let ZOOM_SPEED: Double = 0.9
    /** What the perspective camera sees: from this near to this far, in metres. */
    public static let NEAR: Double = 0.05
    public static let FAR: Double = 800
    /** What the camera without perspective sees, in metres before and behind where it stands. */
    public static let FLAT_NEAR: Double = -300
    public static let FLAT_FAR: Double = 800
    private static let EPS: Double = 1e-6
    private static let TAN: Double = tan(FOV * Double.pi / 360)

    private let at: JList<Double> = JList<Double>.of(8, 6, 10)
    private let aim: JList<Double> = JList<Double>.of(0, 0, 0)
    private var isFlat: Bool = false
    private var scale: Double = 1
    private var wide: Double = 1
    private var high: Double = 1

    // the camera's own axes in the world: right, up, and backward (it looks along -back)
    private let right = JList<Double>(repeating: 0.0, count: 3)
    private let up = JList<Double>(repeating: 0.0, count: 3)
    private let back = JList<Double>(repeating: 0.0, count: 3)

    public init() {
        axes()
    }

    // ------------------------------------------------------------------ state

    public func position() -> JList<Double> {
        return at.copy()
    }

    public func target() -> JList<Double> {
        return aim.copy()
    }

    /** The camera's own axis to the right, in the world (length 1). */
    // PORT: the three axes are private in the Java; a view that sets the transform of a camera node needs them.
    public func rightAxis() -> JList<Double> {
        return right.copy()
    }

    /** The camera's own axis upward, in the world (length 1). */
    public func upAxis() -> JList<Double> {
        return up.copy()
    }

    /** The camera's own axis backward, in the world (length 1): it looks the other way. */
    public func backAxis() -> JList<Double> {
        return back.copy()
    }

    /** True when the camera shows true proportions (no perspective). */
    public func flat() -> Bool {
        return isFlat
    }

    /** Pixels per metre of the camera without perspective. */
    public func zoom() -> Double {
        return scale
    }

    public func width() -> Double {
        return wide
    }

    public func height() -> Double {
        return high
    }

    public func distance() -> Double {
        let dx: Double = OrbitCamera.sq(at[0] - aim[0])
        let dy: Double = OrbitCamera.sq(at[1] - aim[1])
        let dz: Double = OrbitCamera.sq(at[2] - aim[2])
        return (dx + dy + dz).squareRoot()
    }

    private static func sq(_ v: Double) -> Double {
        return v * v
    }

    /** The size of the picture in pixels. A new size keeps the camera where it is. */
    public func resize(_ w: Double, _ h: Double) {
        wide = jMax(1, w)
        high = jMax(1, h)
    }

    /** Stand at a position and look at a target. Without perspective the scale is the one that keeps the framing. */
    public func place(_ position: JList<Double>, _ lookAt: JList<Double>) {
        for i in 0..<3 {
            at[i] = position[i]
            aim[i] = lookAt[i]
        }
        if isFlat {
            scale = flatZoom()
        }
        axes()
    }

    /** One of the named views of a trailer (sizes in centimetres), framed for the picture's shape. */
    public func frame(_ view: String, _ length: Double, _ widthCm: Double, _ heightCm: Double) throws {
        let c: Coords.Camera = try Coords.cameraFor(view, length, widthCm, heightCm, wide / jMax(1, high), OrbitCamera.FOV)
        place(c.position, c.target)
    }

    /** Switch between perspective and true proportions; the framing is kept. */
    public func setFlat(_ on: Bool) {
        isFlat = on
        if on {
            scale = flatZoom()
        }
        axes()
    }

    /** Multiply the scale of the camera without perspective (a picture taken at another size than the screen's). */
    public func scaleFlat(_ factor: Double) {
        scale *= factor
    }

    /** The scale without perspective that shows what the perspective camera frames at the target. */
    private func flatZoom() -> Double {
        return high / (2 * distance() * OrbitCamera.TAN)
    }

    private func axes() {
        var bx: Double = at[0] - aim[0]
        var by: Double = at[1] - aim[1]
        var bz: Double = at[2] - aim[2]
        var n: Double = (bx * bx + by * by + bz * bz).squareRoot()
        if n == 0 {
            bx = 0
            by = 0
            bz = 1
            n = 1
        }
        bx /= n
        by /= n
        bz /= n
        // right = worldUp x back
        var rx: Double = bz
        var rz: Double = -bx
        var rn: Double = (rx * rx + rz * rz).squareRoot()
        if rn == 0 {
            // looking straight down or up: lean a hair so that the heading stays defined
            bz += 0.0001
            n = (bx * bx + by * by + bz * bz).squareRoot()
            bx /= n
            by /= n
            bz /= n
            rx = bz
            rz = -bx
            rn = (rx * rx + rz * rz).squareRoot()
        }
        rx /= rn
        rz /= rn
        back[0] = bx
        back[1] = by
        back[2] = bz
        right[0] = rx
        right[1] = 0
        right[2] = rz
        // up = back x right
        up[0] = by * rz - bz * 0
        up[1] = bz * rx - bx * rz
        up[2] = bx * 0 - by * rx
    }

    // ------------------------------------------------------------------ the mouse

    /** Turn around the target: the pointer moved by (dx, dy) pixels. A full picture height is one full turn. */
    public func rotate(_ dx: Double, _ dy: Double) {
        let ox: Double = at[0] - aim[0]
        let oy: Double = at[1] - aim[1]
        let oz: Double = at[2] - aim[2]
        var radius: Double = (ox * ox + oy * oy + oz * oz).squareRoot()
        var theta: Double = radius == 0 ? 0 : atan2(ox, oz)
        var phi: Double = radius == 0 ? 0 : acos(jMax(-1, jMin(1, oy / radius)))
        theta -= 2 * Double.pi * dx / high
        phi -= 2 * Double.pi * dy / high
        phi = jMax(OrbitCamera.EPS, jMin(Double.pi - OrbitCamera.EPS, phi))
        radius = OrbitCamera.clampDistance(radius)
        orbit(theta, phi, radius)
    }

    private func orbit(_ theta: Double, _ phi: Double, _ radius: Double) {
        let s: Double = sin(phi) * radius
        at[0] = aim[0] + s * sin(theta)
        at[1] = aim[1] + cos(phi) * radius
        at[2] = aim[2] + s * cos(theta)
        axes()
    }

    /** Move sideways and up or down: the pointer moved by (dx, dy) pixels and the scene follows it. */
    public func pan(_ dx: Double, _ dy: Double) {
        let left: Double
        let upward: Double
        if isFlat {
            left = dx / scale
            upward = dy / scale
        } else {
            let reach: Double = distance() * OrbitCamera.TAN
            left = 2 * dx * reach / high
            upward = 2 * dy * reach / high
        }
        for i in 0..<3 {
            let move: Double = -left * right[i] + upward * up[i]
            aim[i] += move
            at[i] += move
        }
        // the distance is held inside its limits after every movement of the mouse
        let radius: Double = distance()
        let clamped: Double = OrbitCamera.clampDistance(radius)
        if clamped != radius && radius > 0 {
            for i in 0..<3 {
                at[i] = aim[i] + (at[i] - aim[i]) * clamped / radius
            }
        }
        axes()
    }

    /** Come closer (`steps` above 0) or go away (below 0); one step is one notch of the wheel. */
    public func dolly(_ steps: Int) {
        if steps == 0 {
            return
        }
        zoomBy(pow(pow(0.95, OrbitCamera.ZOOM_SPEED), Double(steps)))
    }

    /** Come closer (a factor below 1) or go away (above 1): the distance is multiplied, inside its limits. */
    // PORT: the inside of the Java's `dolly`, on its own for two fingers, which do not move in notches.
    public func zoomBy(_ factor: Double) {
        if isFlat {
            scale = jMax(0, scale / factor)
            return
        }
        let radius: Double = distance()
        let next: Double = OrbitCamera.clampDistance(radius * factor)
        if radius > 0 {
            for i in 0..<3 {
                at[i] = aim[i] + (at[i] - aim[i]) * next / radius
            }
        }
        axes()
    }

    private static func clampDistance(_ d: Double) -> Double {
        return jMax(MIN_DISTANCE, jMin(MAX_DISTANCE, d))
    }

    // ------------------------------------------------------------------ projecting

    /** A point of the picture. `visible` is false when the point is behind the camera, too far, or well outside the picture. */
    public final class Spot {
        public let x: Double
        public let y: Double
        public let visible: Bool

        public init(_ x: Double, _ y: Double, _ visible: Bool) {
            self.x = x
            self.y = y
            self.visible = visible
        }
    }

    /** Where a world point (metres) falls in the picture, in pixels from the top left. */
    public func project(_ wx: Double, _ wy: Double, _ wz: Double) -> Spot {
        let px: Double = wx - at[0]
        let py: Double = wy - at[1]
        let pz: Double = wz - at[2]
        let cx: Double = px * right[0] + py * right[1] + pz * right[2]
        let cy: Double = px * up[0] + py * up[1] + pz * up[2]
        let depth: Double = -(px * back[0] + py * back[1] + pz * back[2])
        let nx: Double
        let ny: Double
        let inDepth: Bool
        if isFlat {
            nx = cx * scale / (wide / 2)
            ny = cy * scale / (high / 2)
            inDepth = depth > OrbitCamera.FLAT_NEAR && depth < OrbitCamera.FLAT_FAR
        } else {
            let aspect: Double = wide / high
            nx = cx / (depth * OrbitCamera.TAN * aspect)
            ny = cy / (depth * OrbitCamera.TAN)
            inDepth = depth > OrbitCamera.NEAR && depth < OrbitCamera.FAR
        }
        let visible: Bool = inDepth && abs(nx) < 1.15 && abs(ny) < 1.15
        return Spot((nx + 1) / 2 * wide, (1 - ny) / 2 * high, visible)
    }

    /** Where a point of the trailer (engine centimetres) falls in the picture. */
    public func projectEngine(_ x: Double, _ y: Double, _ z: Double) -> Spot {
        return project(x * Coords.CM, z * Coords.CM, -y * Coords.CM)
    }

    /** A line of sight in the trailer's own axes and centimetres. */
    public final class Ray {
        public let ox: Double
        public let oy: Double
        public let oz: Double
        public let dx: Double
        public let dy: Double
        public let dz: Double

        public init(_ ox: Double, _ oy: Double, _ oz: Double, _ dx: Double, _ dy: Double, _ dz: Double) {
            self.ox = ox
            self.oy = oy
            self.oz = oz
            self.dx = dx
            self.dy = dy
            self.dz = dz
        }
    }

    /** The line of sight through a pixel of the picture, in engine centimetres. */
    public func rayThrough(_ px: Double, _ py: Double) -> Ray {
        let nx: Double = px / wide * 2 - 1
        let ny: Double = 1 - py / high * 2
        let o = JList<Double>(repeating: 0.0, count: 3)
        let d = JList<Double>(repeating: 0.0, count: 3)
        if isFlat {
            let sx: Double = nx * (wide / 2) / scale
            let sy: Double = ny * (high / 2) / scale
            for i in 0..<3 {
                d[i] = -back[i]
                let across: Double = at[i] + sx * right[i] + sy * up[i]
                o[i] = across - d[i] * -OrbitCamera.FLAT_NEAR
            }
        } else {
            let aspect: Double = wide / high
            let sx: Double = nx * OrbitCamera.TAN * aspect
            let sy: Double = ny * OrbitCamera.TAN
            let n: Double = (sx * sx + sy * sy + 1).squareRoot()
            for i in 0..<3 {
                d[i] = (sx * right[i] + sy * up[i] - back[i]) / n
                o[i] = at[i]
            }
        }
        return Ray(o[0] / Coords.CM, -o[2] / Coords.CM, o[1] / Coords.CM, d[0], -d[2], d[1])
    }

    /** How many centimetres one pixel covers at the distance of the target. */
    public func cmPerPixel() -> Double {
        let metres: Double = isFlat ? 1 / jMax(scale, 1e-9) : 2 * distance() * OrbitCamera.TAN / high
        return metres / Coords.CM
    }

    /** How many centimetres one pixel covers at a point of the trailer (engine centimetres). */
    public func cmPerPixelAt(_ x: Double, _ y: Double, _ z: Double) -> Double {
        if isFlat {
            return cmPerPixel()
        }
        return 2 * jMax(OrbitCamera.NEAR, depthOf(x, y, z)) * OrbitCamera.TAN / high / Coords.CM
    }

    /** How far a point of the trailer (engine centimetres) is in front of the camera, in metres. */
    public func depthOf(_ x: Double, _ y: Double, _ z: Double) -> Double {
        let px: Double = x * Coords.CM - at[0]
        let py: Double = z * Coords.CM - at[1]
        let pz: Double = -y * Coords.CM - at[2]
        return -(px * back[0] + py * back[1] + pz * back[2])
    }

    /**
     * The transform that takes the trailer's own centimetres to the space of a camera that sits
     * at the origin and looks along +z with y down (x right): twelve numbers, row by row
     * (xx xy xz tx, yx yy yz ty, zx zy zz tz). With perspective the unit is the metre; without,
     * x and y are pixels of the picture and z runs from -1 (nearest) to 1 (farthest seen).
     *
     * (This is JavaFX's camera. SceneKit's looks along -z with y up: give its node the axes
     * `rightAxis()`, `upAxis()`, `backAxis()` and the place `position()` instead.)
     */
    public func engineToEye() -> JList<Double> {
        let c: Double = Coords.CM
        let tx: Double = -(right[0] * at[0] + right[1] * at[1] + right[2] * at[2])
        let ty: Double = -(up[0] * at[0] + up[1] * at[1] + up[2] * at[2])
        let tz: Double = -(back[0] * at[0] + back[1] * at[1] + back[2] * at[2])
        // world = (ex, ez, -ey) * c
        let m = JList<Double>()
        m.add(c * right[0])
        m.add(-c * right[2])
        m.add(c * right[1])
        m.add(tx)
        m.add(-c * up[0])
        m.add(c * up[2])
        m.add(-c * up[1])
        m.add(-ty)
        m.add(-c * back[0])
        m.add(c * back[2])
        m.add(-c * back[1])
        m.add(-tz)
        if isFlat {
            let mid: Double = (OrbitCamera.FLAT_NEAR + OrbitCamera.FLAT_FAR) / 2
            let half: Double = (OrbitCamera.FLAT_FAR - OrbitCamera.FLAT_NEAR) / 2
            for i in 0..<4 {
                m[i] *= scale
                m[4 + i] *= scale
                m[8 + i] /= half
            }
            m[3] += wide / 2
            m[7] += high / 2
            m[11] -= mid / half
        }
        return m
    }
}
