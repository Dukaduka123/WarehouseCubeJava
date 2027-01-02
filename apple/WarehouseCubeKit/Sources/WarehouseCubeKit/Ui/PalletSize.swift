import Foundation

/**
 * The size of the pallets, as the Pallets section shows it: the one of the project, which every pallet
 * has, and the one of a single pallet where it differs. Only in the Swift app; the values and what
 * becomes of them are those of the program (`pallet_settings`, and `base` of a pallet).
 */
public enum PalletSize {
    public struct Standard {
        public let key: String
        public let name: String
        public let lengthCm: Double
        public let widthCm: Double
    }

    /** The first is the one a new project has. */
    public static let STANDARD: [Standard] = [
        Standard(key: "48x40", name: "standard", lengthCm: 121.92, widthCm: 101.6),
        Standard(key: "48x48", name: "", lengthCm: 121.92, widthCm: 121.92),
        Standard(key: "48x42", name: "", lengthCm: 121.92, widthCm: 106.68),
        Standard(key: "42x42", name: "", lengthCm: 106.68, widthCm: 106.68),
        Standard(key: "120x100", name: "ISO", lengthCm: 120, widthCm: 100),
        Standard(key: "120x80", name: "Euro", lengthCm: 120, widthCm: 80)
    ]

    /** The choice that stands for a size that is none of the standard ones. */
    public static let OTHER = "other"

    /** The standard size a pallet has, or `OTHER`. */
    public static func choice(_ base: PyDict?) -> String {
        let l: Double = Docs.num(base, "length_cm", 0)
        let w: Double = Docs.num(base, "width_cm", 0)
        return STANDARD.first { abs($0.lengthCm - l) < 0.05 && abs($0.widthCm - w) < 0.05 }?.key ?? OTHER
    }

    /** What can be chosen; "other size" only while the pallet has one, since it is typed and not chosen. */
    public static func options(_ base: PyDict?, _ unit: String) throws -> [PalletsLogic.Option] {
        var out: [PalletsLogic.Option] = []
        for s in STANDARD {
            out.append(PalletsLogic.Option(s.key, try outline(s.lengthCm, s.widthCm, unit) + (s.name.isEmpty ? "" : " · " + s.name)))
        }
        if choice(base) == OTHER {
            out.append(PalletsLogic.Option(OTHER, "Other size"))
        }
        return out
    }

    /** The values a choice stands for; null for "other size". */
    public static func patch(_ key: String) throws -> PyDict? {
        guard let s = STANDARD.first(where: { $0.key == key }) else {
            return nil
        }
        return try Docs.of("length_cm", s.lengthCm, "width_cm", s.widthCm)
    }

    /** "48 × 40 in". */
    public static func words(_ base: PyDict?, _ unit: String) throws -> String {
        return try outline(Docs.num(base, "length_cm", 0), Docs.num(base, "width_cm", 0), unit)
    }

    /** "6 in high, loaded up to 72 in". */
    public static func heightWords(_ base: PyDict?, _ unit: String) throws -> String {
        return try Units.formatLength(Docs.num(base, "deck_height_cm", 0), unit) + " high, loaded up to "
                + Units.formatLength(Docs.num(base, "max_height_cm", 0), unit)
    }

    /** Has this pallet a size of its own? */
    public static func own(_ pallet: PyDict?) throws -> Bool {
        return try Docs.map(pallet, "base") != nil
    }

    /** The patch that gives one pallet other values than the rest; what it had of its own stays. */
    public static func ownPatch(_ pallet: PyDict?, _ values: PyDict) throws -> PyDict {
        return try Docs.of("base", Docs.merge(Docs.map(pallet, "base") ?? PyDict(), values))
    }

    /** The patch that gives a pallet the size of the project again. */
    public static func sharedPatch() throws -> PyDict {
        return try Docs.of("base", nil)
    }

    private static func outline(_ l: Double, _ w: Double, _ unit: String) throws -> String {
        return try Units.formatLength(l, unit, false, nil) + " × " + Units.formatLength(w, unit)
    }
}
