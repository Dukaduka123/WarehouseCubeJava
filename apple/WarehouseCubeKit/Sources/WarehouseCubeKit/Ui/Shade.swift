import Foundation

/**
 * The light of the 3D view, worked out once per colour and face instead of per pixel.
 *
 * Everything the view draws is flat-sided and lit from far away, so a face has one shade:
 * a matt surface under white ambient light (1.5), a sky-and-ground light (white above,
 * `#5b6472` below, 0.9) and two far lights, from (6, 12, 9) with 1.6 and from
 * (-8, 6, -6) with 0.5. The sum goes through a filmic tone curve and is written as an sRGB
 * colour. Lines and flat tints skip the lights but pass the same curve.
 *
 * Normals are given in the trailer's own axes (x toward the doors, y from the left wall,
 * z up); colours are packed as `0xAARRGGBB`.
 *
 * The colours that come out are final: what draws them must add no light and no tone curve of its
 * own. A packed colour is a positive `Int` here (Java's `int` is negative from half opacity on).
 */
public enum Shade {
    private static let AMBIENT: Double = 1.5
    private static let SKY: Double = 0.9
    private static let GROUND: JList<Double> = linear("#5b6472")
    private static let KEY: JList<Double> = unit(6, 12, 9)
    private static let KEY_POWER: Double = 1.6
    private static let FILL: JList<Double> = unit(-8, 6, -6)
    private static let FILL_POWER: Double = 0.5

    private static func unit(_ x: Double, _ y: Double, _ z: Double) -> JList<Double> {
        let n: Double = (x * x + y * y + z * z).squareRoot()
        return JList<Double>.of(x / n, y / n, z / n)
    }

    private static func toLinear(_ c: Double) -> Double {
        return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
    }

    private static func toSrgb(_ c: Double) -> Double {
        return c <= 0.0031308 ? c * 12.92 : 1.055 * pow(c, 1 / 2.4) - 0.055
    }

    /** A colour as written in a style sheet (`#257de0`), as linear red, green, blue. */
    public static func linear(_ css: String) -> JList<Double> {
        let c: Rgba = parse(css)
        return JList<Double>.of(toLinear(c.r), toLinear(c.g), toLinear(c.b))
    }

    /** Reads a colour; something that is no colour is shown as mid grey rather than failing the whole view. */
    public static func parse(_ css: String) -> Rgba {
        return (try? Rgba.fromHex(css)) ?? Rgba.GRAY
    }

    private static func clamp(_ v: Double) -> Double {
        return v < 0 ? 0 : v > 1 ? 1 : v
    }

    private static func curve(_ v: Double) -> Double {
        let above: Double = v * (v + 0.0245786) - 0.000090537
        let below: Double = v * (0.983729 * v + 0.4329510) + 0.238081
        return above / below
    }

    /** The filmic tone curve: linear light in, linear light for the screen out. */
    static func tone(_ r0: Double, _ g0: Double, _ b0: Double) -> JList<Double> {
        let r: Double = r0 / 0.6
        let g: Double = g0 / 0.6
        let b: Double = b0 / 0.6
        let x: Double = curve(0.59719 * r + 0.35458 * g + 0.04823 * b)
        let y: Double = curve(0.07600 * r + 0.90834 * g + 0.01566 * b)
        let z: Double = curve(0.02840 * r + 0.13383 * g + 0.83777 * b)
        let red: Double = 1.60475 * x - 0.53108 * y - 0.07367 * z
        let green: Double = -0.10208 * x + 1.10813 * y - 0.00605 * z
        let blue: Double = -0.00327 * x - 0.07276 * y + 1.07602 * z
        return JList<Double>.of(clamp(red), clamp(green), clamp(blue))
    }

    private static func join(_ a: Int, _ r: Int, _ g: Int, _ b: Int) -> Int {
        return (a << 24) | (r << 16) | (g << 8) | b
    }

