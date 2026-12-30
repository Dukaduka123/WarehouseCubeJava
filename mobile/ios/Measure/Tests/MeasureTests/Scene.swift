import Foundation
@testable import Measure

/// The measured box of this library, not Foundation's type of the same name.
typealias Measurement = Measure.Measurement

/**
 * java.util.Random, number for number: the 48-bit linear congruential generator of the Java the
 * scenes were first drawn with, so that the noise of a scene here is the noise it has there.
 */
final class JavaRandom {
    private static let MULTIPLIER: UInt64 = 0x5DEECE66D
    private static let ADDEND: UInt64 = 0xB
    private static let MASK: UInt64 = (UInt64(1) << 48) - 1
    /** Java's DOUBLE_UNIT, 2 to the power of −53. */
    private static let DOUBLE_UNIT: Double = 1.0 / 9007199254740992.0

    private var seed: UInt64
    private var nextNextGaussian: Double = 0
    private var haveNextNextGaussian: Bool = false

    init(_ seed: Int64) {
        self.seed = (UInt64(bitPattern: seed) ^ JavaRandom.MULTIPLIER) & JavaRandom.MASK
    }

    /** Java's `next(bits)`: the upper `bits` bits of the next seed, as a signed 32-bit number. */
    func next(_ bits: Int) -> Int {
        seed = (seed &* JavaRandom.MULTIPLIER &+ JavaRandom.ADDEND) & JavaRandom.MASK
        let shifted: UInt64 = seed >> UInt64(48 - bits)
        return Int(Int32(truncatingIfNeeded: shifted))
    }

    func nextDouble() -> Double {
        let high: UInt64 = UInt64(next(26))
        let low: UInt64 = UInt64(next(27))
        let both: UInt64 = (high << 27) + low
        return Double(both) * JavaRandom.DOUBLE_UNIT
    }

    func nextGaussian() -> Double {
        if haveNextNextGaussian {
            haveNextNextGaussian = false
            return nextNextGaussian
        }
        var v1: Double = 0
        var v2: Double = 0
        var s: Double = 0
        repeat {
            v1 = 2 * nextDouble() - 1
            v2 = 2 * nextDouble() - 1
            s = v1 * v1 + v2 * v2
        } while s >= 1 || s == 0
        let multiplier: Double = (-2 * log(s) / s).squareRoot()
        nextNextGaussian = v2 * multiplier
        haveNextNextGaussian = true
        return v1 * multiplier
    }
}

/**
 * A drawn world for the tests: a level floor and upright cuboids on it, and a depth camera that
 * looks at them. The depth images it makes are what a phone's depth sensor would give of such a
 * scene, with noise and missing pixels when asked for. No size found by the measuring comes from
 * here: the tests compare what is measured with what was drawn.
 */
final class Scene {
    /** An upright cuboid: footprint a × b around (cx, cz), turned by theta, from y0 up to y1. */
    final class Solid {
        let cx: Double
        let cz: Double
        let theta: Double
        let a: Double
        let b: Double
        let y0: Double
        let y1: Double
        /** cos θ and sin θ: Java works them out for every ray, from the same θ. */
        let cosTheta: Double
        let sinTheta: Double

        init(_ cx: Double, _ cz: Double, _ thetaDeg: Double, _ a: Double, _ b: Double, _ y0: Double, _ y1: Double) {
            self.cx = cx
            self.cz = cz
            let turned: Double = jToRadians(thetaDeg)
            self.theta = turned
            self.a = a
            self.b = b
            self.y0 = y0
            self.y1 = y1
            self.cosTheta = cos(turned)
            self.sinTheta = sin(turned)
        }
    }

    var solids: [Solid] = []
    var floor: Bool = true
    var floorY: Double = 0
    /** Standard deviation of the depth: `noiseBase + noiseQuad × depth²` metres. */
    var noiseBase: Double = 0
    var noiseQuad: Double = 0
    /** The share of pixels without depth. */
    var dropout: Double = 0
    /** The share of pixels at a jump in depth that come out somewhere between the two depths. */
    var mixed: Double = 0
    var random: JavaRandom = JavaRandom(7)

    init() {
    }

    @discardableResult
    func add(_ s: Solid) -> Scene {
        solids.append(s)
        return self
    }

    /** A box standing on the level `on`. */
    @discardableResult
    func box(_ cx: Double, _ cz: Double, _ thetaDeg: Double, _ a: Double, _ b: Double, _ on: Double, _ height: Double) -> Scene {
        return add(Solid(cx, cz, thetaDeg, a, b, on, on + height))
    }

    static func lookAt(_ eye: [Double], _ target: [Double]) -> Pose {
        var fx: Double = target[0] - eye[0]
        var fy: Double = target[1] - eye[1]
        var fz: Double = target[2] - eye[2]
        let fl: Double = (fx * fx + fy * fy + fz * fz).squareRoot()
        fx /= fl
        fy /= fl
        fz /= fl
        // right = forward × up(0, 1, 0)
        var rx: Double = -fz
        let ry: Double = 0
        var rz: Double = fx
        let rl: Double = (rx * rx + rz * rz).squareRoot()
        rx /= rl
        rz /= rl
        // up of the camera = right × forward
        let ux: Double = ry * fz - rz * fy
        let uy: Double = rz * fx - rx * fz
        let uz: Double = rx * fy - ry * fx
        let p = Pose()
        p.r[0] = rx
        p.r[1] = ux
        p.r[2] = -fx
        p.r[3] = ry
        p.r[4] = uy
        p.r[5] = -fy
        p.r[6] = rz
        p.r[7] = uz
        p.r[8] = -fz
        p.t[0] = eye[0]
        p.t[1] = eye[1]
        p.t[2] = eye[2]
        return p
    }

