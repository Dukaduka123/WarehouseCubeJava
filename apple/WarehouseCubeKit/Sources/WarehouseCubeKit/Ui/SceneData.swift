import Foundation

/**
 * Plain data for the 3D view: its two colour themes, the floor-grid spacing and the text
 * labels. No rendering in here.
 */
public enum SceneData {

    /** The colours of the scene in one theme. Colours are written as `#rrggbb`. */
    public final class SceneTheme {
        public let background: String
        public let floor: String
        public let wall: String
        public let wallOpacity: Double
        public let frame: String
        public let grid: String
        public let gridMajor: String
        public let edge: String
        public let edgeOpacity: Double
        public let label: String
        public let dark: Bool

        public init(_ background: String, _ floor: String, _ wall: String, _ wallOpacity: Double, _ frame: String, _ grid: String,
                    _ gridMajor: String, _ edge: String, _ edgeOpacity: Double, _ label: String, _ dark: Bool) {
            self.background = background
            self.floor = floor
            self.wall = wall
            self.wallOpacity = wallOpacity
            self.frame = frame
            self.grid = grid
            self.gridMajor = gridMajor
            self.edge = edge
            self.edgeOpacity = edgeOpacity
            self.label = label
            self.dark = dark
        }

        /** The same theme with another opacity of the walls (1 for solid walls). */
        public func withWallOpacity(_ opacity: Double) -> SceneTheme {
            return SceneTheme(background, floor, wall, opacity, frame, grid, gridMajor, edge, edgeOpacity, label, dark)
        }

        public func equals(_ o: SceneTheme?) -> Bool {
            guard let t = o else {
                return false
            }
            let texts: Bool = background == t.background && floor == t.floor && wall == t.wall && frame == t.frame
            let lines: Bool = grid == t.grid && gridMajor == t.gridMajor && edge == t.edge && label == t.label
            return texts && lines && wallOpacity == t.wallOpacity && edgeOpacity == t.edgeOpacity && dark == t.dark
        }
    }

    public static let LIGHT: SceneTheme = SceneTheme(
        "#eef1f5", "#d5dbe4", "#c3cbd7", 0.42, "#6b7789", "#b9c1cd", "#8e99a8", "#0f1722", 0.55, "#131c2b", false)
    public static let DARK: SceneTheme = SceneTheme(
        "#0d1420", "#1b2638", "#26344b", 0.5, "#7b8aa3", "#2c3a52", "#4a5b78", "#05080d", 0.8, "#e4e9f1", true)

    /** The scene colours of a theme, `"light"` or `"dark"`. */
    public static func sceneTheme(_ theme: String?) -> SceneTheme {
        return theme == "dark" ? DARK : LIGHT
    }

    /** A text label anchored to a point of the trailer (engine centimetres). */
    public final class SceneTag {
        public let key: String
        public let x: Double
        public let y: Double
        public let z: Double
        public let text: String
        public let strong: Bool

        public init(_ key: String, _ x: Double, _ y: Double, _ z: Double, _ text: String, _ strong: Bool) {
            self.key = key
            self.x = x
            self.y = y
            self.z = z
            self.text = text
            self.strong = strong
        }

        public func equals(_ o: SceneTag?) -> Bool {
            guard let t = o else {
                return false
            }
            let place: Bool = jCompare(x, t.x) == 0 && jCompare(y, t.y) == 0 && jCompare(z, t.z) == 0
            return place && key == t.key && text == t.text && strong == t.strong
        }
    }

    /** Step of the floor grid and of its distance markers. */
    public final class GridSteps {
        public let minor: Double
        public let major: Double

        public init(_ minor: Double, _ major: Double) {
            self.minor = minor
            self.major = major
        }
    }

    /** Step of the floor grid and of its distance markers, for the user's unit. */
    public static func gridSteps(_ unit: String, _ length: Double) -> GridSteps {
        if unit == "in" || unit == "ft" {
            let foot: Double = 30.48
            let times: Double = length > 900 ? 8 : length > 400 ? 4 : 2
            return GridSteps(foot, foot * times)
        }
        return GridSteps(50, length > 900 ? 200 : 100)
    }

    /** The distances from the front wall at which the grid has a heavier line. */
    public static func gridMarks(_ length: Double, _ minor: Double, _ major: Double) throws -> JList<Double> {
        let marks = JList<Double>()
        var k: Int = 1
        while Double(k) * minor < length - 1e-6 {
            let x: Double = Double(k) * minor
            let nearest: Double = try Js.round(x / major)
            if abs(x / major - nearest) < 1e-6 {
                marks.add(x)
            }
            k += 1
        }
        return marks
    }

