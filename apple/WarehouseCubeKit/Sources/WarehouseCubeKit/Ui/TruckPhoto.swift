import Foundation

/** Nothing nearer to the camera than this is drawn, in centimetres. */
private let NEAR: Double = 5

/**
 * Finds out from where a picture of a truck was taken, and draws boxes of a plan into it.
 *
 * PORT: this has no counterpart in the Java program; it belongs to the picture guide of the phone app.
 *
 * Marked in the picture are the four corners of the door opening, whose size and place are known
 * from the truck, and if it can be seen the front wall as well. The camera is the one whose picture
 * of these corners lies closest to the marks. Engine coordinates (see `Coords`), in centimetres;
 * places in the picture in pixels, from its top left corner.
 */
public enum TruckPhoto {

    /** A place in the picture. */
    public struct Spot: Equatable {
        public var x: Double
        public var y: Double

        public init(_ x: Double, _ y: Double) {
            self.x = x
            self.y = y
        }
    }

    /** The inside of a truck and its door opening, which is in the middle and starts at the floor. */
    public struct Room {
        public let length: Double
        public let width: Double
        public let height: Double
        public let doorWidth: Double
        public let doorHeight: Double

        public init(_ length: Double, _ width: Double, _ height: Double, _ doorWidth: Double, _ doorHeight: Double) {
            self.length = length
            self.width = width
            self.height = height
            self.doorWidth = Swift.min(width, doorWidth)
            self.doorHeight = Swift.min(height, doorHeight)
        }

        /** Of a truck document; nil when a size is missing. A door without a size is as large as the inside. */
        public static func of(_ truck: PyDict?) throws -> Room? {
            guard let l = try Docs.num(truck, "length_cm"), let w = try Docs.num(truck, "width_cm"),
                  let h = try Docs.num(truck, "height_cm"), l > 0, w > 0, h > 0 else {
                return nil
            }
            let doorW: Double = try Docs.num(truck, "door_width_cm") ?? 0
            let doorH: Double = try Docs.num(truck, "door_height_cm") ?? 0
            return Room(l, w, h, doorW > 0 ? doorW : w, doorH > 0 ? doorH : h)
        }

        /** The door opening as seen from outside: top left, top right, bottom right, bottom left. */
        public var door: [[Double]] {
            let side: Double = (width - doorWidth) / 2
            return [[length, side, doorHeight], [length, width - side, doorHeight], [length, width - side, 0], [length, side, 0]]
        }

        /** The front wall in the same order. */
        public var front: [[Double]] {
            return [[0, 0, height], [0, width, height], [0, width, 0], [0, 0, 0]]
        }
    }

    /** Where the camera stood, how it was turned, and its focal length in pixels. */
    public struct Camera {
        /** Rows: to the right, down, and ahead in the picture, each in engine coordinates. */
        var turn: [[Double]]
        var place: [Double]
        public internal(set) var focal: Double
        let centre: Spot

        /** A camera at a place that looks at a point, held upright. */
        public static func looking(_ from: [Double], _ at: [Double], _ focal: Double, _ width: Double, _ height: Double) -> Camera {
            let ahead: [Double] = unit(minus(at, from))
            let right: [Double] = unit(cross(ahead, [0, 0, 1]))
            return Camera(turn: [right, cross(ahead, right), ahead], place: from, focal: focal, centre: Spot(width / 2, height / 2))
        }

        public var position: [Double] {
            return place
        }

        /** A point as the camera has it: to the right, down, ahead. */
        func seen(_ p: [Double]) -> [Double] {
            let v: [Double] = minus(p, place)
            return [dot(turn[0], v), dot(turn[1], v), dot(turn[2], v)]
        }

        func picture(_ s: [Double]) -> Spot {
            return Spot(centre.x + focal * s[0] / s[2], centre.y + focal * s[1] / s[2])
        }

        /** Where a point is in the picture; nil when it is not in front of the camera. */
        public func project(_ p: [Double]) -> Spot? {
            let s: [Double] = seen(p)
            return s[2] < NEAR ? nil : picture(s)
        }

