import Foundation

/**
 * A colour as red, green, blue and opacity, each 0..1, in sRGB: what JavaFX's `Color` is to the
 * Java program.
 */
public struct Rgba: Equatable {
    public let r: Double
    public let g: Double
    public let b: Double
    /** The opacity: 1 is solid. */
    public let a: Double

    /** Mid grey: what is shown for something that is no colour. */
    public static let GRAY: Rgba = Rgba.of(128, 128, 128, 1.0)

    public init(_ r: Double, _ g: Double, _ b: Double, _ a: Double) {
        self.r = r
        self.g = g
        self.b = b
        self.a = a
    }

    public init(_ r: Double, _ g: Double, _ b: Double) {
        self.init(r, g, b, 1.0)
    }

    /** JavaFX keeps its parts as 32-bit floats; so does this, that the shades come out the same. */
    private static func part(_ v: Double) -> Double {
        return Double(Float(v))
    }

    /** From parts 0..255 and an opacity 0..1: JavaFX's `Color.rgb`. */
    public static func of(_ red: Int, _ green: Int, _ blue: Int, _ opacity: Double) -> Rgba {
        return Rgba(part(Double(red) / 255.0), part(Double(green) / 255.0), part(Double(blue) / 255.0), part(opacity))
    }

    /** A packed colour, `0xAARRGGBB`. */
    public static func fromArgb(_ argb: Int) -> Rgba {
        return of((argb >> 16) & 0xff, (argb >> 8) & 0xff, argb & 0xff, Double((argb >> 24) & 0xff) / 255.0)
    }

    /**
     * Reads `#rgb`, `#rgba`, `#rrggbb` or `#rrggbbaa` (also with `0x` or nothing before the
     * digits). Anything else is an error.
     */
    // PORT: JavaFX's `Color.web` also knows names ("red") and `rgb(...)`; the program writes
    // every colour of its own as #rrggbb, so these are not read here.
    public static func fromHex(_ css: String) throws -> Rgba {
        var text: String = css.jToLowerCase()
        if text.hasPrefix("#") {
            text = text.jSubstring(1)
        } else if text.hasPrefix("0x") {
            text = text.jSubstring(2)
        }
        let u: [UInt16] = Array(text.utf16)
        let n: Int = u.count
        var v: [Int] = []
        for c in u {
            let d: Int = jDigit(Int(c), 16)
            if d < 0 || c >= 128 {
                throw IllegalArgumentException("Invalid color specification")
            }
            v.append(d)
        }
        if n == 3 || n == 4 {
            let alpha: Double = n == 4 ? Double(v[3]) / 15.0 : 1.0
            return Rgba(part(Double(v[0]) / 15.0), part(Double(v[1]) / 15.0), part(Double(v[2]) / 15.0), part(alpha))
        }
        if n == 6 || n == 8 {
            let alpha: Double = n == 8 ? Double(v[6] * 16 + v[7]) / 255.0 : 1.0
            return of(v[0] * 16 + v[1], v[2] * 16 + v[3], v[4] * 16 + v[5], alpha)
        }
        throw IllegalArgumentException("Invalid color specification")
    }
}

/**
 * A picture as its pixels, row by row from the top left: what JavaFX's `WritableImage` is to the
 * Java program. A colour is `0xAARRGGBB` in sRGB, its opacity not multiplied in.
 */
public final class PixelImage {
    public let width: Int
    public let height: Int
    public let argb: [UInt32]

    public init(_ width: Int, _ height: Int, _ argb: [UInt32]) {
        self.width = width
        self.height = height
        self.argb = argb
    }

    /** The bytes red, green, blue, opacity of every pixel (the opacity not multiplied in). */
    public func rgbaBytes() -> [UInt8] {
        var out: [UInt8] = []
        out.reserveCapacity(argb.count * 4)
        for p in argb {
            out.append(UInt8((p >> 16) & 0xff))
            out.append(UInt8((p >> 8) & 0xff))
            out.append(UInt8(p & 0xff))
            out.append(UInt8((p >> 24) & 0xff))
        }
        return out
    }
}
