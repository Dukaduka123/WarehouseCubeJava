import Foundation

/** The four units a measured size is shown in. Everything is measured and kept in metres. */
public enum LengthUnit: CaseIterable {
    case `in`
    case ft
    case cm
    case m

    /** The sign written after a number. */
    public var sign: String {
        switch self {
        case .`in`:
            return "in"
        case .ft:
            return "ft"
        case .cm:
            return "cm"
        case .m:
            return "m"
        }
    }

    /** One of this unit in metres. */
    public var meters: Double {
        switch self {
        case .`in`:
            return 0.0254
        case .ft:
            return 0.3048
        case .cm:
            return 0.01
        case .m:
            return 1.0
        }
    }

    /** Decimal places a length is written with. */
    public var places: Int {
        switch self {
        case .`in`:
            return 1
        case .ft:
            return 2
        case .cm:
            return 1
        case .m:
            return 3
        }
    }

    public func fromMeters(_ m: Double) -> Double {
        return m / meters
    }

    public func toMeters(_ value: Double) -> Double {
        return value * meters
    }

    /** A length in this unit with its sign, e.g. `23.6 in`. */
    public func format(_ m: Double) -> String {
        return LengthUnit.number(fromMeters(m), places) + " " + sign
    }

    /** The volume of a box in this unit cubed with its sign, e.g. `1,234 in³`. */
    public func formatVolume(_ cubicMeters: Double) -> String {
        let v: Double = cubicMeters / (meters * meters * meters)
        var p = 4
        if v >= 1000 {
            p = 0
        } else if v >= 100 {
            p = 1
        } else if v >= 1 {
            p = 2
        }
        return LengthUnit.number(v, p) + " " + sign + "\u{00b3}"
    }

    public static func of(_ sign: String?) -> LengthUnit {
        guard let wanted = sign else {
            return LengthUnit.`in`
        }
        let lower: String = wanted.lowercased()
        for u in LengthUnit.allCases {
            if u.sign.lowercased() == lower {
                return u
            }
        }
        return LengthUnit.`in`
    }

    /** As Java's `String.format(Locale.US, "%.<places>f", value)`, which rounds a half up. */
    public static func number(_ value: Double, _ places: Int) -> String {
        return jFixed(value, places)
    }

    // ---- volume

    public static let CUBIC_FEET_PER_CUBIC_METER: Double = 1.0 / (0.3048 * 0.3048 * 0.3048)

    public static func cubicMeters(_ lengthM: Double, _ widthM: Double, _ heightM: Double) -> Double {
        return lengthM * widthM * heightM
    }

    public static func cubicFeet(_ cubicMeters: Double) -> Double {
        return cubicMeters * CUBIC_FEET_PER_CUBIC_METER
    }

    public static func cubicInches(_ cubicMeters: Double) -> Double {
        return cubicMeters / (0.0254 * 0.0254 * 0.0254)
    }
}