        /** A flat shape in the picture, cut off where it passes the camera. Empty: nothing of it is ahead. */
        public func polygon(_ corners: [[Double]]) -> [Spot] {
            let all: [[Double]] = corners.map { seen($0) }
            var kept: [[Double]] = []
            for i in 0..<all.count {
                let a: [Double] = all[i]
                let b: [Double] = all[(i + 1) % all.count]
                if a[2] >= NEAR {
                    kept.append(a)
                }
                if (a[2] >= NEAR) != (b[2] >= NEAR) {
                    let t: Double = (NEAR - a[2]) / (b[2] - a[2])
                    kept.append([a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]), NEAR])
                }
            }
            return kept.count < 2 ? [] : kept.map { picture($0) }
        }
    }

    /** The camera found, and how far its picture of the corners is from the marks: root mean square, as a share of the picture's diagonal. */
    public struct Fit {
        public let camera: Camera
        public let error: Double

        /** The marks do not belong to an opening of this shape: a corner is off, or the size of the door is. */
        public var poor: Bool {
            return error > 0.006
        }
    }

    /** Focal length of the usual phone camera, as on 35 mm film, where the picture does not say it. */
    static let USUAL_FOCAL: Double = 26

    /** Focal length in pixels from the one "as on 35 mm film", which is told by the diagonal. */
    public static func focalPixels(_ film: Double?, _ width: Double, _ height: Double) -> Double {
        let mm: Double = film.map { $0 > 5 && $0 < 400 ? $0 : USUAL_FOCAL } ?? USUAL_FOCAL
        return mm * (width * width + height * height).squareRoot() / 43.2666
    }

    /** Are the four marks in order, each corner turning the same way, as an opening seen from outside. */
    public static func inOrder(_ marks: [Spot]) -> Bool {
        guard marks.count == 4 else {
            return false
        }
        for i in 0..<4 {
            let a: Spot = marks[i]
            let b: Spot = marks[(i + 1) % 4]
            let c: Spot = marks[(i + 2) % 4]
            if (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) <= 1 {
                return false
            }
        }
        return true
    }

    /**
     * The camera from the marked corners. `film`: the focal length the picture tells; `front`: the
     * marks of the front wall, or nil. Nil when the marks are not a door opening seen from outside.
     */
    public static func fit(_ room: Room, _ width: Double, _ height: Double, _ film: Double?, _ door: [Spot], _ front: [Spot]?) -> Fit? {
        guard width > 0, height > 0, inOrder(door), front.map({ inOrder($0) }) ?? true else {
            return nil
        }
        let focal: Double = focalPixels(film, width, height)
        guard var camera = first(room, focal, Spot(width / 2, height / 2), door) else {
            return nil
        }
        let points: [[Double]] = room.door + (front == nil ? [] : room.front)
        let marks: [Spot] = door + (front ?? [])
        let diagonal: Double = (width * width + height * height).squareRoot()
        // a focal length that was told is trusted to a few per cent, the usual one to little
        let trust: Double = film == nil ? 7.5 : 100

        // the misses in thousandths of the diagonal, and how far the focal length is from the one assumed
        func misses(_ c: Camera) -> [Double]? {
            var out: [Double] = []
            for (p, m) in zip(points, marks) {
                guard let at = c.project(p) else {
                    return nil
                }
                out.append((at.x - m.x) / diagonal * 1000)
                out.append((at.y - m.y) / diagonal * 1000)
            }
            out.append(trust * log(c.focal / focal))
            return out
        }
        func sum(_ r: [Double]) -> Double {
            return r.reduce(0) { $0 + $1 * $1 }
        }

        guard var now = misses(camera) else {
            return nil
        }
        var damping: Double = 1e-3
        for _ in 0..<80 {
            // how the misses change with each of: three turns, three moves (metres), the focal length
            var slopes: [[Double]] = []
            for k in 0..<7 {
                var step = [Double](repeating: 0, count: 7)
                step[k] = 1e-5
                guard let r = misses(moved(camera, step)) else {
                    return nil
                }
                slopes.append(zip(r, now).map { ($0 - $1) / 1e-5 })
            }
            var better = false
            for _ in 0..<12 {
                var m: [[Double]] = []
                for i in 0..<7 {
                    var row: [Double] = (0..<7).map { j in dot(slopes[i], slopes[j]) }
                    row[i] += damping * (row[i] + 1e-6)
                    row.append(-dot(slopes[i], now))
                    m.append(row)
                }
                if let step = solve(m) {
                    let next: Camera = moved(camera, step)
                    if let r = misses(next), sum(r) < sum(now) {
                        better = sum(now) - sum(r) > 1e-10
                        camera = next
                        now = r
                        damping = Swift.max(1e-9, damping / 5)
                        break
                    }
                }
                damping *= 6
            }
            if !better {
                break
            }
        }
        guard camera.place[0] > room.length, camera.place.allSatisfy({ $0.isFinite }) else {
            return nil
        }
        let off: Double = sum(Array(now.dropLast())) / Double(marks.count)
        return Fit(camera: camera, error: off.squareRoot() / 1000)
    }

    /** A camera from the door alone, by the way a plane is mapped into a picture. */
    private static func first(_ room: Room, _ focal: Double, _ centre: Spot, _ door: [Spot]) -> Camera? {
        // (y, z) in metres to (right, down) for one ahead
        var m: [[Double]] = []
        for (p, mark) in zip(room.door, door) {
            let y: Double = p[1] / 100
            let z: Double = p[2] / 100
            let u: Double = (mark.x - centre.x) / focal
            let v: Double = (mark.y - centre.y) / focal
            m.append([y, z, 1, 0, 0, 0, -u * y, -u * z, u])
            m.append([0, 0, 0, y, z, 1, -v * y, -v * z, v])
        }
        guard let h = solve(m) else {
            return nil
        }
        let across: [Double] = [h[0], h[3], h[6]]
        let up: [Double] = [h[1], h[4], h[7]]
        let size: Double = (length(across) + length(up)) / 2
        guard size > 1e-9 else {
            return nil
        }
        // the two directions made square to each other, each giving way by the same
        let a: [Double] = unit(across)
        let b: [Double] = unit(up)
        let p: [Double] = unit(zip(a, b).map { $0 + $1 })
        let q: [Double] = unit(minus(a, b))
        let y: [Double] = zip(p, q).map { ($0 + $1) / 2.0.squareRoot() }
        let z: [Double] = zip(p, q).map { ($0 - $1) / 2.0.squareRoot() }
        let x: [Double] = cross(y, z)
        guard (x + y + z).allSatisfy({ $0.isFinite }) else {
            return nil
        }
        let turn: [[Double]] = (0..<3).map { [x[$0], y[$0], z[$0]] }
        let away: [Double] = [h[2] / size * 100, h[5] / size * 100, 1 / size * 100]
        // the point (length, 0, 0) is seen at `away`
        var place: [Double] = [room.length, 0, 0]
        for i in 0..<3 {
            place[i] -= turn[0][i] * away[0] + turn[1][i] * away[1] + turn[2][i] * away[2]
        }
        return Camera(turn: turn, place: place, focal: focal, centre: centre)
    }

    /** The camera turned a little about its own axes, moved, and with another focal length. */
    private static func moved(_ c: Camera, _ step: [Double]) -> Camera {
        var out: Camera = c
        let angle: Double = length([step[0], step[1], step[2]])
        if angle > 0 {
            let k: [Double] = [step[0] / angle, step[1] / angle, step[2] / angle]
            let s: Double = sin(angle)
            let t: Double = 1 - cos(angle)
            // the columns of the old rotation, each turned
            for i in 0..<3 {
                let v: [Double] = [c.turn[0][i], c.turn[1][i], c.turn[2][i]]
                let kv: [Double] = cross(k, v)
                let kd: Double = dot(k, v)
                for j in 0..<3 {
                    out.turn[j][i] = v[j] * (1 - t) + kv[j] * s + k[j] * kd * t
                }
            }
        }
        for i in 0..<3 {
            out.place[i] += step[3 + i] * 100
        }
        out.focal = c.focal * exp(Swift.max(-1, Swift.min(1, step[6])))
        return out
    }

    // ------------------------------------------------------------------ boxes

    /** Which side of a box: the one toward the doors, a side wall's, the upper one, or another. */
    public enum Side {
        case rear
        case side
        case top
        case other
    }

    /** A side of a box that faces the camera, as it lies in the picture. */
    public struct Face {
        public let side: Side
        public let points: [Spot]
    }

    /** The sides of a box that face the camera. */
    public static func faces(_ camera: Camera, _ b: Coords.Box) -> [Face] {
        let x0: Double = b.x, x1: Double = b.x + b.l
        let y0: Double = b.y, y1: Double = b.y + b.w
        let z0: Double = b.z, z1: Double = b.z + b.h
        let c: [Double] = camera.place
        var out: [Face] = []
        func add(_ side: Side, _ shown: Bool, _ corners: [[Double]]) {
            if shown {
                let points: [Spot] = camera.polygon(corners)
                if points.count > 2 {
                    out.append(Face(side: side, points: points))
                }
            }
        }
        add(.other, c[0] < x0, [[x0, y0, z0], [x0, y1, z0], [x0, y1, z1], [x0, y0, z1]])
        add(.other, c[2] < z0, [[x0, y0, z0], [x1, y0, z0], [x1, y1, z0], [x0, y1, z0]])
        add(.side, c[1] < y0, [[x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1]])
        add(.side, c[1] > y1, [[x0, y1, z0], [x1, y1, z0], [x1, y1, z1], [x0, y1, z1]])
        add(.top, c[2] > z1, [[x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1]])
        add(.rear, c[0] > x1, [[x1, y0, z0], [x1, y1, z0], [x1, y1, z1], [x1, y0, z1]])
        return out
    }

    /** The boxes from the farthest to the nearest, so that the later one is drawn over the earlier. */
    public static func farFirst(_ camera: Camera, _ boxes: [Coords.Box]) -> [Int] {
        let c: [Double] = camera.place
        let away: [Double] = boxes.map { b in
            let dx: Double = Swift.max(b.x - c[0], 0, c[0] - b.x - b.l)
            let dy: Double = Swift.max(b.y - c[1], 0, c[1] - b.y - b.w)
            let dz: Double = Swift.max(b.z - c[2], 0, c[2] - b.z - b.h)
            return dx * dx + dy * dy + dz * dz
        }
        return Array(boxes.indices).sorted { away[$0] == away[$1] ? $0 < $1 : away[$0] > away[$1] }
    }

    /** The box of a placement. */
    public static func box(_ p: PyDict) throws -> Coords.Box {
        return Coords.Box(try Vals.num(p, "x"), try Vals.num(p, "y"), try Vals.num(p, "z"),
                          try Vals.num(p, "l"), try Vals.num(p, "w"), try Vals.num(p, "h"))
    }

    /** The edges of the inside: the front wall, the door opening, and the four long edges between them. */
    public static func outline(_ camera: Camera, _ room: Room) -> [[Spot]] {
        var out: [[Spot]] = [camera.polygon(room.front), camera.polygon(room.door)]
        for p in room.front {
            out.append(camera.polygon([p, [room.length, p[1], p[2]]]))
        }
        return out.filter { $0.count > 1 }
    }
}

