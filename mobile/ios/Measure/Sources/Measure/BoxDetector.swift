import Foundation

@inline(__always)
private func sq(_ v: Double) -> Double {
    return v * v
}

/**
 * Finds the box the user aims at in one cloud of points and fits an upright cuboid to it.
 *
 * The world's Y axis is up (the AR session aligns it with gravity), so the surface a box
 * stands on and its top are levels of Y, and its footprint is a rectangle in the X–Z plane.
 *
 * 1. Top level. Among the points in a narrow column around the point aimed at, the
 *    highest level that holds a good share of them.
 * 2. Top face. The points near that level that hang together with the column (a grid in
 *    the X–Z plane, grown from the column). A neighbour of another height, or one with a gap, stays
 *    out. A plane fitted to them must be level and flat.
 * 3. Footprint. The rectangle of least area around their hull gives a first direction.
 *    Each side is then placed at the median of the outermost points of strips across it, plus half
 *    the spacing of the samples (a sample lies up to one spacing inside the edge, half on average),
 *    and the slope of those points along the side corrects the direction.
 * 4. Upright faces. Points below the top that lie on a side of the footprint the camera
 *    faces. Where there are enough between the top and the support, their median distance moves
 *    that side: depth noise along the ray does not shift a face fitted to many points.
 * 5. Support. The level where the faces end, taken from the surface seen in a ring
 *    around the footprint (the level of that surface which is nearest to the lower ends of the
 *    faces): the floor, a table, or the deck of a pallet that is larger than the box.
 *
 * No size is assumed anywhere; the thresholds are tolerances for noise, in `Params`.
 */
public final class BoxDetector {

    /** Tolerances. Lengths in metres. */
    public final class Params {
        /** Half the thickness of the slab that counts as one level: `bandBase + bandPerMeter × distance`. */
        public var bandBase: Double = 0.012
        public var bandPerMeter: Double = 0.012
        /** The spacing assumed for points that come from no image grid (feature points). */
        public var sparseSpacing: Double = 0.03
        /** The smallest and the largest side that is measured. */
        public var minSide: Double = 0.03
        public var maxSide: Double = 3.0
        public var minTopPoints: Int = 30
        /** Points on an upright face, above the support, for the face to count as seen. */
        public var minSidePoints: Int = 12
        /** The largest tilt of the top from level, degrees. */
        public var maxTiltDeg: Double = 7
        /** The least share of its rectangle that the top's hull must fill. */
        public var minHullFill: Double = 0.9
        /** The largest share of the rectangle's cells without a point. */
        public var maxEmpty: Double = 0.15
        /** How far out the ring reaches in which the support is looked for. */
        public var ringOut: Double = 0.25
        public var refineWithSides: Bool = true

        public init() {
        }
    }

    public enum Failure: CaseIterable {
        /** Nothing measured where the user aims. */
        case noPointsAtTarget
        /** Too few points on the top: too far away, or the depth is too thin. */
        case tooFewPoints
        /** The box goes on beyond the rim of the image. */
        case cutOff
        /** What is aimed at has no flat, level top. */
        case topNotFlat
        /** Its top is not a rectangle. */
        case notRectangular
        /** Nothing is seen of what it stands on, nor of its upright faces. */
        case noSupport
        case tooSmall
        case tooLarge
    }

    public final class Result {
        /** The box; nil when none was found. */
        public var estimate: BoxEstimate? = nil
        /** Why none was found; nil when one was. */
        public var failure: Failure? = nil
        /** From the camera to the point aimed at, metres; NaN when there is no such point. */
        public var distance: Double = Double.nan

        public init() {
        }
    }

    public let params: Params
    /** Figures behind the last refusal, for a diagnostic line; nil when there are none. */
    public var note: String? = nil

    public convenience init() {
        self.init(Params())
    }

    public init(_ params: Params) {
        self.params = params
    }

