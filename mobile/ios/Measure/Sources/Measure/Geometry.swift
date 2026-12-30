import Foundation

/** The small amount of plane geometry and linear algebra the measuring needs. */
public final class Geometry {
    private init() {
    }

    // ------------------------------------------------------------------ convex hull and rectangles

    /**
     * The convex hull of the first `n` points (Andrew's monotone chain), counter-clockwise,
     * as `[x0, y0, x1, y1, ...]` without a repeated first point.
     */
    public static func convexHull(_ xs: [Double], _ ys: [Double], _ n: Int) -> [Double] {
        if n <= 0 {
            return []
        }
        var order = [Int](repeating: 0, count: n)
        for i in 0..<n {
            order[i] = i
        }
        // Java sorts stably: points that compare equal stay in the order of their numbers
        order.sort { (a: Int, b: Int) -> Bool in
            let xa: Double = xs[a]
            let xb: Double = xs[b]
            if xa != xb {
                if jLess(xa, xb) {
                    return true
                }
                if jLess(xb, xa) {
                    return false
                }
                return a < b
            }
            let ya: Double = ys[a]
            let yb: Double = ys[b]
            if jLess(ya, yb) {
                return true
            }
            if jLess(yb, ya) {
                return false
            }
            return a < b
        }
        var hull = [Int](repeating: 0, count: 2 * n + 2)
        var k = 0
        for i in 0..<n {
            let p: Int = order[i]
            while k >= 2 && cross(xs, ys, hull[k - 2], hull[k - 1], p) <= 0 {
                k -= 1
            }
            hull[k] = p
            k += 1
        }
        let t: Int = k + 1
        var back: Int = n - 2
        while back >= 0 {
            let p: Int = order[back]
            while k >= t && cross(xs, ys, hull[k - 2], hull[k - 1], p) <= 0 {
                k -= 1
            }
            hull[k] = p
            k += 1
            back -= 1
        }
        let m: Int = max(1, k - 1)
        var out = [Double](repeating: 0, count: 2 * m)
        for i in 0..<m {
            out[2 * i] = xs[hull[i]]
            out[2 * i + 1] = ys[hull[i]]
        }
        return out
    }

    @inline(__always)
    private static func cross(_ xs: [Double], _ ys: [Double], _ o: Int, _ a: Int, _ b: Int) -> Double {
        return (xs[a] - xs[o]) * (ys[b] - ys[o]) - (ys[a] - ys[o]) * (xs[b] - xs[o])
    }

    /** The area of a polygon given as `[x0, y0, x1, y1, ...]`. */
    public static func polygonArea(_ poly: [Double]) -> Double {
        let m: Int = poly.count / 2
        var sum: Double = 0
        for i in 0..<m {
            let j: Int = (i + 1) % m
            sum += poly[2 * i] * poly[2 * j + 1] - poly[2 * j] * poly[2 * i + 1]
        }
        return abs(sum) / 2
    }

    /**
     * The rectangle of least area around a convex polygon (rotating calipers: one side of the
     * rectangle lies along a side of the hull). Returns `[centerX, centerY, angle, sizeAlong,
     * sizeAcross]`: the angle of the first axis in radians, in [0, π/2).
     */
    public static func minAreaRect(_ hull: [Double]) -> [Double] {
        let m: Int = hull.count / 2
        if m == 0 {
            return [0, 0, 0, 0, 0]
        }
        let big: Double = Double.greatestFiniteMagnitude
        let quarter: Double = Double.pi / 2
        var best: Double = big
        var out: [Double] = [hull[0], hull[1], 0, 0, 0]
        for i in 0..<m {
            let j: Int = (i + 1) % m
            let ex: Double = hull[2 * j] - hull[2 * i]
            let ey: Double = hull[2 * j + 1] - hull[2 * i + 1]
            let len: Double = hypot(ex, ey)
            if len < 1e-12 {
                continue
            }
            let c: Double = ex / len
            let s: Double = ey / len
            var minU: Double = big
            var maxU: Double = -big
            var minV: Double = big
            var maxV: Double = -big
            for k in 0..<m {
                let hx: Double = hull[2 * k]
                let hy: Double = hull[2 * k + 1]
                let u: Double = hx * c + hy * s
                let v: Double = -hx * s + hy * c
                minU = jMin(minU, u)
                maxU = jMax(maxU, u)
                minV = jMin(minV, v)
                maxV = jMax(maxV, v)
            }
            let area: Double = (maxU - minU) * (maxV - minV)
            if area < best {
                best = area
                let cu: Double = (minU + maxU) / 2
                let cv: Double = (minV + maxV) / 2
                var angle: Double = atan2(s, c)
                var a: Double = maxU - minU
                var b: Double = maxV - minV
                // one of four equal descriptions: the one with its angle in [0, 90°)
                while angle < 0 {
                    angle += quarter
                    let t: Double = a
                    a = b
                    b = t
                }
                while angle >= quarter {
                    angle -= quarter
                    let t: Double = a
                    a = b
                    b = t
                }
                out = [cu * c - cv * s, cu * s + cv * c, angle, a, b]
            }
        }
        return out
    }

    // ------------------------------------------------------------------ planes