    /** A camera on a circle around (cx, cz): `azimuthDeg` around, `distance` away on the ground, `height` up. */
    static func eye(_ cx: Double, _ cz: Double, _ azimuthDeg: Double, _ distance: Double, _ height: Double) -> [Double] {
        let az: Double = jToRadians(azimuthDeg)
        let x: Double = cx + distance * cos(az)
        let z: Double = cz + distance * sin(az)
        return [x, height, z]
    }

    static func camera(_ w: Int, _ h: Int, _ hfovDeg: Double) -> Intrinsics {
        let f: Double = Double(w) / 2.0 / tan(jToRadians(hfovDeg) / 2)
        return Intrinsics(f, f, Double(w) / 2.0, Double(h) / 2.0, w, h)
    }

    /** The distance along a ray to what it hits first; NaN when it hits nothing. */
    func cast(_ o: [Double], _ d: [Double]) -> Double {
        let o0: Double = o[0]
        let o1: Double = o[1]
        let o2: Double = o[2]
        let d0: Double = d[0]
        let d1: Double = d[1]
        let d2: Double = d[2]
        var best: Double = Double.nan
        if floor && d1 < -1e-9 {
            best = (floorY - o1) / d1
        }
        for s in solids {
            let c: Double = s.cosTheta
            let sn: Double = s.sinTheta
            let ox: Double = (o0 - s.cx) * c + (o2 - s.cz) * sn
            let oz: Double = -(o0 - s.cx) * sn + (o2 - s.cz) * c
            let dx: Double = d0 * c + d2 * sn
            let dz: Double = -d0 * sn + d2 * c
            var t0: Double = 1e-6
            var t1: Double = Double.greatestFiniteMagnitude
            var hit: Bool = true
            var k: Int = 0
            while k < 3 && hit {
                // Java's lo, hi, ro and rd at k, without the four arrays
                var lo: Double = -s.a / 2
                var hi: Double = s.a / 2
                var ro: Double = ox
                var rd: Double = dx
                if k == 1 {
                    lo = s.y0
                    hi = s.y1
                    ro = o1
                    rd = d1
                } else if k == 2 {
                    lo = -s.b / 2
                    hi = s.b / 2
                    ro = oz
                    rd = dz
                }
                if abs(rd) < 1e-12 {
                    hit = ro >= lo && ro <= hi
                } else {
                    let a: Double = (lo - ro) / rd
                    let b: Double = (hi - ro) / rd
                    t0 = jMax(t0, jMin(a, b))
                    t1 = jMin(t1, jMax(a, b))
                    hit = t0 <= t1
                }
                k += 1
            }
            if hit && (best.isNaN || t0 < best) {
                best = t0
            }
        }
        return best
    }

    func render(_ eye: [Double], _ target: [Double], _ w: Int, _ h: Int, _ hfovDeg: Double) -> DepthFrame {
        return render(Scene.lookAt(eye, target), Scene.camera(w, h, hfovDeg), true)
    }

    func render(_ pose: Pose, _ intr: Intrinsics, _ withConfidence: Bool) -> DepthFrame {
        let w: Int = intr.width
        let h: Int = intr.height
        var depth = [Float](repeating: 0, count: w * h)
        var conf = [UInt8](repeating: 0, count: withConfidence ? w * h : 0)
        var ray: [Double] = [0, 0, 0]
        var dir: [Double] = [0, 0, 0]
        let origin: [Double] = pose.t
        for v in 0..<h {
            for u in 0..<w {
                intr.ray(Double(u), Double(v), &ray)
                pose.rotate(ray, &dir)
                let t: Double = cast(origin, dir)       // the ray has −1 along the optical axis, so t is the depth
                if t.isNaN {
                    continue
                }
                if random.nextDouble() < dropout {
                    continue
                }
                depth[v * w + u] = Float(t)
            }
        }
        if mixed > 0 {
            let clean: [Float] = depth
            for v in 0..<h {
                for u in 1..<w {
                    let a: Float = clean[v * w + u - 1]
                    let b: Float = clean[v * w + u]
                    if a > 0 && b > 0 {
                        let jump: Float = abs(a - b)
                        if Double(jump) > 0.05 {
                            if random.nextDouble() < mixed {
                                let between: Double = Double(a) + Double(b - a) * random.nextDouble()
                                depth[v * w + u] = Float(between)
                                if withConfidence {
                                    conf[v * w + u] = 1    // marked: a sensor gives such pixels a low confidence
                                }
                            }
                        }
                    }
                }
            }
        }
        for i in 0..<depth.count {
            if depth[i] > 0 {
                let d: Double = Double(depth[i])
                let noisy: Double = d + random.nextGaussian() * (noiseBase + noiseQuad * d * d)
                depth[i] = Float(noisy)
                if withConfidence {
                    conf[i] = conf[i] == 1 ? 40 : 255
                }
            }
        }
        let given: [UInt8]? = withConfidence ? conf : nil
        return DepthFrame(w, h, depth, given, intr, pose)
    }

    func cloud(_ eye: [Double], _ target: [Double], _ w: Int, _ h: Int, _ hfovDeg: Double) -> PointCloud {
        let c = PointCloud(w * h)
        c.fromDepth(render(eye, target, w, h, hfovDeg), w * h, 0.3, 6)
        return c
    }
}