// ---------------------------------------------------------------------- sums

private func dot(_ a: [Double], _ b: [Double]) -> Double {
    var s: Double = 0
    for i in 0..<a.count {
        s += a[i] * b[i]
    }
    return s
}

private func minus(_ a: [Double], _ b: [Double]) -> [Double] {
    return zip(a, b).map { $0 - $1 }
}

private func cross(_ a: [Double], _ b: [Double]) -> [Double] {
    return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

private func length(_ a: [Double]) -> Double {
    return dot(a, a).squareRoot()
}

private func unit(_ a: [Double]) -> [Double] {
    let n: Double = length(a)
    return a.map { $0 / n }
}

/** Linear equations, each row with its right side at the end; nil when they have no single answer. */
private func solve(_ rows: [[Double]]) -> [Double]? {
    var m: [[Double]] = rows
    let n: Int = m.count
    for i in 0..<n {
        var best: Int = i
        for r in i..<n where abs(m[r][i]) > abs(m[best][i]) {
            best = r
        }
        if !(abs(m[best][i]) > 1e-14) {
            return nil
        }
        m.swapAt(i, best)
        for r in 0..<n where r != i {
            let k: Double = m[r][i] / m[i][i]
            if k != 0 {
                for j in i...n {
                    m[r][j] -= k * m[i][j]
                }
            }
        }
    }
    return (0..<n).map { m[$0][n] / m[$0][$0] }
}