    /**
     * The plane of least squares through points: `[nx, ny, nz, d, rms]` with the unit normal
     * n, the plane n·p = d, and the root mean square distance of the points from it. The normal
     * points to the side where its largest component is positive.
     */
    public static func fitPlane(_ xs: [Double], _ ys: [Double], _ zs: [Double], _ n: Int) -> [Double] {
        let count: Double = Double(n)
        var mx: Double = 0
        var my: Double = 0
        var mz: Double = 0
        var i = 0
        while i < n {
            mx += xs[i]
            my += ys[i]
            mz += zs[i]
            i += 1
        }
        mx /= count
        my /= count
        mz /= count
        var c00: Double = 0
        var c01: Double = 0
        var c02: Double = 0
        var c11: Double = 0
        var c12: Double = 0
        var c22: Double = 0
        i = 0
        while i < n {
            let dx: Double = xs[i] - mx
            let dy: Double = ys[i] - my
            let dz: Double = zs[i] - mz
            c00 += dx * dx
            c01 += dx * dy
            c02 += dx * dz
            c11 += dy * dy
            c12 += dy * dz
            c22 += dz * dz
            i += 1
        }
        var c: [[Double]] = [[c00, c01, c02], [c01, c11, c12], [c02, c12, c22]]
        var v: [[Double]] = [[0, 0, 0], [0, 0, 0], [0, 0, 0]]
        let w: [Double] = eigenSymmetric(&c, &v)
        var least = 2
        if w[0] <= w[1] && w[0] <= w[2] {
            least = 0
        } else if w[1] <= w[2] {
            least = 1
        }
        var nx: Double = v[0][least]
        var ny: Double = v[1][least]
        var nz: Double = v[2][least]
        let ax: Double = abs(nx)
        let ay: Double = abs(ny)
        let az: Double = abs(nz)
        var lead: Double = nz
        if ay >= ax && ay >= az {
            lead = ny
        } else if ax >= az {
            lead = nx
        }
        if lead < 0 {
            nx = -nx
            ny = -ny
            nz = -nz
        }
        let d: Double = nx * mx + ny * my + nz * mz
        let rms: Double = sqrt(jMax(0, w[least]) / count)
        return [nx, ny, nz, d, rms]
    }

    /**
     * Eigenvalues of a symmetric 3×3 matrix by Jacobi rotations; the columns of `vectors`
     * become the eigenvectors. The matrix is changed.
     */
    public static func eigenSymmetric(_ a: inout [[Double]], _ vectors: inout [[Double]]) -> [Double] {
        // Java is given a 3×3 array to fill; here one of another shape is replaced by one
        if vectors.count != 3 || vectors[0].count != 3 || vectors[1].count != 3 || vectors[2].count != 3 {
            vectors = [[0, 0, 0], [0, 0, 0], [0, 0, 0]]
        }
        for i in 0..<3 {
            for j in 0..<3 {
                vectors[i][j] = i == j ? 1 : 0
            }
        }
        for _ in 0..<50 {
            let off: Double = abs(a[0][1]) + abs(a[0][2]) + abs(a[1][2])
            if off < 1e-18 {
                break
            }
            for p in 0..<2 {
                for q in (p + 1)..<3 {
                    if abs(a[p][q]) < 1e-300 {
                        continue
                    }
                    let theta: Double = (a[q][q] - a[p][p]) / (2 * a[p][q])
                    var t: Double = jSignum(theta) / (abs(theta) + sqrt(theta * theta + 1))
                    if theta == 0 {
                        t = 1
                    }
                    let cs: Double = 1 / sqrt(t * t + 1)
                    let sn: Double = t * cs
                    for k in 0..<3 {
                        let akp: Double = a[k][p]
                        let akq: Double = a[k][q]
                        a[k][p] = cs * akp - sn * akq
                        a[k][q] = sn * akp + cs * akq
                    }
                    for k in 0..<3 {
                        let apk: Double = a[p][k]
                        let aqk: Double = a[q][k]
                        a[p][k] = cs * apk - sn * aqk
                        a[q][k] = sn * apk + cs * aqk
                    }
                    for k in 0..<3 {
                        let vkp: Double = vectors[k][p]
                        let vkq: Double = vectors[k][q]
                        vectors[k][p] = cs * vkp - sn * vkq
                        vectors[k][q] = sn * vkp + cs * vkq
                    }
                }
            }
        }
        return [a[0][0], a[1][1], a[2][2]]
    }

    // ------------------------------------------------------------------ rays

    /**
     * Where a ray meets the horizontal plane at height `level` (the world's Y is up): the
     * distance along the ray, or NaN when the ray runs along the plane or away from it.
     */
    public static func rayToLevel(_ origin: [Double], _ dir: [Double], _ level: Double) -> Double {
        if abs(dir[1]) < 1e-9 {
            return Double.nan
        }
        let t: Double = (level - origin[1]) / dir[1]
        return t > 0 ? t : Double.nan
    }

    /**
     * The point of a vertical line through (x, z) that is closest to a ray: `[height y,
     * distance between line and ray there, distance along the ray]`.
     */
    public static func rayToVertical(_ origin: [Double], _ dir: [Double], _ x: Double, _ z: Double) -> [Double] {
        // minimise |origin + t·dir − (x, y, z)| over t and y: in the horizontal plane only
        let dx: Double = dir[0]
        let dz: Double = dir[2]
        let h2: Double = dx * dx + dz * dz
        if h2 < 1e-12 {
            return [Double.nan, Double.nan, Double.nan]
        }
        let t: Double = ((x - origin[0]) * dx + (z - origin[2]) * dz) / h2
        let px: Double = origin[0] + t * dir[0]
        let pz: Double = origin[2] + t * dir[2]
        return [origin[1] + t * dir[1], hypot(px - x, pz - z), t]
    }
}