    private static func pack(_ linear: JList<Double>) -> Int {
        let r: Int = jRound(toSrgb(linear[0]) * 255)
        let g: Int = jRound(toSrgb(linear[1]) * 255)
        let b: Int = jRound(toSrgb(linear[2]) * 255)
        return join(0xff, r, g, b)
    }

    /** The shade of a matt face of this colour whose outward normal is (nx, ny, nz) in the trailer's axes. */
    public static func lit(_ css: String, _ nx: Double, _ ny: Double, _ nz: Double) -> Int {
        let c: JList<Double> = linear(css)
        // the scene is y-up: the trailer's z is up, its y runs away from the viewer's left wall
        let wx: Double = nx
        let wy: Double = nz
        let wz: Double = -ny
        let weight: Double = 0.5 * wy + 0.5
        let onKey: Double = wx * KEY[0] + wy * KEY[1] + wz * KEY[2]
        let onFill: Double = wx * FILL[0] + wy * FILL[1] + wz * FILL[2]
        let key: Double = jMax(0, onKey) * KEY_POWER
        let fill: Double = jMax(0, onFill) * FILL_POWER
        let out = JList<Double>(repeating: 0.0, count: 3)
        for i in 0..<3 {
            let around: Double = GROUND[i] * (1 - weight) + weight
            let light: Double = AMBIENT + SKY * around + key + fill
            out[i] = c[i] * light / Double.pi
        }
        return pack(tone(out[0], out[1], out[2]))
    }

    /** A colour that takes no light (lines, flat tints), as it comes out on screen. */
    public static func unlit(_ css: String) -> Int {
        let c: JList<Double> = linear(css)
        return pack(tone(c[0], c[1], c[2]))
    }

    /** A colour exactly as written, for what is not part of the lit scene. */
    public static func plain(_ css: String) -> Int {
        let c: Rgba = parse(css)
        return join(0xff, jRound(c.r * 255), jRound(c.g * 255), jRound(c.b * 255))
    }

    /** `top` laid over `bottom` with an opacity; both opaque. */
    public static func over(_ top: Int, _ opacity: Double, _ bottom: Int) -> Int {
        let r: Int = mix((top >> 16) & 0xff, (bottom >> 16) & 0xff, opacity)
        let g: Int = mix((top >> 8) & 0xff, (bottom >> 8) & 0xff, opacity)
        let b: Int = mix(top & 0xff, bottom & 0xff, opacity)
        return join(0xff, r, g, b)
    }

    private static func mix(_ top: Int, _ bottom: Int, _ opacity: Double) -> Int {
        return jRound(Double(top) * opacity + Double(bottom) * (1 - opacity))
    }

    /**
     * `top` at `topOpacity` laid over `bottom` at `bottomOpacity`, as one see-through colour that
     * looks the same over any background.
     */
    public static func overGlass(_ top: Int, _ topOpacity: Double, _ bottom: Int, _ bottomOpacity: Double) -> Int {
        let alpha: Double = 1 - (1 - topOpacity) * (1 - bottomOpacity)
        let under: Double = bottomOpacity * (1 - topOpacity)
        func part(_ shift: Int) -> Int {
            let t: Double = Double((top >> shift) & 0xff)
            let b: Double = Double((bottom >> shift) & 0xff)
            return jRound((t * topOpacity + b * under) / alpha)
        }
        return join(jRound(alpha * 255), part(16), part(8), part(0))
    }

    /** The same colour with an opacity. */
    public static func withOpacity(_ argb: Int, _ opacity: Double) -> Int {
        return (jRound(clamp(opacity) * 255) << 24) | (argb & 0xffffff)
    }

    /** A packed colour as a paint. */
    public static func color(_ argb: Int) -> Rgba {
        return Rgba.fromArgb(argb)
    }

    /** A packed colour as a paint with another opacity. */
    public static func color(_ argb: Int, _ opacity: Double) -> Rgba {
        return Rgba.of((argb >> 16) & 0xff, (argb >> 8) & 0xff, argb & 0xff, clamp(opacity))
    }
}