    /**
     * The point of the cloud a ray from the camera hits first: `[x, y, z]`, or nil when
     * no point lies near the ray. `dir` need not be of unit length.
     */
    public static func seedOnRay(_ c: PointCloud, _ origin: [Double], _ dir: [Double], _ sparseSpacing: Double) -> [Double]? {
        let len: Double = sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2])
        let dx: Double = dir[0] / len
        let dy: Double = dir[1] / len
        let dz: Double = dir[2] / len
        let o0: Double = origin[0]
        let o1: Double = origin[1]
        let o2: Double = origin[2]
        let X: [Double] = c.x
        let Y: [Double] = c.y
        let Z: [Double] = c.z
        let size: Int = c.size
        let ang: Double = c.angularSpacing
        var bestT: Double = Double.greatestFiniteMagnitude
        var best: Int = -1
        var i = 0
        while i < size {
            let px: Double = X[i] - o0
            let py: Double = Y[i] - o1
            let pz: Double = Z[i] - o2
            let t: Double = px * dx + py * dy + pz * dz
            if !(t <= 0.05 || t >= bestT) {
                let ex: Double = px - t * dx
                let ey: Double = py - t * dy
                let ez: Double = pz - t * dz
                let tol: Double = ang > 0 ? jMax(0.004, 0.75 * ang * t) : sparseSpacing
                if ex * ex + ey * ey + ez * ez <= tol * tol {
                    bestT = t
                    best = i
                }
            }
            i += 1
        }
        if best < 0 {
            return nil
        }
        return [X[best], Y[best], Z[best]]
    }

    /**
     * - Parameters:
     *   - c: the points of one look
     *   - seed: a point on the box: where the user aims, or the middle of the top found before
     *   - levelHints: heights of level surfaces the AR session knows (planes), may be nil or empty
     */
    public func detect(_ c: PointCloud, _ seed: [Double], _ levelHints: [Double]?) -> Result {
        let result = BoxDetector.Result()
        let p: Params = params
        let X: [Double] = c.x
        let Y: [Double] = c.y
        let Z: [Double] = c.z
        let size: Int = c.size
        let cam0: Double = c.camera[0]
        let cam1: Double = c.camera[1]
        let cam2: Double = c.camera[2]
        let ang: Double = c.angularSpacing
        let seed0: Double = seed[0]
        let seed1: Double = seed[1]
        let seed2: Double = seed[2]
        let dist: Double = sqrt(sq(seed0 - cam0) + sq(seed1 - cam1) + sq(seed2 - cam2))
        result.distance = dist
        let band: Double = p.bandBase + p.bandPerMeter * dist
        let spacing: Double = ang > 0 ? ang * dist : p.sparseSpacing
        let rho: Double = jMax(0.05, 4 * spacing)

        // ---- 1. the top level in the column around the seed
        var col = [Double](repeating: 0, count: 256)
        var nCol = 0
        var i = 0
        while i < size {
            if sq(X[i] - seed0) + sq(Z[i] - seed2) < rho * rho && Y[i] > seed1 - band {
                if nCol == col.count {
                    col = jCopyOf(col, nCol * 2)
                }
                col[nCol] = Y[i]
                nCol += 1
            }
            i += 1
        }
        if nCol < 6 {
            return BoxDetector.fail(result, Failure.noPointsAtTarget)
        }
        jSortPrefix(&col, nCol)
        var within = [Int](repeating: 0, count: nCol)
        var most = 0
        var lo = 0
        i = 0
        while i < nCol {
            while col[i] - col[lo] > 2 * band {
                lo += 1
            }
            within[i] = i - lo + 1
            most = max(most, within[i])
            i += 1
        }
        var at: Int = nCol - 1
        while at > 0 && Double(within[at]) < 0.4 * Double(most) {
            at -= 1
        }
        var top: Double = col[at - within[at] / 2]

        // ---- 2. the top face: what hangs together with the column at that level
        var region: [Int] = []
        var n = 0
        var pass = 0
        while pass < 2 {
            // seen at a low angle the samples on the top lie further apart towards the far side: by distance ÷ height above it
            let over: Double = cam1 - top
            var stretch: Double = 1
            if ang > 0 && over > 0.02 {
                stretch = jMin(4, dist / over)
            }
            let widest: Double = jMax(2.5, 1.6 * stretch)
            let cell: Double = jMax(0.008, spacing * widest)
            region = grow(c, seed, top, band, rho, cell)
            n = region.count
            if n < 6 {
                return BoxDetector.fail(result, n == 0 ? Failure.noPointsAtTarget : Failure.tooFewPoints)
            }
            var ys = [Double](repeating: 0, count: n)
            i = 0
            while i < n {
                ys[i] = Y[region[i]]
                i += 1
            }
            let median: Double = Stats.median(ys, n)
            let settled: Bool = abs(median - top) < band / 4
            top = median
            if settled {
                break
            }
            pass += 1
        }
        if n < p.minTopPoints {
            return BoxDetector.fail(result, Failure.tooFewPoints)
        }
        var px = [Double](repeating: 0, count: n)
        var py = [Double](repeating: 0, count: n)
        var pz = [Double](repeating: 0, count: n)
        var conf: Double = 0
        var cut = false
        i = 0
        while i < n {
            let k: Int = region[i]
            px[i] = X[k]
            py[i] = Y[k]
            pz[i] = Z[k]
            conf += Double(c.confidence[k])
            if c.rim[k] {
                cut = true
            }
            i += 1
        }
        if cut {
            return BoxDetector.fail(result, Failure.cutOff)
        }

        // ---- 3. the footprint
        let hull: [Double] = Geometry.convexHull(px, pz, n)
        let hullArea: Double = Geometry.polygonArea(hull)
        if hullArea <= 0 {
            return BoxDetector.fail(result, Failure.tooSmall)
        }
        let s: Double = sqrt(hullArea / Double(n))     // the spacing of the samples on the top
        var theta: Double = Geometry.minAreaRect(hull)[2]
        var edges: [Double] = [0, 0, 0, 0]             // +u, −u, +v, −v
        var u = [Double](repeating: 0, count: n)
        var v = [Double](repeating: 0, count: n)
        // How far inside the edge the outermost sample of a strip lies on average. A strip one mean
        // spacing wide holds one sample per (area of a sample's patch ÷ s) across it, and the
        // outermost is half of that inside. The patch of a pixel on a level surface grows with the
        // cube of the distance (δ²·d³ ÷ the camera's height above the surface), so the far side of
        // the top is sampled more thinly than the near side.
        var inset = [Double](repeating: 0, count: n)
        let camAbove: Double = cam1 - top
        i = 0
        while i < n {
            var half: Double = s / 2
            if ang > 0 && camAbove > 0.05 {
                let d2: Double = sq(px[i] - cam0) + sq(py[i] - cam1) + sq(pz[i] - cam2)
                let patch: Double = ang * ang * d2 * sqrt(d2) / camAbove / (2 * s)
                half = jMin(1.5 * s, patch)
            }
            inset[i] = half
            i += 1
        }
        var round = 0
        while round < 4 {
            let cs: Double = cos(theta)
            let sn: Double = sin(theta)
            i = 0
            while i < n {
                u[i] = px[i] * cs + pz[i] * sn
                v[i] = -px[i] * sn + pz[i] * cs
                i += 1
            }
            var slope: [Double] = [0]
            var weight: Double = 0
            var turn: Double = 0
            var side = 0
            while side < 4 {
                let alongU: Bool = side < 2
                let w: Double = BoxDetector.edge(alongU ? u : v, alongU ? v : u, n, side % 2 == 0, s, inset, &slope, &edges, side)
                if w > 0 {
                    // a rectangle turned by δ from the assumed direction: its ±u sides slope by −tan δ, its ±v sides by +tan δ
                    turn += w * atan(alongU ? -slope[0] : slope[0])
                    weight += w
                }
                side += 1
            }
            let delta: Double = weight > 0 ? turn / weight : 0
            if round == 3 || abs(delta) < jToRadians(0.05) || abs(delta) > jToRadians(20) {
                break
            }
            theta += delta
            round += 1
        }
        let cs: Double = cos(theta)
        let sn: Double = sin(theta)
        var a: Double = edges[0] - edges[1]
        var b: Double = edges[2] - edges[3]
        if a < p.minSide || b < p.minSide {
            return BoxDetector.fail(result, Failure.tooSmall)
        }
        if a > p.maxSide || b > p.maxSide {
            return BoxDetector.fail(result, Failure.tooLarge)
        }
        if hullArea < p.minHullFill * jMax(1e-9, (a - s) * (b - s)) {
            return BoxDetector.fail(result, Failure.notRectangular)
        }
        // ---- 4. flat and level. The slab of the top also holds the uppermost strip of every upright
        // face the camera sees, at the rim of the footprint: only what lies inside the rim is asked.
        let rim: Double = jMax(1.5 * s, band / 2)
        var ix = [Double](repeating: 0, count: n)
        var iy = [Double](repeating: 0, count: n)
        var iz = [Double](repeating: 0, count: n)
        var inner = 0
        i = 0
        while i < n {
            if u[i] < edges[0] - rim && u[i] > edges[1] + rim && v[i] < edges[2] - rim && v[i] > edges[3] + rim {
                ix[inner] = px[i]
                iy[inner] = py[i]
                iz[inner] = pz[i]
                inner += 1
            }
            i += 1
        }
        if inner < max(12, n / 10) {
            inner = n
            ix = px
            iy = py
            iz = pz
        } else {
            top = Stats.median(iy, inner)
        }
        let plane: [Double] = Geometry.fitPlane(ix, iy, iz, inner)
        let tilt: Double = jToDegrees(acos(jMin(1, abs(plane[1]))))
        if tilt > p.maxTiltDeg || plane[4] > 0.6 * band {
            var words: String = "tilt " + jFixed(tilt, 1)
            words += " deg, rms " + jFixed(plane[4], 4)
            words += ", band " + jFixed(band, 4)
            words += ", n " + String(inner)
            note = words
            return BoxDetector.fail(result, Failure.topNotFlat)
        }
        // holes: an L or a U has a hull like a rectangle's but empty cells inside it
        let g: Double = 2.5 * s
        let gu: Int = max(1, jInt((a / g).rounded(.down)))
        let gv: Int = max(1, jInt((b / g).rounded(.down)))
        var filled = [Bool](repeating: false, count: gu * gv)
        i = 0
        while i < n {
            let iu: Int = jInt((u[i] - edges[1]) / a * Double(gu))
            let iv: Int = jInt((v[i] - edges[3]) / b * Double(gv))
            if iu >= 0 && iu < gu && iv >= 0 && iv < gv {
                filled[iv * gu + iu] = true
            }
            i += 1
        }
        var empty = 0
        for f in filled {
            empty += f ? 0 : 1
        }
        if Double(empty) > p.maxEmpty * Double(filled.count) {
            return BoxDetector.fail(result, Failure.notRectangular)
        }

        // ---- 5. the upright faces and what the box stands on
        let camU: Double = cam0 * cs + cam2 * sn
        let camV: Double = -cam0 * sn + cam2 * cs
        let tolSide: Double = jMax(0.02, band)
        let lowest: Double = top - p.maxSide
        var sideY: [[Double]] = [[Double]](repeating: [Double](repeating: 0, count: 64), count: 4)
        var sideD: [[Double]] = [[Double]](repeating: [Double](repeating: 0, count: 64), count: 4)
        var sideN: [Int] = [0, 0, 0, 0]
        var ring = [Double](repeating: 0, count: 256)
        var nRing = 0
        let ringIn: Double = jMax(0.015, s)
        i = 0
        while i < size {
            let y: Double = Y[i]
            if y >= top - band || y < lowest {
                i += 1
                continue
            }
            let pu: Double = X[i] * cs + Z[i] * sn
            let pv: Double = -X[i] * sn + Z[i] * cs
            let out0: Double = pu - edges[0]
            let out1: Double = edges[1] - pu
            let out2: Double = pv - edges[2]
            let out3: Double = edges[3] - pv
            let outside: Double = jMax(jMax(out0, out1), jMax(out2, out3))
            if outside > p.ringOut {
                i += 1
                continue
            }
            if outside > ringIn && y < top - 2 * band {
                if nRing == ring.count {
                    ring = jCopyOf(ring, nRing * 2)
                }
                ring[nRing] = y
                nRing += 1
            }
            var side = 0
            while side < 4 {
                var camOut: Double = 0
                var outSide: Double = 0
                if side == 0 {
                    camOut = camU - edges[0]
                    outSide = out0
                } else if side == 1 {
                    camOut = edges[1] - camU
                    outSide = out1
                } else if side == 2 {
                    camOut = camV - edges[2]
                    outSide = out2
                } else {
                    camOut = edges[3] - camV
                    outSide = out3
                }
                // a face the camera does not look at, or a point off it
                if !(camOut < 0.03 || abs(outSide) > tolSide) {
                    let along: Double = side < 2 ? (pv - edges[3]) / b : (pu - edges[1]) / a
                    // the ends belong to the neighbouring face as well
                    if !(along < 0.1 || along > 0.9) {
                        let held: Int = sideN[side]
                        if held == sideY[side].count {
                            sideY[side] = jCopyOf(sideY[side], held * 2)
                            sideD[side] = jCopyOf(sideD[side], held * 2)
                        }
                        sideY[side][held] = y
                        sideD[side][held] = outSide
                        sideN[side] = held + 1
                    }
                }
                side += 1
            }
            i += 1
        }
        var seen = 0
        var ends: Double = Double.greatestFiniteMagnitude
        var sideSeen: [Bool] = [false, false, false, false]
        var face = 0
        while face < 4 {
            if sideN[face] >= p.minSidePoints {
                let low: Double = Stats.percentile(sideY[face], sideN[face], 0.05)
                var above = 0
                i = 0
                while i < sideN[face] {
                    if sideY[face][i] > low + band {
                        above += 1
                    }
                    i += 1
                }
                if above >= p.minSidePoints {
                    sideSeen[face] = true
                    seen += 1
                    ends = jMin(ends, low)             // a neighbour in front of a face hides its foot: the face seen furthest down says where the box ends
                }
            }
            face += 1
        }
        let peaks: [Double] = BoxDetector.levels(ring, nRing, band)
        var support: Double = Double.nan
        var supportSeen = false
        let tolSupport: Double = jMax(0.03, 2 * band)
        if seen > 0 {
            let near: Double = BoxDetector.nearest(peaks, ends, tolSupport)
            var hinted: Double = Double.nan
            if let hints = levelHints {
                hinted = BoxDetector.nearest(hints, ends, tolSupport)
            }
            if !near.isNaN {
                support = BoxDetector.aroundLevel(ring, nRing, near, band)
                supportSeen = true
            } else if !hinted.isNaN {
                support = hinted
                supportSeen = true
            } else {
                support = ends
            }
        } else if peaks.count > 0 {
            // no face seen: the surface beside the box that most of the ring lies on, until a face shows where the box ends
            support = BoxDetector.aroundLevel(ring, nRing, peaks[0], band)
            supportSeen = true
        } else {
            return BoxDetector.fail(result, Failure.noSupport)
        }
        if top - support < p.minSide {
            return BoxDetector.fail(result, Failure.tooSmall)
        }
        if p.refineWithSides {
            face = 0
            while face < 4 {
                if sideSeen[face] {
                    var d = [Double](repeating: 0, count: sideN[face])
                    var m = 0
                    i = 0
                    while i < sideN[face] {
                        let sy: Double = sideY[face][i]
                        if sy > support + 2 * band && sy < top - 2 * band {
                            d[m] = sideD[face][i]
                            m += 1
                        }
                        i += 1
                    }
                    if m >= 20 {
                        let shift: Double = Stats.median(d, m)
                        if abs(shift) < 0.75 * tolSide {
                            edges[face] += face % 2 == 0 ? shift : -shift
                        }
                    }
                }
                face += 1
            }
            a = edges[0] - edges[1]
            b = edges[2] - edges[3]
        }

        let e = BoxEstimate()
        let cu: Double = (edges[0] + edges[1]) / 2
        let cv: Double = (edges[2] + edges[3]) / 2
        e.cx = cu * cs - cv * sn
        e.cz = cu * sn + cv * cs
        e.theta = theta
        e.a = a
        e.b = b
        e.topY = top
        e.supportY = support
        e.topPoints = n
        e.sidesSeen = seen
        e.supportSeen = supportSeen
        e.topRms = plane[4]
        e.distance = dist
        e.azimuth = atan2(cam2 - e.cz, cam0 - e.cx)
        e.meanConfidence = ang > 0 ? conf / Double(n) : Double.nan
        result.estimate = e
        return result
    }

    private static func fail(_ r: Result, _ why: Failure) -> Result {
        r.failure = why
        return r
    }

    /** The points within `band` of the level `top` that are joined to the column around the seed through cells of a grid. */
    private func grow(_ c: PointCloud, _ seed: [Double], _ top: Double, _ band: Double, _ rho: Double, _ cell0: Double) -> [Int] {
        let reach: Double = params.maxSide
        let X: [Double] = c.x
        let Y: [Double] = c.y
        let Z: [Double] = c.z
        let size: Int = c.size
        let seed0: Double = seed[0]
        let seed2: Double = seed[2]
        var cand = [Int](repeating: 0, count: 1024)
        var n = 0
        var minX: Double = Double.greatestFiniteMagnitude
        var maxX: Double = -Double.greatestFiniteMagnitude
        var minZ: Double = Double.greatestFiniteMagnitude
        var maxZ: Double = -Double.greatestFiniteMagnitude
        var i = 0
        while i < size {
            if abs(Y[i] - top) < band && abs(X[i] - seed0) < reach && abs(Z[i] - seed2) < reach {
                if n == cand.count {
                    cand = jCopyOf(cand, n * 2)
                }
                cand[n] = i
                n += 1
                minX = jMin(minX, X[i])
                maxX = jMax(maxX, X[i])
                minZ = jMin(minZ, Z[i])
                maxZ = jMax(maxZ, Z[i])
            }
            i += 1
        }
        if n == 0 {
            return []
        }
        let cell: Double = jMax(cell0, jMax(maxX - minX, maxZ - minZ) / 600)
        let nx: Int = jInt((maxX - minX) / cell) + 1
        let nz: Int = jInt((maxZ - minZ) / cell) + 1
        var state = [UInt8](repeating: 0, count: nx * nz)  // 0 empty, 1 holds points, 2 reached
        var cellOf = [Int](repeating: 0, count: n)
        var queue = [Int](repeating: 0, count: nx * nz)
        var head = 0
        var tail = 0
        i = 0
        while i < n {
            let k: Int = cand[i]
            let id: Int = jInt((Z[k] - minZ) / cell) * nx + jInt((X[k] - minX) / cell)
            cellOf[i] = id
            if state[id] == 0 {
                state[id] = 1
            }
            if state[id] == 1 && sq(X[k] - seed0) + sq(Z[k] - seed2) < rho * rho {
                state[id] = 2
                queue[tail] = id
                tail += 1
            }
            i += 1
        }
        while head < tail {
            let id: Int = queue[head]
            head += 1
            let ix: Int = id % nx
            let iz: Int = id / nx
            var dz = -1
            while dz <= 1 {
                var dx = -1
                while dx <= 1 {
                    let jx: Int = ix + dx
                    let jz: Int = iz + dz
                    if !(jx < 0 || jz < 0 || jx >= nx || jz >= nz) {
                        let j: Int = jz * nx + jx
                        if state[j] == 1 {
                            state[j] = 2
                            queue[tail] = j
                            tail += 1
                        }
                    }
                    dx += 1
                }
                dz += 1
            }
        }
        var m = 0
        var out = [Int](repeating: 0, count: n)
        i = 0
        while i < n {
            if state[cellOf[i]] == 2 {
                out[m] = cand[i]
                m += 1
            }
            i += 1
        }
        return jCopyOf(out, m)
    }

    /**
     * Where one side of the footprint lies. `across` is the coordinate that grows towards
     * the side (when `upper`) and `along` the one that runs along it. The points are
     * cut into strips of one sample spacing along the side; the outermost point of each strip is
     * a sample of the edge that lies a little inside it: by `inset` on average. The side is
     * put at the median of those samples moved out by that, and their slope along the side is returned in
     * `slope`. The result is the weight of that slope (the number of strips used), 0 when
     * the side has too few strips for one.
     */
    private static func edge(_ across: [Double], _ along: [Double], _ n: Int, _ upper: Bool, _ s: Double, _ inset: [Double], _ slope: inout [Double], _ edges: inout [Double], _ side: Int) -> Double {
        var lo: Double = Double.greatestFiniteMagnitude
        var hi: Double = -Double.greatestFiniteMagnitude
        var i = 0
        while i < n {
            lo = jMin(lo, along[i])
            hi = jMax(hi, along[i])
            i += 1
        }
        let bins: Int = max(1, jInt(((hi - lo) / s).rounded(.up)))
        var outer = [Double](repeating: Double.nan, count: bins)
        var moved = [Double](repeating: 0, count: bins)
        i = 0
        while i < n {
            let k: Int = min(bins - 1, jInt((along[i] - lo) / s))
            let val: Double = across[i]
            let o: Double = outer[k]
            if o.isNaN || (upper ? val > o : val < o) {
                outer[k] = val
                moved[k] = val + (upper ? inset[i] : -inset[i])
            }
            i += 1
        }
        // the strips at both ends see the corners, where the neighbouring sides cut in
        let skip: Int = bins >= 10 ? max(1, bins / 10) : 0
        var xs = [Double](repeating: 0, count: bins)
        var ys = [Double](repeating: 0, count: bins)
        var m = 0
        var strip: Int = skip
        while strip < bins - skip {
            if !outer[strip].isNaN {
                xs[m] = lo + (Double(strip) + 0.5) * s
                ys[m] = moved[strip]
                m += 1
            }
            strip += 1
        }
        if m == 0 {
            var e: Double = upper ? -Double.greatestFiniteMagnitude : Double.greatestFiniteMagnitude
            i = 0
            while i < n {
                e = upper ? jMax(e, across[i]) : jMin(e, across[i])
                i += 1
            }
            edges[side] = e
            return 0
        }
        let median: Double = Stats.median(ys, m)
        edges[side] = median
        if m < 6 {
            return 0
        }
        // the slope by least squares over the strips that are not far off (a dent from missing depth, a stray point)
        let tol: Double = jMax(1.5 * s, 3 * Stats.MAD_TO_SIGMA * Stats.mad(ys, m, median))
        var sx: Double = 0
        var sy: Double = 0
        var sxx: Double = 0
        var sxy: Double = 0
        var used = 0
        i = 0
        while i < m {
            if abs(ys[i] - median) <= tol {
                sx += xs[i]
                sy += ys[i]
                sxx += xs[i] * xs[i]
                sxy += xs[i] * ys[i]
                used += 1
            }
            i += 1
        }
        let count: Double = Double(used)
        let den: Double = count * sxx - sx * sx
        if used < 6 || abs(den) < 1e-12 {
            return 0
        }
        slope[0] = (count * sxy - sx * sy) / den
        return count
    }

    /** The levels that hold many of the heights, the one with the most first: a histogram of 5 mm smoothed over the band. */
    public static func levels(_ ys: [Double], _ n: Int, _ band: Double) -> [Double] {
        if n < 8 {
            return []
        }
        var lo: Double = Double.greatestFiniteMagnitude
        var hi: Double = -Double.greatestFiniteMagnitude
        var i = 0
        while i < n {
            lo = jMin(lo, ys[i])
            hi = jMax(hi, ys[i])
            i += 1
        }
        let bin: Double = 0.005
        let bins: Int = jInt((hi - lo) / bin) + 1
        if bins > 4000 || bins < 1 {
            return []
        }
        var hist = [Int](repeating: 0, count: bins)
        i = 0
        while i < n {
            let h: Int = jInt((ys[i] - lo) / bin)
            // Java stops with an exception for a height outside the histogram: here it is left out
            if h >= 0 && h < bins {
                hist[h] += 1
            }
            i += 1
        }
        // smoothed over a third of the band: a level surface is a narrow heap, an upright face beside it a low plain
        let half: Int = max(1, jRoundInt(band / bin / 3))
        let apart: Int = max(2, jRoundInt(band / bin))
        var smooth = [Int](repeating: 0, count: bins)
        i = 0
        while i < bins {
            var j: Int = max(0, i - half)
            let last: Int = min(bins - 1, i + half)
            while j <= last {
                smooth[i] += hist[j]
                j += 1
            }
            i += 1
        }
        let least: Int = max(8, n / 10)
        var found = [Double](repeating: 0, count: 8)
        var counts = [Int](repeating: 0, count: 8)
        var m = 0
        i = 0
        while i < bins && m < found.count {
            if smooth[i] >= least {
                var peak = true
                var j: Int = max(0, i - apart)
                let last: Int = min(bins - 1, i + apart)
                while j <= last && peak {
                    peak = smooth[j] < smooth[i] || (smooth[j] == smooth[i] && j >= i)
                    j += 1
                }
                if peak {
                    // one level fills a run of equal counts as wide as the smoothing: the level is in its middle
                    var end: Int = i
                    while end + 1 < bins && smooth[end + 1] == smooth[i] {
                        end += 1
                    }
                    let middle: Double = Double(i + end) / 2.0 + 0.5
                    found[m] = aroundLevel(ys, n, lo + middle * bin, band / 2)
                    counts[m] = smooth[i]
                    m += 1
                }
            }
            i += 1
        }
        i = 0
        while i < m {                                  // the fullest first
            var j: Int = i + 1
            while j < m {
                if counts[j] > counts[i] {
                    let t: Int = counts[i]
                    counts[i] = counts[j]
                    counts[j] = t
                    let d: Double = found[i]
                    found[i] = found[j]
                    found[j] = d
                }
                j += 1
            }
            i += 1
        }
        return jCopyOf(found, m)
    }

    private static func nearest(_ levels: [Double], _ to: Double, _ tol: Double) -> Double {
        var best: Double = Double.nan
        for l in levels {
            if abs(l - to) <= tol && (best.isNaN || abs(l - to) < abs(best - to)) {
                best = l
            }
        }
        return best
    }

    private static func aroundLevel(_ ys: [Double], _ n: Int, _ level: Double, _ band: Double) -> Double {
        if n <= 0 {
            return level
        }
        var near = [Double](repeating: 0, count: n)
        var m = 0
        var i = 0
        while i < n {
            if abs(ys[i] - level) <= band {
                near[m] = ys[i]
                m += 1
            }
            i += 1
        }
        return m == 0 ? level : Stats.median(near, m)
    }
}
