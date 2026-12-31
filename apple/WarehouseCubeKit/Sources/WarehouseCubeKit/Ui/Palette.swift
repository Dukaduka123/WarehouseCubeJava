import Foundation

/**
 * The colours of the freight as one small picture: a row per colour, and in the row the
 * shade of each side of a box under the light of the scene. Every box of a load is then drawn
 * from one picture, whatever the number of boxes or colours.
 *
 * Columns of a row: `FACE` + side for the six sides, `EDGE` + side for the
 * outline along the rim of a side, `GLASS` + side and `GLASS_EDGE` + side for the
 * same on see-through boxes. Sides are numbered +x, -x, +y, -y, +z, -z.
 */
public final class Palette {
    /** Columns of the picture. */
    public static let WIDTH: Int = 32
    public static let FACE: Int = 0
    public static let EDGE: Int = 6
    public static let GLASS: Int = 12
    public static let GLASS_EDGE: Int = 18
    /** How see-through a see-through box is. */
    public static let GLASS_OPACITY: Double = 0.5

    static let NORMALS: JList<JList<Double>> = JList<JList<Double>>.of(
        JList<Double>.of(1, 0, 0), JList<Double>.of(-1, 0, 0), JList<Double>.of(0, 1, 0),
        JList<Double>.of(0, -1, 0), JList<Double>.of(0, 0, 1), JList<Double>.of(0, 0, -1))

    private let edge: Int
    private let edgeOpacity: Double
    private let glassOpacity: Double
    private let rows = JMap<String, Int>()
    private var pixels: [UInt32]
    private var rowCount: Int
    private var made: PixelImage? = nil
    private var isStale: Bool = true
    private var layoutCount: Int = 0

    /**
     * - `edgeColor`: the colour of the outlines, as it comes out on screen
     * - `edgeOpacity`: how strongly the outline covers the side under it
     */
    public convenience init(_ edgeColor: Int, _ edgeOpacity: Double) {
        self.init(edgeColor, edgeOpacity, Palette.GLASS_OPACITY)
    }

    /** A palette whose see-through columns have another opacity than `GLASS_OPACITY`. */
    public init(_ edgeColor: Int, _ edgeOpacity: Double, _ glassOpacity: Double) {
        self.edge = edgeColor
        self.edgeOpacity = edgeOpacity
        self.glassOpacity = glassOpacity
        self.rowCount = 64
        self.pixels = [UInt32](repeating: 0, count: Palette.WIDTH * 64)
    }

    /** The row of a colour; a colour not seen before gets the next free row. */
    public func row(_ color: String) -> Int {
        if let known = rows.get(color) {
            return known
        }
        let row: Int = rows.size()
        if row >= rowCount {
            pixels.append(contentsOf: [UInt32](repeating: 0, count: Palette.WIDTH * rowCount))
            rowCount *= 2
            layoutCount += 1
        }
        rows.put(color, row)
        let start: Int = row * Palette.WIDTH
        for side in 0..<6 {
            let n: JList<Double> = Palette.NORMALS[side]
            let lit: Int = Shade.lit(color, n[0], n[1], n[2])
            pixels[start + Palette.FACE + side] = UInt32(truncatingIfNeeded: lit)
            pixels[start + Palette.EDGE + side] = UInt32(truncatingIfNeeded: Shade.over(edge, edgeOpacity, lit))
            pixels[start + Palette.GLASS + side] = UInt32(truncatingIfNeeded: Shade.withOpacity(lit, glassOpacity))
            pixels[start + Palette.GLASS_EDGE + side] = UInt32(truncatingIfNeeded: Shade.overGlass(edge, edgeOpacity, lit, glassOpacity))
        }
        isStale = true
        return row
    }

    /** The colour in a cell, packed as `0xAARRGGBB`. */
    public func argb(_ row: Int, _ column: Int) -> Int {
        return Int(pixels[row * Palette.WIDTH + column])
    }

    /** Rows of the picture. */
    public func height() -> Int {
        return rowCount
    }

    /** Changes when the picture got more rows: meshes built for the earlier size point at the wrong cells. */
    public func layout() -> Int {
        return layoutCount
    }

    /** Where the middle of a cell is, across the picture (0..1). */
    public func u(_ column: Int) -> Float {
        return (Float(column) + 0.5) / Float(Palette.WIDTH)
    }

    /** Where the middle of a row is, down the picture (0..1). */
    public func v(_ row: Int) -> Float {
        return (Float(row) + 0.5) / Float(rowCount)
    }

    /** True when colours were added since `image` was last asked for. */
    public func stale() -> Bool {
        return isStale
    }

    /** The picture as it is now. A new one is made whenever colours were added. */
    public func image() -> PixelImage {
        if !isStale, let kept = made {
            return kept
        }
        let next = PixelImage(Palette.WIDTH, rowCount, pixels)
        made = next
        isStale = false
        return next
    }
}