    /** Labels of the trailer itself: which end is which, and distances from the front wall. */
    public static func trailerTags(_ trailer: PyDict, _ unit: String, _ markers: Bool) throws -> JList<SceneTag> {
        let length: Double = try Docs.num(trailer, "length_cm", Double.nan)
        let width: Double = try Docs.num(trailer, "width_cm", Double.nan)
        let height: Double = try Docs.num(trailer, "height_cm", Double.nan)
        let tags = JList<SceneTag>()
        tags.add(SceneTag("front", 0, width / 2, height + 16, "Front wall (cab)", true))
        tags.add(SceneTag("rear", length, width / 2, height + 16, "Rear doors", true))
        if markers {
            let steps: GridSteps = gridSteps(unit, length)
            let decimals: Int = unit == "m" ? 1 : 0
            for x in try gridMarks(length, steps.minor, steps.major) {
                if length - x > steps.major * 0.45 {
                    let words: String = try Units.formatLength(x, unit, true, decimals)
                    tags.add(SceneTag("m" + (try Js.str(x)), x, -24, 0, words, false))
                }
            }
            let places: Int = unit == "m" ? 2 : unit == "ft" ? 1 : 0
            let whole: String = try Units.formatLength(length, unit, true, places)
            tags.add(SceneTag("len", length, -24, 0, whole, false))
        }
        // what is built into the body is named, so a grey block is never mistaken for freight
        let structures: JList<PyDict> = try trailer.get("structures") == nil ? JList<PyDict>() : Docs.maps(trailer, "structures")
        for i in 0..<structures.size() {
            let s: PyDict = structures.get(i)
            let x: Double = try Docs.num(s, "x_cm", 0) + Docs.num(s, "length_cm", 0) / 2
            let y: Double = try Docs.num(s, "y_cm", 0) + Docs.num(s, "width_cm", 0) / 2
            let z: Double = try Docs.num(s, "z_cm", 0) + Docs.num(s, "height_cm", 0) + 10
            // PORT: a structure of an unknown kind without a name has no words (null in the Java, drawn as an empty label)
            let name: String? = try Structures.structureName(s)
            tags.add(SceneTag("s" + String(i), x, y, z, name ?? "", false))
        }
        return tags
    }

    /** The cells of the picture that holds the labels printed on the freight. */
    public final class AtlasLayout {
        public let cellW: Int
        public let cellH: Int
        public let cols: Int
        public let rows: Int

        public init(_ cellW: Int, _ cellH: Int, _ cols: Int, _ rows: Int) {
            self.cellW = cellW
            self.cellH = cellH
            self.cols = cols
            self.rows = rows
        }
    }

    /** How big a label cell is, and how many per row: fewer pixels each when there are very many SKUs. */
    public static func atlasLayout(_ count: Int) -> AtlasLayout {
        let cellW: Int = count <= 256 ? 256 : count <= 1024 ? 128 : 96
        let cellH: Int = cellW / 4
        let side: Double = (Double(Swift.max(1, count)) / 4.0).squareRoot()
        let cols: Int = Swift.max(4, jInt(side.rounded(.up)))
        let down: Double = (Double(count) / Double(cols)).rounded(.up)
        return AtlasLayout(cellW, cellH, cols, Swift.max(1, jInt(down)))
    }

    /** A stretch of the floor: where it starts (from the front wall) and how long it is. */
    public final class FreeRegion {
        public let x: Double
        public let length: Double

        public init(_ x: Double, _ length: Double) {
            self.x = x
            self.length = length
        }

        public func equals(_ o: FreeRegion?) -> Bool {
            guard let f = o else {
                return false
            }
            return jCompare(x, f.x) == 0 && jCompare(length, f.length) == 0
        }
    }

    /**
     * The clear length at the doors: from where the load ends to the rear of the body.
     * Nil when there is none worth showing.
     */
    public static func freeRegion(_ trailer: PyDict, _ loadLength: Double) throws -> FreeRegion? {
        let total: Double = try Docs.num(trailer, "length_cm", Double.nan)
        let end: Double = jMax(0, jMin(total, loadLength))
        let length: Double = total - end
        return length > 1 ? FreeRegion(end, length) : nil
    }

    public static func freeTag(_ trailer: PyDict, _ loadLength: Double, _ unit: String) throws -> JList<SceneTag> {
        guard let free = try freeRegion(trailer, loadLength) else {
            return JList<SceneTag>()
        }
        let y: Double = try Docs.num(trailer, "width_cm", Double.nan) / 2
        let words: String = try "Free at the doors: " + Units.formatLength(free.length, unit)
        return JList<SceneTag>.of(SceneTag("free", free.x + free.length / 2, y, 2, words, true))
    }

    /** Distances of one box (a placement: x, y, z, l, w, h) from the front wall, the left wall and the floor. */
    public static func boxTags(_ box: PyDict, _ unit: String) throws -> JList<SceneTag> {
        let tags = JList<SceneTag>()
        let z: Double = 0.8
        let bx: Double = try Docs.num(box, "x", 0)
        let by: Double = try Docs.num(box, "y", 0)
        let bz: Double = try Docs.num(box, "z", 0)
        let l: Double = try Docs.num(box, "l", 0)
        let w: Double = try Docs.num(box, "w", 0)
        if bx > 0.5 {
            tags.add(SceneTag("bx", bx / 2, by + w / 2, z, try Units.formatLength(bx, unit), false))
        }
        if by > 0.5 {
            tags.add(SceneTag("by", bx + l / 2, by / 2, z, try Units.formatLength(by, unit), false))
        }
        if bz > 0.5 {
            tags.add(SceneTag("bz", bx + l, by, bz / 2, try Units.formatLength(bz, unit), false))
        }
        return tags
    }
}
