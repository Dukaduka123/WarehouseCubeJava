import Foundation

/**
 * Triangles ready to be drawn: what JavaFX's `TriangleMesh` is to the Java program.
 *
 * Points are in the trailer's own axes and centimetres. The corners of a triangle go around
 * counter-clockwise as seen from its front. There are no normals: every colour is final (see
 * `Shade`), so the mesh is drawn without light.
 */
public final class Mesh {
    /** x, y, z of every point. */
    public var points: [Float] = []
    /** u, v of every texture point: 0..1 across, and down from the top of the picture. */
    public var texCoords: [Float] = []
    /** For every triangle: point, texture point, point, texture point, point, texture point. */
    public var faces: [Int32] = []

    public init() {
    }

    /** Number of triangles. */
    public func triangles() -> Int {
        return faces.count / 6
    }

    /**
     * The same triangles with one number per corner, as `SCNGeometry` wants them: a vertex for
     * every pair of point and texture point that occurs.
     */
    // PORT: not in the Java, whose mesh numbers points and texture points apart.
    public func vertices() -> Vertices {
        var places: [Float] = []
        var uvs: [Float] = []
        var indices: [Int32] = []
        indices.reserveCapacity(faces.count / 2)
        var known: [Int64: Int32] = [:]
        var f: Int = 0
        while f + 1 < faces.count {
            let p: Int = Int(faces[f])
            let t: Int = Int(faces[f + 1])
            let key: Int64 = (Int64(p) << 32) | Int64(t)
            if let at = known[key] {
                indices.append(at)
            } else {
                let at = Int32(places.count / 3)
                known[key] = at
                places.append(points[p * 3])
                places.append(points[p * 3 + 1])
                places.append(points[p * 3 + 2])
                uvs.append(texCoords[t * 2])
                uvs.append(texCoords[t * 2 + 1])
                indices.append(at)
            }
            f += 2
        }
        return Vertices(places, uvs, indices)
    }

    /** Vertices (x, y, z and u, v of each) and the three vertex numbers of every triangle. */
    public final class Vertices {
        public let points: [Float]
        public let texCoords: [Float]
        public let indices: [Int32]

        init(_ points: [Float], _ texCoords: [Float], _ indices: [Int32]) {
            self.points = points
            self.texCoords = texCoords
            self.indices = indices
        }
    }
}

/**
 * Builds the triangles of the 3D view: many boxes, lines or flat pieces gathered into one
 * mesh, so that a load of thousands of units is a handful of things to draw.
 *
 * Everything is in the trailer's own centimetres. A box is drawn with a rim along the
 * edges of every side, which is its outline; a line is a thin bar; a line on the floor is a
 * flat strip. Colours come from a `Palette` (one cell per triangle) or from the
 * material the mesh is given.
 */
// PORT: the points, texture points and triangles gathered here, and the corner tables, are Swift
// arrays and not JLists: a big load has hundreds of thousands of them and they stay inside.
public final class Geometry {
    /** Corner numbers of the six sides (+x, -x, +y, -y, +z, -z), going around as seen from outside. A corner is dx + 2 dy + 4 dz. */
    static let SIDES: [[Int]] = [[1, 3, 7, 5], [0, 4, 6, 2], [2, 6, 7, 3], [0, 1, 5, 4], [4, 5, 7, 6], [0, 2, 3, 1]]
    /** The twelve edges of a box as pairs of corner numbers. */
    static let EDGE_PAIRS: [[Int]] = [[0, 1], [1, 3], [3, 2], [2, 0], [4, 5], [5, 7], [7, 6], [6, 4], [0, 4], [1, 5], [2, 6], [3, 7]]
    /** Each corner of a side moves along both sides that meet in it. */
    private static let ALONG: [[Int]] = [[1, 3], [0, 2], [3, 1], [2, 0]]
    private static let RING: [[Double]] = [[1, 1], [-1, 1], [-1, -1], [1, -1]]
    /** Triangles of a box with outlines, and of one without. */
    public static let TRIANGLES_OUTLINED: Int = 60
    public static let TRIANGLES_PLAIN: Int = 12
    public static let TRIANGLES_RIMS: Int = 48

    private var pts: [Float] = []
    private var tex: [Float] = []
    private var tris: [Int32] = []
    private let cells = JMap<Int, Int>()
    private var cellsOf: Palette? = nil

