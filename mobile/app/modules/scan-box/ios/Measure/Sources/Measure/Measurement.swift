import Foundation

/**
 * The size of a box as it is shown for confirmation: three sides in metres, and how the scan
 * that gave them went. Nothing in it is a guess of accuracy: `spread` is how far the
 * single looks of this scan lay apart, which says how repeatable the scan was and nothing about
 * an error all looks share.
 */
public final class Measurement {
    /** How a size came about, in a word. Never a percentage. */
    public enum Quality: CaseIterable {
        /** Steady, seen from several sides, the surface under the box seen. */
        case high
        /** Steady. */
        case medium
        /** Confirmed before the looks agreed well. */
        case low
        /** From corners the user set by hand. */
        case manual
        /** The numbers were changed by hand after the scan. */
        case adjusted

        /** The word sent to the desktop. */
        public var key: String {
            switch self {
            case .high:
                return "high"
            case .medium:
                return "medium"
            case .low:
                return "low"
            case .manual:
                return "manual"
            case .adjusted:
                return "adjusted"
            }
        }

        public var label: String {
            switch self {
            case .high:
                return "High"
            case .medium:
                return "Medium"
            case .low:
                return "Low"
            case .manual:
                return "Corners set by hand"
            case .adjusted:
                return "Adjusted by hand"
            }
        }
    }

    /** The longer side of the footprint, the shorter one, and the height, in metres. */
    public let length: Double
    public let width: Double
    public let height: Double
    public let quality: Quality
    /** Twice the robust standard deviation of the looks for length, width, height, metres; nil when there were no repeated looks. */
    public let spread: [Double]?
    /** The looks the size rests on. */
    public let looks: Int

    public init(_ sideA: Double, _ sideB: Double, _ height: Double, _ quality: Quality, _ spreadAbH: [Double]?, _ looks: Int) {
        let swap: Bool = sideB > sideA
        self.length = swap ? sideB : sideA
        self.width = swap ? sideA : sideB
        self.height = height
        self.quality = quality
        if let s = spreadAbH {
            self.spread = [s[swap ? 1 : 0], s[swap ? 0 : 1], s[2]]
        } else {
            self.spread = nil
        }
        self.looks = looks
    }

    public func cubicMeters() -> Double {
        return LengthUnit.cubicMeters(length, width, height)
    }

    public func cubicFeet() -> Double {
        return LengthUnit.cubicFeet(cubicMeters())
    }

    /** The largest of the three spreads in metres; NaN when there is none. */
    public func worstSpread() -> Double {
        guard let s = spread else {
            return Double.nan
        }
        return jMax(s[0], jMax(s[1], s[2]))
    }

    /** The same box with other numbers, typed by the user. */
    public func adjusted(_ l: Double, _ w: Double, _ h: Double) -> Measurement {
        return Measurement(l, w, h, Quality.adjusted, nil, looks)
    }
}
