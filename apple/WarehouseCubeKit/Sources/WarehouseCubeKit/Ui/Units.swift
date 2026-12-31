import Foundation

/**
 * Units.
 *
 * The application stores every length in centimetres and every weight in kilograms,
 * at full floating-point precision. Units are a matter of display only: switching
 * them never rewrites stored values, and a value typed in one unit comes back as the
 * same digits when it is shown in that unit again.
 *
 * A unit is its key: `in, ft, cm, m, mm` for lengths, `lb, kg` for weights.
 */
// PORT: a unit may be nil, as it may be null in Java; like an unknown unit it is then an error that
// can be caught, wherever a number has to be converted.
public enum Units {

    /** A choice with the key that is stored and the label that is shown. */
    public final class Option {
        public let key: String
        public let label: String

        public init(_ key: String, _ label: String) {
            self.key = key
            self.label = label
        }
    }

    public static let LENGTH_UNITS: JList<Option> = JList<Option>.of(
            Option("in", "Inches"),
            Option("ft", "Feet"),
            Option("cm", "Centimeters"),
            Option("m", "Meters"),
            Option("mm", "Millimeters"))
    public static let WEIGHT_UNITS: JList<Option> = JList<Option>.of(
            Option("lb", "Pounds"),
            Option("kg", "Kilograms"))

    /** Centimetres in one unit. Exact by definition (1 in = 2.54 cm). */
    public static let CM_PER: JMap<String, Double> = ordered(("in", 2.54), ("ft", 30.48), ("cm", 1.0), ("m", 100.0), ("mm", 0.1))
    /** Kilograms in one unit. Exact by definition (1 lb = 0.45359237 kg). */
    public static let KG_PER: JMap<String, Double> = ordered(("lb", 0.45359237), ("kg", 1.0))

    private static func ordered<V>(_ kv: (String, V)...) -> JMap<String, V> {
        let m = JMap<String, V>()
        for e in kv {
            m.put(e.0, e.1)
        }
        return m
    }

    /** What a table says of a unit; an unknown unit is an error. */
    private static func of<V>(_ table: JMap<String, V>, _ unit: String?) throws -> V {
        return try jNeed(table.get(jNeed(unit)))
    }

    public static func isImperial(_ unit: String?) -> Bool {
        return unit == "in" || unit == "ft" || unit == "lb"
    }

    public static func fromCm(_ cm: Double, _ unit: String?) throws -> Double {
        return try cm / of(CM_PER, unit)
    }

    public static func toCm(_ value: Double, _ unit: String?) throws -> Double {
        return try value * of(CM_PER, unit)
    }

    public static func fromKg(_ kg: Double, _ unit: String?) throws -> Double {
        return try kg / of(KG_PER, unit)
    }

    public static func toKg(_ value: Double, _ unit: String?) throws -> Double {
        return try value * of(KG_PER, unit)
    }

    /**
     * A number without floating-point noise and without trailing zeros.
     * 47.99999999999999 -> "48", 122.2375 -> "122.2375".
     */
    public static func tidy(_ value: Double) -> String {
        return tidy(value, 6)
    }

    public static func tidy(_ value: Double, _ maxDecimals: Int) -> String {
        if value.isNaN || value.isInfinite {
            return ""
        }
        let s: String = Js.toFixed(value, maxDecimals)
        if s.jIndexOf(".") < 0 {
            return s
        }
        let u: [UInt16] = Array(s.utf16)
        var end: Int = u.count
        while end > 0 && u[end - 1] == 48 {                              // '0'
            end -= 1
        }
        if end < u.count && end > 0 && u[end - 1] == 46 {                // '.'
            end -= 1
        }
        return String(decoding: u[0..<end], as: UTF16.self)
    }

    /**
     * The text an input shows for a stored value.
     *
     * If the value is a short decimal in the display unit (48, 47.5, 0.015625) it is shown
     * exactly, so what was typed comes back digit for digit. A value that is not (60 cm seen
     * in inches is 23.6220472...) is shown to three decimals. Showing is never writing: the
     * stored number only changes when the user types a different one.
     */
    private static func inputText(_ stored: Double, _ shown: Double, _ back: (Double) throws -> Double) throws -> String {
        for d in 0...6 {
            let candidate: Double = try Js.number(Js.toFixed(shown, d))
            let again: Double = try back(candidate)
            if abs(again - stored) <= 1e-9 * jMax(1.0, abs(stored)) {
                return tidy(candidate, d)
            }
        }
        return tidy(shown, 3)
    }

    public static func lengthInput(_ cm: Double?, _ unit: String?) throws -> String {
        guard let v = cm else {
            return ""
        }
        return try inputText(v, fromCm(v, unit)) { x in try toCm(x, unit) }
    }

    public static func weightInput(_ kg: Double?, _ unit: String?) throws -> String {
        guard let v = kg else {
            return ""
        }
        return try inputText(v, fromKg(v, unit)) { x in try toKg(x, unit) }
    }

    // PORT: `[0-9]` for Java's `\d`, which knows the digits of ASCII only.
    private static let NUMBER: JPattern =
        JPattern.compile("^[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)(e[+-]?[0-9]+)?$", JPattern.CASE_INSENSITIVE)