    public init() {
    }

    /** Number of triangles so far. */
    public func triangles() -> Int {
        return tris.count / 6
    }

    /** Number of points so far. */
    public func pointCount() -> Int {
        return pts.count / 3
    }

    public func isEmpty() -> Bool {
        return tris.isEmpty
    }

    private func point(_ x: Double, _ y: Double, _ z: Double) -> Int {
        pts.append(Float(x))
        pts.append(Float(y))
        pts.append(Float(z))
        return pts.count / 3 - 1
    }

    @discardableResult
    private func texture(_ u: Float, _ v: Float) -> Int {
        tex.append(u)
        tex.append(v)
        return tex.count / 2 - 1
    }

    private func cell(_ palette: Palette, _ row: Int, _ column: Int) -> Int {
        if cellsOf !== palette {
            cells.clear()
            cellsOf = palette
        }
        let key: Int = row * Palette.WIDTH + column
        if let known = cells.get(key) {
            return known
        }
        let t: Int = texture(palette.u(column), palette.v(row))
        cells.put(key, t)
        return t
    }

    /** The one texture point of a mesh that takes its colour from its material. */
    private func flat() -> Int {
        if tex.isEmpty {
            texture(0.5, 0.5)
        }
        return 0
    }

    private func tri(_ a: Int, _ b: Int, _ c: Int, _ t: Int) {
        tri(a, t, b, t, c, t)
    }

    private func tri(_ a: Int, _ ta: Int, _ b: Int, _ tb: Int, _ c: Int, _ tc: Int) {
        tris.append(Int32(truncatingIfNeeded: a))
        tris.append(Int32(truncatingIfNeeded: ta))
        tris.append(Int32(truncatingIfNeeded: b))
        tris.append(Int32(truncatingIfNeeded: tb))
        tris.append(Int32(truncatingIfNeeded: c))
        tris.append(Int32(truncatingIfNeeded: tc))
    }

    private func quad(_ a: Int, _ b: Int, _ c: Int, _ d: Int, _ t: Int) {
        tri(a, b, c, t)
        tri(a, c, d, t)
    }

    /** Corner `i` of a box: dx + 2 dy + 4 dz. */
    private static func corner(_ i: Int, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) -> [Double] {
        let cx: Double = x + Double(i & 1) * l
        let cy: Double = y + Double((i >> 1) & 1) * w
        let cz: Double = z + Double((i >> 2) & 1) * h
        return [cx, cy, cz]
    }

    private func corners(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) -> [Int] {
        var c: [Int] = []
        c.reserveCapacity(8)
        for i in 0..<8 {
            let p: [Double] = Geometry.corner(i, x, y, z, l, w, h)
            c.append(point(p[0], p[1], p[2]))
        }
        return c
    }

    /** The four points of a side moved inward by the width of the rim. */
    private func inner(_ c: [Int], _ side: [Int], _ rim: Double) -> [Int] {
        var q: [[Double]] = []
        q.reserveCapacity(4)
        for k in 0..<4 {
            let at: Int = c[side[k]] * 3
            q.append([Double(pts[at]), Double(pts[at + 1]), Double(pts[at + 2])])
        }
        let la: Double = Geometry.dist(q[0], q[1])
        let lb: Double = Geometry.dist(q[0], q[3])
        let e: Double = jMin(rim, jMin(la, lb) * 0.45)
        let fa: Double = la > 0 ? e / la : 0
        let fb: Double = lb > 0 ? e / lb : 0
        var inside: [Int] = []
        inside.reserveCapacity(4)
        // each corner moves along both sides that meet in it
        for k in 0..<4 {
            let from: [Double] = q[k]
            let to: [Double] = q[Geometry.ALONG[k][0]]
            let up: [Double] = q[Geometry.ALONG[k][1]]
            let px: Double = from[0] + fa * (to[0] - from[0]) + fb * (up[0] - from[0])
            let py: Double = from[1] + fa * (to[1] - from[1]) + fb * (up[1] - from[1])
            let pz: Double = from[2] + fa * (to[2] - from[2]) + fb * (up[2] - from[2])
            inside.append(point(px, py, pz))
        }
        return inside
    }

    private static func dist(_ a: [Double], _ b: [Double]) -> Double {
        let dx: Double = a[0] - b[0]
        let dy: Double = a[1] - b[1]
        let dz: Double = a[2] - b[2]
        return (dx * dx + dy * dy + dz * dz).squareRoot()
    }

    /**
     * A box in the colours of a palette row.
     *
     * - `faceColumn`: first of the six columns for the sides (`Palette.FACE` or `Palette.GLASS`)
     * - `edgeColumn`: first of the six columns for the outline
     * - `rim`: width of the outline in centimetres; 0 or less draws no outline
     */
    public func box(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double, _ palette: Palette, _ row: Int,
                    _ faceColumn: Int, _ edgeColumn: Int, _ rim: Double) {
        let c: [Int] = corners(x, y, z, l, w, h)
        for s in 0..<6 {
            let side: [Int] = Geometry.SIDES[s]
            let face: Int = cell(palette, row, faceColumn + s)
            if rim <= 0 {
                quad(c[side[0]], c[side[1]], c[side[2]], c[side[3]], face)
                continue
            }
            let edge: Int = cell(palette, row, edgeColumn + s)
            let inside: [Int] = inner(c, side, rim)
            for k in 0..<4 {
                let n: Int = (k + 1) % 4
                quad(c[side[k]], c[side[n]], inside[n], inside[k], edge)
            }
            quad(inside[0], inside[1], inside[2], inside[3], face)
        }
    }

    /** The outline of a box alone: a rim along the edges of every side, nothing in between. */
    public func boxRims(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double, _ rim: Double) {
        let t: Int = flat()
        let c: [Int] = corners(x, y, z, l, w, h)
        for side in Geometry.SIDES {
            let inside: [Int] = inner(c, side, rim)
            for k in 0..<4 {
                let n: Int = (k + 1) % 4
                quad(c[side[k]], c[side[n]], inside[n], inside[k], t)
            }
        }
    }

    /** A box in the colour of its material. */
    public func solid(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) {
        let t: Int = flat()
        let c: [Int] = corners(x, y, z, l, w, h)
        for side in Geometry.SIDES {
            quad(c[side[0]], c[side[1]], c[side[2]], c[side[3]], t)
        }
    }

    /** One side of a box in the colour of its material: 0..5 for +x, -x, +y, -y, +z, -z. */
    public func side(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double, _ which: Int) {
        let t: Int = flat()
        let c: [Int] = corners(x, y, z, l, w, h)
        let side: [Int] = Geometry.SIDES[which]
        quad(c[side[0]], c[side[1]], c[side[2]], c[side[3]], t)
    }

    private func point(_ p: JList<Double>) -> Int {
        return point(p[0], p[1], p[2])
    }

    /** A flat piece with four corners, seen from the side on which they go around counter-clockwise. */
    public func sheet(_ a: JList<Double>, _ b: JList<Double>, _ c: JList<Double>, _ d: JList<Double>) {
        let t: Int = flat()
        let pa: Int = point(a)
        let pb: Int = point(b)
        let pc: Int = point(c)
        let pd: Int = point(d)
        quad(pa, pb, pc, pd, t)
    }

    /** A straight line from a to b as a bar of the given thickness. */
    public func line(_ ax: Double, _ ay: Double, _ az: Double, _ bx: Double, _ by: Double, _ bz: Double, _ thickness: Double) {
        var dx: Double = bx - ax
        var dy: Double = by - ay
        var dz: Double = bz - az
        let n: Double = (dx * dx + dy * dy + dz * dz).squareRoot()
        if n == 0 {
            return
        }
        dx /= n
        dy /= n
        dz /= n
        // two directions across the line
        var ux: Double
        var uy: Double
        var uz: Double
        if abs(dz) < 0.9 {
            ux = dy
            uy = -dx
            uz = 0
        } else {
            ux = 0
            uy = dz
            uz = -dy
        }
        let un: Double = (ux * ux + uy * uy + uz * uz).squareRoot()
        ux /= un
        uy /= un
        uz /= un
        let vx: Double = dy * uz - dz * uy
        let vy: Double = dz * ux - dx * uz
        let vz: Double = dx * uy - dy * ux
        let r: Double = thickness / 2
        let t: Int = flat()
        var start: [Int] = []
        var end: [Int] = []
        for k in 0..<4 {
            let p: Double = Geometry.RING[k][0]
            let q: Double = Geometry.RING[k][1]
            let ox: Double = (p * ux + q * vx) * r
            let oy: Double = (p * uy + q * vy) * r
            let oz: Double = (p * uz + q * vz) * r
            start.append(point(ax + ox, ay + oy, az + oz))
            end.append(point(bx + ox, by + oy, bz + oz))
        }
        for k in 0..<4 {
            let m: Int = (k + 1) % 4
            quad(start[k], start[m], end[m], end[k], t)
        }
    }