    /** Reads what a person types: "1,5", "1.5", " 48 ". Returns null for anything else. */
    public static func parseNumber(_ text: String?) -> Double? {
        let units: [UInt16] = (text ?? "").utf16.filter { !Js.isSpace($0) }
        let s: String = String(decoding: units, as: UTF16.self)
        if s.isEmpty {
            return nil
        }
        var t: String = s
        if s.jIndexOf(",") >= 0 && s.jIndexOf(".") >= 0 {
            t = s.jLastIndexOf(",") > s.jLastIndexOf(".") ? firstComma(s.jReplace(".", "")) : s.jReplace(",", "")
        } else if s.jIndexOf(",") >= 0 {
            t = firstComma(s)
        }
        if !NUMBER.matcher(t).matches() {
            return nil
        }
        guard let v = try? jParseDouble(t) else {
            return nil
        }
        return v.isNaN || v.isInfinite ? nil : v
    }

    private static func firstComma(_ s: String) -> String {
        let i: Int = s.jIndexOf(",")
        return i < 0 ? s : s.jSubstring(0, i) + "." + s.jSubstring(i + 1)
    }

    private static let LENGTH_DECIMALS: JMap<String, Int> = ordered(("in", 1), ("ft", 2), ("cm", 1), ("m", 2), ("mm", 0))
    private static let WEIGHT_DECIMALS: JMap<String, Int> = ordered(("lb", 0), ("kg", 1))

    private static func grouped(_ value: Double, _ decimals: Int) -> String {
        return Js.grouped(value, decimals)
    }

    /** The number, unless it is missing or no number for reading. */
    private static func known(_ v: Double?) -> Double? {
        guard let d = v, !d.isNaN, !d.isInfinite else {
            return nil
        }
        return d
    }

    /** A length for reading: rounded for the eye, with its unit. */
    public static func formatLength(_ cm: Double?, _ unit: String?) throws -> String {
        return try formatLength(cm, unit, true, nil)
    }

    /** A length for reading; `withUnit` false leaves the unit out, `decimals` null means the unit's usual number. */
    public static func formatLength(_ cm: Double?, _ unit: String?, _ withUnit: Bool, _ decimals: Int?) throws -> String {
        guard let v = known(cm) else {
            return "–"
        }
        let usual: Int = try of(LENGTH_DECIMALS, unit)
        let text: String = grouped(try fromCm(v, unit), decimals ?? usual)
        return withUnit ? text + " " + (unit ?? "") : text
    }

    public static func formatWeight(_ kg: Double?, _ unit: String?) throws -> String {
        return try formatWeight(kg, unit, true, nil)
    }

    public static func formatWeight(_ kg: Double?, _ unit: String?, _ withUnit: Bool, _ decimals: Int?) throws -> String {
        guard let v = known(kg) else {
            return "–"
        }
        let usual: Int = try of(WEIGHT_DECIMALS, unit)
        let text: String = grouped(try fromKg(v, unit), decimals ?? usual)
        return withUnit ? text + " " + (unit ?? "") : text
    }

    /** "48 × 40 × 52 in". A size that is not complete is said to be so; nothing is filled in. */
    public static func formatDims(_ l: Double?, _ w: Double?, _ h: Double?, _ unit: String?) throws -> String {
        guard let a = l, let b = w, let c = h else {
            return "size not known"
        }
        let d: Int = try of(LENGTH_DECIMALS, unit)
        let length: String = grouped(try fromCm(a, unit), d)
        let width: String = grouped(try fromCm(b, unit), d)
        let height: String = grouped(try fromCm(c, unit), d)
        let name: String = try jNeed(unit)
        return length + " × " + width + " × " + height + " " + name
    }

    private static let M3_PER_FT3: Double = 0.028316846592
    private static let M2_PER_FT2: Double = 0.09290304

    /** Volume from cubic metres: cubic feet with imperial lengths, cubic metres otherwise. */
    public static func formatVolume(_ m3: Double?, _ unit: String?) -> String {
        return formatVolume(m3, unit, true)
    }

    public static func formatVolume(_ m3: Double?, _ unit: String?, _ withUnit: Bool) -> String {
        guard let v = known(m3) else {
            return "–"
        }
        let imperial: Bool = isImperial(unit)
        let value: Double = imperial ? v / M3_PER_FT3 : v
        let text: String = grouped(value, value >= 100 ? 0 : 1)
        return withUnit ? text + " " + (imperial ? "ft³" : "m³") : text
    }

    public static func volumeUnit(_ unit: String?) -> String {
        return isImperial(unit) ? "ft³" : "m³"
    }

    /** Floor loading: kg/m² stored; lb/ft² with imperial weights. */
    public static func floorLoadUnit(_ unit: String?) -> String {
        return unit == "lb" ? "lb/ft²" : "kg/m²"
    }

    private static let KG_PER_LB: Double = 0.45359237

    public static func fromKgM2(_ v: Double, _ unit: String?) -> Double {
        return unit == "lb" ? (v / KG_PER_LB) * M2_PER_FT2 : v
    }

    public static func toKgM2(_ v: Double, _ unit: String?) -> Double {
        return unit == "lb" ? (v * KG_PER_LB) / M2_PER_FT2 : v
    }

    public static func formatFloorLoad(_ kgM2: Double?, _ unit: String?) -> String {
        guard let v = known(kgM2) else {
            return "–"
        }
        return grouped(fromKgM2(v, unit), 0) + " " + floorLoadUnit(unit)
    }

    /** The unit system the export and template methods understand. */
    public static func unitSystem(_ unit: String?) -> String {
        return isImperial(unit) ? "imperial" : "metric"
    }

    /** The unit to offer for a file import when the user's display unit is not a file unit. */
    public static func importLengthUnit(_ unit: String) -> String {
        return unit
    }
}