    /** A line of dashes from a to b: `dash` long with `gap` between them. */
    public func dashed(_ ax: Double, _ ay: Double, _ az: Double, _ bx: Double, _ by: Double, _ bz: Double, _ thickness: Double,
                       _ dash: Double, _ gap: Double) {
        let dx: Double = bx - ax
        let dy: Double = by - ay
        let dz: Double = bz - az
        let n: Double = (dx * dx + dy * dy + dz * dz).squareRoot()
        if n == 0 {
            return
        }
        var at: Double = 0
        while at < n {
            let to: Double = jMin(n, at + dash)
            let sx: Double = ax + dx * at / n
            let sy: Double = ay + dy * at / n
            let sz: Double = az + dz * at / n
            let ex: Double = ax + dx * to / n
            let ey: Double = ay + dy * to / n
            let ez: Double = az + dz * to / n
            line(sx, sy, sz, ex, ey, ez, thickness)
            at += dash + gap
        }
    }

    /** A line lying flat at one height, as a strip of the given width. */
    public func strip(_ ax: Double, _ ay: Double, _ bx: Double, _ by: Double, _ z: Double, _ width: Double) {
        let dx: Double = bx - ax
        let dy: Double = by - ay
        let n: Double = (dx * dx + dy * dy).squareRoot()
        if n == 0 {
            return
        }
        let ox: Double = -dy / n * width / 2
        let oy: Double = dx / n * width / 2
        let t: Int = flat()
        let pa: Int = point(ax - ox, ay - oy, z)
        let pb: Int = point(bx - ox, by - oy, z)
        let pc: Int = point(bx + ox, by + oy, z)
        let pd: Int = point(ax + ox, ay + oy, z)
        quad(pa, pb, pc, pd, t)
    }

    /** The twelve edges of a box as bars. */
    public func boxEdges(_ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double, _ thickness: Double) {
        for e in Geometry.EDGE_PAIRS {
            let a: [Double] = Geometry.corner(e[0], x, y, z, l, w, h)
            let b: [Double] = Geometry.corner(e[1], x, y, z, l, w, h)
            line(a[0], a[1], a[2], b[0], b[1], b[2], thickness)
        }
    }

    /**
     * A flat piece that shows a part of a picture: the corners go around counter-clockwise
     * starting at the lower left of the picture part, which runs from (u0, v0) at its top left
     * to (u1, v1) at its bottom right.
     */
    public func picture(_ a: JList<Double>, _ b: JList<Double>, _ c: JList<Double>, _ d: JList<Double>,
                        _ u0: Float, _ v0: Float, _ u1: Float, _ v1: Float) {
        let pa: Int = point(a)
        let pb: Int = point(b)
        let pc: Int = point(c)
        let pd: Int = point(d)
        let ta: Int = texture(u0, v1)
        let tb: Int = texture(u1, v1)
        let tc: Int = texture(u1, v0)
        let td: Int = texture(u0, v0)
        tri(pa, ta, pb, tb, pc, tc)
        tri(pa, ta, pc, tc, pd, td)
    }

    /** The points gathered so far: x, y, z of each. */
    public func points() -> [Float] {
        return pts
    }

    /** The triangles gathered so far: point and texture number of each of the three corners. */
    public func faces() -> [Int32] {
        return tris
    }

    /** The mesh of everything gathered so far. */
    public func mesh() -> Mesh {
        let mesh = Mesh()
        fill(mesh)
        return mesh
    }

    /** Put everything gathered so far into an existing mesh, replacing what it held. */
    public func fill(_ mesh: Mesh) {
        if tex.isEmpty {
            texture(0.5, 0.5)
        }
        mesh.points = pts
        mesh.texCoords = tex
        mesh.faces = tris
    }
}
